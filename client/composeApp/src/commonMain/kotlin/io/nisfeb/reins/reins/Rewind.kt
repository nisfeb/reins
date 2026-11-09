package io.nisfeb.reins.reins

/**
 * File checkpoints and rewind. A Claude session's harness backs up every
 * file its tools change and tells a checkpoint for each user message it
 * takes. Rewinding to one puts those files back as they were before that
 * message; the conversation stays as it is. Both steps are turns the
 * harness takes itself: one asks what would change, the other does it.
 */

/** The turn that asks what rewinding to checkpoint [id] would change. */
fun rewindText(id: String): String = "/rewind $id"

/** The turn that rewinds the files to checkpoint [id]. */
fun rewindConfirmText(id: String): String = "/rewind $id confirm"

private val REWIND_TURN = Regex("""^/rewind\s+[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}(\s+confirm)?$""")

/** Whether a user turn is one of those: a control, so not shown as something the user said. */
fun isRewindTurn(text: String): Boolean = REWIND_TURN.matches(text.trim())

/**
 * What ties a checkpoint to the user turn it precedes: FNV-1a, 32 bits,
 * over the trimmed text's UTF-16 units, as eight hex digits. The harness
 * computes the same of the text it was sent (turnHash in driver.ts).
 */
fun turnHash(text: String): String {
    var h = 0x811c9dc5.toInt()
    for (c in text.trim()) h = (h xor c.code) * 0x01000193
    return h.toUInt().toString(16).padStart(8, '0')
}

/**
 * The checkpoint of each user turn, by the turn's seq. A checkpoint comes
 * after its turn in the log, but not always next: a turn queued behind a
 * running one gets its checkpoint when its own turn starts. So a
 * checkpoint goes to the earliest turn with its hash that is after the
 * last turn matched. A turn the harness took itself, or refused, has none.
 */
fun checkpointsByTurn(log: List<Pair<Long, SessionEvent>>): Map<Long, OutputContent.Checkpoint> {
    val out = LinkedHashMap<Long, OutputContent.Checkpoint>()
    val waiting = ArrayDeque<Pair<Long, String>>()
    for ((seq, e) in log) {
        when (val c = (e as? SessionEvent.Output)?.content) {
            is OutputContent.User -> if (!isRewindTurn(c.text) && !isStopTask(c.text)) waiting.addLast(seq to turnHash(c.text))
            is OutputContent.Checkpoint -> {
                val i = waiting.indexOfFirst { it.second == c.hash }
                if (i >= 0) {
                    out[waiting[i].first] = c
                    repeat(i + 1) { waiting.removeFirst() }
                }
            }
            else -> {}
        }
    }
    return out
}

/** A rewind the user asked for: of checkpoint [id], after log seq [afterSeq]; confirmed after [confirmedAfter], once it was. */
data class RewindAsk(val id: String, val afterSeq: Long, val confirmedAfter: Long? = null)

/** Where a rewind stands, for its dialog. */
sealed interface RewindView {
    /** The harness has not said yet what would change. */
    data object Asking : RewindView
    data class Preview(val preview: OutputContent.RewindPreview) : RewindView
    /** Confirmed; the harness has not said yet what it did. */
    data object Rewinding : RewindView
    data class Done(val result: OutputContent.Rewound) : RewindView
}

/** [ask] as the log answers it: only what the harness said of that checkpoint after each step was sent. */
fun rewindView(log: List<Pair<Long, SessionEvent>>, ask: RewindAsk): RewindView {
    val said = log.mapNotNull { (seq, e) -> (e as? SessionEvent.Output)?.content?.let { seq to it } }
    if (ask.confirmedAfter != null) {
        val done = said.lastOrNull { (seq, c) -> seq > ask.confirmedAfter && c is OutputContent.Rewound && c.id == ask.id }
        return (done?.second as? OutputContent.Rewound)?.let { RewindView.Done(it) } ?: RewindView.Rewinding
    }
    val preview = said.lastOrNull { (seq, c) -> seq > ask.afterSeq && c is OutputContent.RewindPreview && c.id == ask.id }
    return (preview?.second as? OutputContent.RewindPreview)?.let { RewindView.Preview(it) } ?: RewindView.Asking
}

private fun files(n: Int): String = "$n file${if (n == 1) "" else "s"}"
private fun lines(n: Long): String = "$n line${if (n == 1L) "" else "s"}"

/** A preview in a line: what restoring would change, or why it cannot be done. */
fun rewindPreviewSummary(p: OutputContent.RewindPreview): String = when {
    !p.canRewind -> "Cannot rewind: ${p.error?.ifBlank { null } ?: "there is no checkpoint for this message"}"
    p.files == 0 -> "No file differs from how it was then. There is nothing to restore."
    else -> "${files(p.files)} would be restored: ${lines(p.insertions)} added back, ${lines(p.deletions)} removed."
}

/** Whether a preview leaves anything to confirm. */
fun canConfirmRewind(p: OutputContent.RewindPreview): Boolean = p.canRewind && p.files > 0

/** A file as the dialog lists it: under the session's [cwd], its path from there. */
fun rewindFileLabel(path: String, cwd: String): String {
    val root = cwd.trimEnd('/')
    return if (root.isNotEmpty() && path.startsWith("$root/")) path.removePrefix("$root/") else path
}

/** How many files a list leaves out: "and 12 more", or null when it names them all. */
fun rewindMore(total: Int, listed: Int): String? = (total - listed).takeIf { it > 0 }?.let { "and $it more" }

/** A rewind's result in a line. */
fun rewoundSummary(r: OutputContent.Rewound): String = when {
    r.error != null -> "The files were not rewound: ${r.error}"
    r.files == 0 -> "No file differed. Nothing was restored."
    else -> "${files(r.files)} restored." +
        if (r.skippedLinks > 0) " ${files(r.skippedLinks)} left alone (a link, or its directory moved)." else ""
}

/** What every step of the dialog says under its body: a rewind is files only. */
const val REWIND_SCOPE = "Only files are rewound, and only the ones this session's edit tools changed. " +
    "The conversation stays as it is, and the agent is told with your next message."
