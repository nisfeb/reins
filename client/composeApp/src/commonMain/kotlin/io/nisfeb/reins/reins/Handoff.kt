package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Moving a Claude session to another machine and/or account: stop it if it
 * runs, carry its transcript there (the harness's handoff-copy on one
 * machine; handoff-export, then the chunks as turns to handoff-import,
 * between two), then start it on the target resuming the same Claude
 * session, with a note saying where it came from.
 */
data class HandoffRequest(
    val sid: Sid, val host: String, val cwd: String, val account: String?, val project: String?,
    val model: String?, val mode: String?,
    val toHost: String, val toCwd: String, val toAccount: String,
    /** The Claude session id; fetched from the session's log when null. */
    val claudeSession: String? = null,
    /** Whether this is a general (no-project) session. */
    val general: Boolean = false,
)

sealed interface HandoffProgress {
    data class Step(val text: String) : HandoffProgress
    /** [stopped]: the source session was stopped for the handoff and is not running now. */
    data class Failed(val text: String, val stopped: Boolean = false) : HandoffProgress
    data class Done(val sid: Sid, val host: String) : HandoffProgress
}

/**
 * Machines that can host a general (no-project) session, best first: the
 * ship's ranked [Dispatch.machines], else (for an older desk) distinct
 * machines seen across projects, Hermes, and scaffold hosts, defaulting to `/tmp`.
 */
fun generalMachines(dispatch: Dispatch?): List<MachineRank> {
    if (dispatch == null) return emptyList()
    if (dispatch.machines.isNotEmpty()) return dispatch.machines
    val seen = LinkedHashMap<String, MachineRank>()
    for (p in dispatch.projects) {
        for (m in p.machines) {
            seen.putIfAbsent(m.ship, MachineRank(
                ship = m.ship, path = "/tmp", branch = "", dirty = false, ahead = 0, behind = 0,
                reasons = m.reasons.filterNot { it == "dirty" || it.endsWith(" unpushed") || it.endsWith(" behind") },
            ))
        }
    }
    for (h in dispatch.hermes) {
        seen.putIfAbsent(h.ship, MachineRank(h.ship, "/tmp", "", false, 0, 0, emptyList()))
    }
    for (s in dispatch.scaffold) {
        seen.putIfAbsent(s.ship, MachineRank(s.ship, "/tmp", "", false, 0, 0, emptyList()))
    }
    return seen.values.toList()
}

/**
 * The machines holding [project]'s checkout (or any live machine for a general session), with its path there.
 * A general session's list leaves out machines that are paused or draining ([stateOf]); a project's list
 * comes already without them from the desk.
 */
fun handoffTargets(
    project: String?, dispatch: Dispatch?, general: Boolean = false,
    stateOf: (String) -> MachineState = { MachineState.Active },
): List<Pair<String, String>> {
    if (dispatch == null) return emptyList()
    if (general && project.isNullOrBlank()) {
        return generalMachines(dispatch).filter { stateOf(it.ship) == MachineState.Active }
            .map { it.ship to it.path.ifBlank { "/tmp" } }
    }
    if (project.isNullOrBlank()) return emptyList()
    return dispatch.projects.firstOrNull { it.name == project }?.machines.orEmpty().map { it.ship to it.path }
}

/** Why a handoff from host/account to toHost/toAccount cannot go, or null when it can. */
fun handoffRefusal(
    project: String?, dispatch: Dispatch?, host: String, account: String?, toHost: String, toAccount: String,
    general: Boolean = false,
    stateOf: (String) -> MachineState = { MachineState.Active },
): String? = when {
    host == toHost && account == toAccount -> "it is already there"
    host == toHost -> null
    general && project.isNullOrBlank() ->
        if (handoffTargets(project, dispatch, general = true, stateOf = stateOf).none { it.first == toHost }) "${shortShip(toHost)} is not available"
        else null
    project.isNullOrBlank() -> "the session has no project to find on another machine"
    handoffTargets(project, dispatch).none { it.first == toHost } -> "$project is not checked out on ${shortShip(toHost)}"
    else -> null
}

private fun rawObject(e: SessionEvent): JsonObject? {
    val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json ?: return null
    return runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
}

/** An export session's chunks in order, its sha256 and size, once every chunk and the checksum are in. */
fun handoffChunks(log: List<Pair<Long, SessionEvent>>): Triple<List<String>, String, Long>? {
    val chunks = mutableMapOf<Int, String>()
    var ready: JsonObject? = null
    for ((_, e) in log) {
        val o = rawObject(e) ?: continue
        (o["handoffChunk"] as? JsonObject)?.let { c ->
            val i = c["i"].asLong()?.toInt(); val d = c["data"].asStr()
            if (i != null && d != null) chunks[i] = d
        }
        (o["handoffReady"] as? JsonObject)?.let { ready = it }
    }
    val r = ready ?: return null
    val n = r["n"].asLong()?.toInt() ?: return null
    val sha = r["sha256"].asStr() ?: return null
    if ((0 until n).any { it !in chunks }) return null
    return Triple((0 until n).map { chunks.getValue(it) }, sha, r["bytes"].asLong() ?: 0)
}

/** [opts] (start opts JSON) with a note the started session logs. */
fun withNote(opts: String, note: String): String {
    val o = runCatching { Json.parseToJsonElement(opts) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
    return JsonObject(o + ("note" to kotlinx.serialization.json.JsonPrimitive(note))).toString()
}
