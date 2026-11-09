package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.daToUnix
import io.nisfeb.reins.reins.drSeconds
import io.nisfeb.reins.reins.nextRunAt
import io.nisfeb.reins.reins.nextTickAt
import io.nisfeb.reins.reins.parseTask
import io.nisfeb.reins.reins.parseTaskHost
import io.nisfeb.reins.reins.taskPromptNow
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.ui.taskTimes
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class TaskStatusTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun wireShapes() {
        assertEquals(TaskHost("~zod", "~m30", 1_767_225_600),
            parseTaskHost(Json.parseToJsonElement("""{"host":"~zod","tick":"~m30","nextTick":1767225600}""")))
        assertEquals(TaskHost("~zod", null, null), parseTaskHost(Json.parseToJsonElement("""{"host":"~zod","tick":null}""")))
        val t = parseTask(Json.parseToJsonElement("""{"id":"0v1","project":"p","item":"i",
            "assignee":{"device":"~zod","agent":"claude-code","model":"opus"},"cwd":"/w","status":"open",
            "created":"~2026.1.1","creator":"~zod","lastPrompted":"~2026.1.1..00.10.00","session":null,"lastRun":1767226200}"""))!!
        assertEquals(1_767_226_200L, t.lastRun)
        assertEquals("""{"action":"prompt-now","id":"0v1"}""", taskPromptNow("0v1").toString())
    }

    @Test
    fun hoonTimesBecomeSeconds() {
        assertEquals(1800L, drSeconds("~m30"))
        assertEquals(5400L, drSeconds("~h1.m30"))
        assertEquals(5L, drSeconds("~s5"))
        assertEquals(86_400L, drSeconds("~d1"))
        assertNull(drSeconds("thirty"))
        assertNull(drSeconds(null))
        assertEquals(1_767_225_600L, daToUnix("~2026.1.1"))
        assertEquals(1_767_226_200L, daToUnix("~2026.1.1..00.10.00"))
        assertEquals(1_767_226_200L, daToUnix("~2026.1.1..00.10.00..1a2b"))
        assertNull(daToUnix("yesterday"))
    }

    @Test
    fun theScheduleRollsForwardAndTasksWaitTheirTurn() {
        // the host's next tick, rolled past now by whole intervals
        assertEquals(1_000L, nextTickAt(1_000, 600, now = 900))
        assertEquals(1_600L, nextTickAt(1_000, 600, now = 1_200))
        assertNull(nextTickAt(null, 600, now = 900))
        // never run: the next tick; run 2m before it every 10m: the tick after
        assertEquals(1_000L, nextRunAt(lastRun = null, tickSecs = 600, nextTick = 1_000))
        assertEquals(1_600L, nextRunAt(lastRun = 880, tickSecs = 600, nextTick = 1_000))
        assertNull(nextRunAt(lastRun = 880, tickSecs = null, nextTick = 1_000))
    }

    @Test
    fun timesReadShort() {
        assertEquals("last run 12 min ago · next run in 18 min", taskTimes(now = 10_000, lastRun = 10_000 - 720, nextRun = 10_000 + 1_080, open = true))
        assertEquals("never run · next run in 5 min", taskTimes(now = 10_000, lastRun = null, nextRun = 10_300, open = true))
        assertEquals("last run 2 h ago · not scheduled", taskTimes(now = 10_000, lastRun = 10_000 - 7_200, nextRun = null, open = true))
        assertEquals("last run yesterday", taskTimes(now = 100_000, lastRun = 100_000 - 86_400, nextRun = null, open = false))
        assertEquals("never run · due now", taskTimes(now = 10_000, lastRun = null, nextRun = 9_990, open = true))
        // the device's clock a little behind the ship's: a run "in the future" just happened
        assertEquals("last run just now", taskTimes(now = 10_000, lastRun = 10_020, nextRun = null, open = false))
        // nothing to show as clock times: no tooltip; never run says so once
        assertNull(io.nisfeb.reins.ui.taskClockTimes(null, null, open = true))
        assertEquals("next run ${io.nisfeb.reins.ui.clockTime(10_300)}", io.nisfeb.reins.ui.taskClockTimes(null, 10_300, open = true))
    }

    private val sid = Sid("~zod", "0v2")
    private fun task(status: String = "open") = Task("0v1", "reins", "ship the screen",
        Assignee("~tyr", "claude-code", "opus"), "/tmp", status, "~2026.6.29", "~zod", null, sid)

    @Test
    fun aRowShowsItsSessionAndOpensIt() = runComposeUiTest {
        var opened: Sid? = null
        var ran: String? = null
        setContent {
            TasksScreen(
                tasks = mapOf("0v1" to task()), devices = emptyList(), inventoryByShip = emptyMap(),
                taskHost = TaskHost("~zod", "~m30", null), tasksError = null, ourPatp = "~zod",
                onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {},
                onSetTaskHost = {}, onSetTick = {}, onBack = {},
                sessions = mapOf(sid to SessionSummary(sid, "~tyr", "claude-code", "/tmp", "running", 4)),
                onOpenSession = { s, _ -> opened = s },
                onRunNow = { ran = it },
            )
        }
        onNodeWithText("never run", substring = true).assertIsDisplayed()
        // running with no turn known: it works, so its session is the card's action
        onNodeWithText("Open session").performClick()
        assertEquals(sid, opened)
        onAllNodesWithContentDescription("Task actions")[0].performClick()
        onNodeWithText("Run now").performClick()
        assertEquals("0v1", ran)
    }

    @Test
    fun aFinishedTaskCannotRunNow() = runComposeUiTest {
        setContent {
            TasksScreen(
                tasks = mapOf("0v1" to task("done")), devices = emptyList(), inventoryByShip = emptyMap(),
                taskHost = null, tasksError = null, ourPatp = "~zod",
                onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {},
                onSetTaskHost = {}, onSetTick = {}, onBack = {},
            )
        }
        // Done offers Delete; its menu holds only the way to its session
        onNodeWithText("Delete").assertIsDisplayed()
        onNodeWithContentDescription("Task actions").performClick()
        onNodeWithText("Open session").assertIsDisplayed()
        onNodeWithText("Run now").assertDoesNotExist()
        onNodeWithText("Mark done").assertDoesNotExist()
    }
}
