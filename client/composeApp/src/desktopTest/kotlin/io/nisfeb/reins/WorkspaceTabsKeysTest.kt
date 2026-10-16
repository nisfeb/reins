package io.nisfeb.reins

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.KeyCommand
import io.nisfeb.reins.ui.Keymap
import io.nisfeb.reins.ui.Leaf
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.Tab
import io.nisfeb.reins.ui.WorkspaceState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Empty tabs (Ctrl+T), Shift+click into a new tab, Ctrl+B, and the composer taking the cursor. */
@OptIn(ExperimentalTestApi::class)
class WorkspaceTabsKeysTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun sid(k: String) = Sid("~zod", k)

    // the model ----------------------------------------------------------------

    @Test
    fun aNewTabIsEmptyActiveAndFilledByTheNextOpen() {
        val ws = WorkspaceState().open(sid("a")).newTab()
        assertEquals(2, ws.tabs.size)
        assertEquals(1, ws.activeTab)
        assertTrue(ws.active!!.isEmpty)
        assertNull(ws.focused)
        val filled = ws.open(sid("b"))
        // b fills the empty tab whole, not a split, and is focused there
        assertEquals(Leaf(sid("b")), filled.tabs[1].root)
        assertEquals(sid("b"), filled.focused)
        assertEquals(Leaf(sid("a")), filled.tabs[0].root)   // the first tab untouched
    }

    @Test
    fun anEmptyTabSurvivesSaveAndOldSavesStillLoad() {
        val ws = WorkspaceState().open(sid("a")).newTab().renameTab(1, "scratch")
        assertEquals(ws, WorkspaceState.fromJson(ws.toJson()))
        // a workspace saved before empty tabs existed: every tab has root and focus
        val old = """{"tabs":[{"root":{"type":"io.nisfeb.reins.ui.Leaf","sid":{"controller":"~zod","key":"a"}},"focus":{"controller":"~zod","key":"a"}}],"activeTab":0}"""
        assertEquals(WorkspaceState(listOf(Tab(Leaf(sid("a")), sid("a")))), WorkspaceState.fromJson(old))
    }

    @Test
    fun openingSomethingAlreadyOpenFromAnEmptyTabGoesToIt() {
        val ws = WorkspaceState().open(sid("a")).newTab().open(sid("a"))
        assertEquals(0, ws.activeTab)
        assertTrue(ws.tabs[1].isEmpty)   // the empty tab stays for the next open
    }

    @Test
    fun theNewKeysAreBoundAndFree() {
        val km = Keymap.defaults()
        assertEquals("Ctrl+T", km.chordFor(KeyCommand.NewTab)?.label)
        assertEquals("Ctrl+B", km.chordFor(KeyCommand.ToggleSessions)?.label)
        assertTrue(km.conflicts().isEmpty(), "${km.conflicts()}")
    }

    // the shell ----------------------------------------------------------------

    private val rows = listOf(
        SessionSummary(sid("0v1"), "~tyr", "claude-code", "/w", "running", 1, title = "one", project = "p/one"),
        SessionSummary(sid("0v2"), "~tyr", "claude-code", "/w", "running", 1, title = "two", project = "p/two"),
    )

    @Test
    fun ctrlTMakesAnEmptyTabCtrlBTogglesTheListAndShiftClickOpensInANewTab() = runComposeUiTest {
        var ws by mutableStateOf(WorkspaceState())
        var toggles = 0
        setContent {
            DesktopShell(
                workspace = ws, onWorkspace = { ws = it },
                paneOpen = true, onTogglePane = { toggles++ },
                sidePaneWidth = 320f, onSidePaneWidth = {},
                listSessions = rows, onOpenSession = {},
                onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { s -> rows.first { it.sid == s }.title }, projectOf = { null },
                waiting = { false }, preview = { null },
                problem = null, onClearProblem = {}, search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = { Text("PANE ${it.key}") },
            )
        }
        // the old "+tab" arm is gone
        onNodeWithText("＋tab").assertDoesNotExist()
        onNodeWithText("p/one").performClick()
        waitForIdle()
        assertEquals(1, ws.tabs.size)

        // Ctrl+T: a second, empty, active tab
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.T) } }
        waitForIdle()
        assertEquals(2, ws.tabs.size)
        assertTrue(ws.active!!.isEmpty)
        onNodeWithText("New tab").assertIsDisplayed()
        onNodeWithText("Empty tab").assertIsDisplayed()

        // a plain click fills the empty tab
        onNodeWithText("p/two").performClick()
        waitForIdle()
        assertEquals(Leaf(sid("0v2")), ws.active!!.root)

        // Shift+click opens in a third tab, even though one is already showing
        onNodeWithText("p/one").performClick()          // focus "one" back in tab 0
        waitForIdle()
        ws = ws.close(sid("0v1"))                       // free "one" so it opens fresh
        waitForIdle()
        onRoot().performKeyInput { keyDown(Key.ShiftLeft) }
        onNodeWithText("p/one").performClick()
        onRoot().performKeyInput { keyUp(Key.ShiftLeft) }
        waitForIdle()
        assertEquals(Leaf(sid("0v1")), ws.active!!.root)
        assertEquals(ws.tabs.size - 1, ws.activeTab)

        // Ctrl+B shows/hides the session list
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.B) } }
        waitForIdle()
        assertEquals(1, toggles)

        // Ctrl+W on an empty tab closes the tab
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.T) } }
        waitForIdle()
        val before = ws.tabs.size
        onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.W) } }
        waitForIdle()
        assertEquals(before - 1, ws.tabs.size)
    }

    // the cursor ----------------------------------------------------------------

    @Test
    fun aRefocusSignalPutsTheCursorInTheComposerOfAPaneThatJustAppeared() = runComposeUiTest {
        var show by mutableStateOf(false)
        setContent {
            Column {
                if (show) SessionScreen("t", SessionUiState(), {}, { _, _ -> }, {}, {}, refocusComposer = 1)
            }
        }
        show = true   // the pane appears with the signal already set (a tab switch)
        waitForIdle()
        onNode(hasSetTextAction()).assertIsFocused()
    }
}
