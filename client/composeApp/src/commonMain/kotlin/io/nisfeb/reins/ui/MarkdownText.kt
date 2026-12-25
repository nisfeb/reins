package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * A small markdown renderer for agent output. Ported from talon's
 * ui/MarkdownText.kt, with GFM tables and a copyable, sideways
 * scrolling code block added. It is not full CommonMark: no nested
 * lists and no reference links. A real parser would be a dependency
 * we do not want.
 */

/** One block-level markdown element. */
internal sealed interface MdBlock {
    data class Code(val text: String, val lang: String = "") : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Bullet(val text: String) : MdBlock
    data class Ordered(val number: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
}

/** `1. item` or `12) item`. The number is kept, not renumbered. */
private val ORDERED_ITEM = Regex("""^(\d{1,9})[.)]\s+(.*)$""")

/** A GFM table delimiter row, such as `|:---|---:|` or `--- | ---`. */
private val TABLE_SEPARATOR = Regex("""^\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?$""")

/** Split one table line into trimmed cells. Outer pipes are optional. */
private fun tableCells(line: String): List<String> {
    var t = line.trim()
    if (t.startsWith("|")) t = t.drop(1)
    if (t.endsWith("|")) t = t.dropLast(1)
    return t.split("|").map { it.trim() }
}

/**
 * A table starts where a line with a pipe sits over a delimiter row with
 * the same number of cells. The delimiter needs a pipe or at least three
 * dashes, so a lone `-` under prose never makes a table.
 */
private fun isTableStart(lines: List<String>, i: Int): Boolean {
    if (i + 1 >= lines.size || !lines[i].contains('|')) return false
    val sep = lines[i + 1].trim()
    if (!sep.contains('-') || !TABLE_SEPARATOR.matches(sep)) return false
    if (!sep.contains('|') && sep.count { it == '-' } < 3) return false
    return tableCells(sep).size == tableCells(lines[i]).size
}

/** `# Title` up to `###### Title`. The hashes need a space after them. */
private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")

/** Split markdown source into block-level elements. Pure. */
internal fun parseMarkdownBlocks(src: String): List<MdBlock> {
    val out = ArrayList<MdBlock>()
    val lines = src.replace("\r\n", "\n").split("\n")
    val para = StringBuilder()
    fun flushPara() {
        val t = para.toString().trim()
        if (t.isNotEmpty()) out.add(MdBlock.Paragraph(t))
        para.setLength(0)
    }
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        when {
            // A fence opens only when the line does not close it again;
            // ```ls``` on one line is inline code in a paragraph.
            trimmed.startsWith("```") && trimmed.indexOf("```", 3) == -1 -> {
                flushPara()
                val lang = trimmed.removePrefix("```").trim().substringBefore(' ')
                val sb = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    sb.append(lines[i]).append('\n')
                    i++
                }
                if (i < lines.size) i++ // consume the closing fence
                out.add(MdBlock.Code(sb.toString().trimEnd('\n'), lang))
                continue
            }
            isTableStart(lines, i) -> {
                flushPara()
                val header = tableCells(line)
                val rows = ArrayList<List<String>>()
                i += 2
                while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) {
                    rows.add(tableCells(lines[i]))
                    i++
                }
                out.add(MdBlock.Table(header, rows))
                continue
            }
            HEADING.matches(trimmed.trimEnd()) -> {
                flushPara()
                val m = HEADING.matchEntire(trimmed.trimEnd())!!
                out.add(MdBlock.Heading(m.groupValues[1].length, m.groupValues[2].trim()))
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                flushPara()
                out.add(MdBlock.Bullet(trimmed.drop(2).trim()))
            }
            // Ordered items get their own branch. Otherwise the paragraph
            // branch would join them into one run-on line.
            ORDERED_ITEM.matchEntire(trimmed) != null -> {
                flushPara()
                val m = ORDERED_ITEM.matchEntire(trimmed)!!
                out.add(
                    MdBlock.Ordered(
                        number = m.groupValues[1].toIntOrNull() ?: 1,
                        text = m.groupValues[2].trim(),
                    ),
                )
            }
            trimmed.isBlank() -> flushPara()
            // Soft breaks stay line breaks. Agent output is often
            // "Key: value" lines or logs, which must not run together.
            else -> {
                if (para.isNotEmpty()) para.append('\n')
                para.append(line.trim())
            }
        }
        i++
    }
    flushPara()
    return out
}

/** Underlined, in the theme's link colour. */
private fun linkSpan(link: Color) = SpanStyle(color = link, textDecoration = TextDecoration.Underline)

/** Inline `code`, **bold**, *italic* and `[label](url)` within one block. */
internal fun inlineAnnotated(text: String, codeBg: Color, link: Color = Color.Unspecified): AnnotatedString =
    buildAnnotatedString { appendInline(text, codeBg, link) }

// Strings, // line comments, and numbers: the few tokens that mean the same
// across languages. Keywords are deliberately left out, since they differ by
// language (hoon vs kotlin vs python) and colouring the wrong ones looks worse.
// The string bodies are unrolled and possessive (`*+`): java.util.regex
// recurses once per repetition of a group like `(?:\\.|[^"\\])*`, so a long
// quoted run overflowed the UI thread's stack and crashed the app.
private val CODE_TOKEN = Regex(""""[^"\\]*+(?:\\.[^"\\]*+)*+"|'[^'\\]*+(?:\\.[^'\\]*+)*+'|//[^\n]*|\b\d[\d._]*\b""")

/** Light syntax colour for a code block: strings, line comments and numbers. */
fun highlightCode(code: String, string: Color, comment: Color, number: Color): AnnotatedString =
    buildAnnotatedString {
        var last = 0
        for (m in CODE_TOKEN.findAll(code)) {
            append(code.substring(last, m.range.first))
            val tok = m.value
            val color = when {
                tok.startsWith("//") -> comment
                tok.first() == '"' || tok.first() == '\'' -> string
                else -> number
            }
            withStyle(SpanStyle(color = color)) { append(tok) }
            last = m.range.last + 1
        }
        append(code.substring(last))
    }

/**
 * The closing `**` for a bold run opened at [from]. A candidate is taken
 * only when the body holds an even number of stars, so the inner italic
 * in `**bold *it***` closes before the bold does.
 */
private fun boldClose(text: String, from: Int): Int {
    var e = text.indexOf("**", from)
    while (e != -1) {
        if (text.substring(from, e).count { it == '*' } % 2 == 0) return e
        e = text.indexOf("**", e + 1)
    }
    return -1
}

/**
 * Appends [text] with its inline markup applied. Emphasis and link
 * bodies recurse, so markup nests: **`code`**, **[a](u)**, ***x***.
 */
private fun AnnotatedString.Builder.appendInline(text: String, codeBg: Color, linkColor: Color) {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("***", i) && text.indexOf("***", i + 3) > i + 3 -> {
                val end = text.indexOf("***", i + 3)
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)) {
                    appendInline(text.substring(i + 3, end), codeBg, linkColor)
                }
                i = end + 3
            }
            text.startsWith("**", i) -> {
                val end = boldClose(text, i + 2)
                if (end == -1) {
                    append("**"); i += 2
                } else {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        appendInline(text.substring(i + 2, end), codeBg, linkColor)
                    }
                    i = end + 2
                }
            }
            text[i] == '*' -> {
                // A single star is italic only when the stars hug the text,
                // so `*word*` italicizes and the stars in `2 * 3 * 4` stay.
                val end = text.indexOf('*', i + 1)
                val opens = end > i + 1 &&
                    !text[i + 1].isWhitespace() && !text[end - 1].isWhitespace()
                if (!opens) {
                    append(text[i]); i++
                } else {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        appendInline(text.substring(i + 1, end), codeBg, linkColor)
                    }
                    i = end + 1
                }
            }
            text[i] == '`' -> {
                // A code span closes on a run of as many backticks as
                // opened it, so ```ls``` on one line is inline code too.
                val run = text.substring(i).takeWhile { it == '`' }
                val end = text.indexOf(run, i + run.length)
                if (end == -1) {
                    append(run); i += run.length
                } else {
                    val code = text.substring(i + run.length, end)
                    val link = codeSpanLink(code)
                    if (link != null) {
                        withLink(LinkAnnotation.Url(url = link, styles = TextLinkStyles(style = linkSpan(linkColor)))) {
                            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(code) }
                        }
                    } else {
                        withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(code) }
                    }
                    i = end + run.length
                }
            }
            text.startsWith("[[", i) && text.indexOf("]]", i + 2) > i + 2 &&
                wikiLink(text.substring(i + 2, text.indexOf("]]", i + 2))) != null -> {
                // `[[page]]` or `[[page|label]]`: a lattice wiki page
                val end = text.indexOf("]]", i + 2)
                val (link, label) = wikiLink(text.substring(i + 2, end))!!
                withLink(LinkAnnotation.Url(url = link, styles = TextLinkStyles(style = linkSpan(linkColor)))) { append(label) }
                i = end + 2
            }
            text[i] == '[' -> {
                // `[label](url)`. The label ends at the ']' that balances
                // this '[', and a '(' must follow it at once. Otherwise a
                // bare `[1]` would swallow text up to a later real link.
                val close = balancedClose(text, i, '[', ']')
                val isLink = close != -1 && text.startsWith("](", close)
                // The URL may hold balanced parentheses, as in Foo_(bar).
                val end = if (isLink) balancedClose(text, close + 1, '(', ')') else -1
                if (end == -1) {
                    append(text[i]); i++
                } else {
                    val url = text.substring(close + 2, end)
                    val label = text.substring(i + 1, close)
                    // a web or urb address, or a wiki page name as the target
                    val target = if (SAFE_LINK.containsMatchIn(url)) url else codeSpanLink(url)
                    if (target != null) {
                        withLink(LinkAnnotation.Url(url = target, styles = TextLinkStyles(style = linkSpan(linkColor)))) {
                            appendInline(label, codeBg, linkColor)
                        }
                    } else {
                        appendInline(label, codeBg, linkColor)
                    }
                    i = end + 1
                }
            }
            else -> {
                // a bare address or page name: http(s)://, urb://, reports/...
                val bare = if (text[i] in "hHurpsn") bareLinkAt(text, i) else null
                if (bare != null) {
                    val (link, len) = bare
                    withLink(LinkAnnotation.Url(url = link, styles = TextLinkStyles(style = linkSpan(linkColor)))) {
                        append(text.substring(i, i + len))
                    }
                    i += len
                } else {
                    append(text[i]); i++
                }
            }
        }
    }
}

/** Index of the [close] that balances the [open] at [from], or -1. */
private fun balancedClose(text: String, from: Int, open: Char, close: Char): Int {
    var depth = 0
    for (j in from until text.length) {
        when (text[j]) {
            open -> depth++
            close -> { depth--; if (depth == 0) return j }
        }
    }
    return -1
}

/** The text of one block's inline markup, with the markers gone. */
internal fun inlinePlain(text: String): String = inlineAnnotated(text, Color.Unspecified).text

/**
 * Markdown flattened to plain text, for "Copy text". Emphasis markers,
 * code fences and link targets go; list markers stay so a list still
 * reads as one. Table rows become tab separated cells.
 */
fun markdownToPlainText(md: String): String {
    val sb = StringBuilder()
    var prev: MdBlock? = null
    for (block in parseMarkdownBlocks(md)) {
        if (prev != null) {
            val listRun = prev.isListItem() && block.isListItem()
            sb.append(if (listRun) "\n" else "\n\n")
        }
        when (block) {
            is MdBlock.Code -> sb.append(block.text)
            is MdBlock.Heading -> sb.append(inlinePlain(block.text))
            is MdBlock.Bullet -> sb.append("- ").append(inlinePlain(block.text))
            is MdBlock.Ordered -> sb.append(block.number).append(". ").append(inlinePlain(block.text))
            is MdBlock.Paragraph -> sb.append(inlinePlain(block.text))
            is MdBlock.Table -> sb.append(
                (listOf(block.header) + block.rows).joinToString("\n") { row ->
                    row.joinToString("\t") { inlinePlain(it) }
                },
            )
        }
        prev = block
    }
    return sb.toString()
}

private fun MdBlock.isListItem() = this is MdBlock.Bullet || this is MdBlock.Ordered

/** Renders markdown [text]. Ported from talon's MarkdownText. */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    // Translucent so a text-selection highlight beneath the span shows
    // through. An opaque code background is painted over the selection,
    // which hid it entirely on inline code and code blocks.
    val codeBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    val search = LocalSearchMark.current
    val link = MaterialTheme.colorScheme.secondary
    fun inlineAnnotated(t: String, bg: Color) = search.mark(io.nisfeb.reins.ui.inlineAnnotated(t, bg, link))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Code -> CodeBlock(block.text)
                is MdBlock.Table -> TableBlock(block, codeBg)
                is MdBlock.Heading -> Text(
                    inlineAnnotated(block.text, codeBg),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.titleMedium
                        2 -> MaterialTheme.typography.titleSmall
                        else -> MaterialTheme.typography.bodyLarge
                    },
                    fontWeight = FontWeight.Bold,
                )
                is MdBlock.Bullet -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("•", style = MaterialTheme.typography.bodyLarge)
                    Text(inlineAnnotated(block.text, codeBg), style = MaterialTheme.typography.bodyLarge)
                }
                is MdBlock.Ordered -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // The author's own number, so "3." after a break stays 3.
                    Text("${block.number}.", style = MaterialTheme.typography.bodyLarge)
                    Text(inlineAnnotated(block.text, codeBg), style = MaterialTheme.typography.bodyLarge)
                }
                is MdBlock.Paragraph -> Text(
                    inlineAnnotated(block.text, codeBg),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

/**
 * Monospace on a rounded surface, as talon's chat code block. Long lines
 * scroll sideways instead of wrapping. A small "Copy" puts the code on
 * the clipboard; it is kept out of text selection.
 */
@Composable
private fun CodeBlock(code: String) {
    val clipboard = LocalClipboardManager.current
    // Translucent (see MarkdownText) so a selection over the block reads.
    val blockBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    Surface(color = blockBg, shape = CornerSoft) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            DisableSelection {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        "Copy",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(CornerSoft)
                            .clickable { clipboard.setText(AnnotatedString(code)) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Text(
                    LocalSearchMark.current.mark(highlightCode(
                        code,
                        string = MaterialTheme.colorScheme.primary,
                        comment = MaterialTheme.colorScheme.onSurfaceVariant,
                        number = MaterialTheme.colorScheme.tertiary,
                    )),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * A GFM table styled as talon's chat table (StoryRenderer.StoryTableRow):
 * a rounded outline, dividers between rows and cells, and a tinted header
 * row with bold text. Columns share the width but never shrink below
 * [MIN_COLUMN]; a table too wide for that scrolls sideways.
 */
@Composable
private fun TableBlock(table: MdBlock.Table, codeBg: Color) {
    val cols = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
    if (cols == 0) return
    val outline = MaterialTheme.colorScheme.outlineVariant
    BoxWithConstraints {
        // Room left for cells once the dividers and border are drawn.
        val cellRoom = maxWidth - (cols - 1).dp - 2.dp
        val colWidth = maxOf(MIN_COLUMN, cellRoom / cols)
        Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Column(
                modifier = Modifier
                    .width(colWidth * cols + (cols - 1).dp + 2.dp)
                    .clip(CornerSoft)
                    .border(1.dp, outline, CornerSoft),
            ) {
                TableRow(table.header, cols, colWidth, header = true, outline = outline, codeBg = codeBg)
                table.rows.forEach { row ->
                    HorizontalDivider(color = outline)
                    TableRow(row, cols, colWidth, header = false, outline = outline, codeBg = codeBg)
                }
            }
        }
    }
}

/** The narrowest a table column gets before the table scrolls. */
private val MIN_COLUMN = 120.dp

/** One table row. IntrinsicSize.Min lets dividers span the tallest cell. */
@Composable
private fun TableRow(
    cells: List<String>,
    cols: Int,
    colWidth: Dp,
    header: Boolean,
    outline: Color,
    codeBg: Color,
) {
    val rowBg = if (header) MaterialTheme.colorScheme.surfaceVariant else Color.Unspecified
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .height(IntrinsicSize.Min),
    ) {
        for (c in 0 until cols) {
            if (c > 0) VerticalDivider(color = outline)
            Text(
                text = LocalSearchMark.current.mark(inlineAnnotated(cells.getOrElse(c) { "" }, codeBg, MaterialTheme.colorScheme.secondary)),
                style = MaterialTheme.typography.bodyMedium.let {
                    if (header) it.copy(fontWeight = FontWeight.Bold) else it
                },
                modifier = Modifier
                    .width(colWidth)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}
