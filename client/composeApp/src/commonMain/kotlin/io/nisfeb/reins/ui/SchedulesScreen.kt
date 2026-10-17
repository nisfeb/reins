package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.Cadence
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MODELS
import io.nisfeb.reins.reins.PERMISSION_MODES
import io.nisfeb.reins.reins.Schedule
import io.nisfeb.reins.reins.ScheduleDraft
import io.nisfeb.reins.reins.cadenceLabel
import io.nisfeb.reins.reins.draftOf
import io.nisfeb.reins.reins.localTime
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.reins.offsetLabel
import io.nisfeb.reins.reins.shortShip

/**
 * Settings → Schedules: our scheduled runs, each a saved prompt fired into a
 * project on a cadence as a fresh session. Fires happen on the ship; they
 * show up as ordinary sessions. [schedules] null: the ship's desk has none
 * (too old), so the section says to update it. [dispatch] feeds the form.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SchedulesScreen(
    schedules: List<Schedule>?,
    dispatch: Dispatch?,
    onSave: (ScheduleDraft) -> Unit,
    onToggle: (Schedule, Boolean) -> Unit,
    onRunNow: (Schedule) -> Unit,
    onRemove: (Schedule) -> Unit,
    onBack: () -> Unit,
    /** Unix seconds now, for "in 3h" beside a next run. */
    now: Long,
    embedded: Boolean = false,
) {
    var editing by remember { mutableStateOf<ScheduleDraft?>(null) }
    var removing by remember { mutableStateOf<Schedule?>(null) }
    val labelOf = LocalAccountLabel.current
    val body = @Composable { mod: Modifier ->
        Column(mod.fillMaxSize()) {
            when {
                schedules == null -> Text(
                    "This ship's desk has no schedules yet. Update it (protocol 13) to use them.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Each run starts a fresh session on its machine.", Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = { editing = ScheduleDraft() }, enabled = dispatch != null) { Text("Add schedule") }
                    }
                    if (schedules.isEmpty()) Text("No schedules yet.", Modifier.padding(16.dp))
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(schedules, key = { it.id }) { s ->
                            ScheduleCard(s, now, labelOf,
                                onToggle = { onToggle(s, it) }, onRunNow = { onRunNow(s) },
                                onEdit = { editing = draftOf(s) }, onRemove = { removing = s })
                        }
                    }
                }
            }
        }
    }
    if (embedded) body(Modifier) else Scaffold(topBar = {
        TopAppBar(title = { Text("Schedules") }, navigationIcon = { BackIcon(onBack) })
    }) { pad -> body(Modifier.padding(pad)) }

    editing?.let { d ->
        ScheduleForm(d, dispatch, onCancel = { editing = null }, onSave = { onSave(it); editing = null })
    }
    removing?.let { s ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Delete \"${scheduleTitle(s)}\"?") },
            text = { Text("It stops firing. Sessions it already started stay.") },
            confirmButton = { TextButton(onClick = { onRemove(s); removing = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** What a schedule is called: its name, or its project when it has none. */
private fun scheduleTitle(s: Schedule): String = s.name.ifBlank { draftOf(s).project }

@Composable
private fun ScheduleCard(
    s: Schedule, now: Long, labelOf: (String, String) -> String,
    onToggle: (Boolean) -> Unit, onRunNow: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit,
) {
    val opts = draftOf(s)
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(scheduleTitle(s), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${cadenceLabel(s.cadence)} (${offsetLabel(s.offsetMinutes)})", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = s.enabled, onCheckedChange = onToggle,
                    modifier = Modifier.semantics { contentDescription = if (s.enabled) "Turn off ${scheduleTitle(s)}" else "Turn on ${scheduleTitle(s)}" })
            }
            val where = listOfNotNull(
                opts.project.ifBlank { null }, shortShip(s.target.host),
                opts.account?.let { labelOf(s.target.host, it) }, modelLabel(opts.model),
            ).joinToString(" · ")
            Text(where, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(s.target.prompt, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            Text(
                if (s.enabled) "Next: ${localTime(s.next)} (${relativeAhead(now, s.next)})" else "Off",
                style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp),
            )
            s.last?.let { l ->
                Text("Last: ${localTime(l.at)} · ${l.result}", style = MaterialTheme.typography.labelSmall,
                    color = if (l.result == "started") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onRunNow) { Text("Run now") }
                TextButton(onClick = onEdit) { Text("Edit") }
                TextButton(onClick = onRemove) { Text("Delete") }
            }
        }
    }
}

/** "in 3h", "in 12m", "in 2d"; "now" once due. */
fun relativeAhead(now: Long, at: Long): String {
    val d = at - now
    return when {
        d <= 0 -> "now"
        d < 3600 -> "in ${d / 60}m"
        d < 86_400 -> "in ${d / 3600}h"
        else -> "in ${d / 86_400}d"
    }
}

private val KINDS = listOf("Daily", "Hourly", "Every N hours", "Weekly")
private fun kindOf(c: Cadence) = when (c) {
    is Cadence.Daily -> 0; is Cadence.Hourly -> 1; is Cadence.Every -> 2; is Cadence.Weekly -> 3
}
private val WEEKDAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

/** Add or edit one schedule. Pickers come from [dispatch], as New session's do. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ScheduleForm(start: ScheduleDraft, dispatch: Dispatch?, onCancel: () -> Unit, onSave: (ScheduleDraft) -> Unit) {
    var d by remember { mutableStateOf(start) }
    // number fields cleared and not refilled: the cadence still holds their
    // old values, so Save waits for a number rather than quietly using those
    var blank by remember { mutableStateOf(emptySet<String>()) }
    val problem = d.problem ?: blank.firstOrNull()?.let { "$it needs a number" }
    val labelOf = LocalAccountLabel.current
    val project = dispatch?.projects?.firstOrNull { it.name == d.project }
    FormDialog(
        changed = d != start || blank.isNotEmpty(),
        onCancel = onCancel,
        title = { Text(if (d.id == null) "New schedule" else "Edit schedule") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(d.name, { d = d.copy(name = it) }, label = { Text("Name") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Picker("Project", d.project.ifBlank { "Pick a project" }, dispatch?.projects.orEmpty().map { it.name }) { name ->
                    val m = dispatch?.projects?.firstOrNull { it.name == name }?.machines?.firstOrNull()
                    d = d.copy(project = name, host = m?.ship.orEmpty(), cwd = m?.path.orEmpty())
                }
                if (project != null) {
                    Picker("Machine", if (d.host.isBlank()) "Pick a machine" else shortShip(d.host),
                        project.machines.map { it.ship }, show = ::shortShip) { ship ->
                        val m = project.machines.first { it.ship == ship }
                        d = d.copy(host = m.ship, cwd = m.path)
                    }
                }
                val accounts = dispatch?.accounts.orEmpty().map { it.account }
                if (accounts.isNotEmpty()) Picker("Account", d.account?.let { a -> d.host.ifBlank { null }?.let { labelOf(it, a) } ?: a } ?: "Default",
                    accounts, show = { a -> d.host.ifBlank { null }?.let { labelOf(it, a) } ?: a }) { d = d.copy(account = it) }
                Picker("Model", modelLabel(d.model), MODELS.map { it.first }, show = ::modelLabel) { d = d.copy(model = it) }
                Picker("Permission mode", modeLabel(d.mode), PERMISSION_MODES.map { it.first }, show = ::modeLabel) { d = d.copy(mode = it) }
                Spacer(Modifier.height(8.dp))
                Text("When", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KINDS.forEachIndexed { i, k ->
                        FilterChip(selected = kindOf(d.cadence) == i, onClick = {
                            blank = emptySet()
                            d = d.copy(cadence = when (i) {
                                0 -> Cadence.Daily(9, 0); 1 -> Cadence.Hourly(0); 2 -> Cadence.Every(6); else -> Cadence.Weekly(1, 9, 0)
                            })
                        }, label = { Text(k) })
                    }
                }
                CadenceFields(d.cadence, onBlank = { label, b -> blank = if (b) blank + label else blank - label }) {
                    d = d.copy(cadence = it)
                }
                Text("Times are ${offsetLabel(d.offsetMinutes)}" + if (d.id == null) " (this device's zone)" else "",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(d.prompt, { d = d.copy(prompt = it) }, label = { Text("Prompt") }, minLines = 3,
                    modifier = Modifier.fillMaxWidth())
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(d) }, enabled = problem == null) { Text("Save") } },
    )
}

@Composable
private fun CadenceFields(c: Cadence, onBlank: (label: String, blank: Boolean) -> Unit, onChange: (Cadence) -> Unit) {
    // each field reports when it is left empty, by its label
    @Composable
    fun Field(label: String, value: Int, onValue: (Int) -> Unit) = NumberField(label, value, { onBlank(label, it) }, onValue)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        when (c) {
            is Cadence.Daily -> {
                Field("Hour", c.hour) { onChange(c.copy(hour = it)) }
                Field("Minute", c.minute) { onChange(c.copy(minute = it)) }
            }
            is Cadence.Hourly -> Field("Minute", c.minute) { onChange(c.copy(minute = it)) }
            is Cadence.Every -> Field("Hours", c.hours) { onChange(c.copy(hours = it)) }
            is Cadence.Weekly -> {
                Picker("Day", WEEKDAYS[c.day.coerceIn(0, 6)], (0..6).map { it.toString() },
                    show = { WEEKDAYS[it.toInt()] }) { onChange(c.copy(day = it.toInt())) }
                Field("Hour", c.hour) { onChange(c.copy(hour = it)) }
                Field("Minute", c.minute) { onChange(c.copy(minute = it)) }
            }
        }
    }
}

@Composable
private fun NumberField(label: String, value: Int, onBlank: (Boolean) -> Unit, onValue: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        text, { t ->
            text = t.filter(Char::isDigit).take(3)
            onBlank(text.isEmpty())
            text.toIntOrNull()?.let(onValue)
        },
        label = { Text(label) }, singleLine = true, isError = text.isEmpty(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(96.dp).padding(end = 8.dp),
    )
}

/** A labelled dropdown over [options]; [show] names each. */
@Composable
private fun Picker(label: String, current: String, options: List<String>, show: (String) -> String = { it }, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = label }) { Text(current) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(show(o)) }, onClick = { open = false; onPick(o) }) }
            }
        }
    }
}
