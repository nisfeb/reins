package io.nisfeb.reins.reins

import androidx.compose.runtime.mutableStateMapOf
import io.nisfeb.reins.urbit.Prefs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull

/**
 * Starred/bookmarked sessions. On a state-25 ship, `summary.starred` is the
 * authoritative state synced across all devices; this helper falls back to
 * local [prefs] only if the connected ship is older than state-25 and refuses
 * `set-starred`.
 */
class StarredSessions(
    private val prefs: Prefs,
    private val share: (Sid, Boolean, onRefused: () -> Unit) -> Unit = { _, _, _ -> },
) {
    private val local = mutableStateMapOf<String, Boolean>()
    private var shipUnsupported = false

    init {
        runCatching {
            (Json.parseToJsonElement(prefs.get(PREF_KEY) ?: "[]") as JsonArray).forEach { el ->
                (el as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { local[it] = true }
            }
        }
    }

    fun isStarred(s: SessionSummary): Boolean =
        if (shipUnsupported) (local[key(s.sid)] == true || s.starred) else s.starred

    fun isStarred(sid: Sid, summary: SessionSummary?): Boolean =
        if (summary != null) isStarred(summary) else (shipUnsupported && local[key(sid)] == true)

    fun toggle(sid: Sid, summary: SessionSummary?) {
        val next = !isStarred(sid, summary)
        if (shipUnsupported) {
            setLocal(sid, next)
            return
        }
        share(sid, next) {
            shipUnsupported = true
            setLocal(sid, next)
        }
    }

    fun onReconnect() {
        shipUnsupported = false
    }

    private fun setLocal(sid: Sid, starred: Boolean) {
        val k = key(sid)
        if (starred) local[k] = true else local.remove(k)
        prefs.put(PREF_KEY, buildJsonArray { local.keys.sorted().forEach { add(JsonPrimitive(it)) } }.toString())
    }

    private fun key(sid: Sid) = "${sid.controller}/${sid.key}"

    private companion object {
        const val PREF_KEY = "sessionsStarred"
    }
}
