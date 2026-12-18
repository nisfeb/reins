package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import io.nisfeb.reins.ui.theme.toneColor
import io.nisfeb.reins.ui.theme.tint
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.reins.StatusTone
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.FleetGroup
import io.nisfeb.reins.reins.FleetRow
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.endIdleConfirmText
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.reins.shortShip

/**
 * The fleet mission-control grid (F1): every session the controller knows,
 * grouped by host with a sticky per-machine header, each row dense: title /
 * project, working-or-idle with the P1 activity label when loaded, account,
 * model, event count and status. Tapping a row opens the session; a working
 * row carries an inline Stop. Live via the store's session list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FleetScreen(
    groups: List<FleetGroup>,
    onOpen: (Sid, String) -> Unit,
    onStop: (Sid, String) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit = {},
    /** Bulk-end idle sessions (per machine or across the fleet) after confirmation; null hides the actions. */
    onEndIdle: ((List<FleetRow>) -> Unit)? = null,
    /** Rendered inside the Settings nav: drop the Scaffold + top bar, show just the body. */
    embedded: Boolean = false,
) {
    val allIdle = if (onEndIdle != null) groups.flatMap { g -> g.rows.filter { it.endableIdle } } else emptyList()
    val machinesWithIdle = if (onEndIdle != null) groups.count { g -> g.rows.any { it.endableIdle } } else 0
    var confirmEndIdle by remember { mutableStateOf<Pair<Set<Sid>, String?>?>(null) }
    val body: @Composable (PaddingValues) -> Unit = { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (groups.isEmpty()) {
                Text("No sessions across the fleet", Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium)
            } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (embedded && machinesWithIdle >= 2 && allIdle.isNotEmpty()) {
                    item(key = "hend-all-idle") {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 6.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Spacer(Modifier.weight(1f))
                            Text(
                                "End all idle (${allIdle.size})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clip(Radii.sm)
                                    .clickable(role = Role.Button) { confirmEndIdle = allIdle.map { it.sid }.toSet() to null }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                for (g in groups) {
                    val machineIdle = if (onEndIdle != null) g.rows.filter { it.endableIdle } else emptyList()
                    stickyHeader(key = "h-" + g.host) {
                        MachineHeader(
                            g,
                            onEndIdle = if (machineIdle.isNotEmpty()) {
                                { confirmEndIdle = machineIdle.map { it.sid }.toSet() to "on ${shortShip(g.host)}" }
                            } else null,
                        )
                    }
                    items(g.rows, key = { it.sid.key }) { row ->
                        FleetRowView(row, onOpen = { onOpen(row.sid, row.host) },
                            onStop = { onStop(row.sid, row.host) })
                    }
                }
            }
        }
    }
    if (embedded) {
        body(PaddingValues(0.dp))
    } else {
        Scaffold(
            topBar = {
                @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
                ReinsTopBar(
                    title = { Text("Fleet") },
                    navigationIcon = { BackIcon(onBack) },
                    actions = {
                        if (allIdle.isNotEmpty()) {
                            TextButton(onClick = { confirmEndIdle = allIdle.map { it.sid }.toSet() to null }) {
                                Text("End all idle (${allIdle.size})")
                            }
                        }
                        TextButton(onClick = onRefresh) { Text("Refresh") }
                    },
                )
            },
        ) { padding -> body(padding) }
    }
    val pendingEndIdle = confirmEndIdle
    val liveEndIdleTargets = if (pendingEndIdle != null) {
        val (targetSids, _) = pendingEndIdle
        allIdle.filter { it.sid in targetSids }
    } else emptyList()
    LaunchedEffect(pendingEndIdle, liveEndIdleTargets.isEmpty()) {
        if (pendingEndIdle != null && liveEndIdleTargets.isEmpty()) confirmEndIdle = null
    }
    if (pendingEndIdle != null && liveEndIdleTargets.isNotEmpty()) {
        val (_, scope) = pendingEndIdle
        val unreadCount = liveEndIdleTargets.count { it.unread }
        AlertDialog(
            onDismissRequest = { confirmEndIdle = null },
            text = { Text(endIdleConfirmText(liveEndIdleTargets.size, unreadCount, scope)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmEndIdle = null
                    onEndIdle?.invoke(liveEndIdleTargets)
                }) { Text(if (liveEndIdleTargets.size == 1) "End" else "End all") }
            },
            dismissButton = { TextButton(onClick = { confirmEndIdle = null }) { Text("Cancel") } },
        )
    }
}

/** A sticky header for one machine, as a sidebar group's: its short ship, its count, and how many work. */
@Composable
private fun MachineHeader(g: FleetGroup, onEndIdle: (() -> Unit)? = null) {
    val working = g.rows.count { it.working }
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        SectionHeader(shortShip(g.host), g.rows.size, Modifier.padding(start = 0.dp)) {
            if (working > 0) TonePill("$working working", StatusTone.Working)
            if (onEndIdle != null) {
                Text(
                    "End idle",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clip(Radii.sm).clickable(role = Role.Button, onClick = onEndIdle)
                        .semantics { contentDescription = "End idle on ${shortShip(g.host)}" }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/** One session, as a sidebar row: its status mark, title, what it is doing, and where it runs. */
@Composable
private fun FleetRowView(row: FleetRow, onOpen: () -> Unit, onStop: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tone = when {
        row.needsAttention != null -> StatusTone.Attention
        row.working -> StatusTone.Working
        else -> StatusTone.Quiet
    }
    Row(
        Modifier.fillMaxWidth().clip(Radii.md)
            .background(if (row.needsAttention != null) tint(colors.primary, 0.10f) else panelColor())
            .clickable { onOpen() }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(14.dp), contentAlignment = Alignment.Center) { StatusDot(tone) }
        Column(Modifier.weight(1f)) {
            Text(row.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium)
            // a standing needs-attention reason is the loudest line, in the accent
            if (row.needsAttention != null) {
                Text("needs attention: ${row.needsAttention}", style = MaterialTheme.typography.bodySmall,
                    color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else Text(if (row.working) row.activity ?: "working" else "idle", style = MaterialTheme.typography.bodySmall,
                color = if (row.working) toneColor(StatusTone.Working) else colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOf(
                row.project.ifBlank { null },
                row.account.ifBlank { null }?.let { LocalAccountLabel.current(row.host, it) },
                row.model.ifBlank { null }?.let(::modelLabel),
                "${row.events} event${if (row.events == 1L) "" else "s"}",
                row.spend.ifBlank { null },
                row.git.ifBlank { null },
            ).filterNotNull().joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(row.status, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        if (row.working) OutlinedButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.heightIn(min = 30.dp)) { Text("Stop", style = MaterialTheme.typography.labelMedium) }
    }
}
