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
        advanceUntilIdle()
        // ~bus has a running session: asked, the user ends it, so forced
        assertEquals(listOf("~bus" to 1), asked.take(1))
        assertEquals(listOf("~bus" to true), started)
        assertTrue(updater.steps.value.first { it.first == "~bus" }.second is StepState.Updating)
        statuses.values.first().value = "done" to ""
        advanceUntilIdle()
        // ~dux: asked, declined, skipped; ~fus idle: unforced
        assertEquals(listOf("~bus" to 1, "~dux" to 2), asked)
        assertEquals(listOf("~bus" to true, "~fus" to false), started)
        statuses.values.last().value = "failed" to "fast-forward refused"
        advanceUntilIdle()
        job.join()
        val steps = updater.steps.value.toMap()
        assertEquals(StepState.Done, steps["~bus"])
        assertEquals(StepState.Skipped("2 sessions running; left alone"), steps["~dux"])
        assertEquals(StepState.Failed("fast-forward refused"), steps["~fus"])
        assertEquals(StepState.Skipped("offline"), steps["~off"])
        assertEquals(StepState.Skipped("harness too old to update itself"), steps["~old"])
        assertEquals("1 updated, 1 failed, 3 skipped", fleetSummary(updater.steps.value))
    }
}
