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
)

sealed interface HandoffProgress {
    data class Step(val text: String) : HandoffProgress
    /** [stopped]: the source session was stopped for the handoff and is not running now. */
    data class Failed(val text: String, val stopped: Boolean = false) : HandoffProgress
    data class Done(val sid: Sid, val host: String) : HandoffProgress
}

/** The machines holding [project]'s checkout, with its path there: the only places a handoff can go. */
fun handoffTargets(project: String?, dispatch: Dispatch?): List<Pair<String, String>> {
    if (project.isNullOrBlank() || dispatch == null) return emptyList()
    return dispatch.projects.firstOrNull { it.name == project }?.machines.orEmpty().map { it.ship to it.path }
}

/** Why a handoff from host/account to toHost/toAccount cannot go, or null when it can. */
fun handoffRefusal(project: String?, dispatch: Dispatch?, host: String, account: String?, toHost: String, toAccount: String): String? = when {
    host == toHost && account == toAccount -> "it is already there"
    host == toHost -> null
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
