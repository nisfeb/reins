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
