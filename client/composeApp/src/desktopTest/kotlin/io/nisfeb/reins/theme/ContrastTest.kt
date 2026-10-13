package io.nisfeb.reins.theme

import androidx.compose.ui.graphics.Color
import io.nisfeb.reins.ui.terminalPalette
import io.nisfeb.reins.ui.theme.contrast
import io.nisfeb.reins.ui.theme.talonColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The terminal's text colours against its background, by WCAG 2 contrast. */
class ContrastTest {
    @Test
    fun builtInTerminalTextMeetsAA() {
        for (dark in listOf(false, true)) {
            val p = terminalPalette(talonColors(dark))
            for ((name, c) in listOf("accent" to p.accent, "add" to p.add, "dim" to p.dim,
                "remove" to p.remove, "warn" to p.warn, "fg" to p.fg, "bright" to p.bright)) {
                val r = contrast(c, p.bg)
                assertTrue(r >= 4.5f, "${if (dark) "dark" else "light"} $name: $r")
            }
        }
    }

    @Test
    fun lightModeTextUsesTheOnContainerRoles() {
        val light = talonColors(false)
        assertEquals(light.onPrimaryContainer, terminalPalette(light).accent)
        assertEquals(light.onTertiaryContainer, terminalPalette(light).add)
        val dark = talonColors(true)
        assertEquals(dark.primary, terminalPalette(dark).accent)
        assertEquals(dark.tertiary, terminalPalette(dark).add)
    }

    @Test
    fun aWarningIsNotAnError() {
        for (dark in listOf(false, true)) {
            val p = terminalPalette(talonColors(dark))
            assertNotEquals(p.remove, p.warn)
            assertNotEquals(p.accent, p.warn)
        }
    }

    @Test
    fun anUnreadableAccentFallsBackToText() {
        // a profile colour near the dark background
        val dark = talonColors(true).copy(primary = Color(0xFF1A1A2A))
        assertEquals(dark.onSurface, terminalPalette(dark).accent)
        // a readable one is kept
        val ok = talonColors(true).copy(primary = Color(0xFF38BDF8))
        assertEquals(Color(0xFF38BDF8), terminalPalette(ok).accent)
        // a pale custom theme in light mode
        val pale = talonColors(false).copy(onPrimaryContainer = Color(0xFFF0F0F0))
        assertEquals(pale.onSurface, terminalPalette(pale).accent)
    }

    @Test
    fun contrastIsWcag() {
        assertEquals(21f, contrast(Color.Black, Color.White), 0.01f)
        assertEquals(1f, contrast(Color.Red, Color.Red), 0.01f)
    }
}
