package io.nisfeb.reins

import io.nisfeb.reins.net.loggedInSession
import io.nisfeb.reins.reins.ReinsApi
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TurnSend
import io.nisfeb.reins.reins.resumeShouldReconnect
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * A ship whose Eyre channels are modelled per channel id: one that never
 * acks a poke (clogged), or one that acks each. Real time throughout: the
 * channel runs on OkHttp threads.
 */
class ChannelReconnectTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(30)

    private lateinit var server: MockWebServer
    private val sid = Sid("~zod", "0v3.abcde.fghij")

    /** Channel ids in the order they were first used. */
    private val channels = CopyOnWriteArrayList<String>()
    /** (channel index, PUT body) for every channel PUT. */
    private val puts = CopyOnWriteArrayList<Pair<Int, String>>()
    /** Whether the channel at an index acks pokes. */
    @Volatile private var acks: (Int) -> Boolean = { true }
    /** The session log scry's answer. */
    @Volatile private var log = "[]"
    /** The first SSE body, when a test wants it to end or kick. */
    @Volatile private var firstStream: String? = null

    private val heartbeats = ":\n".repeat(5000)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/~/scry/")) return MockResponse().setBody(if ("/log/" in path) log else "[]")
                val id = path.removePrefix("/~/channel/")
                synchronized(channels) { if (id !in channels) channels.add(id) }
                val i = channels.indexOf(id)
                if (request.method == "PUT") {
                    puts.add(i to request.body.readUtf8())
                    return MockResponse().setResponseCode(204)
                }
                firstStream?.takeIf { i == 0 }?.let {
                    return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(it)
                }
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

    private fun turnPokes(channel: Int) = puts.count { (i, b) -> i == channel && "send-turn" in b }

    private fun <T> withStore(block: suspend (ReinsApi, ReinsStore) -> T): T {
        val api = ReinsApi(loggedInSession(server), ackTimeoutMs = 600)
        val pool = Executors.newSingleThreadExecutor()
        val store = ReinsStore(api, pool.asCoroutineDispatcher(), "~zod")
        return try {
            runBlocking { block(api, store) }
        } finally {
            store.dispose(); api.close(); pool.shutdownNow()
        }
    }

    private suspend fun settled(store: ReinsStore): TurnSend = withTimeout(15_000) {
        while (true) {
            val s = store.turnSends.value[sid]?.lastOrNull()
            if (s != null && s.state != SendState.Pending) return@withTimeout s
            delay(20)
        }
        @Suppress("UNREACHABLE_CODE") error("")
    }

    @Test
    fun anAckedSendNeedsNoReconnect() = withStore { _, store ->
        store.sendTurn(sid, "~bus", "hello")
        assertEquals(SendState.Acked, settled(store).state)
        assertEquals(1, channels.size)
        assertEquals(1, turnPokes(0))
    }

    @Test
    fun aCloggedChannelIsReplacedAndTheTurnResentOnce() = withStore { _, store ->
        acks = { it > 0 } // the first channel is clogged
        store.sendTurn(sid, "~bus", "hello")
        assertEquals(SendState.Acked, settled(store).state)
        assertEquals(2, channels.size, "a new channel id")
        assertEquals(1, turnPokes(0))
        assertEquals(1, turnPokes(1), "the resend lands once")
        assertTrue(puts.any { (i, b) -> i == 0 && "\"action\":\"delete\"" in b }, "the clogged channel is deleted")
    }

    @Test
    fun aTurnThatLandedIsNotResent() = withStore { _, store ->
        acks = { it > 0 }
        // the ship logged the turn; only its ack was lost
        log = """[{"seq":0,"event":{"type":"output","content":"{\"user\":\"hello\"}"}}]"""
        store.sendTurn(sid, "~bus", "hello")
        assertEquals(SendState.Acked, settled(store).state)
        assertEquals(1, puts.count { "send-turn" in it.second }, "no double send")
        assertTrue(puts.any { (i, b) -> i == 0 && "\"action\":\"delete\"" in b }, "the clogged channel is still replaced")
    }

    @Test
    fun aSendThatNeverLandsFailsAndRetryKeepsTheText() = withStore { _, store ->
        acks = { false }
        store.sendTurn(sid, "~bus", "hello")
        val failed = settled(store)
        assertEquals(SendState.Failed, failed.state)
        assertEquals("hello", failed.text)
        acks = { true }
        store.retryTurn(sid, "~bus", failed.id)
        val again = settled(store)
        assertEquals(SendState.Acked, again.state)
        assertEquals(failed.id, again.id)
        assertTrue(puts.last { "send-turn" in it.second }.second.contains("\"text\":\"hello\""))
    }

    @Test
    fun aDeadStreamReplacesTheChannel() = withStore { api, _ ->
        firstStream = "" // the SSE ends at once
        val ex = runCatching { withTimeout(5_000) { api.openTasks().first() } }.exceptionOrNull()
        assertTrue(ex is java.io.IOException, "$ex")
        val again = api.openTasks()
        assertEquals(2, channels.size, "a fresh channel; channels=$channels")
        assertTrue(puts.any { (i, b) -> i == 1 && "\"action\":\"subscribe\"" in b })
        assertTrue(puts.any { (i, b) -> i == 0 && "\"action\":\"delete\"" in b })
        assertTrue(again !== null)
    }

    @Test
    fun aQuitForEverySubscriptionReplacesTheChannel() = withStore { api, _ ->
        firstStream = "data: {\"id\":1,\"response\":\"quit\"}\n\n$heartbeats"
        val ex = runCatching { withTimeout(5_000) { api.openTasks().first() } }.exceptionOrNull()
        assertTrue("kicked" in (ex?.message ?: ""), "$ex")
        api.openTasks()
        assertEquals(2, channels.size, "channels=$channels")
        assertNotEquals(channels[0], channels[1])
    }

    @Test
    fun staleOnResume() {
        // an open stream with no bytes (not even Eyre's heartbeat) for too long
        assertTrue(resumeShouldReconnect(sseOpen = true, lastActivityAt = 0, now = 60_000))
        assertFalse(resumeShouldReconnect(sseOpen = true, lastActivityAt = 50_000, now = 60_000))
        // no stream open: the next use opens one anyway
        assertFalse(resumeShouldReconnect(sseOpen = false, lastActivityAt = 0, now = 600_000))
    }
}
