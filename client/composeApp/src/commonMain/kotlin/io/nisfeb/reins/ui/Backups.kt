package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** The agent a harness set up for desk backups offers (foundation's). */
const val BACKUPS_AGENT = "backups"

/** Backups a prune keeps. */
const val BACKUPS_KEEP = 5

/** One desk backup on the ship's host. */
data class BackupEntry(val name: String, val date: String, val sizeMb: Long)

/** What a backups session has come to: still going, its list, what it pruned, or why it failed. */
data class BackupsView(
    val loading: Boolean, val backups: List<BackupEntry> = emptyList(),
    val pruned: List<String> = emptyList(), val error: String? = null,
)

/** A backups session's state as the screen shows it, from the newest list block it sent. */
fun backupsView(st: SessionUiState?): BackupsView {
    val log = st?.log.orEmpty()
    val block = log.asReversed().firstNotNullOfOrNull { (_, e) ->
        val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json ?: return@firstNotNullOfOrNull null
        (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)?.takeIf { "backups" in it }
    }
    val failed = st?.status == "failed"
    val detail = log.lastOrNull { it.second is SessionEvent.Status }?.let { (it.second as SessionEvent.Status).detail }
    if (block == null) {
        return if (failed) BackupsView(false, error = detail?.ifBlank { null } ?: "backups failed")
        else BackupsView(loading = true)
    }
    val backups = (block["backups"] as? JsonArray).orEmpty().mapNotNull { b ->
        val o = b as? JsonObject ?: return@mapNotNull null
        BackupEntry(o["name"].asStr() ?: return@mapNotNull null, o["date"].asStr().orEmpty(), o["sizeMb"].asLong() ?: 0)
    }
    val pruned = (block["pruned"] as? JsonArray).orEmpty().mapNotNull { it.asStr() }
    return BackupsView(false, backups, pruned, if (failed) detail else null)
}

/** What "Prune to newest [keep]" removes, as the harness will: all but the newest. */
fun prunePlan(backups: List<BackupEntry>, keep: Int = BACKUPS_KEEP): List<String> =
    backups.sortedByDescending { it.name }.drop(keep).map { it.name }

/** The ship's desk backups, from foundation's harness: the list, and a prune that confirms first. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BackupsScreen(
    view: BackupsView, onRefresh: () -> Unit, onPrune: () -> Unit, onBack: () -> Unit,
    /** Rendered inside the Settings nav: drop the Scaffold + top bar, show just the body. */
    embedded: Boolean = false,
) {
    var confirm by remember { mutableStateOf(false) }
    val doomed = prunePlan(view.backups)
    val body: @Composable (PaddingValues) -> Unit = { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                view.loading -> item { Text("Reading the backups…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                view.error != null -> item { Text(view.error, color = MaterialTheme.colorScheme.error) }
            }
            if (view.pruned.isNotEmpty()) item {
                Text("Pruned ${view.pruned.size}: ${view.pruned.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(view.backups, key = { it.name }) { b ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(b.date.ifBlank { b.name }, style = MaterialTheme.typography.bodyMedium)
                        Text("${b.name} · ${b.sizeMb} MB", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (!view.loading && doomed.isNotEmpty()) item {
                Button(onClick = { confirm = true }) { Text("Prune to newest $BACKUPS_KEEP") }
            }
        }
    }
    if (embedded) {
        body(PaddingValues(0.dp))
    } else Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backups") },
                navigationIcon = { BackIcon(onClick = onBack) },
                actions = { TextButton(onClick = onRefresh, enabled = !view.loading) { Text("Refresh") } },
            )
        },
    ) { padding -> body(padding) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete ${doomed.size} backup${if (doomed.size == 1) "" else "s"}?") },
            text = { Text(doomed.joinToString("\n")) },
            confirmButton = { TextButton(onClick = { confirm = false; onPrune() }) { Text("Delete ${doomed.size}") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}
