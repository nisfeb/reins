package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent

/** A tool's input, diff or result in an export is clipped to this many characters. */
const val EXPORT_CLIP = 2_000

/** The details an export's header carries, in this order. */
private val HEADER_LABELS = listOf("Project", "Machine", "Agent", "Account", "Model", "Created", "Claude session")

/**
 * A session as markdown: a header from its [details], then each user turn
 * as a "You" section quoting it (with an image count), the agent's text as
 * written, each tool call as a collapsed details block with its input, diff
 * and result (clipped), and notes, mode and model changes in italics. A
 * user turn with a stamp (unix ms, by seq) heads its section with the time.
 */
fun sessionMarkdown(
    title: String, details: List<DetailRow>, log: List<Pair<Long, SessionEvent>>,
    stamps: Map<Long, Long> = emptyMap(),
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
): String {
    val results = toolResults(log)
    val parts = mutableListOf<String>()
    parts += "# $title"
    val header = HEADER_LABELS.mapNotNull { l -> details.firstOrNull { it.label == l }?.let { "- **$l:** ${it.value}" } }
    if (header.isNotEmpty()) parts += header.joinToString("\n")
    parts += "---"
    for ((seq, e) in log) {
        when (e) {
            is SessionEvent.Output -> when (val c = e.content) {
                is OutputContent.User -> {
                    parts += stamps[seq]?.let { "## You · ${clockTime(it / 1000, zone)}" } ?: "## You"
                    parts += c.text.lines().joinToString("\n") { "> $it".trimEnd() }
                    if (c.images > 0) parts += "[image ×${c.images}]"
                }
                is OutputContent.Text -> parts += c.text.trimEnd()
                is OutputContent.Tool -> parts += toolBlock(c.name, c.input, c.diff, results[c.id])
                is OutputContent.ToolUse -> parts += toolBlock(c.name, c.input, null, null)
                is OutputContent.Mode -> parts += "_mode: ${c.mode}_"
                is OutputContent.Model -> parts += "_model: ${modelLabelText(c.model)}_"
                is OutputContent.Note -> parts += "_${c.text}_"
                is OutputContent.Shell -> parts += "```\n${c.text.trimEnd()}\n```"
                is OutputContent.Subagent -> if (c.status != "running") parts += "_${subagentLine(c)}_"
                is OutputContent.Review -> if (c.status != "reviewing") parts += "_${reviewLine(c)}_\n\n${reviewMarkdown(c)}"
                is OutputContent.ToolResult, is OutputContent.Usage, is OutputContent.Raw, is OutputContent.Commands, is OutputContent.Turn,
                is OutputContent.Spend, is OutputContent.Label, is OutputContent.Checkpoint, is OutputContent.RewindPreview, is OutputContent.Rewound -> {}
            }
            is SessionEvent.PermissionRequest -> parts += "_asked to use ${e.tool}_"
            is SessionEvent.Status, is SessionEvent.Unknown -> {}
        }
    }
    return parts.joinToString("\n\n") + "\n"
}

private fun modelLabelText(m: String) = io.nisfeb.reins.reins.modelLabel(m)

/** A tool call as a collapsed block: its header, then input, diff and result. */
private fun toolBlock(name: String, input: String, diff: String?, result: OutputContent.ToolResult?): String {
    val summary = htmlEscape(toolHeader(name, input).removePrefix("● "))
    val inner = mutableListOf("<details>\n<summary>$summary</summary>", fenced(clip(input), "json"))
    diff?.let { inner += fenced(clip(it), "diff") }
    result?.let { r ->
        val shown = r.diff?.takeIf { diff == null }
        if (shown != null) inner += fenced(clip(shown), "diff")
        if (r.text.isNotBlank()) {
            inner += if (r.ok) "Result:" else "Failed:"
            inner += fenced(clip(r.text), "")
        }
    }
    inner += "</details>"
    return inner.joinToString("\n\n")
}

private fun clip(s: String): String = clipExport(s)

/** [s] cut at [EXPORT_CLIP] characters, never between the two halves of one character. */
fun clipExport(s: String): String {
    if (s.length <= EXPORT_CLIP) return s
    val end = if (s[EXPORT_CLIP - 1].isHighSurrogate()) EXPORT_CLIP - 1 else EXPORT_CLIP
    return s.take(end).trimEnd() + "\n… (clipped)"
}

/** [s] in a code fence longer than any run of backticks inside it. */
private fun fenced(s: String, lang: String): String {
    val longest = Regex("`+").findAll(s).maxOfOrNull { it.value.length } ?: 0
    val fence = "`".repeat(maxOf(3, longest + 1))
    return "$fence$lang\n${s.trimEnd('\n')}\n$fence"
}

private fun htmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

/** Sharing text out of the app: the share sheet, a file, or (where neither) the clipboard. */
interface ShareOut {
    /** What went wrong with the last share or save, to show; null when nothing did. */
    val failure: kotlinx.coroutines.flow.StateFlow<String?>
    fun clearFailure()
    /** Hand [text] to the platform's share sheet; desktop copies it. */
    fun share(subject: String, text: String)
    /** Save [text] as a file named [fileName] where the user picks. */
    fun save(fileName: String, text: String)
}

/** The platform's [ShareOut], for this composition. */
@Composable
expect fun rememberShareOut(): ShareOut

/** The share-out the session screen provides to its message menus. */
val LocalShareOut = staticCompositionLocalOf<ShareOut?> { null }

/** A file name for a session's export: its title, safe for any file system. */
fun exportFileName(title: String): String =
    title.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifBlank { "session" }.take(80) + ".md"
