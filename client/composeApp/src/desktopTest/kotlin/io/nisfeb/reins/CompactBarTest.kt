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

/** On a phone-width screen the top bar's controls fold into one menu, so the title keeps the room. */
@OptIn(ExperimentalTestApi::class)
class CompactBarTest {
    private val st = SessionUiState(log = listOf(0L to SessionEvent.Output(OutputContent.Mode("default"))), mode = "default")

    @Test
    fun aPhoneFoldsModelModeAndEndIntoTheMenu() = runDesktopComposeUiTest(width = 400, height = 800) {
        val picked = mutableListOf<String>(); var mode = ""; var ended = 0
        setContent {
            SessionScreen("A long session title", st, {}, { _, _ -> }, { ended++ }, {},
                onSetMode = { mode = it }, onSetModel = { picked += it })
        }
        assertEquals(0, onAllNodesWithContentDescriptionCount("Model"))
        assertEquals(0, onAllNodesWithTextCount("End"))
        onNodeWithContentDescription("Session menu").performClick()
        onNodeWithText("Model: Default (latest)").performClick()
        onNodeWithText("Opus 5.5").performClick()
        assertEquals(listOf("claude-opus-5-5"), picked)
        onNodeWithContentDescription("Session menu").performClick()
        onNodeWithText("Mode: Manual").performClick()
        onNodeWithText("Plan").performClick()
        assertEquals("plan", mode)
        onNodeWithContentDescription("Session menu").performClick()
        onNodeWithText("End").performClick()
        assertEquals(1, ended)
    }

    @Test
    fun aWideScreenKeepsTheChips() = runDesktopComposeUiTest(width = 1000, height = 800) {
        setContent { SessionScreen("t", st, {}, { _, _ -> }, {}, {}) }
        onNodeWithContentDescription("Model").assertIsDisplayed()
        onNodeWithText("End").assertIsDisplayed()
        assertEquals(0, onAllNodesWithContentDescriptionCount("Session menu"))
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
