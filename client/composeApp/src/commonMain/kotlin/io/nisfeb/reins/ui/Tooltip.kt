package io.nisfeb.reins.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Wraps an icon-only [content] button so hovering (desktop) or long-pressing
 * (touch) reveals [label] in a plain tooltip. Harmless on Android, a nicety on
 * desktop where a bare glyph gives no hint of what it does. The label should
 * match the button's own contentDescription.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IconTooltip(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        modifier = modifier,
    ) {
        content()
    }
}
