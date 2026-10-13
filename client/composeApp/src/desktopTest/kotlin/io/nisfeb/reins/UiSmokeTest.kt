package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.HermesSpend
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import androidx.compose.ui.test.hasSetTextAction
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.hermesPrompt
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.TasksScreen
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
                onAddDevice = {},
                onSelectDevice = {},
                onOpenTasks = {},
                onNewSession = {},
                onLogout = {},
            )
        }
        // The device's patp row and its harness badge are both shown.
        onNodeWithText("Devices (1)").performClick()
        onNodeWithText("~tyr").assertIsDisplayed()
        onNodeWithText("harness up").assertIsDisplayed()
    }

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
            DevicesScreen(
                ourPatp = "~zod", devices = emptyList(), localAgents = null,
                onRefresh = {}, onAddDevice = {}, onSelectDevice = {}, onOpenTasks = {},
                onNewSession = {}, onLogout = {},
                sessions = rows, onOpenSession = { opened = it.sid.key },
            )
        }
        onNodeWithText("fix the build").assertIsDisplayed()
        onNodeWithText("old work").assertIsDisplayed()
        onNodeWithText("Live").assertIsDisplayed()
        onNodeWithText("Finished").assertIsDisplayed()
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
        // The list sits below the host control + add form in one LazyColumn, so
        // scroll it into view first. The grouping header, the item text, and the
        // assignee string then all show.
        onNode(hasScrollAction()).performScrollToNode(hasText("ship the screen"))
        onNodeWithText("reins").assertIsDisplayed()
        onNodeWithText("ship the screen").assertIsDisplayed()
        onNodeWithText("~tyr · echo · opus").assertIsDisplayed()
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
        // Type an item, pick the agent (device defaults to ourPatp = ~zod), submit.
        // The agent picker button shows "—" until a choice is made; clicking it
        // opens the dropdown of agents for the selected device.
        onNodeWithText("item").performTextInput("do the thing")
        onNodeWithText("—").performClick() // opens the (only blank) agent picker
        onNodeWithText("echo").performClick() // selects the only agent
        onNodeWithText("Add task").performClick()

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
        onNode(hasScrollAction()).performScrollToNode(hasText("Mark done"))
        onNodeWithText("Mark done").performClick()
        assertEquals("0v1", doneId)
    }

    @Test
    fun tasksScreenShowsStatusGlyphsAndShortShips() = runComposeUiTest {
        val comet = "~lodnyd-bonrev-ramhex-simsup--mintuc-malrev-nomfer-daplyd"
        val open = seededTask("0v1").copy(assignee = Assignee(comet, "echo", "opus"))
        val done = seededTask("0v2", "done").copy(item = "shipped it")
        val cancelled = seededTask("0v3", "cancelled").copy(item = "dropped it")
        setContent {
            TasksScreen(
                tasks = mapOf("0v1" to open, "0v2" to done, "0v3" to cancelled),
                devices = emptyList(), inventoryByShip = emptyMap(), taskHost = TaskHost(comet, "~m30"),
                tasksError = null, ourPatp = "~zod",
                onAdd = { _, _, _, _ -> }, onMarkDone = {}, onCancel = {}, onDelete = {},
                onSetTaskHost = {}, onSetTick = {}, onBack = {},
            )
        }
        onNodeWithText("host ~lodnyd--daplyd · armed · tick ~m30").assertExists()
        onNode(hasScrollAction()).performScrollToNode(hasText("dropped it"))
        onNodeWithText("○").assertExists()
        onNodeWithText("✓").assertExists()
        onNodeWithText("✗").assertExists()
        onNodeWithText("~lodnyd--daplyd · echo · opus").assertExists()
        // finished tasks offer delete only
        assertEquals(1, onAllNodesWithText("Mark done").fetchSemanticsNodes().size)
        assertEquals(3, onAllNodesWithText("Delete").fetchSemanticsNodes().size)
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
        onNodeWithText("? bash").assertIsDisplayed()
        onNodeWithText("cmd: ls").assertIsDisplayed()
        onNodeWithText("allow (Alt+A)").assertIsDisplayed()

        // Clicking allow fires the answer callback with (reqId, allow=true).
        assertNull(answeredReqId)
        onNodeWithText("allow (Alt+A)").performClick()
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
        setContent { NewSessionScreen(sample, {}, { h, a, c, o -> started = listOf(h, a, c, o) }, {}) }
        onNodeWithText("personal/reins").performClick()
        onNodeWithText("~dux: dirty, 2 unpushed").assertExists()
        onNodeWithText("Start").performClick()
        assertEquals(listOf("~fus", "claude-code", "/a/reins", """{"account":"work","project":"personal/reins","permissionMode":"default"}"""), started)
    }

    @Test fun newSessionHermesAsksBeforeStarting() = runComposeUiTest {
        var started: List<String>? = null
        setContent { NewSessionScreen(sample, {}, { h, a, c, o -> started = listOf(h, a, c, o) }, {}) }
        onNodeWithText("personal/reins").performClick()
        onNodeWithText("Hermes (OpenRouter, \$1.20 today)").performClick()
        onNodeWithText("Start").performClick()
        onNodeWithText("OpenRouter today: \$1.20 of \$5.00 cap. Start?").assertExists()
        assertNull(started)
        onNodeWithText("Start Hermes").performClick()
        assertEquals("hermes", started?.get(1))
    }

    @Test fun staleHermesSelectionFallsBackToClaudeOnMachineWithoutHermes() = runComposeUiTest {
        var started: List<String>? = null
        setContent { NewSessionScreen(sample, {}, { h, a, c, o -> started = listOf(h, a, c, o) }, {}) }
        onNodeWithText("personal/reins").performClick()
        onNodeWithText("Hermes (OpenRouter, \$1.20 today)").performClick()
        onNodeWithText("~dux: dirty, 2 unpushed").performClick()
        onNodeWithText("Account").assertExists()
        onNodeWithText("Start").performClick()
        assertEquals(listOf("~dux", "claude-code", "/b/reins", """{"account":"work","project":"personal/reins","permissionMode":"default"}"""), started)
    }

    @Test fun warningUsesStructuredFieldsAndFollowsSelection() = runComposeUiTest {
        setContent { NewSessionScreen(sample, {}, { _, _, _, _ -> }, {}) }
        onNodeWithText("personal/reins").performClick()
        onNodeWithText("Warning: ~dux copy is dirty, 2 unpushed").assertExists()
        onNodeWithText("~dux: dirty, 2 unpushed").performClick()
        onNodeWithText("Warning: ~dux copy is dirty, 2 unpushed").assertDoesNotExist()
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
        onNodeWithText("Resume").performClick()
        assertEquals(true, resumed)
    }
}
