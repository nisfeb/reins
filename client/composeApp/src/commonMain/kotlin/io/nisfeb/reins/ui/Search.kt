package io.nisfeb.reins.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent

/** One match in the transcript: its line (an item of the list) and where it starts in that line's text. */
data class SearchHit(val line: Int, val start: Int)

/** Where [query] occurs in [text], case-insensitively and without overlaps. */
private fun hitStarts(text: String, query: String): List<Int> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val out = mutableListOf<Int>()
    var i = text.indexOf(q, 0, ignoreCase = true)
    while (i >= 0) { out.add(i); i = text.indexOf(q, i + q.length, ignoreCase = true) }
    return out
}

/** Every match of [query] in [texts] (one per transcript line), in order, several per line where they are. */
fun findHits(texts: List<String>, query: String): List<SearchHit> =
    texts.flatMapIndexed { line, t -> hitStarts(t, query).map { SearchHit(line, it) } }

/** How many times [query] occurs in [text]: the hits a collapsed tool hides. */
fun hitCount(text: String, query: String): Int = hitStarts(text, query).size

/** The next (or previous) hit from [index] among [count], wrapping around; -1 when there are none. */
fun stepHit(index: Int, count: Int, forward: Boolean): Int = when {
    count <= 0 -> -1
    index < 0 -> if (forward) 0 else count - 1
    forward -> (index + 1) % count
    else -> (index - 1 + count) % count
}

/** [text] with every match of [query] given [style] on top of its own. */
fun highlightHits(text: AnnotatedString, query: String, style: SpanStyle): AnnotatedString {
    val starts = hitStarts(text.text, query)
    if (starts.isEmpty()) return text
    val len = query.trim().length
    return AnnotatedString.Builder(text).apply { starts.forEach { addStyle(style, it, it + len) } }.toAnnotatedString()
}

/** What a tool's result holds for search: its text and its diff. */
fun toolResultText(result: OutputContent.ToolResult?, tool: OutputContent.Tool): String =
    listOfNotNull(result?.diff ?: tool.diff, result?.text).joinToString("\n")

/**
 * The text a transcript line reads as, for search: markdown as it renders,
 * a user turn with its prompt mark, notes and statuses as their dim lines.
 * A tool call is its header; its result counts only when [expanded] holds it.
 */
fun searchText(e: SessionEvent, results: Map<String, OutputContent.ToolResult>, expanded: Set<String>): String = when (e) {
    is SessionEvent.Output -> when (val c = e.content) {
        is OutputContent.User -> "› ${c.text}"
        is OutputContent.Text -> markdownToPlainText(c.text)
        is OutputContent.Note -> "· ${c.text}"
        is OutputContent.Tool -> toolHeader(c.name, c.input) +
            if (c.id in expanded) toolResultText(results[c.id], c).let { if (it.isEmpty()) "" else "\n$it" } else ""
        is OutputContent.ToolUse -> toolLine(c.name, c.input)
        is OutputContent.ToolResult -> "  ⎿ ${c.text.lineSequence().firstOrNull().orEmpty()}"
        is OutputContent.Mode -> "· mode: ${io.nisfeb.reins.reins.modeLabel(c.mode)}"
        is OutputContent.Model -> "· model: ${io.nisfeb.reins.reins.modelLabel(c.model)}"
        is OutputContent.Raw -> "· ${c.json}"
        is OutputContent.Turn -> ""
        is OutputContent.Shell -> c.text
        is OutputContent.Subagent -> subagentLine(c)
        is OutputContent.Review -> "${reviewLine(c)}\n${reviewMarkdown(c)}"
        is OutputContent.Usage -> ""
        is OutputContent.Commands -> "" // hidden from the transcript
        is OutputContent.Spend -> ""
        is OutputContent.Label -> ""
        is OutputContent.Checkpoint, is OutputContent.RewindPreview, is OutputContent.Rewound -> "" // the rewind dialog's
    }
    is SessionEvent.Status -> if (io.nisfeb.reins.reins.isSignalStatus(e)) "" else "· ${e.detail.ifBlank { e.status }}"
    is SessionEvent.PermissionRequest -> ""
    is SessionEvent.Unknown -> ""
}

/** The search in force for the text below: matches of [query] get [style]. */
data class SearchMark(val query: String, val style: SpanStyle)

/** Set around a transcript line while a search is open; null otherwise. */
val LocalSearchMark = compositionLocalOf<SearchMark?> { null }

/** [text] highlighted for the search in force, if any. */
fun SearchMark?.mark(text: AnnotatedString): AnnotatedString =
    if (this == null) text else highlightHits(text, query, style)
