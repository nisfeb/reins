package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.Leaf
import io.nisfeb.reins.ui.Split
import io.nisfeb.reins.ui.SplitDir
import io.nisfeb.reins.ui.WorkspaceState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/** A pane's grip dragged onto a tab moves the session into that tab; onto the rest of the strip, into a new tab. */
@OptIn(ExperimentalTestApi::class)
class PaneDragToTabTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val a = Sid("~zod", "0v1.aaaaa")
    private val b = Sid("~zod", "0v2.bbbbb")
    private val c = Sid("~zod", "0v3.ccccc")

    // tab 1: a | b (active), tab 2: c
    private val start = WorkspaceState().open(a).open(b).openInNewTab(c).focusTab(0)

    @Test fun dropOnAnotherTabMovesThePaneThere() = shell { ws ->
        val tab2 = onNodeWithContentDescription("Tab 2: c").fetchSemanticsNode().boundsInRoot.center
        dragGrip(1, tab2)
        assertEquals(Leaf(a), ws.value.tabs[0].root)
        assertEquals(Split(SplitDir.Vertical, 0.5f, Leaf(c), Leaf(b)), ws.value.tabs[1].root)
        assertEquals(1, ws.value.activeTab)
    }

    @Test fun dropOnTheEmptyStripMakesANewTab() = shell { ws ->
        val y = onNodeWithContentDescription("Tab 2: c").fetchSemanticsNode().boundsInRoot.center.y
        val x = onRoot().fetchSemanticsNode().boundsInRoot.width * 0.6f
        dragGrip(0, Offset(x, y))
        assertEquals(3, ws.value.tabs.size)
        assertEquals(Leaf(b), ws.value.tabs[0].root)
        assertEquals(Leaf(a), ws.value.tabs[2].root)
        assertEquals(2, ws.value.activeTab)
    }

    @Test fun dropOnItsOwnTabChangesNothing() = shell { ws ->
        val tab1 = onNodeWithContentDescription("Tab 1: b").fetchSemanticsNode().boundsInRoot.center
        dragGrip(0, tab1)
        assertEquals(start, ws.value)
    }

    private fun ComposeUiTest.dragGrip(pane: Int, to: Offset) {
        val grip = onAllNodesWithText("⠿", useUnmergedTree = true)[pane]
        val from = grip.fetchSemanticsNode().boundsInRoot.center
        grip.performTouchInput {
            down(center)
            val step = (to - from) / 4f
            repeat(4) { moveBy(step) }
            up()
        }
        waitForIdle()
    }

    private fun shell(body: ComposeUiTest.(ws: androidx.compose.runtime.MutableState<WorkspaceState>) -> Unit) = runComposeUiTest {
        val ws = mutableStateOf(start)
        setContent {
            DesktopShell(
                workspace = ws.value, onWorkspace = { ws.value = it },
                paneOpen = false, onTogglePane = {},
                sidePaneWidth = 320f, onSidePaneWidth = {},
                listSessions = emptyList(),
                onOpenSession = {},
                onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { it.key.substring(2, 3).let { k -> mapOf("1" to "a", "2" to "b", "3" to "c")[k] ?: k } },
                projectOf = { null },
                waiting = { false },
                preview = { null },
                problem = null, onClearProblem = {}, search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = { Text("PANE ${it.key}") },
            )
        }
        waitForIdle()
        body(ws)
    }
}
