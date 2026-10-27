package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.WorkspaceState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/**
 * A single click on the tab you are on no longer renames it (text meant for
 * a session ended up as a tab's name); a double click does.
 */
@OptIn(ExperimentalTestApi::class)
class TabRenameTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val a = Sid("~zod", "0v1.aaaaa")
    private val b = Sid("~zod", "0v2.bbbbb")

    private fun shell(ws: androidx.compose.runtime.MutableState<WorkspaceState>) = @androidx.compose.runtime.Composable {
        DesktopShell(
            workspace = ws.value, onWorkspace = { ws.value = it },
            paneOpen = false, onTogglePane = {},
            sidePaneWidth = 320f, onSidePaneWidth = {},
            listSessions = emptyList(),
            onOpenSession = {},
            onClearSession = {}, onClearFinished = {}, onRestartSession = {},
            titleOf = { "t" }, projectOf = { null },
            waiting = { false },
            preview = { null },
            problem = null, onClearProblem = {}, search = { emptyList() }, onOpenResult = {},
            onOpenOverlay = {}, onLogout = {},
            pane = { Text("PANE ${it.key}") },
        )
    }

    @Test fun aSingleClickOnTheCurrentTabDoesNotRename() = runComposeUiTest {
        val ws = mutableStateOf(WorkspaceState().open(a).openInNewTab(b))
        setContent { shell(ws)() }
        onNodeWithContentDescription("Tab 2: t").performClick()
        waitForIdle()
        assertEquals(0, onAllNodes(hasContentDescription("Rename tab")).fetchSemanticsNodes().size)
        // a click on another tab just selects it
        onNodeWithContentDescription("Tab 1: t").performClick()
        waitForIdle()
        assertEquals(0, ws.value.activeTab)
        assertEquals(0, onAllNodes(hasContentDescription("Rename tab")).fetchSemanticsNodes().size)
    }

    @Test fun aDoubleClickRenames() = runComposeUiTest {
        val ws = mutableStateOf(WorkspaceState().open(a).openInNewTab(b))
        setContent { shell(ws)() }
        onNodeWithContentDescription("Tab 2: t").performClick()
        onNodeWithContentDescription("Tab 2: t").performClick()
        waitForIdle()
        // opening the field renames nothing by itself
        assertEquals(null, ws.value.tabs[1].name)
        onNodeWithContentDescription("Rename tab").performTextReplacement("work")
        onNodeWithContentDescription("Rename tab").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("work", ws.value.tabs[1].name)
    }
}
