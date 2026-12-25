package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.ui.modelOptions
import io.nisfeb.reins.ui.modelWire
import io.nisfeb.reins.ui.projectOptions
import io.nisfeb.reins.ui.suggestAgent
import io.nisfeb.reins.ui.suggestDevice
import io.nisfeb.reins.ui.taskCwd
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TaskFormTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun m(ship: String, path: String) = MachineRank(ship, path, "master", false, 0, 0, emptyList())
    private val dispatch = Dispatch(
        projects = listOf(
            ProjectChoice("personal/reins", listOf(m("~tyr", "/home/a/reins"), m("~zod", "/srv/reins")), lastActivity = 100),
            ProjectChoice("personal/talon", listOf(m("~zod", "/srv/talon")), lastActivity = 300),
            ProjectChoice("work/api", listOf(m("~bus", "/w/api")), lastActivity = 200),
        ),
        accounts = listOf(AccountRank("work", 10, false, emptyList())),
        hermes = emptyList(),
    )

    @Test
    fun theWorkingDirectoryIsTheProjectsCheckoutOnTheMachine() {
        assertEquals("/srv/reins", taskCwd("personal/reins", "~zod", dispatch, ""))
        assertEquals("/home/a/reins", taskCwd("personal/reins", "~tyr", dispatch, ""))
        // a project dispatch does not know: the Advanced override, else /tmp as before
        assertEquals("/opt/x", taskCwd("scratch", "~zod", dispatch, "/opt/x"))
        assertEquals("/tmp", taskCwd("scratch", "~zod", dispatch, ""))
        // a machine without that checkout: the override too
        assertEquals("/tmp", taskCwd("work/api", "~zod", dispatch, " "))
    }

    @Test
    fun defaultsFollowTheDispatchSuggestion() {
        val devices = listOf("~zod", "~tyr")
        assertEquals("~tyr", suggestDevice("personal/reins", dispatch, devices))
        assertEquals(null, suggestDevice("work/api", dispatch, devices)) // ~bus is no device here
        assertEquals("claude-code", suggestAgent(listOf("echo", "claude-code")))
        assertEquals("echo", suggestAgent(listOf("echo")))
        assertEquals("", suggestAgent(emptyList()))
        assertEquals("", modelWire("default"))
        assertEquals("", modelWire(" "))
        assertEquals("opus", modelWire("opus"))
    }

    @Test
    fun filters() {
        // recency first, then fuzzy by the query
        assertEquals(listOf("personal/talon", "work/api", "personal/reins"), projectOptions(dispatch, emptyMap(), ""))
        assertEquals(listOf("personal/reins"), projectOptions(dispatch, emptyMap(), "rei"))
        assertEquals(listOf("personal/reins", "personal/talon"), projectOptions(dispatch, mapOf("personal/reins" to 999L), "pers"))
        assertEquals(
            listOf("default", "claude-fable-5-2", "claude-opus-5-6", "claude-sonnet-5-6", "claude-haiku-5-5",
                "claude-opus-5-5", "claude-fable-5-1", "claude-sonnet-5-5", "claude-opus-5", "claude-sonnet-5",
                "claude-fable-5", "claude-opus-4-8", "claude-haiku-4-5"),
            modelOptions(""))
        assertEquals(listOf("claude-sonnet-5-6", "claude-sonnet-5-5", "claude-sonnet-5"), modelOptions("son"))
        // a full model id typed in is offered as is
        assertEquals(listOf("claude-opus-4-1"), modelOptions("claude-opus-4-1"))
        // a partial claude- prefix still shows the matches, not just the literal
        assertEquals(listOf("claude-opus-5-6", "claude-opus-5-5", "claude-opus-5", "claude-opus-4-8"), modelOptions("claude-opus"))
    }

    @Test
    fun theFormAtPhoneWidth() = runDesktopComposeUiTest(width = 360, height = 1400) {
        var added: Triple<String, Assignee, String>? = null
        setContent {
            TasksScreen(
                tasks = emptyMap(), devices = listOf(Device("~tyr", true, "up")),
                inventoryByShip = mapOf("~tyr" to listOf(AgentDesc("echo", "cli", "Echo", ""), AgentDesc("claude-code", "cli", "Claude", ""))),
                taskHost = null, tasksError = null, ourPatp = "~zod",
                onAdd = { p, _, a, c -> added = Triple(p, a, c) },
                onMarkDone = {}, onCancel = {}, onDelete = {}, onSetTaskHost = {}, onSetTick = {}, onBack = {},
                dispatch = dispatch,
            )
        }
        onNodeWithText("New task").performClick()
        onNodeWithText("Working directory", substring = true).assertDoesNotExist()
        onNodeWithText("Project").performTextInput("rei")
        onNodeWithText("personal/reins").performClick()
        onNodeWithText("What should it do?").performTextInput("ship it")
        onNodeWithText("Add to queue").performClick()
        // machine, agent and cwd from the suggestion; model left at the default
        assertEquals(Triple("personal/reins", Assignee("~tyr", "claude-code", ""), "/home/a/reins"), added)
    }
}
