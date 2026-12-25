package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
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
import io.nisfeb.reins.ui.theme.LocalDesign
import io.nisfeb.reins.ui.theme.RowDensity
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

/** Something to do with the whole session. With a [menu], it opens those choices instead of acting. */
class DetailAction(
    val label: String,
    val glyph: ImageVector,
    val error: Boolean = false,
    val menu: List<Pair<String, () -> Unit>> = emptyList(),
    val onClick: () -> Unit = {},
)

/** What the panel calls a row, where that is plainer than the export's word. */
private val PANEL_LABELS = mapOf("Directory" to "Folder", "Git" to "Branch", "Created" to "Started", "Usage" to "Used")
/** The rows worth seeing at once; the others are for a bug report, and fold away. */
private val MAIN_ROWS = setOf("Project", "Directory", "Git", "Machine", "Account", "Needs attention", "Created", "Usage", "Spent today")

/**
 * A session's details: what it is, then what can be done with it. Beside
 * the talk on a wide window, a page of its own ([page]) otherwise.
 */
@Composable
fun SessionDetailsPanel(
    rows: List<DetailRow>,
    actions: List<DetailAction>,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    page: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val (main, more) = rows.partition { it.label in MAIN_ROWS || (it.label == "Harness" && it.level != null && it.level != HealthLevel.Green) }
    var showMore by remember { mutableStateOf(false) }
    Column(modifier.fillMaxHeight().background(colors.background)) {
        if (page) ReinsTopBar(title = { OneLine("Details") }, navigationIcon = { BackIcon(onClose) })
        else {
            Row(Modifier.fillMaxWidth().height(if (LocalDesign.current.density == RowDensity.Compact) 46.dp else 54.dp).padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Details", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                SmallIcon(CloseGlyph, "Close details", onClose)
            }
            androidx.compose.material3.HorizontalDivider(color = colors.outlineVariant)
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 10.dp)) {
            main.forEach { DetailLine(it) }
            if (main.isNotEmpty() && actions.isNotEmpty()) PanelDivider(Modifier.padding(vertical = 8.dp))
            actions.filter { !it.error }.forEach { ActionLine(it) }
            if (more.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (isDesktopWorkspace) 34.dp else 44.dp).clickable { showMore = !showMore }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(if (showMore) ChevronDownGlyph else ChevronRightGlyph, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                    Text("Ids for bug reports", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                if (showMore) more.forEach { DetailLine(it) }
            }
            actions.filter { it.error }.takeIf { it.isNotEmpty() }?.let { last ->
                PanelDivider(Modifier.padding(vertical = 8.dp))
                last.forEach { ActionLine(it) }
            }
        }
    }
}

@Composable
private fun DetailLine(r: DetailRow) {
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(PANEL_LABELS[r.label] ?: r.label, Modifier.width(92.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        r.level?.let { l ->
            Box(Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(levelColor(l))
                .semantics { contentDescription = "health ${l.name.lowercase()}" })
        }
        Text(r.value, Modifier.weight(1f), color = colors.onSurface,
            style = MaterialTheme.typography.bodySmall.let { if (r.copyable) it.mono() else it })
        if (r.copyable) TextButton(onClick = { clipboard.setText(AnnotatedString(r.value)) }, contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.semantics { contentDescription = "Copy ${r.label.lowercase()}" }) { Text("Copy", style = MaterialTheme.typography.labelMedium) }
    }
}

@Composable
private fun ActionLine(a: DetailAction) {
    var menu by remember { mutableStateOf(false) }
    val color = if (a.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = if (isDesktopWorkspace) 34.dp else 44.dp)
                .clickable { if (a.menu.isEmpty()) a.onClick() else menu = true }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(a.glyph, null, Modifier.size(18.dp), tint = if (a.error) color else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(a.label, style = MaterialTheme.typography.bodyMedium, color = color)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            a.menu.forEach { (label, act) -> MenuRow(label) { menu = false; act() } }
        }
    }
}

/**
 * A rename dialog: a single field seeded with the current title. Save commits
 * the trimmed text (blank reverts to the generated title); Cancel/dismiss does
 * nothing.
 */
@Composable
internal fun RenameSessionDialog(initial: String, onConfirm: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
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
