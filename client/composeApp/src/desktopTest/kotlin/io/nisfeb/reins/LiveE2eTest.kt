package io.nisfeb.reins

import io.nisfeb.reins.net.FakeSessionStore
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.LogEntry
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

    /**
     * Single-ship task-loop e2e: the same machine is the task host, the assignee
     * device, and the echo harness host — so this exercises the WHOLE task stack
     * (behn loop -> handle-do -> handle-command -> lick -> echo harness ->
     * events -> session teardown) minus only the cross-ship ames hop (the two-ship
     * mirror is documented in the README, not automated — ~zod has no reins desk).
     *
     * `our` (the ship we log into) is both task-host and assignee.device, so the
     * loop drives the local harness directly. With REINS_E2E unset this returns
     * immediately. Run with the echo harness up against the logged-in ship:
     *
     *   cd ../harness
     *   REINS_SOCKET=/home/sneagan/software/tyr/.urb/dev/reins/reins.sock \
     *     REINS_DRIVERS=echo node --import tsx src/index.ts &
     *   cd ../client
     *   REINS_E2E=1 REINS_ZOD_URL=http://localhost:8080 \
     *     ./gradlew :composeApp:desktopTest --tests '*LiveE2eTest*'
     *
     * (localhost:8080 is ~tyr here — the ship the echo harness binds to.)
     */
    @Test
    fun taskLoopEcho() {
        if (System.getenv("REINS_E2E") != "1") return

        val storeDispatcher = Dispatchers.IO.limitedParallelism(1)

        runBlocking {
            val session = UrbitSession(OkHttpClient(), FakeSessionStore())
            val ship = session.login(zodUrl, zodCode).getOrThrow()

            val api = ReinsApi(session)
            val store = ReinsStore(api, storeDispatcher, controller = ship)

            val project = "e2e"
            val item = "task loop echo probe"

            try {
                // 1) Subscribe to /tasks, become the task host, arm a short tick.
                store.connectTasks()
                store.setTaskHost(ship)
                store.setTick("~s5")

                // 2) Add a task assigned to our own echo agent. id is minted by
                // the host; find the row back by its (project, item).
                store.addTask(project, item, Assignee(device = ship, agent = "echo", model = ""), "/tmp")

                // 3) The loop wakes (<= tick), starts a session for the open task
                // and binds its sid into the task. Await that binding.
                val bound = withTimeout(40_000) {
                    awaitUntil {
                        store.tasks.value.values.any { it.item == item && it.session != null }
                    }
                    store.tasks.value.values.first { it.item == item }
                }
                val sid = bound.session
                assertNotNull(sid, "loop never bound a session to the task")

                // 4) The loop send-turn'd the item; the echo harness echoes it
                // back into that bound session. Poll the session log via scry.
                val echoed = withTimeout(40_000) {
                    awaitSessionOutputContaining(api, sid!!, "echo: $item")
                }
                assertNotNull(echoed, "never saw the echoed item in the bound session")

                // 5) Mark done -> host tears the bound session down + flips the
                // task to %done (snapshot fact updates our subscribed mirror).
                store.markDone(bound.id)
                withTimeout(40_000) {
                    awaitUntil { store.tasks.value[bound.id]?.status == "done" }
                }
                assertTrue(
                    store.tasks.value[bound.id]?.status == "done",
                    "expected task done, got ${store.tasks.value[bound.id]?.status}",
                )

                // 6) Confirm the bound session reported teardown.
                val torn = withTimeout(40_000) {
                    awaitSessionStatusIn(api, sid!!, setOf("killed", "done", "failed"))
                }
                assertTrue(torn, "bound session never reported teardown")
            } finally {
                // Disarm the loop and clean up the test task so re-arm stops
                // prompting and the ship is left as found.
                store.setTick(null)
                store.tasks.value.values.filter { it.item == item }.forEach { store.deleteTask(it.id) }
                delay(500)
                store.dispose()
                api.close()
            }
        }
    }

    /** Poll the bound session's scry log for an Output event containing [needle]. */
    private suspend fun awaitSessionOutputContaining(
        api: ReinsApi,
        sid: Sid,
        needle: String,
    ): String? {
        while (true) {
            val hit = api.sessionLog(sid, 0).firstNotNullOfOrNull { entry: LogEntry ->
                val event = entry.event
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

    /** Poll the bound session's scry log until a Status event whose status is in [wanted]. */
    private suspend fun awaitSessionStatusIn(
        api: ReinsApi,
        sid: Sid,
        wanted: Set<String>,
    ): Boolean {
        while (true) {
            val hit = api.sessionLog(sid, 0).any { entry ->
                val event = entry.event
                event is SessionEvent.Status && event.status in wanted
            }
            if (hit) return true
            delay(200)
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
