package io.nisfeb.reins

import io.nisfeb.reins.ui.BarChartGlyph
import io.nisfeb.reins.ui.SearchGlyph
import org.junit.Test
import kotlin.test.assertEquals

/**
 * The flat rail glyphs (replacing the old colour emoji) build as 24x24
 * monochrome vectors so they match the other rail icons' box.
 */
class GlyphsTest {

    @Test
    fun barChartGlyphIsA24x24Vector() {
        assertEquals("BarChart", BarChartGlyph.name)
        assertEquals(24f, BarChartGlyph.defaultWidth.value)
        assertEquals(24f, BarChartGlyph.defaultHeight.value)
        assertEquals(24f, BarChartGlyph.viewportWidth)
        assertEquals(24f, BarChartGlyph.viewportHeight)
    }

    @Test
    fun searchGlyphIsA24x24Vector() {
        assertEquals("Search", SearchGlyph.name)
        assertEquals(24f, SearchGlyph.viewportWidth)
        assertEquals(24f, SearchGlyph.viewportHeight)
    }
}
