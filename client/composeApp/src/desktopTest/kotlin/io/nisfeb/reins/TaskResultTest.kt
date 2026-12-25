package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskResult
import io.nisfeb.reins.reins.TaskUpdate
import io.nisfeb.reins.reins.parseTask
import io.nisfeb.reins.reins.parseTaskUpdate
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.ui.taskResultText
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A task's result: how its session last ended, from the task host (v0.2.18). */
@OptIn(ExperimentalTestApi::class)
class TaskResultTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val sid = Sid("~zod", "0v2")
    private val resultJson = """{"status":"done","text":"Shipped it.","at":1800000000,
        "session":{"controller":"~zod","key":"0v2"}}"""
    private fun taskJson(result: String?) = """{"id":"0v1","project":"p","item":"i",
        "assignee":{"device":"~tyr","agent":"claude-code","model":"opus"},"cwd":"/w","status":"done",
        "created":"~2026.1.1","creator":"~zod","lastPrompted":null,"session":null""" +
        (result?.let { ""","result":$it}""" } ?: "}")

    @Test
    fun theWireCarriesIt() {
        val r = TaskResult("done", "Shipped it.", 1_800_000_000, sid)
        assertEquals(r, parseTask(Json.parseToJsonElement(taskJson(resultJson)))!!.result)
        // an older desk sends none, or null
        assertNull(parseTask(Json.parseToJsonElement(taskJson(null)))!!.result)
        assertNull(parseTask(Json.parseToJsonElement(taskJson("null")))!!.result)
        assertEquals(TaskUpdate.Result("0v1", r),
            parseTaskUpdate(Json.parseToJsonElement("""{"type":"result","id":"0v1","result":$resultJson}""")))
        assertNull(parseTaskUpdate(Json.parseToJsonElement("""{"type":"result","id":"0v1","result":{"status":"done"}}""")))
    }

    @Test
    fun itsTextIsPlainWithoutTheTokenAndClipped() {
        assertEquals("Fixed the bug.\nAll tests pass.",
            taskResultText("**Fixed** the bug.\n\nAll tests pass.\n%%reins-task-done%%"))
        assertEquals("1\n2\n3\n4…", taskResultText("1\n2\n3\n4\n5\n6"))
        assertEquals("", taskResultText("%%reins-task-done%%"))
        // each task's own token goes too
        assertEquals("Done.", taskResultText("Done.\n%%reins-task-done-0a1b2c3d4e5f%%"))
    }

    private fun task(result: TaskResult?) = Task("0v1", "reins", "ship the screen",
        Assignee("~tyr", "claude-code", "opus"), "/tmp", "done", "~2026.6.29", "~zod", null, null,
        result = result)

    @Test
    fun theCardShowsItAndOpensItsSession() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1400, height = 900) {
        var opened: Pair<Sid, String>? = null
        setContent {
            TasksScreen(
                tasks = mapOf("0v1" to task(TaskResult("failed", "Could not reach the API.", 1_800_000_000, sid))),
                devices = emptyList(), inventoryByShip = emptyMap(),
                taskHost = null, tasksError = null, ourPatp = "~zod",
                onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {},
                onSetTaskHost = {}, onSetTick = {}, onBack = {},
                onOpenSession = { s, h -> opened = s to h },
            )
        }
        onNodeWithContentDescription("Show Done: 1").performClick()
        onNodeWithTag("task:0v1").performClick()
        onNodeWithText("Could not reach the API.").assertIsDisplayed()
        // a finished task keeps its result's session
        onNodeWithText("Open session").performClick()
        assertEquals(sid to "~tyr", opened)
    }

    @Test
    fun aCardWithoutOneShowsNone() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1400, height = 900) {
        setContent {
            TasksScreen(
                tasks = mapOf("0v1" to task(null)), devices = emptyList(), inventoryByShip = emptyMap(),
                taskHost = null, tasksError = null, ourPatp = "~zod",
                onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {},
                onSetTaskHost = {}, onSetTick = {}, onBack = {},
            )
        }
        onNodeWithContentDescription("Show Done: 1").performClick()
        onNodeWithTag("task:0v1").performClick()
        onNodeWithText("Never").assertIsDisplayed()
        onNodeWithText("Open session").assertDoesNotExist()
    }
}
