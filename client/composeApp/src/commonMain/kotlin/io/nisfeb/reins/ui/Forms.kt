package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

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
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Discard changes?") },
        confirmButton = { TextButton(onClick = { asking = false; onCancel() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Keep editing") } },
    )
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
