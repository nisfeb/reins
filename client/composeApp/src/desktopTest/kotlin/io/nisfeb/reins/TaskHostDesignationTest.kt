package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.parseTaskHost
import io.nisfeb.reins.ui.TasksScreen
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TaskHostDesignationTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun problemsAndUnmovedTasksParse() {
        val h = parseTaskHost(Json.parseToJsonElement("""{"host":"~dux","tick":"~m30","nextTick":null,"designatedBy":null,
            "problems":["~dux refused to be the task host (an older desk?): no mark"],
            "unmoved":[{"id":"0v1","item":"ship it","to":"~dux","why":"the new host refused to host"},
                       {"id":"0v2","item":"wait","to":"~dux","why":null}]}"""))
        assertEquals(listOf("~dux refused to be the task host (an older desk?): no mark"), h.problems)
        assertEquals(listOf("ship it → ~dux: the new host refused to host", "wait → ~dux: moving"), h.unmoved)
        // an older ship says nothing of either
        assertEquals(TaskHost("~dux", "~m30"), parseTaskHost(Json.parseToJsonElement("""{"host":"~dux","tick":"~m30"}""")))
    }

    @Test
    fun theTasksScreenShowsThem() = runComposeUiTest {
        setContent {
            TasksScreen(
                tasks = emptyMap(), devices = emptyList(), inventoryByShip = emptyMap(),
                taskHost = TaskHost("~dux", "~m30", problems = listOf("~dux refused to be the task host"),
                    unmoved = listOf("ship it → ~dux: the new host refused to host")),
                tasksError = null, ourPatp = "~zod",
                onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {},
                onSetTaskHost = {}, onSetTick = {}, onBack = {},
            )
        }
        onNodeWithText("~dux refused to be the task host", substring = true).assertIsDisplayed()
        onNodeWithText("Not moved: ship it → ~dux: the new host refused to host", substring = true).assertIsDisplayed()
    }
}
