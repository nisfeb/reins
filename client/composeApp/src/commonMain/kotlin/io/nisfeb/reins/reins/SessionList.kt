package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.fuzzyFilterBy
import io.nisfeb.reins.urbit.asStr

/** Statuses after which a session does nothing more. */
val FINISHED_STATUSES = setOf("done", "failed", "killed")

/** Not finished: starting, running, or orphaned/unreachable and maybe coming back. */
fun SessionSummary.isLive(): Boolean = status !in FINISHED_STATUSES

/** The list's title: the first user turn, else the project, else the agent and machine. */
fun SessionSummary.displayTitle(): String =
    title.takeUnless { it.isBlank() || it.trimStart().startsWith("/") }   // a slash command is no title
        ?: project.ifBlank { "$agentId @ ${shortShip(host)}" }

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
    )

/**
 * The session list for [query]: live and finished, each newest activity
 * first. A query fuzzy-matches title, project or machine; matches then keep
 * that order within each group.
 */
fun groupSessions(all: List<SessionSummary>, query: String): Pair<List<SessionSummary>, List<SessionSummary>> {
    val newest = all.sortedByDescending { it.active }
    val hits = fuzzyFilterBy(newest, query) { listOf(it.title, it.project, it.host) }
    return hits.partition { it.isLive() }
}

/** Statuses a session can be restarted from. */
val FINISHED_STATUSES_ALL = setOf("done", "failed", "killed", "orphaned", "unreachable")

/**
 * Statuses a session can be cleared from. Orphaned and unreachable are
 * not: a restarting harness resumes the one, the other may be back with
 * its host, and the ship refuses to forget either.
 */
val CLEARABLE_STATUSES = setOf("done", "failed", "killed")

/**
 * What a finished session's Restart says: Claude Code resumes its
 * conversation ("Restart"); another agent starts afresh ("Start again").
 * Null while it runs.
 */
fun restartLabel(agentId: String, status: String): String? = when {
    status !in FINISHED_STATUSES_ALL -> null
    agentId == "claude-code" -> "Restart"
    else -> "Start again"
}

/** A session's project for its title: the ship's record, then this device's start, then the cwd's last two parts. */
fun sessionProject(summaryProject: String?, startProject: String?, cwd: String, fallback: String): String =
    summaryProject?.ifBlank { null } ?: startProject?.ifBlank { null }
        ?: cwd.split('/').filter { it.isNotEmpty() }.takeLast(2).joinToString("/").ifEmpty { null }
        ?: fallback

/** The line under a session's title: agent · ~short-ship · account · model, whatever is known. */
fun sessionSubtitle(agentId: String?, host: String, account: String?, model: String?): String =
    listOfNotNull(agentId?.ifBlank { null }, shortShip(host), account?.ifBlank { null }, model?.ifBlank { null })
        .joinToString(" · ")
