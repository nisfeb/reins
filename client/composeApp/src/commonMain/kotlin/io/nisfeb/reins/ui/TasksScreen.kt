package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost

/**
 * The cluster task board. Stateless like the other screens: it takes the task
 * map plus the device/inventory data the add-form pickers need, and a bag of
 * callbacks bound to the store actions.
 *
 * The list is grouped by [Task.project]; each row shows the item, the assignee
 * as `device · agent · model`, and the status, with mark-done / cancel (for
 * `open` tasks only) and delete controls. The add form composes an [Assignee]
 * from the device/agent/model pickers and calls [onAdd]. A compact task-host
 * control lets the operator designate the host and dispatch tick.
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
) {
    val deviceOptions = listOf(ourPatp) + devices.map { it.ship }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tasks") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding).imeAbove(padding)) {
            item {
                if (tasksError != null) {
                    Text(
                        "⚠ $tasksError — reconnecting…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                TaskHostControl(
                    taskHost = taskHost,
                    deviceOptions = deviceOptions,
                    onSetTaskHost = onSetTaskHost,
                    onSetTick = onSetTick,
                )
                HorizontalDivider()
                AddTaskForm(
                    deviceOptions = deviceOptions,
                    inventoryByShip = inventoryByShip,
                    onAdd = onAdd,
                )
                HorizontalDivider()
            }

            if (tasks.isEmpty()) {
                item {
                    Text(
                        "No tasks yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                val byProject = tasks.values.sortedBy { it.item }.groupBy { it.project }
                byProject.toSortedMap().forEach { (project, rows) ->
                    item(key = "hdr-$project") {
                        Text(
                            project.ifBlank { "(no project)" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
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
private fun TaskRow(
    task: Task,
    onMarkDone: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val a = task.assignee
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(task.item, fontWeight = FontWeight.SemiBold)
            OneLine(
                "${io.nisfeb.reins.reins.shortShip(a.device)} · ${a.agent} · ${a.model}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text("status: ${task.status}", style = MaterialTheme.typography.labelSmall)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (task.status == "open") {
                    TextButton(onClick = onMarkDone) { Text("Mark done") }
                    TextButton(onClick = onCancel) { Text("Cancel") }
                }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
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

    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text("New task", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            project, { project = it }, label = { Text("project") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        OutlinedTextField(
            item, { item = it }, label = { Text("item") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Picker(
            label = "device",
            selected = device,
            options = deviceOptions,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            onSelected = {
                device = it
                agent = ""
            },
        )
        Picker(
            label = "agent",
            selected = agent,
            options = agentOptions,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            onSelected = { agent = it },
        )
        OutlinedTextField(
            model, { model = it }, label = { Text("model") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        OutlinedTextField(
            cwd, { cwd = it }, label = { Text("working directory") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Button(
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
            modifier = Modifier.padding(top = 8.dp),
        ) { Text("Add task") }
    }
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

    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text("Task host", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(
            "current: ${host?.let { io.nisfeb.reins.reins.shortShip(it) } ?: "none"} · ${if (armed) "armed" else "disarmed"}",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )
        Picker(
            label = "host",
            selected = host ?: "none",
            options = listOf("none") + deviceOptions,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            onSelected = { onSetTaskHost(if (it == "none") null else it) },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                tick, { draft = it },
                label = { Text("tick (@dr, e.g. ~m30 or ~h1)") }, singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    onSetTick(tick.trim().ifBlank { null })
                    draft = null // submitted: fall back to tracking the ship value
                },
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
        Text(label, style = MaterialTheme.typography.labelSmall)
        OutlinedButton(
            onClick = { expanded = true },
            enabled = options.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OneLine(io.nisfeb.reins.reins.shortShip(selected).ifBlank { "—" }, modifier = Modifier.weight(1f))
            Text("▾")
        }
        Box {
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { opt ->
                    DropdownMenuItem(
                        text = { OneLine(io.nisfeb.reins.reins.shortShip(opt)) },
                        onClick = { expanded = false; onSelected(opt) },
                    )
                }
            }
        }
    }
}
