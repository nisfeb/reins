package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.Prefs
import io.nisfeb.reins.urbit.asStr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request

/** A published release of the client: its tag ("v0.2.14") and its page. */
data class AppRelease(val tag: String, val url: String)

/** Where the latest release is read from; the repo is private, so without auth this usually fails, quietly. */
const val RELEASES_LATEST = "https://api.github.com/repos/nisfeb/reins/releases/latest"

/** The release check runs at most this often. */
const val UPDATE_CHECK_EVERY_MS = 24 * 3_600_000L

private fun parts(v: String): List<Int>? {
    val core = v.trim().removePrefix("v")
    if (!Regex("""\d+(\.\d+)*""").matches(core)) return null // a pre-release or garbage: never offered
    return core.split('.').map { it.toIntOrNull() ?: return null }
}

/** Whether version [a] is newer than [b], number by number (0.2.10 > 0.2.9); false when either will not parse. */
fun versionNewer(a: String, b: String): Boolean {
    val x = parts(a) ?: return false
    val y = parts(b) ?: return false
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = (x.getOrNull(i) ?: 0) - (y.getOrNull(i) ?: 0)
        if (d != 0) return d > 0
    }
    return false
}

/** GitHub's latest-release body as an [AppRelease]; null for anything else, or a page not on github.com. */
fun parseRelease(body: String): AppRelease? {
    val o = catching { Json.parseToJsonElement(body) as? JsonObject } ?: return null
    val tag = o["tag_name"].asStr() ?: return null
    val url = o["html_url"].asStr()?.takeIf { it.startsWith("https://github.com/") } ?: return null
    return AppRelease(tag, url)
}

/**
 * Read the latest release over a client made from [http] with a 10 s
 * limit on the whole call (the app's own client never times out reads, for
 * its event stream); null on any failure (no network, a 404 without auth).
 */
suspend fun fetchLatestRelease(http: OkHttpClient): AppRelease? = withContext(Dispatchers.IO) {
    val bounded = http.newBuilder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()
    catching {
        val req = Request.Builder().url(RELEASES_LATEST).header("Accept", "application/vnd.github+json").build()
        bounded.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string()?.let(::parseRelease) else null }
    }
}

/** [block]'s value, or null when it throws; a cancellation still cancels. */
private inline fun <T> catching(block: () -> T?): T? = try {
    block()
} catch (c: kotlinx.coroutines.CancellationException) {
    throw c
} catch (_: Exception) {
    null
}

/**
 * The once-a-day release check: [fetch] at most every [UPDATE_CHECK_EVERY_MS],
 * its answer kept in [prefs] meanwhile, and the release offered only when
 * it is newer than [current]. Storage that fails only means asking again.
 */
class UpdateCheck(
    private val prefs: Prefs,
    private val current: String = CLIENT_VERSION,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val fetch: suspend () -> AppRelease?,
) {
    suspend fun newer(): AppRelease? {
        val now = clock()
        val last = catching { prefs.get(KEY_AT)?.toLongOrNull() }
        val known = catching { prefs.get(KEY_RELEASE) }?.let(::parseRelease)
        val release = if (last != null && now - last in 0 until UPDATE_CHECK_EVERY_MS) known else {
            val got = catching { fetch() }
            catching {
                prefs.put(KEY_AT, now.toString())
                // a failed request leaves the release known before
                if (got != null) prefs.put(KEY_RELEASE, buildJsonObject {
                    put("tag_name", got.tag)
                    put("html_url", got.url)
                }.toString())
            }
            got ?: known
        }
        return release?.takeIf { versionNewer(it.tag, current) }
    }

    private companion object {
        const val KEY_AT = "updateCheckedAt"
        const val KEY_RELEASE = "updateLatest"
    }
}
