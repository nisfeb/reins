package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.NotifyPrefs

/** A switch per notification trigger; each change applies at once. */
@Composable
fun NotifySettingsDialog(prefs: NotifyPrefs, onChange: (NotifyPrefs) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Notifications") },
        text = {
            Column {
                Toggle("Permission requests", prefs.permission) { onChange(prefs.copy(permission = it)) }
                Toggle("Turn done (after 30 s)", prefs.turnDone) { onChange(prefs.copy(turnDone = it)) }
                Toggle("Session ended", prefs.ended) { onChange(prefs.copy(ended = it)) }
                Toggle("Needs attention", prefs.needsAttention) { onChange(prefs.copy(needsAttention = it)) }
                Toggle("Machine health", prefs.health) { onChange(prefs.copy(health = it)) }
                Toggle("Health alert", prefs.healthAlert) { onChange(prefs.copy(healthAlert = it)) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun Toggle(label: String, on: Boolean, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onToggle)
    }
}
