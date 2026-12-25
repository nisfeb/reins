package io.nisfeb.reins

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.graphics.Color
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SearchHit
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.findHits
import io.nisfeb.reins.ui.highlightHits
import io.nisfeb.reins.ui.hitCount
import io.nisfeb.reins.ui.searchText
import io.nisfeb.reins.ui.stepHit
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TranscriptSearchTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun hitsAreCaseInsensitiveAndManyPerLine() {
        assertEquals(listOf(SearchHit(0, 0), SearchHit(0, 8), SearchHit(2, 4)),
            findHits(listOf("Fix it, fix it", "nothing", "the FIX"), "fix"))
        assertEquals(emptyList(), findHits(listOf("abc"), ""))
        assertEquals(emptyList(), findHits(listOf("abc"), "   "))
        assertEquals(listOf(SearchHit(0, 0), SearchHit(0, 2)), findHits(listOf("aaaa"), "aa"))   // not overlapping
    }

    @Test
    fun markdownIsSearchedAsItReads() {
        val text = searchText(SessionEvent.Output(OutputContent.Text("**bold** and `bold` [bold](https://x.io)")), emptyMap(), emptySet())
        assertEquals("bold and bold bold", text)
        assertEquals(3, findHits(listOf(text), "BOLD").size)
        assertEquals("run it", searchText(SessionEvent.Output(OutputContent.User("run it")), emptyMap(), emptySet()))
        assertEquals("resumed", searchText(SessionEvent.Output(OutputContent.Note("resumed")), emptyMap(), emptySet()))
    }

    @Test
    fun aCollapsedToolHidesItsResultButCountsIt() {
        val tool = SessionEvent.Output(OutputContent.Tool("t1", "Bash", """{"command":"ls"}"""))
        val results = mapOf("t1" to OutputContent.ToolResult("t1", true, "match one\nmatch two", false))
        assertEquals("Ran a command: ls", searchText(tool, results, emptySet()))
        assertEquals(2, hitCount("match one\nmatch two", "MATCH"))
        assertEquals("Ran a command: ls\nmatch one\nmatch two", searchText(tool, results, setOf("t1")))
    }

    @Test
    fun navigationWrapsAround() {
        assertEquals(1, stepHit(0, 3, forward = true))
        assertEquals(0, stepHit(2, 3, forward = true))
        assertEquals(2, stepHit(0, 3, forward = false))
        assertEquals(-1, stepHit(0, 0, forward = true))
        assertEquals(0, stepHit(-1, 3, forward = true))
    }

    @Test
    fun highlightsMarkEachHit() {
        val style = SpanStyle(background = Color.Yellow)
        val out = highlightHits(AnnotatedString("a Cat and a cat"), "cat", style)
        assertEquals(listOf(2 to 5, 12 to 15), out.spanStyles.filter { it.item == style }.map { it.start to it.end })
        assertEquals(AnnotatedString("plain"), highlightHits(AnnotatedString("plain"), "", style))
    }

    private fun longLog(): List<Pair<Long, SessionEvent>> =
        listOf(0L to SessionEvent.Output(OutputContent.Text("the needle is here"))) +
            (1L..60L).map { it to SessionEvent.Output(OutputContent.Text("filler line $it " + "word ".repeat(20))) } +
            listOf(61L to SessionEvent.Output(OutputContent.Text("another needle at the end")))

    @Test
    fun searchingJumpsToTheMatch() = runComposeUiTest {
        setContent { SessionScreen("t", SessionUiState(log = longLog()), {}, { _, _ -> }, {}, {}) }
        waitForIdle()
        onNodeWithText("another needle at the end").assertIsDisplayed()   // followed to the bottom
        onNodeWithContentDescription("Search").performClick()
        onNode(hasSetTextAction() and hasContentDescription("Search transcript")).performTextInput("NEEDLE")
        waitForIdle()
        onNodeWithText("1 of 2").assertIsDisplayed()
        onNodeWithText("the needle is here").assertIsDisplayed()          // the first hit, scrolled to
        onNodeWithContentDescription("Next match").performClick()
        waitForIdle()
        onNodeWithText("2 of 2").assertIsDisplayed()
        onNodeWithText("another needle at the end").assertIsDisplayed()
        // Enter is next, wrapping around to the first
        onNode(hasSetTextAction() and hasContentDescription("Search transcript")).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNodeWithText("1 of 2").assertIsDisplayed()
        onNodeWithText("the needle is here").assertIsDisplayed()
        // closing goes back to following the bottom
        onNodeWithContentDescription("Close search").performClick()
        waitForIdle()
        onNodeWithText("another needle at the end").assertIsDisplayed()
    }

    @Test
    fun aCollapsedToolOffersItsHits() = runComposeUiTest {
        val log = listOf(
            0L to SessionEvent.Output(OutputContent.Tool("t1", "Bash", """{"command":"ls"}""")),
            1L to SessionEvent.Output(OutputContent.ToolResult("t1", true, "secret file\nsecret dir", false)),
        )
        setContent { SessionScreen("t", SessionUiState(log = log), {}, { _, _ -> }, {}, {}) }
        onNodeWithContentDescription("Search").performClick()
        onNode(hasSetTextAction() and hasContentDescription("Search transcript")).performTextInput("secret")
        waitForIdle()
        onNodeWithText("0 of 0").assertIsDisplayed()
        onNodeWithText("2 hits inside", substring = true).performClick()
        waitForIdle()
        onNodeWithText("1 of 2").assertIsDisplayed()
    }
}
