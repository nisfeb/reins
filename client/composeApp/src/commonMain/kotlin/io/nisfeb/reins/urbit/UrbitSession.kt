package io.nisfeb.reins.urbit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

/**
 * Holds the session cookie for one authenticated Urbit ship and owns the
 * OkHttp client used for channel traffic. Call login() once; afterwards
 * openChannel() returns an UrbitChannel configured with this session's
 * base URL and cookie jar.
 *
 * Not thread-safe across login/logout, but concurrent channel use is fine.
 */
class UrbitSession(
    private val parentClient: OkHttpClient,
    private val store: SessionStore,
) {

    private val cookieJar = InMemoryCookieJar()
    // readTimeout 0: the channel's SSE stream is quiet for ~20 s between
    // Eyre heartbeats, and OkHttp's default 10 s kills it. RPC calls cap
    // themselves per call (UrbitChannel.withRpcTimeout).
    val http: OkHttpClient = parentClient.newBuilder()
        .cookieJar(cookieJar)
        .readTimeout(java.time.Duration.ZERO)
        .build()

    @Volatile var baseUrl: HttpUrl? = null
        private set
    @Volatile var shipName: String? = null
        private set

    /**
     * Authenticates against shipUrl (e.g. "https://mything.arvo.network" or
     * "http://localhost:8080") using +code. Strips dashes from the code
     * before POSTing. Returns Result.success(ship) on success.
     */
    suspend fun login(shipUrl: String, code: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = shipUrl.trimEnd('/').toHttpUrl()
                // Urbit's /~/login takes `password=<code>` with dashes intact.
                // Accept a leading `+` from users who paste verbatim from +code.
                val body = FormBody.Builder()
                    .add("password", code.trim().removePrefix("+"))
                    .build()
                val request = Request.Builder()
                    .url(url.newBuilder().addPathSegments("~/login").build())
                    .post(body)
                    .build()
                http.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) error("login HTTP ${resp.code}")
                    val cookie = cookieJar.loadForRequest(url)
                        .firstOrNull { it.name.startsWith("urbauth-~") }
                        ?: error("no urbauth cookie returned")
                    // Store with the leading ~ intact so ship references match
                    // the ship's wire format without client reconstruction.
                    val ship = cookie.name.removePrefix("urbauth-")
                    baseUrl = url
                    shipName = ship
                    // makeActive=true is load-bearing: the App() composable
                    // rebuilds session+store on ship change via
                    // key(loggedInShip) and the new session calls
                    // tryRestore() which reads store.active(). If save() ever
                    // defaults makeActive=false, the post-login re-key would
                    // not find the just-saved entry and the store would crash
                    // on a half-initialized session.
                    store.save(
                        SavedSession(
                            shipUrl = url.toString().trimEnd('/'),
                            ship = ship,
                            cookieName = cookie.name,
                            cookieValue = cookie.value,
                            cookieDomain = url.host,
                        ),
                        makeActive = true,
                    )
                    ship
                }
            }
        }

    /**
     * Sign out the currently active ship. Removes just its entry from
     * the session list — other saved ships stay. If a different ship
     * remains, the caller can switch to it; if the list is empty, the
     * UI returns to the login screen.
     */
    fun logout() {
        val s = shipName
        val url = baseUrl
        val cookies = url?.let { cookieJar.loadForRequest(it) }.orEmpty()
        baseUrl = null
        shipName = null
        cookieJar.clear()
        if (s != null) store.remove(s) else store.clearAll()
        if (url != null && cookies.isNotEmpty()) endOnShip(url, cookies)
    }

    /**
     * Ask the ship to end the session (and with it every channel it holds)
     * by POSTing `/~/logout` with the cookie being dropped, so the login
     * does not stay live there. Best-effort and off the caller's thread;
     * it goes through a client with no cookie jar, so a new login to the
     * same ship meanwhile is never the one ended.
     */
    private fun endOnShip(url: HttpUrl, cookies: List<Cookie>) {
        val client = parentClient.newBuilder()
            .followRedirects(false) // Eyre answers with a 303 to the login page
            .callTimeout(LOGOUT_TIMEOUT_SECS, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url(url.newBuilder().addPathSegments("~/logout").build())
            .header("Cookie", cookies.joinToString("; ") { "${it.name}=${it.value}" })
            .post(FormBody.Builder().build())
            .build()
        client.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {}
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) { response.close() }
        })
    }

    /**
     * Restore the currently-active saved session, if any. Returns the
     * ship patp on success (both baseUrl/shipName and the cookie jar are
     * now ready for channel use); null if no saved session exists.
     * Doesn't verify the cookie with the server — call a cheap scry after
     * if you need that. For multi-ship builds, the active ship is
     * whichever one the user last switched to (falling back to the only
     * ship if there's just one). [activate] false leaves the saved active
     * ship alone, for a side login (a notification's answer) that must not
     * switch the app to another ship.
     */
    fun tryRestore(ship: String? = null, activate: Boolean = true): String? {
        val saved = if (ship != null) {
            store.all().firstOrNull { it.ship == ship }
        } else store.active()
        if (saved == null) return null
        val url = runCatching { saved.shipUrl.toHttpUrl() }.getOrNull() ?: return null
        val cookie = Cookie.Builder()
            .name(saved.cookieName)
            .value(saved.cookieValue)
            .domain(saved.cookieDomain)
            .path("/")
            .build()
        // Fresh jar for this restore so no stale cookies from a prior
        // ship's session bleed into the new host's requests.
        cookieJar.clear()
        cookieJar.saveFromResponse(url, listOf(cookie))
        baseUrl = url
        shipName = saved.ship
        if (activate) store.setActive(saved.ship)
        return saved.ship
    }

    /** Open a new channel connection. Caller owns the returned instance. */
    fun openChannel(): UrbitChannel {
        val base = baseUrl ?: error("not logged in")
        // Eyre's action JSON wants the bare patp (no leading ~); strip it here
        // so the channel instance has a wire-ready value for subscribe/poke.
        val bareShip = (shipName ?: error("no ship")).removePrefix("~")
        return UrbitChannel(http, base, bareShip)
    }

    /** Our patp in wire form, e.g. "~mister-botter-dozzod-nisfeb". */
    val ourPatp: String get() = shipName ?: error("not logged in")

    private companion object {
        const val LOGOUT_TIMEOUT_SECS = 10L
    }
}

/**
 * Minimal in-memory cookie jar — no persistence, wiped on logout.
 *
 * The per-host list must be guarded: with concurrent HTTP calls
 * (parallel scries, uploads, pokes) two threads can hit the same host
 * at the same time, both call saveFromResponse, and corrupt the
 * ArrayList's size field — yielding ArrayIndexOutOfBoundsException
 * with negative dstPos out of arraycopy. Synchronizing on the inner
 * list serializes the read-modify-write and snapshotting on read keeps
 * loadForRequest off the lock's hot path.
 */
private class InMemoryCookieJar : CookieJar {
    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val list = store.getOrPut(url.host) { mutableListOf() }
        synchronized(list) {
            list.removeAll { existing -> cookies.any { it.name == existing.name } }
            list.addAll(cookies)
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val list = store[url.host] ?: return emptyList()
        // Snapshot under the lock so the filter walks a stable list.
        val snapshot = synchronized(list) { list.toList() }
        return snapshot.filter { it.matches(url) }
    }

    fun clear() = store.clear()
}
