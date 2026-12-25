package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AgentDesc

/**
 * Shows the agents advertised by the selected device's harness. [agents] is
 * null when we have no inventory for this device (a remote ship whose mirror
 * only carries harness up/down) — in that case we show the harness status and
 * a hint. Tapping an agent opens a new-session dialog (cwd, default `/tmp`)
 * that calls [onStartSession].
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AgentsScreen(
    deviceShip: String,
    agents: List<AgentDesc>?,
    onRefresh: () -> Unit,
    onStartSession: (agentId: String, cwd: String) -> Unit,
    onBack: () -> Unit,
    /** Update this machine's harness (true: end its running sessions); null hides the button. */
    onUpdateHarness: ((io.nisfeb.reins.reins.UpdateMode) -> Unit)? = null,
    /** Sessions working on this machine, which a forced update would end. */
    runningOnDevice: Int = 0,
    /** Why a forced update is off (this ship is only a member of the machine), or null when it is allowed. */
    forceBlockedReason: String? = null,
    /** Opens this machine's harness settings; null hides the button. */
    onOpenSettings: (() -> Unit)? = null,
    /** This machine's harness notes (a restart pending, a release it is behind), above its agents. */
    notes: List<String> = emptyList(),
) {
    var pendingAgent by remember { mutableStateOf<AgentDesc?>(null) }
    var confirmUpdate by remember { mutableStateOf(false) }

    LaunchedEffect(deviceShip) { onRefresh() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val narrow = maxWidth < NARROW_SCREEN
    Scaffold(
        topBar = {
            ReinsTopBar(
                title = { OneLine(io.nisfeb.reins.reins.shortShip(deviceShip)) },
                navigationIcon = { BackIcon(onClick = onBack) },
                actions = {
                    onOpenSettings?.let { BarAction(SettingsGlyph, "Harness settings", narrow, it) }
                    if (onUpdateHarness != null) {
                        BarAction(UpgradeGlyph, "Update harness", narrow) { confirmUpdate = true }
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().readable().padding(padding).imeAbove(padding)) {
            if (notes.isNotEmpty()) {
                Panel(
                    tone = io.nisfeb.reins.reins.StatusTone.Attention,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    padding = false,
                ) {
                    androidx.compose.foundation.layout.Row(
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            notes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
                        }
                        if (onUpdateHarness != null) TextButton(onClick = { confirmUpdate = true }) { Text("Update") }
                    }
                }
            }
            if (agents == null) {
                Text(
                    "No agent inventory for this machine yet. The harness reports " +
                        "up/down only for remote ships, or the inventory hasn't arrived. " +
                        "Pull to refresh.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            } else if (agents.isEmpty()) {
                Text(
                    "Harness up, but no agents advertised.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    // harness settings have their own screen, not a session to start
                    items(agents.filter { it.id != io.nisfeb.reins.reins.HARNESS_CONFIG_AGENT && it.id != io.nisfeb.reins.reins.RECLAIM_AGENT }, key = { it.id }) { a ->
                        AgentRow(a, onClick = { pendingAgent = a })
                    }
                }
            }
        }
    }
    }

    if (confirmUpdate && onUpdateHarness != null) {
        val ship = io.nisfeb.reins.reins.shortShip(deviceShip)
        AlertDialog(
            onDismissRequest = { confirmUpdate = false },
            title = { Text("Update harness on $ship?") },
            text = {
                Text(
                    if (runningOnDevice > 0) {
                        "$runningOnDevice session${if (runningOnDevice == 1) " is" else "s are"} working on $ship. " +
                            "When idle gets the update ready and restarts its harness once none works " +
                            "(it gives up after 2 hours). Messages to idle sessions are held until then, " +
                            "for 30 minutes at most. Force restarts it now and ends them."
                    } else {
                        "Pulls origin master (fast-forward only) and restarts the harness on $ship."
                    } + (if (runningOnDevice > 0 && forceBlockedReason != null) "\n\nForce: $forceBlockedReason" else ""),
                )
            },
            confirmButton = {
                val mode = if (runningOnDevice > 0) io.nisfeb.reins.reins.UpdateMode.WhenIdle else io.nisfeb.reins.reins.UpdateMode.Plain
                TextButton(onClick = { confirmUpdate = false; onUpdateHarness(mode) }) {
                    Text(if (runningOnDevice > 0) "When idle" else "Update")
                }
            },
            dismissButton = {
                androidx.compose.foundation.layout.Row {
                    TextButton(onClick = { confirmUpdate = false }) { Text("Cancel") }
                    if (runningOnDevice > 0) {
                        TextButton(onClick = { confirmUpdate = false; onUpdateHarness(io.nisfeb.reins.reins.UpdateMode.Force) },
                            enabled = forceBlockedReason == null, modifier = Modifier.testTag("forceUpdate")) {
                            Text("Force")
                        }
                    }
                }
            },
        )
    }

    pendingAgent?.let { agent ->
        NewSessionDialog(
            agent = agent,
            onDismiss = { pendingAgent = null },
            onStart = { cwd ->
                pendingAgent = null
                onStartSession(agent.id, cwd)
            },
        )
    }
}

@Composable
private fun AgentRow(agent: AgentDesc, onClick: () -> Unit) {
    ReinsCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(agent.name.ifBlank { agent.id }, fontWeight = FontWeight.SemiBold)
            Text(
                "${agent.id} · ${agent.type}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun NewSessionDialog(
    agent: AgentDesc,
    onDismiss: () -> Unit,
    onStart: (cwd: String) -> Unit,
) {
    var cwd by remember { mutableStateOf("/tmp") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New session: ${agent.name.ifBlank { agent.id }}") },
        text = {
            OutlinedTextField(
                cwd, { cwd = it }, label = { Text("working directory") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onStart(cwd.ifBlank { "/tmp" }) },
            ) { Text("Start") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
