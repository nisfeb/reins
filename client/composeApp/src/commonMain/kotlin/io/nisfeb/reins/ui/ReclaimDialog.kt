package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.ReclaimItem
import io.nisfeb.reins.reins.ReclaimView
import io.nisfeb.reins.reins.humanBytes
import io.nisfeb.reins.reins.reclaimConfirmLabel
import io.nisfeb.reins.reins.reclaimGroups
import io.nisfeb.reins.reins.reclaimSummary
import io.nisfeb.reins.reins.shortShip

/**
 * Free up space on [ship]: the scan's items by kind, each with a checkbox
 * (all chosen to begin with), then what the clean removed and what it kept
 * and why. [scan] is the scan session's view; [clean] the clean's, once one
 * was asked for.
 */
@Composable
fun ReclaimDialog(
    ship: String,
    scan: ReclaimView,
    clean: ReclaimView?,
    onClean: (ids: List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val items = scan.scan?.items.orEmpty()
    // what the owner unticked; everything else goes
    var skipped by remember(items) { mutableStateOf(emptySet<String>()) }
    val chosen = items.map { it.id }.toSet() - skipped
    val view = clean ?: scan
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("reclaimDialog"),
        title = { Text("Free up space on ${shortShip(ship)}") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when {
                    view.error != null -> Text(view.error, color = MaterialTheme.colorScheme.error)
                    view.loading -> Text(
                        if (clean != null) view.progress ?: "Freeing space..."
                        else view.progress ?: "Looking for space to free...",
                    )
                    view.result != null -> ResultBody(view.result)
                    items.isEmpty() -> Text("Nothing to free: this machine has no finished worktrees, old build output, old temp files or checkpoints of old sessions.")
                    else -> ScanBody(items, scan.scan?.totalBytes ?: 0L, chosen) { id ->
                        skipped = if (id in skipped) skipped - id else skipped + id
                    }
                }
            }
        },
        confirmButton = {
            val choosing = clean == null && !scan.loading && scan.error == null && items.isNotEmpty()
            if (choosing) {
                TextButton(onClick = { onClean(items.map { it.id }.filter { it in chosen }) }, enabled = chosen.isNotEmpty(),
                    modifier = Modifier.testTag("reclaimConfirm")) { Text(reclaimConfirmLabel(items, chosen)) }
            } else if (!view.loading) {
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        },
        dismissButton = {
            val choosing = clean == null && !scan.loading && scan.error == null && items.isNotEmpty()
            if (choosing || view.loading) TextButton(onClick = onDismiss) { Text(if (clean != null) "Close" else "Cancel") }
        },
    )
}

private val mono @Composable get() = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)

@Composable
private fun ScanBody(items: List<ReclaimItem>, total: Long, chosen: Set<String>, onToggle: (String) -> Unit) {
    Text(
        "${humanBytes(total)} could be freed. The machine checks each again before it deletes anything.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val groups = reclaimGroups(items)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(top = 8.dp)) {
        groups.forEach { g ->
            item(key = "group:${g.kind}") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(g.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(humanBytes(g.bytes), style = mono)
                }
            }
            items(g.items, key = { it.id }) { it ->
                Row(
                    Modifier.fillMaxWidth().clickable { onToggle(it.id) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = it.id in chosen, onCheckedChange = { _ -> onToggle(it.id) },
                        modifier = Modifier.testTag("reclaim:${it.id}"))
                    Column(Modifier.weight(1f)) {
                        Text(it.path, style = mono)
                        Text(it.why, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(humanBytes(it.bytes), style = mono)
                }
            }
        }
    }
}

@Composable
private fun ResultBody(r: io.nisfeb.reins.reins.ReclaimResult) {
    Text(reclaimSummary(r), fontWeight = FontWeight.SemiBold)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(top = 8.dp)) {
        if (r.items.isNotEmpty()) {
            item { Text("Removed", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
            items(r.items, key = { "gone:${it.id}" }) {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(it.path, style = mono, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(humanBytes(it.bytes), style = mono)
                }
            }
        }
        if (r.kept.isNotEmpty()) {
            item { Text("Kept", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
            items(r.kept) {
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(it.path, style = mono)
                    Text(it.why, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
