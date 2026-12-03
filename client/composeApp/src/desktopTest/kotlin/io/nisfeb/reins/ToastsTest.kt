package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.Leaf
import io.nisfeb.reins.ui.TOAST_MS
import io.nisfeb.reins.ui.WorkspaceState
import io.nisfeb.reins.ui.newlyAsking
import org.junit.Test
import kotlin.test.assertEquals

/** Toasts: a session you are not looking at that starts needing you is announced, with a way to open it. */
@OptIn(ExperimentalTestApi::class)
class ToastsTest {
    private fun sid(k: String) = Sid("~zod", k)

    @Test
    fun onlyNewAskersYouAreNotLookingAtAreAnnounced() {
        val a = sid("a"); val b = sid("b"); val c = sid("c")
        // the first look announces nothing: those were already asking
        assertEquals(emptyList(), newlyAsking(null, setOf(a, b), null))
        assertEquals(listOf(c), newlyAsking(setOf(a), setOf(a, b, c), looking = b))
        assertEquals(emptyList(), newlyAsking(setOf(a, b), setOf(a), null))
    }

    @Test
    fun aSessionStartingToWaitIsAnnouncedAndOpens() = runComposeUiTest {
        mainClock.autoAdvance = false
        val rows = listOf(SessionSummary(sid("0v1"), "~tyr", "claude-code", "/w", "running", 1, title = "fix the build", project = "p/one"))
        var ws by mutableStateOf(WorkspaceState())
        var asking by mutableStateOf(false)
        setContent {
            DesktopShell(
                workspace = ws, onWorkspace = { ws = it },
                paneOpen = false, onTogglePane = {},
                sidePaneWidth = 320f, onSidePaneWidth = {},
                listSessions = rows, onOpenSession = {},
                onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { it.key }, projectOf = { null },
                waiting = { asking }, preview = { null },
                problem = null, onClearProblem = {}, search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = { Text("PANE ${it.key}") },
            )
        }
        mainClock.advanceTimeBy(100)
        onNodeWithContentDescription("Notice: one · fix the build").assertDoesNotExist()
        asking = true
        mainClock.advanceTimeBy(500)
        onNodeWithContentDescription("Notice: one · fix the build").assertIsDisplayed()
        onNodeWithText("waiting on you").assertIsDisplayed()
        onNodeWithText("Open").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(Leaf(sid("0v1")), ws.active?.root)
        onNodeWithContentDescription("Notice: one · fix the build").assertDoesNotExist()
    }

    @Test
    fun anAnnouncementLeavesByItself() = runComposeUiTest {
        mainClock.autoAdvance = false
        val rows = listOf(SessionSummary(sid("0v1"), "~tyr", "claude-code", "/w", "running", 1, title = "fix the build", project = "p/one"))
        var asking by mutableStateOf(false)
        setContent {
            DesktopShell(
                workspace = WorkspaceState(), onWorkspace = {},
                paneOpen = false, onTogglePane = {},
                sidePaneWidth = 320f, onSidePaneWidth = {},
                listSessions = rows, onOpenSession = {},
                onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { it.key }, projectOf = { null },
                waiting = { asking }, preview = { null },
                problem = null, onClearProblem = {}, search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = { Text("PANE ${it.key}") },
            )
        }
        mainClock.advanceTimeBy(100)
        asking = true
        mainClock.advanceTimeBy(500)
        onNodeWithContentDescription("Notice: one · fix the build").assertIsDisplayed()
        mainClock.advanceTimeBy(TOAST_MS + 500)
        onNodeWithContentDescription("Notice: one · fix the build").assertDoesNotExist()
    }
}
