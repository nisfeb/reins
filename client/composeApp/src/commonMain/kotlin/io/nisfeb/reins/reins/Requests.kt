package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Feature requests (protocol 14): written now, run later. A request is held
 * until Start puts it in its app's queue; an app runs its queued requests one
 * at a time, each in a fresh session, the next starting when one finishes.
 * They live on our own ship (`/x/requests`, poke `reins-request`).
 */
enum class RequestStatus { Held, Queued, Running, Done, Stopped }

/** Where a started request runs: [agent] in [cwd] on [host], with start [opts] JSON. */
data class RequestRun(val host: String, val agent: String, val cwd: String, val opts: String)

data class Request(
    val id: String,
    val app: String,
    val text: String,
    val status: RequestStatus,
    /** Unix seconds. */
    val created: Long,
    /** Its place in its app's queue (unix s of its Start), while queued or running. */
    val queued: Long?,
    val run: RequestRun?,
    val sid: Sid?,
    /** How its last run went ("done", "its session failed: …", "waiting: …"). */
    val note: String,
)

private fun statusOf(s: String?): RequestStatus? = when (s) {
    "held" -> RequestStatus.Held
    "queued" -> RequestStatus.Queued
    "running" -> RequestStatus.Running
    "done" -> RequestStatus.Done
    "stopped" -> RequestStatus.Stopped
    else -> null
}

/** `/x/requests`; a malformed row is dropped. */
fun parseRequests(json: JsonElement): List<Request> = (json as? JsonArray).orEmpty().mapNotNull { e ->
    val o = e as? JsonObject ?: return@mapNotNull null
    val run = (o["run"] as? JsonObject)?.let { r ->
        val host = r["host"].asStr() ?: return@let null
        RequestRun(host, r["agent"].asStr().orEmpty(), r["cwd"].asStr().orEmpty(), r["opts"].asStr().orEmpty())
    }
    val sid = (o["sid"] as? JsonObject)?.let { s ->
        val c = s["controller"].asStr(); val k = s["key"].asStr()
        if (c != null && k != null) Sid(c, k) else null
    }
    Request(
        id = o["id"].asStr() ?: return@mapNotNull null,
        app = o["app"].asStr() ?: return@mapNotNull null,
        text = o["text"].asStr().orEmpty(),
        status = statusOf(o["status"].asStr()) ?: return@mapNotNull null,
        created = o["created"].asLong() ?: 0,
        queued = o["queued"].asLong(),
        run = run, sid = sid,
        note = o["note"].asStr().orEmpty(),
    )
}

/** Each app's requests, apps in name order, as the ship sends them within (queue order, then newest). */
fun requestsByApp(rs: List<Request>): List<Pair<String, List<Request>>> =
    rs.groupBy { it.app }.toSortedMap().map { (app, list) -> app to list }

/** A queued request's place in its app's queue, 1 for next; null when not queued. */
fun queuePlace(r: Request, all: List<Request>): Int? {
    if (r.status != RequestStatus.Queued || r.queued == null) return null
    return all.filter { it.app == r.app && it.status == RequestStatus.Queued && it.queued != null }
        .sortedBy { it.queued }.indexOfFirst { it.id == r.id } + 1
}

/** The desk's limits on a request (lib/reins +de-request-do), in UTF-8 bytes. */
const val REQUEST_APP_MAX_BYTES = 200
const val REQUEST_TEXT_MAX_BYTES = 32_768

/** Why the desk would refuse a request with this [app] and [text] for length; null when it fits. */
fun requestTooLong(app: String, text: String): String? =
    tooLong("The app name", app, REQUEST_APP_MAX_BYTES) ?: tooLong("The request", text, REQUEST_TEXT_MAX_BYTES)

fun requestAdd(app: String, text: String): JsonObject =
    buildJsonObject { put("action", "add"); put("app", app); put("text", text) }
fun requestEdit(id: String, app: String, text: String): JsonObject =
    buildJsonObject { put("action", "edit"); put("id", id); put("app", app); put("text", text) }
fun requestRemove(id: String): JsonObject = buildJsonObject { put("action", "remove"); put("id", id) }
fun requestUnqueue(id: String): JsonObject = buildJsonObject { put("action", "unqueue"); put("id", id) }
fun requestStop(id: String): JsonObject = buildJsonObject { put("action", "stop"); put("id", id) }
fun requestMove(id: String, up: Boolean): JsonObject =
    buildJsonObject { put("action", "move"); put("id", id); put("up", up) }
fun requestStart(id: String, run: RequestRun): JsonObject = buildJsonObject {
    put("action", "start"); put("id", id)
    put("run", buildJsonObject { put("host", run.host); put("agent", run.agent); put("cwd", run.cwd); put("opts", run.opts) })
}

/** Where to run a request: a Claude Code session in [cwd] on [host], with these picks. */
fun requestRun(app: String, host: String, cwd: String, account: String?, model: String, mode: String): RequestRun =
    RequestRun(host, "claude-code", cwd, startOpts(account, app, model.takeIf { it != "default" }, null, mode))
