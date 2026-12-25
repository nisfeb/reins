package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.FleetUpdater
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.MachinePlan
import io.nisfeb.reins.reins.FleetPlan
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StepState
import io.nisfeb.reins.reins.UpdateMode
import io.nisfeb.reins.reins.fleetSummary
import io.nisfeb.reins.reins.sessionStatusLabel
import io.nisfeb.reins.reins.workingOn
import io.nisfeb.reins.ui.AgentsScreen
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class UpdateWhenIdleTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private class Feed : SessionFeed {
        val calls = mutableListOf<String>()
        override suspend fun openSession(sid: Sid): Flow<SessionUpdate> {
            calls += "open ${sid.key}"
            return kotlinx.coroutines.flow.MutableSharedFlow()
        }
        override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<LogEntry>()
        override suspend fun do_(host: String, command: JsonObject) { calls += "do $host $command" }
        override suspend fun admin(action: String, ship: String) {}
        override suspend fun devices() = emptyList<Device>()
        override suspend fun updateHarness(ship: String, key: String, force: Boolean) { calls += "update $ship $key $force" }
    }

    @Test
    fun whenIdleStartsTheUpdateSessionWithItsOpts() = runTest {
        val feed = Feed()
        val store = ReinsStore(feed, coroutineContext[ContinuationInterceptor] as CoroutineDispatcher, "~zod")
        val sid = store.updateHarness("~nec", UpdateMode.WhenIdle)
        val forced = store.updateHarness("~nec", UpdateMode.Force)
        advanceUntilIdle()
        // subscribed first; an older desk's update poke carries only force, so
        // when-idle rides the plain start-session (an older harness ignores it)
        assertEquals(listOf(
            "open ${sid.key}",
            "do ~nec " + """{"action":"start-session","sid":{"controller":"~zod","key":"${sid.key}"},""" +
                """"agentId":"update-harness","cwd":"","opts":"{\"whenIdle\":true,\"pause\":true}"}""",
        ), feed.calls.filter { sid.key in it })
        assertEquals(listOf("open ${forced.key}", "update ~nec ${forced.key} true"), feed.calls.filter { forced.key in it })
        store.dispose()
    }

    @Test
    fun withSessionsWorkingWhenIdleIsTheDefaultAndForceTheSecond() = runComposeUiTest {
        var asked: UpdateMode? = null
        setContent {
            AgentsScreen("~nec", emptyList(), {}, { _, _ -> }, {},
                onUpdateHarness = { asked = it }, runningOnDevice = 2)
        }
        onNodeWithText("Update harness").performClick()
        onNodeWithText("2 sessions are working", substring = true).assertExists()
        onNodeWithText("When idle").performClick()
        assertEquals(UpdateMode.WhenIdle, asked)
        onNodeWithText("Update harness").performClick()
        onNodeWithText("Force").performClick()
        assertEquals(UpdateMode.Force, asked)
    }

    @Test
    fun updateAllGoesWhenIdleAndMovesOnFromAPendingHost() = runTest {
        val started = mutableListOf<Pair<String, UpdateMode>>()
        val statuses = mutableMapOf<Sid, MutableStateFlow<Pair<String, String>?>>()
        val updater = FleetUpdater(
            start = { ship, mode ->
                started += ship to mode
                Sid("~r", "0vu${started.size}").also { statuses[it] = MutableStateFlow(null) }
            },
            status = { statuses.getValue(it) },
        )
        fun m(ship: String, running: Int) = MachinePlan(ship, true, "aaa", "0.2.18", 10, running, updatable = true, shaDiffers = false)
        val job = launch { updater.run(FleetPlan(listOf(m("~bus", 2), m("~fus", 0)), "")) }
        runCurrent()
        assertEquals(listOf("~bus" to UpdateMode.WhenIdle), started)
        statuses.values.first().value = "running" to "fetching origin master"
        runCurrent()
        assertEquals(1, started.size)
        statuses.values.first().value = "running" to "update ready; waiting for 2 working sessions"
        runCurrent()
        assertEquals(StepState.Pending("update ready; waiting for 2 working sessions"), updater.steps.value.toMap()["~bus"])
        assertEquals(listOf("~bus" to UpdateMode.WhenIdle, "~fus" to UpdateMode.WhenIdle), started)
        statuses.values.last().value = "done" to ""
        runCurrent()
        job.join()
        assertEquals("1 updated, 1 pending, 0 failed, 0 skipped", fleetSummary(updater.steps.value))
    }

    private fun upd(status: String, opts: String) =
        SessionSummary(Sid("~zod", "0v9"), "~dux", "update-harness", "", status, 3, opts = opts)

    @Test
    fun aWhenIdleUpdateRowSaysPendingAndBlocksNothing() {
        assertEquals("update pending", sessionStatusLabel(upd("running", """{"whenIdle":true}""")))
        assertEquals("done", sessionStatusLabel(upd("done", """{"whenIdle":true}""")))
        assertEquals("running", sessionStatusLabel(upd("running", """{"force":false}""")))
        val coding = SessionSummary(Sid("~zod", "0v1"), "~dux", "claude-code", "/w", "running", 3)
        assertEquals("running", sessionStatusLabel(coding))
        // the harness never counts an update session as working; neither does the app
        assertEquals(1, workingOn("~dux", listOf(coding, upd("running", """{"whenIdle":true}""")), emptyMap(), emptyMap()))
        // nor a handoff: only agent sessions have turns, as the harness counts
        val handoff = SessionSummary(Sid("~zod", "0v8"), "~dux", "handoff-import", "/w", "running", 3)
        assertEquals(1, workingOn("~dux", listOf(coding, handoff), emptyMap(), emptyMap()))
    }

    @Test
    fun anUpdateMergedAndWaitingToRestartIsPendingToo() = runTest {
        val st = MutableStateFlow<Pair<String, String>?>(null)
        val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = { st })
        val job = launch { updater.run(FleetPlan(listOf(MachinePlan("~bus", true, "aaa", "0.2.18", 10, 0, updatable = true, shaDiffers = false)), "")) }
        runCurrent()
        st.value = "running" to "update merged; waiting for 1 working session to restart"
        runCurrent()
        job.join()
        assertEquals(StepState.Pending("update merged; waiting for 1 working session to restart"), updater.steps.value.toMap()["~bus"])
    }
}
