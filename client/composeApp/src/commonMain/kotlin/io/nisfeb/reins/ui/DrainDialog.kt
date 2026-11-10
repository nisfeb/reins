package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.DrainView
import io.nisfeb.reins.reins.DrainWarning
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.canForceRetire
import io.nisfeb.reins.reins.canRetire
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.drainLoading
import io.nisfeb.reins.reins.drainWarnings
import io.nisfeb.reins.reins.forceRetireConfirmText
import io.nisfeb.reins.reins.forceRetireReallyText
import io.nisfeb.reins.reins.retireConfirmText
import io.nisfeb.reins.reins.shortShip

// which confirm is up over the checklist
private enum class DrainConfirm { Retire, Force, ForceReally }

/**
 * The drain checklist of [device]: what is left on a draining machine,
 * to clear or accept before the controller retires it. [sessions] are the
 * ones still live there, [tasks] the open ones assigned to it; [scan] is
 * the drain-scan session's view (null when none was started, and
 * [scanBlocker] says why). Retire opens once the sessions and tasks are
 * gone and every warning is ticked; an offline machine can be force
 * retired past all of it, behind two confirms.
 */
@Composable
fun DrainDialog(
    device: Device,
    scan: DrainView?,
    scanBlocker: String?,
    sessions: List<SessionSummary>,
    tasks: List<Task>,
    /** The machines a task could go to instead; empty offers no Reassign. */
    reassignTargets: (Task) -> List<String>,
    /** Scans again; null where the machine's harness has no drain scan (no button). */
    onRescan: (() -> Unit)?,
    onEndSession: (SessionSummary) -> Unit,
    onReassign: (Task, String) -> Unit,
    onRetire: () -> Unit,
    onForceRetire: () -> Unit,
    onDismiss: () -> Unit,
    /**
     * HOOK, not wired yet: moves a live session to another machine. The
     * "Move to..." action from the handoff work goes here when both land;
     * until then this is passed null and no Move button is shown.
     */
    onMoveSession: ((SessionSummary) -> Unit)? = null,
) {
    val ship = device.ship
    val loading = drainLoading(scan, scanBlocker)
    val warnings = drainWarnings(scan, scanBlocker, sessions)
    // what the owner accepted; a new scan's findings start unticked
    var ticked by remember(warnings) { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf<DrainConfirm?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("drainDialog"),
        title = { Text("Drain ${shortShip(ship)}") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "Nothing new starts on this machine. Clear what is left, then retire it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Section("Sessions still live")
                if (sessions.isEmpty()) Empty("No live sessions.")
                sessions.forEach { s ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            OneLine(s.displayTitle(), style = MaterialTheme.typography.bodyMedium)
                            OneLine(listOf(s.status, s.cwd).filter { it.isNotBlank() }.joinToString(" · "), style = mono,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        onMoveSession?.let {
                            TextButton(onClick = { it(s) }, modifier = Modifier.testTag("drainMove:${s.sid.key}")) { Text("Move") }
                        }
                        TextButton(onClick = { onEndSession(s) }, modifier = Modifier.testTag("drainEnd:${s.sid.key}")) { Text("End") }
                    }
                }
                Section("Tasks assigned here")
                if (tasks.isEmpty()) Empty("No open tasks.")
                tasks.forEach { t -> TaskRow(t, reassignTargets(t)) { onReassign(t, it) } }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Left on the machine", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    onRescan?.let {
                        TextButton(onClick = it, enabled = !loading, modifier = Modifier.testTag("drainRescan")) { Text("Scan again") }
                    }
                }
                when {
                    loading -> Empty(scan?.progress ?: "Checking what is left on the machine...")
                    warnings.isEmpty() -> Empty("Nothing found: no unpushed commits, uncommitted work or running jobs.")
                    else -> warnings.forEach { w ->
                        WarningRow(w, w.id in ticked) { ticked = if (w.id in ticked) ticked - w.id else ticked + w.id }
                    }
                }
                if (canForceRetire(device)) {
                    Text(
                        "${shortShip(ship)} is offline. If it is not coming back, force retire skips this checklist.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { confirm = DrainConfirm.Retire },
                enabled = canRetire(loading, sessions, tasks, warnings, ticked),
                modifier = Modifier.testTag("drainRetire"),
            ) { Text("Retire") }
        },
        dismissButton = {
            Row {
                // only for a machine that is offline: nothing on it can be checked or cleared
                if (canForceRetire(device)) {
                    TextButton(onClick = { confirm = DrainConfirm.Force }, modifier = Modifier.testTag("drainForce")) {
                        Text("Force retire", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
    )
    when (confirm) {
        DrainConfirm.Retire -> ConfirmDialog(
            retireConfirmText(ship), "Retire", "drainRetireConfirm", onDismiss = { confirm = null },
        ) { confirm = null; onRetire() }
        // two in a row: what is skipped, then whether they mean it
        DrainConfirm.Force -> ConfirmDialog(
            forceRetireConfirmText(ship), "Continue", "drainForceConfirm", onDismiss = { confirm = null },
        ) { confirm = DrainConfirm.ForceReally }
        DrainConfirm.ForceReally -> ConfirmDialog(
            forceRetireReallyText(ship), "Force retire", "drainForceReally", onDismiss = { confirm = null },
        ) { confirm = null; onForceRetire() }
        null -> {}
    }
}

private val mono @Composable get() = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
}

@Composable
private fun Empty(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** An open task and its Reassign: a menu of the machines it could go to. */
@Composable
private fun TaskRow(task: Task, targets: List<String>, onReassign: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            OneLine(task.item, style = MaterialTheme.typography.bodyMedium)
            OneLine(listOf(task.project, task.assignee.agent).filter { it.isNotBlank() }.joinToString(" · "), style = mono,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            // nowhere to send it: no other machine is active
            TextButton(onClick = { open = true }, enabled = targets.isNotEmpty(),
                modifier = Modifier.testTag("drainReassign:${task.id}")) { Text("Reassign") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                targets.forEach { to ->
                    DropdownMenuItem(
                        text = { OneLine(shortShip(to)) }, onClick = { open = false; onReassign(to) },
                        modifier = Modifier.testTag("drainTarget:$to"),
                    )
                }
            }
        }
    }
}

/** One kind of thing left on the machine: its checkbox, and what it is underneath. */
@Composable
private fun WarningRow(w: DrainWarning, ticked: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle), verticalAlignment = Alignment.Top) {
        Checkbox(checked = ticked, onCheckedChange = { _ -> onToggle() }, modifier = Modifier.testTag("drainWarn:${w.id}"))
        Column(Modifier.weight(1f).padding(top = 12.dp)) {
            Text(w.title, style = MaterialTheme.typography.bodyMedium)
            w.details.forEach { Text(it, style = mono, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** A plain confirm: [text], a button that goes ahead ([tag] its testTag) and Cancel. */
@Composable
fun ConfirmDialog(text: String, confirmLabel: String, tag: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.testTag(tag)) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
