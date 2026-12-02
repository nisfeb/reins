package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReviewFinding
import io.nisfeb.reins.reins.SessionEvent

// A peer review in a session's log: the harness sends a {"review":{...}}
// block each time the review moves. One card per round, at its latest
// block, so "reviewing" turns into the round's verdict in place.

private fun reviewBlocks(log: List<Pair<Long, SessionEvent>>): List<Pair<Long, OutputContent.Review>> =
    log.mapNotNull { (seq, e) -> ((e as? SessionEvent.Output)?.content as? OutputContent.Review)?.let { seq to it } }

/** The seqs of the review blocks shown: the latest of each review's round. */
fun shownReviewSeqs(log: List<Pair<Long, SessionEvent>>): Set<Long> {
    val out = LinkedHashMap<Pair<String, Int>, Long>()
    reviewBlocks(log).forEach { (seq, r) -> out[r.id to r.round] = seq }
    return out.values.toSet()
}

private val LIVE = setOf("reviewing", "author")

/**
 * The review still running in this log, at its latest block, or null. A
 * harness that restarts mid-review sends no end, so a later "no review is
 * running" (the answer to Stop) ends it too.
 */
fun runningReview(log: List<Pair<Long, SessionEvent>>): OutputContent.Review? {
    val (seq, last) = reviewBlocks(log).lastOrNull() ?: return null
    if (last.status !in LIVE) return null
    val gone = log.any { (s, e) ->
        s > seq && ((e as? SessionEvent.Output)?.content as? OutputContent.Note)?.text?.startsWith("no review is running") == true
    }
    return last.takeIf { !gone }
}

/** Who reviews a session of [agentId]: Neon for Claude, Claude for Antigravity, else nobody. */
fun reviewerFor(agentId: String): String? = when (agentId) {
    "claude-code" -> "Neon"
    "antigravity" -> "Claude"
    else -> null
}

private fun name(r: OutputContent.Review) = when (r.reviewer) {
    "neon" -> "Neon"
    "claude" -> "Claude"
    else -> r.reviewer
}

private fun open(f: ReviewFinding) = f.status != "fixed" && f.status != "withdrawn"

/** The card's headline: who, which round, and where it stands. */
fun reviewLine(r: OutputContent.Review): String {
    val who = name(r) + (r.model?.let { " ($it)" } ?: "")
    val round = "round ${r.round}/${r.rounds}"
    val left = r.findings.count(::open)
    val state = when (r.status) {
        "reviewing" -> "reviewing…"
        "author" -> "$left finding${if (left == 1) "" else "s"}, sent to the agent"
        "pass" -> "pass"
        "cap" -> "$left still open at the round cap"
        "stopped" -> "stopped"
        "failed" -> "failed"
        else -> r.status
    }
    return "● review by $who, $round: $state"
}

/** The card's body as markdown: the summary, each finding, and how it ended. */
fun reviewMarkdown(r: OutputContent.Review): String = buildList {
    r.summary?.takeIf { it.isNotBlank() }?.let { add(it) }
    if (r.findings.isNotEmpty()) add(r.findings.joinToString("\n") { f ->
        val at = f.file?.let { " `$it${f.line?.let { l -> ":$l" } ?: ""}`" } ?: ""
        val mark = when (f.status) { "fixed" -> " (fixed)"; "withdrawn" -> " (withdrawn)"; else -> "" }
        val text = "${f.id}. **${f.severity}**$at: ${f.issue}$mark" + (f.fix?.let { "\n   Fix: $it" } ?: "")
        if (open(f)) text else text.lineSequence().first()
    })
    r.detail?.takeIf { it.isNotBlank() && r.status != "reviewing" }?.let { add("_${it}_") }
    r.comment?.let { add("[PR comment]($it)") }
}.joinToString("\n\n")

// --- by voice --------------------------------------------------------------

private val VOICE_STOP = Regex("""^(?:please )?(?:stop|cancel|end|kill|abort) (?:the |this |that )?(?:peer )?review(?: please)?$""")
// how a review is asked for: (1) the head, (2) the rest (a reviewer, a PR)
private val VOICE_REVIEW = Regex("""^((?:start|run|do|get|begin) (?:a |the )?(?:peer )?review|peer review|review(?: (?:it|this|that|my changes|the changes|this work))?)(.*)$""")
// "have neon review this", "ask claude to review pr 12": (1) who, (2) the rest
private val VOICE_ASK = Regex("""^(?:have|ask|let|get) (neon|claude|gemini) (?:to )?review(?: (?:it|this|that|my changes|the changes|this work))?(.*)$""")
private val VOICE_BY = Regex("""^(?:with|by|from|using) (neon|claude|gemini)\b""")
private val VOICE_PR = Regex("""^(?:on |of |for )?(?:pr|pull request|p r)(?: number)? (\d{1,6})\b""")

/**
 * The review turn a whole utterance asks for, or null when it is a message.
 * Only short, plain requests count: "review the parser and fix it" is work
 * for the agent, not a review, and so is "review" alone. Gemini is Neon.
 */
fun reviewVoiceTurn(heard: String): String? {
    val s = heard.lowercase().replace(Regex("[^a-z0-9' ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
        .joinToString(" ").removePrefix("please ").removeSuffix(" please")
    if (VOICE_STOP.matches(s)) return "/review stop"
    var who: String? = null
    var pr: String? = null
    val rest: String
    val ask = VOICE_ASK.matchEntire(s)
    val plain = if (ask != null) {
        who = ask.groupValues[1]; rest = ask.groupValues[2]; false
    } else {
        val m = VOICE_REVIEW.matchEntire(s) ?: return null
        rest = m.groupValues[2]; m.groupValues[1] == "review"
    }
    var left = rest.trim()
    while (left.isNotEmpty()) {
        val by = VOICE_BY.find(left)
        val num = VOICE_PR.find(left)
        left = when {
            by != null && who == null -> { who = by.groupValues[1]; left.substring(by.range.last + 1).trim() }
            num != null && pr == null -> { pr = num.groupValues[1]; left.substring(num.range.last + 1).trim() }
            else -> return null
        }
    }
    if (plain && who == null && pr == null) return null
    val reviewer = when (who) { "gemini", "neon" -> "neon"; "claude" -> "claude"; else -> null }
    return listOfNotNull("/review", reviewer, pr?.let { "pr=$it" }).joinToString(" ")
}

/** What hands-free says of a review block, or null for one it passes over. */
fun spokenReview(r: OutputContent.Review): String? {
    val who = name(r)
    val left = r.findings.count(::open)
    val issues = "$left issue${if (left == 1) "" else "s"}"
    return when (r.status) {
        "reviewing" -> if (r.round == 1) "$who is reviewing." else "$who is checking the fix."
        "author" -> "$who found $issues and sent ${if (left == 1) "it" else "them"} to the agent." +
            (r.summary?.takeIf { it.isNotBlank() }?.let { " ${gist(it, 200)}" } ?: "")
        "pass" -> "$who passed the review" + (if (r.round > 1) " after ${r.round} rounds" else "") +
            (if (r.comment != null) ", and commented on the PR." else ".")
        "cap" -> "$who still sees $issues after ${r.round} rounds. It's over to you."
        "stopped" -> "The review stopped."
        "failed" -> "The review failed" + (r.detail?.let { ": ${gist(it, 160)}" } ?: ".")
        else -> null
    }
}

private val REVIEW_OVER = setOf("pass", "cap", "stopped", "failed")
// what the harness answers a review turn with when no review runs on from it
private val REVIEW_REFUSED = Regex("""^(?:/review:|review not started|review cancelled|no review is running|a review is already running)""")

/** Whether the review asked for after [mark] is over: it ended, or never started. */
fun reviewOver(log: List<Pair<Long, SessionEvent>>, mark: Long): Boolean = log.any { (seq, e) ->
    if (seq <= mark) return@any false
    when (val c = (e as? SessionEvent.Output)?.content) {
        is OutputContent.Review -> c.status in REVIEW_OVER
        is OutputContent.Note -> REVIEW_REFUSED.containsMatchIn(c.text)
        else -> false
    }
}

/**
 * Whether the harness took the review asked for after [mark]: it answers a
 * review turn at once with a note or a block. An older harness hands the
 * turn to the agent instead, so a turn that ends with neither means no
 * review is coming.
 */
fun reviewHeard(log: List<Pair<Long, SessionEvent>>, mark: Long): Boolean = log.any { (seq, e) ->
    seq > mark && when (val c = (e as? SessionEvent.Output)?.content) {
        is OutputContent.Review -> true
        is OutputContent.Note -> c.text.startsWith("starting a review") || REVIEW_REFUSED.containsMatchIn(c.text)
        else -> false
    }
}

/** A review's note, said aloud while one is followed. */
fun spokenReviewNote(c: OutputContent.Note): String? =
    c.text.takeIf { REVIEW_REFUSED.containsMatchIn(it) }?.removePrefix("/review: ")?.replaceFirstChar { it.uppercase() }
