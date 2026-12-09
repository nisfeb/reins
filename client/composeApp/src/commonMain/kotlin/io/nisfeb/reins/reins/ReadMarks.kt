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
 */
class ReadMarks(private val prefs: Prefs, now: () -> Long = { System.currentTimeMillis() / 1000 }) {
    private val seen = mutableStateMapOf<String, Long>()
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
        s.isLive() && !s.isWorking() && s.active > (seen[key(s.sid)] ?: since.value)

    /** [s] is on screen now: what it has done so far is read. */
    fun see(s: SessionSummary) {
        val k = key(s.sid)
        if ((seen[k] ?: Long.MIN_VALUE) >= s.active) return
        seen[k] = s.active
        save()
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
