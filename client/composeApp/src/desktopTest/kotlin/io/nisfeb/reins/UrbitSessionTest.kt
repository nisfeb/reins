package io.nisfeb.reins

import io.nisfeb.reins.net.FakeSessionStore
import io.nisfeb.reins.urbit.UrbitSession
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
}
