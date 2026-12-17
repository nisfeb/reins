package io.nisfeb.reins.reins

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import io.nisfeb.reins.urbit.Prefs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What this device has seen of each session: the session's last activity
 * (its `active`, ship seconds) when it was last on screen. A session whose
 * activity is newer than that has news you have not read. A session never
 * seen here counts from when this device began keeping marks, so the first
 * run does not mark every old session unread.
 *
 * Our ship keeps a mark too (the summary's `seen`, state-22), the newest any
 * of our devices sent through [share]: a session read on one device is read
 * on all. The newer of the two marks counts, and [reconcile] keeps both sides
 * in sync whenever fresh summaries arrive so marks that failed to send while
 * offline or behind a stale poll still reach the ship.
 */
class ReadMarks(
    private val prefs: Prefs,
    private val share: (Sid, Long, onFail: () -> Unit) -> Unit = { _, _, _ -> },
    private val requestRefresh: () -> Unit = {},
    now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val seen = mutableStateMapOf<String, Long>()
    // Marks sent to our ship and not yet confirmed in a summary, so one view
    // sends once; a failed send clears its entry to retry on the next sync.
    private val sent = java.util.concurrent.ConcurrentHashMap<String, Long>()
    // Live event counts seen on screen before /x/sessions caught up: resolved
    // against the next summary whose event count matches.
    private val pendingEvents = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val since = mutableStateOf(0L)

    init {
        since.value = prefs.get(SINCE_PREF)?.toLongOrNull() ?: now().also { prefs.put(SINCE_PREF, it.toString()) }
        runCatching {
            (Json.parseToJsonElement(prefs.get(SEEN_PREF) ?: "{}") as JsonObject).forEach { (k, v) ->
                (v as? JsonPrimitive)?.content?.toLongOrNull()?.let { seen[k] = it }
            }
        }
    }

    /** [s] has news you have not read: idle and live, active since you last saw it. */
    fun unread(s: SessionSummary): Boolean =
        s.isLive() && !s.isWorking() && s.active > maxOf(seen[key(s.sid)] ?: since.value, s.seen ?: Long.MIN_VALUE)

    /** [s] is on screen now: what it has done so far is read, here and on our ship. */
    fun see(s: SessionSummary) = see(s.sid, s, 0L)

    /**
     * [sid] was viewed on screen (or heard aloud) up to [seenEvents] live events.
     * Marks [summary]'s `active` immediately when available, and if live events
     * are ahead of [summary] (or [summary] has not arrived yet), records
     * [seenEvents] and requests a summary refresh so the ship's exact `active`
     * is marked even if the user navigates away before the refresh returns.
     */
    fun see(sid: Sid, summary: SessionSummary?, seenEvents: Long) {
        val k = key(sid)
        if (summary != null) {
            val target = maxOf(summary.active, summary.seen ?: Long.MIN_VALUE)
            if ((seen[k] ?: Long.MIN_VALUE) < target) {
                seen[k] = target
                save()
            }
            val local = seen[k] ?: target
            pushIfAhead(sid, k, local, summary.seen)
        }
        if (summary == null || seenEvents > summary.events) {
            val want = maxOf(seenEvents, 1L)
            pendingEvents.merge(k, want, ::maxOf)
            requestRefresh()
        }
    }

    /**
     * Reconcile local marks and pending live-event views against fresh [summaries]
     * from the ship: resolves pending views, pulls newer ship marks locally, and
     * retries pushing any local mark that the ship does not yet hold.
     */
    fun reconcile(summaries: List<SessionSummary>) {
        var dirty = false
        for (s in summaries) {
            val k = key(s.sid)
            val shipSeen = s.seen
            if (shipSeen != null) {
                val inflight = sent[k]
                if (inflight != null && inflight <= shipSeen) sent.remove(k, inflight)
            }
            val pending = pendingEvents[k]
            if (pending != null) {
                if (s.events <= pending) {
                    if ((seen[k] ?: Long.MIN_VALUE) < s.active) {
                        seen[k] = s.active
                        dirty = true
                    }
                    if (s.events >= pending) pendingEvents.remove(k, pending)
                } else {
                    pendingEvents.remove(k, pending)
                }
            }
            if (shipSeen != null && shipSeen > (seen[k] ?: Long.MIN_VALUE)) {
                seen[k] = shipSeen
                dirty = true
            }
            val local = seen[k]
            if (local != null) pushIfAhead(s.sid, k, local, shipSeen)
        }
        if (dirty) save()
    }

    /** Allow any in-flight marks to retry on the next [reconcile] after a reconnect. */
    fun resetInFlight() {
        sent.clear()
    }

    private fun pushIfAhead(sid: Sid, k: String, local: Long, shipSeen: Long?) {
        if ((shipSeen ?: Long.MIN_VALUE) < local && (sent[k] ?: Long.MIN_VALUE) < local) {
            sent[k] = local
            share(sid, local) { sent.remove(k, local) }
        }
    }

    private fun save() {
        // the newest marks only, so a device that saw many sessions keeps a small pref
        val kept = seen.entries.sortedByDescending { it.value }.take(MAX_MARKS)
        prefs.put(SEEN_PREF, buildJsonObject { kept.forEach { (k, v) -> put(k, v) } }.toString())
    }

    private fun key(sid: Sid) = "${sid.controller}/${sid.key}"

    private companion object {
        const val SEEN_PREF = "sessionsSeen"
        const val SINCE_PREF = "sessionsSeenSince"
        const val MAX_MARKS = 500
    }
}
