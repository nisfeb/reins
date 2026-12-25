package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.HermesSpend
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.SessionsList
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.ui.hermesPrompt
import io.nisfeb.reins.ui.otherAgents
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * UI smoke tests for the two data-driven screens. Both [DevicesScreen] and
 * [SessionScreen] take plain data + callbacks (no live store), so we feed them
 * constructed [Device]/[SessionUiState] values directly — no network ever runs.
 *
 * Hard wall-clock backstop on every test: a wedged compose test would otherwise
 * hang the gradle worker (a prior un-timed network test hung the machine 36m).
 */
@OptIn(ExperimentalTestApi::class)
class UiSmokeTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun devicesScreenRendersDeviceRow() = runComposeUiTest {
        // DevicesScreen's poll LaunchedEffect loops forever (onRefresh every
        // 10s). With the test clock auto-advancing, waitForIdle inside
        // setContent would never see the scene go idle. Stop auto-advance so
        // the coroutine parks at its first delay and the scene settles.
        mainClock.autoAdvance = false
        val device = Device(ship = "~tyr", online = true, harness = "up")
        setContent {
            DevicesScreen(
                ourPatp = "~zod",
                devices = listOf(device),
                localAgents = null,
                onRefresh = {},
                onHarnessSettings = {},
            )
        }
        // Desktop: the machines panel is the whole screen, no tab to click.
        // The device's name and how it is are both shown.
        onNodeWithText("~tyr").assertIsDisplayed()
        onNodeWithText("Running, no health report yet").assertIsDisplayed()
    }

    // The Sessions list is phone-only inside DevicesScreen (the desktop workspace
    // shows it in its own side pane), so on desktop we render SessionsList directly.
    @Test
    fun homeListsSessionsLiveFirstAndOpensOne() = runComposeUiTest {
        mainClock.autoAdvance = false
        var opened: String? = null
        val rows = listOf(
            SessionSummary(Sid("~zod", "0v1.aaaaa"), "~tyr", "claude-code", "/w", "done", 5,
                title = "old work", project = "p/old", active = 100),
            SessionSummary(Sid("~zod", "0v2.bbbbb"), "~bus", "claude-code", "/w", "running", 2,
                title = "fix the build", project = "personal/reins", account = "work", mode = "plan", active = 50),
        )
        setContent {
            SessionsList(rows, onOpen = { opened = it.sid.key })
        }
        onNodeWithText("fix the build").assertIsDisplayed()
        // what ended is folded away until asked for, or searched for
        onNodeWithText("old work").assertDoesNotExist()
        onAllNodesWithText("Idle", ignoreCase = true).onFirst().assertIsDisplayed()
        onNodeWithText("Finished", ignoreCase = true).assertIsDisplayed()
        onNode(hasSetTextAction()).performTextInput("old")
        mainClock.advanceTimeBy(100)
        onNodeWithText("fix the build").assertDoesNotExist()
        onNodeWithText("old work").performClick()
        assertEquals("0v1.aaaaa", opened)
    }

    private fun seededTask(id: String, status: String = "open"): Task =
        Task(
            id = id, project = "reins", item = "ship the screen",
            assignee = Assignee("~tyr", "echo", "opus"), cwd = "/tmp",
            status = status, created = "~2026.6.29", creator = "~zod",
            lastPrompted = null, session = null,
        )

    @Test
    fun tasksScreenRendersSeededTask() = runComposeUiTest {
        setContent {
            TasksScreen(
                tasks = mapOf("0v1" to seededTask("0v1")),
                devices = listOf(Device("~tyr", true, "up")),
                inventoryByShip = mapOf("~tyr" to listOf(AgentDesc("echo", "claude", "Echo", ""))),
                taskHost = TaskHost("~tyr", "~m30"),
                tasksError = null,
                ourPatp = "~zod",
                onAdd = { _, _, _, _ -> },
                onMarkDone = {},
                onCancel = {},
                onDelete = {},
                onSetTaskHost = {},
                onSetTick = {},
                onBack = {},
            )
        }
        // its card stands in Queued: what it is and where, with an agent
        // other than Claude Code named
        onNodeWithText("ship the screen").assertIsDisplayed()
        onNodeWithText("reins on ~tyr, echo").assertIsDisplayed()
    }

    @Test
    fun tasksScreenAddFormInvokesOnAdd() = runComposeUiTest {
        var added: Assignee? = null
        var addedItem: String? = null
        setContent {
            TasksScreen(
                tasks = emptyMap(),
                devices = listOf(Device("~tyr", true, "up")),
                inventoryByShip = mapOf("~zod" to listOf(AgentDesc("echo", "claude", "Echo", ""))),
                taskHost = null,
                tasksError = null,
                ourPatp = "~zod",
                onAdd = { _, item, assignee, _ -> addedItem = item; added = assignee },
                onMarkDone = {},
                onCancel = {},
                onDelete = {},
                onSetTaskHost = {},
                onSetTick = {},
                onBack = {},
            )
        }
        // Type an item and submit: the device defaults to ourPatp = ~zod and
        // the agent to its only one, echo.
        onNodeWithText("New task").performClick()
        onNodeWithText("Project").performTextInput("p/x")
        onNodeWithText("What should it do?").performTextInput("do the thing")
        onNodeWithText("Add to queue").performClick()

        assertEquals("do the thing", addedItem)
        assertEquals(Assignee("~zod", "echo", ""), added)
    }

    @Test
    fun tasksScreenMarkDoneInvokesCallback() = runComposeUiTest {
        var doneId: String? = null
        setContent {
            TasksScreen(
                tasks = mapOf("0v1" to seededTask("0v1", "open")),
                devices = emptyList(),
                inventoryByShip = emptyMap(),
                taskHost = null,
                tasksError = null,
                ourPatp = "~zod",
                onAdd = { _, _, _, _ -> },
                onMarkDone = { doneId = it },
                onCancel = {},
                onDelete = {},
                onSetTaskHost = {},
                onSetTick = {},
                onBack = {},
            )
        }
        assertNull(doneId)
        onNodeWithTag("task:0v1").performClick()
        onNodeWithText("Mark done").performClick()
        assertEquals("0v1", doneId)
    }

    @Test
    fun tasksScreenShortensAComet() = runComposeUiTest {
        val comet = "~lodnyd-bonrev-ramhex-simsup--mintuc-malrev-nomfer-daplyd"
        setContent {
            TasksScreen(
                tasks = mapOf("0v1" to seededTask("0v1").copy(assignee = Assignee(comet, "echo", "opus"))),
                devices = emptyList(), inventoryByShip = emptyMap(), taskHost = TaskHost(comet, "~m30"),
                tasksError = null, ourPatp = "~zod",
                onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {},
                onSetTaskHost = {}, onSetTick = {}, onBack = {},
            )
        }
        onNodeWithText("reins on ~lodnyd--daplyd, echo").assertExists()
    }

    @Test
    fun sessionScreenRendersOutputBubble() = runComposeUiTest {
        val state = SessionUiState(
            log = listOf(
                0L to SessionEvent.Output(OutputContent.Text("echo: hello from the client")),
            ),
        )
        setContent {
            SessionScreen(
                title = "~tyr / echo",
                state = state,
                onSend = {},
                onAnswerPermission = { _, _ -> },
                onEnd = {},
                onBack = {},
            )
        }
        onNodeWithText("echo: hello from the client").assertIsDisplayed()
    }

    @Test
    fun sessionScreenShowsPermissionDialogAndAllowInvokesCallback() = runComposeUiTest {
        val state = SessionUiState(
            log = emptyList(),
            pendingPermission = SessionEvent.PermissionRequest(
                reqId = "req-1",
                tool = "bash",
                input = """{"cmd":"ls"}""",
            ),
        )
        var answeredReqId: String? = null
        var answeredAllow: Boolean? = null
        setContent {
            SessionScreen(
                title = "~tyr / echo",
                state = state,
                onSend = {},
                onAnswerPermission = { reqId, allow ->
                    answeredReqId = reqId
                    answeredAllow = allow
                },
                onEnd = {},
                onBack = {},
            )
        }
        // The inline prompt surfaces the tool, its input and the answers.
        onNodeWithText("bash?").assertIsDisplayed()
        onNodeWithText("cmd: ls").assertIsDisplayed()
        onNodeWithText("Allow").assertIsDisplayed()

        // Clicking allow fires the answer callback with (reqId, allow=true).
        assertNull(answeredReqId)
        onNodeWithText("Allow").performClick()
        assertEquals("req-1", answeredReqId)
        assertEquals(true, answeredAllow)
    }

    private val sample = Dispatch(
        projects = listOf(ProjectChoice("personal/reins", listOf(
            MachineRank("~fus", "/a/reins", "master", false, 0, 0, listOf("mem 50% free")),
            MachineRank("~dux", "/b/reins", "master", true, 2, 0, listOf("dirty", "2 unpushed"))))),
        accounts = listOf(AccountRank("work", 10, false, listOf("10% used")), AccountRank("personal", 70, false, listOf("70% used"))),
        hermes = listOf(HermesSpend("~fus", 120, 500, null)),
    )

    @Test fun newSessionPreselectsTopMachineAndAccount() = runComposeUiTest {
        var started: List<String>? = null
        setContent { NewSessionScreen(sample, {}, { h, a, c, o, _ -> started = listOf(h, a, c, o) }, {}) }
        onNodeWithText("Change").performClick()
        onNodeWithTag("startsAs", useUnmergedTree = true).assertTextEquals("Claude Code on ~fus, default model, Auto, work account")
        onNodeWithText("Start").performClick()
        assertEquals(listOf("~fus", "claude-code", "/a/reins", """{"account":"work","project":"personal/reins","permissionMode":"auto"}"""), started)
    }

    @Test fun newSessionHermesAsksBeforeStarting() = runComposeUiTest {
        var started: List<String>? = null
        setContent { NewSessionScreen(sample, {}, { h, a, c, o, _ -> started = listOf(h, a, c, o) }, {}) }
        onNodeWithText("Change").performClick()
        pickIn("Agent", "Hermes (OpenRouter, \$1.20 today)")
        onNodeWithText("Start").performClick()
        onNodeWithText("OpenRouter today: \$1.20 of \$5.00 cap. Start?").assertExists()
        assertNull(started)
        onNodeWithText("Start Hermes").performClick()
        assertEquals("hermes", started?.get(1))
    }

    @Test fun staleHermesSelectionFallsBackToClaudeOnMachineWithoutHermes() = runComposeUiTest {
        var started: List<String>? = null
        setContent { NewSessionScreen(sample, {}, { h, a, c, o, _ -> started = listOf(h, a, c, o) }, {}) }
        onNodeWithText("Change").performClick()
        pickIn("Agent", "Hermes (OpenRouter, \$1.20 today)")
        pickIn("Machine", "~dux: dirty, 2 unpushed")
        onNodeWithText("Account", ignoreCase = true).assertExists()
        onNodeWithText("Start").performClick()
        assertEquals(listOf("~dux", "claude-code", "/b/reins", """{"account":"work","project":"personal/reins","permissionMode":"auto"}"""), started)
    }

    @Test fun warningUsesStructuredFieldsAndFollowsSelection() = runComposeUiTest {
        setContent { NewSessionScreen(sample, {}, { _, _, _, _, _ -> }, {}) }
        onNodeWithText("Change").performClick()
        onNodeWithText("Warning: ~dux copy is dirty, 2 unpushed").assertExists()
        pickIn("Machine", "~dux: dirty, 2 unpushed")
        onNodeWithText("Warning: ~dux copy is dirty, 2 unpushed").assertDoesNotExist()
    }

    @Test fun newSessionSendsWhatYouTypedAndAsksBeforeDroppingIt() = runComposeUiTest {
        var first: String? = null
        var left = 0
        setContent { NewSessionScreen(sample, {}, { _, _, _, _, f -> first = f }, { left++ }) }
        onNodeWithText("Cancel").performClick()
        assertEquals(1, left)
        onNodeWithContentDescription("What should it do?").performTextInput("Fix the flaky test\n")
        onNodeWithText("Start").performClick()
        assertEquals("Fix the flaky test", first)
        onNodeWithText("Cancel").performClick()
        onNodeWithText("Keep editing").performClick()
        assertEquals(1, left)
        onNodeWithText("Cancel").performClick()
        onNodeWithText("Discard").performClick()
        assertEquals(2, left)
    }

    @Test fun newSessionOffersAMachinesOtherAgentsButNotItsOwnJobs() = runComposeUiTest {
        var started: List<String>? = null
        val has = listOf("claude-code", "echo", "harness-config", "reclaim", "drain-scan", "update-harness", "changes", "backups", "new-project", "shell")
            .map { io.nisfeb.reins.reins.AgentDesc(it, it, if (it == "echo") "Echo Agent" else it, "{}") }
        assertEquals(listOf("echo"), otherAgents(has).map { it.id })
        setContent { NewSessionScreen(sample, {}, { h, a, c, o, _ -> started = listOf(h, a, c, o) }, {}, agentsOf = { if (it == "~fus") has else null }) }
        onNodeWithText("Change").performClick()
        pickIn("Agent", "Echo Agent")
        onNodeWithText("Start").performClick()
        assertEquals(listOf("~fus", "echo", "/a/reins", """{"project":"personal/reins"}"""), started)
    }

    @Test fun hermesPromptShowsSpendAndBlocksOverCap() {
        assertEquals("OpenRouter today: \$1.20 of \$5.00 cap. Start?" to true, hermesPrompt(HermesSpend("~fus", 120, 500, null)))
        assertEquals(false, hermesPrompt(HermesSpend("~fus", 500, 500, null)).second)
        assertEquals(false, hermesPrompt(HermesSpend("~fus", null, null, null)).second)
    }

    @Test fun sessionScreenShowsResumeOnlyWhenOffered() = runComposeUiTest {
        var resumed = false
        setContent {
            SessionScreen("t", SessionUiState(status = "orphaned"), {}, { _, _ -> }, {}, {}, onResume = { resumed = true })
        }
        onNodeWithContentDescription("Session menu").performClick()
        onNodeWithText("Resume").performClick()
        assertEquals(true, resumed)
    }
}
