package io.nisfeb.reins.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.tint
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Keys that only modify, never a chord on their own; ignored while capturing. */
private val MODIFIER_KEYS = setOf(
    Key.CtrlLeft, Key.CtrlRight, Key.ShiftLeft, Key.ShiftRight,
    Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight,
)

/**
 * The Keyboard settings screen: every rebindable [KeyCommand] with its current
 * chord. Tap a row to capture the next chord (Esc cancels); a clash with another
 * command shows a warning and is rejected. Each row has Reset to its default, and
 * a Reset all sits in the bar. Every change is persisted through [onChange].
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun KeymapSettingsScreen(
    keymap: Keymap,
    onChange: (Keymap) -> Unit,
    onBack: () -> Unit,
    /** Rendered inside the Settings nav: drop the Scaffold + top bar, show just the body. */
    embedded: Boolean = false,
) {
    // the command currently in capture mode, or null when idle
    var capturing by remember { mutableStateOf<KeyCommand?>(null) }
    // the last rejected chord and the command it clashed with, to warn the user
    var clash by remember { mutableStateOf<Pair<KeyChord, KeyCommand>?>(null) }
    val conflicts = remember(keymap) { keymap.conflicts() }

    val body: @Composable (PaddingValues) -> Unit = { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Text(
                "Tap a shortcut to rebind it, then press the new keys. Esc cancels. " +
                    "Ctrl+1 to Ctrl+9 focus the Nth pane and are reserved.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            GroupHeader("Shortcuts", count = KeyCommand.entries.size)
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).padding(horizontal = 8.dp)
                .clip(Radii.lg).background(panelColor())) {
                itemsIndexed(KeyCommand.entries.toList(), key = { _, it -> it.name }) { i, cmd ->
                    if (i > 0) PanelDivider()
                    val chord = keymap.chordFor(cmd)
                    val conflicted = chord != null && (conflicts[chord]?.size ?: 0) > 1
                    KeymapRow(
                        label = cmd.label,
                        chordLabel = chord?.label ?: "—",
                        capturing = capturing == cmd,
                        conflicted = conflicted,
                        onStartCapture = { capturing = cmd; clash = null },
                        onReset = { onChange(keymap.reset(cmd)); if (capturing == cmd) capturing = null; clash = null },
                        onChord = { c ->
                            val other = keymap.conflictWith(cmd, c)
                            if (other != null) {
                                clash = c to other           // reject, keep capturing so they can try again
                            } else {
                                onChange(keymap.rebind(cmd, c)); capturing = null; clash = null
                            }
                        },
                        onCancel = { capturing = null; clash = null },
                    )
                }
            }
            val c = clash
            if (c != null) Text(
                "${c.first.label} is already bound to ${c.second.label}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
    if (embedded) { body(PaddingValues(0.dp)); return }
    Scaffold(
        topBar = {
            ReinsTopBar(
                title = { Text("Keyboard") },
                navigationIcon = { TextButton(onClick = onBack) { Text("‹ Back") } },
                actions = {
                    TextButton(onClick = { onChange(Keymap.defaults()); clash = null; capturing = null }) {
                        Text("Reset all")
                    }
                },
            )
        },
    ) { pad -> body(pad) }
}

/**
 * One command's row: its [label], its [chordLabel] in a tappable chip (tap to
 * capture), and a Reset. In capture mode the chip is focused and listens for the
 * next non-modifier key-down; Esc cancels. A [conflicted] chord shows in error.
 */
@Composable
private fun KeymapRow(
    label: String,
    chordLabel: String,
    capturing: Boolean,
    conflicted: Boolean,
    onStartCapture: () -> Unit,
    onReset: () -> Unit,
    onChord: (KeyChord) -> Unit,
    onCancel: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(capturing) { if (capturing) runCatching { focus.requestFocus() } }
    fun onKey(ev: KeyEvent): Boolean {
        if (!capturing || ev.type != KeyEventType.KeyDown) return false
        if (ev.key == Key.Escape) { onCancel(); return true }
        if (ev.key in MODIFIER_KEYS) return true          // wait for the real key
        KeyChord.of(ev)?.let(onChord)
        return true
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        val chipColor = when {
            capturing -> tint(MaterialTheme.colorScheme.primaryFixed, 0.16f)
            conflicted -> tint(MaterialTheme.colorScheme.error, 0.16f)
            else -> cardColor()
        }
        Surface(
            color = chipColor,
            shape = Radii.sm,
            modifier = Modifier
                .border(1.dp, when {
                    capturing -> MaterialTheme.colorScheme.primary
                    conflicted -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.outlineVariant
                }, Radii.sm)
                .focusRequester(focus)
                .focusable()
                .onPreviewKeyEvent(::onKey)
                .clickable { if (capturing) onCancel() else onStartCapture() }
                .semantics { contentDescription = "$label shortcut: $chordLabel" },
        ) {
            Text(
                if (capturing) "Press keys…" else chordLabel,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (conflicted) FontWeight.Bold else FontWeight.Normal,
            )
        }
        TextButton(onClick = onReset) { Text("Reset") }
    }
}
