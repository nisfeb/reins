package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.ActionLog
import io.nisfeb.reins.reins.Actions
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.WorkspaceState
import io.nisfeb.reins.ui.closeBy
import io.nisfeb.reins.ui.closeForgotten
import io.nisfeb.reins.ui.closeTabBy
import io.nisfeb.reins.ui.renameTabBy
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** The action log names every pane close and what made it. */
@OptIn(ExperimentalTestApi::class)
class PaneCloseLogTest {
    private val a = Sid("~zod", "0v1.aaaaa")
    private val b = Sid("~zod", "0v2.bbbbb")
    private val c = Sid("~zod", "0v3.ccccc")

    private fun fresh(): ActionLog = ActionLog().also { Actions.install(it) }
    private fun ActionLog.lines() = entries().map { "${it.kind} ${it.detail}" }

    @Test
    fun theCloseButtonIsRecorded() = runComposeUiTest {
        val log = fresh()
        val ws = mutableStateOf(WorkspaceState().open(a).open(b))
        setContent {
            DesktopShell(
                workspace = ws.value, onWorkspace = { ws.value = it },
                paneOpen = false, onTogglePane = {},
                sidePaneWidth = 320f, onSidePaneWidth = {},
                listSessions = emptyList(), onOpenSession = {},
                onClearSession = {}, onClearFinished = {}, onRestartSession = {},
                titleOf = { "t" }, projectOf = { null }, waiting = { false }, preview = { null },
                problem = null, onClearProblem = {}, search = { emptyList() }, onOpenResult = {},
                onOpenOverlay = {}, onLogout = {},
                pane = { Text("PANE ${it.key}") },
            )
        }
        onAllNodesWithContentDescription("Close pane")[0].performClick()
        waitForIdle()
        assertEquals(setOf(b), ws.value.openSids())
        assertEquals(listOf("pane.close sid=~zod/0v1.aaaaa by=close-button panes=1"), log.lines())
    }

    @Test
    fun aForgottenSessionsPanesCloseAndAreRecorded() {
        val log = fresh()
        val ws = WorkspaceState().open(a).open(b).openInNewTab(c)
        val after = ws.closeForgotten(setOf(a, c))
        assertEquals(setOf(b), after.openSids())
        assertEquals(
            setOf("pane.close sid=~zod/0v1.aaaaa by=session-forgotten panes=1", "pane.close sid=~zod/0v3.ccccc by=session-forgotten panes=1"),
            log.lines().toSet(),
        )
        // none of them shown: the same workspace, nothing recorded
        assertSame(after, after.closeForgotten(setOf(a, c)))
        assertEquals(2, log.entries().size)
    }

    @Test
    fun panesInATabNotOnScreenSurviveATabSwitchWhateverTheListsHold() {
        fresh()
        // two sessions in one tab, two in a second, back to the first, back to the second
        val d = Sid("~zod", "0v4.ddddd")
        val ws = WorkspaceState().open(a).open(b).newTab().open(c).open(d).focusTab(0).focusTab(1)
        assertEquals(listOf(c, d), ws.activeSids())
        // nothing is forgotten, so nothing closes: there is no closing by absence any more
        assertSame(ws, ws.closeForgotten(emptySet()))
        assertEquals(setOf(a, b, c, d), ws.openSids())
    }

    @Test
    fun otherClosePathsSayWhatClosed() {
        val log = fresh()
        var ws = WorkspaceState().open(a).openInNewTab(b).open(c)
        ws = ws.closeBy(a, "keyboard")
        ws = ws.closeBy(a, "keyboard")   // not open: nothing
        ws = ws.renameTabBy(0, "my private name")
        ws = ws.closeTabBy(0, "tab-close")
        assertEquals(listOf(
            "pane.close sid=~zod/0v1.aaaaa by=keyboard panes=2",
            "tab.rename tab=1 named=true",
            "tab.close tab=1 by=tab-close panes=2",
            "pane.close sid=~zod/0v2.bbbbb by=tab-close",
            "pane.close sid=~zod/0v3.ccccc by=tab-close",
        ), log.lines())
    }
}
