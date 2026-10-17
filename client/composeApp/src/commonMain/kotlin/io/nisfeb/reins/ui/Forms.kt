package io.nisfeb.reins.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
