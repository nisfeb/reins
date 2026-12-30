package io.nisfeb.reins.reins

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
 * Scheduled runs (protocol 13): a saved prompt fired into a project on a
 * cadence, each fire a fresh session. They live on our own ship, which fires
 * them; the client lists (`/x/schedules`) and edits them (`reins-schedule`).
 */

/** When a schedule fires, in its own time zone. */
sealed interface Cadence {
    data class Hourly(val minute: Int) : Cadence
    data class Daily(val hour: Int, val minute: Int) : Cadence
    data class Every(val hours: Int) : Cadence
    /** [day] 0 Sunday .. 6 Saturday. */
    data class Weekly(val day: Int, val hour: Int, val minute: Int) : Cadence
    /** New mail in connection [id] (protocol 20). */
    data class Mail(val id: String) : Cadence
    /** A POST to the schedule's webhook (protocol 20). */
    data object Hook : Cadence
}

/** Does it wait on an event, not the clock? */
val Cadence.event: Boolean get() = this is Cadence.Mail || this is Cadence.Hook

/** What a schedule starts: an [agent] in [cwd] on [host], with start [opts] JSON and the first turn, [prompt]. */
data class ScheduleTarget(val host: String, val agent: String, val cwd: String, val opts: String, val prompt: String)

/** A schedule's last fire: when ([at], unix s), the session it started, and how it went. */
data class ScheduleLast(val at: Long, val sid: Sid, val result: String)

/** How a run went (protocol 18): it had something to say, said only [SILENT], failed, or did not start. */
enum class RunOutcome(val wire: String) {
    Reported("reported"), Quiet("quiet"), Failed("failed"), Skipped("skipped");
    companion object { fun of(s: String?): RunOutcome? = entries.firstOrNull { it.wire == s } }
}

/** One run of a schedule: when ([at], unix s), its session, how it went, and its last text (or a skip's reason). */
data class ScheduleRun(val at: Long, val sid: Sid, val outcome: RunOutcome, val text: String)

/**
 * One schedule. [offsetMinutes] is its zone, minutes east of UTC (UTC-4 is
 * -240); [next] when it fires next, unix seconds.
 */
data class Schedule(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val target: ScheduleTarget,
    val cadence: Cadence,
    val offsetMinutes: Int,
    val next: Long,
    val last: ScheduleLast?,
    /** Asks for quiet runs: its prompt ends with the [SILENT] line (protocol 18; an older desk sends none). */
    val quiet: Boolean = false,
    /** Its newest runs, newest first, 20 at most. */
    val runs: List<ScheduleRun> = emptyList(),
    /** Its failures in a row. */
    val streak: Int = 0,
    /** A run is in flight. */
    val running: Boolean = false,
    /** A webhook schedule's token, which its URL ends in (protocol 20). */
    val hook: String? = null,
)

/** A cadence's fields in range, as the desk checks them. */
fun cadenceOk(c: Cadence): Boolean = when (c) {
    is Cadence.Hourly -> c.minute in 0..59
    is Cadence.Daily -> c.hour in 0..23 && c.minute in 0..59
    is Cadence.Every -> c.hours in 1..168
    is Cadence.Weekly -> c.day in 0..6 && c.hour in 0..23 && c.minute in 0..59
    is Cadence.Mail -> c.id.isNotBlank()
    Cadence.Hook -> true
}

private val DAYS = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
private fun hm(h: Int, m: Int) = "${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}"

/**
 * "Every day at 09:00", "Every hour at :30", "Every 6 hours", "Every Monday at
 * 09:00", "When mail arrives in Fastmail", "When its web address is called".
 * [connName] names a mail cadence's connection.
 */
fun cadenceLabel(c: Cadence, connName: (String) -> String? = { null }): String = when (c) {
    is Cadence.Mail -> "When mail arrives in ${connName(c.id) ?: "a removed connection"}"
    Cadence.Hook -> "When its web address is called"
    is Cadence.Hourly -> "Every hour at :${c.minute.toString().padStart(2, '0')}"
    is Cadence.Daily -> "Every day at ${hm(c.hour, c.minute)}"
    is Cadence.Every -> if (c.hours == 1) "Every hour" else "Every ${c.hours} hours"
    is Cadence.Weekly -> "Every ${DAYS.getOrNull(c.day) ?: "day ${c.day}"} at ${hm(c.hour, c.minute)}"
}

/** "UTC", "UTC-4", "UTC+5:30". */
fun offsetLabel(minutes: Int): String {
    if (minutes == 0) return "UTC"
    val sign = if (minutes < 0) "-" else "+"
    val a = kotlin.math.abs(minutes)
    return "UTC$sign${a / 60}" + if (a % 60 != 0) ":${(a % 60).toString().padStart(2, '0')}" else ""
}

fun cadenceJson(c: Cadence): JsonObject = buildJsonObject {
    when (c) {
        is Cadence.Hourly -> { put("kind", "hourly"); put("minute", c.minute) }
        is Cadence.Daily -> { put("kind", "daily"); put("hour", c.hour); put("minute", c.minute) }
        is Cadence.Every -> { put("kind", "every"); put("hours", c.hours) }
        is Cadence.Weekly -> { put("kind", "weekly"); put("day", c.day); put("hour", c.hour); put("minute", c.minute) }
        is Cadence.Mail -> { put("kind", "mail"); put("connection", c.id) }
        Cadence.Hook -> put("kind", "hook")
    }
}

private fun sidOf(e: JsonElement?): Sid? = (e as? JsonObject)?.let { s ->
    val c = s["controller"].asStr(); val k = s["key"].asStr()
    if (c != null && k != null) Sid(c, k) else null
}

private fun runOf(e: JsonElement): ScheduleRun? {
    val o = e as? JsonObject ?: return null
    val outcome = RunOutcome.of(o["outcome"].asStr()) ?: return null
    val sid = sidOf(o["sid"]) ?: return null
    return ScheduleRun(o["at"].asLong() ?: 0, sid, outcome, o["text"].asStr().orEmpty())
}

private fun cadenceOf(o: JsonObject?): Cadence? {
    o ?: return null
    fun n(k: String) = o[k].asLong()?.toInt()
    return when (o["kind"].asStr()) {
        "hourly" -> n("minute")?.let { Cadence.Hourly(it) }
        "daily" -> { val h = n("hour"); val m = n("minute"); if (h != null && m != null) Cadence.Daily(h, m) else null }
        "every" -> n("hours")?.let { Cadence.Every(it) }
        "weekly" -> { val d = n("day"); val h = n("hour"); val m = n("minute")
            // a day off the week is malformed: the row is dropped, not crashed on
            if (d != null && d in 0..6 && h != null && m != null) Cadence.Weekly(d, h, m) else null }
        "mail" -> o["connection"].asStr()?.let { Cadence.Mail(it) }
        "hook" -> Cadence.Hook
        else -> null
    }
}

/** `/x/schedules`, soonest first as the ship sends them; a malformed row is dropped. */
fun parseSchedules(json: JsonElement): List<Schedule> = (json as? JsonArray).orEmpty().mapNotNull { e ->
    val o = e as? JsonObject ?: return@mapNotNull null
    val t = o["target"] as? JsonObject ?: return@mapNotNull null
    val target = ScheduleTarget(
        t["host"].asStr() ?: return@mapNotNull null, t["agent"].asStr().orEmpty(), t["cwd"].asStr().orEmpty(),
        t["opts"].asStr().orEmpty(), t["prompt"].asStr().orEmpty(),
    )
    val last = (o["last"] as? JsonObject)?.let { l ->
        sidOf(l["sid"])?.let { ScheduleLast(l["at"].asLong() ?: 0, it, l["result"].asStr().orEmpty()) }
    }
    Schedule(
        id = o["id"].asStr() ?: return@mapNotNull null,
        name = o["name"].asStr().orEmpty(),
        enabled = o["enabled"].asBool() == true,
        target = target,
        cadence = cadenceOf(o["cadence"] as? JsonObject) ?: return@mapNotNull null,
        offsetMinutes = ((o["tz"] as? JsonObject)?.get("offset").asLong() ?: 0).toInt(),
        next = o["next"].asLong() ?: 0,
        last = last,
        quiet = o["quiet"].asBool() == true,
        // a malformed run is dropped, the rest kept
        runs = (o["runs"] as? JsonArray).orEmpty().mapNotNull(::runOf),
        streak = (o["streak"].asLong() ?: 0).toInt(),
        running = o["running"].asBool() == true,
        hook = o["hook"].asStr(),
    )
}

private fun targetJson(t: ScheduleTarget) = buildJsonObject {
    put("host", t.host); put("agent", t.agent); put("cwd", t.cwd); put("opts", t.opts); put("prompt", t.prompt)
}

/** `reins-schedule` add, or edit when [id] is set. */
fun scheduleSave(id: String?, name: String, target: ScheduleTarget, cadence: Cadence, offsetMinutes: Int): JsonObject =
    buildJsonObject {
        put("action", if (id == null) "add" else "edit")
        id?.let { put("id", it) }
        put("name", name)
        put("target", targetJson(target))
        put("cadence", cadenceJson(cadence))
        put("tz", buildJsonObject { put("offset", offsetMinutes) })
    }

fun scheduleRemove(id: String): JsonObject = buildJsonObject { put("action", "remove"); put("id", id) }
fun scheduleToggle(id: String, enabled: Boolean): JsonObject =
    buildJsonObject { put("action", "toggle"); put("id", id); put("enabled", enabled) }
fun scheduleRunNow(id: String): JsonObject = buildJsonObject { put("action", "run-now"); put("id", id) }
fun scheduleQuiet(id: String, quiet: Boolean): JsonObject =
    buildJsonObject { put("action", "quiet"); put("id", id); put("quiet", quiet) }
/** A new webhook token for a schedule; the old URL stops working. */
fun scheduleRotateHook(id: String): JsonObject = buildJsonObject { put("action", "rotate-hook"); put("id", id) }

/** A webhook schedule's URL on our ship at [base] (its web address), or null without a token or address. */
fun hookUrl(base: String?, token: String?): String? =
    if (base.isNullOrBlank() || token.isNullOrBlank()) null else base.trimEnd('/') + "/apps/reins/hook/" + token

/** A run in a word: "Reported", "Nothing to report", "Failed", "Skipped". */
fun runLabel(o: RunOutcome): String = when (o) {
    RunOutcome.Reported -> "Reported"
    RunOutcome.Quiet -> "Nothing to report"
    RunOutcome.Failed -> "Failed"
    RunOutcome.Skipped -> "Skipped"
}

/** This device's offset from UTC now, in minutes east (DST as it stands today). */
fun localOffsetMinutes(nowMs: Long = System.currentTimeMillis()): Int =
    java.util.TimeZone.getDefault().getOffset(nowMs) / 60_000

/** The desk's limits on a schedule (lib/reins +de-schedule-do), in UTF-8 bytes. */
const val SCHEDULE_NAME_MAX_BYTES = 200
const val SCHEDULE_PROMPT_MAX_BYTES = 32_768
const val SCHEDULE_OPTS_MAX_BYTES = 4_096

/** [s]'s length as the desk measures a cord: UTF-8 bytes. */
fun utf8Bytes(s: String): Int = s.encodeToByteArray().size

/** "The prompt is too long (40000 of 32768 bytes)" when [s] passes [max] bytes; else null. */
fun tooLong(what: String, s: String, max: Int): String? =
    utf8Bytes(s).takeIf { it > max }?.let { "$what is too long ($it of $max bytes)" }

/**
 * The add/edit form's state. [toSave] is the `reins-schedule` poke; [problem]
 * says what is missing, null when it can be saved. Claude Code only for now.
 */
data class ScheduleDraft(
    val id: String? = null,
    val name: String = "",
    val project: String = "",
    val host: String = "",
    val cwd: String = "",
    val account: String? = null,
    val model: String = "default",
    val mode: String = DEFAULT_PERMISSION_MODE,
    val cadence: Cadence = Cadence.Daily(9, 0),
    val prompt: String = "",
    val offsetMinutes: Int = localOffsetMinutes(),
    /** Accounts a run goes on with, in order, when [account] is at its usage limit. */
    val fallbacks: List<String> = emptyList(),
) {
    val problem: String?
        get() = when {
            project.isBlank() || host.isBlank() || cwd.isBlank() -> "Pick a project and a machine"
            prompt.isBlank() -> "Write the prompt it sends"
            cadence is Cadence.Mail && !cadenceOk(cadence) -> "Pick the inbox it waits on"
            !cadenceOk(cadence) -> "That time is out of range"
            else -> tooLong("The name", savedName(), SCHEDULE_NAME_MAX_BYTES)
                ?: tooLong("The prompt", prompt, SCHEDULE_PROMPT_MAX_BYTES)
                ?: tooLong("The session setup", opts(), SCHEDULE_OPTS_MAX_BYTES)
        }

    /** The start opts each fire uses: a fresh session, never a resume. */
    fun opts(): String {
        val opts = startOpts(account, project.ifBlank { null }, model.takeIf { it != "default" }, null, mode)
        if (fallbacks.isEmpty()) return opts
        return JsonObject((Json.parseToJsonElement(opts) as JsonObject) + ("fallbackAccounts" to JsonArray(fallbacks.map(::JsonPrimitive)))).toString()
    }

    private fun savedName() = name.trim().ifBlank { project }

    fun toSave(): JsonObject = scheduleSave(
        id, savedName(), ScheduleTarget(host, "claude-code", cwd, opts(), prompt), cadence, offsetMinutes,
    )
}

/** A schedule back into the form, its opts read for account, model, mode and project. */
fun draftOf(s: Schedule): ScheduleDraft {
    val o = runCatching { Json.parseToJsonElement(s.target.opts) as? JsonObject }.getOrNull()
    return ScheduleDraft(
        id = s.id, name = s.name, project = o?.get("project").asStr().orEmpty(),
        host = s.target.host, cwd = s.target.cwd, account = o?.get("account").asStr(),
        model = o?.get("model").asStr() ?: "default", mode = o?.get("permissionMode").asStr() ?: DEFAULT_PERMISSION_MODE,
        cadence = s.cadence, prompt = s.target.prompt, offsetMinutes = s.offsetMinutes,
        fallbacks = (o?.get("fallbackAccounts") as? JsonArray).orEmpty().mapNotNull { it.asStr() },
    )
}

/**
 * The form filled in from a session, to repeat it: its project, machine,
 * account, model and mode, and its first prompt when [log] still starts at
 * the session's start (a trimmed one's first turn is some later one).
 */
fun draftOf(info: StartInfo, title: String, model: String?, mode: String?, log: List<Pair<Long, SessionEvent>>): ScheduleDraft =
    ScheduleDraft(
        name = title, project = info.project.orEmpty(), host = info.host, cwd = info.cwd, account = info.account,
        model = model ?: info.model ?: "default", mode = mode ?: info.mode ?: DEFAULT_PERMISSION_MODE,
        prompt = log.asSequence().withIndex().takeWhile { (i, e) -> e.first == i.toLong() }
            .firstNotNullOfOrNull { (_, e) -> ((e.second as? SessionEvent.Output)?.content as? OutputContent.User)?.text }.orEmpty(),
    )

/** A unix time as this device shows it, e.g. "Sat 17 Oct 09:00". */
fun localTime(unix: Long): String =
    java.time.Instant.ofEpochSecond(unix).atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM HH:mm"))
