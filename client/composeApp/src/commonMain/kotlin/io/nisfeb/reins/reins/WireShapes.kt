package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.urbit.asBool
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

/** `{"sid","active"}`, mark `reins-seen` on our ship (state-22): [sid] read up to [active]. */
fun seenDo(sid: Sid, active: Long): JsonObject = buildJsonObject {
    put("sid", sidObject(sid))
    put("active", active)
}

fun startSession(sid: Sid, agentId: String, cwd: String, opts: String): JsonObject = buildJsonObject {
    put("action", "start-session")
    put("sid", sidObject(sid))
    put("agentId", agentId)
    put("cwd", cwd)
    put("opts", opts)
}

/** `images` is written only when there are some, so a plain turn is unchanged on the wire. */
fun sendTurn(sid: Sid, text: String, images: List<PendingImage> = emptyList()): JsonObject = buildJsonObject {
    put("action", "send-turn")
    put("sid", sidObject(sid))
    put("text", text)
    if (images.isNotEmpty()) {
        put("images", JsonArray(images.map { i ->
            buildJsonObject { put("mime", i.mime); put("data", i.base64()) }
        }))
    }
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

/** `{"action":"interrupt","sid":{…}}`: stop a session's current turn + subagents (v0.2.24), keeping it alive. */
fun interrupt(sid: Sid): JsonObject = buildJsonObject {
    put("action", "interrupt")
    put("sid", sidObject(sid))
}

/** `{"action":"set-mode","sid":{…},"mode":…}`: switch a live session's permission mode. */
fun setMode(sid: Sid, mode: String): JsonObject = buildJsonObject {
    put("action", "set-mode")
    put("sid", sidObject(sid))
    put("mode", mode)
}

/**
 * `{"action":"set-model","sid":{…},"model":…}`: switch a live session's model
 * (protocol 13) without sending a "/model" turn, so no user bubble shows.
 */
fun setModel(sid: Sid, model: String): JsonObject = buildJsonObject {
    put("action", "set-model")
    put("sid", sidObject(sid))
    put("model", model)
}

/** `{"action":"set-title","sid":{…},"title":…}`: rename a session (v0.2.27); a blank title reverts it. */
fun setTitle(sid: Sid, title: String): JsonObject = buildJsonObject {
    put("action", "set-title")
    put("sid", sidObject(sid))
    put("title", title)
}

/**
 * `{"action":"login","account":…,"token":…}` (v0.2.34): store a Claude
 * setup-token for an account and verify it. Carries no sid. The token is a
 * secret, forwarded straight to the host's harness; an older desk nacks it.
 */
fun login(account: String, token: String): JsonObject = buildJsonObject {
    put("action", "login")
    put("account", account)
    put("token", token)
}

// ---------------------------------------------------------------------------
// Builders — reins-task-do
// ---------------------------------------------------------------------------

private fun assigneeObject(a: Assignee): JsonObject = buildJsonObject {
    put("device", a.device)
    put("agent", a.agent)
    put("model", a.model)
}

/** `{"action":"add","project":…,"item":…,"assignee":{…},"cwd":…}`. */
fun taskAdd(project: String, item: String, assignee: Assignee, cwd: String): JsonObject = buildJsonObject {
    put("action", "add")
    put("project", project)
    put("item", item)
    put("assignee", assigneeObject(assignee))
    put("cwd", cwd)
}

/** `{"action":"add-card","project":…,"title":…,"item":…,"assignee":{…},"cwd":…,"opts":…,"ready":bool}` (protocol 23). */
fun taskAddCard(
    project: String,
    title: String,
    item: String,
    assignee: Assignee,
    cwd: String,
    opts: String = "",
    ready: Boolean = true,
): JsonObject = buildJsonObject {
    put("action", "add-card")
    put("project", project)
    put("title", title)
    put("item", item)
    put("assignee", assigneeObject(assignee))
    put("cwd", cwd)
    put("opts", opts)
    put("ready", ready)
}

/** `{"action":"edit","id":…,"project":…,"title":…,"item":…,"assignee":{…},"cwd":…,"opts":…}` (protocol 23). */
fun taskEdit(
    id: String,
    project: String,
    title: String,
    item: String,
    assignee: Assignee,
    cwd: String,
    opts: String = "",
): JsonObject = buildJsonObject {
    put("action", "edit")
    put("id", id)
    put("project", project)
    put("title", title)
    put("item", item)
    put("assignee", assigneeObject(assignee))
    put("cwd", cwd)
    put("opts", opts)
}

/** `{"action":"set-ready","id":…,"ready":bool}` (protocol 23). */
fun taskSetReady(id: String, ready: Boolean): JsonObject = buildJsonObject {
    put("action", "set-ready")
    put("id", id)
    put("ready", ready)
}

/** `{"action":"set-priority","id":…,"priority":N}` (protocol 23). */
fun taskSetPriority(id: String, priority: Long): JsonObject = buildJsonObject {
    put("action", "set-priority")
    put("id", id)
    put("priority", priority)
}

/** `{"action":"set-status","id":…,"status":"open"|"parked"|"done"|"cancelled"}`. */
fun taskSetStatus(id: String, status: String): JsonObject = buildJsonObject {
    put("action", "set-status")
    put("id", id)
    put("status", status)
}

/** `{"action":"prompt-now","id":…}`: run an open task now (a v0.2.8 host). */
fun taskPromptNow(id: String): JsonObject = buildJsonObject {
    put("action", "prompt-now")
    put("id", id)
}

/** `{"action":"delete","id":…}`. */
fun taskDelete(id: String): JsonObject = buildJsonObject {
    put("action", "delete")
    put("id", id)
}

// ---------------------------------------------------------------------------
// Builders — reins-admin
// ---------------------------------------------------------------------------

/** `{"action":"allow"|"disallow"|"watch-device","ship":…}`. */
fun adminAction(action: String, ship: String): JsonObject = buildJsonObject {
    put("action", action)
    put("ship", ship)
}

/**
 * `{"action":"own"|"disown","ship"[,"host"]}` (protocol 21): [ship] becomes (or stops being) an owner
 * of our own machine, or of [host] when given, which must be a machine we own.
 */
fun adminOwner(action: String, ship: String, host: String? = null): JsonObject = buildJsonObject {
    put("action", action)
    put("ship", ship)
    if (host != null) put("host", host)
}

/** `{"action":"accept-copy"|"copy-to","ship"}` (protocol 21): arm a copy from [ship] here, or send ours to [ship]. */
fun adminCopy(action: String, ship: String): JsonObject = buildJsonObject {
    put("action", action)
    put("ship", ship)
}

/**
 * `{"action":"set-task-host","host":…|null}`. The `host` field is REQUIRED by
 * the ship even when null — explicit null clears the host — so it is always
 * written ([put] with a null String emits JSON null).
 */
fun adminSetTaskHost(host: String?): JsonObject = buildJsonObject {
    put("action", "set-task-host")
    put("host", host)
}

/**
 * `{"action":"update-harness","ship","key","force"}`: an update-harness
 * session `[our key]` on [ship]; [force] ends its running sessions.
 */
fun adminUpdateHarness(ship: String, key: String, force: Boolean): JsonObject = buildJsonObject {
    put("action", "update-harness")
    put("ship", ship)
    put("key", key)
    put("force", force)
}

/** `{"action":"set-device-state","ship","state"}`: pause, drain or resume a machine ([state] is "paused", "draining" or "active"). */
fun adminSetDeviceState(ship: String, state: MachineState): JsonObject = buildJsonObject {
    put("action", "set-device-state")
    put("ship", ship)
    put("state", state.wire)
}

/**
 * `{"action":"forget-device","ship","force"}`: retire a machine. Without
 * [force] the ship refuses while the machine has live sessions or open
 * tasks; with it, it retires regardless and cancels those tasks.
 */
fun adminForgetDevice(ship: String, force: Boolean): JsonObject = buildJsonObject {
    put("action", "forget-device")
    put("ship", ship)
    put("force", force)
}

/** `{"action":"forget-session","sid":{…}}`: clear a finished session (a v0.2.4 ship). */
fun forgetSession(sid: Sid): JsonObject = buildJsonObject {
    put("action", "forget-session")
    put("sid", sidObject(sid))
}

/** `{"action":"forget-finished"[,"olderThanDays":N]}`: clear every finished session we control. */
fun adminForgetFinished(olderThanDays: Int?): JsonObject = buildJsonObject {
    put("action", "forget-finished")
    olderThanDays?.let { put("olderThanDays", it) }
}

/** `{"action":"set-starred","sid":…,"starred":true|false}` (state-25). */
fun adminSetStarred(sid: Sid, starred: Boolean): JsonObject = buildJsonObject {
    put("action", "set-starred")
    put("sid", sidObject(sid))
    put("starred", starred)
}

/** A `/sessions` fact, `{"forgotten":[sid…]}`: the sessions the ship forgot. */
fun parseForgotten(el: JsonElement): List<Sid> =
    ((el as? JsonObject)?.get("forgotten") as? JsonArray).orEmpty().mapNotNull { parseSid(it) }

/** A `/sessions` fact, `{"seen":{"sid":…,"active":N}}`: a device advanced a session's read mark. */
fun parseSeenFact(el: JsonElement): Pair<Sid, Long>? {
    val o = (el as? JsonObject)?.get("seen") as? JsonObject ?: return null
    val sid = parseSid(o["sid"]) ?: return null
    val active = o["active"].asLong() ?: return null
    return sid to active
}

/** A `/sessions` fact, `{"starred":{"sid":…,"starred":true|false}}`: a device toggled a star. */
fun parseStarredFact(el: JsonElement): Pair<Sid, Boolean>? {
    val o = (el as? JsonObject)?.get("starred") as? JsonObject ?: return null
    val sid = parseSid(o["sid"]) ?: return null
    val starred = o["starred"].asBool() ?: return null
    return sid to starred
}

/** `{"action":"set-tick","interval":…|null}`. Explicit null clears the tick. */
fun adminSetTick(interval: String?): JsonObject = buildJsonObject {
    put("action", "set-tick")
    put("interval", interval)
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
    o["mode"].asStr()?.let { return OutputContent.Mode(it) }
    if (o.size == 1) o["model"].asStr()?.let { return OutputContent.Model(it) }
    if (o.size == 1) when (o["turn"].asStr()) {
        "working" -> return OutputContent.Turn(true)
        "idle" -> return OutputContent.Turn(false)
        "unknown" -> return OutputContent.Turn(null)
    }
    if (o.size == 1 || (o.size == 2 && "action" in o)) o["note"].asStr()?.let { return OutputContent.Note(it, o["action"].asStr()) }
    if (o.size == 1) o["shell"].asStr()?.let { return OutputContent.Shell(it) }
    o["user"].asStr()?.let { return OutputContent.User(it, o["images"].asLong()?.toInt()?.coerceAtLeast(0) ?: 0) }
    val tool = o["toolUse"] as? JsonObject
    if (tool != null) {
        val name = tool["name"].asStr()
        val input = tool["input"].asStr()
        if (name != null && input != null) return OutputContent.ToolUse(name, input)
    }
    (o["tool"] as? JsonObject)?.let { t ->
        val id = t["id"].asStr(); val name = t["name"].asStr()
        if (id != null && name != null) return OutputContent.Tool(
            id, name, (t["input"] ?: JsonObject(emptyMap())).toString(),
            t["diff"].asStr(), t["diffTruncated"].asBool() == true,
        )
    }
    (o["subagent"] as? JsonObject)?.let { a ->
        val id = a["id"].asStr(); val status = a["status"].asStr()
        if (id != null && status != null) return OutputContent.Subagent(
            id, a["type"].asStr() ?: "agent", a["description"].asStr() ?: "", status, a["activity"].asStr() ?: "",
            a["tokens"].asLong(), a["durationMs"].asLong(), a["summary"].asStr(), a["startedAt"].asLong(),
        )
    }
    (o["review"] as? JsonObject)?.let { r -> parseReview(r)?.let { return it } }
    (o["usage"] as? JsonObject)?.let { u ->
        val input = u["inputTokens"].asLong(); val out = u["outputTokens"].asLong()
        if (input != null && out != null) return OutputContent.Usage(
            input, out, u["cacheRead"].asLong() ?: 0,
            (u["costUsd"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull(),
            u["cacheWrite"].asLong() ?: 0,
        )
    }
    if (o.size == 1) (o["commands"] as? JsonArray)?.let { arr ->
        return OutputContent.Commands(arr.mapNotNull { c ->
            c.asStr()?.let { SessionCommand(it) }
                ?: (c as? JsonObject)?.let { obj -> obj["name"].asStr()?.let { SessionCommand(it, obj["description"].asStr() ?: "") } }
        }.filter { it.name.isNotBlank() })
    }
    parseCheckpointContent(o)?.let { return it }
    (o["sessionSpend"] as? JsonObject)?.let { s ->
        return OutputContent.Spend(s["usd"].asLong() ?: 0, s["tokens"].asLong() ?: 0)
    }
    if (o.size == 1) o["sessionTitle"].asStr()?.let { return OutputContent.Label(it) }
    (o["toolResult"] as? JsonObject)?.let { r ->
        val id = r["id"].asStr(); val ok = r["ok"].asBool()
        if (id != null && ok != null) return OutputContent.ToolResult(
            id, ok, r["text"].asStr() ?: "", r["truncated"].asBool() == true,
            r["diff"].asStr(), r["diffTruncated"].asBool() == true,
        )
    }
    return OutputContent.Raw(content)
}

private fun count(e: JsonElement?): Long = (e.asLong() ?: 0L).coerceAtLeast(0L)

/** The checkpoint and rewind blocks of a Claude session's harness, or null when [o] is none of them. */
private fun parseCheckpointContent(o: JsonObject): OutputContent? {
    if (o.size != 1) return null
    (o["checkpoint"] as? JsonObject)?.let { c ->
        val id = c["id"].asStr() ?: return null
        return OutputContent.Checkpoint(id, count(c["n"]).toInt(), c["h"].asStr() ?: "")
    }
    (o["rewind"] as? JsonObject)?.let { r ->
        val id = r["id"].asStr() ?: return null
        val p = r["preview"] as? JsonObject ?: return null
        val named = strings(p["filesChanged"])
        return OutputContent.RewindPreview(
            id, p["canRewind"].asBool() == true, named, maxOf(count(p["files"]).toInt(), named.size),
            count(p["insertions"]), count(p["deletions"]), p["error"].asStr(),
        )
    }
    (o["rewound"] as? JsonObject)?.let { r ->
        val id = r["id"].asStr() ?: return null
        val named = strings(r["filesChanged"])
        return OutputContent.Rewound(id, maxOf(count(r["files"]).toInt(), named.size), named, count(r["skippedLinks"]).toInt(), r["error"].asStr())
    }
    return null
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
fun parseDevices(el: JsonElement): List<Device> = parseDeviceInfo(el).devices

/**
 * Parse `/x/devices` whole: each device with its health and state, and
 * `self`, this ship's own health and state. An older ship sends neither:
 * nulls, and every machine active.
 */
fun parseDeviceInfo(el: JsonElement): DeviceInfo {
    val o = el.obj() ?: return DeviceInfo(emptyList())
    val devices = o["devices"].arr().orEmpty().mapNotNull { item ->
        val d = item.obj() ?: return@mapNotNull null
        val ship = d["ship"].asStr() ?: return@mapNotNull null
        Device(
            ship, d["online"].let { (it as? JsonPrimitive)?.content?.toBooleanStrictOrNull() } ?: false,
            d["harness"].asStr() ?: "unknown", parseHealth(d["health"]),
            d["protocol"].asLong(), parseHarnessVersion(d["harnessVersion"]),
            machineState(d["state"].asStr()),
            parseOwnership(d["owners"]),
            role = d["role"].asStr() ?: "host",
        )
    }
    val self = o["self"].obj()
    return DeviceInfo(
        devices, parseHealth(self?.get("health")),
        o["protocol"].asLong(), parseHarnessVersion(self?.get("harnessVersion")),
        machineState(self?.get("state").asStr()),
        hasStates = self?.get("state").asStr() != null,
        selfOwners = parseOwnership(self?.get("owners")),
        selfRole = self?.get("role").asStr() ?: "host",
    )
}

/** Parse `/x/watchdog`: per-ship watchdog state, checks and mutes (protocol 22). */
fun parseWatchdogAll(el: JsonElement): Map<String, WatchdogHost> =
    el.obj().orEmpty().mapNotNull { (ship, v) ->
        val o = v.obj() ?: return@mapNotNull null
        val checks = o["checks"].arr().orEmpty().mapNotNull { ce ->
            val co = ce.obj() ?: return@mapNotNull null
            val id = co["id"].asStr() ?: return@mapNotNull null
            WatchdogCheck(
                id = id,
                name = co["name"].asStr() ?: id,
                severity = co["severity"].asStr() ?: "critical",
                status = co["status"].asStr() ?: "ok",
                detail = co["detail"].asStr() ?: "",
                latencyMs = co["latencyMs"].asLong(),
                streak = co["streak"].asLong() ?: 0,
                since = co["since"].asLong(),
                alerted = co["alerted"].asBool() == true,
                muted = co["muted"].asBool() == true,
                muteUntil = co["muteUntil"].asLong(),
            )
        }
        ship to WatchdogHost(
            ship = ship,
            name = o["name"].asStr() ?: ship,
            role = o["role"].asStr() ?: "host",
            enabled = o["enabled"].asBool() != false,
            intervalS = o["intervalS"].asLong() ?: 60,
            missAfterS = o["missAfterS"].asLong() ?: 180,
            remindS = o["remindS"].asLong() ?: 3600,
            lastBeat = o["lastBeat"].asLong(),
            hostDown = o["hostDown"].asBool() == true,
            downSince = o["downSince"].asLong(),
            hostAlerted = o["hostAlerted"].asBool() == true,
            hostMuted = o["hostMuted"].asBool() == true,
            hostMuteUntil = o["hostMuteUntil"].asLong(),
            heartbeatMuted = o["heartbeatMuted"].asBool() == true,
            checks = checks,
        )
    }.toMap()

/** Build `%reins-watchdog` mute JSON poke (`minutes == null` mutes until unmuted). */
fun watchdogMute(ship: String, check: String?, minutes: Int?): JsonObject = buildJsonObject {
    put("action", "mute")
    put("ship", ship)
    if (check != null) put("check", check)
    if (minutes != null) put("minutes", minutes)
}

/** Build `%reins-watchdog` unmute JSON poke (`check == null` unmutes the whole host). */
fun watchdogUnmute(ship: String, check: String?): JsonObject = buildJsonObject {
    put("action", "unmute")
    put("ship", ship)
    if (check != null) put("check", check)
}

/** Parse `/x/history`: each machine's history by ship; empty on malformed. */
fun parseHistoryAll(el: JsonElement): Map<String, List<Sample>> =
    el.obj().orEmpty().mapValues { (_, v) -> parseHistory(v) }

/** A history, `[[at, diskMb, memMb, usage|null]]`; malformed samples are skipped. */
fun parseHistory(el: JsonElement?): List<Sample> = el.arr().orEmpty().mapNotNull { item ->
    val a = item.arr() ?: return@mapNotNull null
    if (a.size != 4) return@mapNotNull null
    Sample(
        a[0].asLong() ?: return@mapNotNull null, a[1].asLong() ?: return@mapNotNull null,
        a[2].asLong() ?: return@mapNotNull null, a[3].asLong(),
    )
}

/** `/x/usage`: per-ship provider usage (windows + spend); malformed entries dropped. */
fun parseUsageAll(el: JsonElement): Map<String, DeviceUsage> =
    el.obj().orEmpty().mapValues { (_, v) -> parseDeviceUsage(v) }

private fun parseDeviceUsage(el: JsonElement?): DeviceUsage {
    val o = el.obj()
    val accounts = o?.get("accounts").arr().orEmpty().mapNotNull { a ->
        val ao = a.obj() ?: return@mapNotNull null
        AccountUsage(
            ao["account"].asStr() ?: return@mapNotNull null,
            ao["windows"].arr().orEmpty().mapNotNull { w ->
                val wo = w.obj() ?: return@mapNotNull null
                UsageWindow(
                    wo["window"].asStr() ?: return@mapNotNull null,
                    wo["util"].asLong() ?: 0, wo["resets"].asLong() ?: 0, wo["status"].asStr() ?: "",
                )
            },
            ao["at"].asLong() ?: 0,
        )
    }
    val spend = o?.get("spend").obj()?.let {
        SpendInfo(it["today"].asLong() ?: 0, it["cap"].asLong() ?: 0, it["remaining"].asLong())
    }
    return DeviceUsage(accounts, spend)
}

/**
 * `/x/logins`: per-ship login-verification results (v0.2.34), keyed by ship,
 * each an array of {account, ok, detail, at}. Malformed entries are dropped.
 * Secret-free: no token is ever on the wire.
 */
fun parseLoginsAll(el: JsonElement): Map<String, List<LoginResult>> =
    el.obj().orEmpty().mapValues { (_, v) ->
        v.arr().orEmpty().mapNotNull { r ->
            val o = r.obj() ?: return@mapNotNull null
            LoginResult(
                o["account"].asStr() ?: return@mapNotNull null,
                o["ok"].asBool() == true,
                o["detail"].asStr() ?: "",
                o["at"].asLong() ?: 0,
            )
        }
    }

/** A harness version object; null when missing, null or malformed. */
fun parseHarnessVersion(el: JsonElement?): HarnessVersion? {
    val h = el.obj() ?: return null
    return HarnessVersion(
        h["version"].asStr() ?: return null, h["sha"].asStr() ?: return null,
        h["protocol"].asLong() ?: return null,
    )
}

/** A health object; null when missing, null or malformed. */
fun parseHealth(el: JsonElement?): Health? {
    val h = el.obj() ?: return null
    fun n(k: String) = h[k].asLong()
    return Health(
        diskFreeMb = n("diskFreeMb") ?: return null, load1 = n("load1") ?: return null,
        memFreeMb = n("memFreeMb") ?: return null, memTotalMb = n("memTotalMb") ?: return null,
        pierMb = n("pierMb") ?: return null, uptimeS = n("uptimeS") ?: return null,
        comet = h["comet"].asStr() ?: return null, at = n("at") ?: return null,
    )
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

/**
 * Parse `/x/sessions`: `[{sid,host,agentId,cwd,status,events,title,project,
 * account,mode,opts,created,active}]`. Empty list on malformed.
 */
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
            title = o["title"].asStr() ?: "",
            project = o["project"].asStr() ?: "",
            account = o["account"].asStr() ?: "",
            mode = o["mode"].asStr() ?: "",
            opts = o["opts"].asStr() ?: "",
            created = o["created"].asLong() ?: 0L,
            active = o["active"].asLong() ?: 0L,
            turn = when ((o["working"] as? kotlinx.serialization.json.JsonPrimitive)?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.content) {
                "true" -> TurnState.Working
                "false" -> TurnState.Idle
                else -> null
            },
            // spend is additive: an older desk omits it, leaving the default zero
            spend = o["spend"].obj()?.let {
                SessionSpend(it["usd"].asLong() ?: 0L, it["tokens"].asLong() ?: 0L)
            } ?: SessionSpend(),
            // git is additive (F2): absent or null on an older desk, or a non-git cwd
            git = o["git"].obj()?.let {
                val branch = it["branch"].asStr() ?: return@let null
                GitState(branch, it["ahead"].asLong() ?: 0L, it["behind"].asLong() ?: 0L,
                    it["dirty"].asLong() ?: 0L, it["commits"].asLong() ?: 0L)
            },
            // needsAttention is additive (F3): absent or null on an older desk,
            // or when nothing is warranted; otherwise an object with a reason
            needsAttention = o["needsAttention"].obj()?.get("reason").asStr(),
            // seen is additive (state-22): absent or null on an older desk
            seen = o["seen"].asLong(),
            // starred is additive (state-25): absent on an older desk
            starred = o["starred"].asBool() == true,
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

/**
 * Parse `/x/session/<ship>/<key>/stamps/<from>`: ascending `[{seq,at}]`,
 * when the ship logged each entry, as seq to unix ms. An `at` too small
 * to be ms is taken as seconds. Malformed items are skipped.
 */
fun parseStamps(el: JsonElement): Map<Long, Long> {
    val arr = el.arr() ?: return emptyMap()
    val out = LinkedHashMap<Long, Long>()
    for (item in arr) {
        val o = item.obj() ?: continue
        val seq = o["seq"].asLong() ?: continue
        val at = o["at"].asLong()?.takeIf { it > 0 } ?: continue
        out[seq] = if (at < UNIX_MS_FLOOR) at * 1000 else at
    }
    return out
}

/** Below this a unix time is seconds, not ms (as ms it would be 1973). */
private const val UNIX_MS_FLOOR = 100_000_000_000L

// ---------------------------------------------------------------------------
// Parsers — tasks
// ---------------------------------------------------------------------------

private fun parseAssignee(el: JsonElement?): Assignee? {
    val o = el.obj() ?: return null
    val device = o["device"].asStr() ?: return null
    val agent = o["agent"].asStr() ?: return null
    val model = o["model"].asStr() ?: return null
    return Assignee(device, agent, model)
}

/** Parse a single task object (scry element / snapshot `task`). Null on malformed. */
fun parseTask(el: JsonElement?): Task? {
    val o = el.obj() ?: return null
    val id = o["id"].asStr() ?: return null
    val project = o["project"].asStr() ?: return null
    val item = o["item"].asStr() ?: return null
    val assignee = parseAssignee(o["assignee"]) ?: return null
    val cwd = o["cwd"].asStr() ?: return null
    val status = o["status"].asStr() ?: return null
    val created = o["created"].asStr() ?: return null
    val creator = o["creator"].asStr() ?: return null
    // null when the field is JSON null or absent.
    val lastPrompted = o["lastPrompted"].asStr()
    val session = parseSid(o["session"])
    return Task(id, project, item, assignee, cwd, status, created, creator, lastPrompted, session,
        o["lastRun"].asLong() ?: daToUnix(lastPrompted), parseTaskResult(o["result"]),
        machineState(o["held"].asStr()).takeIf { it != MachineState.Active },
        parseTaskMeta(o["meta"]))
}

/** A task's result: `{"status","text","at","session"}`; null when absent or malformed. */
fun parseTaskResult(el: JsonElement?): TaskResult? {
    val o = el.obj() ?: return null
    return TaskResult(
        o["status"].asStr() ?: return null, o["text"].asStr() ?: return null,
        o["at"].asLong() ?: return null, parseSid(o["session"]),
    )
}

/** Parse `/x/tasks`: JSON array of task objects. Empty list on malformed. */
fun parseTasks(el: JsonElement): List<Task> =
    el.arr()?.mapNotNull { parseTask(it) } ?: emptyList()

/** Parse a `reins-task-update` fact: `{"type":"snapshot","task":{…}}` or `{"type":"removed","id":…}`. Null if malformed. */
fun parseTaskUpdate(el: JsonElement): TaskUpdate? {
    val o = el.obj() ?: return null
    return when (o["type"].asStr()) {
        "snapshot" -> parseTask(o["task"])?.let { TaskUpdate.Snapshot(it) }
        "removed" -> o["id"].asStr()?.let { TaskUpdate.Removed(it) }
        "result" -> o["id"].asStr()?.let { id -> parseTaskResult(o["result"])?.let { TaskUpdate.Result(id, it) } }
        "meta" -> o["id"].asStr()?.let { id -> parseTaskMeta(o["meta"])?.let { TaskUpdate.Meta(id, it) } }
        else -> null
    }
}

/** Parse `/x/task-host`: `{"host":…|null,"tick":…|null}`. Both null on malformed. */
fun parseTaskHost(el: JsonElement): TaskHost {
    val o = el.obj() ?: return TaskHost(null, null)
    val problems = (o["problems"] as? JsonArray)?.mapNotNull { it.asStr() } ?: emptyList()
    val unmoved = (o["unmoved"] as? JsonArray)?.mapNotNull { u ->
        val m = u.obj() ?: return@mapNotNull null
        "${m["item"].asStr() ?: m["id"].asStr() ?: "?"} → ${m["to"].asStr() ?: "?"}: ${m["why"].asStr() ?: "moving"}"
    } ?: emptyList()
    return TaskHost(o["host"].asStr(), o["tick"].asStr(), o["nextTick"].asLong(), problems, unmoved)
}

// ---------------------------------------------------------------------------
// Fleet dispatch
// ---------------------------------------------------------------------------

private fun strings(el: JsonElement?): List<String> =
    (el as? JsonArray)?.mapNotNull { it.asStr() } ?: emptyList()

private fun parseMachineRank(mo: JsonObject): MachineRank? = MachineRank(
    ship = mo["ship"].asStr() ?: return null,
    path = mo["path"].asStr() ?: return null,
    branch = mo["branch"].asStr() ?: "",
    dirty = mo["dirty"].asBool() ?: false,
    ahead = mo["ahead"].asLong() ?: 0, behind = mo["behind"].asLong() ?: 0,
    reasons = strings(mo["reasons"]),
)

private fun parseMachineRanks(el: JsonElement?): List<MachineRank> =
    (el as? JsonArray)?.mapNotNull { m -> (m as? JsonObject)?.let(::parseMachineRank) } ?: emptyList()

fun parseDispatch(el: JsonElement?): Dispatch {
    val o = el as? JsonObject ?: return Dispatch(emptyList(), emptyList(), emptyList())
    val projects = (o["projects"] as? JsonArray)?.mapNotNull { p ->
        val po = p as? JsonObject ?: return@mapNotNull null
        val name = po["name"].asStr() ?: return@mapNotNull null
        // the machines that hold it but take no new work (paused, draining); none from an older ship
        val held = (po["held"] as? JsonArray)?.mapNotNull { m ->
            val mo = m as? JsonObject ?: return@mapNotNull null
            val state = machineState(mo["state"].asStr()).takeIf { it != MachineState.Active } ?: return@mapNotNull null
            parseMachineRank(mo)?.let { HeldMachine(it, state) }
        } ?: emptyList()
        ProjectChoice(name, parseMachineRanks(po["machines"]), po["lastActivity"].asLong() ?: 0, held)
    } ?: emptyList()
    val machines = parseMachineRanks(o["machines"])
    val accounts = (o["accounts"] as? JsonArray)?.mapNotNull { a ->
        val ao = a as? JsonObject ?: return@mapNotNull null
        AccountRank(ao["account"].asStr() ?: return@mapNotNull null, ao["worst"].asLong() ?: 0,
                    ao["limited"].asBool() ?: false, strings(ao["reasons"]))
    } ?: emptyList()
    val hermes = (o["hermes"] as? JsonArray)?.mapNotNull { h ->
        val ho = h as? JsonObject ?: return@mapNotNull null
        HermesSpend(ho["ship"].asStr() ?: return@mapNotNull null,
                    ho["todayCents"].asLong(), ho["capCents"].asLong(), ho["remainingCents"].asLong())
    } ?: emptyList()
    val scaffold = (o["scaffold"] as? JsonArray)?.mapNotNull { h ->
        val ho = h as? JsonObject ?: return@mapNotNull null
        ScaffoldHost(ho["ship"].asStr() ?: return@mapNotNull null, ho["memFreeMb"].asLong())
    } ?: emptyList()
    val defaults = (o["defaults"] as? JsonObject)?.mapNotNull { (project, v) ->
        val d = v as? JsonObject ?: return@mapNotNull null
        val host = d["host"].asStr() ?: return@mapNotNull null
        project to ProjectDefaults(host, d["agent"].asStr() ?: "", d["account"].asStr() ?: "",
            d["model"].asStr() ?: "", d["mode"].asStr() ?: "")
    }?.toMap().orEmpty()
    return Dispatch(projects, accounts, hermes, scaffold, defaults, machines)
}

/** Session opts for a dispatched start. Null fields are left out. */
fun startOpts(
    account: String?, project: String?, model: String?, resume: String?,
    permissionMode: String? = null,
    /** Reasoning effort to start in (low..max); null sends none. Start-only. */
    effort: String? = null,
    /** A line-mode shell: the harness opens one only when asked in so many words. */
    shell: Boolean = false,
    /** A general-purpose session not associated with a project: the full prompt, memory and tools, run in a scratch directory. */
    general: Boolean = false,
): String = buildJsonObject {
    if (shell) put("shell", true)
    if (general) put("general", true)
    account?.let { put("account", it) }
    project?.let { put("project", it) }
    model?.let { put("model", it) }
    resume?.let { put("resume", it) }
    permissionMode?.let { put("permissionMode", it) }
    effort?.let { put("effort", it) }
}.toString()

/** Whether [opts] (start opts JSON) marks a general (no-project) session. */
fun isGeneralOpts(opts: String?): Boolean {
    if (opts.isNullOrBlank()) return false
    return runCatching {
        (Json.parseToJsonElement(opts) as? JsonObject)?.get("general").asBool() == true
    }.getOrDefault(false)
}

/** The Claude session id the harness logged, if any (for Resume). */
fun claudeSessionId(log: List<Pair<Long, SessionEvent>>): String? = loggedSessionId(log, "claudeSession")

/** The conversation id the harness logged under [key] (see [resumeKey]), if any. */
fun loggedSessionId(log: List<Pair<Long, SessionEvent>>, key: String): String? =
    log.firstNotNullOfOrNull { (_, e) ->
        val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json ?: return@firstNotNullOfOrNull null
        runCatching { (Json.parseToJsonElement(raw) as? JsonObject)?.get(key).asStr() }.getOrNull()
    }

/**
 * Where an agent's harness logs the conversation a restart resumes: Claude
 * Code's SDK session, or an ACP agent's session. Null
 * for an agent that always starts afresh.
 */
fun resumeKey(agentId: String): String? = when (agentId) {
    "claude-code" -> "claudeSession"
    "antigravity", "hermes" -> "acpSession"
    else -> null
}

/** [opts] (start opts JSON) resuming the conversation [id]; as they are when there is none. */
fun withResume(opts: String, id: String?): String {
    if (id == null) return opts
    val o = runCatching { Json.parseToJsonElement(opts) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
    return JsonObject(o + ("resume" to JsonPrimitive(id))).toString()
}

/** Start opts for the new-project agent. A plain project carries its root. */
fun newProjectOpts(name: String, github: Boolean, plain: Boolean = false, root: String? = null): String = buildJsonObject {
    put("name", name)
    put("github", github)
    if (plain) put("plain", true)
    if (plain && root != null) put("root", root)
}.toString()

/**
 * The project roots a machine's harness holds, from the new-project agent's
 * meta (`{"projectRoots":[…]}`); empty when it has none or is an older harness.
 * These are offered as a picker for a plain (no-hoon) project.
 */
fun newProjectRoots(agents: List<AgentDesc>?): List<String> {
    val meta = agents?.firstOrNull { it.id == "new-project" }?.meta ?: return emptyList()
    val arr = runCatching { (Json.parseToJsonElement(meta) as? JsonObject)?.get("projectRoots") as? JsonArray }.getOrNull()
        ?: return emptyList()
    return arr.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
}

/** Start opts that make the new-project agent undo a failed run. */
fun cleanupOpts(name: String): String = buildJsonObject {
    put("name", name)
    put("cleanup", true)
}.toString()

// ---------------------------------------------------------------------------
// The controller's message queue (v0.2.16), mark `reins-queue` on our ship
// ---------------------------------------------------------------------------

/**
 * A message waiting on our ship for its session's turn; [images] is a
 * count. [cid] is the sending client's own id for it; [sending] marks the
 * one handed to its host and not yet acked (it can no longer be changed).
 * [held]: its host gave no answer, so it may have landed; it waits for
 * the host, or for the user to send it now or delete it.
 */
data class QueuedMsg(val id: String, val text: String, val images: Int, val at: Long,
                     val cid: String = "", val sending: Boolean = false, val held: Boolean = false)

private fun queueBody(action: String, sid: Sid, rest: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject =
    buildJsonObject {
        put("action", action)
        put("sid", sidObject(sid))
        rest()
    }

/** A send: queued while the session works, else delivered. [now] joins the running turn; [cid] is ours for it. */
fun queueSend(sid: Sid, text: String, images: List<PendingImage>, now: Boolean, cid: String): JsonObject = queueBody("send", sid) {
    put("text", text)
    if (images.isNotEmpty()) {
        put("images", JsonArray(images.map { i ->
            buildJsonObject { put("mime", i.mime); put("data", i.base64()) }
        }))
    }
    put("now", now)
    put("cid", cid)
}

fun queueEdit(sid: Sid, id: String, text: String): JsonObject = queueBody("edit", sid) { put("id", id); put("text", text) }
fun queueDelete(sid: Sid, id: String): JsonObject = queueBody("delete", sid) { put("id", id) }
/** Move [id] to place [to] among the others, oldest first. */
fun queueMove(sid: Sid, id: String, to: Int): JsonObject = queueBody("move", sid) { put("id", id); put("to", to) }
/** Send [id] now, into the running turn. */
fun queueNow(sid: Sid, id: String): JsonObject = queueBody("now", sid) { put("id", id) }
/** A restarted session [to] takes [sid]'s queue. */
fun queueAdopt(sid: Sid, to: Sid): JsonObject = queueBody("adopt", sid) { put("to", sidObject(to)) }

/** A `/queue` fact or `/x/queue` row: `{"sid":…,"queue":[{id,text,images,at}]}`. */
fun parseQueue(el: JsonElement): Pair<Sid, List<QueuedMsg>>? {
    val o = el.obj() ?: return null
    val sid = parseSid(o["sid"]) ?: return null
    val q = o["queue"] as? JsonArray ?: return null
    return sid to q.mapNotNull { e ->
        val m = e.obj() ?: return@mapNotNull null
        QueuedMsg(m["id"].asStr() ?: return@mapNotNull null, m["text"].asStr() ?: return@mapNotNull null,
            m["images"].asLong()?.toInt() ?: 0, m["at"].asLong() ?: 0,
            m["cid"].asStr() ?: "", m["sending"].asBool() ?: false, m["held"].asBool() ?: false)
    }
}

/**
 * [n] as Hoon writes a @ud (1.502), as a session path or log scry must
 * carry it: the ship reads it with `slaw %ud`, which refuses "1502".
 */
fun udText(n: Long): String = n.toString().reversed().chunked(3).joinToString(".").reversed()

/** A `{"review":{...}}` block, or null when it lacks what one needs. */
fun parseReview(r: JsonObject): OutputContent.Review? {
    val id = r["id"].asStr() ?: return null
    val status = r["status"].asStr() ?: return null
    val round = r["round"].asLong()?.toInt() ?: return null
    return OutputContent.Review(
        id = id, reviewer = r["reviewer"].asStr() ?: "reviewer", model = r["model"].asStr(),
        round = round, rounds = r["rounds"].asLong()?.toInt() ?: round, status = status,
        verdict = r["verdict"].asStr(), summary = r["summary"].asStr(),
        findings = (r["findings"] as? JsonArray).orEmpty().mapNotNull { f ->
            val o = f as? JsonObject ?: return@mapNotNull null
            val issue = o["issue"].asStr() ?: return@mapNotNull null
            ReviewFinding(
                id = o["id"].asLong()?.toInt() ?: 0, severity = o["severity"].asStr() ?: "major", issue = issue,
                file = o["file"].asStr(), line = o["line"].asLong()?.toInt(), fix = o["fix"].asStr(), status = o["status"].asStr(),
            )
        },
        pr = r["pr"].asLong()?.toInt(), comment = r["comment"].asStr(), detail = r["detail"].asStr(),
    )
}
