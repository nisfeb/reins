package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.HealthLevel
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StartInfo
import io.nisfeb.reins.reins.claudeSessionId
import io.nisfeb.reins.reins.healthStatus
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.sessionUsage
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.reins.usageLabel
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** One line of a session's details: a [value] under its [label], perhaps copyable or with a health dot. */
data class DetailRow(val label: String, val value: String, val copyable: Boolean = false, val level: HealthLevel? = null)

/**
 * A session's details, from what the ship lists ([summary]), what this
 * device started it with ([start]), its live [state], and the cluster's
 * [devices]; [now] is unix seconds. Anything unknown is left out.
 */
fun sessionDetails(
    sid: Sid, summary: SessionSummary?, start: StartInfo?, state: SessionUiState?,
    devices: List<Device>, ourPatp: String, now: Long,
    labelOf: (host: String, account: String) -> String = { _, a -> a },
): List<DetailRow> = buildList {
    fun add(label: String, value: String?, copyable: Boolean = false, level: HealthLevel? = null) {
        if (!value.isNullOrBlank()) add(DetailRow(label, value, copyable, level))
    }
    val log = state?.log.orEmpty()
    val general = summary?.let { io.nisfeb.reins.reins.isGeneralOpts(it.opts) } == true || start?.general == true
    add("Project", summary?.project?.ifBlank { null } ?: start?.project ?: if (general) "None (general)" else null)
    add("Directory", summary?.cwd?.ifBlank { null } ?: start?.cwd, copyable = true)
    // F2: the cwd's git state (read-only), e.g. "main +2 ~3 c1"; absent when unknown
    add("Git", summary?.git?.label()?.ifBlank { null })
    val host = summary?.host?.ifBlank { null } ?: start?.host
    if (host != null) {
        add("Machine", when {
            host == ourPatp -> "$host (this ship)"
            shortShip(host) != host -> "${shortShip(host)} · $host"
            else -> host
        })
        devices.firstOrNull { it.ship == host }?.let { d ->
            add("Harness", if (d.online) "harness ${d.harness}" else "offline",
                level = healthStatus(d.online, d.harness, d.health, now).level)
        }
    }
    add("Agent", summary?.agentId)
    (summary?.account?.ifBlank { null } ?: start?.account)?.let { acc ->
        add("Account", host?.let { labelOf(it, acc) } ?: acc)
    }
    add("Model", state?.model ?: start?.model)
    (state?.mode ?: summary?.mode?.ifBlank { null } ?: start?.mode)?.let { add("Permission mode", modeLabel(it)) }
    val status = state?.status?.ifBlank { null } ?: summary?.status
    val detail = io.nisfeb.reins.reins.latestStatus(log)?.detail
    add("Status", listOfNotNull(status, detail?.ifBlank { null }).joinToString(" · "))
    // F3: the session is raising its hand — a loud red row with the reason
    add("Needs attention", summary?.needsAttention, level = HealthLevel.Red)
    (state?.log?.let { io.nisfeb.reins.reins.turnState(it) } ?: summary?.turn)
        ?.takeIf { status in io.nisfeb.reins.reins.RUNNING_STATUSES }?.let { add("Turn", it.name.lowercase()) }
    add("Created", whenAt(summary?.created ?: 0, now))
    add("Last active", whenAt(summary?.active ?: 0, now))
    add("Events", (summary?.events ?: log.size.toLong()).takeIf { it > 0 }?.toString())
    add("Claude session", claudeSessionId(log), copyable = true)
    add("Session id", "${sid.controller}/${sid.key}", copyable = true)
    add("Fleet set", fleetSet(summary?.opts))
    add("Usage", sessionUsage(log)?.let(::usageLabel))
}

/** `2h ago · 2027-01-15 08:00`, or null when unknown. */
private fun whenAt(t: Long, now: Long): String? {
    if (t <= 0) return null
    val rel = relativeAge(now, t).let { if (it == "now") "just now" else "$it ago" }
    val abs = java.time.Instant.ofEpochSecond(t).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    return "$rel · $abs"
}

/** The fleet set a session was started into, from its start options, if any. */
private fun fleetSet(opts: String?): String? {
    val o = runCatching { Json.parseToJsonElement(opts ?: return null) as? JsonObject }.getOrNull() ?: return null
    val f = o["fleet"] ?: o["fleetSet"] ?: return null
    return f.asStr() ?: (f as? JsonArray)?.mapNotNull { it.asStr() }?.joinToString(", ")
}

/** The details, in a sheet: each row its label and value, ids and paths with a Copy. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SessionDetailsSheet(
    rows: List<DetailRow>,
    onDismiss: () -> Unit,
    /** Things to do with the whole session, e.g. export it, as buttons under the details. */
    actions: List<Pair<String, () -> Unit>> = emptyList(),
    onHandoff: (() -> Unit)? = null,
    /** Move the session to another machine with its work; when set it takes the place of the handoff. */
    onMove: (() -> Unit)? = null,
    /** Carry the session on in a fresh one, with a handoff summary; null hides it. */
    onRollover: (() -> Unit)? = null,
    /** Rename the session: commit a new title (blank reverts to the generated one); null hides it. */
    onRename: ((String) -> Unit)? = null,
    /** The session's current title, seeding the rename field. */
    currentTitle: String = "",
    /** The other Claude accounts on this session's machine, to switch to; empty hides the control. */
    switchAccounts: List<String> = emptyList(),
    /** Restart the session under the chosen account; null hides the control. */
    onSwitchAccount: ((String) -> Unit)? = null,
    /** How an account on this session's machine is shown ([accountLabel]). */
    accountName: (String) -> String = { it.ifBlank { "default" } },
) {
    val clipboard = LocalClipboardManager.current
    var renaming by remember { mutableStateOf(false) }
    if (renaming && onRename != null) {
        RenameSessionDialog(
            initial = currentTitle,
            onConfirm = { renaming = false; onDismiss(); onRename(it) },
            onCancel = { renaming = false },
        )
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Session details", style = MaterialTheme.typography.titleMedium)
            // rename it (all platforms): title lives in the session's meta
            onRename?.let { TextButton(onClick = { renaming = true }) { Text("Rename…") } }
            // move it to another machine or account (Claude Code only)
            // where both ends can, a move (its work goes too); else the transcript-only handoff
            if (onMove != null) TextButton(onClick = { onDismiss(); onMove() }) { Text("Move to…") }
            else onHandoff?.let { TextButton(onClick = { onDismiss(); it() }) { Text("Hand off…") } }
            // a long session carries on in a fresh one: this one writes a summary and closes
            onRollover?.let { TextButton(onClick = { onDismiss(); it() }) { Text("Continue in a fresh session") } }
            // switch this session to another account on the same machine (restarts it there)
            if (onSwitchAccount != null && switchAccounts.isNotEmpty()) {
                var pick by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { pick = true }) { Text("Switch account…") }
                    androidx.compose.material3.DropdownMenu(expanded = pick, onDismissRequest = { pick = false }) {
                        switchAccounts.forEach { acc ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(accountName(acc)) },
                                onClick = { pick = false; onSwitchAccount(acc) })
                        }
                    }
                }
            }
            rows.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.label, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            r.level?.let { l ->
                                Box(Modifier.padding(end = 6.dp).size(10.dp).clip(CircleShape).background(levelColor(l))
                                    .semantics { contentDescription = "health ${l.name.lowercase()}" })
                            }
                            Text(r.value, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (r.copyable) {
                        TextButton(onClick = { clipboard.setText(AnnotatedString(r.value)) },
                            modifier = Modifier.semantics { contentDescription = "Copy ${r.label.lowercase()}" }) { Text("Copy") }
                    }
                }
            }
            if (actions.isNotEmpty()) {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.forEach { (label, act) -> androidx.compose.material3.OutlinedButton(onClick = act) { Text(label) } }
                }
            }
        }
    }
}

/**
 * A rename dialog: a single field seeded with the current title. Save commits
 * the trimmed text (blank reverts to the generated title); Cancel/dismiss does
 * nothing.
 */
@Composable
private fun RenameSessionDialog(initial: String, onConfirm: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Rename session") },
        text = {
            androidx.compose.material3.OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true,
                label = { Text("Title (blank to reset)") },
                modifier = Modifier.semantics { contentDescription = "Session title" },
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun levelColor(l: HealthLevel) = when (l) {
    HealthLevel.Green -> MaterialTheme.colorScheme.tertiary
    HealthLevel.Amber -> terminalPalette(MaterialTheme.colorScheme).warn
    HealthLevel.Red -> MaterialTheme.colorScheme.error
    HealthLevel.Unknown -> MaterialTheme.colorScheme.outline
}
