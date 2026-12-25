package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.KeyCommand
import io.nisfeb.reins.ui.Keymap
import io.nisfeb.reins.ui.Leaf
import io.nisfeb.reins.ui.PickItem
import io.nisfeb.reins.ui.Screen
import io.nisfeb.reins.ui.WorkspaceState
import io.nisfeb.reins.ui.commandPicks
import io.nisfeb.reins.ui.fuzzyScore
import io.nisfeb.reins.ui.rankPicks
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The quick picker: fuzzy ranking, the session picker (Ctrl+K) and the command palette (Ctrl+Shift+P). */
@OptIn(ExperimentalTestApi::class)
class QuickPickerTest {

    @Test
    fun fuzzyScoreRanksRunsAndWordStartsFirst() {
        assertEquals(0, fuzzyScore("", "anything"))
        assertNull(fuzzyScore("xyz", "reins"))
        // a whole run at a word start beats one inside a word, beats a scattered match
        val start = fuzzyScore("lat", "personal/lattice")!!
        val inside = fuzzyScore("lat", "translate")!!
        val scattered = fuzzyScore("lat", "landing at")!!
        assertTrue(start < inside, "$start < $inside")
        assertTrue(inside < scattered, "$inside < $scattered")
        assertEquals(0, fuzzyScore("REINS", "reins"))
    }

    @Test
    fun rankPicksFiltersAndPutsTitleHitsFirst() {
        fun p(t: String, d: String? = null) = PickItem(t, t, detail = d, onPick = {})
        val items = listOf(p("Weekly digest", "personal/orrery"), p("orrery tidy"), p("unrelated"))
        assertEquals(items, rankPicks(" ", items))
        assertEquals(listOf("orrery tidy", "Weekly digest"), rankPicks("orrery", items).map { it.title })
    }

    @Test
    fun commandPaletteListsCommandsWithChordsAndScreens() {
        var ran: KeyCommand? = null
        var opened: Screen? = null
        val picks = commandPicks(Keymap.defaults(), { ran = it }, { opened = it })
        // the palette does not list itself
        assertTrue(picks.none { it.title == KeyCommand.CommandPalette.label })
        val tab = picks.first { it.title == "New tab" }
        assertEquals("Ctrl+T", tab.hint)
        tab.onPick(false)
        assertEquals(KeyCommand.NewTab, ran)
        picks.first { it.title == "Settings" }.onPick(false)
        assertEquals(Screen.Settings(), opened)
        // "New project" is a command already; it is not listed twice
        assertEquals(1, picks.count { it.title == "New project" })
    }

    private fun sid(k: String) = Sid("~zod", k)
    private val rows = listOf(
        SessionSummary(sid("0v1"), "~tyr", "claude-code", "/w", "running", 1, title = "fix the build", project = "p/one", active = 10),
        SessionSummary(sid("0v2"), "~tyr", "claude-code", "/w", "running", 1, title = "write the docs", project = "p/two", active = 20),
    )

    @Test
    fun ctrlKOpensTheSessionPickerAndEnterOpensTheMatch() = runComposeUiTest {
        var ws by mutableStateOf(WorkspaceState())
        setContent {
            DesktopShell(
                workspace = ws, onWorkspace = { ws = it },
                paneOpen = true, onTogglePane = {},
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
        // keys land on whatever has focus: the sidebar's search field
        onNode(hasSetTextAction()).performClick()
        onNode(hasSetTextAction()).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.K) } }
        waitForIdle()
        val field = onNodeWithContentDescription("Switch to a session")
        field.assertIsDisplayed()
        field.performTextInput("docs")
        waitForIdle()
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(Leaf(sid("0v2")), ws.active?.root)
        // picking closed it
        onNodeWithContentDescription("Switch to a session").assertDoesNotExist()
        onNodeWithText("PANE 0v2").assertIsDisplayed()
    }

    @Test
    fun escapeClosesThePalette() = runComposeUiTest {
        setContent {
            DesktopShell(
                workspace = WorkspaceState(), onWorkspace = {},
                paneOpen = true, onTogglePane = {},
                sidePaneWidth = 320f, onSidePaneWidth = {},
                listSessions = rows, onOpenSession = {},
                onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { it.key }, projectOf = { null },
                waiting = { false }, preview = { null },
                problem = null, onClearProblem = {}, search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = { Text("PANE ${it.key}") },
            )
        }
        onNode(hasSetTextAction()).performClick()
        onNode(hasSetTextAction()).performKeyInput { withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.P) } } }
        waitForIdle()
        val field = onNodeWithContentDescription("Run a command")
        field.assertIsDisplayed()
        field.performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        onNodeWithContentDescription("Run a command").assertDoesNotExist()
    }
}
