package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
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

/**
 * What New Session picks for a project: machine, account, the Claude model,
 * mode, whether Hermes, and the Antigravity model when that was the last one.
 */
data class Preselection(
    val machine: MachineRank?, val account: String?, val model: String, val mode: String, val hermes: Boolean,
    val geminiModel: String? = null,
)

/**
 * The picks for [pc]: what its last session was started with (the ship's
 * defaults), each falling back to dispatch's suggestion when it is gone:
 * a machine no longer offering the project, an account no longer known or
 * at its limit, Hermes where the machine has none. A model is kept only
 * for the agent it was started with: Claude's from a Claude Code start
 * (or an older ship's, which names no agent), Gemini's from Antigravity,
 * so Neon is never offered to Claude. [fallbackMode] is the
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
    val m = d?.model?.ifBlank { null }
    val claude = m?.takeIf { d.agent.isBlank() || d.agent == "claude-code" }
    val gemini = m?.takeIf { d.agent == ANTIGRAVITY && GEMINI_MODELS.any { g -> g.first == it } }
    return Preselection(machine, account, claude ?: "default", d?.mode?.ifBlank { null } ?: fallbackMode, hermes, gemini)
}

/** Preselection for a general (no-project) session: its last general start, falling back to dispatch's top machine and account. */
fun preselectGeneral(
    machines: List<MachineRank>, dispatch: Dispatch, fallbackMode: String,
    stateOf: (String) -> MachineState = { MachineState.Active },
): Preselection = preselect(ProjectChoice("", machines), dispatch, fallbackMode, stateOf)

/**
 * The machines to offer the line-mode shell on: those whose harness
 * advertises it, and none unless our own desk ([ourProtocol], from
 * `/x/devices`) is protocol 10 or later, the first to keep only the tail
 * of a shell session's log.
 */
fun shellMachines(inventory: Map<String, List<io.nisfeb.reins.reins.AgentDesc>>, ourProtocol: Long?): Set<String> =
    if ((ourProtocol ?: 0L) < 10L) emptySet()
    else inventory.filterValues { a -> a.any { it.type == "shell" } }.keys

/** The machines whose harness offers Google Antigravity (its `agy` CLI installed there). */
fun antigravityMachines(inventory: Map<String, List<io.nisfeb.reins.reins.AgentDesc>>): Set<String> =
    inventory.filterValues { a -> a.any { it.type == ANTIGRAVITY } }.keys

const val ANTIGRAVITY = "antigravity"

/** The permission modes Antigravity has a match for (its default, auto, accept-edits and plan). */
val GEMINI_MODES = setOf("default", "auto", "acceptEdits", "plan")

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
    /** Machines whose harness offers Google Antigravity. */
    antigravityMachines: Set<String> = emptySet(),
    /** Each machine's state; one that is not active is not offered, and is listed with why instead. */
    stateOf: (String) -> MachineState = { MachineState.Active },
    /** Our connections, to say which mail this session gets (protocol 20). */
    connections: List<io.nisfeb.reins.reins.Connection> = emptyList(),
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
    var general by remember { mutableStateOf(false) }
    var machine by remember { mutableStateOf<MachineRank?>(null) }
    var account by remember { mutableStateOf<String?>(null) }
    var hermes by remember { mutableStateOf(false) }
    var shell by remember { mutableStateOf(false) }
    var gemini by remember { mutableStateOf(false) }
    var geminiModel by remember { mutableStateOf(GEMINI_DEFAULT) }
    var confirm by remember { mutableStateOf<HermesSpend?>(null) }
    var preselected by remember { mutableStateOf(false) }
    val picked = project != null || general
    // back from a picked project or general session returns to the picker, as the Back button does
    PlatformBackHandler(enabled = picked) { project = null; general = false }
    LaunchedEffect(dispatch) {
        if (preselected || preselectProject == null || dispatch == null) return@LaunchedEffect
        val pc = dispatch.projects.firstOrNull { it.name.substringAfterLast('/') == preselectProject }
            ?: return@LaunchedEffect
        preselected = true
        project = pc
        general = false
        val pick = preselect(pc, dispatch, mode, stateOf)
        // a preselected machine that is held falls back to the first offered
        machine = offeredMachines(pc, stateOf).firstOrNull { it.ship == preselectShip } ?: pick.machine
        account = pick.account; model = pick.model; mode = pick.mode
        geminiModel = pick.geminiModel ?: GEMINI_DEFAULT
        effort = effortFor(pc.name) ?: "default"
        hermes = false
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val narrow = maxWidth < NARROW_SCREEN
    Scaffold(topBar = {
        ReinsTopBar(title = { OneLine(when { general -> "General (no project)"; project != null -> project!!.name; else -> "New session" }) },
            navigationIcon = { BackIcon(onClick = { if (picked) { project = null; general = false } else onBack() }) },
            actions = {
                onNewProject?.let { BarAction(PlusGlyph, "New project", narrow, it) }
                BarAction(RefreshGlyph, "Refresh", narrow, onRefresh)
            })
    }) { pad ->
        // a readable column, centred, rather than rows stretched across a wide window
        Box(Modifier.padding(pad).imeAbove(pad).fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).padding(16.dp).fillMaxSize()) {
            if (dispatch == null) { Text("Loading…"); return@Column }
            if (!picked) {
                OutlinedTextField(
                    query, { query = it },
                    placeholder = { Text("Search projects") },
                    singleLine = true,
                    shape = io.nisfeb.reins.ui.theme.Radii.md,
                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                )
                Spacer(Modifier.height(8.dp))
                LaunchedEffect(Unit) { runCatching { searchFocus.requestFocus() } }
                val now = System.currentTimeMillis() / 1000
                val shown = fuzzyFilter(sortProjects(dispatch.projects, lastUsed), query)
                val showGeneral = query.isBlank() ||
                    fuzzyFilterBy(listOf(Unit), query) { listOf("General (no project)", "no project", "general", "scratch", "tmp") }.isNotEmpty()
                LazyColumn(Modifier.clip(io.nisfeb.reins.ui.theme.Radii.lg).background(panelColor())) {
                    if (showGeneral) {
                        item(key = "__general__") {
                            Column(Modifier.fillMaxWidth().clickable {
                                val ms = generalMachines(dispatch)
                                val pick = preselectGeneral(ms, dispatch, mode, stateOf)
                                general = true; project = null; machine = pick.machine
                                account = pick.account; model = pick.model; mode = pick.mode; hermes = pick.hermes
                                geminiModel = pick.geminiModel ?: GEMINI_DEFAULT
                                gemini = false; shell = false
                                effort = effortFor("") ?: "default"
                            }.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Text("General (no project)", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                                Text(
                                    "A light session in /tmp, with no project context or dev tools",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (shown.isNotEmpty()) PanelDivider()
                        }
                    }
                    items(shown) { pc ->
                        Row(Modifier.fillMaxWidth().clickable {
                            // the project's last start, so starting again is one tap
                            val pick = preselect(pc, dispatch, mode, stateOf)
                            project = pc; general = false; machine = pick.machine
                            account = pick.account; model = pick.model; mode = pick.mode; hermes = pick.hermes
                            geminiModel = pick.geminiModel ?: GEMINI_DEFAULT
                            gemini = false; shell = false
                            effort = effortFor(pc.name) ?: "default"
                        }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(pc.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                            Text(relativeAge(now, activity(pc, lastUsed)),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                return@Column
            }
            val p = project
            // a general session may go to any machine; held ones are not offered either way
            val choice = if (general || p == null) ProjectChoice("", generalMachines(dispatch)) else p
            // the choices scroll; Start stays pinned below them, so a short
            // window (or large text, or the keyboard up) can always finish
            val useShell = shell && machine?.ship in shellMachines
            val spend = dispatch.hermes.firstOrNull { it.ship == machine?.ship }
            val useHermes = hermes && spend != null && !useShell
            val useGemini = gemini && machine?.ship in antigravityMachines && !useShell && !useHermes
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            FieldHeader("Machine")
            val offered = offeredMachines(choice, stateOf)
            if (offered.isEmpty()) {
                Text(if (general) "No machines available" else "No machine takes new sessions for this project now.",
                    color = if (general) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
            offered.forEach { m ->
                val label = if (m.reasons.isNotEmpty()) "${shortShip(m.ship)}: ${m.reasons.joinToString(", ")}" else shortShip(m.ship)
                ChoiceRow(machine == m, label) { machine = m }
            }
            // paused or draining: named with why, not offered
            heldMachines(choice, stateOf).forEach {
                Text(heldMachineLine(it), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("held:${it.machine.ship}"))
            }
            if (!general) offered.filter { it != machine && (it.dirty || it.ahead > 0 || it.behind > 0) }.forEach {
                val what = listOfNotNull(
                    "dirty".takeIf { _ -> it.dirty },
                    "${it.ahead} unpushed".takeIf { _ -> it.ahead > 0 },
                    "${it.behind} behind".takeIf { _ -> it.behind > 0 },
                )
                Text("Warning: ${shortShip(it.ship)} copy is ${what.joinToString(", ")}", color = MaterialTheme.colorScheme.error)
            }
            (if (general) io.nisfeb.reins.reins.GENERAL_GRANT else p?.name)?.let { ConnectionsNote(connections, it, machine?.ship.orEmpty()) }
            Spacer(Modifier.height(12.dp))
            FieldHeader("Agent")
            ChoiceRow(!useHermes && !useShell && !useGemini, "Claude Code") { hermes = false; shell = false; gemini = false }
            if (machine?.ship in antigravityMachines) ChoiceRow(useGemini, "Antigravity (Gemini)") { gemini = true; hermes = false; shell = false }
            if (spend != null) {
                val label = spend.todayCents?.let { "Hermes (OpenRouter, ${dollars(it)} today)" } ?: "Hermes (OpenRouter, costs money)"
                ChoiceRow(useHermes, label) { hermes = true; shell = false; gemini = false }
            }
            if (machine?.ship in shellMachines) ChoiceRow(useShell, "Shell (runs commands as you)") { shell = true; hermes = false; gemini = false }
            if (useGemini) {
                Spacer(Modifier.height(12.dp))
                FieldHeader("Model")
                Box {
                    OutlinedButton(
                        onClick = { modelOpen = true },
                        modifier = Modifier.semantics { contentDescription = "Model" },
                    ) { Text(GEMINI_MODELS.firstOrNull { it.first == geminiModel }?.second ?: geminiModel) }
                    DropdownMenu(expanded = modelOpen, onDismissRequest = { modelOpen = false }) {
                        GEMINI_MODELS.forEach { (value, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { geminiModel = value; modelOpen = false })
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                FieldHeader("Permission mode")
                FlowRow {
                    PERMISSION_MODES.filter { it.first in GEMINI_MODES }.forEach { (value, label) ->
                        ChoiceRow(mode == value, label, fill = false) { mode = value; onModeChosen(value) }
                    }
                }
            }
            if (!useHermes && !useShell && !useGemini) {
                Spacer(Modifier.height(12.dp))
                FieldHeader("Account")
                val labelOf = LocalAccountLabel.current
                dispatch.accounts.forEach { a ->
                    // named by its login on the chosen machine, where that machine says
                    val name = machine?.ship?.let { labelOf(it, a.account) } ?: a.account.ifBlank { "default" }
                    ChoiceRow(account == a.account, "$name: ${a.reasons.joinToString(", ")}") { account = a.account }
                }
                Spacer(Modifier.height(12.dp))
                FieldHeader("Model")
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
                FieldHeader("Effort")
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
                FieldHeader("Permission mode")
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
            val m = machine?.takeIf { pick -> offeredMachines(choice, stateOf).any { it.ship == pick.ship } }
            Button(enabled = m != null, onClick = {
                if (m == null) return@Button
                val cwd = m.path.ifBlank { "/tmp" }
                val projName = p?.name
                if (useHermes) confirm = spend
                else if (useGemini) {
                    projName?.let(onProjectUsed)
                    val m2 = mode.takeIf { it in GEMINI_MODES } ?: DEFAULT_PERMISSION_MODE
                    onStart(m.ship, ANTIGRAVITY, cwd, startOpts(null, projName, geminiModel.takeIf { it != "default" }, null, m2, general = general))
                }
                else if (useShell) {
                    projName?.let(onProjectUsed)
                    onStart(m.ship, "shell", cwd, startOpts(null, projName, null, null, shell = true, general = general))
                }
                else {
                    projName?.let(onProjectUsed)
                    onEffortUsed(projName ?: "", effort)
                    onStart(m.ship, "claude-code", cwd, startOpts(account, projName, model.takeIf { it != "default" }, null, mode, effort.takeIf { it != "default" }, general = general))
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) { Text("Start") }
        }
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
                    onStart(it.ship, "hermes", it.path.ifBlank { "/tmp" }, startOpts(null, project?.name, null, null, general = general))
                }
            }) { Text("Start Hermes") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}

/** A field's heading in small caps, as the sidebar's group headings. */

/**
 * One choice: its pip and its label, centred on each other at any text
 * size, the label on one line (ellipsized), the whole row the tap target.
 * The chosen one is washed in the accent, as a selected sidebar row is.
 */
@Composable
private fun ChoiceRow(selected: Boolean, label: String, fill: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        (if (fill) Modifier.fillMaxWidth() else Modifier.padding(end = 8.dp))
            .padding(vertical = 1.dp).clip(io.nisfeb.reins.ui.theme.Radii.md)
            .background(if (selected) io.nisfeb.reins.ui.theme.tint(colors.primaryFixed, 0.12f) else androidx.compose.ui.graphics.Color.Transparent)
            .heightIn(min = 44.dp).clickable(onClick = onClick).padding(end = 12.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick,
            modifier = Modifier.testTag("pip:$label"))
        OneLine(label, Modifier.testTag("label:$label").let { if (fill) it.weight(1f, fill = false) else it },
            color = if (selected) colors.onSurface else colors.onSurfaceVariant)
    }
}
