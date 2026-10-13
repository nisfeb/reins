package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.HandoffProgress
import io.nisfeb.reins.reins.handoffRefusal
import io.nisfeb.reins.reins.handoffTargets
import io.nisfeb.reins.reins.shortShip

/**
 * Hand a session off: pick a machine holding the project's checkout and an
 * account, then go. While it runs the dialog shows each step, and a
 * failure says what stopped it.
 */
@Composable
fun HandoffDialog(
    project: String?, host: String, account: String?, dispatch: Dispatch?,
    progress: HandoffProgress?,
    onGo: (toHost: String, toCwd: String, toAccount: String) -> Unit,
    onDismiss: () -> Unit,
) {
    // the session's own machine is always a choice (an account switch there)
    val targets = handoffTargets(project, dispatch).let { t -> if (t.none { it.first == host }) t + (host to "") else t }
    val accounts = (listOfNotNull(account) + dispatch?.accounts.orEmpty().map { it.account }).distinct()
    var toHost by remember { mutableStateOf(host) }
    var toAccount by remember { mutableStateOf(account ?: accounts.firstOrNull() ?: "") }
    val running = progress is HandoffProgress.Step
    val refusal = handoffRefusal(project, dispatch, host, account, toHost, toAccount)
    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Hand off this session") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Machine", style = MaterialTheme.typography.titleSmall)
                targets.forEach { (ship, _) ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !running) { toHost = ship }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = toHost == ship, onClick = { toHost = ship }, enabled = !running)
                        Text(shortShip(ship))
                    }
                }
                Text("Account", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                accounts.forEach { a ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !running) { toAccount = a }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = toAccount == a, onClick = { toAccount = a }, enabled = !running)
                        Text(a)
                    }
                }
                when (progress) {
                    is HandoffProgress.Step -> Text(progress.text, modifier = Modifier.padding(top = 8.dp))
                    is HandoffProgress.Failed -> Text(progress.text, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                    else -> refusal?.let { Text("Can't hand off: $it", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = refusal == null && !running, onClick = {
                val cwd = targets.firstOrNull { it.first == toHost }?.second?.ifBlank { null }
                    ?: handoffTargets(project, dispatch).firstOrNull { it.first == host }?.second ?: ""
                onGo(toHost, cwd, toAccount)
            }) { Text("Hand off") }
        },
        dismissButton = { TextButton(enabled = !running, onClick = onDismiss) { Text("Close") } },
    )
}
