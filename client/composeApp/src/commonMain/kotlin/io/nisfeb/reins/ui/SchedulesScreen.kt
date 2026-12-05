package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import io.nisfeb.reins.reins.event
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MODELS
import io.nisfeb.reins.reins.PERMISSION_MODES
import io.nisfeb.reins.reins.RunOutcome
import io.nisfeb.reins.reins.Schedule
import io.nisfeb.reins.reins.ScheduleDraft
import io.nisfeb.reins.reins.ScheduleRun
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.runLabel
import io.nisfeb.reins.reins.cadenceLabel
import io.nisfeb.reins.reins.draftOf
import io.nisfeb.reins.reins.localTime
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.reins.offsetLabel
import io.nisfeb.reins.reins.shortShip

/**
 * The Schedules screen (rail and home bar): our scheduled runs, each a saved prompt fired into a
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
    /** Ask for quiet runs, or not (protocol 18). */
    onQuiet: (Schedule, Boolean) -> Unit = { _, _ -> },
    /** Open the session a run left; null where there is none to open. */
    onOpenRun: ((Schedule, ScheduleRun) -> Unit)? = null,
    /** Our connections, so the form can say which a run will get (protocol 20). */
    connections: List<io.nisfeb.reins.reins.Connection> = emptyList(),
    /** Our ship's web address, which a webhook's URL starts with; null when unknown. */
    hookBase: String? = null,
    /** A new webhook token for a schedule (protocol 20). */
    onRotateHook: (Schedule) -> Unit = {},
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
                                onEdit = { editing = draftOf(s) }, onRemove = { removing = s },
                                onQuiet = { onQuiet(s, it) }, onOpenRun = onOpenRun?.let { f -> { r: ScheduleRun -> f(s, r) } },
                                connName = { id -> connections.firstOrNull { it.id == id }?.name },
                                hookUrl = io.nisfeb.reins.reins.hookUrl(hookBase, s.hook), onRotateHook = { onRotateHook(s) })
                        }
                    }
                }
            }
        }
    }
    if (embedded) body(Modifier) else Scaffold(topBar = {
        ReinsTopBar(title = { Text("Schedules") }, navigationIcon = { BackIcon(onBack) })
    }) { pad -> body(Modifier.padding(pad)) }

    editing?.let { d ->
        ScheduleForm(d, dispatch, connections, onCancel = { editing = null }, onSave = { onSave(it); editing = null })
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
    onQuiet: (Boolean) -> Unit = {}, onOpenRun: ((ScheduleRun) -> Unit)? = null,
    connName: (String) -> String? = { null }, hookUrl: String? = null, onRotateHook: () -> Unit = {},
) {
    val opts = draftOf(s)
    var history by remember(s.id) { mutableStateOf(false) }
    var rotating by remember(s.id) { mutableStateOf(false) }
    ReinsCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(scheduleTitle(s), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (s.cadence.event) cadenceLabel(s.cadence, connName)
                        else "${cadenceLabel(s.cadence)} (${offsetLabel(s.offsetMinutes)})", style = MaterialTheme.typography.bodySmall)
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
                when {
                    !s.enabled -> "Off"
                    s.cadence is io.nisfeb.reins.reins.Cadence.Mail -> "Runs when new mail arrives"
                    s.cadence == io.nisfeb.reins.reins.Cadence.Hook -> "Runs when its webhook is called"
                    else -> "Next: ${localTime(s.next)} (${relativeAhead(now, s.next)})"
                },
                style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp),
            )
            if (s.cadence == io.nisfeb.reins.reins.Cadence.Hook) HookRow(hookUrl, onRotate = { rotating = true })
            val latest = s.runs.firstOrNull()
            // a desk before protocol 18 sends no runs: its last fire's word, as before
            if (latest == null) s.last?.let { l ->
                Text("Last: ${localTime(l.at)} · ${l.result}", style = MaterialTheme.typography.labelSmall,
                    color = if (l.result == "started") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            if (latest != null || s.running || s.streak >= FAILING_STREAK) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(top = 6.dp)) {
                    if (s.running) TonePill("running", StatusTone.Working)
                    latest?.let { TonePill(runLabel(it.outcome), outcomeTone(it.outcome)) }
                    if (s.streak >= FAILING_STREAK) TonePill("failed ${s.streak} in a row", StatusTone.Error)
                    latest?.let {
                        Text("Last: ${localTime(it.at)}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
                    }
                }
                latest?.takeIf { it.outcome == RunOutcome.Reported || it.outcome == RunOutcome.Failed }?.text?.ifBlank { null }?.let {
                    Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Quiet when there's nothing to report", style = MaterialTheme.typography.bodySmall)
                    Text("Asks for [SILENT] and clears those runs without telling you",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = s.quiet, onCheckedChange = onQuiet,
                    modifier = Modifier.semantics { contentDescription = if (s.quiet) "Report every run of ${scheduleTitle(s)}" else "Quiet runs for ${scheduleTitle(s)}" })
            }
            if (history) RunHistory(s.runs, onOpenRun)
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (s.runs.isNotEmpty()) TextButton(onClick = { history = !history }) {
                    Text(if (history) "Hide history" else "History (${s.runs.size})")
                }
                TextButton(onClick = onRunNow) { Text("Run now") }
                TextButton(onClick = onEdit) { Text("Edit") }
                TextButton(onClick = onRemove) { Text("Delete") }
            }
        }
    }
    if (rotating) AlertDialog(
        onDismissRequest = { rotating = false },
        title = { Text("New webhook URL?") },
        text = { Text("The old URL stops working at once. Anything that calls it needs the new one.") },
        confirmButton = { TextButton(onClick = { onRotateHook(); rotating = false }) { Text("Make a new one") } },
        dismissButton = { TextButton(onClick = { rotating = false }) { Text("Cancel") } },
    )
}

/**
 * A webhook schedule's URL, to copy into whatever calls it, and a way to
 * make a new one. Anyone with the URL can run the schedule, so it is
 * shown only here.
 */
@Composable
private fun HookRow(url: String?, onRotate: () -> Unit) {
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        if (url == null) Text("Its URL appears once the ship has made it.", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            Text(url, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { contentDescription = "Webhook URL" })
            Text("POST to it to run the schedule. Its body reaches the session as untrusted input. Anyone with the URL can run it.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            if (url != null) TextButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(url)) }) { Text("Copy URL") }
            TextButton(onClick = onRotate) { Text("New URL") }
        }
    }
}

/** A schedule's failures in a row that the card calls out, as the ship's alert does. */
private const val FAILING_STREAK = 3

/** A run's outcome in the tone the sidebar uses: a report needs you, a failure is an error. */
private fun outcomeTone(o: RunOutcome): StatusTone = when (o) {
    RunOutcome.Reported -> StatusTone.Attention
    RunOutcome.Failed -> StatusTone.Error
    RunOutcome.Quiet, RunOutcome.Skipped -> StatusTone.Quiet
}

/** A schedule's runs, newest first: when, how it went, and what it said. A run whose session is still there opens it. */
@Composable
private fun RunHistory(runs: List<ScheduleRun>, onOpenRun: ((ScheduleRun) -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        FieldHeader("History")
        Panel(padding = false) {
            runs.forEachIndexed { i, r ->
                if (i > 0) PanelDivider()
                val opens = onOpenRun != null && r.outcome != RunOutcome.Skipped
                PanelRow(
                    title = "${localTime(r.at)} · ${runLabel(r.outcome)}",
                    subtitle = r.text.ifBlank { null },
                    onClick = if (opens) ({ onOpenRun!!(r) }) else null,
                    leading = { StatusDot(outcomeTone(r.outcome)) },
                )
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

private val KINDS = listOf("Daily", "Hourly", "Every N hours", "Weekly", "New mail", "Webhook")
private fun kindOf(c: Cadence) = when (c) {
    is Cadence.Daily -> 0; is Cadence.Hourly -> 1; is Cadence.Every -> 2; is Cadence.Weekly -> 3
    is Cadence.Mail -> 4; Cadence.Hook -> 5
}
private val WEEKDAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

/** Add or edit one schedule. Pickers come from [dispatch], as New session's do. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ScheduleForm(start: ScheduleDraft, dispatch: Dispatch?, connections: List<io.nisfeb.reins.reins.Connection>, onCancel: () -> Unit, onSave: (ScheduleDraft) -> Unit) {
    var d by remember { mutableStateOf(start) }
    // number fields cleared and not refilled: the cadence still holds their
    // old values, so Save waits for a number rather than quietly using those
    var blank by remember { mutableStateOf(emptySet<String>()) }
    val problem = d.problem ?: blank.firstOrNull()?.let { "$it needs a number" }
    val labelOf = LocalAccountLabel.current
    val project = dispatch?.projects?.firstOrNull { it.name == d.project }
    // the inboxes a mail schedule may wait on: mail connections, not secrets
    val mailConns = connections.filter { it.kind.mail }
    FormDialog(
        changed = d != start || blank.isNotEmpty(),
        onCancel = onCancel,
        title = { Text(if (d.id == null) "New schedule" else "Edit schedule") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(d.name, { d = d.copy(name = it) }, label = { Text("Name") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Choice("Project", d.project.ifBlank { "Pick a project" }, dispatch?.projects.orEmpty().map { it.name }) { name ->
                    val m = dispatch?.projects?.firstOrNull { it.name == name }?.machines?.firstOrNull()
                    d = d.copy(project = name, host = m?.ship.orEmpty(), cwd = m?.path.orEmpty())
                }
                if (project != null) {
                    Choice("Machine", if (d.host.isBlank()) "Pick a machine" else shortShip(d.host),
                        project.machines.map { it.ship }, show = ::shortShip) { ship ->
                        val m = project.machines.first { it.ship == ship }
                        d = d.copy(host = m.ship, cwd = m.path)
                    }
                }
                if (d.project.isNotBlank()) ConnectionsNote(connections, d.project, d.host)
                val accounts = dispatch?.accounts.orEmpty().map { it.account }
                if (accounts.isNotEmpty()) Choice("Account", d.account?.let { a -> d.host.ifBlank { null }?.let { labelOf(it, a) } ?: a } ?: "Default",
                    accounts, show = { a -> d.host.ifBlank { null }?.let { labelOf(it, a) } ?: a }) { d = d.copy(account = it) }
                Choice("Model", modelLabel(d.model), MODELS.map { it.first }, show = ::modelLabel) { d = d.copy(model = it) }
                Choice("Permission mode", modeLabel(d.mode), PERMISSION_MODES.map { it.first }, show = ::modeLabel) { d = d.copy(mode = it) }
                Spacer(Modifier.height(8.dp))
                FieldHeader("When")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    KINDS.forEachIndexed { i, k ->
                        ChoiceChip(selected = kindOf(d.cadence) == i, onClick = onClick@{
                            // the picked kind again keeps its fields, blank ones too
                            if (kindOf(d.cadence) == i) return@onClick
                            blank = emptySet()
                            d = d.copy(cadence = when (i) {
                                0 -> Cadence.Daily(9, 0); 1 -> Cadence.Hourly(0); 2 -> Cadence.Every(6); 3 -> Cadence.Weekly(1, 9, 0)
                                4 -> Cadence.Mail(mailConns.firstOrNull()?.id.orEmpty()); else -> Cadence.Hook
                            })
                        }, label = { Text(k) })
                    }
                }
                when (val c = d.cadence) {
                    is Cadence.Mail -> {
                        if (mailConns.isEmpty()) Text("Add a mail account in Connections first.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        else Choice("Inbox", mailConns.firstOrNull { it.id == c.id }?.name ?: "Pick an inbox",
                            mailConns.map { it.id }, show = { id -> mailConns.firstOrNull { it.id == id }?.name ?: id }) {
                            d = d.copy(cadence = Cadence.Mail(it))
                        }
                        Text("Runs when new mail arrives, at most one run at a time. Its machine checks the inbox every few minutes.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Cadence.Hook -> Text("Runs when something POSTs to its URL, shown on the schedule once saved. The request reaches the session as untrusted input.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> {
                        CadenceFields(c, onBlank = { label, b -> blank = if (b) blank + label else blank - label }) {
                            d = d.copy(cadence = it)
                        }
                        Text("Times are ${offsetLabel(d.offsetMinutes)}" + if (d.id == null) " (this device's zone)" else "",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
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
                Choice("Day", WEEKDAYS[c.day.coerceIn(0, 6)], (0..6).map { it.toString() },
                    show = { WEEKDAYS[it.toInt()] }) { onChange(c.copy(day = it.toInt())) }
                Field("Hour", c.hour) { onChange(c.copy(hour = it)) }
                Field("Minute", c.minute) { onChange(c.copy(minute = it)) }
            }
            // an event has no time to set
            is Cadence.Mail, Cadence.Hook -> {}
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

/**
 * What mail a run of [project] on [host] gets: each granted connection and
 * its scopes, and a warning for one kept on another machine, which a run
 * here does not get.
 */
@Composable
fun ConnectionsNote(connections: List<io.nisfeb.reins.reins.Connection>, project: String, host: String) {
    val granted = io.nisfeb.reins.reins.grantsFor(connections, project)
    if (granted.isEmpty()) return
    Column(Modifier.padding(vertical = 4.dp)) {
        granted.forEach { (c, sc) ->
            val here = host.isBlank() || c.host == host
            Text(
                if (here) "Uses ${c.name}: ${io.nisfeb.reins.reins.scopesLabel(sc)}"
                else "${c.name} is kept on ${shortShip(c.host)}, so a run on ${shortShip(host)} won't get it",
                style = MaterialTheme.typography.labelSmall,
                color = if (here) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
        }
    }
}
