package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.DEFAULT_PERMISSION_MODE
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MODELS
import io.nisfeb.reins.reins.PERMISSION_MODES
import io.nisfeb.reins.reins.SheetDefaults
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.WorkstreamSheet
import io.nisfeb.reins.reins.drSeconds
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.sheetPagePreview
import io.nisfeb.reins.reins.shortShip

/**
 * The window for a new task, or for [editing] one that has not started.
 * [like] fills in the project, machine and agent of the task it follows.
 * [drafts]: whether it can be kept as a draft.
 */
@Composable
internal fun TaskFormWindow(
    deviceOptions: List<String>,
    heldNotes: List<String>,
    inventoryByShip: Map<String, List<AgentDesc>>,
    dispatch: Dispatch?,
    lastUsed: Map<String, Long>,
    editing: Task?,
    like: Task? = null,
    drafts: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (project: String, title: String, item: String, assignee: Assignee, cwd: String, ready: Boolean) -> Unit,
) {
    val from = editing ?: like
    var title by remember { mutableStateOf(editing?.meta?.title.orEmpty()) }
    var project by remember { mutableStateOf(from?.project.orEmpty()) }
    var item by remember { mutableStateOf(editing?.item.orEmpty()) }
    var device by remember { mutableStateOf(from?.assignee?.device?.takeIf { it in deviceOptions } ?: deviceOptions.firstOrNull().orEmpty()) }
    LaunchedEffect(deviceOptions) { if (device !in deviceOptions) device = deviceOptions.firstOrNull() ?: "" }
    var agent by remember { mutableStateOf(from?.assignee?.agent.orEmpty()) }
    var model by remember { mutableStateOf(from?.assignee?.model?.ifBlank { "default" } ?: "default") }
    var override by remember { mutableStateOf(from?.cwd?.takeIf { it != "/tmp" }.orEmpty()) }

    val agentOptions = inventoryByShip[device]?.map { it.id } ?: emptyList()
    LaunchedEffect(device, agentOptions) { if (agent !in agentOptions) agent = suggestAgent(agentOptions) }
    val whole = item.isNotBlank() && device.isNotBlank() && agent.isNotBlank()
    fun submit(ready: Boolean) = onSubmit(project.trim(), title.trim(), item.trim(), Assignee(device.trim(), agent.trim(), modelWire(model)),
        taskCwd(project.trim(), device, dispatch, override), ready)
    FormWindow(
        if (editing == null) "New task" else "Edit task", onDismiss,
        buttons = {
            if (editing != null) Button({ submit(true) }, enabled = whole) { Text("Save") }
            else {
                if (drafts) OutlinedButton({ submit(false) }, enabled = whole) { Text("Save as draft") }
                Button({ submit(true) }, enabled = whole) { Text("Add to queue") }
            }
        },
    ) {
        OutlinedTextField(item, { item = it }, Modifier.fillMaxWidth(), label = { Text("What should it do?") }, minLines = 3, maxLines = 8,
            textStyle = MaterialTheme.typography.bodyMedium)
        SearchPicker(
            "Project", project, { q -> projectOptions(dispatch, lastUsed, q) }, { project = it },
            Modifier.fillMaxWidth(),
            onPick = { p ->
                project = p
                suggestDevice(p, dispatch, deviceOptions)?.let { device = it }
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Picker("Machine", device, deviceOptions, Modifier.weight(1f)) { device = it }
            Picker("Agent", agent, agentOptions, Modifier.weight(1f)) { agent = it }
        }
        if (heldNotes.isNotEmpty()) Text(
            "Not offered: ${heldNotes.joinToString(", ")}", Modifier.testTag("heldMachines"),
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
        SearchPicker("Model", model, ::modelOptions, { model = it }, Modifier.fillMaxWidth(), maxShown = MODELS.size)
        Field(title, { title = it }, "Title (optional)", Modifier.fillMaxWidth())
        // a project this machine has a checkout of brings its own folder
        if (project.isNotBlank() && !projectCheckedOut(project, device, dispatch))
            Field(override, { override = it }, "Working directory (default /tmp)", Modifier.fillMaxWidth())
    }
}

/** A form in a window: its fields scroll, its [buttons] stay. Only Cancel or Back throws away what was typed. */
@Composable
private fun FormWindow(title: String, onDismiss: () -> Unit, buttons: @Composable () -> Unit, modifier: Modifier = Modifier, fields: @Composable () -> Unit) =
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) { fields() }
        },
        confirmButton = buttons,
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )

/** Form for creating or editing a collaborative Lattice workstream sheet. */
@Composable
internal fun SheetFormWindow(
    deviceOptions: List<String>,
    inventoryByShip: Map<String, List<AgentDesc>>,
    dispatch: Dispatch?,
    lastUsed: Map<String, Long>,
    editing: WorkstreamSheet?,
    onDismiss: () -> Unit,
    onSubmit: (name: String, concurrency: Int, defaults: SheetDefaults) -> Unit,
) {
    var name by remember(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    var defaultProject by remember(editing?.id) { mutableStateOf(editing?.defaults?.project.orEmpty()) }
    var hostChoice by remember(editing?.id) { mutableStateOf(editing?.defaults?.host ?: "Auto-dispatch") }
    var agent by remember(editing?.id) { mutableStateOf(editing?.defaults?.agent?.ifBlank { "claude-code" } ?: "claude-code") }
    var model by remember(editing?.id) { mutableStateOf(editing?.defaults?.model?.ifBlank { "default" } ?: "default") }
    var mode by remember(editing?.id) { mutableStateOf(editing?.defaults?.mode?.ifBlank { DEFAULT_PERMISSION_MODE } ?: DEFAULT_PERMISSION_MODE) }
    var accountChoice by remember(editing?.id) { mutableStateOf(editing?.defaults?.account ?: "Auto") }
    var concurrency by remember(editing?.id) { mutableStateOf((editing?.concurrency ?: 1).coerceAtLeast(1)) }

    val machineChoices = listOf("Auto-dispatch") + deviceOptions
    val pinnedHost = hostChoice.takeUnless { it == "Auto-dispatch" }
    val discoveredAgents = remember(pinnedHost, inventoryByShip) {
        val raw = if (pinnedHost != null) inventoryByShip[pinnedHost].orEmpty().map { it.id }
        else inventoryByShip.values.flatten().map { it.id }.distinct()
        val coding = raw.filter { it in setOf("claude-code", "antigravity", "hermes", "echo") }
        (coding.ifEmpty { listOf("claude-code", "antigravity", "hermes") }).distinct()
    }
    val accountChoices = remember(dispatch) {
        listOf("Auto") + dispatch?.accounts.orEmpty().map { it.account }.distinct()
    }

    FormWindow(
        if (editing == null) "New sheet" else "Edit sheet", onDismiss, modifier = Modifier.testTag("sheet-form"),
        buttons = {
            Button(
                onClick = {
                    onSubmit(name.trim(), concurrency.coerceAtLeast(1), SheetDefaults(
                        project = defaultProject.trim().ifBlank { null },
                        host = pinnedHost,
                        agent = agent.trim().ifBlank { "claude-code" },
                        model = modelWire(model),
                        mode = mode.trim().ifBlank { DEFAULT_PERMISSION_MODE },
                        account = accountChoice.takeUnless { it == "Auto" },
                    ))
                },
                enabled = name.isNotBlank(),
            ) { Text(if (editing == null) "Create sheet" else "Save sheet") }
        },
    ) {
        Field(name, { name = it }, "Sheet name", Modifier.fillMaxWidth())
        val previewPage = editing?.page?.takeIf { it.isNotBlank() } ?: sheetPagePreview(name)
        Text(
            "Lattice page: $previewPage",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp).testTag("sheet-slug-preview"),
        )
        SearchPicker(
            label = "Default project (optional)",
            value = defaultProject,
            options = { q -> projectOptions(dispatch, lastUsed, q) },
            onValue = { defaultProject = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "Leave blank for multi-project workstreams",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Picker(
                label = "Machine",
                selected = hostChoice,
                options = machineChoices,
                modifier = Modifier.weight(1f),
                onSelected = { hostChoice = it },
            )
            Picker(
                label = "Agent",
                selected = agent,
                options = discoveredAgents,
                modifier = Modifier.weight(1f),
                onSelected = { agent = it },
            )
        }
        SearchPicker(
            label = "Model",
            value = model,
            options = ::modelOptions,
            onValue = { model = it },
            modifier = Modifier.fillMaxWidth(),
            maxShown = MODELS.size,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Picker(
                label = "Permissions",
                selected = mode,
                options = PERMISSION_MODES.map { it.first },
                labelOf = ::modeLabel,
                modifier = Modifier.weight(1f),
                onSelected = { mode = it },
            )
            Picker(
                label = "Account",
                selected = accountChoice,
                options = accountChoices,
                modifier = Modifier.weight(1f),
                onSelected = { accountChoice = it },
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        ) {
            Text("Tasks at a time", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            OutlinedButton(
                onClick = { if (concurrency > 1) concurrency-- },
                enabled = concurrency > 1,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 32.dp).testTag("concurrency-dec"),
            ) { Text("-") }
            Text(
                "$concurrency",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("concurrency-value"),
            )
            OutlinedButton(
                onClick = { concurrency++ },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 32.dp).testTag("concurrency-inc"),
            ) { Text("+") }
        }
        if (concurrency > 1) {
            Text(
                "Parallel tasks automatically run in isolated git worktrees",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("worktree-note"),
            )
        }
    }
}

/** A dense single-line text field. */
@Composable
private fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier) {
    OutlinedTextField(
        value,
        onChange,
        label = { Text(label) },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall,
        modifier = modifier.padding(top = 4.dp),
    )
}

/** How tasks run: the machine that starts them and how often, and what the ship says went wrong. */
@Composable
internal fun TaskHostWindow(
    taskHost: TaskHost?,
    /** When it next looks, in words: "in 12 min"; null when it does not. */
    nextLook: String?,
    deviceOptions: List<String>,
    onSetTaskHost: (String?) -> Unit,
    onSetTick: (String?) -> Unit,
    onClose: () -> Unit,
) {
    var draft by remember { mutableStateOf<String?>(null) }
    val tick = draft ?: (taskHost?.tick ?: "")
    AlertDialog(
        onDismissRequest = onClose,
        modifier = Modifier.testTag("task-host"),
        title = { Text("How tasks run", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("One ship starts the queued tasks, each on its own machine. " + when {
                    taskHost?.host == null -> "None is set, so nothing starts by itself."
                    taskHost.tick.isNullOrBlank() -> "${shortShip(taskHost.host)} is set but never looks, so nothing starts by itself."
                    else -> "${shortShip(taskHost.host)} looks every ${everyWords(taskHost.tick)}" + (nextLook?.let { ", next $it." } ?: ".")
                })
                hostProblems(taskHost).forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                Picker("Ship that starts them", taskHost?.host ?: "none", listOf("none") + deviceOptions) { onSetTaskHost(it.takeIf { it != "none" }) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(tick, { draft = it }, "How often, such as ~m30 or ~h2", Modifier.weight(1f))
                    OutlinedButton({ onSetTick(tick.trim().ifBlank { null }); draft = null }, Modifier.padding(top = 10.dp),
                        enabled = draft != null) { Text("Save") }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
    )
}

/** What the ship says went wrong with its task host, a line each. */
internal fun hostProblems(h: TaskHost?): List<String> = h?.problems.orEmpty() + h?.unmoved.orEmpty().map { "Not moved: $it" }

/** A tick in words: "~m30" is "30 min", "~h2" "2 h"; one that is not a plain span as it is. */
internal fun everyWords(tick: String): String {
    val s = drSeconds(tick) ?: return tick
    return when {
        s % 86_400 == 0L -> if (s == 86_400L) "day" else "${s / 86_400} days"
        s % 3_600 == 0L -> if (s == 3_600L) "hour" else "${s / 3_600} h"
        s % 60 == 0L -> "${s / 60} min"
        else -> "$s s"
    }
}

/** A minimal labelled dropdown picker over [options]; mirrors the form idiom. */
@Composable
internal fun Picker(
    label: String,
    selected: String,
    options: List<String>,
    modifier: Modifier = Modifier,
    labelOf: (String) -> String = ::shortShip,
    /** An option's words in the menu, where there is room for more. */
    menuLabelOf: (String) -> String = labelOf,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(
            onClick = { expanded = true },
            enabled = options.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            OneLine(labelOf(selected).ifBlank { "None" }, modifier = Modifier.weight(1f))
            Icon(ChevronDownGlyph, null, Modifier.size(16.dp))
        }
        Box {
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { opt ->
                    DropdownMenuItem(
                        text = { OneLine(menuLabelOf(opt)) },
                        onClick = { expanded = false; onSelected(opt) },
                    )
                }
            }
        }
    }
}