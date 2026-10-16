package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.asBool
import io.nisfeb.reins.urbit.asLong
import io.nisfeb.reins.urbit.asStr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A session's changes, read only (the Changes panel). Each look is a short
 * session of the host harness's `changes` pseudo-agent in the session's cwd,
 * whose one output this parses. Those sessions are hidden from every list
 * ([HIDDEN_AGENTS]) and forgotten once read.
 */
const val CHANGES_AGENT = "changes"

/** Pseudo-agents whose sessions never show in a session list. */
val HIDDEN_AGENTS = setOf(CHANGES_AGENT)

/** One commit in the list: its full [sha], [subject], [author] and unix time [at]. */
data class ChangeCommit(val sha: String, val subject: String, val author: String, val at: Long)

/**
 * What the session changed: its [commits] (newest first), whether they are
 * exactly those since its start ([sinceStart]) or the latest few by count
 * (the harness restarted and lost the start), and the working tree's
 * [dirty] entries as `git status --porcelain` prints them.
 */
data class ChangesList(val commits: List<ChangeCommit>, val sinceStart: Boolean, val dirty: List<String>)

/** A diff to show: a commit's, or the working tree's (with its [status] lines). */
data class DiffText(val text: String, val truncated: Boolean, val status: List<String> = emptyList())

/** A look in flight, failed (with the harness's reason), or back. */
sealed interface Look<out T> {
    data object Loading : Look<Nothing>
    data class Failed(val reason: String) : Look<Nothing>
    data class Ready<T>(val value: T) : Look<T>
}

/** The opts that start a changes look; [of] and [count] matter only to "list", [sha] to "show". */
fun changesOpts(action: String, of: Sid? = null, count: Long = 0, sha: String? = null): String = buildJsonObject {
    put("action", action)
    of?.let { put("of", buildJsonObject { put("controller", it.controller); put("key", it.key) }) }
    if (action == "list") put("count", count)
    sha?.let { put("sha", it) }
}.toString()

/** The block keyed [key] in the session's last output that has it; null when none yet. */
private fun block(st: SessionUiState?, key: String): JsonObject? =
    st?.log.orEmpty().asReversed().firstNotNullOfOrNull { (_, e) ->
        val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json ?: return@firstNotNullOfOrNull null
        ((runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)?.get(key)) as? JsonObject
    }

private fun <T> look(st: SessionUiState?, key: String, parse: (JsonObject) -> T): Look<T> {
    block(st, key)?.let { return Look.Ready(parse(it)) }
    if (st?.status == "failed" || st?.status == "killed") {
        val why = st.log.lastOrNull { it.second is SessionEvent.Status }
            ?.let { (it.second as SessionEvent.Status).detail }?.ifBlank { null }
        return Look.Failed(why ?: "the look failed")
    }
    return Look.Loading
}

private fun JsonObject.strings(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

/** The commit list from a "list" look. */
fun changesListOf(st: SessionUiState?): Look<ChangesList> = look(st, "changes") { o ->
    ChangesList(
        commits = (o["commits"] as? JsonArray).orEmpty().mapNotNull { c ->
            val m = c as? JsonObject ?: return@mapNotNull null
            ChangeCommit(m["sha"].asStr() ?: return@mapNotNull null, m["subject"].asStr().orEmpty(),
                m["author"].asStr().orEmpty(), m["at"].asLong() ?: 0)
        },
        sinceStart = o["since"].asStr() == "start",
        dirty = o.strings("dirty"),
    )
}

/** A commit's diff from a "show" look, or the working tree's from a "worktree" one. */
fun diffOf(st: SessionUiState?): Look<DiffText> {
    val d = look(st, "diff") { DiffText(it["text"].asStr().orEmpty(), it["truncated"].asBool() == true) }
    if (d !is Look.Loading) return d
    return look(st, "worktree") {
        DiffText(it["text"].asStr().orEmpty(), it["truncated"].asBool() == true, it.strings("status"))
    }
}

/** How a diff line is drawn. */
enum class DiffLine { Added, Removed, Hunk, File, Context }

/** A unified-diff line's kind, from its leading characters. */
fun diffLineKind(line: String): DiffLine = when {
    line.startsWith("+++") || line.startsWith("---") || line.startsWith("diff --git") -> DiffLine.File
    line.startsWith("@@") -> DiffLine.Hunk
    line.startsWith("+") -> DiffLine.Added
    line.startsWith("-") -> DiffLine.Removed
    else -> DiffLine.Context
}

/** Whether a machine's harness offers the changes agent (one too old to won't list it). */
fun canShowChanges(agents: List<AgentDesc>?): Boolean = agents.orEmpty().any { it.id == CHANGES_AGENT }
