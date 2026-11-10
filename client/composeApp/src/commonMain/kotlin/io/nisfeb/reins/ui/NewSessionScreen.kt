package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.testTag

private fun dollars(c: Long) = "$" + (c / 100) + "." + (c % 100).toString().padStart(2, '0')

/** What New Session picks for a project: machine, account, model, mode, and whether Hermes. */
data class Preselection(val machine: MachineRank?, val account: String?, val model: String, val mode: String, val hermes: Boolean)

/**
 * The picks for [pc]: what its last session was started with (the ship's
 * defaults), each falling back to dispatch's suggestion when it is gone:
 * a machine no longer offering the project, an account no longer known or
 * at its limit, Hermes where the machine has none. [fallbackMode] is the
 * mode last chosen here. A machine that is paused or draining ([stateOf],
 * or the project's held list) is never picked: the first one offered is.
 */
fun preselect(
    pc: ProjectChoice, dispatch: Dispatch, fallbackMode: String,
    stateOf: (String) -> MachineState = { MachineState.Active },
): Preselection {
    val d = dispatch.defaults[pc.name]
    val offered = offeredMachines(pc, stateOf)
    val machine = offered.firstOrNull { it.ship == d?.host } ?: offered.firstOrNull()
    val account = dispatch.accounts.firstOrNull { it.account == d?.account && !it.limited }?.account
        ?: dispatch.accounts.firstOrNull()?.account
    val sameMachine = machine != null && machine.ship == d?.host
    val hermes = d?.agent == "hermes" && sameMachine && dispatch.hermes.any { it.ship == machine?.ship }
    return Preselection(machine, account, d?.model?.ifBlank { null } ?: "default", d?.mode?.ifBlank { null } ?: fallbackMode, hermes)
}

/**
 * The machines to offer the line-mode shell on: those whose harness
 * advertises it, and none unless our own desk ([ourProtocol], from
 * `/x/devices`) is protocol 10 or later, the first to keep only the tail
 * of a shell session's log.
 */
fun shellMachines(inventory: Map<String, List<io.nisfeb.reins.reins.AgentDesc>>, ourProtocol: Long?): Set<String> =
    if ((ourProtocol ?: 0L) < 10L) emptySet()
    else inventory.filterValues { a -> a.any { it.type == "shell" } }.keys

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
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NewSessionScreen(
    dispatch: Dispatch?,
    onRefresh: () -> Unit,
    onStart: (host: String, agentId: String, cwd: String, opts: String) -> Unit,
    onBack: () -> Unit,
    /** The permission mode to preselect: the last one the user picked. */
    initialMode: String = DEFAULT_PERMISSION_MODE,
    /** Called when the user picks a mode, so it can be remembered. */
    onModeChosen: (String) -> Unit = {},
    /** When each project was last started from this device, unix seconds. */
    lastUsed: Map<String, Long> = emptyMap(),
    /** Called with the project name when a session is started. */
    onProjectUsed: (String) -> Unit = {},
    /**
     * The reasoning effort a project was last started with from this device.
     * The ship remembers a project's machine, account, model and mode
     * ([Dispatch.defaults]); effort is start-only and not kept there.
     */
    effortFor: (project: String) -> String? = { null },
    onEffortUsed: (project: String, effort: String) -> Unit = { _, _ -> },
    /** Opens the New project flow; null hides the action. */
    onNewProject: (() -> Unit)? = null,
    /** Open on this project (matched by its last path part) and machine, e.g. one just made. */
    preselectProject: String? = null,
    preselectShip: String? = null,
    /** Machines whose harness offers the line-mode shell (opted in on that machine). */
    shellMachines: Set<String> = emptySet(),
    /** Each machine's state; one that is not active is not offered, and is listed with why instead. */
    stateOf: (String) -> MachineState = { MachineState.Active },
) {
    var query by remember { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { onRefresh() }
    var mode by remember { mutableStateOf(initialMode) }
    var model by remember { mutableStateOf("default") }
    var modelOpen by remember { mutableStateOf(false) }
    var effort by remember { mutableStateOf("default") }
    var effortOpen by remember { mutableStateOf(false) }
    var project by remember { mutableStateOf<ProjectChoice?>(null) }
    var machine by remember { mutableStateOf<MachineRank?>(null) }
    var account by remember { mutableStateOf<String?>(null) }
    var hermes by remember { mutableStateOf(false) }
    var shell by remember { mutableStateOf(false) }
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
        val pick = preselect(pc, dispatch, mode, stateOf)
        // a preselected machine that is held falls back to the first offered
        machine = offeredMachines(pc, stateOf).firstOrNull { it.ship == preselectShip } ?: pick.machine
        account = pick.account; model = pick.model; mode = pick.mode
        effort = effortFor(pc.name) ?: "default"
        hermes = false
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val narrow = maxWidth < NARROW_SCREEN
    Scaffold(topBar = {
        TopAppBar(title = { OneLine(project?.name ?: "New session") },
            navigationIcon = { BackIcon(onClick = { if (project != null) project = null else onBack() }) },
            actions = {
                onNewProject?.let { BarAction(PlusGlyph, "New project", narrow, it) }
                BarAction(RefreshGlyph, "Refresh", narrow, onRefresh)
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
                        // the project's last start, so starting again is one tap
                        val pick = preselect(pc, dispatch, mode, stateOf)
                        project = pc; machine = pick.machine
                        account = pick.account; model = pick.model; mode = pick.mode; hermes = pick.hermes
                        effort = effortFor(pc.name) ?: "default"
                    }.padding(vertical = 8.dp)) {
                        Text(pc.name, Modifier.weight(1f))
                        Text(relativeAge(now, activity(pc, lastUsed)),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall)
                    }
                } }
                return@Column
            }
            // the choices scroll; Start stays pinned below them, so a short
            // window (or large text, or the keyboard up) can always finish
            val useShell = shell && machine?.ship in shellMachines
            val spend = dispatch.hermes.firstOrNull { it.ship == machine?.ship }
            val useHermes = hermes && spend != null && !useShell
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text("Machine", style = MaterialTheme.typography.titleSmall)
            val offered = offeredMachines(p, stateOf)
            offered.forEach { m ->
                ChoiceRow(machine == m, "${shortShip(m.ship)}: ${m.reasons.joinToString(", ")}") { machine = m }
            }
            if (offered.isEmpty()) Text("No machine takes new sessions for this project now.", color = MaterialTheme.colorScheme.error)
            // paused or draining: named with why, not offered
            heldMachines(p, stateOf).forEach {
                Text(heldMachineLine(it), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("held:${it.machine.ship}"))
            }
            offered.filter { it != machine && (it.dirty || it.ahead > 0 || it.behind > 0) }.forEach {
                val what = listOfNotNull(
                    "dirty".takeIf { _ -> it.dirty },
                    "${it.ahead} unpushed".takeIf { _ -> it.ahead > 0 },
                    "${it.behind} behind".takeIf { _ -> it.behind > 0 },
                )
                Text("Warning: ${shortShip(it.ship)} copy is ${what.joinToString(", ")}", color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(12.dp))
            Text("Agent", style = MaterialTheme.typography.titleSmall)
            ChoiceRow(!useHermes && !useShell, "Claude Code") { hermes = false; shell = false }
            if (spend != null) {
                val label = spend.todayCents?.let { "Hermes (OpenRouter, ${dollars(it)} today)" } ?: "Hermes (OpenRouter, costs money)"
                ChoiceRow(useHermes, label) { hermes = true; shell = false }
            }
            if (machine?.ship in shellMachines) ChoiceRow(useShell, "Shell (runs commands as you)") { shell = true; hermes = false }
            if (!useHermes && !useShell) {
                Spacer(Modifier.height(12.dp))
                Text("Account", style = MaterialTheme.typography.titleSmall)
                val labelOf = LocalAccountLabel.current
                dispatch.accounts.forEach { a ->
                    // named by its login on the chosen machine, where that machine says
                    val name = machine?.ship?.let { labelOf(it, a.account) } ?: a.account.ifBlank { "default" }
                    ChoiceRow(account == a.account, "$name: ${a.reasons.joinToString(", ")}") { account = a.account }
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
                // reasoning effort, start-only: the SDK can't change it mid-session
                Text("Effort", style = MaterialTheme.typography.titleSmall)
                Box {
                    OutlinedButton(
                        onClick = { effortOpen = true },
                        modifier = Modifier.semantics { contentDescription = "Effort" },
                    ) { Text(effortLabel(effort)) }
                    DropdownMenu(expanded = effortOpen, onDismissRequest = { effortOpen = false }) {
                        EFFORT_LEVELS.forEach { (value, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { effort = value; effortOpen = false })
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("Permission mode", style = MaterialTheme.typography.titleSmall)
                // wraps rather than running off a narrow screen or large text
                FlowRow {
                    PERMISSION_MODES.forEach { (value, label) ->
                        ChoiceRow(mode == value, label, fill = false) { mode = value; onModeChosen(value) }
                    }
                }
            }
            }
            Spacer(Modifier.height(16.dp))
            // a machine paused since it was picked is no longer one to start on
            val m = machine?.takeIf { pick -> offeredMachines(p, stateOf).any { it.ship == pick.ship } }
            Button(enabled = m != null, onClick = {
                if (m == null) return@Button
                if (useHermes) confirm = spend
                else if (useShell) { onProjectUsed(p.name); onStart(m.ship, "shell", m.path, startOpts(null, p.name, null, null, shell = true)) }
                else { onProjectUsed(p.name); onEffortUsed(p.name, effort); onStart(m.ship, "claude-code", m.path, startOpts(account, p.name, model.takeIf { it != "default" }, null, mode, effort.takeIf { it != "default" })) }
            }) { Text("Start") }
        }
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

/**
 * One choice: its pip and its label, centred on each other at any text
 * size, the label on one line (ellipsized), the whole row the tap target.
 */
@Composable
private fun ChoiceRow(selected: Boolean, label: String, fill: Boolean = true, onClick: () -> Unit) {
    Row(
        (if (fill) Modifier.fillMaxWidth() else Modifier.padding(end = 12.dp))
            .heightIn(min = 48.dp).clickable(onClick = onClick),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick,
            modifier = Modifier.testTag("pip:$label"))
        OneLine(label, Modifier.testTag("label:$label").let { if (fill) it.weight(1f, fill = false) else it })
    }
}
