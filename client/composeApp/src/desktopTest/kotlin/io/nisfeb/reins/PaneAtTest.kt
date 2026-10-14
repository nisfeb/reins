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
}
