package io.nisfeb.reins

import io.nisfeb.reins.ui.SIDE_PANE_WIDTH_MAX
import io.nisfeb.reins.ui.SIDE_PANE_WIDTH_MIN
import io.nisfeb.reins.ui.clampSidePaneWidth
import org.junit.Test
import kotlin.test.assertEquals

/** The side pane's drag width stays inside its min..max range. */
class SidePaneWidthTest {

    @Test
    fun inRangeWidthIsUnchanged() {
        assertEquals(320f, clampSidePaneWidth(320f))
    }

    @Test
    fun belowMinClampsUpToMin() {
        assertEquals(SIDE_PANE_WIDTH_MIN, clampSidePaneWidth(0f))
        assertEquals(SIDE_PANE_WIDTH_MIN, clampSidePaneWidth(SIDE_PANE_WIDTH_MIN - 50f))
    }

    @Test
    fun aboveMaxClampsDownToMax() {
        assertEquals(SIDE_PANE_WIDTH_MAX, clampSidePaneWidth(SIDE_PANE_WIDTH_MAX + 200f))
    }
}
