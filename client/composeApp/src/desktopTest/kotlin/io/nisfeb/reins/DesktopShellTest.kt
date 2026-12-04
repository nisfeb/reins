package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.WorkspaceState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/**
 * Smoke test for the desktop [DesktopShell]: the empty placeholder, the live
 * preview subtext, and that clicking a session opens it into a workspace pane.
 * The shell takes plain data + callbacks, so no store or network runs.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopShellTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val row = SessionSummary(
        Sid("~zod", "0v1.aaaaa"), "~tyr", "claude-code", "/w", "running", 1,
        title = "fix the build", project = "p/reins", active = 50,
    )

    @Test
    fun opensSessionIntoAPaneWithPreview() = runComposeUiTest {
        mainClock.autoAdvance = false
        var opened: Sid? = null
        var toggled = false
        setContent {
            var ws by remember { mutableStateOf(WorkspaceState()) }
            DesktopShell(
                workspace = ws, onWorkspace = { ws = it },
                paneOpen = true, onTogglePane = { toggled = true },
                sidePaneWidth = 320f, onSidePaneWidth = {},
                listSessions = listOf(row),
                onOpenSession = { opened = it.sid },
                onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { "fix the build" }, projectOf = { "p/reins" },
                waiting = { false },
                preview = { "working on it" },
                problem = null, onClearProblem = {}, search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = { Text("PANE ${it.key}") },
            )
        }
        // empty workspace shows the placeholder; the row and its preview show
        onNodeWithText("Pick a session").assertIsDisplayed()
        onNodeWithText("fix the build", substring = true).assertIsDisplayed()
        onNodeWithText("working on it").assertIsDisplayed()

        // clicking the row opens the store feed and tiles it into a pane
        onNodeWithText("fix the build", substring = true).performClick()
        assertEquals("0v1.aaaaa", opened?.key)
        // the clock is paused, so the workspace change needs a frame to
        // recompose; Compose 1.11 no longer recomposes on the idle wait alone
        mainClock.advanceTimeByFrame()
        onNodeWithText("PANE 0v1.aaaaa").assertIsDisplayed()

        // the rail's collapse button toggles the pane
        onNodeWithContentDescription("Toggle sessions").performClick()
        assertEquals(true, toggled)
    }

    @Test
    fun showsDismissableProblemBanner() = runComposeUiTest {
        mainClock.autoAdvance = false
        var cleared = false
        setContent {
            DesktopShell(
                workspace = WorkspaceState(), onWorkspace = {},
                paneOpen = false, onTogglePane = {},
                sidePaneWidth = 320f, onSidePaneWidth = {},
                listSessions = emptyList(),
                onOpenSession = {}, onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { "" }, projectOf = { null }, waiting = { false }, preview = { null },
                problem = "send refused: nope", onClearProblem = { cleared = true }, search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = {},
            )
        }
        onNodeWithText("send refused: nope").assertIsDisplayed()
        onNodeWithContentDescription("Dismiss").performClick()
        assertEquals(true, cleared)
    }
}
