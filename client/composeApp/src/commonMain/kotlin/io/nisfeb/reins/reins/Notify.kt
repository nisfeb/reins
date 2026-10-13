package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.Prefs

/** Something worth a system notification: for one session, or a machine (no sid). */
sealed interface Notice {
    val sid: Sid?
    /** [reqId] as the harness offered it, for answering from the notification. */
    data class Permission(override val sid: Sid, val tool: String, val reqId: String = "") : Notice
    /** A turn ended; [detail] is the harness's "turn done" / "turn failed: …". */
    data class TurnDone(override val sid: Sid, val detail: String) : Notice
    data class Ended(override val sid: Sid, val status: String) : Notice
    /** A machine turned red; [reasons] say why. */
    data class MachineHealth(val ship: String, val reasons: List<String>) : Notice {
        override val sid: Sid? get() = null
    }
}

/** Which notifications to raise; all on by default, kept in [Prefs]. */
data class NotifyPrefs(
    val permission: Boolean = true, val turnDone: Boolean = true, val ended: Boolean = true,
    /** A machine turning red (offline, harness down, disk nearly full). */
    val health: Boolean = true,
) {
    fun save(prefs: Prefs) {
        prefs.put(KEY_PERMISSION, permission.toString())
        prefs.put(KEY_TURN_DONE, turnDone.toString())
        prefs.put(KEY_ENDED, ended.toString())
        prefs.put(KEY_HEALTH, health.toString())
    }

    companion object {
        private const val KEY_PERMISSION = "notifyPermission"
        private const val KEY_TURN_DONE = "notifyTurnDone"
        private const val KEY_ENDED = "notifyEnded"
        private const val KEY_HEALTH = "notifyHealth"

        fun load(prefs: Prefs) = NotifyPrefs(
            permission = prefs.get(KEY_PERMISSION) != "false",
            turnDone = prefs.get(KEY_TURN_DONE) != "false",
            ended = prefs.get(KEY_ENDED) != "false",
            health = prefs.get(KEY_HEALTH) != "false",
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
            if (prefs.permission) Notice.Permission(sid, event.tool, event.reqId) else null
        // a kill is the user's own doing, so it never notifies
        event is SessionEvent.Status && event.status in FINISHED_STATUSES && event.status != "killed" ->
            if (prefs.ended) Notice.Ended(sid, event.status) else null
        isTurnEnd(event) && prefs.turnDone && turnStartedAt != null &&
            now - turnStartedAt > TURN_NOTIFY_AFTER_MS ->
            Notice.TurnDone(sid, (event as SessionEvent.Status).detail)
        else -> null
    }
}

/** The notification's title and body; [title] names the session (a machine's notice names the machine). */
fun noticeText(n: Notice, title: String): Pair<String, String> = when (n) {
    is Notice.Permission -> title to "Wants to use ${n.tool}"
    is Notice.TurnDone -> title to n.detail.replaceFirstChar { it.uppercase() }
    is Notice.Ended -> title to "Session ${n.status}"
    is Notice.MachineHealth -> "${shortShip(n.ship)} is unhealthy" to n.reasons.joinToString(", ")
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

/** Sessions hosted on [host] running now, by the same rule as [runningCount]. */
/** The session's turn state from its last turn mark; null before any. */
fun turnState(log: List<Pair<Long, SessionEvent>>): TurnState? {
    val t = log.lastOrNull { (it.second as? SessionEvent.Output)?.content is OutputContent.Turn }
        ?.let { (it.second as SessionEvent.Output).content as OutputContent.Turn } ?: return null
    return when (t.working) { true -> TurnState.Working; false -> TurnState.Idle; null -> TurnState.Unknown }
}

/**
 * Sessions on [host] that would block a harness update: running with a
 * turn in flight, or running with the turn state unknown (an older
 * harness), taken as working. [live] statuses and [liveWorking] (what this
 * client saw arrive) are newer than the ship's list.
 */
fun workingOn(host: String, summaries: List<SessionSummary>, live: Map<Sid, String>, liveTurns: Map<Sid, TurnState?>): Int =
    // an update session is never working: the harness does not count it either
    summaries.filter { it.host == host && it.agentId != UPDATE_HARNESS_AGENT }.count { s ->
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
