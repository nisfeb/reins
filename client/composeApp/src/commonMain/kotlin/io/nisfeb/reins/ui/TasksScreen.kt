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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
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
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.shortShip

/** A task's status as a terminal glyph: open ○, done ✓, cancelled ✗. */
fun taskGlyph(status: String): String = when (status) {
    "open" -> "○"
    "done" -> "✓"
    "cancelled" -> "✗"
    else -> "?"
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
    onBack: () -> Unit,
) = TerminalTheme(bg = BrandNavy, panel = BrandPanel, accent = BrandAmber) {
    val deviceOptions = listOf(ourPatp) + devices.map { it.ship }
    val open = tasks.values.count { it.status == "open" }

    Scaffold(
        containerColor = BrandNavy,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        OneLine("Tasks", style = MaterialTheme.typography.titleMedium)
                        OneLine("$open open · ${tasks.size} total", style = MaterialTheme.typography.labelSmall, color = TermDim)
                    }
                },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = BrandNavy),
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).imeAbove(padding).background(BrandNavy),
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
                    deviceOptions = deviceOptions,
                    onSetTaskHost = onSetTaskHost,
                    onSetTick = onSetTick,
                )
                Rule()
                AddTaskForm(
                    deviceOptions = deviceOptions,
                    inventoryByShip = inventoryByShip,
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
                            color = BrandAmber,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                        )
                    }
                    rows.forEach { task ->
                        item(key = task.id) {
                            TaskRow(
                                task = task,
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
private fun Act(label: String, color: androidx.compose.ui.graphics.Color = BrandAmber, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        modifier = Modifier.heightIn(min = 28.dp),
    ) { Text(label, color = color, style = MaterialTheme.typography.labelMedium) }
}

@Composable
private fun TaskRow(
    task: Task,
    onMarkDone: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val a = task.assignee
    val live = task.status == "open"
    val glyphColor = when (task.status) {
        "open" -> BrandAmber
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
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 18.dp)) {
            OneLine(
                "${shortShip(a.device)} · ${a.agent} · ${a.model}",
                style = MaterialTheme.typography.labelSmall,
                color = TermDim,
                modifier = Modifier.weight(1f),
            )
            if (live) {
                Act("Mark done", onClick = onMarkDone)
                Act("Cancel", onClick = onCancel)
            }
            Act("Delete", color = TermDim, onClick = onDelete)
        }
    }
}

@Composable
private fun AddTaskForm(
    deviceOptions: List<String>,
    inventoryByShip: Map<String, List<AgentDesc>>,
    onAdd: (project: String, item: String, assignee: Assignee, cwd: String) -> Unit,
) {
    var project by remember { mutableStateOf("") }
    var item by remember { mutableStateOf("") }
    var device by remember { mutableStateOf(deviceOptions.firstOrNull() ?: "") }
    var agent by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var cwd by remember { mutableStateOf("/tmp") }

    val agentOptions = inventoryByShip[device]?.map { it.id } ?: emptyList()

    Column(modifier = Modifier.fillMaxWidth()) {
        Text("› new task", color = BrandAmber, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Field(project, { project = it }, "project", Modifier.weight(1f))
            Field(cwd, { cwd = it }, "working directory", Modifier.weight(1f))
        }
        Field(item, { item = it }, "item", Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Picker(
                label = "device",
                selected = device,
                options = deviceOptions,
                modifier = Modifier.weight(1f),
                onSelected = {
                    device = it
                    agent = ""
                },
            )
            Picker(
                label = "agent",
                selected = agent,
                options = agentOptions,
                modifier = Modifier.weight(1f),
                onSelected = { agent = it },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Field(model, { model = it }, "model", Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                onClick = {
                    onAdd(
                        project.trim(),
                        item.trim(),
                        Assignee(device.trim(), agent.trim(), model.trim()),
                        cwd.ifBlank { "/tmp" },
                    )
                    project = ""; item = ""; agent = ""; model = ""; cwd = "/tmp"
                },
                enabled = item.isNotBlank() && device.isNotBlank() && agent.isNotBlank(),
                modifier = Modifier.padding(top = 6.dp),
            ) { Text("Add task") }
        }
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
                (taskHost?.tick?.takeIf { it.isNotBlank() }?.let { " · tick $it" } ?: ""),
            color = if (armed) BrandAmber else TermDim,
            style = MaterialTheme.typography.bodySmall,
        )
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
