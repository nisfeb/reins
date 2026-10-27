package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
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
 * Guard: a tab opened after a pane divider's drag was set up must survive a
 * resize. The divider's gesture is keyed by its path and size, so it lives on
 * across tab switches between tabs whose roots are both splits; a resize that
 * wrote back the workspace it captured when it was set up dropped every tab
 * opened since. Each case ends with a real divider drag and checks every tab
 * and session is still there.
 */
@OptIn(ExperimentalTestApi::class)
class PaneResizeAfterNewTabTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val a = Sid("~zod", "0v1.aaaaa")
    private val b = Sid("~zod", "0v2.bbbbb")
    private val c = Sid("~zod", "0v3.ccccc")
    private val d = Sid("~zod", "0v4.ddddd")
    private val e = Sid("~zod", "0v5.eeeee")
    private val f = Sid("~zod", "0v6.fffff")

    // two tabs whose roots are splits: [a|b] and [c|d]
    private val twoSplitTabs = WorkspaceState().open(a).open(b).openInNewTab(c).open(d).focusTab(0)

    @Test fun newTabThenBackThenResize() = resizeAfter(
        listOf({ it.openInNewTab(e) }, { it.focusTab(0) }))

    @Test fun switchSplitTabsThenNewTabThenResize() = resizeAfter(
        listOf({ it.focusTab(1) }, { it.focusTab(0) }, { it.openInNewTab(e) }, { it.focusTab(1) }))

    // the third tab is itself split, so every tab's root is a split and the
    // divider's gesture is never torn down between them
    @Test fun splitThirdTabThenOtherTabResize() = resizeAfter(
        listOf({ it.openInNewTab(e) }, { it.open(f) }, { it.focusTab(0) }))

    @Test fun emptyNewTabFilledThenResizeAnother() = resizeAfter(
        listOf({ it.newTab() }, { it.open(e) }, { it.open(f) }, { it.focusTab(1) }))

    // through the tab bar, as a person does: a third tab opens (and is
    // active), a click goes back to the second tab, a second click on it
    // (a double click) starts a rename, and then a divider is dragged
    @Test fun clickBackThroughTheTabBarThenResize() = resizeAfter(
        listOf({ it.openInNewTab(e) }), clicks = listOf("Tab 2: t", "Tab 2: t"))

    @Test fun clickBackToASplitThirdTabThenResize() = resizeAfter(
        listOf({ it.openInNewTab(e) }, { it.open(f) }), clicks = listOf("Tab 1: t", "Tab 3: t", "Tab 1: t"))

    // the reported case: a click in the session list tiles a session into the
    // active tab as a third pane, then a divider between the other two is
    // dragged; the new pane must stay
    @Test fun openAThirdPaneThenResizeTheRoot() = resizeAfter(
        listOf({ it.open(e) }), divider = 0)

    @Test fun openAThirdPaneThenResizeTheNewSplit() = resizeAfter(
        listOf({ it.open(e) }), divider = -1)

    @Test fun openAThirdPaneStackedThenResize() = resizeAfter(
        listOf({ it.open(e, io.nisfeb.reins.ui.SplitDir.Horizontal) }), divider = 0)

    private fun resizeAfter(steps: List<(WorkspaceState) -> WorkspaceState>, clicks: List<String> = emptyList(),
                            /** which workspace divider to drag: 0 the root, -1 the last */
                            divider: Int = -1) = runComposeUiTest {
        val ws = mutableStateOf(twoSplitTabs)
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
        waitForIdle()
        for (step in steps) { ws.value = step(ws.value); waitForIdle() }
        for (label in clicks) { onNodeWithContentDescription(label).performClick(); waitForIdle() }
        val tabs = ws.value.tabs.size
        val open = ws.value.openSids()

        // drag a workspace divider. The side pane's divider carries the tag
        // too and comes first; the root workspace divider is next.
        val dividers = onAllNodesWithTag(PANE_DIVIDER_TAG, useUnmergedTree = true)
        val count = dividers.fetchSemanticsNodes().size
        dividers[if (divider < 0) count - 1 else 1 + divider].performTouchInput {
            down(center)
            moveBy(Offset(80f, 0f))
            moveBy(Offset(80f, 0f))
            up()
        }
        waitForIdle()

        assertEquals(tabs, ws.value.tabs.size, "resizing dropped a tab")
        assertEquals(open, ws.value.openSids(), "resizing changed which sessions are open")
    }
}
