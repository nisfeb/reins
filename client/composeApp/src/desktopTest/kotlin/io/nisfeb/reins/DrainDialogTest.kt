package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.DrainBranch
import io.nisfeb.reins.reins.DrainDirty
import io.nisfeb.reins.reins.DrainScan
import io.nisfeb.reins.reins.DrainView
import io.nisfeb.reins.reins.HeldMachine
import io.nisfeb.reins.reins.MachineAction
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.WARN_DIRTY
import io.nisfeb.reins.reins.WARN_UNPUSHED
import io.nisfeb.reins.reins.WARN_UNSCANNED
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.ui.DrainDialog
import io.nisfeb.reins.ui.NewSessionScreen
import io.nisfeb.reins.ui.TasksScreen
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

@OptIn(ExperimentalTestApi::class)
class DrainDialogTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val nec = Device("~nec", true, "up", state = MachineState.Draining)
    private val gone = nec.copy(online = false, harness = "down")
    private val live = SessionSummary(Sid("~zod", "0v1.aaaaa.bbbbb"), "~nec", "claude-code", "/p/reins", "running", 3, title = "fix the build")
    private val task = Task("t1", "personal/reins", "ship it", Assignee("~nec", "claude-code", ""), "/p/reins", "open", "~2026.1.1", "~zod", null, null)
    private val scan = DrainScan(
        unpushed = listOf(DrainBranch("/p/reins", "fix", 3)), unpushedMore = 2,
        dirty = listOf(DrainDirty("/p/reins-x", "1 uncommitted")),
    )
    private val found = DrainView(false, scan = scan)

    // what the dialog asked for
    private class Calls {
        var ended: SessionSummary? = null
        var moved: SessionSummary? = null
        var reassigned: Pair<String, String>? = null
        var retired = 0
        var forced = 0
        var rescans = 0
    }

    @Test
    fun theThreeSectionsRender() = runComposeUiTest {
        val calls = Calls()
        setContent {
            DrainDialog(
                nec, found, null, listOf(live), listOf(task), reassignTargets = { listOf("~zod", "~bus") },
                onRescan = { calls.rescans++ }, onEndSession = { calls.ended = it }, onReassign = { t, to -> calls.reassigned = t.id to to },
                onRetire = { calls.retired++ }, onForceRetire = { calls.forced++ }, onDismiss = {},
            )
        }
        onNodeWithTag("drainDialog").assertExists()
        onNodeWithText("Drain ~nec").assertExists()
        onNodeWithText("Sessions still live").assertExists()
        onNodeWithText("fix the build").assertExists()
        onNodeWithText("Tasks assigned here").assertExists()
        onNodeWithText("ship it").assertExists()
        onNodeWithText("Left on the machine").assertExists()
        onNodeWithText("3 branches have commits that are not pushed").assertExists()
        onNodeWithText("/p/reins fix: 3 ahead").assertExists()
        onNodeWithText("and 2 more").assertExists()
        onNodeWithText("1 checkout has uncommitted or unmerged work").assertExists()
        onNodeWithText("/p/reins-x: 1 uncommitted").assertExists()
        // online: no way round the checklist
        onNodeWithTag("drainForce").assertDoesNotExist()

        onNodeWithTag("drainEnd:${live.sid.key}").performClick()
        assertEquals(live, calls.ended)
        onNodeWithTag("drainReassign:t1").performClick()
        onNodeWithTag("drainTarget:~bus").performClick()
        assertEquals("t1" to "~bus", calls.reassigned)
        onNodeWithTag("drainRescan").assertIsEnabled().performClick()
        assertEquals(1, calls.rescans)
    }

    @Test
    fun emptySectionsSaySo() = runComposeUiTest {
        setContent {
            DrainDialog(
                nec, DrainView(false, scan = DrainScan()), null, emptyList(), emptyList(), reassignTargets = { emptyList() },
                onRescan = null, onEndSession = {}, onReassign = { _, _ -> }, onRetire = {}, onForceRetire = {}, onDismiss = {},
            )
        }
        onNodeWithText("No live sessions.").assertExists()
        onNodeWithText("No open tasks.").assertExists()
        onNodeWithText("Nothing found", substring = true).assertExists()
        // a harness with no scan offers no scan again
        onNodeWithTag("drainRescan").assertDoesNotExist()
        onNodeWithTag("drainRetire").assertIsEnabled()
    }

    @Test
    fun retireWaitsForSessionsTasksAndEveryTick() = runComposeUiTest {
        var sessions by mutableStateOf(listOf(live))
        var tasks by mutableStateOf(listOf(task))
        var view by mutableStateOf(DrainView(true, progress = "reading 12 repos"))
        var retired = 0
        setContent {
            DrainDialog(
                nec, view, null, sessions, tasks, reassignTargets = { emptyList() },
                onRescan = {}, onEndSession = {}, onReassign = { _, _ -> }, onRetire = { retired++ }, onForceRetire = {}, onDismiss = {},
            )
        }
        // the scan is still out
        onNodeWithText("reading 12 repos").assertExists()
        onNodeWithTag("drainRescan").assertIsNotEnabled()
        onNodeWithTag("drainRetire").assertIsNotEnabled()
        // no other active machine: nowhere to reassign to
        onNodeWithTag("drainReassign:t1").assertIsNotEnabled()
        view = found
        onNodeWithTag("drainWarn:$WARN_UNPUSHED").performClick()
        onNodeWithTag("drainWarn:$WARN_DIRTY").performClick()
        // everything ticked, but a session and a task remain
        onNodeWithTag("drainRetire").assertIsNotEnabled()
        sessions = emptyList()
        onNodeWithTag("drainRetire").assertIsNotEnabled()
        tasks = emptyList()
        onNodeWithTag("drainRetire").assertIsEnabled()
        // one unticked again closes it
        onNodeWithTag("drainWarn:$WARN_DIRTY").performClick()
        onNodeWithTag("drainRetire").assertIsNotEnabled()
        onNodeWithTag("drainWarn:$WARN_DIRTY").performClick()
        onNodeWithTag("drainRetire").assertIsEnabled().performClick()
        // behind a confirm
        assertEquals(0, retired)
        onNodeWithText("Retire ~nec? The controller stops watching it and forgets its sessions.", substring = true).assertExists()
        onNodeWithTag("drainRetireConfirm").performClick()
        assertEquals(1, retired)
        onNodeWithTag("drainRetireConfirm").assertDoesNotExist()
    }

    @Test
    fun aNewScanStartsUnticked() = runComposeUiTest {
        var view by mutableStateOf(found)
        setContent {
            DrainDialog(
                nec, view, null, emptyList(), emptyList(), reassignTargets = { emptyList() },
                onRescan = {}, onEndSession = {}, onReassign = { _, _ -> }, onRetire = {}, onForceRetire = {}, onDismiss = {},
            )
        }
        onNodeWithTag("drainWarn:$WARN_UNPUSHED").performClick()
        onNodeWithTag("drainWarn:$WARN_DIRTY").performClick()
        onNodeWithTag("drainRetire").assertIsEnabled()
        // scanned again, and more turned up: what was accepted was the old list
        view = DrainView(false, scan = scan.copy(unpushedMore = 9))
        onNodeWithText("10 branches have commits that are not pushed").assertExists()
        onNodeWithTag("drainRetire").assertIsNotEnabled()
    }

    @Test
    fun moveIsThereOnlyWithItsHook() = runComposeUiTest {
        var hook by mutableStateOf<((SessionSummary) -> Unit)?>(null)
        var moved: SessionSummary? = null
        setContent {
            DrainDialog(
                nec, found, null, listOf(live), emptyList(), reassignTargets = { emptyList() },
                onRescan = {}, onEndSession = {}, onReassign = { _, _ -> }, onRetire = {}, onForceRetire = {}, onDismiss = {},
                onMoveSession = hook,
            )
        }
        onNodeWithTag("drainMove:${live.sid.key}").assertDoesNotExist()
        onNodeWithText("Move").assertDoesNotExist()
        onNodeWithTag("drainEnd:${live.sid.key}").assertExists()
        hook = { moved = it }
        onNodeWithTag("drainMove:${live.sid.key}").performClick()
        assertEquals(live, moved)
    }

    @Test
    fun forceRetireOnlyOfflineAndOnlyAfterTheSecondConfirm() = runComposeUiTest {
        var forced = 0
        var retired = 0
        // offline, never scanned, its sessions and tasks still there
        setContent {
            DrainDialog(
                gone, null, "it is offline", listOf(live.copy(status = "unreachable")), listOf(task), reassignTargets = { emptyList() },
                onRescan = null, onEndSession = {}, onReassign = { _, _ -> }, onRetire = { retired++ }, onForceRetire = { forced++ }, onDismiss = {},
            )
        }
        onNodeWithText("The machine could not be scanned: it is offline").assertExists()
        onNodeWithTag("drainWarn:$WARN_UNSCANNED").performClick()
        // the checklist still holds a plain retire back
        onNodeWithTag("drainRetire").assertIsNotEnabled()
        onNodeWithTag("drainForce").assertExists().performClick()
        assertEquals(0, forced)
        onNodeWithText("Force retire skips the checklist", substring = true).assertExists()
        onNodeWithText("its open tasks are cancelled", substring = true).assertExists()
        onNodeWithTag("drainForceReally").assertDoesNotExist()
        onNodeWithTag("drainForceConfirm").performClick()
        // the first confirm fires nothing
        assertEquals(0, forced)
        onNodeWithText("Really force retire ~nec?").assertExists()
        onNodeWithTag("drainForceReally").performClick()
        assertEquals(1, forced)
        assertEquals(0, retired)
        onNodeWithTag("drainForceReally").assertDoesNotExist()
    }

    @Test
    fun cancellingEitherForceConfirmFiresNothing() = runComposeUiTest {
        var forced = 0
        setContent {
            DrainDialog(
                gone, null, "it is offline", emptyList(), emptyList(), reassignTargets = { emptyList() },
                onRescan = null, onEndSession = {}, onReassign = { _, _ -> }, onRetire = {}, onForceRetire = { forced++ }, onDismiss = {},
            )
        }
        onNodeWithTag("drainForce").performClick()
        onNodeWithText("Cancel").performClick()
        onNodeWithTag("drainForceConfirm").assertDoesNotExist()
        onNodeWithTag("drainForce").performClick()
        onNodeWithTag("drainForceConfirm").performClick()
        onNodeWithText("Cancel").performClick()
        onNodeWithTag("drainForceReally").assertDoesNotExist()
        assertEquals(0, forced)
    }

    // -- the machines screen ------------------------------------------------

    @Test
    fun aCardShowsItsStateAndOffersWhatItAllows() = runComposeUiTest {
        mainClock.autoAdvance = false   // DevicesScreen polls forever
        val asked = mutableListOf<Pair<String, MachineAction>>()
        val devices = listOf(
            Device("~bus", true, "up"), Device("~nec", true, "up", state = MachineState.Paused),
            Device("~wes", false, "down", state = MachineState.Draining),
        )
        setContent {
            DevicesScreen(
                ourPatp = "~zod", devices = devices, localAgents = listOf(AgentDesc("echo", "echo", "Echo", "{}")),
                onRefresh = {}, onHarnessSettings = {},
                onMachineAction = { ship, a -> asked += ship to a },
            )
        }
        // active machines carry no badge
        onNodeWithTag("state:~bus", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("state:~zod", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithTag("state:~nec", useUnmergedTree = true).assertExists()
        onNodeWithTag("state:~wes", useUnmergedTree = true).assertExists()
        fun menu(ship: String) { onNodeWithContentDescription("More for $ship").performClick(); mainClock.advanceTimeBy(500) }
        fun press(tag: String) { onNodeWithTag(tag).performClick(); mainClock.advanceTimeBy(500) }
        // this machine: pause only
        menu("~zod")
        onNodeWithTag("drain:~zod").assertDoesNotExist()
        press("pause:~zod")
        onNodeWithText("Cancel").performClick()
        mainClock.advanceTimeBy(500)

        // Pause asks first
        menu("~bus")
        onNodeWithTag("drain:~bus").assertExists()
        press("pause:~bus")
        assertEquals(emptyList(), asked)
        onNodeWithText("Pause ~bus? No new sessions or tasks start there.", substring = true).assertExists()
        onNodeWithText("Cancel").performClick()
        mainClock.advanceTimeBy(500)
        assertEquals(emptyList(), asked)
        menu("~bus"); press("pause:~bus"); press("confirm:pause")
        assertEquals(listOf("~bus" to MachineAction.Pause), asked)
        // and so does Start draining
        menu("~nec")
        onNodeWithTag("pause:~nec").assertDoesNotExist()
        onNodeWithTag("resume:~nec").assertExists()
        press("drain:~nec")
        onNodeWithText("Start draining ~nec?", substring = true).assertExists()
        press("confirm:drain")
        // Resume and the checklist go straight through
        menu("~nec"); press("resume:~nec")
        menu("~wes")
        onNodeWithTag("resume:~wes").assertExists()
        onNodeWithTag("drain:~wes").assertDoesNotExist()
        press("checklist:~wes")
        assertEquals(
            listOf("~bus" to MachineAction.Pause, "~nec" to MachineAction.Drain, "~nec" to MachineAction.Resume, "~wes" to MachineAction.Checklist),
            asked,
        )
    }

    @Test
    fun withNoHandlerACardOffersNoStateActions() = runComposeUiTest {
        setContent {
            DevicesScreen(
                ourPatp = "~zod", devices = listOf(Device("~nec", true, "up", state = MachineState.Paused)), localAgents = null,
                onRefresh = {}, onHarnessSettings = {},
            )
        }
        onNodeWithTag("state:~nec", useUnmergedTree = true).assertExists()
        onNodeWithContentDescription("More for ~nec").performClick()
        onNodeWithTag("harnessSettings:~nec").assertExists()
        onNodeWithTag("resume:~nec").assertDoesNotExist()
    }

    // -- where new work goes ------------------------------------------------

    private fun rank(ship: String) = MachineRank(ship, "/p/reins", "master", false, 0, 0, listOf("clean"))

    @Test
    fun newSessionNamesHeldMachinesAndDoesNotOfferThem() = runComposeUiTest {
        val pc = ProjectChoice("personal/reins", listOf(rank("~bus"), rank("~tyr")), 0,
            held = listOf(HeldMachine(rank("~nec"), MachineState.Paused)))
        val dispatch = io.nisfeb.reins.reins.Dispatch(listOf(pc), emptyList(), emptyList(),
            defaults = mapOf("personal/reins" to io.nisfeb.reins.reins.ProjectDefaults("~bus", "claude-code", "", "", "")))
        var started: String? = null
        setContent {
            NewSessionScreen(
                dispatch, {}, { host, _, _, _, _ -> started = host }, {},
                // ~bus was drained since dispatch was read; it was the project's last machine
                stateOf = { if (it == "~bus") MachineState.Draining else MachineState.Active },
                preselectProject = "reins", preselectShip = "~bus",
            )
        }
        onNodeWithText("Change").performClick()
        onNodeWithContentDescription("Machine").performClick()
        onNodeWithText("~bus: clean").assertDoesNotExist()
        onNodeWithText("~nec: clean").assertDoesNotExist()
        onNodeWithText("~tyr: clean").performClick()
        onNodeWithText("~nec: paused").assertExists()
        onNodeWithText("~bus: draining").assertExists()
        // the held preselection fell back to the first offered
        onNodeWithText("Start").performClick()
        assertEquals("~tyr", started)
    }

    @Test
    fun theTaskFormOffersOnlyActiveMachinesAndACardSaysItIsHeld() = runComposeUiTest {
        var added: Assignee? = null
        val held = task.copy(held = MachineState.Paused)
        val free = task.copy(id = "t2", item = "other", assignee = Assignee("~bus", "claude-code", ""))
        setContent {
            TasksScreen(
                tasks = mapOf(held.id to held, free.id to free),
                devices = listOf(Device("~nec", true, "up", state = MachineState.Paused), Device("~bus", true, "up")),
                inventoryByShip = mapOf("~bus" to listOf(AgentDesc("claude-code", "cli", "Claude", ""))),
                taskHost = TaskHost("~zod", "~m30"), tasksError = null, ourPatp = "~zod",
                onAdd = { _, _, a, _ -> added = a },
                onMarkDone = {}, onCancel = {}, onDelete = {}, onSetTaskHost = {}, onSetTick = {}, onBack = {},
                selfState = MachineState.Paused,
            )
        }
        onNodeWithText("Waits: ~nec is paused").assertExists()
        onAllNodesWithText("Waits: ", substring = true).assertCountEquals(1)
        onNodeWithText("New task").performClick()
        onNodeWithText("Not offered: ~zod: paused, ~nec: paused").assertExists()
        // the one active machine is the one picked
        assertNull(added)
        onNodeWithText("Project").performTextInput("scratch")
        onNodeWithText("What should it do?").performTextInput("try it")
        onNodeWithText("Add to queue").performClick()
        assertEquals(Assignee("~bus", "claude-code", ""), added)
    }
}
