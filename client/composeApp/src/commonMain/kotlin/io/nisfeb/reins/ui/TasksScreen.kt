package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MODELS
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.drSeconds
import io.nisfeb.reins.reins.nextRunAt
import io.nisfeb.reins.reins.nextTickAt
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** A task's status as a terminal glyph: open ○, done ✓, cancelled ✗. */
fun taskGlyph(status: String): String = when (status) {
    "open" -> "○"
    "done" -> "✓"
    "cancelled" -> "✗"
    else -> "?"
}

/**
 * A task's run times in a line: "last run 12 min ago · next run in 18 min". Never
 * run reads "never run"; an open task without a schedule "not scheduled";
 * a finished one shows only its last run.
 */
fun taskTimes(now: Long, lastRun: Long?, nextRun: Long?, open: Boolean): String {
    // a run a little ahead of this device's clock (the ship's runs fast) just happened
    val last = lastRun?.let { "last run ${relativeTime(now, minOf(it, now))}" } ?: "never run"
    if (!open) return last
    val next = when {
        nextRun == null -> "not scheduled"
        nextRun <= now + 30 -> "due now"
        else -> "next run ${relativeTime(now, nextRun)}"
    }
    return "$last · $next"
}

/**
 * The same run times as clock times, for the long press or hover: "last
 * run 2027-01-15 08:00 · next run …"; null when there is no time to show.
 */
fun taskClockTimes(lastRun: Long?, nextRun: Long?, open: Boolean): String? {
    val parts = listOfNotNull(
        lastRun?.let { "last run ${clockTime(it)}" },
        nextRun?.takeIf { open }?.let { "next run ${clockTime(it)}" },
    )
    return parts.joinToString(" · ").ifEmpty { null }
}

/**
 * The cluster task board, styled like the session screen's terminal (in the
 * brand's amber on navy): monospace, dense rows led by a status glyph,
 * machines by their short names. Stateless like the other screens: it takes
 * the task map plus the device/inventory data the add-form pickers need, and
 * a bag of callbacks bound to the store actions.
 *
 * The list is grouped by [Task.project]; each row shows the glyph and item,
 * the assignee as `device · agent · model`, then mark-done / cancel (for
 * `open` tasks only) and delete. The add form composes an [Assignee] from the
 * device/agent/model pickers and calls [onAdd]. A compact task-host control
 * designates the host and dispatch tick.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    tasks: Map<String, Task>,
    devices: List<Device>,
    inventoryByShip: Map<String, List<AgentDesc>>,
    taskHost: TaskHost?,
    tasksError: String?,
    ourPatp: String,
    onAdd: (project: String, item: String, assignee: Assignee, cwd: String) -> Unit,
    onMarkDone: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    onSetTaskHost: (String?) -> Unit,
    onSetTick: (String?) -> Unit,
    /** Opens the feature requests; null hides the action. */
    onOpenRequests: (() -> Unit)? = null,
    onBack: () -> Unit,
    /** Projects and their checkouts per machine, for the project picker and the working directory. */
    dispatch: Dispatch? = null,
    /** When each project was last started here, unix seconds, for recency order. */
    lastUsed: Map<String, Long> = emptyMap(),
    /** The sessions this ship knows, for each task's bound session chip. */
    sessions: Map<Sid, SessionSummary> = emptyMap(),
    /** Open a task's bound session on its host. */
    onOpenSession: (Sid, String) -> Unit = { _, _ -> },
    /** Run an open task now. */
    onRunNow: (String) -> Unit = {},
    /** Move the run times on every half minute (the app); off by default so tests stay idle. */
    liveClock: Boolean = false,
    /** Now, in unix seconds; a test fixes it. */
    clock: () -> Long = { System.currentTimeMillis() / 1000 },
) = TerminalTheme {
    val deviceOptions = listOf(ourPatp) + devices.map { it.ship }
    // the clock the run times count from, moving on its own
    var now by remember { mutableStateOf(clock()) }
    LaunchedEffect(liveClock) {
        while (liveClock) { kotlinx.coroutines.delay(30_000); now = clock() }
    }
    val tickSecs = drSeconds(taskHost?.tick)
    val nextTick = nextTickAt(taskHost?.nextTick, tickSecs, now)
    val open = tasks.values.count { it.status == "open" }

    Scaffold(
        containerColor = TermBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        OneLine("Tasks", style = MaterialTheme.typography.titleMedium)
                        OneLine("$open open · ${tasks.size} total", style = MaterialTheme.typography.labelSmall, color = TermDim)
                    }
                },
                navigationIcon = { BackIcon(onClick = onBack) },
                // feature requests: written now, started later, queued per app
                actions = { onOpenRequests?.let { TextButton(onClick = it) { Text("Requests") } } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = TermBg),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).imeAbove(padding).background(TermBg),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item {
                if (tasksError != null) {
                    Text(
                        "! $tasksError — reconnecting…",
                        style = MaterialTheme.typography.bodySmall,
                        color = TermRemove,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                }
                TaskHostControl(
                    taskHost = taskHost,
                    nextTickIn = nextTick?.let { if (it <= now + 30) "now" else relativeAge(it, now) },
                    deviceOptions = deviceOptions,
                    onSetTaskHost = onSetTaskHost,
                    onSetTick = onSetTick,
                )
                Rule()
                AddTaskForm(
                    deviceOptions = deviceOptions,
                    inventoryByShip = inventoryByShip,
                    dispatch = dispatch,
                    lastUsed = lastUsed,
                    onAdd = onAdd,
                )
                Rule()
            }

            if (tasks.isEmpty()) {
                item { Text("· no tasks yet", color = TermDim, style = MaterialTheme.typography.bodySmall) }
            } else {
                val byProject = tasks.values.sortedBy { it.item }.groupBy { it.project }
                byProject.toSortedMap().forEach { (project, rows) ->
                    item(key = "hdr-$project") {
                        Text(
                            project.ifBlank { "(no project)" },
                            color = TermAccent,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                        )
                    }
                    rows.forEach { task ->
                        item(key = task.id) {
                            TaskRow(
                                task = task,
                                times = taskTimes(now, task.lastRun,
                                    nextRunAt(task.lastRun, tickSecs, nextTick), task.status == "open"),
                                clockTimes = taskClockTimes(task.lastRun,
                                    nextRunAt(task.lastRun, tickSecs, nextTick), task.status == "open"),
                                session = task.session?.let { sessions[it] },
                                onOpenSession = { task.session?.let { onOpenSession(it, task.assignee.device) } },
                                resultWhen = task.result?.let { relativeTime(now, minOf(it.at, now)) },
                                onOpenResult = { task.result?.session?.let { onOpenSession(it, task.assignee.device) } },
                                onRunNow = { onRunNow(task.id) },
                                onMarkDone = { onMarkDone(task.id) },
                                onCancel = { onCancel(task.id) },
                                onDelete = { onDelete(task.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Rule() {
    HorizontalDivider(color = TermLine, modifier = Modifier.padding(vertical = 6.dp))
}

/** A small text action in the terminal style. */
@Composable
private fun Act(label: String, color: androidx.compose.ui.graphics.Color = TermAccent, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        modifier = Modifier.heightIn(min = 28.dp),
    ) { Text(label, color = color, style = MaterialTheme.typography.labelMedium) }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun TaskRow(
    task: Task,
    times: String,
    /** The run times as clock times: shown on a long press, or on hover on desktop; null shows none. */
    clockTimes: String?,
    session: SessionSummary?,
    onOpenSession: () -> Unit,
    /** When its result came, as "12 min ago"; null without one. */
    resultWhen: String?,
    onOpenResult: () -> Unit,
    onRunNow: () -> Unit,
    onMarkDone: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val a = task.assignee
    val live = task.status == "open"
    val glyphColor = when (task.status) {
        "open" -> TermAccent
        "done" -> TermAdd
        else -> TermDim
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(taskGlyph(task.status), color = glyphColor, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(8.dp))
            Text(
                task.item,
                color = if (live) TermBright else TermDim,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TaskActions(live, onRunNow, onMarkDone, onCancel, onDelete)
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 18.dp)) {
            OneLine(
                "${shortShip(a.device)} · ${a.agent} · ${a.model}",
                style = MaterialTheme.typography.labelSmall,
                color = TermDim,
                modifier = Modifier.weight(1f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 18.dp)) {
            // the clock times on a long press (touch) or hover (desktop), when there are any
            if (clockTimes == null) {
                OneLine(times, style = MaterialTheme.typography.labelSmall, color = TermDim, modifier = Modifier.weight(1f))
            } else androidx.compose.material3.TooltipBox(
                positionProvider = androidx.compose.material3.TooltipDefaults.rememberPlainTooltipPositionProvider(),
                tooltip = { PlainTooltip { Text(clockTimes) } },
                state = androidx.compose.material3.rememberTooltipState(),
                modifier = Modifier.weight(1f),
            ) {
                OneLine(times, style = MaterialTheme.typography.labelSmall, color = TermDim)
            }
            // the bound session, when there is one: its status; a tap opens it
            if (task.session != null) {
                TextButton(
                    onClick = onOpenSession,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 28.dp).semantics { contentDescription = "Open session" },
                ) {
                    Text("● ${session?.status ?: "session"}",
                        color = if (session?.status == "running") TermAccent else TermDim,
                        style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        task.result?.let { r -> TaskResultBlock(r, resultWhen.orEmpty(), onOpenResult) }
    }
}

/** How a task's session last ended: its outcome and when, its last words, and a way to its session. */
@Composable
private fun TaskResultBlock(r: io.nisfeb.reins.reins.TaskResult, ago: String, onOpen: () -> Unit) {
    Column(modifier = Modifier.padding(start = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OneLine(
                "${if (r.status == "done") "✓" else "✗"} ${r.status} · $ago",
                style = MaterialTheme.typography.labelSmall,
                color = if (r.status == "done") TermAdd else TermRemove,
                modifier = Modifier.weight(1f),
            )
            if (r.session != null) {
                TextButton(
                    onClick = onOpen,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 28.dp).semantics { contentDescription = "Open the result's session" },
                ) { Text("open session", color = TermAccent, style = MaterialTheme.typography.labelMedium) }
            }
        }
        taskResultText(r.text).takeIf { it.isNotEmpty() }?.let {
            Text(it, color = TermDim, style = MaterialTheme.typography.bodySmall,
                maxLines = RESULT_LINES, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** A task's "⋯": Run now, Mark done and Cancel while it is open; Delete always. */
@Composable
private fun TaskActions(open: Boolean, onRunNow: () -> Unit, onMarkDone: () -> Unit, onCancel: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconTooltip("Task actions") {
            TextButton(
                onClick = { menu = true },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 28.dp).semantics { contentDescription = "Task actions" },
            ) { Text("⋯", color = TermDim) }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (open) {
                DropdownMenuItem(text = { Text("Run now") }, onClick = { menu = false; onRunNow() })
                DropdownMenuItem(text = { Text("Mark done") }, onClick = { menu = false; onMarkDone() })
                DropdownMenuItem(text = { Text("Cancel") }, onClick = { menu = false; onCancel() })
            }
            DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
        }
    }
}

@Composable
private fun AddTaskForm(
    deviceOptions: List<String>,
    inventoryByShip: Map<String, List<AgentDesc>>,
    dispatch: Dispatch?,
    lastUsed: Map<String, Long>,
    onAdd: (project: String, item: String, assignee: Assignee, cwd: String) -> Unit,
) {
    var project by remember { mutableStateOf("") }
    var item by remember { mutableStateOf("") }
    var device by remember { mutableStateOf(deviceOptions.firstOrNull() ?: "") }
    var agent by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("default") }
    var override by remember { mutableStateOf("") }
    var advanced by remember { mutableStateOf(false) }

    val agentOptions = inventoryByShip[device]?.map { it.id } ?: emptyList()
    // Claude Code once the machine's agents are known, unless one was picked
    LaunchedEffect(device, agentOptions) { if (agent !in agentOptions) agent = suggestAgent(agentOptions) }
    val known = projectCheckedOut(project, device, dispatch)

    Column(modifier = Modifier.fillMaxWidth()) {
        Text("› new task", color = TermAccent, style = MaterialTheme.typography.bodyMedium)
        SearchPicker(
            "project", project, { q -> projectOptions(dispatch, lastUsed, q) }, { project = it },
            Modifier.fillMaxWidth(),
            onPick = { p ->
                project = p
                suggestDevice(p, dispatch, deviceOptions)?.let { device = it }
            },
        )
        Field(item, { item = it }, "item", Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Picker(
                label = "machine",
                selected = device,
                options = deviceOptions,
                modifier = Modifier.weight(1f),
                onSelected = { device = it },
            )
            Picker(
                label = "agent",
                selected = agent,
                options = agentOptions,
                modifier = Modifier.weight(1f),
                onSelected = { agent = it },
            )
        }
        SearchPicker("model", model, ::modelOptions, { model = it }, Modifier.fillMaxWidth(), maxShown = MODELS.size)
        // the working directory comes from the project's checkout; a project
        // dispatch does not know on this machine may set one here
        if (!known) {
            TextButton(onClick = { advanced = !advanced }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(if (advanced) "Advanced ▾" else "Advanced ▸", color = TermDim, style = MaterialTheme.typography.labelMedium)
            }
            if (advanced) Field(override, { override = it }, "working directory (default /tmp)", Modifier.fillMaxWidth())
        }
        OutlinedButton(
            onClick = {
                onAdd(project.trim(), item.trim(), Assignee(device.trim(), agent.trim(), modelWire(model)),
                    taskCwd(project.trim(), device, dispatch, override))
                project = ""; item = ""; model = "default"; override = ""; advanced = false
            },
            enabled = project.isNotBlank() && item.isNotBlank() && device.isNotBlank() && agent.isNotBlank(),
            modifier = Modifier.padding(top = 6.dp),
        ) { Text("Add task") }
    }
}

/** A dense single-line text field. */
@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall,
        modifier = modifier.padding(top = 4.dp),
    )
}

@Composable
private fun TaskHostControl(
    taskHost: TaskHost?,
    nextTickIn: String?,
    deviceOptions: List<String>,
    onSetTaskHost: (String?) -> Unit,
    onSetTick: (String?) -> Unit,
) {
    // The field shows the ship's tick until the user starts typing; the draft
    // then wins until submitted. This both tracks late-arriving/re-seeded ship
    // state (a keyless remember stayed blank on first load forever) and never
    // wipes in-progress typing when a feed update lands mid-edit (a
    // remember(taskHost?.tick) key reset the field on every seed).
    var draft by remember { mutableStateOf<String?>(null) }
    val tick = draft ?: (taskHost?.tick ?: "")
    val host = taskHost?.host
    val armed = !taskHost?.tick.isNullOrBlank()

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            "host ${host?.let { shortShip(it) } ?: "none"} · ${if (armed) "armed" else "disarmed"}" +
                (taskHost?.tick?.takeIf { it.isNotBlank() }?.let { " · tick $it" } ?: "") +
                (nextTickIn?.takeIf { armed }?.let { if (it == "now") " · next tick now" else " · next tick in $it" } ?: ""),
            color = if (armed) TermAccent else TermDim,
            style = MaterialTheme.typography.bodySmall,
        )
        // what the ship says went wrong designating the host or moving tasks
        (taskHost?.problems.orEmpty() + taskHost?.unmoved.orEmpty().map { "not moved: $it" }).forEach {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Picker(
                label = "host",
                selected = host ?: "none",
                options = listOf("none") + deviceOptions,
                modifier = Modifier.weight(1f),
                onSelected = { onSetTaskHost(if (it == "none") null else it) },
            )
            Field(tick, { draft = it }, "tick (@dr, e.g. ~m30)", Modifier.weight(1f))
            OutlinedButton(
                onClick = {
                    onSetTick(tick.trim().ifBlank { null })
                    draft = null // submitted: fall back to tracking the ship value
                },
                modifier = Modifier.padding(top = 10.dp),
            ) { Text("Set tick") }
        }
    }
}

/** A minimal labelled dropdown picker over [options]; mirrors the form idiom. */
@Composable
private fun Picker(
    label: String,
    selected: String,
    options: List<String>,
    modifier: Modifier = Modifier,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TermDim)
        OutlinedButton(
            onClick = { expanded = true },
            enabled = options.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OneLine(shortShip(selected).ifBlank { "—" }, modifier = Modifier.weight(1f))
            Text("▾")
        }
        Box {
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { opt ->
                    DropdownMenuItem(
                        text = { OneLine(shortShip(opt)) },
                        onClick = { expanded = false; onSelected(opt) },
                    )
                }
            }
        }
    }
}
