package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Moving a Claude session to another machine with its work (harness
 * move.ts): its commits and uncommitted changes go through the project's
 * git remote, its transcript through reins, and it resumes there. The
 * session on the source ends only once the one on the target is up, so a
 * move that fails loses nothing. Offered where both machines' harnesses
 * list the "move" feature; elsewhere the transcript-only handoff stays.
 */
const val MOVE_FEATURE = "move"
const val MOVE_EXPORT = "handoff-move-export"
const val MOVE_IMPORT = "handoff-move-import"

data class MoveRequest(
    val sid: Sid, val host: String, val cwd: String, val account: String?, val project: String?,
    val model: String?, val mode: String?,
    val toHost: String, val toAccount: String,
    /** The Claude session id; fetched from the session's log when null. */
    val claudeSession: String? = null,
    /** Over the transcript cap: a fresh session there, started with this one's summary. */
    val fresh: Boolean = false,
    /** A title for a list of moves. */
    val title: String = "",
)

/** What a refused move offers instead. */
enum class MoveOffer { Handoff, Fresh }

sealed interface MoveProgress {
    data class Step(val text: String) : MoveProgress
    /** The source has looked: what will be carried, shown before anything is pushed. */
    data class Confirm(val request: MoveRequest, val preflight: MovePreflight) : MoveProgress
    data class Failed(val text: String, val offer: MoveOffer? = null) : MoveProgress
    data class Done(val sid: Sid, val host: String, val note: String) : MoveProgress
}

/** One machine a session could move to, with what would happen there. */
data class MoveTarget(
    val host: String,
    /** The project's checkout there, null when it would be cloned. */
    val path: String?,
    /** Its harness takes a move. */
    val able: Boolean,
)

/**
 * Every machine but the session's own, those that hold the project first.
 * [machines] are the fleet's ships; [able] says whether one's harness
 * lists the move feature.
 */
fun moveTargets(project: String?, host: String, machines: List<String>, dispatch: Dispatch?, able: (String) -> Boolean): List<MoveTarget> {
    val held = handoffTargets(project, dispatch).toMap()
    return (machines + held.keys).distinct().filter { it != host }
        .map { MoveTarget(it, held[it], able(it)) }
        .sortedWith(compareBy({ !it.able }, { it.path == null }))
}

/** What will happen on [t], in a line under its name. */
fun moveTargetLine(t: MoveTarget, project: String?): String = when {
    !t.able -> "its harness needs an update before it can take a move"
    t.path != null -> "has ${project ?: "the project"} at ${t.path}"
    else -> "will clone ${project ?: "the project"} there"
}

/** Whether the app offers Move for a session on [host]: its harness lists the feature and another machine's does too. */
fun canMove(host: String, machines: List<String>, able: (String) -> Boolean): Boolean =
    able(host) && machines.any { it != host && able(it) }

/** The source's look at the session and its project. */
data class MovePreflight(
    val cwd: String, val claudeSession: String, val live: Boolean, val fresh: Boolean,
    val remote: String, val branch: String, val dirty: Boolean, val push: Boolean, val ahead: Long?,
    val untracked: Long, val untrackedFirst: List<String>,
    /** The transcript's size; null for a fresh session, which takes none. */
    val transcriptBytes: Long?,
)

private fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.content == "true"

/** The last output of a helper's log that carries [key], as its object. Only outputs that open with the key are parsed: never a chunk. */
private fun said(log: List<Pair<Long, SessionEvent>>, key: String): JsonObject? {
    for ((_, e) in log.asReversed()) {
        val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json ?: continue
        if (!raw.startsWith("{\"$key\"")) continue
        runCatching { (Json.parseToJsonElement(raw) as? JsonObject)?.get(key) as? JsonObject }.getOrNull()?.let { return it }
    }
    return null
}

fun movePreflight(log: List<Pair<Long, SessionEvent>>): MovePreflight? {
    val o = said(log, "movePreflight") ?: return null
    val u = o["untracked"] as? JsonObject
    return MovePreflight(
        cwd = o["cwd"].asStr() ?: return null, claudeSession = o["claudeSession"].asStr() ?: return null,
        live = o.bool("live"), fresh = o.bool("fresh"),
        remote = o["remote"].asStr() ?: "", branch = o["branch"].asStr() ?: "",
        dirty = o.bool("dirty"), push = o.bool("push"), ahead = o["ahead"].asLong(),
        untracked = u?.get("count").asLong() ?: 0,
        untrackedFirst = (u?.get("first") as? JsonArray).orEmpty().mapNotNull { it.asStr() },
        transcriptBytes = (o["transcript"] as? JsonObject)?.get("bytes").asLong(),
    )
}

/** Why the source or the target refused, as the harness names it ("no-remote", "too-large", "restore-mismatch", ...). */
fun moveRefusal(log: List<Pair<Long, SessionEvent>>): String? =
    (said(log, "moveRefused") ?: said(log, "moveFailed"))?.get("reason").asStr()

/** The temporary branch a target left on the remote because its restore did not match. */
fun moveTempLeft(log: List<Pair<Long, SessionEvent>>): String? = said(log, "moveFailed")?.get("tempLeft").asStr()

fun moveOffer(reason: String?): MoveOffer? = when (reason) {
    "no-remote", "no-repo" -> MoveOffer.Handoff
    "too-large" -> MoveOffer.Fresh
    else -> null
}

private fun mb(bytes: Long): String = if (bytes < 1024 * 1024) "${(bytes + 1023) / 1024} KB" else "${(bytes + 1024 * 1024 - 1) / (1024 * 1024)} MB"

/** What a move will do, line by line, for the dialog the user confirms. */
fun moveConfirmLines(p: MovePreflight, t: MoveTarget, project: String?, account: String): List<String> = buildList {
    add("To ${shortShip(t.host)}, on the account $account. It ${moveTargetLine(t, project)}.")
    add(when {
        p.push && p.ahead != null -> "Pushes ${p.ahead} commit${if (p.ahead == 1L) "" else "s"} of ${p.branch} to ${p.remote}. Never forced: if the remote refuses, the move stops."
        p.push -> "Pushes ${p.branch} to ${p.remote}. Never forced: if the remote refuses, the move stops."
        else -> "${p.branch} is already on ${p.remote}."
    })
    if (p.dirty) add("Carries the uncommitted changes through a temporary branch on that remote, deleted once they are restored. They come back uncommitted; what was staged comes back unstaged.")
    else add("No uncommitted changes to carry.")
    if (p.fresh) add("Starts a fresh session there with this one's summary; the conversation itself stays here.")
    else p.transcriptBytes?.let { add("Sends the conversation (${mb(it)}).") }
    add("Rewind history starts fresh there: file checkpoints do not move.")
    add(if (p.live) "This session ends here only after the one there is up. Until then nothing here changes."
        else "The session's files and conversation here stay as they are.")
}

/** The heading over the untracked files a move will carry; null when there are none. */
fun moveUntrackedHeading(p: MovePreflight): String? = when {
    p.untracked <= 0 -> null
    p.untracked == 1L -> "1 untracked file will be pushed to the remote:"
    p.untracked > p.untrackedFirst.size -> "${p.untracked} untracked files will be pushed to the remote. The first ${p.untrackedFirst.size}:"
    else -> "${p.untracked} untracked files will be pushed to the remote:"
}

/** A failure in words, with what the user can do instead when the harness offers something. */
fun moveFailureText(why: String, offer: MoveOffer?): String = when (offer) {
    MoveOffer.Handoff -> "$why. Its transcript alone can still be handed off to a machine that has the project."
    MoveOffer.Fresh -> why
    null -> why
}

/** The transcript as the export announces it. */
data class MoveTranscript(val n: Int, val sha256: String, val bytes: Long, val window: Int, val claudeSession: String, val srcCwd: String)

fun moveTranscript(log: List<Pair<Long, SessionEvent>>): MoveTranscript? {
    val o = said(log, "moveTranscript") ?: return null
    return MoveTranscript(
        n = o["n"].asLong()?.toInt() ?: return null, sha256 = o["sha256"].asStr() ?: "", bytes = o["bytes"].asLong() ?: 0,
        window = o["window"].asLong()?.toInt() ?: 0, claudeSession = o["claudeSession"].asStr() ?: "", srcCwd = o["srcCwd"].asStr() ?: "",
    )
}

/** The work as the export carried it: passed to the import as it came. */
fun moveWork(log: List<Pair<Long, SessionEvent>>): JsonObject? = said(log, "moveCarried")?.get("work") as? JsonObject

/** The summary a fresh session on the target starts with. */
fun moveSummary(log: List<Pair<Long, SessionEvent>>): String? = said(log, "moveSummary")?.get("preamble").asStr()

/** Where the target made the work ready. */
data class MovePrepared(val cwd: String, val how: String, val branch: String, val note: String)

fun movePrepared(log: List<Pair<Long, SessionEvent>>): MovePrepared? {
    val o = said(log, "movePrepared") ?: return null
    return MovePrepared(o["cwd"].asStr() ?: return null, o["how"].asStr() ?: "", o["branch"].asStr() ?: "", o["note"].asStr() ?: "")
}

/** Whether [raw] is chunk [i] as the harness writes it: its index first, so no chunk is parsed to find another. */
fun isMoveChunk(raw: String, i: Int): Boolean = raw.startsWith("{\"handoffChunk\":{\"i\":$i,")

/** Chunk [i] of an export's log, while it still holds its data. */
fun moveChunk(log: List<Pair<Long, SessionEvent>>, i: Int): String? {
    for ((_, e) in log) {
        val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json ?: continue
        if (!isMoveChunk(raw, i)) continue
        val c = runCatching { (Json.parseToJsonElement(raw) as? JsonObject)?.get("handoffChunk") as? JsonObject }.getOrNull()
        c?.get("data").asStr()?.let { return it }
    }
    return null
}

/** Whether the export should be asked for more after chunk [i] (0-based) has gone on: at the end of each window but the last. */
fun moveAsksMore(i: Int, t: MoveTranscript): Boolean = t.window > 0 && (i + 1) % t.window == 0 && i + 1 < t.n

fun moveExportOpts(r: MoveRequest, claudeSession: String?): String = buildJsonObject {
    put("of", buildJsonObject { put("controller", r.sid.controller); put("key", r.sid.key) })
    // for a session that no longer runs; a live one is read from the harness's own record
    put("cwd", r.cwd); put("account", r.account ?: "")
    claudeSession?.let { put("claudeSession", it) }
    if (r.fresh) put("fresh", true)
}.toString()

fun moveImportOpts(account: String, t: MoveTranscript, work: JsonObject): String = buildJsonObject {
    put("account", account); put("claudeSession", t.claudeSession); put("srcCwd", t.srcCwd)
    put("n", t.n); put("sha256", t.sha256); put("bytes", t.bytes)
    put("work", work)
}.toString()

/** [opts] (start opts JSON) with the summary a fresh session's first message carries. */
fun withPreamble(opts: String, preamble: String): String {
    val o = runCatching { Json.parseToJsonElement(opts) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
    return JsonObject(o + ("preamble" to JsonPrimitive(preamble))).toString()
}

/** The status detail a session started with `sayReady` gives once its CLI is up (harness READY_DETAIL). */
const val MOVE_READY = "ready"

/** [opts] asking the session to say when it has come up. */
fun withReady(opts: String): String {
    val o = runCatching { Json.parseToJsonElement(opts) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
    return JsonObject(o + ("sayReady" to JsonPrimitive(true))).toString()
}

/** Whether the session a move started on the target has come up: only then does the source end. */
fun moveIsUp(log: List<Pair<Long, SessionEvent>>): Boolean =
    log.any { (_, e) -> e is SessionEvent.Status && e.status == "running" && e.detail == MOVE_READY }

/** What a list of moves says under a machine: each session's project is cloned there if it is missing. */
fun moveAllTargetLine(t: MoveTarget): String =
    if (!t.able) "its harness needs an update before it can take a move" else "clones any project it does not have yet"

/**
 * What the resumed conversation is told with its first message there: its
 * own tool calls still name the directory it worked in before.
 */
fun moveTell(srcCwd: String, cwd: String): String =
    "[reins] This session was moved here from another machine. The project that was at $srcCwd is now at $cwd, " +
        "with its commits and its uncommitted changes as they were. Paths under the old directory earlier in this conversation mean this one. " +
        "The user's message follows."

/** The note the moved session's log opens with on the target. */
fun moveNote(r: MoveRequest, p: MovePrepared): String =
    "moved from ${shortShip(r.host)}/${r.account ?: "default"}: ${p.note}. File checkpoints did not move, so rewind starts fresh here."

/** One session of a list being moved, and how far it is. */
data class MoveRow(val request: MoveRequest, val state: MoveProgress?)

/** A list of moves in a line: "2 of 5 moved, 1 failed". */
fun moveRowsSummary(rows: List<MoveRow>): String {
    val done = rows.count { it.state is MoveProgress.Done }
    val failed = rows.count { it.state is MoveProgress.Failed }
    return "$done of ${rows.size} moved" + if (failed > 0) ", $failed failed" else ""
}

/** The Claude sessions running on [host] that a "move all" takes: live ones, not helpers. */
fun movableSessions(summaries: List<SessionSummary>, host: String): List<SessionSummary> =
    summaries.filter { it.host == host && it.agentId == "claude-code" && it.status in RUNNING_STATUSES }
