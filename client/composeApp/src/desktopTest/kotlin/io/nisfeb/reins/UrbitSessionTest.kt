package io.nisfeb.reins

import io.nisfeb.reins.net.FakeSessionStore
import io.nisfeb.reins.urbit.UrbitSession
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UrbitSessionTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    // Eyre heartbeats only every ~20 s, so the SSE channel dies under
    // OkHttp's default 10 s read timeout ("event stream closed").
    @Test fun sessionClientHasNoReadTimeout() {
        val session = UrbitSession(OkHttpClient(), FakeSessionStore())
        assertEquals(0, session.http.readTimeoutMillis)
    }

    @Test
    fun loginCapturesCookieAndFollowUpRequestCarriesIt() = runTest {
        // /~/login responds by setting the urbauth-~zod cookie (the ship's
        // wire format), then the follow-up scry must carry it back up.
        server.enqueue(
            MockResponse()
                .setResponseCode(204)
                .addHeader("set-cookie", "urbauth-~zod=0v1.abc; Path=/; HttpOnly"),
        )
        // The authenticated follow-up: a scry. Body content is irrelevant here.
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"ok":true}"""),
        )

        val store = FakeSessionStore()
        val session = UrbitSession(OkHttpClient(), store)

        val ship = session.login(server.url("/").toString(), "lidlut-tabwed-pillex-ridrup").getOrThrow()
        assertEquals("~zod", ship)

        // The login POST went to /~/login with the +code as the password form field.
        val loginReq = server.takeRequest()
        assertEquals("POST", loginReq.method)
        assertEquals("/~/login", loginReq.path)
        assertTrue(loginReq.body.readUtf8().contains("password=lidlut-tabwed-pillex-ridrup"))

        // Session captured the cookie into the store as an active session.
        assertEquals("~zod", store.activeShip())
        assertEquals("urbauth-~zod", store.active()!!.cookieName)
        assertEquals("0v1.abc", store.active()!!.cookieValue)

        // A follow-up authenticated request carries the cookie: the cookie jar
        // matches localhost (MockWebServer's host) and attaches urbauth-~zod.
        session.openChannel().scry("reins", "/x/devices")
        val scryReq = server.takeRequest()
        assertEquals("/~/scry/reins/x/devices.json", scryReq.path)
        assertEquals("urbauth-~zod=0v1.abc", scryReq.getHeader("Cookie"))
    }

    // A notification's answer logs in as its own ship without switching the app to it.
    @Test fun aSideRestoreLeavesTheActiveShipAlone() {
        val store = FakeSessionStore()
        store.save(io.nisfeb.reins.urbit.SavedSession("http://localhost:1", "~zod", "urbauth-~zod", "a", "localhost"), makeActive = true)
        store.save(io.nisfeb.reins.urbit.SavedSession("http://localhost:2", "~nec", "urbauth-~nec", "b", "localhost"), makeActive = false)
        val session = UrbitSession(OkHttpClient(), store)
        assertEquals("~nec", session.tryRestore("~nec", activate = false))
        assertEquals("~nec", session.ourPatp)
        assertEquals("~zod", store.activeShip())
    }

    // Logging out ends the session on the ship too, not only here.
    @Test fun logoutPostsToTheShip() {
        server.enqueue(MockResponse().setResponseCode(303).addHeader("location", "/~/login"))
        val store = FakeSessionStore()
        val base = server.url("/").toString().trimEnd('/')
        store.save(io.nisfeb.reins.urbit.SavedSession(base, "~zod", "urbauth-~zod", "0v1.abc", server.hostName))
        val session = UrbitSession(OkHttpClient(), store)
        session.tryRestore()
        session.logout()
        val req = server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)!!
        assertEquals("POST", req.method)
        assertEquals("/~/logout", req.path)
        assertEquals("urbauth-~zod=0v1.abc", req.getHeader("Cookie"))
        assertEquals(null, store.activeShip())
    }
    // A late ack after the channel was dropped would make it again on the ship.
    @Test fun nothingIsPutOnADeletedChannel() = kotlinx.coroutines.runBlocking {
        val gate = java.util.concurrent.CountDownLatch(1)
        val bodies = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                bodies += body
                if ("\"ack\"" in body) gate.await(5, java.util.concurrent.TimeUnit.SECONDS)
                return MockResponse().setResponseCode(204)
            }
        }
        val channel = io.nisfeb.reins.net.loggedInSession(server).openChannel()
        val io = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        val ack = io.launch { channel.ack(1) }
        kotlinx.coroutines.withTimeout(5_000) { while (bodies.isEmpty()) kotlinx.coroutines.delay(10) } // fails, never hangs
        val delete = io.launch { channel.delete() }
        kotlinx.coroutines.delay(300)
        assertEquals(1, bodies.size, "the delete waits for the ack in flight")
        gate.countDown()
        ack.join(); delete.join()
        assertTrue("\"delete\"" in bodies[1], bodies.toString())
        channel.ack(2) // skipped
        val poke = runCatching { channel.poke("reins", "reins-do", kotlinx.serialization.json.JsonObject(emptyMap())) }
        assertTrue(poke.exceptionOrNull() is io.nisfeb.reins.urbit.ChannelDeleted, "$poke")
        channel.delete() // once only
        assertEquals(2, bodies.size, bodies.toString())
    }

    // A poke, subscribe or unsubscribe in flight would make the channel
    // again were it to land after the delete, so the delete waits for it.
    @Test fun theDeleteWaitsForAPokeInFlight() = kotlinx.coroutines.runBlocking {
        val gate = java.util.concurrent.CountDownLatch(1)
        val bodies = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                bodies += body
                if ("\"poke\"" in body) gate.await(5, java.util.concurrent.TimeUnit.SECONDS)
                return MockResponse().setResponseCode(204)
            }
        }
        val channel = io.nisfeb.reins.net.loggedInSession(server).openChannel()
        val io = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        val poke = io.launch { channel.poke("reins", "reins-do", kotlinx.serialization.json.JsonObject(emptyMap())) }
        kotlinx.coroutines.withTimeout(5_000) { while (bodies.isEmpty()) kotlinx.coroutines.delay(10) } // fails, never hangs
        val delete = io.launch { channel.delete() }
        kotlinx.coroutines.delay(300)
        assertEquals(1, bodies.size, "the delete waits for the poke in flight")
        gate.countDown()
        poke.join(); delete.join()
        assertTrue("\"delete\"" in bodies[1], bodies.toString())
    }

    // A delete given up while a slow ack held it sent nothing: a later one goes.
    @Test fun aTimedOutDeleteCanBeTriedAgain() = kotlinx.coroutines.runBlocking {
        val gate = java.util.concurrent.CountDownLatch(1)
        val bodies = java.util.concurrent.CopyOnWriteArrayList<String>()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                bodies += body
                if ("\"ack\"" in body) gate.await(5, java.util.concurrent.TimeUnit.SECONDS)
                return MockResponse().setResponseCode(204)
            }
        }
        val channel = io.nisfeb.reins.net.loggedInSession(server).openChannel()
        val io = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        val ack = io.launch { channel.ack(1) }
        kotlinx.coroutines.withTimeout(5_000) { while (bodies.isEmpty()) kotlinx.coroutines.delay(10) } // fails, never hangs
        assertEquals(null, kotlinx.coroutines.withTimeoutOrNull(300) { channel.delete() })
        assertTrue(!channel.deleted, "still live")
        gate.countDown()
        ack.join()
        channel.delete()
        assertEquals(2, bodies.size, bodies.toString())
        assertTrue("\"delete\"" in bodies[1], bodies.toString())
        assertTrue(channel.deleted)
    }
}
