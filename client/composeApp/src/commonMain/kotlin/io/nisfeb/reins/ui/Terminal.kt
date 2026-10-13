package io.nisfeb.reins.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

// The terminal look of the session screen (v0.1.5), shared with the Tasks
// screen, which sets it in the brand's amber on navy.

internal val TermBg = Color(0xFF0D1117)
internal val TermPanel = Color(0xFF161B22)
internal val TermLine = Color(0xFF30363D)
internal val TermFg = Color(0xFFC9D1D9)
internal val TermBright = Color(0xFFF0F6FC)
internal val TermDim = Color(0xFF8B949E)
internal val TermAccent = Color(0xFF58A6FF)
internal val TermWarn = Color(0xFFD29922)
internal val TermAdd = Color(0xFF3FB950)
internal val TermRemove = Color(0xFFF85149)

/** The brand palette (branding/icon-src.svg): amber on deep navy. */
internal val BrandNavy = Color(0xFF101541)
internal val BrandPanel = Color(0xFF171C52)
internal val BrandAmber = Color(0xFFF9A804)

internal fun TextStyle.mono() = copy(fontFamily = FontFamily.Monospace)

/** Dark, monospace, whatever the system theme; [bg], [panel] and [accent] set its colours. */
@Composable
internal fun TerminalTheme(
    bg: Color = TermBg, panel: Color = TermPanel, accent: Color = TermAccent,
    content: @Composable () -> Unit,
) {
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
    val colors = darkColorScheme(
        primary = accent, background = bg, onBackground = TermFg,
        surface = bg, onSurface = TermFg, surfaceVariant = panel,
        onSurfaceVariant = TermDim, outlineVariant = TermLine,
        secondaryContainer = panel, onSecondaryContainer = TermFg,
        errorContainer = Color(0xFF3D1418), onErrorContainer = Color(0xFFFFDCD7),
    )
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
