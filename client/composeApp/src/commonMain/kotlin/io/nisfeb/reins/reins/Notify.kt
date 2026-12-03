package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.Prefs

/** Something worth a system notification: for one session, or a machine (no sid). */
sealed interface Notice {
    val sid: Sid?
    /**
     * [reqId] as the harness offered it, for answering from the notification;
     * [input] is the request's raw JSON input, summarized so the user sees what
     * they would allow.
     */
    data class Permission(override val sid: Sid, val tool: String, val reqId: String = "", val input: String = "") : Notice
    /** A turn ended; [detail] is the harness's "turn done" / "turn failed: …". */
    data class TurnDone(override val sid: Sid, val detail: String) : Notice
    data class Ended(override val sid: Sid, val status: String) : Notice
    /** A session raised its hand (F3); [reason] says why (explicit or derived). */
    data class NeedsAttention(override val sid: Sid, val reason: String) : Notice
    /** A machine turned red; [reasons] say why. */
    data class MachineHealth(val ship: String, val reasons: List<String>) : Notice {
        override val sid: Sid? get() = null
    }
    /** A machine crossed a P2 health threshold (disk/RAM/Claude usage); [reasons] say which. */
    data class HealthAlert(val ship: String, val reasons: List<String>) : Notice {
        override val sid: Sid? get() = null
    }
}

/** Which notifications to raise; all on by default, kept in [Prefs]. */
data class NotifyPrefs(
    val permission: Boolean = true, val turnDone: Boolean = true, val ended: Boolean = true,
    /** A machine turning red (offline, harness down, disk nearly full). */
    val health: Boolean = true,
    /** A session raising its hand (F3: needs attention). */
    val needsAttention: Boolean = true,
    /** A machine crossing a P2 health threshold (disk/RAM/Claude usage near cap). */
    val healthAlert: Boolean = true,
) {
    fun save(prefs: Prefs) {
        prefs.put(KEY_PERMISSION, permission.toString())
        prefs.put(KEY_TURN_DONE, turnDone.toString())
        prefs.put(KEY_ENDED, ended.toString())
        prefs.put(KEY_HEALTH, health.toString())
        prefs.put(KEY_NEEDS_ATTENTION, needsAttention.toString())
        prefs.put(KEY_HEALTH_ALERT, healthAlert.toString())
    }

    companion object {
        private const val KEY_PERMISSION = "notifyPermission"
        private const val KEY_TURN_DONE = "notifyTurnDone"
        private const val KEY_ENDED = "notifyEnded"
        private const val KEY_HEALTH = "notifyHealth"
        private const val KEY_NEEDS_ATTENTION = "notifyNeedsAttention"
        private const val KEY_HEALTH_ALERT = "notifyHealthAlert"

        fun load(prefs: Prefs) = NotifyPrefs(
            permission = prefs.get(KEY_PERMISSION) != "false",
            turnDone = prefs.get(KEY_TURN_DONE) != "false",
            ended = prefs.get(KEY_ENDED) != "false",
            health = prefs.get(KEY_HEALTH) != "false",
            needsAttention = prefs.get(KEY_NEEDS_ATTENTION) != "false",
            healthAlert = prefs.get(KEY_HEALTH_ALERT) != "false",
        )
    }
}

/** A turn must have run longer than this for its end to notify. */
const val TURN_NOTIFY_AFTER_MS = 30_000L

/** The harness marks a turn's end as a running status whose detail starts "turn ". */
fun isTurnEnd(e: SessionEvent): Boolean =
    e is SessionEvent.Status && e.status == "running" && e.detail.startsWith("turn ")

/**
 * The notice [event] on [sid] deserves, if any. Never for the [focused]
 * session (open on screen with the window focused). A turn end notifies
 * only when its turn was sent at [turnStartedAt] more than 30 s before
 * [now] (milliseconds).
 */
fun noticeFor(
    sid: Sid, event: SessionEvent, turnStartedAt: Long?, now: Long, focused: Sid?, prefs: NotifyPrefs,
): Notice? {
    if (sid == focused) return null
    return when {
        event is SessionEvent.PermissionRequest ->
            if (prefs.permission) Notice.Permission(sid, event.tool, event.reqId, event.input) else null
        // a kill is the user's own doing, so it never notifies
        event is SessionEvent.Status && event.status in FINISHED_STATUSES && event.status != "killed" ->
            if (prefs.ended) Notice.Ended(sid, event.status) else null
        isTurnEnd(event) && prefs.turnDone && turnStartedAt != null &&
            now - turnStartedAt > TURN_NOTIFY_AFTER_MS ->
            Notice.TurnDone(sid, (event as SessionEvent.Status).detail)
        else -> null
    }
}

/**
 * F3: the needs-attention notices a fresh session list raises, given the
 * reason each session carried [before] (null when none). A notice fires only
 * on a false->true edge (a reason now where there was none), never for the
 * [focused] session, and never when the pref is off. Returns the notices and
 * the new reason-by-sid map to carry forward. Pure, for unit testing.
 */
fun needsAttentionNotices(
    before: Map<Sid, String>, summaries: List<SessionSummary>, focused: Sid?, prefs: NotifyPrefs,
): Pair<List<Notice.NeedsAttention>, Map<Sid, String>> {
    val now = summaries.mapNotNull { s -> s.needsAttention?.let { s.sid to it } }.toMap()
    val raised = if (!prefs.needsAttention) emptyList() else
        now.mapNotNull { (sid, reason) ->
            if (sid != focused && sid !in before) Notice.NeedsAttention(sid, reason) else null
        }
    return raised to now
}

/** The notification's title and body; [title] names the session (a machine's notice names the machine). */
fun noticeText(n: Notice, title: String): Pair<String, String> = when (n) {
    is Notice.Permission -> title to "Wants to use ${n.tool}"
    is Notice.TurnDone -> title to n.detail.replaceFirstChar { it.uppercase() }
    is Notice.Ended -> title to "Session ${n.status}"
    is Notice.NeedsAttention -> title to "Needs attention: ${n.reason}"
    is Notice.MachineHealth -> "${shortShip(n.ship)} is unhealthy" to n.reasons.joinToString(", ")
    is Notice.HealthAlert -> "${shortShip(n.ship)} crossed a threshold" to n.reasons.joinToString(", ")
}

/** Statuses that count as running for the Android foreground service. */
val RUNNING_STATUSES = setOf("starting", "running")

/**
 * Sessions running now: the ship's list, overridden by any status a live
 * feed has reported since (and sessions started here not yet listed).
 */
fun runningCount(summaries: List<SessionSummary>, live: Map<Sid, String>): Int {
    val status = summaries.associate { it.sid to it.status }.toMutableMap()
    live.forEach { (sid, st) -> if (st.isNotEmpty()) status[sid] = st }
    return status.values.count { it in RUNNING_STATUSES }
}

/**
 * The session's turn state from its last turn mark; null before any. A
 * message sent after that mark whose turn has not ended outranks it: the
 * turn is under way even if its working mark never reached this client,
 * which is how a pane's working row reads the same log.
 */
fun turnState(log: List<Pair<Long, SessionEvent>>): TurnState? {
    val i = log.indexOfLast { (it.second as? SessionEvent.Output)?.content is OutputContent.Turn }
    // a driver that never marks turns (a shell) has no turn state to outrank
    if (i < 0) return null
    val after = log.subList(i + 1, log.size)
    val sent = after.indexOfLast { (it.second as? SessionEvent.Output)?.content is OutputContent.User }
    if (sent >= 0 && after.subList(sent + 1, after.size).none { isTurnEnd(it.second) }) return TurnState.Working
    val t = (log[i].second as SessionEvent.Output).content as OutputContent.Turn
    return when (t.working) { true -> TurnState.Working; false -> TurnState.Idle; null -> TurnState.Unknown }
}

/**
 * The ship's list with each session's turn as this client saw it live: the
 * last turn mark in its log beats the list's, which is only as new as its
 * last fetch. Every view that shows a session working reads this one list,
 * so the sidebar, a pane's header and its tab never disagree.
 */
fun withLiveTurns(summaries: List<SessionSummary>, sessions: Map<Sid, SessionUiState>): List<SessionSummary> =
    summaries.map { sum -> sessions[sum.sid]?.log?.let { turnState(it) }?.let { sum.copy(turn = it) } ?: sum }

/**
 * Sessions on [host] that would block a harness update: running with a
 * turn in flight, or running with the turn state unknown (an older
 * harness), taken as working. [live] statuses and [liveWorking] (what this
 * client saw arrive) are newer than the ship's list.
 */
fun workingOn(host: String, summaries: List<SessionSummary>, live: Map<Sid, String>, liveTurns: Map<Sid, TurnState?>): Int =
    // only agent sessions have turns: the harness counts no pseudo-agent either
    summaries.filter { it.host == host && it.agentId !in PSEUDO_AGENTS }.count { s ->
        val st = live[s.sid]?.takeIf { it.isNotEmpty() } ?: s.status
        st in RUNNING_STATUSES && (liveTurns[s.sid] ?: s.turn) != TurnState.Idle
    }

fun runningOn(host: String, summaries: List<SessionSummary>, live: Map<Sid, String>): Int {
    val status = summaries.filter { it.host == host }.associate { it.sid to it.status }.toMutableMap()
    live.forEach { (sid, st) -> if (sid in status && st.isNotEmpty()) status[sid] = st }
    return status.values.count { it in RUNNING_STATUSES }
}

enum class ServiceAction { Start, Update, Stop, None }

/** What to do with the keep-alive service, given [running] sessions and whether it is [up]. */
fun serviceAction(running: Int, up: Boolean): ServiceAction = when {
    running > 0 && !up -> ServiceAction.Start
    running > 0 -> ServiceAction.Update
    up -> ServiceAction.Stop
    else -> ServiceAction.None
}
