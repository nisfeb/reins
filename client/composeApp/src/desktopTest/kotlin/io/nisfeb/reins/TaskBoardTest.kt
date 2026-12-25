package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.AgentDesc
import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.BoardColumn
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.Task
import io.nisfeb.reins.reins.TaskHost
import io.nisfeb.reins.reins.TaskResult
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.cardLine
import io.nisfeb.reins.reins.columnSince
import io.nisfeb.reins.reins.daToUnix
import io.nisfeb.reins.reins.firstColumn
import io.nisfeb.reins.reins.taskBoard
import io.nisfeb.reins.reins.taskColumn
import io.nisfeb.reins.reins.taskGroup
import io.nisfeb.reins.reins.taskGroups
import io.nisfeb.reins.ui.TasksScreen
import io.nisfeb.reins.reins.BoardCard
import io.nisfeb.reins.reins.MachineState
import io.nisfeb.reins.ui.cardSays
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The task board: each task's column, told from the task and its bound session. */
@OptIn(ExperimentalTestApi::class)
class TaskBoardTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val now = 1_790_000_000L
    private fun sid(n: Int) = Sid("~zod", "0v$n")
    private fun task(
        n: Int, item: String = "task $n", status: String = "open", bound: Boolean = true,
        project: String = "personal/reins", lastRun: Long? = null, result: TaskResult? = null,
    ) = Task("0v$n", project, item, Assignee("~tyr", "claude-code", "opus"), "/home/a/reins", status,
        "~2026.6.29", "~zod", null, sid(n).takeIf { bound }, lastRun = lastRun, result = result)
    private fun session(
        n: Int, status: String = "running", turn: TurnState? = null, attention: String? = null, active: Long = 0,
    ) = SessionSummary(sid(n), "~tyr", "claude-code", "/home/a/reins", status, 4, turn = turn,
        needsAttention = attention, active = active)

    @Test
    fun anOpenTaskWithoutASessionIsQueued() {
        assertEquals(BoardColumn.Queued, taskColumn(task(1, bound = false), null))
        // bound to a session this ship does not list: nothing live to show
        assertEquals(BoardColumn.Queued, taskColumn(task(1), null))
    }

    @Test
    fun aParkedTaskIsParkedWhateverItsSessionDoes() {
        assertEquals(BoardColumn.Parked, taskColumn(task(1, status = "parked", bound = false), null))
        assertEquals(BoardColumn.Parked, taskColumn(task(1, status = "parked"), session(1, turn = TurnState.Working), waiting = true))
    }

    @Test
    fun aSessionWithATurnInFlightIsWorking() {
        assertEquals(BoardColumn.Working, taskColumn(task(1), session(1, turn = TurnState.Working)))
        assertEquals(BoardColumn.Working, taskColumn(task(1), session(1, "starting")))
        // the ship does not know the turn (an older harness, one gone silent): still busy
        assertEquals(BoardColumn.Working, taskColumn(task(1), session(1)))
        assertEquals(BoardColumn.Working, taskColumn(task(1), session(1, turn = TurnState.Unknown)))
    }

    @Test
    fun aSessionThatAsksNeedsYou() {
        val working = session(1, turn = TurnState.Working)
        assertEquals(BoardColumn.NeedsYou, taskColumn(task(1), working, waiting = true))
        assertEquals(BoardColumn.NeedsYou, taskColumn(task(1), session(1, turn = TurnState.Idle, attention = "which branch?")))
        // one lost with its machine wants a human too
        assertEquals(BoardColumn.NeedsYou, taskColumn(task(1), session(1, "orphaned")))
        assertEquals(BoardColumn.NeedsYou, taskColumn(task(1), session(1, "unreachable")))
        // a blank reason is none
        assertEquals(BoardColumn.Working, taskColumn(task(1), working.copy(needsAttention = "")))
    }

    @Test
    fun anIdleOrFinishedSessionOfAnOpenTaskIsUpForReview() {
        assertEquals(BoardColumn.Review, taskColumn(task(1), session(1, turn = TurnState.Idle)))
        for (s in listOf("done", "killed")) assertEquals(BoardColumn.Review, taskColumn(task(1), session(1, s)))
        // a finished session asks nothing more, whatever it last raised
        assertEquals(BoardColumn.Review, taskColumn(task(1), session(1, "done", attention = "turn failed")))
        // one that failed needs a human
        assertEquals(BoardColumn.NeedsYou, taskColumn(task(1), session(1, "failed")))
        assertEquals(BoardColumn.NeedsYou, taskColumn(task(1, bound = false, result = TaskResult("failed", "no", now, null)), null))
        // unbound, but it left a result since its last prompt: it stopped
        val r = TaskResult("done", "ok", now - 60, null)
        assertEquals(BoardColumn.Review, taskColumn(task(1, bound = false, lastRun = now - 600, result = r), null))
        assertEquals(BoardColumn.Review, taskColumn(task(1, bound = false, result = r), null))
        // prompted again since: queued until its new session shows
        assertEquals(BoardColumn.Queued, taskColumn(task(1, bound = false, lastRun = now, result = r), null))
    }

    @Test
    fun aDoneOrCancelledTaskIsDoneWhateverItsSessionDoes() {
        assertEquals(BoardColumn.Done, taskColumn(task(1, status = "done"), session(1, turn = TurnState.Working), waiting = true))
        assertEquals(BoardColumn.Done, taskColumn(task(1, status = "cancelled"), null))
    }

    @Test
    fun sinceFollowsTheColumn() {
        val t = task(1, lastRun = now - 300, result = TaskResult("done", "ok", now - 100, null))
        val s = session(1, active = now - 40).copy(created = now - 900)
        assertEquals(daToUnix("~2026.6.29"), columnSince(t, BoardColumn.Queued, null))
        assertEquals(now - 300, columnSince(t, BoardColumn.Working, s))
        assertEquals(now - 900, columnSince(t.copy(lastRun = null), BoardColumn.Working, s))
        assertEquals(now - 40, columnSince(t, BoardColumn.NeedsYou, s))
        assertEquals(now - 40, columnSince(t, BoardColumn.Review, s))
        assertEquals(now - 100, columnSince(t, BoardColumn.Review, null))
        assertEquals(now - 100, columnSince(t, BoardColumn.Done, s))
        assertEquals(now - 300, columnSince(t.copy(result = null), BoardColumn.Done, null))
        assertNull(columnSince(task(1), BoardColumn.NeedsYou, session(1)))
    }

    @Test
    fun aCardSaysHowItStands() {
        fun says(col: BoardColumn, t: Task = task(1), s: SessionSummary? = null, line: String? = null, since: Long? = now - 720, next: Long? = null) =
            cardSays(BoardCard(t, col, s, s?.sid, since, line), now, next).text
        assertEquals("Asked you 12 min ago", says(BoardColumn.NeedsYou))
        assertEquals("Asked you just now", says(BoardColumn.NeedsYou, since = now + 20))   // a clock a little behind
        assertEquals("Failed: no network", says(BoardColumn.NeedsYou, s = session(1, "failed"), line = "no network"))
        assertEquals("Its machine does not answer", says(BoardColumn.NeedsYou, s = session(1, "unreachable")))
        assertEquals("Starts in 18 min", says(BoardColumn.Queued, next = now + 1_080))
        assertEquals("Next to start", says(BoardColumn.Queued, next = now - 5))
        assertEquals("Waits for Run now: nothing starts tasks", says(BoardColumn.Queued))
        assertEquals("Waits: ~tyr is paused", says(BoardColumn.Queued, task(1).copy(held = MachineState.Paused), next = now + 60))
        assertEquals("Running for 12 min", says(BoardColumn.Working))
        assertEquals("Just started", says(BoardColumn.Working, since = now))
        assertEquals("Tests pass.", says(BoardColumn.Review, line = "Tests pass."))
        assertEquals("Finished 12 min ago", says(BoardColumn.Review))
        assertEquals("Cancelled 12 min ago", says(BoardColumn.Done, task(1, status = "cancelled")))
    }

    @Test
    fun theLineIsTheReasonThenTheLastOutputThenTheResult() {
        val r = TaskResult("done", "**Fixed** the bug.\n\nAll tests pass.\n%%reins-task-done-0a1b2c%%", now, null)
        val t = task(1, result = r)
        val s = session(1, attention = "which branch?")
        assertEquals("which branch?", cardLine(t, BoardColumn.NeedsYou, s, "one\ntwo"))
        // waiting on a permission, with no reason raised: what it last said
        assertEquals("two", cardLine(t, BoardColumn.NeedsYou, session(1), "one\ntwo\n\n"))
        assertEquals("two", cardLine(t, BoardColumn.Review, s, "one\n*two*"))
        assertEquals("All tests pass.", cardLine(t, BoardColumn.Review, s, null))
        assertNull(cardLine(task(1), BoardColumn.Queued, null, null))
    }

    @Test
    fun groupsAreTheProjectsFirstPart() {
        assertEquals("personal", taskGroup(task(1)))
        assertEquals("a", taskGroup(task(1, project = "reins")))   // no root: the directory its own sits in
        assertEquals("other", taskGroup(task(1, project = "").copy(cwd = "")))
        val all = listOf(task(1), task(2), task(3, project = "brave/ads"))
        assertEquals(listOf("personal", "brave"), taskGroups(all))
        assertEquals(emptyList(), taskGroups(all.take(2)))   // one group needs no filter
    }

    @Test
    fun theBoardSortsFiltersAndCountsEveryColumn() {
        val tasks = listOf(
            task(1, bound = false),
            task(2), task(3), task(4, project = "brave/ads"),
            task(5, status = "cancelled", bound = false), task(6, status = "done", bound = false),
        )
        val sessions = listOf(session(2, turn = TurnState.Working), session(3, turn = TurnState.Idle, active = now - 10),
            session(4, turn = TurnState.Idle, active = now - 5)).associateBy { it.sid }
        val b = taskBoard(tasks, sessions, waiting = { it == sid(2) }, preview = { if (it == sid(3)) "said this" else null })
        assertEquals(BoardColumn.entries.toList(), b.keys.toList())
        assertEquals(listOf("0v1"), b[BoardColumn.Queued]!!.map { it.task.id })
        assertEquals(emptyList(), b[BoardColumn.Working])
        assertEquals(listOf("0v2"), b[BoardColumn.NeedsYou]!!.map { it.task.id })
        // the one that moved last first
        assertEquals(listOf("0v4", "0v3"), b[BoardColumn.Review]!!.map { it.task.id })
        assertEquals("said this", b[BoardColumn.Review]!![1].line)
        // done before cancelled
        assertEquals(listOf("0v6", "0v5"), b[BoardColumn.Done]!!.map { it.task.id })
        assertEquals(BoardColumn.NeedsYou, firstColumn(b))
        val brave = taskBoard(tasks, sessions, group = "brave")
        assertEquals(listOf("0v4"), brave.values.flatten().map { it.task.id })
        assertEquals(BoardColumn.Review, firstColumn(brave))
        assertEquals(BoardColumn.Queued, firstColumn(taskBoard(emptyList(), emptyMap())))
        // a result's session is what an unbound card opens
        val r = TaskResult("failed", "no", now, sid(9))
        assertEquals(sid(9), taskBoard(listOf(task(1, bound = false, result = r)), emptyMap())[BoardColumn.NeedsYou]!![0].opens)
    }

    // one task in every column, and a cancelled one
    private val tasks = listOf(
        task(1, "write the docs", bound = false),
        task(2, "fix the build"),
        task(3, "pick a branch"),
        task(4, "ship the screen"),
        task(5, "old chore", status = "done", bound = false, project = "brave/ads"),
        task(6, "dropped idea", status = "cancelled", bound = false),
        task(7, "later, maybe", status = "parked", bound = false),
    ).associateBy { it.id }
    private val sessions = listOf(
        session(2, turn = TurnState.Working),
        session(3, turn = TurnState.Idle, attention = "main or dev?", active = now - 180),
        session(4, turn = TurnState.Idle, active = now - 12 * 60),
    ).associateBy { it.sid }

    private class Calls {
        val opened = mutableListOf<Sid>(); val changes = mutableListOf<Sid>()
        val ran = mutableListOf<String>(); val done = mutableListOf<String>()
        val cancelled = mutableListOf<String>(); val deleted = mutableListOf<String>()
        val parked = mutableListOf<String>(); val resumed = mutableListOf<String>()
        var added: String? = null; var host: String? = null
    }

    private fun androidx.compose.ui.test.ComposeUiTest.board(calls: Calls = Calls(), tasks: Map<String, Task> = this@TaskBoardTest.tasks): Calls {
        setContent {
            TasksScreen(
                tasks = tasks, devices = emptyList(),
                inventoryByShip = mapOf(
                    "~zod" to listOf(AgentDesc("claude-code", "cli", "Claude", "")),
                    "~tyr" to listOf(AgentDesc("changes", "changes", "Session changes", "{}")),
                ),
                taskHost = TaskHost("~zod", "~m30"), tasksError = null, ourPatp = "~zod",
                onAdd = { _, item, _, _ -> calls.added = item },
                onMarkDone = { calls.done += it }, onCancel = { calls.cancelled += it }, onDelete = { calls.deleted += it },
                onPark = { calls.parked += it }, onResume = { calls.resumed += it },
                onSetTaskHost = { calls.host = it }, onSetTick = {}, onBack = {},
                sessions = sessions, onOpenSession = { s, _ -> calls.opened += s }, onRunNow = { calls.ran += it },
                clock = { now }, preview = { if (it == sid(4)) "Tests pass.\nReady for a look." else null },
                onOpenChanges = { s, _ -> calls.changes += s },
            )
        }
        return calls
    }

    private fun androidx.compose.ui.test.ComposeUiTest.inColumn(col: BoardColumn, text: String) =
        onNode(hasText(text) and hasAnyAncestor(hasTestTag("board-${col.name}")))

    private fun androidx.compose.ui.test.ComposeUiTest.act(id: String, label: String) {
        onNodeWithTag("task:$id").performClick()
        onNode(hasText(label) and hasAnyAncestor(hasTestTag("task-window"))).performScrollTo().performClick()
        waitForIdle()
    }

    @Test
    fun wideFourColumnsShowTheirCardsAndTheRestAreFolded() = runDesktopComposeUiTest(width = 1600, height = 900) {
        board()
        inColumn(BoardColumn.Queued, "write the docs").assertIsDisplayed()
        inColumn(BoardColumn.Working, "fix the build").assertIsDisplayed()
        inColumn(BoardColumn.NeedsYou, "pick a branch").assertIsDisplayed()
        inColumn(BoardColumn.Review, "ship the screen").assertIsDisplayed()
        for (c in listOf(BoardColumn.NeedsYou, BoardColumn.Queued, BoardColumn.Working, BoardColumn.Review))
            onNodeWithContentDescription("${c.label}: 1").assertIsDisplayed()
        onNodeWithTag("board-Done").assertDoesNotExist()
        onNodeWithContentDescription("Show Done: 2").performClick()
        inColumn(BoardColumn.Done, "old chore").assertIsDisplayed()
        inColumn(BoardColumn.Done, "dropped idea").assertIsDisplayed()
        // its heading folds it again
        onNodeWithContentDescription("Done: 2").performClick()
        onNodeWithTag("board-Done").assertDoesNotExist()
        onNodeWithContentDescription("Show Parked: 1").assertIsDisplayed()
        // a card says how long it has asked, or what its agent last wrote
        inColumn(BoardColumn.NeedsYou, "Asked you 3 min ago").assertIsDisplayed()
        inColumn(BoardColumn.Review, "Ready for a look.").assertIsDisplayed()
    }

    @Test
    fun aCardOpensAWindowWithItsActions() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val calls = board()
        onNodeWithTag("task:0v3").performClick()
        onNodeWithText("main or dev?").assertIsDisplayed()
        onNodeWithText("Close").performClick()
        onNodeWithTag("task-window").assertDoesNotExist()
        act("0v1", "Run now")
        onNodeWithTag("task-window").assertDoesNotExist()
        for (id in listOf("0v2", "0v3", "0v4")) act(id, "Open session")
        assertEquals(listOf(sid(2), sid(3), sid(4)), calls.opened)
        act("0v4", "Open changes")
        assertEquals(listOf(sid(4)), calls.changes)
        act("0v4", "Run again")
        assertEquals(listOf("0v1", "0v4"), calls.ran)
        act("0v4", "Mark done")
        assertEquals(listOf("0v4"), calls.done)
        act("0v2", "Cancel task")
        assertEquals(listOf("0v2"), calls.cancelled)
        act("0v2", "Park")
        assertEquals(listOf("0v2"), calls.parked)
        onNodeWithContentDescription("Show Parked: 1").performClick()
        act("0v7", "Resume")
        assertEquals(listOf("0v7"), calls.resumed)
        // deleting asks first
        onNodeWithTag("task:0v1").performClick()
        onNodeWithText("Delete").performClick()
        assertEquals(emptyList(), calls.deleted)
        onNodeWithText("Delete this task?").assertIsDisplayed()
        onNodeWithText("Delete").performClick()
        assertEquals(listOf("0v1"), calls.deleted)
    }

    @Test
    fun theFormAndHowTasksRunOpenOverTheBoard() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val calls = board()
        onNodeWithText("New task").performClick()
        onNodeWithText("Add to queue").assertIsDisplayed()
        onNodeWithText("Cancel").performClick()
        onNodeWithText("Add to queue").assertDoesNotExist()
        onNodeWithContentDescription("Board options").performClick()
        onNodeWithText("How tasks run…").performClick()
        onNodeWithText("~zod looks every 30 min", substring = true).assertIsDisplayed()
        onNodeWithText("Close").performClick()
        onNodeWithTag("task-host").assertDoesNotExist()
        assertNull(calls.host)
    }

    @Test
    fun theProjectPickFiltersTheBoard() = runDesktopComposeUiTest(width = 1600, height = 900) {
        board()
        onNodeWithTag("filter-project").performClick()
        onNodeWithTag("filter-project-brave/ads").performClick()
        onNodeWithText("ship the screen").assertDoesNotExist()
        onNodeWithContentDescription("Review: 0").assertIsDisplayed()
        onNodeWithContentDescription("Show Done: 1").assertIsDisplayed()
        onNodeWithTag("filter-project").performClick()
        onNodeWithTag("filter-project-all").performClick()
        onNodeWithText("ship the screen").assertIsDisplayed()
    }

    @Test
    fun narrowOneColumnShowsAtATimeBehindChips() = runDesktopComposeUiTest(width = 360, height = 800) {
        val calls = board()
        // it opens on the first column that wants a human
        onNodeWithText("Needs you 1").assertIsDisplayed()
        onNodeWithText("pick a branch").assertIsDisplayed()
        onNodeWithText("ship the screen").assertDoesNotExist()
        onNodeWithText("Review 1").performScrollTo().performClick()
        onNodeWithText("ship the screen").assertIsDisplayed()
        onNodeWithText("pick a branch").assertDoesNotExist()
        act("0v4", "Mark done")
        assertEquals(listOf("0v4"), calls.done)
        onNodeWithText("Done 2").performScrollTo().performClick()
        onNodeWithText("dropped idea").assertIsDisplayed()
    }

    @Test
    fun anEmptyBoardSaysSo() = runComposeUiTest {
        board(tasks = emptyMap())
        onNodeWithText("No tasks yet").assertIsDisplayed()
        onNodeWithText("New task").assertIsDisplayed()
    }
}
