package io.nisfeb.reins

import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.Leaf
import io.nisfeb.reins.ui.MIN_RATIO
import io.nisfeb.reins.ui.Split
import io.nisfeb.reins.ui.SplitDir
import io.nisfeb.reins.ui.Tab
import io.nisfeb.reins.ui.WorkspaceState
import io.nisfeb.reins.ui.paneAt
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspaceStateTest {

    private fun sid(k: String) = Sid("~zod", k)

    @Test
    fun openFromEmptyMakesAFirstTab() {
        val ws = WorkspaceState().open(sid("a"))
        assertEquals(1, ws.tabs.size)
        assertEquals(Leaf(sid("a")), ws.active!!.root)
        assertEquals(sid("a"), ws.focused)
    }

    @Test
    fun openASecondSessionTilesItBesideTheFocusedPane() {
        val ws = WorkspaceState().open(sid("a")).open(sid("b"), SplitDir.Vertical)
        assertEquals(1, ws.tabs.size)
        val root = ws.active!!.root as Split
        assertEquals(SplitDir.Vertical, root.dir)
        assertEquals(Leaf(sid("a")), root.first)
        assertEquals(Leaf(sid("b")), root.second)
        assertEquals(sid("b"), ws.focused) // the new pane takes focus
    }

    @Test
    fun openingAnAlreadyOpenSessionJustFocusesIt() {
        val ws = WorkspaceState().open(sid("a")).openInNewTab(sid("b"))
        assertEquals(1, ws.activeTab) // tab b is active
        val back = ws.open(sid("a"))
        assertEquals(0, back.activeTab) // jumped back to a's tab, no new pane
        assertEquals(sid("a"), back.focused)
        assertEquals(2, back.tabs.size)
    }

    @Test
    fun swapTradesTwoPanesSessionsAcrossTabs() {
        // a in tab 0, b in tab 1; swapping moves each into the other's place
        val ws = WorkspaceState().open(sid("a")).openInNewTab(sid("b")).swap(sid("a"), sid("b"))
        assertEquals(Leaf(sid("b")), ws.tabs[0].root)
        assertEquals(Leaf(sid("a")), ws.tabs[1].root)
        assertEquals(sid("a"), ws.tabs[1].focus) // focus followed its session
        // a no-op when either sid is not open
        assertEquals(ws, ws.swap(sid("a"), sid("z")))
    }

    // --- the pane-reorder duplicate-key crash and its three fix layers ---

    // Two sessions on different controllers can share a key string. The model
    // dedupes on the whole Sid, so both are a valid state, but a pane's render
    // identity is its key alone -- two in one tab is the duplicate-key crash.
    private fun sidc(ctl: String, k: String) = Sid(ctl, k)

    private fun leafSids(n: io.nisfeb.reins.ui.PaneNode): List<Sid> = when (n) {
        is Leaf -> listOf(n.sid)
        is Split -> leafSids(n.first) + leafSids(n.second)
    }

    @Test
    fun aDraggedPaneCannotSwapInACrossTabSessionThatSharesAKey() {
        // LAYER 1 -- the drop may only resolve to a pane in the active tab.
        // tab0: p(ctlX,"k") | q(ctl,"q") ; tab1: r(ctlY,"k"). paneBounds still holds
        // r's rect from tab1 (never pruned), here overlapping p's cell. Dragging q
        // and dropping over that cell, unfiltered paneAt could return the cross-tab
        // r, and swap(q, r) would land r(ctlY,"k") in tab0 beside p(ctlX,"k") -- two
        // "k" leaves, the crash. Restricting to active sids makes r an impossible
        // target, so the drop resolves to the real pane under the cursor, p.
        val p = sidc("ctlX", "k")
        val q = sidc("ctl", "q")
        val r = sidc("ctlY", "k")
        val ws = WorkspaceState().open(p).open(q, SplitDir.Vertical).openInNewTab(r).focusTab(0)
        val bounds = mapOf(
            p to Rect(0f, 0f, 100f, 100f),
            q to Rect(100f, 0f, 200f, 100f),
            r to Rect(0f, 0f, 100f, 100f), // stale cross-tab rect overlapping p's cell
        )
        val active = ws.activeSids().toSet()
        // drag q, drop over the LEFT cell (p's). Unfiltered this can pick r; filtered
        // it must pick p -- the active-tab pane actually under the cursor.
        assertEquals(p, paneAt(bounds, Offset(50f, 50f), exclude = q, among = active))
        // and the swap it drives keeps every tab free of a duplicate render key
        assertFalse(ws.swap(q, p).hasDuplicateLeafKeys())
    }

    @Test
    fun swapCanCollideKeysButTheFullSidsStayDistinct() {
        // LAYER 3 -- swap is a general cross-tab op and CAN leave a tab holding two
        // same-key sids (so layer 1 must stop the UI ever asking for it). When it
        // does, the two leaves are still distinct whole Sids, so a render key built
        // from controller+key stays unique and cannot crash.
        val a = sidc("ctlX", "k")
        val b = sidc("ctl", "b")
        val c = sidc("ctlY", "k")
        val ws = WorkspaceState().open(a).open(b).openInNewTab(c)
        val collided = ws.swap(b, c) // tab0 becomes {a(ctlX,k), c(ctlY,k)}
        assertTrue(collided.hasDuplicateLeafKeys()) // bare keys collide
        val sids = leafSids(collided.tabs[0].root!!)
        assertEquals(sids.size, sids.toSet().size) // but the whole Sids are distinct
        assertEquals(sids.size, sids.map { "${it.controller}/${it.key}" }.toSet().size) // so composite keys are unique
    }

    @Test
    fun fromJsonRepairsAPersistedTabWithCollidingKeys() {
        // a corrupt/legacy saved workspace: one tab holds two leaves whose keys
        // collide (same "k", different controller). Loading must drop the dup so
        // the rendered tree can never crash on a duplicate SaveableStateProvider key.
        val json = "{\"tabs\":[{\"root\":{\"type\":\"io.nisfeb.reins.ui.Split\"," +
            "\"dir\":\"Vertical\",\"ratio\":0.5," +
            "\"first\":{\"type\":\"io.nisfeb.reins.ui.Leaf\",\"sid\":{\"controller\":\"ctlX\",\"key\":\"k\"}}," +
            "\"second\":{\"type\":\"io.nisfeb.reins.ui.Leaf\",\"sid\":{\"controller\":\"ctlY\",\"key\":\"k\"}}}," +
            "\"focus\":{\"controller\":\"ctlY\",\"key\":\"k\"}}],\"activeTab\":0}"
        val ws = WorkspaceState.fromJson(json)
        assertFalse(ws.hasDuplicateLeafKeys())
        assertEquals(1, ws.tabs.size)
        assertEquals(Leaf(sidc("ctlX", "k")), ws.tabs[0].root) // first leaf kept, dup dropped
        assertEquals(sidc("ctlX", "k"), ws.tabs[0].focus) // focus fell back to the survivor
    }

    @Test
    fun closingAPaneCollapsesTheSplitIntoItsSibling() {
        val ws = WorkspaceState().open(sid("a")).open(sid("b")).close(sid("b"))
        assertEquals(Leaf(sid("a")), ws.active!!.root) // split gone, sibling promoted
        assertEquals(sid("a"), ws.focused) // focus fell back to the survivor
    }

    @Test
    fun closingTheLastPaneRemovesTheTab() {
        val ws = WorkspaceState().openInNewTab(sid("a")).openInNewTab(sid("b"))
        val after = ws.close(sid("b"))
        assertEquals(1, after.tabs.size)
        assertEquals(0, after.activeTab)
        assertEquals(setOf(sid("a")), after.openSids())
        assertTrue(after.close(sid("a")).tabs.isEmpty()) // last tab gone, empty workspace
    }

    @Test
    fun closeAllDropsEveryGivenSessionAcrossTabs() {
        val ws = WorkspaceState().open(sid("a")).open(sid("b")).openInNewTab(sid("c"))
        val after = ws.closeAll(setOf(sid("b"), sid("c")))
        assertEquals(setOf(sid("a")), after.openSids())
    }

    @Test
    fun resizeSetsAndClampsTheRatioAtAPath() {
        val ws = WorkspaceState().open(sid("a")).open(sid("b"))
        assertEquals(0.3f, (ws.resize(0, emptyList(), 0.3f).active!!.root as Split).ratio)
        // below the minimum clamps up, not to zero
        assertEquals(MIN_RATIO, (ws.resize(0, emptyList(), 0.0f).active!!.root as Split).ratio)
    }

    @Test
    fun jsonRoundTripsAWholeWorkspace() {
        val ws = WorkspaceState().open(sid("a")).open(sid("b"), SplitDir.Horizontal).openInNewTab(sid("c"))
        assertEquals(ws, WorkspaceState.fromJson(ws.toJson()))
    }

    @Test
    fun corruptJsonFallsBackToEmpty() {
        assertTrue(WorkspaceState.fromJson("not json {").tabs.isEmpty())
        assertTrue(WorkspaceState.fromJson(null).tabs.isEmpty())
        assertTrue(WorkspaceState.fromJson("").tabs.isEmpty())
    }

    @Test
    fun fromJsonClampsAnOutOfRangeActiveTab() {
        val bad = "{\"tabs\":[],\"activeTab\":5}"
        assertEquals(0, WorkspaceState.fromJson(bad).activeTab)
    }

    @Test
    fun renameTabSetsAName() {
        val ws = WorkspaceState().open(sid("a")).openInNewTab(sid("b"))
        val named = ws.renameTab(0, "build")
        assertEquals("build", named.tabs[0].name)
        assertNull(named.tabs[1].name) // the other tab is untouched
    }

    @Test
    fun renameTabBlankRevertsToTheGeneratedLabel() {
        val ws = WorkspaceState().open(sid("a")).renameTab(0, "build")
        assertNull(ws.renameTab(0, "").tabs[0].name)
        assertNull(ws.renameTab(0, "   ").tabs[0].name) // whitespace counts as blank
        assertNull(ws.renameTab(0, null).tabs[0].name)
    }

    @Test
    fun renameTabIgnoresAnOutOfRangeIndex() {
        val ws = WorkspaceState().open(sid("a"))
        assertEquals(ws, ws.renameTab(5, "x"))
        assertEquals(ws, ws.renameTab(-1, "x"))
    }

    @Test
    fun jsonRoundTripsATabName() {
        val ws = WorkspaceState().open(sid("a")).openInNewTab(sid("b")).renameTab(1, "deploy")
        assertEquals(ws, WorkspaceState.fromJson(ws.toJson()))
        assertEquals("deploy", WorkspaceState.fromJson(ws.toJson()).tabs[1].name)
    }

    @Test
    fun fromJsonLoadsOldSavedJsonWithoutANameField() {
        // a workspace saved before tab names existed: no "name" key on the tab
        val old = "{\"tabs\":[{\"root\":{\"type\":\"io.nisfeb.reins.ui.Leaf\"," +
            "\"sid\":{\"controller\":\"~zod\",\"key\":\"a\"}}," +
            "\"focus\":{\"controller\":\"~zod\",\"key\":\"a\"}}],\"activeTab\":0}"
        val ws = WorkspaceState.fromJson(old)
        assertEquals(1, ws.tabs.size)
        assertNull(ws.tabs[0].name) // defaults to null, loads cleanly
        assertEquals(Leaf(sid("a")), ws.tabs[0].root)
    }
}
