package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.FleetPlan
import io.nisfeb.reins.reins.MachinePlan
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StepState
import io.nisfeb.reins.ui.FleetUpdateScreen
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class FleetUpdateScreenTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val plan = FleetPlan(listOf(
        MachinePlan("~bus", true, "bbb222", "0.2.8", 9, running = 1, updatable = true, shaDiffers = true),
        MachinePlan("~fus", true, "aaa111", "0.2.8", 9, running = 0, updatable = true, shaDiffers = false),
    ), "ship desk: deploy from foundation")

    @Test
    fun thePlanThenProgress() = runComposeUiTest {
        var started = 0
        var steps by androidx.compose.runtime.mutableStateOf(emptyList<Pair<String, StepState>>())
        setContent {
            FleetUpdateScreen(plan, steps, onStart = { started++ }, onBack = {})
        }
        onNodeWithText("~bus", substring = true).assertExists()
        onNodeWithText("bbb222", substring = true).assertExists()
        onNodeWithText("1 session running", substring = true).assertExists()
        onNodeWithText("ship desk: deploy from foundation").assertExists()
        onNodeWithText("Update all").performClick()
        assertEquals(1, started)
        steps = listOf("~bus" to StepState.Pending("update ready; waiting for 1 working session"),
            "~fus" to StepState.Updating(Sid("~r", "0v1")))
        waitForIdle()
        onNodeWithText("update pending: waiting for 1 working session").assertExists()
        onNodeWithText("updating…", substring = true).assertExists()
        steps = listOf("~bus" to StepState.Pending("update ready; waiting for 1 working session"),
            "~fus" to StepState.Failed("no fast-forward"))
        waitForIdle()
        onNodeWithText("0 updated, 1 pending, 1 failed, 0 skipped").assertExists()
    }

    @Test
    fun aMachineWhoseOriginLacksTheReleaseSaysSo() = runComposeUiTest {
        val behind = FleetPlan(listOf(plan.machines[1].copy(behind = "Behind release: running 0.2.8, newest 0.2.9")), "")
        setContent { FleetUpdateScreen(behind, listOf("~fus" to StepState.UpToDate), onStart = {}, onBack = {}) }
        onNodeWithText("Behind release: running 0.2.8, newest 0.2.9").assertExists()
        onNodeWithText("behind the release: push", substring = true).assertExists()
        onNodeWithText("already up to date").assertDoesNotExist()
    }

    @Test
    fun anEndedRunCanBeRunAgain() = runComposeUiTest {
        var started = 0
        var running by androidx.compose.runtime.mutableStateOf(false)
        val steps = listOf("~bus" to StepState.Failed("npm missing"), "~fus" to StepState.Done)
        setContent { FleetUpdateScreen(plan, steps, onStart = { started++ }, onBack = {}, running = running) }
        onNodeWithText("failed: npm missing").assertExists()
        // ended: the summary, and another go without restarting the app
        onNodeWithText("Update again").performClick()
        assertEquals(1, started)
        running = true
        waitForIdle()
        onNodeWithText("Update again").assertIsNotEnabled()
    }
}

