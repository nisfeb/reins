package io.nisfeb.reins.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import io.nisfeb.reins.ui.theme.contrast
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

// The terminal look of the session screen (v0.1.5), shared with the Tasks
// screen. Its palette is the app theme's (talon's, or the talon theme the
// user picked), mapped onto Material roles the way talon colours its own
// surfaces; see [terminalPalette].

/** The terminal's colours: its background and surfaces, and its text. */
internal data class TerminalPalette(
    val bg: Color, val panel: Color, val line: Color,
    val fg: Color, val bright: Color, val dim: Color,
    val accent: Color, val warn: Color, val add: Color, val remove: Color,
    /** A user turn's band, and its text, `›` prompt and dim notes, each AA on the band. */
    val userBand: Color = bg, val userText: Color = fg, val userAccent: Color = accent, val userDim: Color = dim,
)

/**
 * The terminal palette for [s]. Every colour here but the surfaces is
 * text, so in light mode the accent and additions take the darker
 * on-container roles (tertiary is a fill there, too pale to read), and
 * each text colour is pulled toward onSurface until it meets WCAG AA
 * (4.5:1) on the background. The accent follows primary (a profile or
 * custom colour): in light mode darkened toward black until it reaches
 * 4.5:1, keeping its hue; in dark mode one under 3:1 becomes onSurface
 * outright. A warning is amber between error and the accent, apart from
 * both.
 */
internal fun terminalPalette(s: ColorScheme): TerminalPalette {
    val bg = s.background
    val dark = bg.luminance() < 0.5f
    fun readable(c: Color, on: Color = bg): Color {
        var t = 0f
        var out = c
        while (contrast(out, on) < 4.5f && t < 1f) { t += 0.1f; out = lerp(c, s.onSurface, t) }
        return out
    }
    // light: the accent (a profile or custom colour) darkened just enough to
    // read, so it keeps its own hue; dark: as it is, or text if unreadable
    fun darkened(c: Color, on: Color = bg): Color {
        var t = 0f
        var out = c
        while (contrast(out, on) < 4.5f && t < 1f) { t += 0.02f; out = lerp(c, Color.Black, t) }
        return out
    }
    val accent = if (dark) s.primary.let { if (contrast(it, bg) < 3f) s.onSurface else readable(it) }
        else darkened(s.primary)
    val warnBase = lerp(s.error, if (dark) s.primary else s.onPrimaryContainer, 0.5f)
    return TerminalPalette(
        bg = bg, panel = s.surfaceContainer, line = s.outlineVariant,
        fg = readable(s.onSurface), bright = readable(s.onBackground), dim = readable(s.onSurfaceVariant),
        accent = accent,
        warn = readable(warnBase),
        add = readable(if (dark) s.tertiary else s.onTertiaryContainer),
        remove = readable(s.error),
        userBand = s.surfaceContainerHigh,
        userText = readable(s.onSurface, s.surfaceContainerHigh),
        userAccent = if (dark) readable(accent, s.surfaceContainerHigh) else darkened(accent, s.surfaceContainerHigh),
        userDim = readable(s.onSurfaceVariant, s.surfaceContainerHigh),
    )
}

internal val TermBg: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background
internal val TermPanel: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainer
internal val TermLine: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.outlineVariant
internal val TermFg: Color @Composable @ReadOnlyComposable get() = terminalPalette(MaterialTheme.colorScheme).fg
internal val TermBright: Color @Composable @ReadOnlyComposable get() = terminalPalette(MaterialTheme.colorScheme).bright
internal val TermDim: Color @Composable @ReadOnlyComposable get() = terminalPalette(MaterialTheme.colorScheme).dim
internal val TermAccent: Color @Composable @ReadOnlyComposable get() = terminalPalette(MaterialTheme.colorScheme).accent
internal val TermWarn: Color @Composable @ReadOnlyComposable get() = terminalPalette(MaterialTheme.colorScheme).warn
internal val TermAdd: Color @Composable @ReadOnlyComposable get() = terminalPalette(MaterialTheme.colorScheme).add
internal val TermRemove: Color @Composable @ReadOnlyComposable get() = terminalPalette(MaterialTheme.colorScheme).remove

internal fun TextStyle.mono() = copy(fontFamily = FontFamily.Monospace)

/** The app theme's colours in monospace type. */
@Composable
internal fun TerminalTheme(content: @Composable () -> Unit) {
    val t = MaterialTheme.typography
    val typography = Typography(
        displayLarge = t.displayLarge.mono(), displayMedium = t.displayMedium.mono(),
        displaySmall = t.displaySmall.mono(), headlineLarge = t.headlineLarge.mono(),
        headlineMedium = t.headlineMedium.mono(), headlineSmall = t.headlineSmall.mono(),
        titleLarge = t.titleLarge.mono(), titleMedium = t.titleMedium.mono(),
        titleSmall = t.titleSmall.mono(), bodyLarge = t.bodyLarge.mono(),
        bodyMedium = t.bodyMedium.mono(), bodySmall = t.bodySmall.mono(),
        labelLarge = t.labelLarge.mono(), labelMedium = t.labelMedium.mono(),
        labelSmall = t.labelSmall.mono(),
    )
    MaterialTheme(colorScheme = MaterialTheme.colorScheme, typography = typography, shapes = TerminalShapes, content = content)
}
