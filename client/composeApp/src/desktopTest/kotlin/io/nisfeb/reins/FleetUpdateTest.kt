package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.DeviceInfo
import io.nisfeb.reins.reins.FleetUpdater
import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StepState
import io.nisfeb.reins.reins.UpdateMode
import io.nisfeb.reins.reins.canUpdateHarness
import io.nisfeb.reins.reins.fleetPlan
import io.nisfeb.reins.reins.fleetSummary
import io.nisfeb.reins.reins.restartTarget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FleetUpdateTest {
    private fun hv(sha: String) = HarnessVersion("0.2.8", sha, 9)
    private val info = DeviceInfo(
        devices = listOf(
            Device("~fus", online = true, harness = "up", protocol = 9, harnessVersion = hv("aaa111")),
            Device("~dux", online = true, harness = "up", protocol = 9, harnessVersion = hv("aaa111")),
            Device("~bus", online = true, harness = "up", protocol = 8, harnessVersion = hv("bbb222")),
            Device("~old", online = true, harness = "up", protocol = 9, harnessVersion = null),
            // a watcher's probe reports a version but runs no harness: never in the plan
            Device("~wat", online = true, harness = "up", protocol = 9, harnessVersion = hv("watcher"), role = "watcher"),
            Device("~off", online = false, harness = "down", protocol = 9, harnessVersion = hv("aaa111")),
        ),
        protocol = 9, selfHarness = hv("aaa111"),
    )
    private fun running(ship: String, n: Int) = (1..n).map {
        SessionSummary(Sid("~ricsul", "0v$ship$it"), ship, "claude-code", "/w", "running", 3)
    }
    private val summaries = running("~dux", 2) + running("~bus", 1)

    @Test
    fun thePlanSaysWhatWillChange() {
        val plan = fleetPlan("~ricsul", info, summaries, emptyMap())
        // the hosts, by name; our own ship is not touched (its desk deploys stay manual)
        assertEquals(listOf("~bus", "~dux", "~fus", "~off", "~old"), plan.machines.map { it.ship })
        val bus = plan.machines.first { it.ship == "~bus" }
        assertEquals("bbb222", bus.sha)
        assertEquals(9L, plan.machines.first { it.ship == "~fus" }.protocol)
        assertEquals(1, bus.running)
        assertTrue(bus.shaDiffers, "the odd one out among the fleet's checkouts")
        assertEquals(false, plan.machines.first { it.ship == "~fus" }.shaDiffers)
        assertEquals(2, plan.machines.first { it.ship == "~dux" }.running)
        assertEquals("ship desk: deploy from foundation", plan.shipNote)
        assertEquals(false, canUpdateHarness("~wat", "~ricsul", info), "the desk refuses update-harness on a watcher")
        assertEquals(true, canUpdateHarness("~fus", "~ricsul", info))
    }

    @Test
    fun updatesGoInOrderWhenIdleAndEndNothing() = runTest {
        val plan = fleetPlan("~ricsul", info, summaries, emptyMap())
        val started = mutableListOf<Pair<String, UpdateMode>>()
        val statuses = mutableMapOf<Sid, MutableStateFlow<Pair<String, String>?>>()
        val updater = FleetUpdater(
            start = { ship, mode ->
                started += ship to mode
                Sid("~ricsul", "0vu${started.size}").also { statuses[it] = MutableStateFlow(null) }
            },
            status = { sid -> statuses.getValue(sid) },
        )
        val job = launch { updater.run(plan) }
        runCurrent()
        assertEquals(listOf("~bus" to UpdateMode.WhenIdle), started)
        assertTrue(updater.steps.value.first { it.first == "~bus" }.second is StepState.Updating)
        statuses.values.first().value = "done" to ""
        runCurrent()
        assertEquals(listOf("~bus", "~dux"), started.map { it.first })
        statuses.values.last().value = "running" to "update ready; waiting for 2 working sessions"
        runCurrent()
        statuses.values.last().value = "failed" to "fast-forward refused"
        runCurrent()
        job.join()
        assertTrue(started.all { it.second == UpdateMode.WhenIdle })
        val steps = updater.steps.value.toMap()
        assertEquals(StepState.Done, steps["~bus"])
        assertEquals(StepState.Pending("update ready; waiting for 2 working sessions"), steps["~dux"])
        assertEquals(StepState.Failed("fast-forward refused"), steps["~fus"])
        assertEquals(StepState.Skipped("offline"), steps["~off"])
        assertEquals(StepState.Skipped("harness too old to update itself"), steps["~old"])
        assertEquals("1 updated, 1 pending, 1 failed, 2 skipped", fleetSummary(updater.steps.value))
    }

    private fun one(ship: String, running: Int = 0) = io.nisfeb.reins.reins.FleetPlan(listOf(
        io.nisfeb.reins.reins.MachinePlan(ship, true, "aaa", "0.2.8", 9, running, updatable = true, shaDiffers = false)), "")

    @Test
    fun aHostThatNeverFinishesTimesOut() = runTest {
        val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = { MutableStateFlow(null) }, timeoutMs = 300_000)
        updater.run(one("~fus"))
        assertEquals(StepState.Failed("timed out"), updater.steps.value.single().second)
    }

    @Test
    fun unreachableAndAFailedPokeFinishTheStep() = runTest {
        for ((st, why) in listOf("unreachable" to "unreachable", "failed" to "harness update rejected by the host")) {
            val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = { MutableStateFlow(st to (if (st == "failed") why else "")) })
            updater.run(one("~fus"))
            assertEquals(StepState.Failed(why), updater.steps.value.single().second)
        }
    }

    @Test
    fun oneRunAtATime() = runTest {
        val gate = MutableStateFlow<Pair<String, String>?>(null)
        val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = { gate })
        assertTrue(updater.begin(this, one("~fus")))
        assertTrue(updater.running.value)
        // a second start while the first runs is refused
        assertEquals(false, updater.begin(this, one("~fus")))
        gate.value = "done" to ""
        advanceUntilIdle()
        assertEquals(false, updater.running.value)
    }

    private fun finished(detail: String) = { _: Sid -> MutableStateFlow<Pair<String, String>?>("done" to detail) }

    @Test
    fun alreadyUpToDateIsNotUpdated() = runTest {
        val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = finished("already up to date at aaa"))
        updater.run(one("~fus"))
        assertEquals(StepState.UpToDate, updater.steps.value.single().second)
        assertEquals("0 updated, 1 already current, 0 failed, 0 skipped", fleetSummary(updater.steps.value))
    }

    @Test
    fun aRestartCountsOnlyOnceTheHostIsBackOnTheNewCommit() = runTest {
        assertEquals("ccc3333", restartTarget("updated aaa1111 → ccc3333; restarting"))
        assertEquals("ccc3333", restartTarget("restarting onto ccc3333 (was running aaa1111)"))
        assertEquals(null, restartTarget("already up to date at ccc3333"))
        var reports = listOf("aaa", "aaa", "ccc3333")
        val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = finished("restarting onto ccc3333 (was running aaa)"),
            harnessSha = { reports.first().also { reports = reports.drop(1).ifEmpty { reports } } }, pollMs = 10)
        updater.run(one("~fus"))
        assertEquals(StepState.Done, updater.steps.value.single().second)
    }

    @Test
    fun aRestartThatNeverLandsSaysSo() = runTest {
        val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = finished("updated aaa → ccc3333; restarting"),
            harnessSha = { "aaa" }, restartTimeoutMs = 1_000, pollMs = 10)
        updater.run(one("~fus"))
        assertEquals(StepState.Failed("restart not confirmed: still running aaa, not ccc3333"), updater.steps.value.single().second)
    }
}
