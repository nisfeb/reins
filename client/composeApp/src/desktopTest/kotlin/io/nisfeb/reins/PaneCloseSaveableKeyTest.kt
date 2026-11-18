package io.nisfeb.reins

import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopShell
import io.nisfeb.reins.ui.WorkspaceState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

/**
 * Guard: closing a pane moves the panes beside it up the split tree, and
 * that must not crash with "Key ... was used multiple times". beast's
 * desktop app crashed this way on 2026-11-18 closing the leftmost of five
 * panes nested to the right; the crash named a surviving pane's key.
 */
@OptIn(ExperimentalTestApi::class)
class PaneCloseSaveableKeyTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun leaf(k: String) =
        """{"type":"io.nisfeb.reins.ui.Leaf","sid":{"controller":"~ricsul-bilwyt","key":"$k"}}"""
    private fun split(a: String, b: String, r: Float) =
        """{"type":"io.nisfeb.reins.ui.Split","dir":"Vertical","ratio":$r,"first":$a,"second":$b}"""

    // beast's persisted layout at the crash
    private val keys = listOf("0vr.ubqqg.afq7o", "0v7.4hgj7.c33pj", "0vr.nc25j.fc6o7", "0v3.jbpkr.vipu9", "0va.37isq.lcgq3")
    private val beastJson = """{"tabs":[{"root":""" +
        split(leaf(keys[0]), split(leaf(keys[1]), split(leaf(keys[2]), split(leaf(keys[3]), leaf(keys[4]), 0.5f), 0.1859f), 0.3252f), 0.1850f) +
        ""","focus":{"controller":"~ricsul-bilwyt","key":"${keys[4]}"}}]}"""
    private val sids = keys.map { Sid("~ricsul-bilwyt", it) }

    @Test fun closeEachPaneOfBeastLayout() {
        for (gone in sids) closeOne(gone)
    }

    private fun androidx.compose.ui.test.ComposeUiTest.paneText(sid: Sid): String =
        onNodeWithText("PANE ${sid.key} ", substring = true).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("")

    private fun closeOne(gone: Sid) = runComposeUiTest {
        val ws = mutableStateOf(WorkspaceState.fromJson(beastJson))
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
                // a pane keeps saved state, as the real session pane does: a
                // number drawn once, so a pane made again shows a new one
                pane = { val n = rememberSaveable { kotlin.random.Random.nextLong() }; Text("PANE ${it.key} $n") },
            )
        }
        waitForIdle()
        val shown = (sids - gone).associateWith { paneText(it) }
        ws.value = ws.value.close(gone)
        waitForIdle()
        assertEquals(sids.toSet() - gone, ws.value.openSids())
        // every pane that moved kept its state
        for ((sid, before) in shown) assertEquals(before, paneText(sid), "pane ${sid.key} lost its state")
    }
}
