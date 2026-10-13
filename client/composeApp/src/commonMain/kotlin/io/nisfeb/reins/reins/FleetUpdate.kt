package io.nisfeb.reins.reins

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One host's update may take this long before it counts as failed. */
const val UPDATE_TIMEOUT_MS = 5 * 60_000L

/**
 * One host in a fleet update: its harness checkout and version, its desk
 * protocol, how many sessions run there, and whether it can be updated
 * from here at all. [shaDiffers] marks a checkout that is not the one most
 * of the fleet runs (the app cannot see origin's head; an update pulls it).
 */
data class MachinePlan(
    val ship: String, val online: Boolean, val sha: String?, val version: String?, val protocol: Long?,
    val running: Int, val updatable: Boolean, val shaDiffers: Boolean,
)

/** What "Update all" will do: each host's harness in turn; our own ship's desk is left to a deploy. */
data class FleetPlan(val machines: List<MachinePlan>, val shipNote: String)

/**
 * The plan for updating the fleet's harnesses: every host [info] lists, by
 * name, with what each runs now and how many sessions an update would
 * end. Our own ship is not in it: its desk is deployed by hand after a
 * rehearsal, as [FleetPlan.shipNote] says.
 */
fun fleetPlan(our: String, info: DeviceInfo, summaries: List<SessionSummary>, live: Map<Sid, String>,
              liveWorking: Map<Sid, Boolean?> = emptyMap()): FleetPlan {
    val shas = info.devices.mapNotNull { it.harnessVersion?.sha }
    val usual = shas.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    val machines = info.devices.filter { it.ship != our }.sortedBy { it.ship }.map { d ->
        val sha = d.harnessVersion?.sha
        MachinePlan(
            ship = d.ship, online = d.online, sha = sha, version = d.harnessVersion?.version, protocol = d.protocol,
            // only a turn in flight blocks: an idle session resumes after the restart
            running = workingOn(d.ship, summaries, live, liveWorking),
            updatable = d.harnessVersion != null,
            shaDiffers = sha != null && usual != null && sha != usual,
        )
    }
    return FleetPlan(machines, "ship desk: deploy from foundation")
}

/** Where one host's update stands. */
sealed interface StepState {
    data object Waiting : StepState
    /** Sessions run there: waiting for the user to say whether to end them. */
    data class Confirm(val running: Int) : StepState
    data class Updating(val sid: Sid) : StepState
    data object Done : StepState
    data class Failed(val why: String) : StepState
    data class Skipped(val why: String) : StepState
}

/** "2 updated, 1 failed, 3 skipped": a finished run in a line. */
fun fleetSummary(steps: List<Pair<String, StepState>>): String {
    val done = steps.count { it.second == StepState.Done }
    val failed = steps.count { it.second is StepState.Failed }
    val skipped = steps.count { it.second is StepState.Skipped }
    return "$done updated, $failed failed, $skipped skipped"
}

/**
 * Updates a fleet's harnesses one host at a time through the existing
 * update-harness session ([start], given the ship and whether to force),
 * following each session's status and detail ([status]) until it finishes.
 * A host with sessions running is only forced when the user agrees (the
 * confirm callback); otherwise it is skipped. Offline hosts, and harnesses
 * too old to update themselves, are skipped.
 */
class FleetUpdater(
    private val start: (ship: String, force: Boolean) -> Sid,
    private val status: (Sid) -> Flow<Pair<String, String>?>,
    /** How long one host's update may take before it counts as failed. */
    private val timeoutMs: Long = UPDATE_TIMEOUT_MS,
    /** The sessions running on a host now, read just before it is updated; negative to trust the plan. */
    private val runningNow: (String) -> Int = { -1 },
) {
    private val _running = MutableStateFlow(false)
    /** Whether a run is under way; only one at a time. */
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /**
     * Start a run in [scope] unless one is under way: claimed at once, so a
     * second tap (or a return to the screen) never starts another. Returns
     * whether it started.
     */
    fun begin(scope: kotlinx.coroutines.CoroutineScope, plan: FleetPlan, confirm: suspend (MachinePlan) -> Boolean): Boolean {
        if (!_running.compareAndSet(false, true)) return false
        scope.launch {
            try { runSteps(plan, confirm) } finally { _running.value = false }
        }
        return true
    }

    private val _steps = MutableStateFlow<List<Pair<String, StepState>>>(emptyList())
    /** Each host and where its update stands, in the order they go. */
    val steps: StateFlow<List<Pair<String, StepState>>> = _steps.asStateFlow()

    private fun set(ship: String, s: StepState) {
        _steps.value = _steps.value.map { if (it.first == ship) ship to s else it }
    }

    /** Run the whole plan here, to the end (for tests and callers that hold their own guard). */
    suspend fun run(plan: FleetPlan, confirm: suspend (MachinePlan) -> Boolean) = runSteps(plan, confirm)

    private suspend fun runSteps(plan: FleetPlan, confirm: suspend (MachinePlan) -> Boolean) {
        _steps.value = plan.machines.map { it.ship to StepState.Waiting }
        for (m in plan.machines) {
            if (!m.online) { set(m.ship, StepState.Skipped("offline")); continue }
            if (!m.updatable) { set(m.ship, StepState.Skipped("harness too old to update itself")); continue }
            // the plan may be minutes old: count again just before
            val running = runningNow(m.ship).takeIf { it >= 0 } ?: m.running
            var force = false
            if (running > 0) {
                set(m.ship, StepState.Confirm(running))
                if (!confirm(m.copy(running = running))) {
                    set(m.ship, StepState.Skipped("$running session${if (running == 1) "" else "s"} running; left alone"))
                    continue
                }
                force = true
            }
            val sid = start(m.ship, force)
            set(m.ship, StepState.Updating(sid))
            val end = withTimeoutOrNull(timeoutMs) { status(sid).first { it != null && it.first in FINISHED } }
            set(m.ship, when {
                end == null -> StepState.Failed("timed out")
                end.first == "done" -> StepState.Done
                else -> StepState.Failed(end.second.ifBlank { end.first })
            })
        }
    }

    private companion object {
        val FINISHED = setOf("done", "failed", "killed", "orphaned", "unreachable")
    }
}
