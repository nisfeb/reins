package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.fuzzyFilterBy
import io.nisfeb.reins.urbit.asStr

/** Statuses after which a session does nothing more. */
val FINISHED_STATUSES = setOf("done", "failed", "killed")

/** Not finished: starting, running, or orphaned/unreachable and maybe coming back. */
fun SessionSummary.isLive(): Boolean = status !in FINISHED_STATUSES

/** A running session with a turn in flight: the agent is actively working, not idle. */
fun SessionSummary.isWorking(): Boolean = status in RUNNING_STATUSES && turn == TurnState.Working

/** Whether this session is a general-purpose (no-project) session. */
fun SessionSummary.isGeneral(): Boolean = isGeneralOpts(opts)

/**
 * A session's name in one line: its project's name and what it works on,
 * "reins · task parking"; the project alone (else General or agent and
 * machine) while it has no title.
 */
fun SessionSummary.displayTitle(): String {
    val what = shortTitle() ?: return project.ifBlank {
        if (isGeneral()) "General · $agentId @ ${shortShip(host)}" else "$agentId @ ${shortShip(host)}"
    }
    val name = project.trimEnd('/').substringAfterLast('/')
    // a title that already leads with the project's name is not given it twice
    val led = what.equals(name, ignoreCase = true) || what.startsWith("$name ", ignoreCase = true)
    return if (name.isBlank() || led) what else "$name · $what"
}

/**
 * What a row says of its status: an update-harness session started when
 * idle that still runs is "update pending" (its few seconds of fetching
 * included); everything else, the status itself.
 */
fun sessionStatusLabel(s: SessionSummary): String =
    if (s.agentId == UPDATE_HARNESS_AGENT && s.status == "running" &&
        runCatching {
            (kotlinx.serialization.json.Json.parseToJsonElement(s.opts) as? kotlinx.serialization.json.JsonObject)
                ?.get("whenIdle")?.toString() == "true"
        }.getOrDefault(false)
    ) "update pending" else s.status

/** A generated title is trimmed to this many characters. */
const val TITLE_MAX = 60

/**
 * What a session works on, in a few words, for a place that shows its
 * project beside it: its title (the harness's label, a name given by hand,
 * or with neither the first user turn), else as [displayTitle].
 */
fun SessionSummary.sessionSummaryTitle(): String = shortTitle() ?: displayTitle()

/**
 * The session's title made short: code fences and inline markdown dropped,
 * whitespace collapsed, the first sentence kept, trimmed to [TITLE_MAX]. A
 * label or a given name passes through as it is; this is for a title that
 * is still the first user turn. Null for a slash command or an empty one.
 */
private fun SessionSummary.shortTitle(): String? {
    val raw = title.trim()
    if (raw.isEmpty() || raw.startsWith("/")) return null
    val flat = raw
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("[`*_#>]"), "")
        // control and format characters (a bidi override, a zero-width
        // joiner) have no place in a name, and could dress one up as another
        .replace(Regex("[\\p{Cc}\\p{Cf}&&[^\\s]]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
    if (flat.isEmpty()) return null
    // first sentence: up to a ., ! or ? that ends a word. ponytail: a title
    // heuristic, so "e.g. x" may clip early; good enough, no sentence parser.
    val sentence = Regex("^.*?[.!?](?=\\s|$)").find(flat)?.value?.trim() ?: flat
    val short = if (sentence.length <= TITLE_MAX) sentence else sentence.take(TITLE_MAX - 1).trimEnd() + "…"
    return short.ifBlank { null }
}

/**
 * Whether a session is waiting on the user: it has an open permission request
 * (a question card is one too). Its row and pane get an accent border.
 */
fun SessionUiState.isWaiting(): Boolean = pendingPermission != null

/** Sessions to follow for notifications: starting or running, and not followed yet. */
fun toFollow(all: List<SessionSummary>, followed: Set<Sid>): List<SessionSummary> =
    all.filter { it.status in RUNNING_STATUSES && it.sid !in followed }

/**
 * What Resume repeats: the options the ship stored, when it has them (a
 * pre-v0.1.8 row has none), else what this device kept at start.
 */
fun resumeInfo(summary: SessionSummary?, saved: StartInfo?): StartInfo? =
    if (summary != null && summary.opts.isNotEmpty()) summary.toStartInfo() else saved

/** What Resume needs, from the options the ship stored at start. */
fun SessionSummary.toStartInfo(): StartInfo =
    StartInfo(
        host, cwd, account.ifEmpty { null }, project.ifEmpty { null }, mode.ifEmpty { null },
        runCatching {
            (kotlinx.serialization.json.Json.parseToJsonElement(opts) as? kotlinx.serialization.json.JsonObject)
                ?.get("model").asStr()
        }.getOrNull(),
        general = isGeneral(),
    )

/**
 * The set of work a session belongs to: its project's root ("personal" of
 * personal/reins, "brave" of brave/payments-service), else "general" for a
 * general (no-project) session, else the directory its own sits in (a session
 * started outside any listed project), else "other" (an update, a handoff:
 * no project and no directory).
 */
fun sessionGroup(s: SessionSummary): String =
    s.project.substringBefore('/', "").ifBlank {
        if (s.isGeneral()) "general"
        else s.cwd.trimEnd('/').substringBeforeLast('/', "").substringAfterLast('/').ifBlank { "other" }
    }

/** The groups among [all], most sessions first; empty unless there are two or more, since one needs no filter. */
fun sessionGroups(all: List<SessionSummary>): List<String> =
    all.groupingBy(::sessionGroup).eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }.takeIf { it.size >= 2 }.orEmpty()

/**
 * The session list for [query]: live and finished, each newest activity
 * first. A query fuzzy-matches title, project or machine; matches then keep
 * that order within each group.
 */
fun groupSessions(all: List<SessionSummary>, query: String, group: String? = null): Pair<List<SessionSummary>, List<SessionSummary>> {
    val newest = all.filter { group == null || sessionGroup(it) == group }.sortedByDescending { it.active }
    val hits = fuzzyFilterBy(newest, query) { listOf(it.title, it.project.ifBlank { if (it.isGeneral()) "general" else "" }, it.host) }
    return hits.partition { it.isLive() }
}

/** Statuses a session can be restarted from. */
val FINISHED_STATUSES_ALL = setOf("done", "failed", "killed", "orphaned", "unreachable")

/**
 * Statuses a session can be cleared from: the finished ones. Orphaned and
 * unreachable are not: they still count as live, so they are removed
 * instead (see [REMOVABLE_STATUSES]), which carries a warning the plain
 * clear does not.
 */
val CLEARABLE_STATUSES = FINISHED_STATUSES

/**
 * Statuses a session can be removed from while it still counts as live.
 * Orphaned and unreachable sit in the active list because they may come
 * back, but a host that never returns leaves them stuck with no other way
 * out. Removing drops this controller's view of it; the ship now allows
 * that for a mirror (see +forget). A live session we host is never here.
 */
val REMOVABLE_STATUSES = setOf("orphaned", "unreachable")

/** Whether a row offers Remove: a live session we can only drop, not clear. */
fun SessionSummary.canRemove(): Boolean = status in REMOVABLE_STATUSES

/**
 * What a finished session's Restart says: Claude Code and the ACP agents
 * resume their conversation ("Restart"); another agent starts afresh
 * ("Start again"). Null while it runs.
 */
fun restartLabel(agentId: String, status: String): String? = when {
    status !in FINISHED_STATUSES_ALL -> null
    resumeKey(agentId) != null -> "Restart"
    else -> "Start again"
}

/** A session's project for its title: the ship's record, then this device's start, else General when general, then the cwd's last two parts. */
fun sessionProject(
    summaryProject: String?, startProject: String?, cwd: String, fallback: String,
    general: Boolean = false,
): String =
    summaryProject?.ifBlank { null } ?: startProject?.ifBlank { null }
        ?: (if (general) "General" else null)
        ?: cwd.split('/').filter { it.isNotEmpty() }.takeLast(2).joinToString("/").ifEmpty { null }
        ?: fallback

/** The line under a session's title: agent · ~short-ship · account · model, whatever is known. */
fun sessionSubtitle(agentId: String?, host: String, account: String?, model: String?): String =
    listOfNotNull(agentId?.ifBlank { null }, shortShip(host), account?.ifBlank { null }, model?.ifBlank { null })
        .joinToString(" · ")

/** A session this long (events the ship has logged) is nudged to carry on in a fresh one: its transcript makes every resume slow. */
const val LONG_SESSION_EVENTS = 3000L
fun isLongSession(events: Long?): Boolean = (events ?: 0L) >= LONG_SESSION_EVENTS

/** Start opts for a session that carries on from [old]: the host has [old] write a handoff summary, ends it, and starts this one with the summary. */
fun rolloverOpts(opts: String, old: Sid): String {
    val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(opts) as? kotlinx.serialization.json.JsonObject }.getOrNull()
    return kotlinx.serialization.json.JsonObject(o.orEmpty() + ("rolloverFrom" to kotlinx.serialization.json.JsonPrimitive("${old.controller}/${old.key}"))).toString()
}

/** The turn that stops one background task ([id] from its subagent block); the harness takes it itself. */
fun stopTaskText(id: String): String = "/stop-task $id"
/** Whether a user turn is such a stop: not a message, so not shown as one. */
fun isStopTask(text: String): Boolean = Regex("""^/stop-task\s+[\w-]{1,80}$""").matches(text.trim())

/** How a running task's type reads in the strip: a background shell or workflow is no "subagent". */
fun taskKind(type: String): String = if (Regex("bash|shell|task|workflow", RegexOption.IGNORE_CASE).containsMatchIn(type)) "background task" else type
