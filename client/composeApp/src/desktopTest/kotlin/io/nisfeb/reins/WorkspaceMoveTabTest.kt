package io.nisfeb.reins

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.Leaf
import io.nisfeb.reins.ui.Split
import io.nisfeb.reins.ui.SplitDir
import io.nisfeb.reins.ui.TabDrop
import io.nisfeb.reins.ui.WorkspaceState
import io.nisfeb.reins.ui.tabDropAt
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Dragging a pane onto a tab moves its session there, or into a tab of its own. */
class WorkspaceMoveTabTest {
    private fun sid(k: String) = Sid("~zod", k)
    private val a = sid("a"); private val b = sid("b"); private val c = sid("c")

    // tab 0: a | b, tab 1: c
    private fun two() = WorkspaceState().open(a).open(b).openInNewTab(c)

    @Test
    fun aPaneMovesBesideTheTargetTabsFocusedPane() {
        val ws = two().moveToTab(b, 1, SplitDir.Horizontal)
        assertEquals(Leaf(a), ws.tabs[0].root)
        assertEquals(a, ws.tabs[0].focus)
        assertEquals(Split(SplitDir.Horizontal, 0.5f, Leaf(c), Leaf(b)), ws.tabs[1].root)
        assertEquals(1, ws.activeTab)
        assertEquals(b, ws.focused)
    }

    @Test
    fun aTabLeftEmptyGoesAndTheTargetIndexFollows() {
        // c alone in tab 1 moves to tab 0: tab 1 goes
        val ws = two().moveToTab(c, 0)
        assertEquals(1, ws.tabs.size)
        assertEquals(setOf(a, b, c), ws.openSids())
        assertEquals(0, ws.activeTab)
        assertEquals(c, ws.focused)
        // the last pane of tab 0 moved to tab 2: tab 0 goes, tab 2 is now 1
        val three = WorkspaceState().open(a).openInNewTab(b).openInNewTab(c)
        val moved = three.moveToTab(a, 2)
        assertEquals(2, moved.tabs.size)
        assertEquals(Leaf(b), moved.tabs[0].root)
        assertEquals(Split(SplitDir.Vertical, 0.5f, Leaf(c), Leaf(a)), moved.tabs[1].root)
        assertEquals(1, moved.activeTab)
    }

    @Test
    fun anEmptyTabTakesThePaneWhole() {
        val ws = WorkspaceState().open(a).open(b).newTab().moveToTab(a, 1)
        assertEquals(Leaf(a), ws.tabs[1].root)
        assertEquals(Leaf(b), ws.tabs[0].root)
    }

    @Test
    fun noMoveIntoItsOwnTabAnUnknownTabOrOverASharedKey() {
        val ws = two()
        assertEquals(ws, ws.moveToTab(a, 0))
        assertEquals(ws, ws.moveToTab(a, 5))
        assertEquals(ws, ws.moveToTab(sid("z"), 1))
        // tab 1 holds a session on another controller with a's key
        val clash = WorkspaceState().open(a).open(b).openInNewTab(Sid("~bus", "a"))
        assertEquals(clash, clash.moveToTab(a, 1))
        assertFalse(clash.moveToTab(b, 1).hasDuplicateLeafKeys())
    }

    @Test
    fun aPaneMovesToANewTabUnlessAlreadyAlone() {
        val ws = two().moveToNewTab(a)
        assertEquals(3, ws.tabs.size)
        assertEquals(Leaf(b), ws.tabs[0].root)
        assertEquals(Leaf(a), ws.tabs[2].root)
        assertEquals(2, ws.activeTab)
        assertEquals(a, ws.focused)
        assertEquals(two(), two().moveToNewTab(c))
    }

    @Test
    fun theStripTargetIsTheTabUnderTheCursorElseANewTab() {
        val strip = Rect(0f, 0f, 500f, 40f)
        val tabs = mapOf(0 to Rect(5f, 5f, 100f, 35f), 1 to Rect(105f, 5f, 200f, 35f), 2 to Rect(205f, 5f, 300f, 35f))
        assertEquals(TabDrop.Into(1), tabDropAt(strip, tabs, Offset(150f, 20f), tabCount = 3))
        assertEquals(TabDrop.New, tabDropAt(strip, tabs, Offset(400f, 20f), tabCount = 3))
        // tab 2's rect is stale once only two tabs are left
        assertEquals(TabDrop.New, tabDropAt(strip, tabs, Offset(250f, 20f), tabCount = 2))
        assertNull(tabDropAt(strip, tabs, Offset(150f, 80f), tabCount = 3))
        assertNull(tabDropAt(null, tabs, Offset(150f, 20f), tabCount = 3))
    }
}
