package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.PANE_DIVIDER_TAG
import io.nisfeb.reins.ui.WorkspaceState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/**
 * Guard: with three vertical panes and the side pane open, closing any one pane
 * then dragging the surviving divider must not bring the closed pane back. The
 * close goes through the (pure, tested) model and the resize is a real divider
 * drag, so this pins the resize path: a drag always writes the current workspace,
 * never a pre-close snapshot. Covers all three close positions because the tree
 * collapses differently for each (the root divider survives in two of them).
 */
@OptIn(ExperimentalTestApi::class)
class PaneResizeAfterCloseTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val a = Sid("~zod", "0v1.aaaaa")
    private val b = Sid("~zod", "0v2.bbbbb")
    private val c = Sid("~zod", "0v3.ccccc")

    @Test fun closeLeftThenResize() = closeThenResize(close = a, survivors = setOf(b, c))
    @Test fun closeMiddleThenResize() = closeThenResize(close = b, survivors = setOf(a, c))
    @Test fun closeRightThenResize() = closeThenResize(close = c, survivors = setOf(a, b))

    private fun closeThenResize(close: Sid, survivors: Set<Sid>) = runComposeUiTest {
        // three vertical panes: Split(a, Split(b, c))
        val ws = mutableStateOf(WorkspaceState().open(a).open(b).open(c))

        setContent {
            DesktopShell(
                workspace = ws.value, onWorkspace = { ws.value = it },
                paneOpen = true, onTogglePane = {},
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

        // close through the model (as the pane's ✕ does), then recompose
        ws.value = ws.value.close(close)
        waitForIdle()
        assertEquals(survivors, ws.value.openSids(), "model close is wrong (sanity)")

        // drag the workspace divider. With the side pane open its divider also
        // carries the tag at index 0; the workspace divider is the last one.
        val dividers = onAllNodesWithTag(PANE_DIVIDER_TAG, useUnmergedTree = true)
        dividers[dividers.fetchSemanticsNodes().lastIndex].performTouchInput {
            down(center)
            moveBy(Offset(100f, 0f))
            moveBy(Offset(100f, 0f))
            up()
        }
        waitForIdle()

        assertEquals(survivors, ws.value.openSids(), "resizing after the close resurrected the closed pane")
    }
}
