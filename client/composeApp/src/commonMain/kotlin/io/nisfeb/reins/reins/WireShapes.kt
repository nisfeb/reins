package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Pure JSON builders for `reins` pokes and total parsers for facts/scries.
 *
 * Builders match the ship's PINNED wire formats exactly — `buildJsonObject`
 * preserves key insertion order, so keys are written in contract order and
 * `.toString()` is byte-stable. Parsers NEVER throw on foreign JSON; they
 * degrade to null / empty list / [SessionEvent.Unknown] using the safe
 * `JsonHelpers` accessors.
 */

// ---------------------------------------------------------------------------
// Builders — reins-do
// ---------------------------------------------------------------------------

/** Wraps a command in the `reins-do` envelope: `{"host":…,"command":{…}}`. */
fun reinsDo(host: String, command: JsonObject): JsonObject = buildJsonObject {
    put("host", host)
    put("command", command)
}

private fun sidObject(sid: Sid): JsonObject = buildJsonObject {
    put("controller", sid.controller)
    put("key", sid.key)
}

fun startSession(sid: Sid, agentId: String, cwd: String, opts: String): JsonObject = buildJsonObject {
    put("action", "start-session")
    put("sid", sidObject(sid))
    put("agentId", agentId)
    put("cwd", cwd)
    put("opts", opts)
}

fun sendTurn(sid: Sid, text: String): JsonObject = buildJsonObject {
    put("action", "send-turn")
    put("sid", sidObject(sid))
    put("text", text)
}

fun answerPermission(sid: Sid, reqId: String, allow: Boolean): JsonObject = buildJsonObject {
    put("action", "answer-permission")
    put("sid", sidObject(sid))
    put("reqId", reqId)
    put("verdict", if (allow) "allow" else "deny")
}

fun endSession(sid: Sid): JsonObject = buildJsonObject {
    put("action", "end-session")
    put("sid", sidObject(sid))
}

// ---------------------------------------------------------------------------
// Builders — reins-admin
// ---------------------------------------------------------------------------

/** `{"action":"allow"|"disallow"|"watch-device","ship":…}`. */
fun adminAction(action: String, ship: String): JsonObject = buildJsonObject {
    put("action", action)
    put("ship", ship)
}

// ---------------------------------------------------------------------------
// Parsers — total, never throw
// ---------------------------------------------------------------------------

private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
private fun JsonElement?.arr(): JsonArray? = this as? JsonArray

private fun parseSid(el: JsonElement?): Sid? {
    val o = el.obj() ?: return null
    val controller = o["controller"].asStr() ?: return null
    val key = o["key"].asStr() ?: return null
    return Sid(controller, key)
}

/** Parse a `reins-update` fact: `{"sid":…,"seq":N,"event":{…}}`. Null if malformed. */
fun parseUpdate(el: JsonElement): SessionUpdate? {
    val o = el.obj() ?: return null
    val sid = parseSid(o["sid"]) ?: return null
    val seq = o["seq"].asLong() ?: return null
    val event = parseEvent(o["event"] ?: return null)
    return SessionUpdate(sid, seq, event)
}

/** Parse the inner content string of an output event into an [OutputContent]. */
private fun parseOutputContent(content: String): OutputContent {
    val parsed = runCatching { Json.parseToJsonElement(content) }.getOrNull()
    val o = parsed as? JsonObject ?: return OutputContent.Raw(content)
    o["text"].asStr()?.let { return OutputContent.Text(it) }
    val tool = o["toolUse"] as? JsonObject
    if (tool != null) {
        val name = tool["name"].asStr()
        val input = tool["input"].asStr()
        if (name != null && input != null) return OutputContent.ToolUse(name, input)
    }
    return OutputContent.Raw(content)
}

/** Parse a session `event` object. Returns [SessionEvent.Unknown] on anything unrecognized — never throws. */
fun parseEvent(el: JsonElement): SessionEvent {
    val o = el.obj() ?: return SessionEvent.Unknown(el)
    return when (o["type"].asStr()) {
        "output" -> {
            val content = o["content"].asStr() ?: return SessionEvent.Unknown(el)
            SessionEvent.Output(parseOutputContent(content))
        }
        "permission-request" -> {
            val reqId = o["reqId"].asStr() ?: return SessionEvent.Unknown(el)
            val tool = o["tool"].asStr() ?: return SessionEvent.Unknown(el)
            val input = o["input"].asStr() ?: return SessionEvent.Unknown(el)
            SessionEvent.PermissionRequest(reqId, tool, input)
        }
        "status" -> {
            val status = o["status"].asStr() ?: return SessionEvent.Unknown(el)
            val detail = o["detail"].asStr() ?: ""
            SessionEvent.Status(status, detail)
        }
        else -> SessionEvent.Unknown(el)
    }
}

/** Parse `/x/devices`: `{"devices":[…]}`. Empty list on malformed. */
fun parseDevices(el: JsonElement): List<Device> {
    val arr = el.obj()?.get("devices").arr() ?: return emptyList()
    return arr.mapNotNull { item ->
        val o = item.obj() ?: return@mapNotNull null
        val ship = o["ship"].asStr() ?: return@mapNotNull null
        Device(ship, o["online"].let { (it as? JsonPrimitive)?.content?.toBooleanStrictOrNull() } ?: false, o["harness"].asStr() ?: "unknown")
    }
}

/** Parse `/x/inventory`: `{"harness":…,"agents":[…]}`. Null on malformed. */
fun parseInventory(el: JsonElement): Inventory? {
    val o = el.obj() ?: return null
    val harness = o["harness"].asStr() ?: return null
    val agents = o["agents"].arr().orEmpty().mapNotNull { item ->
        val a = item.obj() ?: return@mapNotNull null
        AgentDesc(
            id = a["id"].asStr() ?: return@mapNotNull null,
            type = a["type"].asStr() ?: "",
            name = a["name"].asStr() ?: "",
            meta = a["meta"].asStr() ?: "",
        )
    }
    return Inventory(harness, agents)
}

/** Parse `/x/sessions`: `[{sid,host,agentId,cwd,status,events}]`. Empty list on malformed. */
fun parseSessions(el: JsonElement): List<SessionSummary> {
    val arr = el.arr() ?: return emptyList()
    return arr.mapNotNull { item ->
        val o = item.obj() ?: return@mapNotNull null
        val sid = parseSid(o["sid"]) ?: return@mapNotNull null
        SessionSummary(
            sid = sid,
            host = o["host"].asStr() ?: return@mapNotNull null,
            agentId = o["agentId"].asStr() ?: "",
            cwd = o["cwd"].asStr() ?: "",
            status = o["status"].asStr() ?: "",
            events = o["events"].asLong() ?: 0L,
        )
    }
}

/** Parse `/x/session/<ship>/<key>/log/<from>`: ascending `[{seq,event}]`. Empty list on malformed. */
fun parseLogEntries(el: JsonElement): List<LogEntry> {
    val arr = el.arr() ?: return emptyList()
    return arr.mapNotNull { item ->
        val o = item.obj() ?: return@mapNotNull null
        val seq = o["seq"].asLong() ?: return@mapNotNull null
        val event = parseEvent(o["event"] ?: return@mapNotNull null)
        LogEntry(seq, event)
    }
}
