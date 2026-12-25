package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.goalText

/**
 * Set a goal for a session: it keeps working, turn after turn, until a
 * judge model says the goal is met, it needs you, or the turns run out.
 * [onSet] gets the "/goal" turn to send.
 */
@Composable
fun GoalDialog(onSet: (String) -> Unit, onDismiss: () -> Unit) {
    var goal by remember { mutableStateOf("") }
    var turns by remember { mutableStateOf("20") }
    val n = turns.toIntOrNull()?.takeIf { it in 1..100 }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("goalDialog"),
        title = { Text("Set a goal") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(goal, { goal = it }, Modifier.fillMaxWidth().testTag("goalText"),
                    label = { Text("Goal") }, minLines = 3)
                OutlinedTextField(turns, { turns = it.filter(Char::isDigit).take(3) }, Modifier.padding(top = 8.dp).testTag("goalTurns"),
                    label = { Text("Most turns") }, singleLine = true, isError = n == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Text("After each turn a judge model reads the goal and the reply, then sends the next instruction, " +
                    "stops when the goal is met, or pauses to ask you. Your own messages still go through.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = { onSet(goalText(goal, n ?: 20)); onDismiss() }, enabled = goal.isNotBlank() && n != null,
                modifier = Modifier.testTag("goalSet")) { Text("Set goal") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * One approval for the rest of the way: pull request, review, CI, merge,
 * release and rollout, as a goal the harness words. [onShip] gets the
 * "/ship" turn to send.
 */
@Composable
fun ShipDialog(onShip: (String) -> Unit, onDismiss: () -> Unit) {
    var notes by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("shipDialog"),
        title = { Text("Ship this work?") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text("Approves all of it at once: the pull request, a last review, CI, the merge, and the release and " +
                    "rollout if this project has them. It stops and asks if a check fails, or before a force-push or " +
                    "a write to a production server or its data.")
                OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth().padding(top = 12.dp).testTag("shipNotes"),
                    label = { Text("Notes, such as \"no release yet\"") })
            }
        },
        confirmButton = {
            TextButton(onClick = { onShip("/ship ${notes.trim()}".trim()); onDismiss() },
                modifier = Modifier.testTag("shipGo")) { Text("Ship it") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
