package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.Cadence
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MODELS
import io.nisfeb.reins.reins.PERMISSION_MODES
import io.nisfeb.reins.reins.RunOutcome
import io.nisfeb.reins.reins.Schedule
import io.nisfeb.reins.reins.ScheduleDraft
import io.nisfeb.reins.reins.ScheduleRun
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.cadenceLabel
import io.nisfeb.reins.reins.draftOf
import io.nisfeb.reins.reins.event
import io.nisfeb.reins.reins.hookUrl
import io.nisfeb.reins.reins.localOffsetMinutes
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.reins.offsetLabel
import io.nisfeb.reins.reins.runLabel
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.ui.theme.toneColor
import io.nisfeb.reins.ui.theme.toneFill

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
    /** Unix seconds now, for "Today, 07:00". */
    now: Long,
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
    /** A new schedule the form opens with (a session's, to repeat it). */
    initial: ScheduleDraft? = null,
) {
    var editing by remember { mutableStateOf(initial) }
    var removing by remember { mutableStateOf<Schedule?>(null) }
    // the one row showing its prompt and its runs
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(topBar = {
        ReinsTopBar(title = { PageTitle("Schedules") }, navigationIcon = { BackIcon(onBack) }, actions = {
            if (schedules != null && dispatch != null) NewButton("New schedule") { editing = ScheduleDraft() }
        })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp).wrapContentWidth(Alignment.Start).widthIn(max = 860.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (schedules == null) return@Column Panel {
                Text("This ship's desk has no schedules yet. Update it (protocol 13) to use them.")
            }
            Panel(padding = false) {
                if (schedules.isEmpty()) Text("No schedules yet.", Modifier.padding(14.dp))
                schedules.forEachIndexed { i, s ->
                    key(s.id) {
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        ScheduleRow(
                            s, now, open = opened == s.id, onOpen = { opened = if (opened == s.id) null else s.id },
                            onToggle = { onToggle(s, it) }, onRunNow = { onRunNow(s) },
                            onEdit = { editing = draftOf(s) }, onRemove = { removing = s },
                            onQuiet = { onQuiet(s, it) }, onOpenRun = onOpenRun?.let { f -> { r: ScheduleRun -> f(s, r) } },
                            connName = { id -> connections.firstOrNull { it.id == id }?.name },
                            hookUrl = hookUrl(hookBase, s.hook), onRotateHook = { onRotateHook(s) },
                        )
                    }
                }
            }
            Text("Each run starts a fresh session. Times are your own time zone.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    editing?.takeIf { schedules != null }?.let { d ->
        ScheduleForm(d, dispatch, connections, onCancel = { editing = null }, onSave = { onSave(it); editing = null })
    }
    removing?.let { s ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Delete \"${scheduleTitle(s)}\"?") },
            text = { Text("It stops running. Sessions it already started stay.") },
            confirmButton = { TextButton(onClick = { onRemove(s); removing = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** What a schedule is called: its name, or its project when it has none. */
private fun scheduleTitle(s: Schedule): String = s.name.ifBlank { draftOf(s).project }

/**
 * One schedule: when and where it runs, how the last run went, and its
 * switch and menu. Pressed, it opens to what it asks and its last runs.
 */
@Composable
private fun ScheduleRow(
    s: Schedule, now: Long, open: Boolean, onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit, onRunNow: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit,
    onQuiet: (Boolean) -> Unit, onOpenRun: ((ScheduleRun) -> Unit)?,
    connName: (String) -> String?, hookUrl: String?, onRotateHook: () -> Unit,
) {
    val title = scheduleTitle(s)
    val colors = MaterialTheme.colorScheme
    val hook = s.cadence == Cadence.Hook
    var rotating by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Open", onClick = onOpen)
            .semantics { stateDescription = if (open) "Open" else "Closed" }
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val zone = if (s.cadence.event || s.offsetMinutes == localOffsetMinutes()) "" else " (${offsetLabel(s.offsetMinutes)})"
            Text("${cadenceLabel(s.cadence, connName)}$zone on ${shortShip(s.target.host)}",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            val (last, failed) = lastWords(s, now)
            Text(
                buildAnnotatedString {
                    append(when {
                        !s.enabled -> "Off. "
                        s.cadence.event -> ""
                        else -> "Next: ${dayTime(now, s.next)}. "
                    })
                    if (failed) withStyle(SpanStyle(color = toneColor(StatusTone.Error))) { append(last) } else append(last)
                },
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(checked = s.enabled, onCheckedChange = onToggle,
            modifier = Modifier.padding(start = 10.dp).semantics { contentDescription = if (s.enabled) "Turn off $title" else "Turn on $title" })
        ScheduleMenu(s, hookUrl, onRunNow, onEdit, onRemove, onQuiet, onRotate = { rotating = true })
    }
    if (open) Column(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Heading("What it asks")
        Text(s.target.prompt, maxLines = 12, overflow = TextOverflow.Ellipsis)
        val opts = draftOf(s)
        Text(listOfNotNull(opts.project.ifBlank { null }, opts.account?.let { LocalAccountLabel.current(s.target.host, it) }, modelLabel(opts.model)).joinToString(", ") +
            if (opts.fallbacks.isEmpty()) "" else ". At its limit: " + opts.fallbacks.map { LocalAccountLabel.current(s.target.host, it) }.joinToString(", then "),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (hook) {
            Heading("Web address")
            if (hookUrl == null) Text("It appears once the ship has made it.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            else {
                Text(hookUrl, style = MaterialTheme.typography.bodySmall)
                Text("POST to it to run the schedule. Its body reaches the session as untrusted input. Anyone with the address can run it.",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        if (s.runs.isNotEmpty()) {
            Heading("Last runs")
            s.runs.forEach { r -> RunRow(r, now, onOpenRun?.takeIf { r.outcome != RunOutcome.Skipped }) }
        }
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onRunNow, enabled = !s.running) { Text(if (s.running) "Running" else "Run now") }
            TextButton(onEdit) { Text("Edit") }
        }
    }
    if (rotating) AlertDialog(
        onDismissRequest = { rotating = false },
        title = { Text("New web address?") },
        text = { Text("The old address stops working at once. Anything that calls it needs the new one.") },
        confirmButton = { TextButton(onClick = { onRotateHook(); rotating = false }) { Text("Make a new one") } },
        dismissButton = { TextButton(onClick = { rotating = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium,
    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun ScheduleMenu(
    s: Schedule, hookUrl: String?, onRunNow: () -> Unit, onEdit: () -> Unit, onRemove: () -> Unit,
    onQuiet: (Boolean) -> Unit, onRotate: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val clip = LocalClipboardManager.current
    fun pick(act: () -> Unit) { open = false; act() }
    Box {
        BarIcon(MoreHorizGlyph, "Options for ${scheduleTitle(s)}") { open = true }
        DropdownMenu(open, { open = false }) {
            MenuRow("Run now") { pick(onRunNow) }
            MenuRow("Edit") { pick(onEdit) }
            PickRow("Tell me only if there is news", s.quiet) { pick { onQuiet(!s.quiet) } }
            if (s.cadence == Cadence.Hook) {
                if (hookUrl != null) MenuRow("Copy web address") { pick { clip.setText(AnnotatedString(hookUrl)) } }
                MenuRow("New web address…") { pick(onRotate) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            MenuRow("Delete…", error = true) { pick(onRemove) }
        }
    }
}

/** One past run: when, what it said, and the session it left. */
@Composable
private fun RunRow(r: ScheduleRun, now: Long, onOpen: ((ScheduleRun) -> Unit)?) {
    val word = when (r.outcome) {
        RunOutcome.Reported -> r.text
        RunOutcome.Quiet -> runLabel(r.outcome)
        else -> listOf(runLabel(r.outcome), r.text).filter { it.isNotBlank() }.joinToString(": ")
    }
    val tone = when (r.outcome) {
        RunOutcome.Failed -> StatusTone.Error
        RunOutcome.Skipped -> StatusTone.Quiet
        else -> StatusTone.Working
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(8.dp).background(toneFill(tone), CircleShape))
        Column(Modifier.weight(1f)) {
            Text(dayTime(now, r.at), style = MaterialTheme.typography.bodyMedium)
            if (word.isNotBlank()) Text(word, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                color = if (r.outcome == RunOutcome.Failed) toneColor(StatusTone.Error) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onOpen != null) TextButton({ onOpen(r) }, Modifier.semantics { contentDescription = "Open session of ${dayTime(now, r.at)}" }) { Text("Open session") }
    }
}

/** How the last run went, and whether that is a failure: "Ran today, nothing to report", "Failed Monday: no network". */
internal fun lastWords(s: Schedule, now: Long): Pair<String, Boolean> {
    val r = s.runs.firstOrNull()
    // a desk before protocol 18 sends no runs, only its last start and how that went
    val at = r?.at ?: s.last?.at
    val failed = if (r != null) r.outcome == RunOutcome.Failed else s.last != null && s.last.result != "started"
    val said = (r?.text ?: s.last?.result).orEmpty().trim().lineSequence().first()
    return when {
        s.running -> "Running now" to false
        at == null -> "Has not run yet" to false
        failed -> ((if (s.streak > 1) "Failed ${s.streak} times in a row" else "Failed ${dayWord(now, at)}") + if (said.isBlank()) "" else ": $said") to true
        r?.outcome == RunOutcome.Skipped -> "Skipped ${dayWord(now, at)}" to false
        !s.enabled -> "Last ran ${dayWord(now, at)}" to false
        r == null -> "Ran ${dayWord(now, at)}" to false
        r.outcome == RunOutcome.Quiet -> "Ran ${dayWord(now, at)}, nothing to report" to false
        else -> "Ran ${dayWord(now, at)}, reported" to false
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
                val nameOf = { a: String -> d.host.ifBlank { null }?.let { labelOf(it, a) } ?: a }
                if (accounts.isNotEmpty()) Choice("Account", d.account?.let(nameOf) ?: "Default",
                    accounts, show = nameOf) { d = d.copy(account = it, fallbacks = d.fallbacks - it) }
                // one saved before and gone from the ranking since can still be taken off
                val others = (accounts + d.fallbacks).distinct() - setOfNotNull(d.account)
                if (others.isNotEmpty()) {
                    FieldHeader("When that account is at its limit, use")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        others.forEach { a ->
                            val at = d.fallbacks.indexOf(a)
                            ChoiceChip(selected = at >= 0, onClick = { d = d.copy(fallbacks = if (at >= 0) d.fallbacks - a else d.fallbacks + a) },
                                label = { Text(if (at >= 0 && d.fallbacks.size > 1) "${at + 1}. ${nameOf(a)}" else nameOf(a)) })
                        }
                    }
                }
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
