package io.nisfeb.reins

import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.Leaf
import io.nisfeb.reins.ui.Split
import io.nisfeb.reins.ui.SplitDir
import io.nisfeb.reins.ui.Tab
import io.nisfeb.reins.ui.WorkspaceState
import io.nisfeb.reins.ui.stepPane
import io.nisfeb.reins.ui.stepTab
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The pure next/prev pane and tab stepping behind the keymap's navigation keys. */
class KeymapNavTest {

    private fun sid(k: String) = Sid("~zod", k)

    private fun twoPaneTab(a: String, b: String, focus: String) = Tab(
        root = Split(SplitDir.Vertical, 0.5f, Leaf(sid(a)), Leaf(sid(b))),
        focus = sid(focus),
    )

    @Test
    fun stepPaneWrapsAroundTheActiveTab() {
        val ws = WorkspaceState(tabs = listOf(twoPaneTab("a", "b", "a")))
        assertEquals(sid("b"), stepPane(ws, +1))
        assertEquals(sid("b"), stepPane(ws, -1))   // wraps back around from first
    }

    @Test
    fun stepPaneFromSecondGoesToFirst() {
        val ws = WorkspaceState(tabs = listOf(twoPaneTab("a", "b", "b")))
        assertEquals(sid("a"), stepPane(ws, +1))   // wrap forward
        assertEquals(sid("a"), stepPane(ws, -1))
    }

    @Test
    fun stepPaneIsNullWithNoTabs() {
        assertNull(stepPane(WorkspaceState(), +1))
    }

    @Test
    fun stepTabWrapsBothWays() {
        val ws = WorkspaceState(
            tabs = listOf(
                Tab(Leaf(sid("a")), sid("a")),
                Tab(Leaf(sid("b")), sid("b")),
                Tab(Leaf(sid("c")), sid("c")),
            ),
            activeTab = 0,
        )
        assertEquals(1, stepTab(ws, +1))
        assertEquals(2, stepTab(ws, -1))   // wrap to last
    }

    @Test
    fun stepTabIsNullWithNoTabs() {
        assertNull(stepTab(WorkspaceState(), +1))
    }
}
