package io.nisfeb.reins.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.nisfeb.reins.ui.theme.AccentMode
import io.nisfeb.reins.ui.theme.AccentSettings
import io.nisfeb.reins.ui.theme.CustomTheme
import io.nisfeb.reins.ui.theme.PrefsThemePreference
import io.nisfeb.reins.ui.theme.ThemePreference
import io.nisfeb.reins.ui.theme.ThemeSettings
import io.nisfeb.reins.ui.theme.TalonTypography
import io.nisfeb.reins.ui.theme.accentOverride
import io.nisfeb.reins.ui.theme.customScheme
import io.nisfeb.reins.ui.theme.effectiveDark
import io.nisfeb.reins.ui.theme.hex
import io.nisfeb.reins.ui.theme.parseHexColor
import io.nisfeb.reins.ui.theme.resolveDark
import io.nisfeb.reins.ui.theme.talonColors
import io.nisfeb.reins.ui.theme.toHsv
import io.nisfeb.reins.urbit.MemoryPrefs
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ported from talon's CustomThemeTest / PaletteTest, plus reins's mode and accent resolution. */
class CustomThemeTest {
    private val ocean = CustomTheme("a1", "Ocean", dark = true, primary = "#38BDF8", secondary = "#A78BFA",
        tertiary = "#34D399", background = "#0B1120", surface = "#111827")

    @Test
    fun onColorsReadAgainstTheirSurfaces() {
        val s = customScheme(ocean)
        fun contrast(a: Color, b: Color): Float {
            val l1 = a.luminance() + 0.05f
            val l2 = b.luminance() + 0.05f
            return maxOf(l1, l2) / minOf(l1, l2)
        }
        assertTrue(contrast(s.onPrimary, s.primary) > 3f)
        assertTrue(contrast(s.onSurface, s.surface) > 7f)
        assertTrue(contrast(s.onBackground, s.background) > 7f)
        assertTrue(contrast(s.onPrimaryContainer, s.primaryContainer) > 3f)
        assertEquals(Color(0xFF38BDF8), s.primary)
        assertFalse(s.surfaceContainerHigh == s.surface, "the surface ramp must step")
    }

    @Test
    fun derivationMatchesTalonsRules() {
        // ink on a light colour, paper on a dark one (luminance > 0.4)
        val s = customScheme(ocean)
        assertEquals(Color(0xFF1C1917), s.onPrimary)
        assertEquals(Color(0xFFFAFAF9), s.onBackground)
        assertEquals(Color(0xFF0B1120), s.background)
        assertEquals(Color(0xFF111827), s.surface)
        // a dark theme's inverse surface is paper; a light one's is ink
        assertEquals(Color(0xFFFAFAF9), s.inverseSurface)
        val light = customScheme(ocean.copy(dark = false, background = "#FFFFFF", surface = "#F5F5F4"))
        assertEquals(Color(0xFF1C1917), light.inverseSurface)
        assertEquals(Color.White, light.surfaceBright)
        // a bad hex falls back to the built-in palette's colour
        assertEquals(talonColors(true).secondary, customScheme(ocean.copy(secondary = "nope")).secondary)
    }

    @Test
    fun settingsRoundTripAndValidate() {
        val settings = ThemeSettings(listOf(ocean), activeId = "a1")
        assertEquals(settings, ThemeSettings.fromJson(settings.toJson()))
        assertEquals(ocean, settings.active)
        assertNull(ThemeSettings.fromJson("not json"))
        assertNull(ThemeSettings.fromJson(""))
        assertFalse(ocean.copy(primary = "blue").valid)
        assertFalse(ocean.copy(name = " ").valid)
        assertTrue(CustomTheme.blank(dark = false, id = "x").copy(name = "Paper").valid)
        assertEquals("#38BDF8", Color(0xFF38BDF8).hex())
        assertEquals(Color(0xFF38BDF8), parseHexColor(" #38bdf8 "))
        assertNull(parseHexColor("#38BDF"))
    }
}

class PaletteTest {
    /** Material's baseline surface roles are lavender; ours must be the stone palette in both modes. */
    @Test
    fun surfaceRolesAreOurs() {
        val light = talonColors(false)
        val dark = talonColors(true)
        for ((ours, baseline) in listOf(light to lightColorScheme(), dark to darkColorScheme())) {
            assertNotEquals(baseline.surfaceContainer, ours.surfaceContainer)
            assertNotEquals(baseline.surfaceContainerHigh, ours.surfaceContainerHigh)
            assertNotEquals(baseline.surfaceTint, ours.surfaceTint)
            assertNotEquals(ours.primary, ours.surfaceTint, "elevation must not wash surfaces in the accent")
        }
        assertEquals(Color(0xFFF5F5F4), light.surfaceContainer)
        assertEquals(Color(0xFFFAFAF9), light.background)
        // talon's brand: amber on stone (light), amber on night (dark)
        assertEquals(Color(0xFFF59E0B), light.primary)
        assertEquals(Color(0xFFFBBF24), dark.primary)
        assertEquals(Color(0xFF0F0D1A), dark.background)
        assertEquals(Color(0xFF1A1625), dark.surface)
    }

    @Test
    fun typographyIsTalons() {
        assertEquals(40.sp, TalonTypography.displayLarge.fontSize)
        assertEquals(16.sp, TalonTypography.titleMedium.fontSize)
        assertEquals(22.sp, TalonTypography.bodyLarge.lineHeight)
        assertEquals(11.sp, TalonTypography.labelSmall.fontSize)
    }
}

class ColorWheelTest {
    @Test
    fun hsvRoundTrips() {
        for (c in listOf(Color(0xFF38BDF8), Color(0xFFF59E0B), Color(0xFF1C1917), Color.White, Color(0xFF7F1D1D))) {
            val back = c.toHsv().toColor()
            assertTrue(
                kotlin.math.abs(back.red - c.red) < 0.01f &&
                    kotlin.math.abs(back.green - c.green) < 0.01f &&
                    kotlin.math.abs(back.blue - c.blue) < 0.01f,
                "round trip $c",
            )
        }
        assertEquals(0f, Color.White.toHsv().s)
        assertTrue(kotlin.math.abs(Color(0xFFFF0000).toHsv().h) < 0.01f)
    }
}

class ModeTest {
    @Test
    fun modeResolvesAgainstTheSystem() {
        assertTrue(resolveDark(ThemePreference.Mode.System, systemDark = true))
        assertFalse(resolveDark(ThemePreference.Mode.System, systemDark = false))
        assertFalse(resolveDark(ThemePreference.Mode.Light, systemDark = true))
        assertTrue(resolveDark(ThemePreference.Mode.Dark, systemDark = false))
    }

    @Test
    fun aCustomThemeBringsItsOwnMode() {
        val paper = CustomTheme.blank(dark = false, id = "p").copy(name = "Paper")
        assertFalse(effectiveDark(paper, darkTheme = true))
        assertTrue(effectiveDark(paper.copy(dark = true), darkTheme = false))
        assertTrue(effectiveDark(null, darkTheme = true))
    }

    @Test
    fun modeIsPerDeviceInPrefs() {
        val prefs = MemoryPrefs()
        val pref = PrefsThemePreference(prefs)
        assertEquals(ThemePreference.Mode.System, pref.mode.value)
        pref.setMode(ThemePreference.Mode.Dark)
        assertEquals(ThemePreference.Mode.Dark, pref.mode.value)
        assertEquals(ThemePreference.Mode.Dark, PrefsThemePreference(prefs).mode.value)
        prefs.put("themeMode", "garbage")
        assertEquals(ThemePreference.Mode.System, PrefsThemePreference(prefs).mode.value)
    }
}

class AccentTest {
    private val profile = Color(0xFFFF5050)

    @Test
    fun unsetFollowsShipCount() {
        val unset = AccentSettings()
        assertEquals(AccentMode.Profile, unset.mode)
        assertNull(accentOverride(unset, multiShip = false, profileColor = profile))
        assertEquals(profile, accentOverride(unset, multiShip = true, profileColor = profile))
    }

    @Test
    fun modesResolve() {
        val on = AccentSettings(enabled = true)
        assertEquals(profile, accentOverride(on, false, profile))
        assertNull(accentOverride(on, false, null))
        assertNull(accentOverride(on.copy(mode = AccentMode.Brand), false, profile))
        assertEquals(Color(0xFF38BDF8), accentOverride(on.copy(mode = AccentMode.Custom, customHex = "#38BDF8"), false, profile))
        assertNull(accentOverride(on.copy(mode = AccentMode.Custom, customHex = "bad"), false, profile))
        // explicitly off stays off for a multi-ship user
        assertNull(accentOverride(AccentSettings(enabled = false), true, profile))
    }
}
