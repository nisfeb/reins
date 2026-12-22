package io.nisfeb.reins

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import io.nisfeb.reins.ui.MdBlock
import io.nisfeb.reins.ui.highlightCode
import io.nisfeb.reins.ui.inlineAnnotated
import io.nisfeb.reins.ui.markdownToPlainText
import io.nisfeb.reins.ui.parseMarkdownBlocks
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pure tests for the markdown block parser and the plain-text flattener. */
class MarkdownTextTest {

    @Test
    fun paragraphsJoinLinesAndSplitOnBlankLines() {
        assertEquals(
            listOf(MdBlock.Paragraph("one\ntwo"), MdBlock.Paragraph("three")),
            parseMarkdownBlocks("one\ntwo\n\nthree"),
        )
    }

    @Test
    fun highlightCodeKeepsTheTextAndColoursTokens() {
        val src = """val x = "hi" // note 42"""
        val hl = highlightCode(src, string = Color.Green, comment = Color.Gray, number = Color.Cyan)
        // every character is preserved, in order (the substring walk must not drop any)
        assertEquals(src, hl.text)
        // the string, the comment and the number each get a span
        assertTrue(hl.spanStyles.size >= 2)
    }

    @Test
    fun highlightCodeSurvivesLongQuotedRunsOnASmallStack() {
        // Quotes far apart, or a string packed with escapes, used to recurse
        // once per character in java.util.regex and throw StackOverflowError
        // on the UI thread, which crashed the app while drawing the message.
        val src = "it's" + " word".repeat(20_000) + " don't \"" + "\\n".repeat(20_000) + "\""
        var out: String? = null
        val t = Thread(null, { out = highlightCode(src, Color.Green, Color.Gray, Color.Cyan).text }, "small-stack", 512L * 1024)
        t.start()
        t.join()
        assertEquals(src, out)
    }

    @Test
    fun headingsBulletsAndOrderedItemsKeepTheirNumbers() {
        val src = "## Title\n- a\n* b\n3. c\n7) d"
        assertEquals(
            listOf(
                MdBlock.Heading(2, "Title"),
                MdBlock.Bullet("a"),
                MdBlock.Bullet("b"),
                MdBlock.Ordered(3, "c"),
                MdBlock.Ordered(7, "d"),
            ),
            parseMarkdownBlocks(src),
        )
    }

    @Test
    fun fencedCodeKeepsItsLinesVerbatim() {
        val src = "before\n```kotlin\nval x = 1\n  **not bold**\n```\nafter"
        assertEquals(
            listOf(
                MdBlock.Paragraph("before"),
                MdBlock.Code("val x = 1\n  **not bold**", "kotlin"),
                MdBlock.Paragraph("after"),
            ),
            parseMarkdownBlocks(src),
        )
    }

    @Test
    fun unclosedFenceRunsToTheEnd() {
        assertEquals(listOf(MdBlock.Code("a\nb")), parseMarkdownBlocks("```\na\nb"))
    }

    @Test
    fun gfmTableParsesHeaderAndRows() {
        val src = "intro\n| Name | Qty |\n|:-----|----:|\n| apple | 3 |\n| pear | 10 |\n\nend"
        assertEquals(
            listOf(
                MdBlock.Paragraph("intro"),
                MdBlock.Table(
                    header = listOf("Name", "Qty"),
                    rows = listOf(listOf("apple", "3"), listOf("pear", "10")),
                ),
                MdBlock.Paragraph("end"),
            ),
            parseMarkdownBlocks(src),
        )
    }

    @Test
    fun tableWithoutOuterPipesStillParses() {
        val src = "a | b\n--- | ---\n1 | 2"
        assertEquals(
            listOf(MdBlock.Table(listOf("a", "b"), listOf(listOf("1", "2")))),
            parseMarkdownBlocks(src),
        )
    }

    @Test
    fun pipeLineWithoutSeparatorIsJustAParagraph() {
        assertEquals(
            listOf(MdBlock.Paragraph("a | b\nc | d")),
            parseMarkdownBlocks("a | b\nc | d"),
        )
    }

    @Test
    fun plainTextStripsInlineMarkup() {
        assertEquals(
            "bold and italic and code and label",
            markdownToPlainText("**bold** and *italic* and `code` and [label](https://x.io)"),
        )
    }

    @Test
    fun plainTextDropsFencesAndKeepsCode() {
        assertEquals(
            "run this:\n\nls -la\necho **hi**",
            markdownToPlainText("run this:\n\n```sh\nls -la\necho **hi**\n```"),
        )
    }

    @Test
    fun plainTextKeepsListStructureAndHeadings() {
        assertEquals(
            "Plan\n\n- one\n- two\n3. three",
            markdownToPlainText("# Plan\n- **one**\n- two\n\n3. three"),
        )
    }

    @Test
    fun plainTextTurnsTablesIntoTabSeparatedCells() {
        assertEquals(
            "Name\tQty\napple\t3",
            markdownToPlainText("| Name | Qty |\n|---|---|\n| **apple** | 3 |"),
        )
    }

    // Fix round 1.

    private fun inline(md: String) = inlineAnnotated(md, Color.Gray)

    /** True when some span with [pred] covers [start, end) of [a]. */
    private fun covered(a: AnnotatedString, start: Int, end: Int, pred: (androidx.compose.ui.text.SpanStyle) -> Boolean) =
        a.spanStyles.any { it.start <= start && it.end >= end && pred(it.item) }

    private fun links(a: AnnotatedString) =
        a.getLinkAnnotations(0, a.length).map { (it.item as LinkAnnotation.Url).url }

    @Test
    fun boldAroundInlineCodeIsBoldMonospace() {
        val a = inline("**`code`**")
        assertEquals("code", a.text)
        assert(covered(a, 0, 4) { it.fontWeight == FontWeight.Bold })
        assert(covered(a, 0, 4) { it.fontFamily == FontFamily.Monospace })
    }

    @Test
    fun boldAroundLinkIsABoldLink() {
        val a = inline("**[a](https://u.io)**")
        assertEquals("a", a.text)
        assert(covered(a, 0, 1) { it.fontWeight == FontWeight.Bold })
        assertEquals(listOf("https://u.io"), links(a))
    }

    @Test
    fun italicInsideBoldClosesOnTripleStar() {
        val a = inline("**bold *it***")
        assertEquals("bold it", a.text)
        assert(covered(a, 0, 7) { it.fontWeight == FontWeight.Bold })
        assert(covered(a, 5, 7) { it.fontStyle == FontStyle.Italic })
    }

    @Test
    fun tripleStarIsBoldItalic() {
        val a = inline("***x*** y")
        assertEquals("x y", a.text)
        assert(covered(a, 0, 1) { it.fontWeight == FontWeight.Bold })
        assert(covered(a, 0, 1) { it.fontStyle == FontStyle.Italic })
    }

    @Test
    fun plainTextStripsNestedMarkup() {
        assertEquals(
            "code a bold it x",
            markdownToPlainText("**`code`** **[a](https://u.io)** **bold *it*** ***x***"),
        )
    }

    @Test
    fun plainTextKeepsSoftLineBreaks() {
        assertEquals("Key: a\nKey: b\n\nnext", markdownToPlainText("Key: a\nKey: b\n\nnext"))
    }

    @Test
    fun headingNeedsSpaceAfterHashes() {
        assertEquals(
            listOf(MdBlock.Paragraph("#tag here\n#1 priority"), MdBlock.Heading(3, "Three")),
            parseMarkdownBlocks("#tag here\n#1 priority\n### Three"),
        )
    }

    @Test
    fun loneDashUnderPipeLineIsNotATable() {
        assertEquals(listOf(MdBlock.Paragraph("x | y\n-")), parseMarkdownBlocks("x | y\n-"))
        assertEquals(listOf(MdBlock.Paragraph("x | y\n---")), parseMarkdownBlocks("x | y\n---"))
    }

    @Test
    fun oneLineTripleBacktickIsInlineCode() {
        assertEquals(
            listOf(MdBlock.Paragraph("run ```ls -la``` now\nnext")),
            parseMarkdownBlocks("run ```ls -la``` now\nnext"),
        )
        assertEquals(
            listOf(MdBlock.Paragraph("```ls```"), MdBlock.Paragraph("after")),
            parseMarkdownBlocks("```ls```\n\nafter"),
        )
        assertEquals("ls -la", inline("```ls -la```").text)
    }

    @Test
    fun onlyWebAndMailLinksAreClickable() {
        assertEquals(listOf("mailto:a@b.c"), links(inline("[m](mailto:a@b.c)")))
        val js = inline("[x](javascript:alert(1))")
        assertEquals(emptyList(), links(js))
        assertEquals("x", js.text)
    }

    @Test
    fun linkUrlKeepsBalancedParentheses() {
        val a = inline("[w](https://en.wikipedia.org/wiki/Foo_(bar)) end")
        assertEquals("w end", a.text)
        assertEquals(listOf("https://en.wikipedia.org/wiki/Foo_(bar)"), links(a))
    }
}
