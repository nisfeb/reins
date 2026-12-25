package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.BACKUPS_AGENT

/** Where a session sits in the sidebar, most pressing first. */
enum class StatusGroup(val label: String) {
    NeedsYou("Needs you"), Working("Working"), Idle("Idle"), Finished("Finished"),
}

/** How a session's status is coloured: a request, a failure, work in flight, quiet, or over. */
enum class StatusTone { Attention, Error, Working, Quiet, Done }

/**
 * One session's status as every surface shows it: its group, its tone, and
 * one line saying why. [unread]: idle with a result you have not seen yet.
 */
data class RowStatus(val group: StatusGroup, val tone: StatusTone, val message: String?, val unread: Boolean = false)

/** Live statuses that mean the machine is out of reach, not that the session ended. */
private val OUT_OF_REACH = setOf("orphaned", "unreachable", "lost")

/** System and scaffolding agents that bulk "End idle" and row End never stop. */
private val SYSTEM_AGENTS = PSEUDO_AGENTS + setOf("new-project", CHANGES_AGENT, BACKUPS_AGENT)

/** Whether [agentId] is a system or scaffolding agent rather than a user session. */
fun isSystemSession(agentId: String): Boolean =
    agentId in SYSTEM_AGENTS || agentId.startsWith("handoff-")

/**
 * Whether [s] is an idle session that bulk "End idle" should end: running
 * (not finished, still starting, or out of reach), not a system/scaffolding
 * agent, not starred, explicitly reported idle by the ship ([TurnState.Idle],
 * since null/unknown turns are treated as still busy), and in
 * [StatusGroup.Idle] (not waiting on permission or needing attention).
 */
fun isEndableIdle(
    s: SessionSummary,
    waiting: Boolean,
    starred: Boolean = s.starred,
): Boolean {
    if (s.status != "running") return false
    if (isSystemSession(s.agentId)) return false
    if (starred) return false
    if (s.turn != TurnState.Idle) return false
    return rowStatus(s, waiting).group == StatusGroup.Idle
}

/** The subset of [sessions] that bulk "End idle" should end, keeping input order. */
fun endableIdleSessions(
    sessions: List<SessionSummary>,
    waiting: (Sid) -> Boolean = { false },
    starred: (SessionSummary) -> Boolean = { it.starred },
): List<SessionSummary> = sessions.filter { isEndableIdle(it, waiting(it.sid), starred(it)) }

/**
 * Confirmation text for ending [count] idle sessions (optionally scoped, e.g.
 * "in reins" or "on ~sampel-palnet"), calling out any with unread replies.
 */
fun endIdleConfirmText(count: Int, unreadCount: Int, scope: String? = null): String {
    val noun = "idle session${if (count == 1) "" else "s"}"
    val where = scope?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
    val unreadNote = when {
        unreadCount <= 0 -> ""
        unreadCount == 1 -> " 1 has an unread reply."
        else -> " $unreadCount have unread replies."
    }
    return "End $count $noun$where?$unreadNote Their transcripts stay in Finished."
}

/**
 * The status of [s]. [waiting] is a pending permission or question; the ship's
 * needs-attention reason says why when it gives one. A working session says
 * what its turn is doing ([activity]); an idle one its last output ([preview]),
 * and whether that is news you have not read ([unread]).
 */
fun rowStatus(s: SessionSummary, waiting: Boolean, activity: String? = null, preview: String? = null, unread: Boolean = false): RowStatus {
    if (!s.isLive()) return RowStatus(StatusGroup.Finished, if (s.status == "done") StatusTone.Done else StatusTone.Error, s.status)
    val attention = s.needsAttention?.trim()?.takeIf { it.isNotEmpty() }
    if (waiting) return RowStatus(StatusGroup.NeedsYou, StatusTone.Attention, attention ?: "waiting on you")
    if (attention != null) return RowStatus(StatusGroup.NeedsYou, if (looksLikeFailure(attention)) StatusTone.Error else StatusTone.Attention, attention)
    if (s.status in OUT_OF_REACH) return RowStatus(StatusGroup.Idle, StatusTone.Error, "${shortShip(s.host)} is out of reach")
    if (s.isWorking()) return RowStatus(StatusGroup.Working, StatusTone.Working, activity?.takeIf { it.isNotBlank() } ?: "working")
    return RowStatus(StatusGroup.Idle, StatusTone.Quiet, preview?.lineSequence()?.lastOrNull { it.isNotBlank() }?.trim(), unread = unread)
}

private fun looksLikeFailure(reason: String): Boolean =
    reason.lowercase().let { r -> listOf("fail", "error", "undelivered", "crash").any { it in r } }

/** The section of idle sessions whose last result you have not seen. */
const val NEW_RESULTS = "New results"

/** How the sidebar's live sessions are grouped. */
enum class SidebarGrouping(val label: String) { Status("Status"), Project("Project"), Machine("Machine") }

/**
 * The sidebar's sections for [grouping], each a title and its sessions.
 * Starred sessions (live or finished, excluding any already in Needs you)
 * sit in a pinned "Starred" section right after Needs you so bookmarks
 * never sink to the bottom or hide inside Finished.
 *
 * By status: Needs you, [NEW_RESULTS] (unread idle), Starred, Working, Idle.
 * By project or machine: Needs you (if any starred needs you, it leads
 * its group), Starred pinned at the top, then project/machine sections.
 */
fun sidebarSections(
    live: List<SessionSummary>,
    grouping: SidebarGrouping,
    statusOf: (SessionSummary) -> RowStatus,
    starredFinished: List<SessionSummary> = emptyList(),
    isStarred: (SessionSummary) -> Boolean = { it.starred },
): List<Pair<String, List<SessionSummary>>> {
    // needs you, working, unread idle, idle, finished
    fun rank(s: SessionSummary) = statusOf(s).let { st -> st.group.ordinal * 2 + if (st.group == StatusGroup.Idle && !st.unread) 1 else 0 }
    val newestLive = live.sortedByDescending { it.active }
    val pinnedStarred = (newestLive.filter { statusOf(it).group != StatusGroup.NeedsYou && isStarred(it) } +
        starredFinished.filter(isStarred))
        .sortedWith(compareBy<SessionSummary> { rank(it) }.thenByDescending { it.active })
    val restLive = newestLive.filter { statusOf(it).group == StatusGroup.NeedsYou || !isStarred(it) }

    if (grouping == SidebarGrouping.Status) {
        val by = restLive.groupBy { statusOf(it).group }
        return buildList {
            by[StatusGroup.NeedsYou]?.let { add(StatusGroup.NeedsYou.label to it) }
            val (fresh, idle) = by[StatusGroup.Idle].orEmpty().partition { statusOf(it).unread }
            if (fresh.isNotEmpty()) add(NEW_RESULTS to fresh)
            if (pinnedStarred.isNotEmpty()) add("Starred" to pinnedStarred)
            by[StatusGroup.Working]?.let { add(StatusGroup.Working.label to it) }
            if (idle.isNotEmpty()) add(StatusGroup.Idle.label to idle)
        }
    }
    val key: (SessionSummary) -> String = when (grouping) {
        SidebarGrouping.Machine -> { s -> shortShip(s.host) }
        else -> { s -> s.project.ifBlank { if (s.isGeneral()) "General" else "Other" } }
    }
    val grouped = restLive.groupBy(key).entries
        .map { (k, ss) -> k to ss.sortedWith(compareBy<SessionSummary> { rank(it) }.thenByDescending { it.active }) }
        .sortedWith(compareBy<Pair<String, List<SessionSummary>>> { (_, ss) -> ss.minOf { rank(it) } }
            .thenByDescending { (_, ss) -> ss.maxOf { it.active } })
    return buildList {
        if (pinnedStarred.isNotEmpty()) add("Starred" to pinnedStarred)
        addAll(grouped)
    }
}

/** Where a session runs, in words: "inkwell on zod", and the agent when it is not Claude Code. */
fun placeOf(s: SessionSummary): String {
    val project = s.project.substringAfterLast('/').ifBlank { if (s.isGeneral()) "General" else "" }
    val place = if (project.isEmpty()) shortShip(s.host) else "$project on ${shortShip(s.host)}"
    return if (s.agentId.startsWith("claude")) place else "$place, ${s.agentId}"
}

/** A short mark for an agent, shown in its capsule. */
fun agentMark(agentId: String): String = when {
    agentId == "claude-code" -> "CC"
    agentId == "hermes" -> "He"
    agentId.startsWith("antigravity") -> "AG"
    agentId.startsWith("gemini") -> "Ge"
    agentId == "shell" -> ">_"
    isSystemSession(agentId) && agentId != "new-project" -> "··"
    else -> agentId.take(2).replaceFirstChar { it.uppercase() }
}

/** The model a session started with, from its stored opts; "" when none (the SDK default). */
fun SessionSummary.sessionModel(): String = toStartInfo().model.orEmpty()
