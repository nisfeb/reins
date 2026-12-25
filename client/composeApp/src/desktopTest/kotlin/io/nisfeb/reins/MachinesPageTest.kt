package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.FleetPlan
import io.nisfeb.reins.reins.Health
import io.nisfeb.reins.reins.MachineAction
import io.nisfeb.reins.reins.MachinePlan
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StepState
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.FleetUi
import io.nisfeb.reins.ui.behindLine
import io.nisfeb.reins.ui.stepLine
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The Machines page: the one update card, and what each machine's card says and offers. */
@OptIn(ExperimentalTestApi::class)
class MachinesPageTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun m(ship: String, behind: String? = null, version: String = "0.2.9") =
        MachinePlan(ship, true, "aaa111", version, 9, running = 0, updatable = true, shaDiffers = false, behind = behind)
    private val old = "Behind release: running 0.2.8, newest 0.2.9"
    private val plan = FleetPlan(listOf(m("~bus"), m("~fus", old, "0.2.8")), "")
    private val devices = listOf(Device("~bus", true, "up"), Device("~fus", true, "up"))

    private fun ComposeUiTest.settle() = mainClock.advanceTimeBy(500)

    @Test
    fun theUpdateCardSaysWhoIsBehindThenHowTheRunGoes() = runComposeUiTest {
        mainClock.autoAdvance = false   // DevicesScreen polls forever
        var started = 0
        var steps by mutableStateOf(emptyList<Pair<String, StepState>>())
        var running by mutableStateOf(false)
        setContent { DevicesScreen("~zod", devices, null, {}, {}, fleet = FleetUi(plan, steps, running) { started++ }) }
        onNodeWithText("1 of 2 machines still runs 0.2.8.").assertExists()
        onNodeWithText("Update when quiet").performClick()
        assertEquals(1, started)
        // each machine's own card says where it is; no second start meanwhile
        steps = listOf("~bus" to StepState.Pending("update ready; waiting for 1 working session"), "~fus" to StepState.Updating(Sid("~r", "0v1")))
        running = true
        settle()
        onNodeWithText("Updates when its sessions are quiet: waiting for 1 working session").assertExists()
        onNodeWithText("Updating…").assertExists()
        onNodeWithText("Update when quiet").assertDoesNotExist()
        onNodeWithText("Update again").assertDoesNotExist()
        steps = listOf("~bus" to StepState.Pending("update ready; waiting for 1 working session"), "~fus" to StepState.Failed("no fast-forward"))
        running = false
        settle()
        onNodeWithText("0 updated, 1 pending, 1 failed, 0 skipped").assertExists()
        onNodeWithText("Update failed: no fast-forward").assertExists()
        onNodeWithText("Update again").performClick()
        assertEquals(2, started)
    }

    @Test
    fun nothingToUpdateShowsNoCard() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent { DevicesScreen("~zod", devices, null, {}, {}, fleet = FleetUi(FleetPlan(listOf(m("~bus")), ""), emptyList(), false) {}) }
        onNodeWithTag("updateCard").assertDoesNotExist()
    }

    @Test
    fun theLinesReadPlainly() {
        assertNull(behindLine(FleetPlan(listOf(m("~bus")), "")))
        assertEquals("2 of 2 machines still run older versions.", behindLine(FleetPlan(listOf(m("~bus", old, "0.2.7"), m("~fus", old, "0.2.8")), "")))
        // up to date by its own origin, yet behind the release: that is a problem, and says what to do
        assertEquals(true, stepLine(StepState.UpToDate, behind = true).second)
        assertEquals("Already up to date" to false, stepLine(StepState.UpToDate, behind = false))
    }

    @Test
    fun aMachineSaysWhatIsWrongAndItsMenuActs() = runComposeUiTest {
        mainClock.autoAdvance = false
        val now = System.currentTimeMillis() / 1000
        val full = Health(2_048, 40, 8_000, 16_000, 900, 5_000, "active", now)
        val did = mutableListOf<String>()
        setContent {
            DevicesScreen("~zod", listOf(Device("~fus", true, "up", health = full, state = MachineState.Paused)), null, {}, { did += "settings $it" },
                sessionsOn = { if (it == "~fus") 3 else 0 }, onMachineAction = { ship, a -> did += "${a.tag} $ship" })
        }
        onNodeWithContentDescription("health red").assertExists()
        onNodeWithText("Disk is nearly full").assertExists()
        onNodeWithText("2.0G free").assertExists()
        onNodeWithText("3 sessions").assertExists()
        onNodeWithTag("state:~fus", useUnmergedTree = true).assertExists()
        fun menu() { onNodeWithContentDescription("More for ~fus").performClick(); settle() }
        menu(); onNodeWithTag("harnessSettings:~fus").performClick(); settle()
        menu(); onNodeWithTag("${MachineAction.Resume.tag}:~fus").performClick(); settle()
        // draining asks first
        menu(); onNodeWithTag("${MachineAction.Drain.tag}:~fus").performClick(); settle()
        assertEquals(listOf("settings ~fus", "resume ~fus"), did)
        onNodeWithTag("confirm:drain").performClick(); settle()
        assertEquals("drain ~fus", did.last())
    }
}
