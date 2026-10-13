package io.nisfeb.reins

import io.nisfeb.reins.net.loggedInSession
import io.nisfeb.reins.reins.ReinsApi
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.udText
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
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
import kotlin.test.assertTrue

/**
 * A session whose log has passed 1,000 entries. The ship reads the seq in
 * a session path or a log scry with `slaw %ud`, which takes only Hoon's
 * dotted form (1.502): "1502" is refused, the subscribe nacks and the scry
 * is a 404. A nacked /from path made the store fall back to the base path
 * for every session, so each reconnect replayed whole logs, one ack PUT
 * per entry, until a poke's ack waited too long and the channel was
 * replaced, and it began again.
 */
class LongSessionTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(30)

    private lateinit var server: MockWebServer
    private val key = "0v3.abcde.fghij"
    private val subscribes = CopyOnWriteArrayList<String>()
    private val scries = CopyOnWriteArrayList<String>()
    private val heartbeats = ":\n".repeat(5000)

    // what `slaw %ud` takes: no leading zeros, a dot before each group of three
    private val ud = Regex("""0|[1-9][0-9]{0,2}(\.[0-9]{3})*""")

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/~/scry/")) {
                    scries.add(path)
                    val log = Regex("""/log/([^/]+)\.json$""").find(path)
                    return when {
                        log != null && !ud.matches(log.groupValues[1]) -> MockResponse().setResponseCode(404)
                        log != null -> MockResponse().setBody("[]")
                        path.endsWith("/sessions.json") -> MockResponse().setBody(
                            """[{"sid":{"controller":"~zod","key":"$key"},"host":"~bus","agent":"claude",""" +
                                """"status":"running","events":1502}]""")
                        else -> MockResponse().setBody("[]")
                    }
                }
                if (request.method == "PUT") {
                    val body = request.body.readUtf8()
                    Regex(""""path":"([^"]+)"""").findAll(body).forEach { subscribes.add(it.groupValues[1]) }
                    return MockResponse().setResponseCode(204)
                }
                // the stream: each subscribe so far answered as the ship would
                val answers = subscribes.mapIndexed { i, p ->
                    val seq = Regex("""^/session/~zod/$key/([^/]+)$""").find(p)?.groupValues?.get(1)
                    val ok = seq == null || ud.matches(seq)
                    val id = i + 1
                    "id: $id\ndata: " + (if (ok) """{"id":$id,"response":"subscribe","ok":"ok"}"""
                        else """{"id":$id,"response":"subscribe","err":"crash"}""") + "\n\n"
                }.joinToString("")
                return MockResponse().setHeader("Content-Type", "text/event-stream")
                    .setBody(answers + heartbeats).throttleBody(64, 100, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun aLongRunningSessionIsFollowedFromItsEndNotReplayedWhole() {
        val api = ReinsApi(loggedInSession(server), ackTimeoutMs = 600)
        val pool = Executors.newSingleThreadExecutor()
        val store = ReinsStore(api, pool.asCoroutineDispatcher(), "~zod")
        try {
            runBlocking {
                store.refreshSessions()
                withTimeout(10_000) { while (subscribes.none { it.startsWith("/session/") }) delay(50) }
                delay(2_000) // a nack, and a fallback, would have come by now
            }
        } finally {
            store.dispose(); api.close(); pool.shutdownNow()
        }
        val sessionPaths = subscribes.filter { it.startsWith("/session/") }
        assertEquals(listOf("/session/~zod/$key/1.502"), sessionPaths, "the session is followed from its end, once")
        assertTrue(scries.none { "/log/1502" in it }, "$scries")
    }

    @Test
    fun aLogScryWritesItsSeqAsHoonDoes() = runBlocking {
        val api = ReinsApi(loggedInSession(server))
        try {
            api.sessionLog(io.nisfeb.reins.reins.Sid("~zod", key), 1502)
        } finally {
            api.close()
        }
        assertEquals(listOf("/~/scry/reins/session/~zod/$key/log/1.502.json"), scries)
    }

    @Test
    fun udTextDotsEachGroupOfThree() {
        assertEquals("0", udText(0))
        assertEquals("999", udText(999))
        assertEquals("1.000", udText(1000))
        assertEquals("1.502", udText(1502))
        assertEquals("1.234.567", udText(1_234_567))
    }
}
