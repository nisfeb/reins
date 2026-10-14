package io.nisfeb.reins

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.paneAt
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The pure selector that resolves which pane a drag point lands on. */
class PaneAtTest {

    private fun sid(k: String) = Sid("ctl", k)

    // two side-by-side panes with a gap between them
    private val bounds = mapOf(
        sid("a") to Rect(0f, 0f, 100f, 100f),
        sid("b") to Rect(120f, 0f, 220f, 100f),
    )

    @Test
    fun hitInsideARectPicksThatPane() {
        assertEquals(sid("b"), paneAt(bounds, Offset(150f, 50f), exclude = sid("a")))
    }

    @Test
    fun missInTheGapReturnsNull() {
        assertNull(paneAt(bounds, Offset(110f, 50f), exclude = sid("a")))
    }

    @Test
    fun pointOutsideEveryRectReturnsNull() {
        assertNull(paneAt(bounds, Offset(500f, 500f), exclude = sid("a")))
    }

    @Test
    fun theDraggedPaneIsExcludedEvenWhenThePointIsOverIt() {
        // point sits inside a's rect, but a is the pane being dragged
        assertNull(paneAt(bounds, Offset(50f, 50f), exclude = sid("a")))
    }

    @Test
    fun picksTheContainingPaneNotTheExcludedOne() {
        // dragging b, point over a -> resolves to a
        assertEquals(sid("a"), paneAt(bounds, Offset(50f, 50f), exclude = sid("b")))
    }

    @Test
    fun aDropOnlyResolvesToAPaneInTheAllowedSet() {
        // paneBounds still holds a stale/other-tab rect for c overlapping b's cell;
        // a drop must not resolve to c because it is not in the active tab's sids.
        val stale = bounds + (sid("c") to Rect(120f, 0f, 220f, 100f))
        // without a filter the stale entry can win (whichever iterates first)
        val among = setOf(sid("a"), sid("b"))
        assertEquals(sid("b"), paneAt(stale, Offset(150f, 50f), exclude = sid("a"), among = among))
        // a point over only the stale pane resolves to nothing once filtered
        val onlyC = mapOf(sid("c") to Rect(300f, 0f, 400f, 100f))
        assertNull(paneAt(onlyC, Offset(350f, 50f), exclude = sid("a"), among = among))
    }
}
