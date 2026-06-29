package io.nisfeb.reins

import io.nisfeb.reins.net.FakeSessionStore
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReinsApi
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.urbit.UrbitSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Full-stack live e2e: client -> Eyre -> ~zod -> ames -> ~tyr -> lick -> harness
 * -> echo driver. Gated by REINS_E2E=1 so the normal desktopTest run skips it
 * (no live ship there). Drives ReinsApi/ReinsStore directly — no UI.
 *
 * Prereqs (the runner sets these up): ~zod up at http://localhost:8081 with the
 * fakezod code, ~tyr watched by ~zod, and the harness running against ~tyr with
 * the echo driver. The echo driver mirrors turns as "echo: <text>" outputs,
 * raises a permission-request on "please permit this", and emits
 * "permission allow received" after an allow verdict.
 *
 * Class-level JUnit Timeout is the hard backstop (interrupts the test thread);
 * each await also has a bounded withTimeout so a missing fact fails loudly
 * rather than parking until the class timeout.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveE2eTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(90)

    // ~zod's live Eyre port. The plan named 8081, but on this machine 8081 is
    // ~tyr and ~zod is on 8080 (verified: only http://localhost:8080 returns an
    // urbauth-~zod cookie + login 200). Overridable via REINS_ZOD_URL.
    private val zodUrl = System.getenv("REINS_ZOD_URL") ?: "http://localhost:8080"
    private val zodCode = "lidlut-tabwed-pillex-ridrup"
    private val host = "~tyr"

    @Test
    fun fullStackEchoSession() {
        if (System.getenv("REINS_E2E") != "1") return

        // Single-threaded dispatcher for the store (F3 threading contract).
        val storeDispatcher = Dispatchers.IO.limitedParallelism(1)

        runBlocking {
            val session = UrbitSession(OkHttpClient(), FakeSessionStore())
            val ship = session.login(zodUrl, zodCode).getOrThrow()
            assertTrue(ship == "~zod", "expected to log in as ~zod, got $ship")

            val api = ReinsApi(session)
            val store = ReinsStore(api, storeDispatcher, controller = ship)

            try {
                // 1) Devices: ~tyr must be present.
                store.refreshDevices()
                val devices = withTimeout(30_000) {
                    awaitUntil { store.devices.value.any { it.ship == host } }
                    store.devices.value
                }
                assertTrue(
                    devices.any { it.ship == host },
                    "expected $host in devices, got $devices",
                )

                // 2) Start an echo session on ~tyr; collect its log via the fact flow.
                val sid: Sid = store.startSession(host, "echo", "/tmp")

                // startSession is fire-and-forget: it returns the Sid immediately
                // and does the subscribe+poke asynchronously. Await the host's
                // first event (the "running" status) before sending a turn — a
                // turn poked before start-session lands nacks ("no-such-session")
                // and wedges the session unreachable.
                withTimeout(30_000) {
                    awaitUntil {
                        val s = store.sessions.value[sid]
                        s != null && (s.log.isNotEmpty() || s.status.isNotBlank())
                    }
                }

                // 3) Turn -> echo output.
                store.sendTurn(sid, host, "hello from the client")
                val echoOut = withTimeout(30_000) {
                    awaitOutputContaining(store, sid, "echo: hello from the client")
                }
                assertNotNull(echoOut, "never saw echoed output for the first turn")

                // 4) Turn that provokes a permission request.
                store.sendTurn(sid, host, "please permit this")
                val req = withTimeout(30_000) {
                    awaitUntil { store.sessions.value[sid]?.pendingPermission != null }
                    store.sessions.value[sid]?.pendingPermission
                }
                assertNotNull(req, "never saw a pending permission request")

                // 5) Allow it -> confirmation output.
                store.answerPermission(sid, req!!.reqId, host, allow = true)
                val confirm = withTimeout(30_000) {
                    awaitOutputContaining(store, sid, "permission allow received")
                }
                assertNotNull(confirm, "never saw the permission-allow confirmation")

                // 6) End the session -> killed status.
                store.endSession(sid, host)
                withTimeout(30_000) {
                    awaitUntil { store.sessions.value[sid]?.status == "killed" }
                }
                assertTrue(
                    store.sessions.value[sid]?.status == "killed",
                    "expected killed status, got ${store.sessions.value[sid]?.status}",
                )
            } finally {
                store.dispose()
                api.close()
            }
        }
    }

    /** Poll until [cond] holds; the caller wraps this in a bounded withTimeout. */
    private suspend fun awaitUntil(cond: () -> Boolean) {
        while (!cond()) delay(200)
    }

    /**
     * Poll the session log until an Output event whose text/raw content contains
     * [needle] appears. Returns that text, or null only if cancelled by timeout.
     */
    private suspend fun awaitOutputContaining(
        store: ReinsStore,
        sid: Sid,
        needle: String,
    ): String? {
        while (true) {
            val state: SessionUiState? = store.sessions.value[sid]
            val hit = state?.log?.firstNotNullOfOrNull { (_, event) ->
                if (event is SessionEvent.Output) {
                    val text = when (val c = event.content) {
                        is OutputContent.Text -> c.text
                        is OutputContent.Raw -> c.json
                        is OutputContent.ToolUse -> "${c.name} ${c.input}"
                    }
                    if (text.contains(needle)) text else null
                } else {
                    null
                }
            }
            if (hit != null) return hit
            delay(200)
        }
    }
}
