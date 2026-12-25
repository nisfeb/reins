package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.*
import io.nisfeb.reins.ui.theme.Radii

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

/** An agent New session offers: its id, its [name] in a line, and in the menu, with what is worth knowing first. */
private data class AgentPick(val id: String, val name: String, val menu: String = name)

private const val CLAUDE = "claude-code"
private const val HERMES = "hermes"
private const val SHELL = "shell"

/** What a machine offers beside the four New session knows: its other agents, without the harness's own jobs. */
fun otherAgents(agents: List<AgentDesc>?): List<AgentDesc> =
    agents.orEmpty().filter { it.id !in setOf(CLAUDE, ANTIGRAVITY, HERMES, SHELL) && !isSystemSession(it.id) }

/** A project's chip: the last part of its name, or all of it when another of [shown] ends the same. */
private fun chipName(name: String, shown: List<ProjectChoice>): String {
    val short = name.substringAfterLast('/')
    return if (shown.count { it.name.substringAfterLast('/') == short } > 1) name else short
}

/**
 * One form over the page it was opened from: the project (the last used
 * ones a tap away), what the session should do (sent once it is up, and
 * may be left empty), and the rest as the project was last started, in a
 * line that opens to change it. Hermes asks for confirmation and is
 * refused over the cap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewSessionScreen(
    dispatch: Dispatch?,
    onRefresh: () -> Unit,
    /** [first]: the session's first message, or blank for none. */
    onStart: (host: String, agentId: String, cwd: String, opts: String, first: String) -> Unit,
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
    /** The agents a machine's harness lists, for the ones only it has ([otherAgents]). */
    agentsOf: (String) -> List<AgentDesc>? = { null },
    /** Each machine's state; one that is not active is not offered, and is listed with why instead. */
    stateOf: (String) -> MachineState = { MachineState.Active },
    /** Our connections, to say which mail this session gets (protocol 20). */
    connections: List<Connection> = emptyList(),
) {
    LaunchedEffect(Unit) { onRefresh() }
    // the project's name, "" for none; null until there is one to pick
    var project by remember { mutableStateOf<String?>(null) }
    var ship by remember { mutableStateOf<String?>(null) }
    var agent by remember { mutableStateOf(CLAUDE) }
    var account by remember { mutableStateOf<String?>(null) }
    var model by remember { mutableStateOf("default") }
    var geminiModel by remember { mutableStateOf(GEMINI_DEFAULT) }
    var mode by remember { mutableStateOf(initialMode) }
    var effort by remember { mutableStateOf("default") }
    var text by rememberSaveable { mutableStateOf("") }
    var finding by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<HermesSpend?>(null) }
    var discarding by remember { mutableStateOf(false) }

    // a project (or "" for none), with the rest as it was last started
    fun choose(name: String, d: Dispatch, on: String? = null) {
        val pc = if (name.isEmpty()) ProjectChoice("", generalMachines(d)) else d.projects.firstOrNull { it.name == name } ?: return
        val pick = preselect(pc, d, mode, stateOf)
        project = name
        // a machine asked for that is held falls back to the first offered
        ship = (offeredMachines(pc, stateOf).firstOrNull { it.ship == on } ?: pick.machine)?.ship
        account = pick.account; model = pick.model; mode = pick.mode
        geminiModel = pick.geminiModel ?: GEMINI_DEFAULT
        agent = if (pick.hermes && on == null) HERMES else CLAUDE
        effort = effortFor(name) ?: "default"
        finding = false
    }
    LaunchedEffect(dispatch) {
        if (project != null || dispatch == null) return@LaunchedEffect
        // one just made may not be listed yet: it is waited for, not swapped for another
        val name = if (preselectProject != null) {
            dispatch.projects.firstOrNull { it.name.substringAfterLast('/') == preselectProject }?.name ?: return@LaunchedEffect
        } else sortProjects(dispatch.projects, lastUsed).firstOrNull()?.name.orEmpty()
        choose(name, dispatch, preselectShip)
    }

    val close = { if (text.isNotBlank()) discarding = true else onBack() }

    if (finding && dispatch != null) {
        FindProject(dispatch, lastUsed, { choose(it, dispatch) }, { finding = false }, onNewProject)
        return
    }

    val general = project == ""
    val choice = when {
        dispatch == null || project == null -> null
        general -> ProjectChoice("", generalMachines(dispatch))
        else -> dispatch.projects.firstOrNull { it.name == project }
    }
    val offered = choice?.let { offeredMachines(it, stateOf) }.orEmpty()
    // a machine paused since it was picked is no longer one to start on
    val machine = offered.firstOrNull { it.ship == ship }
    val spend = dispatch?.hermes?.firstOrNull { it.ship == ship }
    val agents = buildList {
        add(AgentPick(CLAUDE, "Claude Code"))
        if (ship in antigravityMachines) add(AgentPick(ANTIGRAVITY, "Antigravity", "Antigravity (Gemini)"))
        if (spend != null) add(AgentPick(HERMES, "Hermes",
            spend.todayCents?.let { "Hermes (OpenRouter, ${dollars(it)} today)" } ?: "Hermes (OpenRouter, costs money)"))
        if (ship in shellMachines) add(AgentPick(SHELL, "Shell", "Shell (runs commands as you)"))
        ship?.let(agentsOf)?.let { all -> otherAgents(all).forEach { add(AgentPick(it.id, it.name.ifBlank { it.id })) } }
    }
    // one this machine does not have falls back to Claude Code
    val using = agents.firstOrNull { it.id == agent } ?: agents.first()
    val claude = using.id == CLAUDE
    val gemini = using.id == ANTIGRAVITY
    val modes = PERMISSION_MODES.filter { claude || it.first in GEMINI_MODES }
    val usingMode = mode.takeIf { m -> modes.any { it.first == m } } ?: DEFAULT_PERMISSION_MODE
    val labelOf = LocalAccountLabel.current
    // named by its login on the chosen machine, where that machine says
    fun accountName(a: String) = ship?.let { labelOf(it, a) } ?: a.ifBlank { "default" }

    fun launch(m: MachineRank) {
        val proj = project?.ifEmpty { null }
        val opts = when (using.id) {
            CLAUDE -> startOpts(account, proj, model.takeIf { it != "default" }, null, mode, effort.takeIf { it != "default" }, general = general)
            ANTIGRAVITY -> startOpts(null, proj, geminiModel.takeIf { it != "default" }, null, usingMode, general = general)
            else -> startOpts(null, proj, null, null, shell = using.id == SHELL, general = general)
        }
        proj?.let(onProjectUsed)
        if (claude) onEffortUsed(proj.orEmpty(), effort)
        onStart(m.ship, using.id, m.path.ifBlank { "/tmp" }, opts, text.trim())
    }

    SheetPage("New session", close, footer = {
        TextButton(onClick = close) { Text("Cancel") }
        Button(enabled = machine != null, onClick = {
            if (machine != null) { if (using.id == HERMES) confirm = spend else launch(machine) }
        }) { Text("Start") }
    }) {
        if (dispatch == null) { Text("Loading…", color = MaterialTheme.colorScheme.onSurfaceVariant); return@SheetPage }
        val quiet = MaterialTheme.colorScheme.onSurfaceVariant
        val small = MaterialTheme.typography.bodySmall

        FieldHeader("Project")
        val recent = remember(dispatch, lastUsed) { sortProjects(dispatch.projects, lastUsed).take(3) }
        // one picked under Other has a chip too
        val chips = if (choice == null || general || recent.any { it.name == project }) recent else listOf(choice) + recent.take(2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            chips.forEach { pc -> ChoiceChip(pc.name == project, { choose(pc.name, dispatch) }, { OneLine(chipName(pc.name, chips)) }) }
            ChoiceChip(general, { choose("", dispatch) }, { Text("No project") })
            TextButton(onClick = { finding = true }) { Text("Other…") }
        }
        if (general) Text("A light session in /tmp, with no project context or dev tools", style = small, color = quiet, modifier = Modifier.padding(start = 4.dp))

        val ask = if (using.id == SHELL) "What should it run?" else "What should it do?"
        val focus = remember { FocusRequester() }
        // on a phone the keyboard would cover the choices before they are read
        LaunchedEffect(Unit) { if (isDesktopWorkspace) runCatching { focus.requestFocus() } }
        FieldHeader(ask, Modifier.padding(top = 8.dp))
        OutlinedTextField(
            text, { text = it }, minLines = 3, maxLines = 8, shape = Radii.md,
            placeholder = { Text("You can leave this empty and type later") },
            modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = ask },
        )

        if (choice == null) return@SheetPage
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).clip(Radii.md).clickable { details = !details }.heightIn(min = 44.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(ChevronDownGlyph, null, Modifier.size(16.dp).rotate(if (details) 0f else -90f), tint = quiet)
            Text(
                if (machine == null) "No machine picked" else listOfNotNull(
                    "${using.name} on ${shortShip(machine.ship)}",
                    if (claude) (if (model == "default") "default model" else modelLabel(model)) else null,
                    if (gemini) GEMINI_MODELS.firstOrNull { it.first == geminiModel }?.second ?: geminiModel else null,
                    modeLabel(usingMode).takeIf { claude || gemini },
                    account?.takeIf { claude }?.let { "${accountName(it)} account" },
                    effort.takeIf { claude && it != "default" }?.let { "${effortLabel(it).lowercase()} effort" },
                    "runs commands as you".takeIf { using.id == SHELL },
                ).joinToString(", "),
                Modifier.weight(1f).testTag("startsAs"),
            )
            Text(if (details) "Hide" else "Change", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelLarge)
        }
        if (offered.isEmpty()) Text(
            if (general) "No machines available" else "No machine takes new sessions for this project now.",
            color = MaterialTheme.colorScheme.error, style = small)
        else if (machine == null) Text(
            ship?.let { "${shortShip(it)} takes no new sessions now. Pick another machine." } ?: "Pick a machine.",
            color = MaterialTheme.colorScheme.error, style = small)
        // the copies on the other machines, when they hold work this one lacks
        if (!general) offered.filter { it != machine && (it.dirty || it.ahead > 0 || it.behind > 0) }.forEach {
            val what = listOfNotNull(
                "dirty".takeIf { _ -> it.dirty },
                "${it.ahead} unpushed".takeIf { _ -> it.ahead > 0 },
                "${it.behind} behind".takeIf { _ -> it.behind > 0 },
            )
            Text("Warning: ${shortShip(it.ship)} copy is ${what.joinToString(", ")}", color = MaterialTheme.colorScheme.error, style = small)
        }
        ConnectionsNote(connections, if (general) GENERAL_GRANT else choice.name, machine?.ship.orEmpty())
        val held = heldMachines(choice, stateOf)
        // paused or draining: named with why, not offered
        if (details || machine == null) held.forEach {
            Text(heldMachineLine(it), color = quiet, style = small, modifier = Modifier.testTag("held:${it.machine.ship}"))
        }
        if (details) {
            val fields = buildList<@Composable (Modifier) -> Unit> {
                add { Picker("Machine", ship.orEmpty(), offered.map { it.ship }, it, menuLabelOf = { s ->
                    val why = offered.firstOrNull { m -> m.ship == s }?.reasons.orEmpty()
                    if (why.isEmpty()) shortShip(s) else "${shortShip(s)}: ${why.joinToString(", ")}"
                }) { s -> ship = s } }
                add { Picker("Agent", using.id, agents.map { a -> a.id }, it, { id -> agents.firstOrNull { a -> a.id == id }?.name ?: id },
                    { id -> agents.firstOrNull { a -> a.id == id }?.menu ?: id }) { id -> agent = id } }
                if (claude) add { Picker("Model", model, MODELS.map { m -> m.first }, it, ::modelLabel) { m -> model = m } }
                if (gemini) add { Picker("Model", geminiModel, GEMINI_MODELS.map { m -> m.first }, it,
                    { id -> GEMINI_MODELS.firstOrNull { g -> g.first == id }?.second ?: id }) { m -> geminiModel = m } }
                if (claude || gemini) add { Picker("Permissions", usingMode, modes.map { m -> m.first }, it, ::modeLabel) { m -> mode = m; onModeChosen(m) } }
                if (claude) {
                    add { Picker("Account", account.orEmpty(), dispatch.accounts.map { a -> a.account }, it, ::accountName, { id ->
                        val why = dispatch.accounts.firstOrNull { a -> a.account == id }?.reasons.orEmpty()
                        if (why.isEmpty()) accountName(id) else "${accountName(id)}: ${why.joinToString(", ")}"
                    }) { a -> account = a } }
                    // start-only: the SDK can't change it mid-session
                    add { Picker("Effort", effort, EFFORT_LEVELS.map { e -> e.first }, it, ::effortLabel) { e -> effort = e } }
                }
            }
            fields.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { it(Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    if (discarding) DiscardDialog({ discarding = false }, onBack)
    confirm?.let { s ->
        val (msg, ok) = hermesPrompt(s)
        AlertDialog(onDismissRequest = { confirm = null }, text = { Text(msg) },
            confirmButton = { TextButton(enabled = ok && machine != null, onClick = { confirm = null; machine?.let(::launch) }) { Text("Start Hermes") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
}

/** New session's "Other…": every project, newest first, found by typing; or a new one. */
@Composable
private fun FindProject(
    dispatch: Dispatch, lastUsed: Map<String, Long>,
    onPick: (String) -> Unit, onBack: () -> Unit, onNewProject: (() -> Unit)?,
) {
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val now = System.currentTimeMillis() / 1000
    val shown = remember(dispatch, lastUsed, query) { fuzzyFilter(sortProjects(dispatch.projects, lastUsed), query) }
    SheetPage("Choose a project", onBack, scrolls = false, footer = {
        TextButton(onClick = onBack) { Text("Back") }
        onNewProject?.let { OutlinedButton(onClick = it) { Text("New project") } }
    }) {
        OutlinedTextField(
            query, { query = it }, placeholder = { Text("Search projects") }, singleLine = true, shape = Radii.md,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        // the same height whatever matches, so the sheet does not jump while typing
        LazyColumn(Modifier.padding(top = 8.dp).weight(1f, fill = false).height(420.dp)) {
            if (shown.isEmpty()) item { Text("No project matches", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(shown, key = { it.name }) { pc ->
                Row(Modifier.fillMaxWidth().clip(Radii.md).clickable { onPick(pc.name) }.heightIn(min = 44.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OneLine(pc.name, Modifier.weight(1f))
                    Text(relativeAge(now, activity(pc, lastUsed)), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
