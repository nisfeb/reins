package io.nisfeb.reins.reins

import kotlinx.serialization.Serializable
import kotlin.random.Random

/**
 * Session id minted by the client. `key` must parse under Hoon's `slaw %uv`
 * (canonical dotted base-32). See [UvKey].
 */
@Serializable
data class Sid(val controller: String, val key: String)

/**
 * A machine's health as its harness last reported it (a v0.2.0 harness and
 * ship): sizes in MB, [load1] the 1-minute load x100 as on the wire (279
 * is a load of 2.79; use [load]), [uptimeS] the
 * harness's, [comet] what systemd says of reins-comet ("" if unknown),
 * [at] unix seconds of the report.
 */
@Serializable
data class Health(
    val diskFreeMb: Long, val load1: Long, val memFreeMb: Long, val memTotalMb: Long,
    val pierMb: Long, val uptimeS: Long, val comet: String, val at: Long,
) {
    /** The real 1-minute load average, e.g. 2.79. */
    val load: Double get() = load1 / 100.0
}

/**
 * One health-history sample the controller took (`/x/history`) (5 minutes apart, about
 * a day kept): [at] unix seconds, free disk and memory in MB, [usage] the
 * machine's highest five-hour Claude use in percent, null when unknown.
 */
data class Sample(val at: Long, val diskFreeMb: Long, val memFreeMb: Long, val usage: Long?)

/**
 * Claude provider usage, from `/x/usage`. [UsageWindow] is one rate-limit
 * window ([window] is five-hour, seven-day, seven-day-opus, seven-day-sonnet or
 * seven-day-overage-included;
 * [util] percent 0-100; [resets] unix seconds; [status] allowed, allowed-warning
 * or rejected). [SpendInfo] is today's spend against a cap, in cents.
 */
data class UsageWindow(val window: String, val util: Long, val resets: Long, val status: String) {
    /** Whether this window's reset has passed by [nowSec]: what was reported of it no longer holds. */
    fun hasReset(nowSec: Long): Boolean = resets in 1..nowSec

    /**
     * This window as it stands at [nowSec]. A report only arrives with an
     * account's turns, so a quiet account's last one can outlive its window:
     * past its reset it is a fresh window, nothing used, not rejected.
     */
    fun asOf(nowSec: Long): UsageWindow = if (hasReset(nowSec)) copy(util = 0, status = "allowed") else this
}

/** Unix seconds now, for [UsageWindow.asOf]. */
fun nowSeconds(): Long = System.currentTimeMillis() / 1000
data class AccountUsage(val account: String, val windows: List<UsageWindow>, val at: Long)
data class SpendInfo(val today: Long, val cap: Long, val remaining: Long?)
/** One machine's provider usage: its accounts' windows and its spend. */
data class DeviceUsage(val accounts: List<AccountUsage>, val spend: SpendInfo?)

/**
 * A login-verification result the harness reported after a `/login` (v0.2.34),
 * from `/x/logins`: [account] the account id, [ok] whether its stored
 * setup-token logged it in, [detail] a short human reason, [at] unix seconds.
 * Secret-free: never carries the token.
 */
data class LoginResult(val account: String, val ok: Boolean, val detail: String, val at: Long)

/**
 * A device the controller can reach. From `/x/devices`; [health] null until
 * it reports, [protocol] (its desk's) and [harnessVersion] null until known
 * or from an older desk. [state] is whether new work may start there
 * (active from a ship that sends none).
 */
data class Device(
    val ship: String, val online: Boolean, val harness: String, val health: Health? = null,
    val protocol: Long? = null, val harnessVersion: HarnessVersion? = null,
    val state: MachineState = MachineState.Active,
    /** Who owns it and who only runs sessions there (protocol 21); null until it reports, or from an older desk. */
    val owners: Ownership? = null,
    /** Host capability role (protocol 22): "host" or "watcher" (non-dispatchable). */
    val role: String = "host",
) {
    val isWatcher: Boolean get() = role == "watcher"
}

/** One local health check reported by a host's watchdog probe (protocol 22). */
data class WatchdogCheck(
    val id: String,
    val name: String,
    val severity: String,
    val status: String,
    val detail: String,
    val latencyMs: Long? = null,
    val streak: Long = 0,
    val since: Long? = null,
    val alerted: Boolean = false,
    val muted: Boolean = false,
    val muteUntil: Long? = null,
)

/** Per-host watchdog status from `/x/watchdog` (protocol 22). */
data class WatchdogHost(
    val ship: String,
    val name: String,
    val role: String = "host",
    val enabled: Boolean = true,
    val intervalS: Long = 60,
    val missAfterS: Long = 180,
    val remindS: Long = 3600,
    val lastBeat: Long? = null,
    val hostDown: Boolean = false,
    val downSince: Long? = null,
    val hostAlerted: Boolean = false,
    val hostMuted: Boolean = false,
    val hostMuteUntil: Long? = null,
    val heartbeatMuted: Boolean = false,
    val checks: List<WatchdogCheck> = emptyList(),
) {
    val isWatcher: Boolean get() = role == "watcher"
}

/**
 * `/x/devices` whole: the devices, this ship's own health, its desk
 * [protocol], its harness's version (nulls from an older ship) and its
 * own machine's state ([selfState]: it can be paused too).
 */
data class DeviceInfo(
    val devices: List<Device>, val self: Health? = null,
    val protocol: Long? = null, val selfHarness: HarnessVersion? = null,
    val selfState: MachineState = MachineState.Active,
    /** Whether this ship's desk keeps machine states at all: an older one sends none and refuses the pokes. */
    val hasStates: Boolean = false,
    /** This ship's own owners and members (protocol 21); null from an older desk. */
    val selfOwners: Ownership? = null,
    /** This ship's own role (protocol 22): "host" or "watcher". */
    val selfRole: String = "host",
)

/** An agent advertised by a harness. From `/x/inventory`. */
@Serializable
data class AgentDesc(val id: String, val type: String, val name: String, val meta: String)

/** Local inventory of a harness. From `/x/inventory` / `reins-inventory` facts. */
data class Inventory(val harness: String, val agents: List<AgentDesc>)

/**
 * A running/finished session row. From `/x/sessions`. The start options,
 * [title] (the first user turn) and the times (unix seconds) come from a
 * v0.1.8 ship; an older one leaves them empty or 0.
 */
data class SessionSummary(
    val sid: Sid,
    val host: String,
    val agentId: String,
    val cwd: String,
    val status: String,
    val events: Long,
    val title: String = "",
    val project: String = "",
    val account: String = "",
    val mode: String = "",
    val opts: String = "",
    val created: Long = 0,
    val active: Long = 0,
    /** The turn state the ship lists; null when it does not know (an older harness, a turn gone silent). */
    val turn: TurnState? = null,
    /** Cumulative spend for the session (F1); zero when the harness or desk is too old to report it. */
    val spend: SessionSpend = SessionSpend(),
    /** The cwd's git state (F2, read-only); null when the harness or desk is too old, or the cwd is not a git repo. */
    val git: GitState? = null,
    /**
     * The session's needs-attention reason (F3); null when nothing is
     * warranted. Set either explicitly (the agent raised its hand with a
     * [needs-attention: ...] line) or derived ("turn failed", "queued message
     * undelivered"). Absent on an older desk, which leaves it null.
     */
    val needsAttention: String? = null,
    /**
     * How far the session was read on whichever of our devices read it last
     * (its `active` then, ship seconds); null when none has, or the desk is
     * older than state-22.
     */
    val seen: Long? = null,
    /** Whether the user starred/bookmarked this session on the ship (state-25). */
    val starred: Boolean = false,
)

/**
 * A session's cwd git state (F2, read-only): [branch], commits [ahead] of and
 * [behind] the upstream, the count of [dirty] working-tree entries, and
 * [commits] made during this session.
 */
data class GitState(
    val branch: String,
    val ahead: Long = 0,
    val behind: Long = 0,
    val dirty: Long = 0,
    val commits: Long = 0,
) {
    /** Compact label, e.g. "main +2 -1 ~3 c4"; the branch alone when clean and level. */
    fun label(): String {
        val parts = buildList {
            if (branch.isNotBlank()) add(branch)
            if (ahead > 0) add("+$ahead")
            if (behind > 0) add("-$behind")
            if (dirty > 0) add("~$dirty")
            if (commits > 0) add("c$commits")
        }
        return parts.joinToString(" ")
    }
}

/**
 * A session's cumulative spend (F1): [usdMicros] is micro-dollars (the ship
 * carries no floats), [tokens] the input+output+cache its turns showed.
 */
data class SessionSpend(val usdMicros: Long = 0, val tokens: Long = 0) {
    /** Compact money label, e.g. "$0.42"; "" when nothing has been spent. */
    fun label(): String {
        if (usdMicros <= 0L) return ""
        val cents = (usdMicros + 5_000L) / 10_000L   // round micro-dollars to cents
        return "$" + (cents / 100).toString() + "." + (cents % 100).toString().padStart(2, '0')
    }
}

/** Whether a session has a turn in flight; Unknown is a turn the harness marked so (silent too long). */
enum class TurnState { Working, Idle, Unknown }

/**
 * The parsed payload of an output event's `content` string. The ship sends
 * `content` as a raw JSON *string*; we best-effort parse it into one of these
 * variants, never throwing — unrecognized/invalid content lands in [Raw].
 */
/** One finding of a [OutputContent.Review]; [status] is open, fixed or withdrawn on a later round. */
data class ReviewFinding(
    val id: Int, val severity: String, val issue: String, val file: String? = null, val line: Int? = null,
    val fix: String? = null, val status: String? = null,
)

sealed interface OutputContent {
    data class Text(val text: String) : OutputContent
    data class ToolUse(val name: String, val input: String) : OutputContent
    /**
     * A tool call, `{"tool":{"id","name","input"}}`: [input] is the raw JSON
     * object; [diff] is a unified diff for Edit/MultiEdit/Write.
     */
    data class Tool(
        val id: String, val name: String, val input: String,
        val diff: String? = null, val diffTruncated: Boolean = false,
    ) : OutputContent
    /**
     * A subagent's state, `{"subagent":{id,type,description,status,activity,startedAt?,tokens?,durationMs?,summary?}}`:
     * sent on start, as it works and on finish; [status] is running, done, failed or stopped.
     * [startedAt] is when its task started on the host (epoch ms); null from an older harness.
     */
    data class Subagent(
        val id: String, val type: String, val description: String, val status: String, val activity: String,
        val tokens: Long? = null, val durationMs: Long? = null, val summary: String? = null,
        val startedAt: Long? = null,
    ) : OutputContent
    /**
     * A peer review's state, `{"review":{...}}`: the harness runs a reviewer of
     * the other agent family over this session's work. One block per change;
     * the latest per ([id], [round]) is the one shown. [status] is reviewing,
     * author (findings sent to this session), pass, cap, stopped or failed.
     */
    data class Review(
        val id: String, val reviewer: String, val model: String?, val round: Int, val rounds: Int, val status: String,
        val verdict: String? = null, val summary: String? = null, val findings: List<ReviewFinding> = emptyList(),
        val pr: Int? = null, val comment: String? = null, val detail: String? = null,
    ) : OutputContent
    /** A note from the harness about the session itself, `{"note":"..."}` (e.g. resumed after a restart). */
    /** [action]: what the note offers, e.g. "override-cap" on a turn refused over a cost cap. */
    data class Note(val text: String, val action: String? = null) : OutputContent
    /** The model the agent switched to (or started on), `{"model":"..."}`. */
    data class Model(val model: String) : OutputContent
    /** One turn's spend, `{"usage":{inputTokens,outputTokens,cacheRead,cacheWrite,costUsd?}}`; summed into the status line. */
    data class Usage(val inputTokens: Long, val outputTokens: Long, val cacheRead: Long, val costUsd: Double?,
        /** 0 from an older harness, which sends none. */
        val cacheWrite: Long = 0) : OutputContent
    /** A tool's result, `{"toolResult":{"id","ok","text","truncated"}}`, folded into its [Tool] line. */
    data class ToolResult(
        val id: String, val ok: Boolean, val text: String, val truncated: Boolean,
        val diff: String? = null, val diffTruncated: Boolean = false,
    ) : OutputContent
    /** A line-mode shell's output, `{"shell":"..."}`: plain text, shown as it is. */
    data class Shell(val text: String) : OutputContent
    /** A turn started or ended, `{"turn":"working"|"idle"|"unknown"}` (v0.2.15); null is unknown. Shows no line. */
    data class Turn(val working: Boolean?) : OutputContent
    data class Raw(val json: String) : OutputContent
    /**
     * The session's cumulative spend, `{"sessionSpend":{"usd","tokens"}}`, which
     * the desk reads for its own totals. Shows no line.
     */
    data class Spend(val usd: Long, val tokens: Long) : OutputContent
    /**
     * The harness's label for the session, `{"sessionTitle":"..."}` (protocol
     * 16): a couple of words on what it works on now. The desk keeps it as the
     * session's title unless the session was named by hand. Shows no line.
     */
    data class Label(val title: String) : OutputContent
    /**
     * Every slash command the session has, `{"commands":[name | {name,description}]}`,
     * sent by the harness at start; feeds the composer's menu, not shown in the transcript.
     */
    data class Commands(val commands: List<SessionCommand>) : OutputContent
    /** The agent's current permission mode, reported as `{"mode":"..."}`. */
    data class Mode(val mode: String) : OutputContent
    /** A user's turn as the host logged it, `{"user":"...","images":N}` (a count; the ship keeps no image data). */
    data class User(val text: String, val images: Int = 0) : OutputContent
    /**
     * A file checkpoint, `{"checkpoint":{"id","n","h"}}`: the files as they were when the
     * harness took the user message with [turnHash] [hash]. Shows no line; its turn's row offers the rewind.
     */
    data class Checkpoint(val id: String, val n: Int, val hash: String) : OutputContent
    /**
     * What rewinding to checkpoint [id] would change, `{"rewind":{"id","preview":{canRewind,filesChanged,files,insertions,deletions,error?}}}`.
     * [files] counts every file; [filesChanged] may name fewer. Shows no line: the rewind dialog reads it.
     */
    data class RewindPreview(
        val id: String, val canRewind: Boolean, val filesChanged: List<String> = emptyList(), val files: Int = 0,
        val insertions: Long = 0, val deletions: Long = 0, val error: String? = null,
    ) : OutputContent
    /** A rewind's result, `{"rewound":{"id","files",filesChanged,skippedLinks?}}` or `{"rewound":{"id","error"}}`. Shows no line. */
    data class Rewound(
        val id: String, val files: Int = 0, val filesChanged: List<String> = emptyList(),
        val skippedLinks: Int = 0, val error: String? = null,
    ) : OutputContent
}

/** A turn this client sent with images, kept locally: the ship log has only their count. */
data class SentTurn(val text: String, val images: List<io.nisfeb.reins.ui.PendingImage>)

/** The permission modes reins offers, wire value to label, in menu order. */
val PERMISSION_MODES: List<Pair<String, String>> = listOf(
    "default" to "Manual",
    "auto" to "Auto",
    "acceptEdits" to "Accept edits",
    "plan" to "Plan",
)

/** The permission mode a new session starts in until the user picks another. */
const val DEFAULT_PERMISSION_MODE = "auto"

/**
 * The models this app knew when it shipped, wire id to label, in menu order:
 * the list until a machine's harness advertises its own (see [MODELS]).
 * "default" sends no model so the SDK uses its own latest default.
 * The bare "opus"/"sonnet"/"haiku" aliases still work if sent, but are dropped
 * from the picker in favour of explicit versions.
 */
val BUILTIN_MODELS: List<Pair<String, String>> = listOf(
    "default" to "Default (latest)",
    "claude-fable-5-2" to "Fable 5.2",
    "claude-opus-5-6" to "Opus 5.6",
    "claude-sonnet-5-6" to "Sonnet 5.6",
    "claude-haiku-5-5" to "Haiku 5.5",
    "claude-opus-5-5" to "Opus 5.5",
    "claude-fable-5-1" to "Fable 5.1",
    "claude-sonnet-5-5" to "Sonnet 5.5",
    "claude-opus-5" to "Opus 5",
    "claude-sonnet-5" to "Sonnet 5",
    "claude-fable-5" to "Fable 5",
    "claude-opus-4-8" to "Opus 4.8",
    "claude-haiku-4-5" to "Haiku 4.5",
)

// what the machines' harnesses advertise, merged; null until one does
private val advertised = androidx.compose.runtime.mutableStateOf<List<Pair<String, String>>?>(null)

/**
 * The models a Claude Code session can pick, wire id to label, in menu order:
 * what the machines' harnesses advertise (claude-code's meta `models`), so a
 * new model needs only a harness update, else [BUILTIN_MODELS]. Snapshot
 * state: a picker showing it recomposes when an inventory brings a new list.
 */
val MODELS: List<Pair<String, String>> get() = advertised.value ?: BUILTIN_MODELS

/** The models in a machine's agents, `{"models":[{"id","label"}]}` on claude-code's meta; null when it lists none. */
fun claudeModels(agents: List<AgentDesc>?): List<Pair<String, String>>? {
    val meta = agents?.firstOrNull { it.id == "claude-code" }?.meta ?: return null
    val arr = runCatching {
        (kotlinx.serialization.json.Json.parseToJsonElement(meta) as? kotlinx.serialization.json.JsonObject)
            ?.get("models") as? kotlinx.serialization.json.JsonArray
    }.getOrNull() ?: return null
    val out = arr.mapNotNull { e ->
        val o = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
        val id = (o["id"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        val label = (o["label"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        if (id.isNullOrBlank() || label.isNullOrBlank()) null else id to label
    }
    return out.ifEmpty { null }
}

/**
 * Every machine's advertised models as one list: each machine's in its order,
 * a model first seen later appended, "default" first. Null when none
 * advertises (older harnesses), keeping [BUILTIN_MODELS].
 */
fun mergeModels(inventories: Collection<List<AgentDesc>>): List<Pair<String, String>>? {
    val seen = LinkedHashMap<String, String>()
    for (agents in inventories) claudeModels(agents)?.forEach { (id, label) -> seen.putIfAbsent(id, label) }
    if (seen.isEmpty()) return null
    val def = seen.remove("default") ?: BUILTIN_MODELS.first().second
    return listOf("default" to def) + seen.toList()
}

/** Take the machines' inventories: the pickers list what they advertise. */
fun advertiseModels(inventories: Collection<List<AgentDesc>>) {
    val merged = mergeModels(inventories)
    if (merged != null && merged != advertised.value) advertised.value = merged
}

/** The label for a model id; unknown or legacy-alias models show as sent. */
fun modelLabel(model: String): String =
    MODELS.firstOrNull { it.first == model }?.second ?: BUILTIN_MODELS.firstOrNull { it.first == model }?.second
        ?: GEMINI_MODELS.firstOrNull { it.first == model }?.second ?: model

/** The model an Antigravity session starts with unless another is picked: the latest Neon. */
const val GEMINI_DEFAULT = "gemini-4-neon-high"

/** Antigravity's models, as `agy models` names them; "default" is whatever its own settings pick. */
val GEMINI_MODELS = listOf(
    "gemini-4-neon-high" to "Gemini 4 Neon (high)",
    "gemini-4-neon-xhigh" to "Gemini 4 Neon (extra high)",
    "gemini-4-neon-medium" to "Gemini 4 Neon (medium)",
    "gemini-4-neon-low" to "Gemini 4 Neon (low)",
    "default" to "Antigravity's own setting",
)

/** An Antigravity session's model menu: the Gemini models, never its own setting (there is no going back to it). */
val GEMINI_SESSION_MODELS: List<Pair<String, String>> get() = GEMINI_MODELS.filter { it.first != "default" }

/**
 * The reasoning-effort levels a Claude Code session can start with, wire value
 * to label, in menu order; "default" sends none (the SDK's own default, high).
 * Effort is set at start only: the Agent SDK cannot change it mid-session, so
 * unlike the permission mode there is no live control.
 */
val EFFORT_LEVELS: List<Pair<String, String>> = listOf(
    "default" to "Default",
    "low" to "Low",
    "medium" to "Medium",
    "high" to "High",
    "xhigh" to "X-High",
    "max" to "Max",
)

/** The label for an effort level; unknown levels show as sent. */
fun effortLabel(effort: String): String = EFFORT_LEVELS.firstOrNull { it.first == effort }?.second ?: effort

/** The label for a wire mode; unknown modes show as sent. */
fun modeLabel(mode: String): String = PERMISSION_MODES.firstOrNull { it.first == mode }?.second ?: mode

/** A session event (the `event` object inside a `reins-update` fact / log entry). */
sealed interface SessionEvent {
    data class Output(val content: OutputContent) : SessionEvent
    data class PermissionRequest(val reqId: String, val tool: String, val input: String) : SessionEvent
    data class Status(val status: String, val detail: String) : SessionEvent
    /** Any event whose shape we don't recognize. Carries the raw element for debugging. */
    data class Unknown(val raw: kotlinx.serialization.json.JsonElement) : SessionEvent
}

/**
 * Status details an older desk logged as bare signals after every turn
 * (`running/git`, `running/needs-attention`). They say nothing to the user,
 * so they never show as lines and never stand for a session's latest status.
 */
val SIGNAL_STATUS_DETAILS: Set<String> = setOf("git", "needs-attention", "ready")

/** Whether [e] is a signal-only status (see [SIGNAL_STATUS_DETAILS]). */
fun isSignalStatus(e: SessionEvent): Boolean = e is SessionEvent.Status && e.detail in SIGNAL_STATUS_DETAILS

/** The latest Status event in [log] that is not a signal; null when none. */
fun latestStatus(log: List<Pair<Long, SessionEvent>>): SessionEvent.Status? =
    log.lastOrNull { it.second is SessionEvent.Status && !isSignalStatus(it.second) }?.second as? SessionEvent.Status

/** A `reins-update` fact: a sequenced event for a session. */
data class SessionUpdate(val sid: Sid, val seq: Long, val event: SessionEvent)

/** Who a task is dispatched to: a device, the agent on it, and the model. */
@Serializable
data class Assignee(val device: String, val agent: String, val model: String)

/**
 * A cluster task. From `/x/tasks` (and the `task` of a snapshot fact). Date
 * fields ([created], [lastPrompted]) are the ship's `@da`/`@dr` cords verbatim;
 * the client treats them as opaque strings. [lastPrompted] and [session] are
 * null until the task is first dispatched.
 */
data class Task(
    val id: String,
    val project: String,
    val item: String,
    val assignee: Assignee,
    val cwd: String,
    val status: String,
    val created: String,
    val creator: String,
    val lastPrompted: String?,
    val session: Sid?,
    /** When it last ran, unix seconds: the scry's lastRun, else [lastPrompted]; null if never. */
    val lastRun: Long? = daToUnix(lastPrompted),
    /** How its session last ended, from the task host (v0.2.18); null when it has not, or an older desk. */
    val result: TaskResult? = null,
    /** Its machine's state when that keeps the task host from starting it (paused or draining); null otherwise, or an older desk. */
    val held: MachineState? = null,
    /** Unified board and Lattice sheet metadata (protocol 23); null from an older desk. */
    val meta: TaskMeta? = null,
)

/**
 * How a task's session last ended: [status] done, failed or killed, its
 * last agent [text] (cut by the host), when ([at], unix seconds) and the
 * [session] to open.
 */
data class TaskResult(val status: String, val text: String, val at: Long, val session: Sid?)

/** A `reins-task-update` fact: a task snapshot (upsert by id) or a removal. */
sealed interface TaskUpdate {
    data class Snapshot(val task: Task) : TaskUpdate
    data class Removed(val id: String) : TaskUpdate
    /** A task's result, apart from its snapshot (v0.2.18). */
    data class Result(val id: String, val result: TaskResult) : TaskUpdate
    /** A task's unified board/sheet metadata, apart from its snapshot (protocol 23). */
    data class Meta(val id: String, val meta: TaskMeta) : TaskUpdate
}

/** The cluster's task host + tick interval. From `/x/task-host`; both nullable. */
data class TaskHost(
    val host: String?, val tick: String?,
    /** When the host's tick next fires, unix seconds (a v0.2.8 host, scried on it); null when unknown. */
    val nextTick: Long? = null,
    /** The ship's last task-host problems (a refused designation or move), newest first (v0.2.14). */
    val problems: List<String> = emptyList(),
    /** Tasks not yet on the new host, as "item → ~ship: why" lines (v0.2.14). */
    val unmoved: List<String> = emptyList(),
)

/** A single entry from `/x/session/<ship>/<key>/log/<from>` (no sid — implied by path). */
data class LogEntry(val seq: Long, val event: SessionEvent)

/**
 * Mints session keys as canonical `@uv` atoms. Hoon's `slaw %uv` accepts
 * `0v` + a first group of 1-5 base-32 digits (no leading zero unless the
 * whole first group is "0") + zero-or-more 5-char groups. We always emit a
 * single non-zero leading digit followed by two 5-char groups (`0vX.YYYYY.ZZZZZ`),
 * which is unconditionally canonical.
 */
object UvKey {
    private const val ALPHABET = "0123456789abcdefghijklmnopqrstuv"

    fun random(): String {
        val first = ALPHABET[1 + Random.nextInt(ALPHABET.length - 1)] // 1..31, non-zero
        val g1 = group()
        val g2 = group()
        return "0v$first.$g1.$g2"
    }

    private fun group(): String = buildString {
        repeat(5) { append(ALPHABET[Random.nextInt(ALPHABET.length)]) }
    }
}

/** One machine that holds a project, best first. From `/x/dispatch`. */
data class MachineRank(
    val ship: String, val path: String, val branch: String,
    val dirty: Boolean, val ahead: Long, val behind: Long, val reasons: List<String>,
)
/** A machine that holds a project but takes no new work now, and why ([state]: paused or draining). */
data class HeldMachine(val machine: MachineRank, val state: MachineState)
/**
 * [lastActivity]: unix seconds of the newest commit on any machine, 0 if unknown.
 * [machines] are the active ones; [held] those paused or draining (none from an older ship).
 */
data class ProjectChoice(
    val name: String, val machines: List<MachineRank>, val lastActivity: Long = 0,
    val held: List<HeldMachine> = emptyList(),
)
data class AccountRank(val account: String, val worst: Long, val limited: Boolean, val reasons: List<String>)
/** OpenRouter spend on a host that offers Hermes, in cents. Nulls mean no read yet. */
data class HermesSpend(val ship: String, val todayCents: Long?, val capCents: Long?, val remainingCents: Long?)
/** A host whose harness offers the new-project agent; [memFreeMb] null until it reports. */
data class ScaffoldHost(val ship: String, val memFreeMb: Long?)
data class Dispatch(
    val projects: List<ProjectChoice>, val accounts: List<AccountRank>, val hermes: List<HermesSpend>,
    val scaffold: List<ScaffoldHost> = emptyList(),
    /** Per project (and "" for general sessions), what its last session was started with (a v0.2.9 ship); empty on older ones. */
    val defaults: Map<String, ProjectDefaults> = emptyMap(),
    /** Every online machine with a live harness, ranked by free resources, for a general (no-project) session. */
    val machines: List<MachineRank> = emptyList(),
)

/** What a project's last session was started with: machine, agent, account, model and mode ("" when unset). */
data class ProjectDefaults(val host: String, val agent: String, val account: String, val model: String, val mode: String)

/** A slash command a session offers, by name (without the slash), and what it does when known. */
data class SessionCommand(val name: String, val description: String = "")

private val REVIEW_NOTE = Regex("""^(?:/review:|starting a review|review not started|review cancelled|no review is running|a review is already running)""")

/** Whether a note is the harness's word on a peer review, not the agent's doing. */
fun isReviewNote(text: String): Boolean = REVIEW_NOTE.containsMatchIn(text)
