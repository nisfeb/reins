package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
    data class Code(val text: String) : MdBlock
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

/** A table starts where a line with a pipe sits over a delimiter row. */
private fun isTableStart(lines: List<String>, i: Int): Boolean =
    i + 1 < lines.size &&
        lines[i].contains('|') &&
        lines[i + 1].contains('-') &&
        TABLE_SEPARATOR.matches(lines[i + 1].trim())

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
            trimmed.startsWith("```") -> {
                flushPara()
                val sb = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    sb.append(lines[i]).append('\n')
                    i++
                }
                if (i < lines.size) i++ // consume the closing fence
                out.add(MdBlock.Code(sb.toString().trimEnd('\n')))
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
            trimmed.startsWith("#") -> {
                flushPara()
                val level = trimmed.takeWhile { it == '#' }.length
                out.add(MdBlock.Heading(level.coerceIn(1, 6), trimmed.dropWhile { it == '#' }.trim()))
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
            else -> {
                if (para.isNotEmpty()) para.append(' ')
                para.append(line.trim())
            }
        }
        i++
    }
    flushPara()
    return out
}

/** Blue and underlined, the link style talon uses in chat. */
private val LINK_SPAN = SpanStyle(
    color = Color(0xFF2962FF),
    textDecoration = TextDecoration.Underline,
)

/** Inline `code`, **bold**, *italic* and `[label](url)` within one block. */
internal fun inlineAnnotated(text: String, codeBg: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end == -1) {
                    append(text.substring(i)); i = text.length
                } else {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(i + 2, end)) }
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
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                }
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end == -1) {
                    append(text.substring(i)); i = text.length
                } else {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                }
            }
            text[i] == '[' -> {
                // `[label](url)`. The label ends at the ']' that balances
                // this '[', and a '(' must follow it at once. Otherwise a
                // bare `[1]` would swallow text up to a later real link.
                var depth = 1
                var close = -1
                var j = i + 1
                while (j < text.length) {
                    when (text[j]) {
                        '[' -> depth++
                        ']' -> { depth--; if (depth == 0) { close = j; break } }
                    }
                    j++
                }
                val isLink = close != -1 && text.startsWith("](", close)
                val end = if (isLink) text.indexOf(')', close + 2) else -1
                if (end == -1) {
                    append(text[i]); i++
                } else {
                    withLink(
                        LinkAnnotation.Url(
                            url = text.substring(close + 2, end),
                            styles = TextLinkStyles(style = LINK_SPAN),
                        ),
                    ) { append(text.substring(i + 1, close)) }
                    i = end + 1
                }
            }
            else -> {
                append(text[i]); i++
            }
        }
    }
}

/** The text of one block's inline markup, with the markers gone. */
private fun inlinePlain(text: String): String = inlineAnnotated(text, Color.Unspecified).text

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
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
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
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            DisableSelection {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Text(
                        "Copy",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { clipboard.setText(AnnotatedString(code)) }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Text(
                    code,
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
 * row with bold text.
 */
@Composable
private fun TableBlock(table: MdBlock.Table, codeBg: Color) {
    val cols = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
    val outline = MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, outline, RoundedCornerShape(8.dp)),
    ) {
        TableRow(table.header, cols, header = true, outline = outline, codeBg = codeBg)
        table.rows.forEach { row ->
            HorizontalDivider(color = outline)
            TableRow(row, cols, header = false, outline = outline, codeBg = codeBg)
        }
    }
}

/** One table row. IntrinsicSize.Min lets dividers span the tallest cell. */
@Composable
private fun TableRow(cells: List<String>, cols: Int, header: Boolean, outline: Color, codeBg: Color) {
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
                text = inlineAnnotated(cells.getOrElse(c) { "" }, codeBg),
                style = MaterialTheme.typography.bodyMedium.let {
                    if (header) it.copy(fontWeight = FontWeight.Bold) else it
                },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}
