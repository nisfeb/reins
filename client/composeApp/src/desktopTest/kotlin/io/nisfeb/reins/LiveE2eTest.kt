package io.nisfeb.reins

import io.nisfeb.reins.net.FakeSessionStore
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReinsApi
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.startOpts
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
    val timeout: Timeout = Timeout.seconds(240)

    // The logged-in ship's Eyre port + code. On this machine 8080 is ~tyr
    // (+code norber-mirsyd-lapfer-nordes) and 8081 is ~zod (the fakezod
    // default code below). Override both for whichever ship you point at:
    //   REINS_ZOD_URL=http://localhost:8080 REINS_ZOD_CODE=norber-...
    private val zodUrl = System.getenv("REINS_ZOD_URL") ?: "http://localhost:8080"
    private val zodCode = System.getenv("REINS_ZOD_CODE") ?: "lidlut-tabwed-pillex-ridrup"
    // The ship hosting the echo session, and the ship the full-stack test
    // must log in as. Defaults are this machine's old ~zod/~tyr pair; the
    // fleet set (scripts/fleet-e2e.sh) names its own two ships.
    private val host = System.getenv("REINS_HOST") ?: "~tyr"
    private val controller = System.getenv("REINS_CONTROLLER") ?: "~zod"

    @Test
    fun fullStackEchoSession() {
        if (System.getenv("REINS_E2E") != "1") return

        // Single-threaded dispatcher for the store (F3 threading contract).
        val storeDispatcher = Dispatchers.IO.limitedParallelism(1)

        runBlocking {
            val session = UrbitSession(OkHttpClient(), FakeSessionStore())
            val ship = session.login(zodUrl, zodCode).getOrThrow()
            assertTrue(ship == controller, "expected to log in as $controller, got $ship")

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

                // 3b) A turn with one small image reaches the harness.
                store.sendTurn(sid, host, "with a picture",
                    listOf(io.nisfeb.reins.ui.PendingImage("image/png", byteArrayOf(-119, 80, 78, 71))))
                val imgOut = withTimeout(30_000) { awaitOutputContaining(store, sid, "[images: 1]") }
                assertNotNull(imgOut, "never saw the echoed image count")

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

                // 3) The add lands and facts back to our /tasks mirror.
                val added = withTimeout(40_000) {
                    awaitUntil { store.tasks.value.values.any { it.item == item } }
                    store.tasks.value.values.first { it.item == item }
                }

                // 4) Completion contract, end to end: the loop wakes (<= tick),
                // mints a session, send-turns the WRAPPED first prompt; the echo
                // driver reflects it — token included — and the host's detector
                // flips the task %done + tears the session down, no manual
                // markDone. (echo trivially trips the token's documented
                // echo-ceiling; here that's the feature.) NOTE: we deliberately
                // do NOT await the intermediate session binding — echo completes
                // so fast that bound→done can flash by between polls.
                withTimeout(40_000) {
                    awaitUntil { store.tasks.value[added.id]?.status == "done" }
                }
                val done = store.tasks.value[added.id]
                assertTrue(
                    done?.status == "done",
                    "task never self-completed off the agent's token output; got ${done?.status}",
                )
                // The done flip runs through set-status %done, which also unbinds
                // the (torn-down) session.
                assertTrue(
                    done?.session == null,
                    "completed task should have its session unbound, got ${done?.session}",
                )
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

    /**
     * Fleet dispatch e2e, logged in to the controller: the host's harness
     * (echo, REINS_ECHO_USAGE=1, an `e2e` account and one git repo as a
     * project root) reports to the controller, which ranks it. Reads the
     * suggestion for REINS_E2E_PROJECT, then starts an echo session on the
     * suggested machine and account. scripts/fleet-e2e.sh sets all of this up.
     */
    @Test
    fun dispatchSuggestsAndStarts() {
        if (System.getenv("REINS_E2E") != "1") return
        val project = System.getenv("REINS_E2E_PROJECT") ?: error("REINS_E2E_PROJECT is not set")

        val storeDispatcher = Dispatchers.IO.limitedParallelism(1)

        runBlocking {
            val session = UrbitSession(OkHttpClient(), FakeSessionStore())
            val ship = session.login(zodUrl, zodCode).getOrThrow()
            assertTrue(ship == controller, "expected to log in as $controller, got $ship")

            val api = ReinsApi(session)
            val store = ReinsStore(api, storeDispatcher, controller = ship)

            try {
                // 1) Wait for the host's reports to reach the controller.
                var last = api.dispatch()
                withTimeout(60_000) {
                    while (true) {
                        last = api.dispatch()
                        val p = last.projects.firstOrNull { it.name == project }
                        if (p?.machines?.firstOrNull()?.ship == host && last.accounts.any { it.account == "e2e" }) break
                        delay(1_000)
                    }
                }
                val machine = last.projects.first { it.name == project }.machines.first()

                // 2) Start an echo session on the suggested machine and account.
                val sid: Sid = store.startSession(
                    machine.ship, "echo", machine.path, startOpts("e2e", project, null, null),
                )
                withTimeout(30_000) {
                    awaitUntil {
                        val s = store.sessions.value[sid]
                        s != null && (s.log.isNotEmpty() || s.status.isNotBlank())
                    }
                }

                // 3) A turn comes back echoed.
                store.sendTurn(sid, machine.ship, "yo")
                val out = withTimeout(30_000) { awaitOutputContaining(store, sid, "echo: yo") }
                assertNotNull(out, "never saw echoed output for the dispatched session")

                store.endSession(sid, machine.ship)
            } finally {
                store.dispose()
                api.close()
            }
        }
    }

    /**
     * Four ~400 KB images in one turn, logged in to the controller: the
     * poke crosses Eyre, ames and lick, and the echo harness reports how
     * many images it got. A later text turn must still echo, so the flow
     * is not blocked behind the big one.
     */
    @Test
    fun imageTurnEcho() {
        if (System.getenv("REINS_E2E") != "1") return

        val storeDispatcher = Dispatchers.IO.limitedParallelism(1)

        runBlocking {
            val session = UrbitSession(OkHttpClient(), FakeSessionStore())
            val ship = session.login(zodUrl, zodCode).getOrThrow()
            assertTrue(ship == controller, "expected to log in as $controller, got $ship")

            val api = ReinsApi(session)
            val store = ReinsStore(api, storeDispatcher, controller = ship)

            try {
                store.refreshDevices()
                withTimeout(30_000) { awaitUntil { store.devices.value.any { it.ship == host } } }

                val sid: Sid = store.startSession(host, "echo", "/tmp")
                withTimeout(30_000) {
                    awaitUntil {
                        val s = store.sessions.value[sid]
                        s != null && (s.log.isNotEmpty() || s.status.isNotBlank())
                    }
                }

                val rng = java.util.Random(16)
                val images = List(4) {
                    io.nisfeb.reins.ui.PendingImage("image/jpeg", ByteArray(400 * 1024).also { b -> rng.nextBytes(b) })
                }
                val t0 = System.nanoTime()
                store.sendTurn(sid, host, "four pictures", images)
                val out = withTimeout(120_000) { awaitOutputContaining(store, sid, "[images: 4]") }
                println("imageTurnEcho: 4 images echoed in ${(System.nanoTime() - t0) / 1_000_000} ms")
                assertNotNull(out, "never saw the echoed image count")
                val st = store.sessions.value[sid]
                assertTrue(
                    st?.status !in setOf("failed", "unreachable") && st?.error == null,
                    "session went bad after the image turn: status=${st?.status} error=${st?.error}",
                )

                store.sendTurn(sid, host, "after the pictures")
                val later = withTimeout(30_000) { awaitOutputContaining(store, sid, "echo: after the pictures") }
                assertNotNull(later, "a text turn after the image turn never echoed")

                store.endSession(sid, host)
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
                        is OutputContent.Turn -> "turn ${c.working}"
                        is OutputContent.ToolUse -> "${c.name} ${c.input}"
                        is OutputContent.Mode -> "mode ${c.mode}"
                        is OutputContent.User -> c.text
                        is OutputContent.Tool -> "${c.name} ${c.input}"
                        is OutputContent.ToolResult -> c.text
                        is OutputContent.Usage -> "usage"
                        is OutputContent.Subagent -> "agent ${c.description}"
                        is OutputContent.Model -> "model ${c.model}"
                        is OutputContent.Note -> c.text
                        is OutputContent.Shell -> c.text
                        is OutputContent.Commands -> "commands ${c.commands.joinToString { it.name }}"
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
