package io.nisfeb.reins.ui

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.FleetGroup
import io.nisfeb.reins.reins.FleetRow
import io.nisfeb.reins.reins.Sid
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
    /** Rendered inside the Settings nav: drop the Scaffold + top bar, show just the body. */
    embedded: Boolean = false,
) {
    val body: @Composable (PaddingValues) -> Unit = { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (groups.isEmpty()) {
                Text("No sessions across the fleet", Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium)
            } else LazyColumn(Modifier.fillMaxSize()) {
                for (g in groups) {
                    stickyHeader(key = "h-" + g.host) { MachineHeader(g) }
                    items(g.rows, key = { it.sid.key }) { row ->
                        FleetRowView(row, onOpen = { onOpen(row.sid, row.host) },
                            onStop = { onStop(row.sid, row.host) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
    if (embedded) { body(PaddingValues(0.dp)); return }
    Scaffold(
        topBar = {
            @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text("Fleet") },
                navigationIcon = { TextButton(onClick = onBack) { Text("‹ Back") } },
                actions = { TextButton(onClick = onRefresh) { Text("Refresh") } },
            )
        },
    ) { padding -> body(padding) }
}

/** A sticky header for one machine: its short ship and how many of its sessions are working. */
@Composable
private fun MachineHeader(g: FleetGroup) {
    val working = g.rows.count { it.working }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(shortShip(g.host), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.width(8.dp))
        Text("${g.rows.size} session${if (g.rows.size == 1) "" else "s"}" +
            if (working > 0) " · $working working" else "",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One dense grid row for a session. */
@Composable
private fun FleetRowView(row: FleetRow, onOpen: () -> Unit, onStop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onOpen() }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // a session raising its hand (F3) shows a loud error-colour dot; else
        // the working dot, or a muted idle dot
        Box(Modifier.size(8.dp).clip(CircleShape).background(
            when {
                row.needsAttention != null -> MaterialTheme.colorScheme.error
                row.working -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            }))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(row.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // F3: a standing needs-attention reason is the loudest line, in the
            // error colour, above the working/idle line
            if (row.needsAttention != null) {
                Text("needs attention: ${row.needsAttention}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // working: the P1 activity label when the log is loaded, else just "working"; idle otherwise
            val second = when {
                row.working -> row.activity ?: "working"
                else -> "idle"
            }
            Text(second, style = MaterialTheme.typography.bodySmall,
                color = if (row.working) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOf(
                row.project.ifBlank { null },
                row.account.ifBlank { null }?.let { LocalAccountLabel.current(row.host, it) },
                row.model.ifBlank { null }?.let(::modelLabel),
                "${row.events} event${if (row.events == 1L) "" else "s"}",
                row.spend.ifBlank { null },
                row.git.ifBlank { null },
            ).filterNotNull().joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(row.status, style = MaterialTheme.typography.labelSmall)
            if (row.working) TextButton(onClick = onStop, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text("Stop")
            }
        }
    }
}
