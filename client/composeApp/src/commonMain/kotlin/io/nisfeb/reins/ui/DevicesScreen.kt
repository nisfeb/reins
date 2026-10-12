package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.SessionSummary
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import kotlinx.coroutines.delay

/**
 * Home: a Sessions tab (every session the ship knows) and a Devices tab.
 * Lists the cluster's devices (from the controller's `/x/devices`), plus a row
 * for our own local machine drawn from [localAgents]. Polls [onRefresh] every
 * 10s while shown and offers an "add device" affordance.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    ourPatp: String,
    devices: List<Device>,
    localAgents: List<AgentDesc>?,
    onRefresh: () -> Unit,
    onAddDevice: (String) -> Unit,
    onSelectDevice: (String) -> Unit,
    onOpenTasks: () -> Unit,
    onNewSession: () -> Unit,
    onLogout: () -> Unit,
    /** A note across the top, e.g. a shared image waiting for a session. */
    banner: String? = null,
    /** The ship's session list (`/x/sessions`), shown on the Sessions tab. */
    sessions: List<SessionSummary> = emptyList(),
    onOpenSession: (SessionSummary) -> Unit = {},
    /** Opens the notification settings; no button when null. */
    onOpenAlerts: (() -> Unit)? = null,
    /** Refreshes the session list; only the Refresh button, not the 10 s poll. */
    onRefreshSessions: () -> Unit = {},
) {
    var newShip by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(0) }

    // Refresh on entry and poll every 10s while this screen is composed.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            onRefresh()
            delay(10_000)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("reins") },
                actions = {
                    TextButton(onClick = onNewSession) { Text("New session") }
                    TextButton(onClick = onOpenTasks) { Text("Tasks") }
                    onOpenAlerts?.let { TextButton(onClick = it) { Text("Alerts") } }
                    TextButton(onClick = { onRefresh(); onRefreshSessions() }) { Text("Refresh") }
                    TextButton(onClick = onLogout) { Text("Logout") }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).imeAbove(padding)) {
            banner?.let {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text(it, modifier = Modifier.padding(12.dp))
                }
            }
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Sessions (${sessions.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Devices (${devices.size})") })
            }
            if (tab == 0) {
                SessionsList(sessions, onOpenSession)
                return@Column
            }
            // Add-device affordance.
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    newShip, { newShip = it },
                    label = { Text("~ship") }, singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onAddDevice(newShip.trim()); newShip = "" },
                    enabled = newShip.trim().startsWith("~"),
                ) { Text("Add") }
            }
            HorizontalDivider()

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                // Our own local machine.
                item {
                    LocalDeviceRow(
                        ourPatp = ourPatp,
                        agents = localAgents,
                        onClick = { onSelectDevice(ourPatp) },
                    )
                }
                items(devices, key = { it.ship }) { d ->
                    DeviceRow(d, onClick = { onSelectDevice(d.ship) })
                }
            }
        }
    }
}

@Composable
private fun LocalDeviceRow(ourPatp: String, agents: List<AgentDesc>?, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OnlineDot(online = true)
            Spacer(Modifier.width(12.dp))
            ShipLabel(ourPatp, Modifier.weight(1f), detail = "this machine")
            val harness = if (agents != null) "up" else "unknown"
            HarnessBadge(harness)
        }
    }
}

@Composable
private fun DeviceRow(device: Device, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OnlineDot(online = device.online)
            Spacer(Modifier.width(12.dp))
            ShipLabel(device.ship, Modifier.weight(1f))
            HarnessBadge(device.harness)
        }
    }
}

@Composable
private fun OnlineDot(online: Boolean) {
    Box(
        modifier = Modifier.size(12.dp).clip(CircleShape)
            .background(if (online) Color(0xFF2E7D32) else Color(0xFF9E9E9E)),
    )
}

@Composable
private fun HarnessBadge(harness: String) {
    val (bg, label) = when (harness) {
        "up" -> MaterialTheme.colorScheme.primaryContainer to "harness up"
        "down" -> MaterialTheme.colorScheme.errorContainer to "harness down"
        else -> MaterialTheme.colorScheme.surfaceVariant to "harness ?"
    }
    Box(
        modifier = Modifier.clip(MaterialTheme.shapes.small).background(bg)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}
