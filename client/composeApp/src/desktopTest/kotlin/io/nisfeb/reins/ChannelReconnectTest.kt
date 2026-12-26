package io.nisfeb.reins

import io.nisfeb.reins.net.loggedInSession
import io.nisfeb.reins.reins.PokeUnconfirmed
import io.nisfeb.reins.reins.ReinsApi
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TurnSend
import io.nisfeb.reins.reins.idempotentPoke
import io.nisfeb.reins.reins.resumeShouldReconnect
import io.nisfeb.reins.reins.sendTurn
import io.nisfeb.reins.reins.startSession
import io.nisfeb.reins.reins.taskDelete
import io.nisfeb.reins.reins.taskSetStatus
import io.nisfeb.reins.reins.adminAction
import io.nisfeb.reins.reins.setMode
import io.nisfeb.reins.reins.endSession
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A ship whose Eyre channels are modelled per channel id, as Eyre runs
 * them: a channel exists once a PUT has created it (a GET before that is a
 * 404), and one either acks each poke or is clogged and never does. Real
 * time throughout: the channel runs on OkHttp threads.
 */
class ChannelReconnectTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private lateinit var server: MockWebServer
    private val sid = Sid("~zod", "0v3.abcde.fghij")

    /** Channel ids in the order they were first used. */
    private val channels = CopyOnWriteArrayList<String>()
    private val created = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** (channel index, PUT body) for every channel PUT. */
    private val puts = CopyOnWriteArrayList<Pair<Int, String>>()
    /** GETs that came before their channel existed. */
    private val early404s = java.util.concurrent.atomic.AtomicInteger()
    /** Whether the channel at an index acks pokes. */
    @Volatile private var acks: (Int) -> Boolean = { true }
    /** The session log scry's answer. */
    @Volatile private var log = "[]"
    /** The /sessions scry's answer. */
    @Volatile private var sessions = "[]"
    /** How many times the /sessions scry was asked. */
    private val sessionScries = java.util.concurrent.atomic.AtomicInteger()
    /** The SSE body for a channel, when a test wants it to end or kick. */
    @Volatile private var stream: (Int) -> String? = { null }

    private val heartbeats = ":\n".repeat(5000)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.endsWith("/sessions.json")) sessionScries.incrementAndGet()
                if (path.startsWith("/~/scry/")) return MockResponse().setBody(when {
                    "/log/" in path -> log
                    path.endsWith("/sessions.json") -> sessions
                    else -> "[]"
                })
                val id = path.removePrefix("/~/channel/")
                synchronized(channels) { if (id !in channels) channels.add(id) }
                val i = channels.indexOf(id)
                if (request.method == "PUT") {
                    puts.add(i to request.body.readUtf8())
                    created.add(id)
                    return MockResponse().setResponseCode(204)
                }
                if (id !in created) { early404s.incrementAndGet(); return MockResponse().setResponseCode(404) }
                // throttled too: a kick's stream stays open after it, and does not race its own end
                stream(i)?.let { return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(it)
                    .throttleBody(64, 100, TimeUnit.MILLISECONDS) }
                val body = (if (acks(i)) (1..10).joinToString("") { n ->
                    "data: {\"id\":$n,\"response\":\"poke\",\"ok\":\"ok\"}\n\n"
                } else "") + heartbeats
                // throttled so the stream stays open, as Eyre's does
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
                    .throttleBody(64, 100, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun pokes(channel: Int, what: String) = puts.count { (i, b) -> i == channel && what in b }
    private fun pokes(what: String) = puts.count { (_, b) -> what in b && "\"action\":\"poke\"" in b }
    // a turn goes through our ship's queue (v0.2.16), else as a send-turn
    private fun turnPokes(channel: Int? = null) = puts.count { (i, b) ->
        (channel == null || i == channel) && "\"action\":\"poke\"" in b && ("send-turn" in b || "reins-queue" in b)
    }
    private fun deleted(channel: Int) = puts.any { (i, b) -> i == channel && "\"action\":\"delete\"" in b }

    private fun api() = ReinsApi(loggedInSession(server), ackTimeoutMs = 600)

    private fun <T> withStore(block: suspend (ReinsApi, ReinsStore) -> T): T {
        val api = api()
        val pool = Executors.newSingleThreadExecutor()
        val store = ReinsStore(api, pool.asCoroutineDispatcher(), "~zod", confirmDelaysMs = listOf(100, 200, 300))
        return try {
            runBlocking { block(api, store) }
        } finally {
            store.dispose(); api.close(); pool.shutdownNow()
        }
    }

    private fun <T> withApi(block: suspend (ReinsApi) -> T): T {
        val api = api()
        return try { runBlocking { block(api) } } finally { api.close() }
    }

    private suspend fun settled(store: ReinsStore): TurnSend = withTimeout(20_000) {
        while (true) {
            val s = store.turnSends.value[sid]?.lastOrNull()
            if (s != null && s.state != SendState.Pending) return@withTimeout s
            delay(20)
        }
        @Suppress("UNREACHABLE_CODE") error("")
    }

    @Test
    fun aFreshChannelIsCreatedByItsFirstPutBeforeItsStreamOpens() = withStore { _, store ->
        store.sendTurn(sid, "~bus", "hello")
        assertEquals(SendState.Acked, settled(store).state)
        assertEquals(1, channels.size)
        assertEquals(1, turnPokes(0))
        assertEquals(0, early404s.get(), "no GET before the channel exists")
    }

    @Test
    fun aCloggedTurnIsNeverResentAndReadsUnconfirmed() = withStore { _, store ->
        acks = { it > 0 }
        store.sendTurn(sid, "~bus", "hello")
        assertEquals(SendState.Unconfirmed, settled(store).state)
        assertEquals(1, turnPokes(), "no automatic resend")
        assertTrue(deleted(0), "the clogged channel is replaced")
    }

    @Test
    fun aCloggedTurnThatShowsUpInTheLogLanded() = withStore { _, store ->
        acks = { it > 0 }
        log = """[{"seq":0,"event":{"type":"output","content":"{\"user\":\"hello\"}"}}]"""
        store.sendTurn(sid, "~bus", "hello")
        assertEquals(SendState.Acked, settled(store).state)
        assertEquals(1, turnPokes())
    }

    @Test
    fun retryIsTheUsersCallAndKeepsTheText() = withStore { _, store ->
        acks = { false }
        store.sendTurn(sid, "~bus", "hello")
        val stuck = settled(store)
        assertEquals(SendState.Unconfirmed, stuck.state)
        acks = { true }
        store.retryTurn(sid, "~bus", stuck.id)
        val again = settled(store)
        assertEquals(SendState.Acked, again.state)
        assertEquals(stuck.id, again.id)
        assertEquals(2, turnPokes())
        assertTrue(puts.last { "reins-queue" in it.second }.second.contains("\"text\":\"hello\""))
    }

    @Test
    fun onlyIdempotentPokesAreResent() = withApi { api ->
        acks = { it > 0 }
        api.setTaskStatus("t1", "done") // resent once on the new channel
        assertEquals(1, pokes(0, "set-status"))
        assertEquals(1, pokes(1, "set-status"))
        val ex = runCatching { api.deleteTask("t1") }.exceptionOrNull()
        // the replacement is paced, so the delete went on the second channel, which acks
        assertNull(ex)
        assertEquals(1, pokes("\"action\":\"delete\",\"id\""))
    }

    @Test
    fun aNonIdempotentPokeUnackedIsUnconfirmedNotResent() = withApi { api ->
        acks = { false }
        val ex = runCatching { api.do_("~bus", endSession(sid)) }.exceptionOrNull()
        assertTrue(ex is PokeUnconfirmed, "$ex")
        assertEquals(1, pokes("end-session"))
    }

    // a poke whose channel was replaced after it picked it, before its PUT,
    // never went: it goes on the new channel, even one not safe to resend
    @Test
    fun aPokeThatRacedItsChannelsReplacementGoesOnTheNewOne() = withApi { api ->
        stream = { if (it == 0) "" else null }
        var staged = false
        api.beforePoke = {
            if (!staged) {
                staged = true
                // the channel the poke picked dies and is replaced under it
                runCatching { withTimeout(5_000) { api.openTasks().first() } }
                withTimeout(5_000) { while (!deleted(0)) delay(20) }
            }
        }
        api.do_("~bus", endSession(sid))
        assertEquals(0, pokes(0, "end-session"))
        assertEquals(1, pokes(1, "end-session"))
    }

    @Test
    fun theAllowlist() {
        assertTrue(idempotentPoke("reins", "reins-do", buildJsonObject { put("host", "~b"); put("command", setMode(sid, "plan")) }))
        assertTrue(idempotentPoke("reins", "reins-task-do", taskSetStatus("t", "done")))
        assertTrue(idempotentPoke("reins", "reins-admin", adminAction("allow", "~b")))
        assertTrue(idempotentPoke("reins", "reins-admin", adminAction("watch-device", "~b")))
        assertTrue(idempotentPoke("settings", "settings-event", buildJsonObject { put("put-entry", buildJsonObject {}) }))
        assertFalse(idempotentPoke("reins", "reins-do", buildJsonObject { put("host", "~b"); put("command", sendTurn(sid, "x")) }))
        assertFalse(idempotentPoke("reins", "reins-do", buildJsonObject { put("host", "~b"); put("command", startSession(sid, "a", "/", "")) }))
        assertFalse(idempotentPoke("reins", "reins-task-do", taskDelete("t")))
        // clearing a finished session (v0.2.4) twice clears it once
        assertTrue(idempotentPoke("reins", "reins-do", buildJsonObject { put("host", "~b"); put("command", io.nisfeb.reins.reins.forgetSession(sid)) }))
        assertTrue(idempotentPoke("reins", "reins-admin", io.nisfeb.reins.reins.adminForgetFinished(null)))
    }

    @Test
    fun anUnconfirmedStartThatTheShipListsStarted() = withStore { _, store ->
        acks = { it > 0 }
        val s = store.startSession("~bus", "claude-code", "/tmp")
        sessions = """[{"sid":{"controller":"${s.controller}","key":"${s.key}"},"host":"~bus","agentId":"a1","cwd":"/tmp","status":"running","events":0}]"""
        // the unacked start looks for itself in the list, and finds itself
        withTimeout(10_000) { while (sessionScries.get() == 0) delay(20) }
        delay(100) // its answer lands
        val st = store.sessions.value[s]
        assertNotNull(st)
        assertNull(st.error, "it started")
        assertFalse(st.startUnconfirmed)
        assertEquals(1, pokes("start-session"))
    }

    @Test
    fun anUnconfirmedStartTheShipLacksOffersARetry() = withStore { _, store ->
        acks = { it > 0 }
        val s = store.startSession("~bus", "claude-code", "/tmp")
        withTimeout(10_000) { while (store.sessions.value[s]?.startUnconfirmed != true) delay(20) }
        assertEquals(1, pokes("start-session"), "never resent by itself")
        store.retryStart(s)
        withTimeout(10_000) { while (pokes("start-session") < 2) delay(20) }
    }

    @Test
    fun aDeadStreamReplacesTheChannel() = withApi { api ->
        stream = { if (it == 0) "" else null }
        val ex = runCatching { withTimeout(5_000) { api.openTasks().first() } }.exceptionOrNull()
        assertTrue(ex is java.io.IOException, "$ex")
        api.openTasks()
        assertEquals(2, channels.size, "a fresh channel; channels=$channels")
        assertTrue(puts.any { (i, b) -> i == 1 && "\"action\":\"subscribe\"" in b })
        withTimeout(5_000) { while (!deleted(0)) delay(20) } // the delete goes in the background
    }

    @Test
    fun replacementIsPaced() = withApi { api ->
        stream = { "" } // every stream dies at once
        repeat(6) { runCatching { withTimeout(2_000) { api.openTasks().first() } } }
        assertTrue(channels.size <= 2, "at most one replacement in a few seconds; channels=$channels")
    }

    @Test
    fun noReplacementWhileBackgrounded() = withApi { api ->
        api.setForeground(false)
        stream = { if (it == 0) "" else null }
        runCatching { withTimeout(5_000) { api.openTasks().first() } }
        delay(300)
        assertFalse(deleted(0), "nothing replaced in the background")
        api.setForeground(true)
        withTimeout(5_000) { while (!deleted(0)) delay(20) }
    }

    @Test
    fun aSingleKickedSubscriptionResubscribesOnTheSameChannel() = withApi { api ->
        stream = { if (it == 0) "data: {\"id\":1,\"response\":\"quit\"}\n\n$heartbeats" else null }
        val ex = runCatching { withTimeout(5_000) { api.openTasks().first() } }.exceptionOrNull()
        assertTrue("kicked" in (ex?.message ?: ""), "$ex")
        api.openTasks()
        delay(300)
        assertEquals(1, channels.size, "channels=$channels")
        assertFalse(deleted(0))
    }

    @Test
    fun staleOnResume() {
        assertTrue(resumeShouldReconnect(sseOpen = true, lastActivityAt = 0, now = 60_000))
        assertFalse(resumeShouldReconnect(sseOpen = true, lastActivityAt = 50_000, now = 60_000))
        assertFalse(resumeShouldReconnect(sseOpen = false, lastActivityAt = 0, now = 600_000))
    }
}
