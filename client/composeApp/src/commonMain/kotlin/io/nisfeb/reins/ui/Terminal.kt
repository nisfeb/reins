package io.nisfeb.reins.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

// The terminal look of the session screen (v0.1.5), shared with the Tasks
// screen. Its palette is the app theme's (talon's, or the talon theme the
// user picked), mapped onto Material roles the way talon colours its own
// surfaces: text on surfaces, muted text in onSurfaceVariant, the accent in
// primary, additions in tertiary (talon's emerald), failures in error.

internal val TermBg: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.background
internal val TermPanel: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.surfaceContainer
internal val TermLine: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.outlineVariant
internal val TermFg: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurface
internal val TermBright: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onBackground
internal val TermDim: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.onSurfaceVariant
internal val TermAccent: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.primary
internal val TermWarn: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.error
internal val TermAdd: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.tertiary
internal val TermRemove: Color @Composable @ReadOnlyComposable get() = MaterialTheme.colorScheme.error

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
    MaterialTheme(colorScheme = MaterialTheme.colorScheme, typography = typography, content = content)
}
