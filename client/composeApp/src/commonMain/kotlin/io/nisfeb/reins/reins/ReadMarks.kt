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
 * on all. The newer of the two marks counts.
 */
class ReadMarks(
    private val prefs: Prefs,
    private val share: (Sid, Long, onFail: () -> Unit) -> Unit = { _, _, _ -> },
    now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val seen = mutableStateMapOf<String, Long>()
    // the marks sent to our ship and not yet in a summary, so one view sends
    // once; a failed send leaves, from the store's thread, to be sent again
    private val sent = java.util.concurrent.ConcurrentHashMap<String, Long>()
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
    fun see(s: SessionSummary) {
        val k = key(s.sid)
        if ((seen[k] ?: Long.MIN_VALUE) < s.active) {
            seen[k] = s.active
            save()
        }
        if ((s.seen ?: Long.MIN_VALUE) < s.active && (sent[k] ?: Long.MIN_VALUE) < s.active) {
            val at = s.active
            sent[k] = at
            share(s.sid, at) { sent.remove(k, at) }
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
