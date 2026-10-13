package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

private fun dollars(c: Long) = "$" + (c / 100) + "." + (c % 100).toString().padStart(2, '0')

/** The Hermes confirmation text, and whether a start is allowed. */
fun hermesPrompt(s: HermesSpend): Pair<String, Boolean> {
    val today = s.todayCents ?: return "OpenRouter spend unknown on ${s.ship}; not starting." to false
    val cap = s.capCents ?: return "OpenRouter cap unknown on ${s.ship}; not starting." to false
    if (today >= cap) return "OpenRouter today: ${dollars(today)}, at or over the ${dollars(cap)} cap." to false
    return "OpenRouter today: ${dollars(today)} of ${dollars(cap)} cap. Start?" to true
}

/**
 * Project first: pick a project, then the client preselects the ship's top
 * machine and account from `/x/dispatch`. Either can be changed. Hermes asks
 * for confirmation and is refused over the cap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewSessionScreen(
    dispatch: Dispatch?,
    onRefresh: () -> Unit,
    onStart: (host: String, agentId: String, cwd: String, opts: String) -> Unit,
    onBack: () -> Unit,
    /** The permission mode to preselect: the last one the user picked. */
    initialMode: String = "default",
    /** Called when the user picks a mode, so it can be remembered. */
    onModeChosen: (String) -> Unit = {},
    /** When each project was last started from this device, unix seconds. */
    lastUsed: Map<String, Long> = emptyMap(),
    /** Called with the project name when a session is started. */
    onProjectUsed: (String) -> Unit = {},
    /** Opens the New project flow; null hides the action. */
    onNewProject: (() -> Unit)? = null,
    /** Open on this project (matched by its last path part) and machine, e.g. one just made. */
    preselectProject: String? = null,
    preselectShip: String? = null,
) {
    var query by remember { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { onRefresh() }
    var mode by remember { mutableStateOf(initialMode) }
    var model by remember { mutableStateOf("default") }
    var modelOpen by remember { mutableStateOf(false) }
    var project by remember { mutableStateOf<ProjectChoice?>(null) }
    var machine by remember { mutableStateOf<MachineRank?>(null) }
    var account by remember { mutableStateOf<String?>(null) }
    var hermes by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<HermesSpend?>(null) }
    var preselected by remember { mutableStateOf(false) }
    // back from a picked project returns to the project list, as the Back button does
    PlatformBackHandler(enabled = project != null) { project = null }
    LaunchedEffect(dispatch) {
        if (preselected || preselectProject == null || dispatch == null) return@LaunchedEffect
        val pc = dispatch.projects.firstOrNull { it.name.substringAfterLast('/') == preselectProject }
            ?: return@LaunchedEffect
        preselected = true
        project = pc
        machine = pc.machines.firstOrNull { it.ship == preselectShip } ?: pc.machines.firstOrNull()
        account = dispatch.accounts.firstOrNull()?.account
        hermes = false
    }

    Scaffold(topBar = {
        TopAppBar(title = { OneLine(project?.name ?: "New session") },
            navigationIcon = { TextButton(onClick = { if (project != null) project = null else onBack() }) { Text("Back") } },
            actions = {
                onNewProject?.let { TextButton(onClick = it) { Text("New project") } }
                TextButton(onClick = onRefresh) { Text("Refresh") }
            })
    }) { pad ->
        Column(Modifier.padding(pad).imeAbove(pad).padding(16.dp).fillMaxSize()) {
            if (dispatch == null) { Text("Loading…"); return@Column }
            val p = project
            if (p == null) {
                OutlinedTextField(
                    query, { query = it },
                    placeholder = { Text("Search projects") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                )
                LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }
                val now = System.currentTimeMillis() / 1000
                val shown = fuzzyFilter(sortProjects(dispatch.projects, lastUsed), query)
                LazyColumn { items(shown) { pc ->
                    Row(Modifier.fillMaxWidth().clickable {
                        project = pc; machine = pc.machines.firstOrNull()
                        account = dispatch.accounts.firstOrNull()?.account; hermes = false
                    }.padding(vertical = 8.dp)) {
                        Text(pc.name, Modifier.weight(1f))
                        Text(relativeAge(now, activity(pc, lastUsed)),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall)
                    }
                } }
                return@Column
            }
            Text("Machine", style = MaterialTheme.typography.titleSmall)
            p.machines.forEach { m ->
                Row(Modifier.fillMaxWidth().clickable { machine = m }.padding(vertical = 4.dp)) {
                    RadioButton(selected = machine == m, onClick = { machine = m })
                    OneLine("${shortShip(m.ship)}: ${m.reasons.joinToString(", ")}")
                }
            }
            p.machines.filter { it != machine && (it.dirty || it.ahead > 0 || it.behind > 0) }.forEach {
                val what = listOfNotNull(
                    "dirty".takeIf { _ -> it.dirty },
                    "${it.ahead} unpushed".takeIf { _ -> it.ahead > 0 },
                    "${it.behind} behind".takeIf { _ -> it.behind > 0 },
                )
                Text("Warning: ${shortShip(it.ship)} copy is ${what.joinToString(", ")}", color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(12.dp))
            Text("Agent", style = MaterialTheme.typography.titleSmall)
            val spend = dispatch.hermes.firstOrNull { it.ship == machine?.ship }
            val useHermes = hermes && spend != null
            Row(Modifier.clickable { hermes = false }) { RadioButton(selected = !useHermes, onClick = { hermes = false }); Text("Claude Code") }
            if (spend != null) {
                val label = spend.todayCents?.let { "Hermes (OpenRouter, ${dollars(it)} today)" } ?: "Hermes (OpenRouter, costs money)"
                Row(Modifier.clickable { hermes = true }) { RadioButton(selected = useHermes, onClick = { hermes = true }); Text(label) }
            }
            if (!useHermes) {
                Spacer(Modifier.height(12.dp))
                Text("Account", style = MaterialTheme.typography.titleSmall)
                dispatch.accounts.forEach { a ->
                    Row(Modifier.fillMaxWidth().clickable { account = a.account }.padding(vertical = 4.dp)) {
                        RadioButton(selected = account == a.account, onClick = { account = a.account })
                        Text("${a.account}: ${a.reasons.joinToString(", ")}")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Model", style = MaterialTheme.typography.titleSmall)
                Box {
                    OutlinedButton(
                        onClick = { modelOpen = true },
                        modifier = Modifier.semantics { contentDescription = "Model" },
                    ) { Text(modelLabel(model)) }
                    DropdownMenu(expanded = modelOpen, onDismissRequest = { modelOpen = false }) {
                        MODELS.forEach { (value, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { model = value; modelOpen = false })
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Permission mode", style = MaterialTheme.typography.titleSmall)
                Row {
                    PERMISSION_MODES.forEach { (value, label) ->
                        val pick = { mode = value; onModeChosen(value) }
                        Row(Modifier.clickable(onClick = pick).padding(end = 12.dp)) {
                            RadioButton(selected = mode == value, onClick = pick)
                            Text(label, Modifier.align(androidx.compose.ui.Alignment.CenterVertically))
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            val m = machine
            Button(enabled = m != null, onClick = {
                if (m == null) return@Button
                if (useHermes) confirm = spend
                else { onProjectUsed(p.name); onStart(m.ship, "claude-code", m.path, startOpts(account, p.name, model.takeIf { it != "default" }, null, mode)) }
            }) { Text("Start") }
        }
    }
    confirm?.let { s ->
        val (msg, ok) = hermesPrompt(s)
        AlertDialog(onDismissRequest = { confirm = null }, text = { Text(msg) },
            confirmButton = { TextButton(enabled = ok, onClick = {
                confirm = null
                machine?.let {
                    project?.let { pr -> onProjectUsed(pr.name) }
                    onStart(it.ship, "hermes", it.path, startOpts(null, project?.name, null, null))
                }
            }) { Text("Start Hermes") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}
