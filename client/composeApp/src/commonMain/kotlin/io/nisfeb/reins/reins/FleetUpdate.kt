package io.nisfeb.reins.reins

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How an update-harness session treats working sessions: [Plain] refuses,
 * [WhenIdle] gets the update ready and restarts once none works (an older
 * harness ignores it and refuses, as plain), [Force] ends them.
 */
enum class UpdateMode { Plain, WhenIdle, Force }

/**
 * The update pseudo-agent, and the opts that start it when idle. With
 * pause, messages to idle sessions are held while it waits (30 minutes at
 * most) and sent once the harness is back; an older harness ignores it.
 */
const val UPDATE_HARNESS_AGENT = "update-harness"
const val WHEN_IDLE_OPTS = """{"whenIdle":true,"pause":true}"""

/**
 * The harness's words for an update waiting on working sessions: ready
 * (when idle, before the merge), or merged and holding its restart.
 */
const val UPDATE_WAITING = "update ready; waiting"
const val UPDATE_MERGED_WAITING = "update merged; waiting"

/** Pseudo-agents: they have no turns, so they never count as working. */
val PSEUDO_AGENTS = setOf(UPDATE_HARNESS_AGENT, "handoff-export", "handoff-import", "handoff-copy", HARNESS_CONFIG_AGENT, RECLAIM_AGENT, DRAIN_AGENT)

/** One host's update may take this long before it counts as failed (or pending). */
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
    /** "Behind release: running 0.2.50, newest 0.2.57", or null. */
    val behind: String? = null,
)

/** What updating every machine will do: each host's harness in turn; our own ship's desk is left to a deploy. */
data class FleetPlan(val machines: List<MachinePlan>, val shipNote: String)

/**
 * The plan for updating the fleet's harnesses: every host [info] lists, by
 * name, with what each runs now and how many sessions an update would
 * end. Our own ship is not in it: its desk is deployed by hand after a
 * rehearsal, as [FleetPlan.shipNote] says. Nor is a watcher: it runs the
 * probe, not a harness, and its desk refuses an update-harness session.
 */
fun fleetPlan(our: String, info: DeviceInfo, summaries: List<SessionSummary>, live: Map<Sid, String>,
              liveTurns: Map<Sid, TurnState?> = emptyMap(), newest: String = ""): FleetPlan {
    val hosts = info.devices.filterNot { it.isWatcher }
    val shas = hosts.mapNotNull { it.harnessVersion?.sha }
    val usual = shas.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    val machines = hosts.filter { it.ship != our }.sortedBy { it.ship }.map { d ->
        val sha = d.harnessVersion?.sha
        MachinePlan(
            ship = d.ship, online = d.online, sha = sha, version = d.harnessVersion?.version, protocol = d.protocol,
            // only a turn in flight blocks: an idle session resumes after the restart
            running = workingOn(d.ship, summaries, live, liveTurns),
            updatable = d.harnessVersion != null,
            shaDiffers = sha != null && usual != null && sha != usual,
            behind = behindRelease(d.harnessVersion, newest),
        )
    }
    return FleetPlan(machines, "ship desk: deploy from foundation")
}

/** Where one host's update stands. */
sealed interface StepState {
    data object Waiting : StepState
    data class Updating(val sid: Sid) : StepState
    /** Ready, waiting for the host's working sessions; the run moved on. */
    data class Pending(val why: String) : StepState
    /** The update ended asking for a restart; waiting for the harness to come back on [target]. */
    data class Restarting(val target: String?) : StepState
    /** Back on the new code (or, with no way to check, the update said it restarts). */
    data object Done : StepState
    /** Checkout and running harness both current: nothing done. */
    data object UpToDate : StepState
    data class Failed(val why: String) : StepState
    data class Skipped(val why: String) : StepState
}

/** "2 updated, 1 failed, 3 skipped": a finished run in a line (and how many pend, if any). */
fun fleetSummary(steps: List<Pair<String, StepState>>): String {
    val done = steps.count { it.second == StepState.Done }
    val pending = steps.count { it.second is StepState.Pending }
    val failed = steps.count { it.second is StepState.Failed }
    val skipped = steps.count { it.second is StepState.Skipped }
    val current = steps.count { it.second == StepState.UpToDate }
    return "$done updated, " + (if (current > 0) "$current already current, " else "") +
        (if (pending > 0) "$pending pending, " else "") + "$failed failed, $skipped skipped"
}

/**
 * The commit a finished update restarts onto, from its detail: "updated
 * a → b; restarting" or "restarting onto b (was running a)". Null when
 * the update did not say it restarts.
 */
fun restartTarget(detail: String): String? =
    Regex("→ ([0-9a-f]{7,40}); restarting").find(detail)?.groupValues?.get(1)
        ?: Regex("^restarting onto ([0-9a-f]{7,40})").find(detail)?.groupValues?.get(1)

private fun sameSha(a: String, b: String) = a.startsWith(b) || b.startsWith(a)

/**
 * Updates a fleet's harnesses one host at a time through the existing
 * update-harness session, started when idle ([start]), following each
 * session's status and detail ([status]) until it finishes or says it is
 * waiting for working sessions: that host is then pending, and the run
 * goes on. Nothing is ended. Offline hosts, and harnesses too old to
 * update themselves, are skipped.
 */
class FleetUpdater(
    private val start: (ship: String, mode: UpdateMode) -> Sid,
    private val status: (Sid) -> Flow<Pair<String, String>?>,
    /** How long one host's update may take before it counts as failed. */
    private val timeoutMs: Long = UPDATE_TIMEOUT_MS,
    /**
     * The sha a host's harness reports now, asked fresh. With it, a restart
     * counts as done only once the host is back on the new commit; without
     * it, the update's word is taken.
     */
    private val harnessSha: (suspend (ship: String) -> String?)? = null,
    /** How long a restarted harness may take to come back. */
    private val restartTimeoutMs: Long = RESTART_TIMEOUT_MS,
    private val pollMs: Long = 5_000,
) {
    private val _running = MutableStateFlow(false)
    /** Whether a run is under way; only one at a time. */
    val running: StateFlow<Boolean> = _running.asStateFlow()

    /**
     * Start a run in [scope] unless one is under way: claimed at once, so a
     * second tap (or a return to the screen) never starts another. Returns
     * whether it started.
     */
    fun begin(scope: kotlinx.coroutines.CoroutineScope, plan: FleetPlan): Boolean {
        if (!_running.compareAndSet(false, true)) return false
        scope.launch {
            try { runSteps(plan) } finally { _running.value = false }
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
    suspend fun run(plan: FleetPlan) = runSteps(plan)

    private suspend fun runSteps(plan: FleetPlan) {
        _steps.value = plan.machines.map { it.ship to StepState.Waiting }
        for (m in plan.machines) {
            if (!m.online) { set(m.ship, StepState.Skipped("offline")); continue }
            if (!m.updatable) { set(m.ship, StepState.Skipped("harness too old to update itself")); continue }
            val sid = start(m.ship, UpdateMode.WhenIdle)
            set(m.ship, StepState.Updating(sid))
            val end = withTimeoutOrNull(timeoutMs) {
                status(sid).first { it != null && (it.first in FINISHED_STATUSES_ALL || it.second.startsWith(UPDATE_WAITING) || it.second.startsWith(UPDATE_MERGED_WAITING)) }
            }
            set(m.ship, when {
                end == null -> StepState.Failed("timed out")
                end.first == "done" && end.second.startsWith("already up to date") -> StepState.UpToDate
                end.first == "done" -> restarted(m.ship, restartTarget(end.second), m.sha)
                end.first !in FINISHED_STATUSES_ALL -> StepState.Pending(end.second)
                else -> StepState.Failed(end.second.ifBlank { end.first })
            })
        }
    }

    /** Wait for [ship] to come back on [target] (or, not knowing it, off [was]). */
    private suspend fun restarted(ship: String, target: String?, was: String?): StepState {
        val ask = harnessSha ?: return StepState.Done
        set(ship, StepState.Restarting(target))
        var now: String? = null
        val back = withTimeoutOrNull(restartTimeoutMs) {
            while (true) {
                val n = runCatching { ask(ship) }.getOrNull()
                now = n ?: now
                if (n != null && (if (target != null) sameSha(n, target) else was != null && !sameSha(n, was))) break
                delay(pollMs)
            }
        }
        return if (back != null) StepState.Done
        else StepState.Failed("restart not confirmed: still running ${now ?: was ?: "an unknown version"}" +
            (target?.let { ", not $it" } ?: ""))
    }

    private companion object {
        const val RESTART_TIMEOUT_MS = 3 * 60_000L
    }
}
