package io.nisfeb.reins.reins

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

/** How the sidebar's live sessions are grouped. */
enum class SidebarGrouping(val label: String) { Status("Status"), Project("Project"), Machine("Machine") }

/**
 * The sidebar's live sections for [grouping], each a title and its sessions.
 * By status: Needs you, Working, Idle, each newest activity first, with the
 * idle ones you have not read leading Idle. By project or machine: the
 * sections holding something that needs you come first, then the most
 * recently active; inside one, what needs you leads, and unread idle ones
 * come before the rest of the idle.
 */
fun sidebarSections(
    live: List<SessionSummary>,
    grouping: SidebarGrouping,
    statusOf: (SessionSummary) -> RowStatus,
): List<Pair<String, List<SessionSummary>>> {
    val newest = live.sortedByDescending { it.active }
    if (grouping == SidebarGrouping.Status) {
        val by = newest.groupBy { statusOf(it).group }
        return listOf(StatusGroup.NeedsYou, StatusGroup.Working, StatusGroup.Idle)
            .mapNotNull { g -> by[g]?.let { ss -> g.label to ss.sortedByDescending { statusOf(it).unread } } }
    }
    val key: (SessionSummary) -> String = when (grouping) {
        SidebarGrouping.Machine -> { s -> shortShip(s.host) }
        else -> { s -> s.project.ifBlank { if (s.isGeneral()) "General" else "Other" } }
    }
    // needs you, working, unread idle, idle
    fun rank(s: SessionSummary) = statusOf(s).let { st -> st.group.ordinal * 2 + if (st.group == StatusGroup.Idle && !st.unread) 1 else 0 }
    return newest.groupBy(key).entries
        .map { (k, ss) -> k to ss.sortedWith(compareBy<SessionSummary> { rank(it) }.thenByDescending { it.active }) }
        .sortedWith(compareBy<Pair<String, List<SessionSummary>>> { (_, ss) -> ss.minOf { rank(it) } }
            .thenByDescending { (_, ss) -> ss.maxOf { it.active } })
}

/** A short mark for an agent, shown in its capsule. */
fun agentMark(agentId: String): String = when {
    agentId == "claude-code" -> "CC"
    agentId == "hermes" -> "He"
    agentId.startsWith("antigravity") -> "AG"
    agentId.startsWith("gemini") -> "Ge"
    agentId == "shell" -> ">_"
    agentId.startsWith("handoff-") || agentId in setOf("drain-scan", "reclaim", "update-harness", "harness-config", "changes", "backups") -> "··"
    else -> agentId.take(2).replaceFirstChar { it.uppercase() }
}
