package io.nisfeb.reins

import io.nisfeb.reins.ui.MdBlock
import io.nisfeb.reins.ui.markdownToPlainText
import io.nisfeb.reins.ui.parseMarkdownBlocks
import org.junit.Test
import kotlin.test.assertEquals

/** Pure tests for the markdown block parser and the plain-text flattener. */
class MarkdownTextTest {

    @Test
    fun paragraphsJoinLinesAndSplitOnBlankLines() {
        assertEquals(
            listOf(MdBlock.Paragraph("one two"), MdBlock.Paragraph("three")),
            parseMarkdownBlocks("one\ntwo\n\nthree"),
        )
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
                MdBlock.Code("val x = 1\n  **not bold**"),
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
            listOf(MdBlock.Paragraph("a | b c | d")),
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
}
