package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.fuzzyFilterBy

/** Statuses after which a session does nothing more. */
val FINISHED_STATUSES = setOf("done", "failed", "killed")

/** Not finished: starting, running, or orphaned/unreachable and maybe coming back. */
fun SessionSummary.isLive(): Boolean = status !in FINISHED_STATUSES

/** The list's title: the first user turn, else the agent and machine. */
fun SessionSummary.displayTitle(): String = title.ifBlank { "$agentId @ ${shortShip(host)}" }

/** What Resume needs, from the options the ship stored at start. */
fun SessionSummary.toStartInfo(): StartInfo =
    StartInfo(host, cwd, account.ifEmpty { null }, project.ifEmpty { null }, mode.ifEmpty { null })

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
