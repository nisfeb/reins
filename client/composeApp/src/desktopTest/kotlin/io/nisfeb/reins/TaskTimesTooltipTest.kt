package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.longClick
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.ui.clockTime
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/** The run times read relative; their clock times come up on hover (desktop) or a long press (touch). */
@OptIn(ExperimentalTestApi::class)
class TaskTimesTooltipTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    // a fixed clock, so the relative time never crosses a boundary mid-test
    private val now = 1_790_000_000L
    private val ran = now - 2 * 3_600
    private val task = Task("0v1", "reins", "ship the screen", Assignee("~tyr", "claude-code", ""), "/tmp", "done",
        "~2026.6.29", "~zod", null, null, lastRun = ran)

    private fun show(test: androidx.compose.ui.test.ComposeUiTest) = test.setContent {
        TasksScreen(
            tasks = mapOf("0v1" to task), devices = emptyList(), inventoryByShip = emptyMap(),
            taskHost = null, tasksError = null, ourPatp = "~zod",
            onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {},
            onSetTaskHost = {}, onSetTick = {}, onBack = {}, clock = { now },
        )
    }

    @Test
    fun hoverShowsTheClockTime() = runComposeUiTest {
        show(this)
        onNode(hasScrollAction()).performScrollToNode(hasText("last run 2 h ago"))
        onNodeWithText("last run ${clockTime(ran)}").assertDoesNotExist()
        onNodeWithText("last run 2 h ago").performMouseInput { moveTo(center) }
        waitForIdle()
        onNodeWithText("last run ${clockTime(ran)}").assertExists()
    }

    @Test
    fun aLongPressShowsTheClockTime() = runComposeUiTest {
        show(this)
        onNode(hasScrollAction()).performScrollToNode(hasText("last run 2 h ago"))
        onNodeWithText("last run 2 h ago").performTouchInput { longClick() }
        waitForIdle()
        onNodeWithText("last run ${clockTime(ran)}").assertExists()
    }
}
