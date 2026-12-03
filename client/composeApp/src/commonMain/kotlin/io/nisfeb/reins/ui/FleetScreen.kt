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
            } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (g in groups) {
                    stickyHeader(key = "h-" + g.host) { MachineHeader(g) }
                    items(g.rows, key = { it.sid.key }) { row ->
                        FleetRowView(row, onOpen = { onOpen(row.sid, row.host) },
                            onStop = { onStop(row.sid, row.host) })
                    }
                }
            }
        }
    }
    if (embedded) { body(PaddingValues(0.dp)); return }
    Scaffold(
        topBar = {
            @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
            ReinsTopBar(
                title = { Text("Fleet") },
                navigationIcon = { BackIcon(onBack) },
                actions = { TextButton(onClick = onRefresh) { Text("Refresh") } },
            )
        },
    ) { padding -> body(padding) }
}

/** A sticky header for one machine, as a sidebar group's: its short ship, its count, and how many work. */
@Composable
private fun MachineHeader(g: FleetGroup) {
    val working = g.rows.count { it.working }
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
        SectionHeader(shortShip(g.host), g.rows.size, Modifier.padding(start = 0.dp)) {
            if (working > 0) TonePill("$working working", StatusTone.Working)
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
