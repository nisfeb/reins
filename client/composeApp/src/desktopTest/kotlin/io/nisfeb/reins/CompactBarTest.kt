package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import org.junit.Test
import kotlin.test.assertEquals

/** The header keeps its room for the title: the mode and the model sit under the message, the rest in one menu. */
@OptIn(ExperimentalTestApi::class)
class CompactBarTest {
    private val st = SessionUiState(log = listOf(0L to SessionEvent.Output(OutputContent.Mode("default"))), mode = "default")

    @Test
    fun aPhoneKeepsModeAndModelByTheMessageAndEndInTheMenu() = runDesktopComposeUiTest(width = 400, height = 800) {
        val picked = mutableListOf<String>(); var mode = ""; var ended = 0
        setContent {
            SessionScreen("A long session title", st, {}, { _, _ -> }, { ended++ }, {},
                onSetMode = { mode = it }, onSetModel = { picked += it })
        }
        onNodeWithContentDescription("Model").performClick()
        onNodeWithText("Opus 5.5").performClick()
        assertEquals(listOf("claude-opus-5-5"), picked)
        onNodeWithContentDescription("Permission mode").performClick()
        onNodeWithText("Plan").performClick()
        assertEquals("plan", mode)
        assertEquals(0, onAllNodesWithTextCount("End session"))
        onNodeWithContentDescription("Session menu").performClick()
        onNodeWithText("Search in this session").assertIsDisplayed()   // no room for its own button
        onNodeWithText("End session").performClick()
        assertEquals(1, ended)
    }

    @Test
    fun aWideScreenShowsTheSearchButton() = runDesktopComposeUiTest(width = 1000, height = 800) {
        setContent { SessionScreen("t", st, {}, { _, _ -> }, {}, {}) }
        onNodeWithContentDescription("Model").assertIsDisplayed()
        onNodeWithContentDescription("Session menu").performClick()
        assertEquals(0, onAllNodesWithTextCount("Search in this session"))
    }

    private fun androidx.compose.ui.test.ComposeUiTest.onAllNodesWithContentDescriptionCount(d: String) =
        onAllNodes(androidx.compose.ui.test.hasContentDescription(d)).fetchSemanticsNodes().size
    private fun androidx.compose.ui.test.ComposeUiTest.onAllNodesWithTextCount(t: String) =
        onAllNodes(androidx.compose.ui.test.hasText(t)).fetchSemanticsNodes().size

    @Test
    fun aWorkspacePaneHasNoBackToCloseItByMistake() = runDesktopComposeUiTest(width = 1000, height = 800) {
        var backs = 0
        setContent { SessionScreen("t", st, {}, { _, _ -> }, {}, { backs++ }, showBack = false) }
        assertEquals(0, onAllNodesWithContentDescriptionCount("Back"))
        assertEquals(0, backs)
    }

    @Test
    fun aFullScreenSessionKeepsItsBack() = runDesktopComposeUiTest(width = 1000, height = 800) {
        var backs = 0
        setContent { SessionScreen("t", st, {}, { _, _ -> }, {}, { backs++ }) }
        onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }
}
