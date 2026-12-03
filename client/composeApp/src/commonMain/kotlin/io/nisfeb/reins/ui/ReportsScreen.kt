package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.ErrorReport

/**
 * The client's own errors, newest first: crashes, caught errors and
 * actions the ship refused. Tap one for its detail; send one (or all) to
 * Claude as a reins task, or clear the list.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(
    reports: List<ErrorReport>,
    onSend: (List<ErrorReport>) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
    /** Rendered inside the Settings nav: drop the Scaffold + top bar, show just the body. */
    embedded: Boolean = false,
    /** Copies the diagnostics text (these reports among it); no action when null. */
    onCopyDiagnostics: (() -> Unit)? = null,
) {
    val body: @Composable (PaddingValues) -> Unit = { padding ->
        if (reports.isEmpty()) {
            Text("Nothing has gone wrong here.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(padding).padding(16.dp))
        } else LazyColumn(
            Modifier.fillMaxSize().readable().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(reports) { r ->
                var open by remember(r) { mutableStateOf(false) }
                ReinsCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.clickable { open = !open }.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(r.message.lineSequence().firstOrNull().orEmpty(), style = MaterialTheme.typography.bodyMedium,
                            maxLines = if (open) Int.MAX_VALUE else 2)
                        val at = java.time.Instant.ofEpochMilli(r.at).atZone(java.time.ZoneId.systemDefault())
                            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                        Text("$at · ${r.kind} · ${r.version} · ${r.platform}" + if (r.action.isNotBlank()) " · ${r.action}" else "",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (open && r.trace.isNotBlank()) {
                            Text(r.trace, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { onSend(listOf(r)) }) { Text("Send to Claude") }
                        }
                    }
                }
            }
        }
    }
    if (embedded) { body(PaddingValues(0.dp)); return }
    Scaffold(
        topBar = {
            ReinsTopBar(
                title = { Text("Reports") },
                navigationIcon = { BackIcon(onClick = onBack) },
                actions = {
                    onCopyDiagnostics?.let { TextButton(onClick = it) { Text("Copy diagnostics") } }
                    if (reports.isNotEmpty()) {
                        TextButton(onClick = { onSend(reports) }) { Text("Send all") }
                        TextButton(onClick = onClear) { Text("Clear") }
                    }
                },
            )
        },
    ) { padding -> body(padding) }
}
