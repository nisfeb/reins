package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.nisfeb.reins.ui.theme.Radii

/**
 * A form in a dialog, with Cancel beside its [confirmButton]. Untouched, it
 * closes on Cancel, back or a tap outside. Once [changed], a tap outside
 * does nothing and back or Cancel asks before throwing the edits away.
 */
@Composable
fun FormDialog(
    changed: Boolean,
    onCancel: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
) {
    var asking by remember { mutableStateOf(false) }
    val cancel = { if (changed) asking = true else onCancel() }
    AlertDialog(
        onDismissRequest = cancel,
        title = title,
        text = text,
        confirmButton = confirmButton,
        dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
        properties = DialogProperties(dismissOnClickOutside = !changed),
    )
    if (asking) DiscardDialog({ asking = false }, onCancel)
}

/** Asked before a form's edits are thrown away. */
@Composable
fun DiscardDialog(onKeep: () -> Unit, onDiscard: () -> Unit) = AlertDialog(
    onDismissRequest = onKeep,
    title = { Text("Discard changes?") },
    confirmButton = { TextButton(onClick = { onKeep(); onDiscard() }) { Text("Discard") } },
    dismissButton = { TextButton(onClick = onKeep) { Text("Keep editing") } },
)

/**
 * A form over the page it was opened from: a dialog in a wide window, a
 * sheet from the bottom on a phone. The [content] scrolls (unless it has a
 * list of its own, [scrolls] false) and the [footer] stays in view, over
 * the keyboard and in a short window alike. A press outside, back or
 * Escape is [onClose].
 */
@Composable
fun SheetPage(
    title: String,
    onClose: () -> Unit,
    footer: @Composable RowScope.() -> Unit,
    scrolls: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val close by rememberUpdatedState(onClose)
    // always, or the page behind would take back for itself
    PlatformBackHandler(enabled = true, onBack = onClose)
    BoxWithConstraints(
        Modifier.fillMaxSize().background(colors.scrim.copy(alpha = 0.32f))
            // taps, not clickable: that would read the whole form out as one button
            .pointerInput(Unit) { detectTapGestures { close() } }
            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { onClose(); true } else false }
            .statusBarsPadding(),
    ) {
        val phone = maxWidth < NARROW_SCREEN
        val top = if (phone) 0.dp else minOf(maxHeight / 12, 64.dp)
        Surface(
            color = colors.surface, contentColor = colors.onSurface, shadowElevation = 16.dp,
            shape = if (phone) Radii.lg.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp)) else Radii.lg,
            modifier = Modifier.align(if (phone) Alignment.BottomCenter else Alignment.TopCenter).padding(top = top)
                .widthIn(max = if (phone) Dp.Unspecified else 580.dp).fillMaxWidth().heightIn(max = maxHeight - top * 2)
                // a press inside is not a press outside
                .pointerInput(Unit) { detectTapGestures {} },
        ) {
            Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp).semantics { heading() })
                Column(
                    Modifier.weight(1f, fill = false).then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                    content = content,
                )
                HorizontalDivider(color = colors.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically,
                    content = footer,
                )
            }
        }
    }
}

/** A labelled dropdown over [options], showing [current]; [show] names each option. */
@Composable
fun Choice(label: String, current: String, options: List<String>, show: (String) -> String = { it }, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = label }) { Text(current) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(show(o)) }, onClick = { open = false; onPick(o) }) }
            }
        }
    }
}
