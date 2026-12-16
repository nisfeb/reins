package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.taskCwd
import io.nisfeb.reins.urbit.asBool
import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

// Machine states: a machine is active, paused (nothing new starts there;
// what runs carries on) or draining (paused, and being emptied so it can
// be retired). The ship keeps the state and enforces it; the client shows
// it, offers the changes, and walks the owner through what is left on a
// draining machine before the controller forgets it.

/** A machine's state as the ship keeps it; [wire] is its word in `/x/devices` and `set-device-state`. */
enum class MachineState(val wire: String, val label: String) {
    Active("active", "active"), Paused("paused", "paused"), Draining("draining", "draining")
}

/** A state from the wire; a missing or unknown one (an older ship) is active. */
fun machineState(wire: String?): MachineState = MachineState.entries.firstOrNull { it.wire == wire } ?: MachineState.Active

/** What setting [state] is called in a problem line: "pause ~nec rejected by the host". */
fun machineStateVerb(state: MachineState): String = when (state) {
    MachineState.Active -> "resume"
    MachineState.Paused -> "pause"
    MachineState.Draining -> "drain"
}

/** What a machine's card offers; [tag] heads its testTag (`pause:~nec`). */
enum class MachineAction(val label: String, val tag: String) {
    Pause("Pause", "pause"), Resume("Resume", "resume"), Drain("Start draining", "drain"),
    /** Opens the drain checklist, where Retire lives. */
    Checklist("Drain checklist", "checklist"),
}

/**
 * The actions for a machine in [state]. Our own machine ([self]) can only
 * be paused and resumed: the controller cannot retire itself.
 */
fun machineActions(state: MachineState, self: Boolean = false): List<MachineAction> = when {
    self -> listOf(if (state == MachineState.Active) MachineAction.Pause else MachineAction.Resume)
    state == MachineState.Active -> listOf(MachineAction.Pause, MachineAction.Drain)
    state == MachineState.Paused -> listOf(MachineAction.Resume, MachineAction.Drain)
    else -> listOf(MachineAction.Resume, MachineAction.Checklist)
}

/** [ship]'s state: our own from `self`, a device's from its row; active for a ship we do not list. */
fun machineStateOf(ship: String, ourPatp: String, selfState: MachineState, devices: List<Device>): MachineState =
    if (ship == ourPatp) selfState else devices.firstOrNull { it.ship == ship }?.state ?: MachineState.Active

/** Whether new work (a session, a task) may be placed on [ship]: only on an active non-watcher machine. */
fun mayPlaceWork(ship: String, ourPatp: String, selfState: MachineState, devices: List<Device>): Boolean =
    devices.firstOrNull { it.ship == ship }?.isWatcher != true &&
        machineStateOf(ship, ourPatp, selfState, devices) == MachineState.Active

/** The machines new work may go to: our own first, then the devices, active non-watchers only. */
fun placeableMachines(ourPatp: String, selfState: MachineState, devices: List<Device>): List<String> =
    (listOf(ourPatp) + devices.filterNot { it.isWatcher }.map { it.ship }).distinct()
        .filter { mayPlaceWork(it, ourPatp, selfState, devices) }

/** The machines left out of [placeableMachines], each with why: "~nec: paused". */
fun heldMachineNotes(ourPatp: String, selfState: MachineState, devices: List<Device>): List<String> =
    (listOf(ourPatp) + devices.filterNot { it.isWatcher }.map { it.ship }).distinct()
        .map { it to machineStateOf(it, ourPatp, selfState, devices) }
        .filter { it.second != MachineState.Active }
        .map { (ship, state) -> "${shortShip(ship)}: ${state.label}" }

/**
 * The machines New Session offers for [pc]: those dispatch ranks, less any
 * it lists as held and any [stateOf] says is not active (a dispatch read
 * before the state changed).
 */
fun offeredMachines(pc: ProjectChoice, stateOf: (String) -> MachineState = { MachineState.Active }): List<MachineRank> =
    pc.machines.filter { m -> stateOf(m.ship) == MachineState.Active && pc.held.none { it.machine.ship == m.ship } }

/** The machines that hold [pc] but take no new work, each with its state: dispatch's held, and any [stateOf] rules out. */
fun heldMachines(pc: ProjectChoice, stateOf: (String) -> MachineState = { MachineState.Active }): List<HeldMachine> =
    (pc.held + pc.machines.mapNotNull { m -> stateOf(m.ship).takeIf { it != MachineState.Active }?.let { HeldMachine(m, it) } })
        .distinctBy { it.machine.ship }

/** A held machine in a line: "~nec: paused". */
fun heldMachineLine(h: HeldMachine): String = "${shortShip(h.machine.ship)}: ${h.state.label}"

/** What a task's card says when its machine's state keeps it from starting: "held: machine paused"; null when it is not held. */
fun heldText(held: MachineState?): String? = when (held) {
    null, MachineState.Active -> null
    else -> "held: machine ${held.label}"
}

// -- the confirms ------------------------------------------------------------

fun pauseConfirmText(ship: String): String =
    "Pause ${shortShip(ship)}? No new sessions or tasks start there. What runs there carries on, and Update all still includes it."

fun drainConfirmText(ship: String): String =
    "Start draining ${shortShip(ship)}? It is paused, and you get a checklist of what is left on it before you retire it."

fun retireConfirmText(ship: String): String =
    "Retire ${shortShip(ship)}? The controller stops watching it and forgets its sessions. " +
        "Nothing is deleted on the machine itself; add it again to bring it back."

/** Force retire's first confirm: what is skipped. */
fun forceRetireConfirmText(ship: String): String =
    "${shortShip(ship)} is offline. Force retire skips the checklist: nothing on the machine is checked, " +
        "its sessions are forgotten as they are, and its open tasks are cancelled."

/** Force retire's second confirm. */
fun forceRetireReallyText(ship: String): String = "Really force retire ${shortShip(ship)}?"

/** A refused retire, in the ship's own reason; null when [message] gives none. */
fun retireRefusal(ship: String, message: String?): String? {
    val m = message.orEmpty()
    return when {
        "still has live sessions" in m -> "Retire ${shortShip(ship)} refused: it still has live sessions. End or move them first."
        "still has open tasks" in m -> "Retire ${shortShip(ship)} refused: it still has open tasks. Reassign or finish them first."
        else -> shipMessage(message)?.let { "Retire ${shortShip(ship)} refused: $it" }
    }
}

// -- the drain scan ----------------------------------------------------------

/**
 * The harness's read-only look at what is left on its machine: one short
 * session that sends one block and ends. Started with no cwd and no opts.
 */
const val DRAIN_AGENT = "drain-scan"
const val DRAIN_SCAN_OPTS = "{}"

/** Whether a machine's harness can be scanned: only one that lists the agent. */
fun canDrainScan(agents: List<AgentDesc>?): Boolean = agents.orEmpty().any { it.id == DRAIN_AGENT }

/** A live session as the machine's harness lists it; [controller] is the ship that runs it. */
data class DrainSession(val key: String, val controller: String, val cwd: String, val working: Boolean)
/** A branch with [ahead] commits not on its upstream (or with no upstream). */
data class DrainBranch(val repo: String, val branch: String, val ahead: Long)
/** A checkout or worktree with uncommitted, untracked or unmerged work; [why] says which. */
data class DrainDirty(val path: String, val why: String)
/** A watched remote job of a live session, on a project host. */
data class DrainJob(val host: String, val id: String)

/** What a scan found. The `More` counts are what its cap left out; [skipped] the repos it could not read. */
data class DrainScan(
    val sessions: List<DrainSession> = emptyList(),
    val unpushed: List<DrainBranch> = emptyList(), val unpushedMore: Long = 0,
    val dirty: List<DrainDirty> = emptyList(), val dirtyMore: Long = 0,
    val jobs: List<DrainJob> = emptyList(),
    val checkpoints: Long = 0, val skipped: Long = 0,
)

/** A scan session as the checklist shows it: still going (and what it says), its scan, or why it could not. */
data class DrainView(
    val loading: Boolean,
    val scan: DrainScan? = null,
    val error: String? = null,
    /** The harness's own words while it works. */
    val progress: String? = null,
)

private fun count(el: kotlinx.serialization.json.JsonElement?): Long = (el.asLong() ?: 0L).coerceAtLeast(0L)

/** A session output's drain block, or null when it is not one. Missing fields are empty; malformed entries are dropped. */
fun parseDrainScan(raw: String): DrainScan? {
    val o = (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)?.get("drain") as? JsonObject ?: return null
    fun <T> list(name: String, f: (JsonObject) -> T?): List<T> = (o[name] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(f) }
    return DrainScan(
        sessions = list("sessions") { s ->
            DrainSession(s["key"].asStr() ?: return@list null, s["controller"].asStr() ?: "", s["cwd"].asStr() ?: "", s["working"].asBool() ?: false)
        },
        unpushed = list("unpushed") { b ->
            DrainBranch(b["repo"].asStr() ?: return@list null, b["branch"].asStr() ?: "", count(b["ahead"]))
        },
        unpushedMore = count(o["unpushedMore"]),
        dirty = list("dirty") { d -> DrainDirty(d["path"].asStr() ?: return@list null, d["why"].asStr() ?: "") },
        dirtyMore = count(o["dirtyMore"]),
        jobs = list("jobs") { j -> DrainJob(j["host"].asStr() ?: "", j["id"].asStr() ?: return@list null) },
        checkpoints = count(o["checkpoints"]),
        skipped = count(o["skipped"]),
    )
}

fun drainView(st: SessionUiState?): DrainView {
    val log = st?.log.orEmpty()
    val raws = log.asReversed().mapNotNull { (_, e) -> ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json }
    raws.firstNotNullOfOrNull { parseDrainScan(it) }?.let { return DrainView(false, scan = it) }
    val detail = latestStatus(log)?.detail?.ifBlank { null }
    val why = listOfNotNull(st?.error, detail).joinToString(" ")
    return when {
        "unknown agent" in why -> DrainView(false, error = "The harness there is too old to check what is left. Update it first.")
        // a remote host's nack reaches us only as this
        st?.status == "unreachable" && detail == "command rejected by host" ->
            DrainView(false, error = "That machine refused: this ship may not start sessions there.")
        st?.status in setOf("failed", "unreachable", "killed", "lost") || st?.error != null ->
            DrainView(false, error = detail ?: st?.error ?: "drain check failed")
        // done with nothing sent: an output the mirror lost
        st?.status == "done" -> DrainView(false, error = detail ?: "the machine sent nothing back")
        else -> DrainView(loading = true, progress = detail)
    }
}

/**
 * Why no scan is started on [device] as its checklist opens, or null when
 * one is: it is offline (a scan would only sit there, a live session of
 * its own), or its harness does not list the agent.
 */
fun drainScanBlocker(device: Device, agents: List<AgentDesc>?): String? = when {
    !device.online -> "it is offline"
    !canDrainScan(agents) -> "its harness is too old to check what is left (update it first)"
    else -> null
}

// -- the checklist -----------------------------------------------------------

/**
 * The sessions still live on [ship]: every one this ship lists there that
 * is not done, failed or killed. Running, starting, orphaned and
 * unreachable all count, as the ship counts them when it refuses a retire.
 * [live] statuses (what this client saw arrive) override the list's.
 */
fun liveSessionsOn(ship: String, summaries: Collection<SessionSummary>, live: Map<Sid, String> = emptyMap()): List<SessionSummary> =
    summaries.filter { it.host == ship }
        // what a live feed has said since the list was read is newer ("lost" is this client's own word, not a status)
        .map { s -> live[s.sid]?.takeIf { it.isNotEmpty() && it != "lost" }?.let { s.copy(status = it) } ?: s }
        .filter { it.isLive() }

/** The open tasks assigned to [ship]: what the ship refuses a retire for, and a forced one cancels. */
fun openTasksOn(ship: String, tasks: Collection<Task>): List<Task> =
    tasks.filter { it.status == "open" && it.assignee.device == ship }.sortedWith(compareBy({ it.project }, { it.item }, { it.id }))

/**
 * Something left on the machine that a retire would strand: the owner
 * ticks each ([id] keys its checkbox) to say it is known and accepted.
 */
data class DrainWarning(val id: String, val title: String, val details: List<String> = emptyList())

const val WARN_UNSCANNED = "unscanned"
const val WARN_UNPUSHED = "unpushed"
const val WARN_DIRTY = "dirty"
const val WARN_JOBS = "jobs"
const val WARN_CHECKPOINTS = "checkpoints"
const val WARN_SKIPPED = "skipped"
const val WARN_OTHERS = "others"

private fun n(count: Long, one: String, many: String): String = if (count == 1L) "1 $one" else "$count $many"
private fun more(count: Long): List<String> = if (count > 0) listOf("and $count more") else emptyList()

/**
 * What is left on the machine, one warning per kind (not one per branch):
 * unpushed branches, checkouts with uncommitted or unmerged work, running
 * remote jobs, sessions with file checkpoints, repos that could not be
 * checked, and sessions the machine runs that this ship does not list
 * (another controller's; [live] is what we list there). When the scan
 * could not run (its error, or [blocker] when none was started: [view]
 * null) that is the one warning, with why. None while it is still loading.
 */
fun drainWarnings(view: DrainView?, blocker: String? = null, live: List<SessionSummary> = emptyList()): List<DrainWarning> {
    val unscanned = { why: String ->
        listOf(DrainWarning(WARN_UNSCANNED, "The machine could not be scanned: $why",
            listOf("Unpushed commits, uncommitted work and running jobs there are unknown.")))
    }
    if (view == null) return blocker?.let(unscanned).orEmpty()
    view.error?.let { return unscanned(it) }
    val s = view.scan ?: return emptyList()
    val ours = live.map { it.sid }.toSet()
    val others = s.sessions.filter { Sid(it.controller, it.key) !in ours }
    val unpushed = s.unpushed.size + s.unpushedMore
    // the scan lists what it did not look at among the dirty rows; they belong with the unchecked
    val (unseen, worked) = s.dirty.partition { it.why.startsWith("not scanned: ") }
    val dirty = worked.size + s.dirtyMore
    return listOfNotNull(
        DrainWarning(
            WARN_UNPUSHED, n(unpushed, "branch has commits that are not pushed", "branches have commits that are not pushed"),
            s.unpushed.map { "${it.repo} ${it.branch}: " + if (it.ahead > 0) "${it.ahead} ahead" else "not pushed" } + more(s.unpushedMore),
        ).takeIf { unpushed > 0 },
        DrainWarning(
            WARN_DIRTY, n(dirty, "checkout has uncommitted or unmerged work", "checkouts have uncommitted or unmerged work"),
            worked.map { if (it.why.isBlank()) it.path else "${it.path}: ${it.why}" } + more(s.dirtyMore),
        ).takeIf { dirty > 0 },
        DrainWarning(
            WARN_JOBS, n(s.jobs.size.toLong(), "remote job is still running", "remote jobs are still running"),
            s.jobs.map { if (it.host.isBlank()) it.id else "${it.id} on ${it.host}" },
        ).takeIf { s.jobs.isNotEmpty() },
        DrainWarning(
            WARN_CHECKPOINTS, n(s.checkpoints, "session has file checkpoints", "sessions have file checkpoints"),
            listOf("They stay on the machine; nothing can be rewound to them once it is retired."),
        ).takeIf { s.checkpoints > 0 },
        DrainWarning(
            WARN_SKIPPED, n(maxOf(s.skipped, unseen.size.toLong()), "place could not be checked", "places could not be checked"),
            unseen.map { "${it.path}: ${it.why.removePrefix("not scanned: ")}" } + "What is unpushed or uncommitted in them is unknown.",
        ).takeIf { s.skipped > 0 || unseen.isNotEmpty() },
        DrainWarning(
            WARN_OTHERS, n(others.size.toLong(), "session runs there that this ship does not list", "sessions run there that this ship does not list"),
            others.map { "${it.cwd.ifBlank { it.key }} (${shortShip(it.controller)})" },
        ).takeIf { others.isNotEmpty() },
    )
}

/** Whether the scan is still to come: asked for and not back, or about to be asked for (none yet, and no [blocker]). */
fun drainLoading(view: DrainView?, blocker: String? = null): Boolean = view?.loading ?: (blocker == null)

/**
 * Whether Retire is offered: the scan is not still loading, no session is
 * live on the machine, no open task is assigned to it, and every warning
 * is [ticked]. The ship checks the sessions and tasks again itself.
 */
fun canRetire(
    loading: Boolean, live: List<SessionSummary>, tasks: List<Task>,
    warnings: List<DrainWarning>, ticked: Set<String>,
): Boolean = !loading && live.isEmpty() && tasks.isEmpty() && warnings.all { it.id in ticked }

/** Force retire (no checklist; its open tasks cancelled) is offered only for a machine that is offline. */
fun canForceRetire(device: Device): Boolean = !device.online

/**
 * Where [task] could go instead: the active machines other than its own,
 * our own machine first when it is one.
 */
fun reassignTargets(task: Task, ourPatp: String, selfState: MachineState, devices: List<Device>): List<String> =
    placeableMachines(ourPatp, selfState, devices).filter { it != task.assignee.device }

/** A task to add: what `add` takes. */
data class TaskDraft(val project: String, val item: String, val assignee: Assignee, val cwd: String)

/**
 * [task] as it is added again on [device]: the same project, item, agent
 * and model; the working directory is the project's checkout there (from
 * [dispatch]), else the one it had.
 */
fun reassignedTask(task: Task, device: String, dispatch: Dispatch?): TaskDraft =
    TaskDraft(task.project, task.item, task.assignee.copy(device = device), taskCwd(task.project, device, dispatch, task.cwd))
