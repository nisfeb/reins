package io.nisfeb.reins

import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.DeviceInfo
import io.nisfeb.reins.reins.FleetUpdater
import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StepState
import io.nisfeb.reins.reins.fleetPlan
import io.nisfeb.reins.reins.fleetSummary
import kotlinx.coroutines.CompletableDeferred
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
    }

    @Test
    fun updatesGoInOrderAndSessionsAreEndedOnlyWhenTheUserSaysSo() = runTest {
        val plan = fleetPlan("~ricsul", info, summaries, emptyMap())
        val started = mutableListOf<Pair<String, Boolean>>()
        val statuses = mutableMapOf<Sid, MutableStateFlow<Pair<String, String>?>>()
        val asked = mutableListOf<Pair<String, Int>>()
        val updater = FleetUpdater(
            start = { ship, force ->
                started += ship to force
                Sid("~ricsul", "0vu${started.size}").also { statuses[it] = MutableStateFlow(null) }
            },
            status = { sid -> statuses.getValue(sid) },
        )
        val answers = mapOf("~bus" to true, "~dux" to false)
        val job = launch {
            updater.run(plan) { m -> asked += m.ship to m.running; answers.getValue(m.ship) }
        }
        runCurrent()
        // ~bus has a running session: asked, the user ends it, so forced
        assertEquals(listOf("~bus" to 1), asked.take(1))
        assertEquals(listOf("~bus" to true), started)
        assertTrue(updater.steps.value.first { it.first == "~bus" }.second is StepState.Updating)
        statuses.values.first().value = "done" to ""
        runCurrent()
        // ~dux: asked, declined, skipped; ~fus idle: unforced
        assertEquals(listOf("~bus" to 1, "~dux" to 2), asked)
        assertEquals(listOf("~bus" to true, "~fus" to false), started)
        statuses.values.last().value = "failed" to "fast-forward refused"
        runCurrent()
        job.join()
        val steps = updater.steps.value.toMap()
        assertEquals(StepState.Done, steps["~bus"])
        assertEquals(StepState.Skipped("2 sessions running; left alone"), steps["~dux"])
        assertEquals(StepState.Failed("fast-forward refused"), steps["~fus"])
        assertEquals(StepState.Skipped("offline"), steps["~off"])
        assertEquals(StepState.Skipped("harness too old to update itself"), steps["~old"])
        assertEquals("1 updated, 1 failed, 3 skipped", fleetSummary(updater.steps.value))
    }

    private fun one(ship: String, running: Int = 0) = io.nisfeb.reins.reins.FleetPlan(listOf(
        io.nisfeb.reins.reins.MachinePlan(ship, true, "aaa", "0.2.8", 9, running, updatable = true, shaDiffers = false)), "")

    @Test
    fun aHostThatNeverFinishesTimesOut() = runTest {
        val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = { MutableStateFlow(null) }, timeoutMs = 300_000)
        updater.run(one("~fus")) { true }
        assertEquals(StepState.Failed("timed out"), updater.steps.value.single().second)
    }

    @Test
    fun unreachableAndAFailedPokeFinishTheStep() = runTest {
        for ((st, why) in listOf("unreachable" to "unreachable", "failed" to "harness update rejected by the host")) {
            val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = { MutableStateFlow(st to (if (st == "failed") why else "")) })
            updater.run(one("~fus")) { true }
            assertEquals(StepState.Failed(why), updater.steps.value.single().second)
        }
    }

    @Test
    fun oneRunAtATime() = runTest {
        val gate = MutableStateFlow<Pair<String, String>?>(null)
        val updater = FleetUpdater(start = { _, _ -> Sid("~r", "0v1") }, status = { gate })
        assertTrue(updater.begin(this, one("~fus")) { true })
        assertTrue(updater.running.value)
        // a second start while the first runs is refused
        assertEquals(false, updater.begin(this, one("~fus")) { true })
        gate.value = "done" to ""
        advanceUntilIdle()
        assertEquals(false, updater.running.value)
    }

    @Test
    fun theRunningCountIsReadAgainJustBeforeEachUpdate() = runTest {
        val started = mutableListOf<Pair<String, Boolean>>()
        val updater = FleetUpdater(
            start = { s, f -> started += s to f; Sid("~r", "0v1") },
            status = { MutableStateFlow("done" to "") },
            runningNow = { 0 }, // the session the plan saw has since ended
        )
        var asked = 0
        updater.run(one("~fus", running = 1)) { asked++; true }
        assertEquals(0, asked)
        assertEquals(listOf("~fus" to false), started)
    }
}
