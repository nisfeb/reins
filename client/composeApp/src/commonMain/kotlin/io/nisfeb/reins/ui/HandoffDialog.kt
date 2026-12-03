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
import io.nisfeb.reins.reins.MachineState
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
    /** A machine's own Claude accounts (from its inventory), null when not known. */
    accountsOf: (String) -> List<String>? = { null },
    /** How an account on a machine is shown ([accountLabel]); the bare id by default. */
    labelOf: (host: String, account: String) -> String = { _, a -> a.ifBlank { "default" } },
    /** Restart the source session after a failed handoff stopped it; null hides it. */
    onRestartSource: (() -> Unit)? = null,
    /** Whether this is a general (no-project) session. */
    general: Boolean = false,
    /** A machine's fleet state; a general session is not handed to a paused or draining one. */
    stateOf: (String) -> MachineState = { MachineState.Active },
) {
    // the session's own machine is always a choice (an account switch there)
    val targets = handoffTargets(project, dispatch, general = general, stateOf = stateOf).let { t -> if (t.none { it.first == host }) t + (host to "") else t }
    var toHost by remember { mutableStateOf(host) }
    // the target's own accounts when its inventory says; else every account known
    val accounts = accountsOf(toHost)?.ifEmpty { null }
        ?: (listOfNotNull(account) + dispatch?.accounts.orEmpty().map { it.account }).distinct()
    var toAccount by remember { mutableStateOf(account ?: accounts.firstOrNull() ?: "") }
    if (toAccount !in accounts && accounts.isNotEmpty()) toAccount = accounts.first()
    val running = progress is HandoffProgress.Step
    val refusal = handoffRefusal(project, dispatch, host, account, toHost, toAccount, general = general, stateOf = stateOf)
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
                        Text(labelOf(toHost, a))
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
                    ?: handoffTargets(project, dispatch, general = general, stateOf = stateOf).firstOrNull { it.first == host }?.second ?: ""
                onGo(toHost, cwd, toAccount)
            }) { Text("Hand off") }
        },
        dismissButton = {
            Row {
                if ((progress as? HandoffProgress.Failed)?.stopped == true && onRestartSource != null) {
                    TextButton(onClick = onRestartSource) { Text("Restart it") }
                }
                TextButton(enabled = !running, onClick = onDismiss) { Text("Close") }
            }
        },
    )
}

/** The accounts a machine's claude-code agent advertises in its meta, `{"accounts":[...]}`; null when unknown. */
/**
 * Each logged-in account id's login (email), as the machine's Claude agent
 * checked it: blank when it is logged in but can't say as whom (a setup-token);
 * an id missing from the map is logged out there. null when the machine doesn't
 * check (an older harness, or not checked yet).
 */
fun claudeLogins(agents: List<io.nisfeb.reins.reins.AgentDesc>?): Map<String, String>? {
    val meta = agents?.firstOrNull { it.id == "claude-code" }?.meta ?: return null
    val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(meta) as? kotlinx.serialization.json.JsonObject }.getOrNull()
    val logins = o?.get("logins") as? kotlinx.serialization.json.JsonObject ?: return null
    return logins.mapNotNull { (id, v) ->
        (v as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.let { id to it }
    }.toMap()
}

fun claudeAccounts(agents: List<io.nisfeb.reins.reins.AgentDesc>?): List<String>? {
    val meta = agents?.firstOrNull { it.id == "claude-code" }?.meta ?: return null
    val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(meta) as? kotlinx.serialization.json.JsonObject }.getOrNull()
    return (o?.get("accounts") as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
}
