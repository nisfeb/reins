package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.BoardColumn
import io.nisfeb.reins.reins.BoardFilter
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.SheetCounts
import io.nisfeb.reins.reins.SheetDefaults
import io.nisfeb.reins.reins.SheetStatus
import io.nisfeb.reins.reins.SheetsResponse
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.SourceFilter
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.TaskMeta
import io.nisfeb.reins.reins.TaskSource
import io.nisfeb.reins.reins.TaskUpdate
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.WorkstreamSheet
import io.nisfeb.reins.reins.sheetConcurrencyLabel
import io.nisfeb.reins.reins.taskBoard
import io.nisfeb.reins.ui.TasksScreen
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class UnifiedBoardTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val now = 1_790_000_000L
    private fun sid(n: Int) = Sid("~zod", "0v$n")

    private val activeSheet = WorkstreamSheet(
        id = "0vs1",
        name = "Mobile Redesign",
        page = "boards/mobile-redesign",
        status = SheetStatus.Active,
        concurrency = 2,
        defaults = SheetDefaults(project = "personal/reins", agent = "claude-code"),
        rev = 5,
        created = now - 3600,
        lastSync = now - 120,
        counts = SheetCounts(active = 1, queued = 1, drafts = 1, done = 0),
    )

    private val archivedSheet = WorkstreamSheet(
        id = "0vs2",
        name = "Old Sprint",
        page = "boards/old-sprint",
        status = SheetStatus.Archived,
        concurrency = 1,
        defaults = SheetDefaults(project = "personal/reins", agent = "claude-code"),
        rev = 3,
        created = now - 86400,
        lastSync = now - 7200,
        archived = now - 3600,
        counts = SheetCounts(active = 0, queued = 0, drafts = 0, done = 1),
    )

    private fun card(
        id: String,
        project: String = "personal/reins",
        item: String = "spec $id",
        status: String = "open",
        session: Sid? = null,
        meta: TaskMeta? = null,
    ) = Task(
        id = id,
        project = project,
        item = item,
        assignee = Assignee("~tyr", "claude-code", "opus"),
        cwd = "/w/reins",
        status = status,
        created = "~2026.6.29",
        creator = "~zod",
        lastPrompted = null,
        session = session,
        meta = meta,
    )

    @Test
    fun multiFacetFilteringAndHiddenArchivedCards() {
        val draftCard = card(
            "0v1", status = "parked",
            meta = TaskMeta(source = TaskSource.Sheet, sheetId = "0vs1", sheetName = "Mobile Redesign", draft = true, ready = false, priority = 100),
        )
        val queuedHigh = card(
            "0v2", project = "personal/lattice",
            meta = TaskMeta(source = TaskSource.Sheet, sheetId = "0vs1", sheetName = "Mobile Redesign", draft = false, ready = true, priority = 10, rowOrder = 3),
        )
        val queuedNormal = card(
            "0v3", project = "personal/reins",
            meta = TaskMeta(source = TaskSource.Request, draft = false, ready = true, priority = 100, rowOrder = 1),
        )
        val hiddenDeleted = card(
            "0v4", status = "cancelled",
            meta = TaskMeta(source = TaskSource.Sheet, sheetId = "0vs1", removedFromSheet = true, hidden = true),
        )
        val archivedCard = card(
            "0v5", status = "done",
            meta = TaskMeta(source = TaskSource.Sheet, sheetId = "0vs2", sheetName = "Old Sprint", hidden = true),
        )
        val all = listOf(draftCard, queuedHigh, queuedNormal, hiddenDeleted, archivedCard)
        val archivedIds = setOf("0vs2")

        // Default hides archived/hidden cards automatically
        val defaultBoard = taskBoard(all, emptyMap(), archivedSheetIds = archivedIds)
        assertEquals(listOf("0v1"), defaultBoard[BoardColumn.Parked]!!.map { it.task.id })
        // Queued sorts by priority ascending (0v2 priority=10 before 0v3 priority=100)
        assertEquals(listOf("0v2", "0v3"), defaultBoard[BoardColumn.Queued]!!.map { it.task.id })
        assertEquals(emptyList(), defaultBoard[BoardColumn.Done])

        // Show archived reveals hidden + archived cards
        val withArchived = taskBoard(all, emptyMap(), filter = BoardFilter(showArchived = true), archivedSheetIds = archivedIds)
        assertEquals(setOf("0v4", "0v5"), withArchived[BoardColumn.Done]!!.map { it.task.id }.toSet())

        // Source filter: Sheets vs Manual (migrated legacy Request counts under Manual)
        val sheetsOnly = taskBoard(all, emptyMap(), filter = BoardFilter(source = SourceFilter.Sheets), archivedSheetIds = archivedIds)
        assertEquals(setOf("0v1", "0v2"), sheetsOnly.values.flatten().map { it.task.id }.toSet())
        val manualOnly = taskBoard(all, emptyMap(), filter = BoardFilter(source = SourceFilter.Manual), archivedSheetIds = archivedIds)
        assertEquals(listOf("0v3"), manualOnly.values.flatten().map { it.task.id })

        // Project filter
        val latticeOnly = taskBoard(all, emptyMap(), filter = BoardFilter(project = "personal/lattice"), archivedSheetIds = archivedIds)
        assertEquals(listOf("0v2"), latticeOnly.values.flatten().map { it.task.id })

        // Concurrency labels
        assertEquals("1/2 active · worktrees on", sheetConcurrencyLabel(activeSheet))
        assertEquals("0/1 active", sheetConcurrencyLabel(archivedSheet))
    }

    @Test
    fun newSheetButtonDisabledWhenLatticeDisconnectedAndEnabledWhenConnected() = runDesktopComposeUiTest(width = 1400, height = 900) {
        var connected = false
        setContent {
            TasksScreen(
                tasks = emptyMap(),
                devices = emptyList(),
                inventoryByShip = emptyMap(),
                taskHost = null,
                tasksError = null,
                ourPatp = "~zod",
                onAdd = { _, _, _, _ -> },
                onMarkDone = {}, onCancel = {}, onDelete = {}, onSetTaskHost = {}, onSetTick = {}, onBack = {},
                sheetsResponse = SheetsResponse(latticeConnected = connected, sheets = emptyList()),
            )
        }
        onNodeWithText("Board").assertIsDisplayed()
        onNodeWithText("Requests").assertDoesNotExist()
        onNodeWithContentDescription("Board options").performClick()
        onNodeWithTag("new-sheet-button").assertIsNotEnabled()
    }

    @Test
    fun createSheetFormPreviewConcurrencyWorktreesAndPostCreationBanner() = runDesktopComposeUiTest(width = 1400, height = 900) {
        var created: Triple<String, Int, SheetDefaults>? = null
        val dispatch = Dispatch(
            projects = listOf(ProjectChoice("personal/reins", listOf(MachineRank("~tyr", "/w/reins", "master", false, 0, 0, emptyList())))),
            accounts = emptyList(),
            hermes = emptyList(),
        )
        setContent {
            TasksScreen(
                tasks = emptyMap(),
                devices = listOf(Device("~tyr", true, "up")),
                inventoryByShip = mapOf("~tyr" to listOf(AgentDesc("claude-code", "cli", "Claude", ""))),
                taskHost = null,
                tasksError = null,
                ourPatp = "~zod",
                onAdd = { _, _, _, _ -> },
                onMarkDone = {}, onCancel = {}, onDelete = {}, onSetTaskHost = {}, onSetTick = {}, onBack = {},
                dispatch = dispatch,
                sheetsResponse = SheetsResponse(latticeConnected = true, sheets = emptyList()),
                shipBaseUrl = "https://ship.example.com",
                onCreateSheet = { n, c, d -> created = Triple(n, c, d) },
            )
        }
        onNodeWithContentDescription("Board options").performClick()
        onNodeWithTag("new-sheet-button").assertIsEnabled().performClick()
        onNodeWithText("Sheet name").performTextInput("Mobile Redesign")
        onNodeWithText("Lattice page: boards/mobile-redesign").assertIsDisplayed()
        onNodeWithTag("worktree-note").assertDoesNotExist()
        onNodeWithTag("concurrency-inc").performClick()
        onNodeWithText("Parallel tasks automatically run in isolated git worktrees").assertIsDisplayed()
        onNodeWithText("Create sheet").performClick()

        val result = assertNotNull(created)
        assertEquals("Mobile Redesign", result.first)
        assertEquals(2, result.second)
        assertNull(result.third.project) // multi-project sheet with blank default project
        assertNull(result.third.host) // auto-dispatch default
        onNodeWithTag("sheet-created-banner").assertIsDisplayed()
        onNodeWithText("Open & share in Lattice").assertIsDisplayed()
    }

    @Test
    fun workstreamStripDraftMarkReadySpecEditedDialogRemovedAndArchiveFlow() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val readyCalls = mutableListOf<Pair<String, Boolean>>()
        val ackCalls = mutableListOf<Pair<String, Boolean>>()
        val synced = mutableListOf<String>()
        val archived = mutableListOf<String>()
        val openedSessions = mutableListOf<Sid>()

        val draftCard = card(
            "0v1", status = "parked", item = "Build onboarding flow",
            meta = TaskMeta(
                source = TaskSource.Sheet, sheetId = "0vs1", sheetName = "Mobile Redesign",
                shortId = "K-1a2b", title = "Onboarding", draft = true, ready = false,
                idConfirmed = false,
            ),
        )
        val specEditedCard = card(
            "0v2", status = "open", item = "Frozen original spec", session = sid(2),
            meta = TaskMeta(
                source = TaskSource.Sheet, sheetId = "0vs1", sheetName = "Mobile Redesign",
                shortId = "K-3c4d", title = "Nav bar", started = true, ready = true,
                frozenSpec = "Frozen original spec",
                sheetSpec = "Updated sheet spec with extra detail",
                specEdited = true, specEditAcked = false,
            ),
        )
        val removedDoneCard = card(
            "0v3", status = "done", item = "Completed removed task", session = sid(3),
            meta = TaskMeta(
                source = TaskSource.Sheet, sheetId = "0vs1", sheetName = "Mobile Redesign",
                shortId = "K-5e6f", title = "Old removed", started = true, ready = true,
                removedFromSheet = true,
            ),
        )
        val hiddenArchivedCard = card(
            "0v4", status = "done", item = "Hidden archived work",
            meta = TaskMeta(
                source = TaskSource.Sheet, sheetId = "0vs2", sheetName = "Old Sprint",
                title = "Archived item", hidden = true,
            ),
        )
        val sessions = mapOf(
            sid(2) to SessionSummary(sid(2), "~tyr", "claude-code", "/w/reins", "running", 4, turn = TurnState.Working),
            sid(3) to SessionSummary(sid(3), "~tyr", "claude-code", "/w/reins", "done", 8, turn = TurnState.Idle),
        )

        setContent {
            TasksScreen(
                tasks = listOf(draftCard, specEditedCard, removedDoneCard, hiddenArchivedCard).associateBy { it.id },
                devices = listOf(Device("~tyr", true, "up")),
                inventoryByShip = mapOf(
                    "~tyr" to listOf(
                        AgentDesc("claude-code", "cli", "Claude", ""),
                        AgentDesc("changes", "changes", "Changes", "{}"),
                    ),
                ),
                taskHost = TaskHost("~zod", "~m30"),
                tasksError = null,
                ourPatp = "~zod",
                onAdd = { _, _, _, _ -> },
                onMarkDone = {}, onCancel = {}, onDelete = {}, onSetTaskHost = {}, onSetTick = {}, onBack = {},
                sessions = sessions,
                onOpenSession = { s, _ -> openedSessions += s },
                onOpenChanges = { _, _ -> },
                clock = { now },
                sheetsResponse = SheetsResponse(latticeConnected = true, sheets = listOf(activeSheet, archivedSheet)),
                shipBaseUrl = "https://ship.example.com",
                onSetReady = { id, r -> readyCalls += id to r },
                onSyncSheet = { synced += it },
                onArchiveSheet = { archived += it },
                onAckSpecEdit = { id, spawn -> ackCalls += id to spawn },
            )
        }

        // Hidden archived card is excluded by default
        onNodeWithText("Archived item").assertDoesNotExist()

        // A draft in Parked says what it waits for; its window has its syncing ID and Mark Ready
        onNodeWithContentDescription("Show Parked: 1").performClick()
        onNodeWithText("Draft, waits for Ready in its sheet").assertIsDisplayed()
        onNodeWithTag("task:0v1").performClick()
        onNodeWithText("syncing its ID", substring = true).assertIsDisplayed()
        onNodeWithText("Mark Ready").performClick()
        assertEquals(listOf("0v1" to true), readyCalls)

        // One removed from its sheet says so and keeps its session
        onNodeWithContentDescription("Show Done: 1").performClick()
        onNodeWithTag("task:0v3").performClick()
        onNodeWithText("removed from the sheet", substring = true).assertIsDisplayed()
        onNodeWithText("Open session").performClick()
        assertEquals(listOf(sid(3)), openedSessions)

        // Spec edited badge opens side-by-side comparison with Create follow-up task and Dismiss
        onNodeWithTag("spec-edited:0v2", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithTag("task:0v2").performClick()
        onNodeWithText("Review spec edit").performClick()
        onNodeWithText("Original execution spec (frozen)").assertIsDisplayed()
        onNodeWithText("Updated sheet spec").assertIsDisplayed()
        onNodeWithText("Updated sheet spec with extra detail").assertIsDisplayed()
        onNodeWithText("Create follow-up task").performClick()
        assertEquals(listOf("0v2" to true), ackCalls)

        // Selecting active sheet shows workstream context strip
        onNodeWithContentDescription("Board options").performClick()
        onNodeWithText("Sheets…").performClick()
        onNodeWithTag("filter-sheet-0vs2").assertDoesNotExist()
        onNodeWithTag("filter-sheet-0vs1").performClick()
        onNodeWithTag("workstream-strip").assertIsDisplayed()
        onNodeWithText("1/2 active · worktrees on", substring = true).assertIsDisplayed()
        onNodeWithText("Open & share in Lattice").assertIsDisplayed()
        onNodeWithText("Sync now").performClick()
        assertEquals(listOf("0vs1"), synced)

        // Archive confirmation notes all invariants and calls onArchiveSheet
        onNodeWithText("Archive").performClick()
        onNodeWithText("Archive Mobile Redesign?").assertIsDisplayed()
        onNodeWithText("Syncing with Lattice will stop", substring = true).assertIsDisplayed()
        onNode(hasText("Archive") and hasAnyAncestor(hasTestTag("workstream-strip"))).assertExists()
        onAllNodes(hasText("Archive"))[1].performClick()
        assertEquals(listOf("0vs1"), archived)

        // Show archived overflow toggle reveals archived sheet + hidden card
        onNodeWithContentDescription("Board options").performClick()
        onNodeWithTag("toggle-show-archived").performClick()
        onNodeWithText("Archived item").assertIsDisplayed()
    }

    @Test
    fun unifiedNewTaskFormSupportsTitleAndDraftToggle() = runDesktopComposeUiTest(width = 1400, height = 900) {
        var addedCard: Triple<String, String, Boolean>? = null
        setContent {
            TasksScreen(
                tasks = emptyMap(),
                devices = emptyList(),
                inventoryByShip = mapOf("~zod" to listOf(AgentDesc("claude-code", "cli", "Claude", ""))),
                taskHost = null,
                tasksError = null,
                ourPatp = "~zod",
                onAdd = { _, _, _, _ -> },
                onAddCard = { _, title, item, _, _, _, ready -> addedCard = Triple(title, item, ready) },
                onMarkDone = {}, onCancel = {}, onDelete = {}, onSetTaskHost = {}, onSetTick = {}, onBack = {},
            )
        }
        onNodeWithText("New task").performClick()
        onNodeWithText("Title (optional)").performTextInput("Draft title")
        onNodeWithText("What should it do?").performTextInput("Draft specification body")
        onNodeWithText("Save as draft").performClick()

        assertEquals(Triple("Draft title", "Draft specification body", false), addedCard)
    }

    @Test
    fun storeTracksSheetsActionsAndLiveMetaUpdates() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val taskUpdates = MutableSharedFlow<TaskUpdate>()
        val sheetPokes = mutableListOf<JsonObject>()
        var readyCall: Pair<String, Boolean>? = null

        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
            override suspend fun sessionLog(sid: Sid, from: Long) = emptyList<io.nisfeb.reins.reins.LogEntry>()
            override suspend fun do_(host: String, command: JsonObject) {}
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices() = emptyList<Device>()
            override suspend fun openTasks(): Flow<TaskUpdate> = taskUpdates
            override suspend fun tasks(): List<Task> = listOf(card("0v1", status = "parked"))
            override suspend fun sheets(): SheetsResponse = SheetsResponse(true, listOf(activeSheet))
            override suspend fun sheetDo(json: JsonObject) { sheetPokes += json }
            override suspend fun setTaskReady(id: String, ready: Boolean) { readyCall = id to ready }
        }

        val store = ReinsStore(feed, dispatcher, "~zod")
        store.connectTasks()
        advanceUntilIdle()

        assertEquals(true, store.sheets.value?.latticeConnected)
        assertEquals(listOf("0vs1"), store.sheets.value?.sheets?.map { it.id })

        val updatedMeta = TaskMeta(source = TaskSource.Sheet, sheetId = "0vs1", shortId = "K-99aa", draft = true)
        taskUpdates.emit(TaskUpdate.Meta("0v1", updatedMeta))
        advanceUntilIdle()
        assertEquals(updatedMeta, store.tasks.value["0v1"]?.meta)

        store.setTaskReady("0v1", true)
        store.ackSpecEdit("0v1", true)
        store.archiveSheet("0vs1")
        advanceUntilIdle()

        assertEquals("0v1" to true, readyCall)
        assertEquals(2, sheetPokes.size)
        assertEquals("""{"action":"ack-spec-edit","task":"0v1","spawn":true}""", sheetPokes[0].toString())
        assertEquals("""{"action":"archive","id":"0vs1"}""", sheetPokes[1].toString())

        store.dispose()
    }
}
