package io.nisfeb.reins.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

/**
 * Material 3 wrapper that picks a light/dark scheme from the system setting.
 * Deliberately minimal — no custom palette; the platform defaults are fine for
 * v1 and visual polish is a later pass.
 */
@Composable
fun ReinsTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = colors, content = content)
}
