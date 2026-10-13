package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
    fun thePlanThenTheGateThenProgress() = runComposeUiTest {
        var started = 0
        val answers = mutableListOf<Boolean>()
        var steps by androidx.compose.runtime.mutableStateOf(emptyList<Pair<String, StepState>>())
        setContent {
            FleetUpdateScreen(plan, steps, onStart = { started++ }, onConfirm = { answers += it }, onBack = {})
        }
        onNodeWithText("~bus", substring = true).assertExists()
        onNodeWithText("bbb222", substring = true).assertExists()
        onNodeWithText("1 session running", substring = true).assertExists()
        onNodeWithText("ship desk: deploy from foundation").assertExists()
        onNodeWithText("Update all").performClick()
        assertEquals(1, started)
        steps = listOf("~bus" to StepState.Confirm(1), "~fus" to StepState.Waiting)
        waitForIdle()
        onNodeWithText("End 1 session on ~bus?").assertExists()
        onNodeWithText("End and update").performClick()
        assertEquals(listOf(true), answers)
        steps = listOf("~bus" to StepState.Done, "~fus" to StepState.Updating(Sid("~r", "0v1")))
        waitForIdle()
        onNodeWithText("updated", substring = true).assertExists()
        onNodeWithText("updating…", substring = true).assertExists()
        steps = listOf("~bus" to StepState.Done, "~fus" to StepState.Failed("no fast-forward"))
        waitForIdle()
        onNodeWithText("1 updated, 1 failed, 0 skipped").assertExists()
    }
}
