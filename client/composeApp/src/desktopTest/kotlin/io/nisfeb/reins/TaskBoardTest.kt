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
import io.nisfeb.reins.ui.columnAge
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
        for (s in listOf("done", "failed", "killed")) assertEquals(BoardColumn.Review, taskColumn(task(1), session(1, s)))
        // a finished session asks nothing more, whatever it last raised
        assertEquals(BoardColumn.Review, taskColumn(task(1), session(1, "failed", attention = "turn failed")))
        // unbound, but it left a result since its last prompt: it stopped
        val r = TaskResult("failed", "no", now - 60, null)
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
        assertEquals("review 12m", columnAge(BoardColumn.Review, now, now - 12 * 60))
        assertEquals("needs you now", columnAge(BoardColumn.NeedsYou, now, now + 20))   // a clock a little behind
        assertEquals("queued", columnAge(BoardColumn.Queued, now, null))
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
        assertEquals(sid(9), taskBoard(listOf(task(1, bound = false, result = r)), emptyMap())[BoardColumn.Review]!![0].opens)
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

    @Test
    fun wideEveryColumnShowsItsCardsAndCount() = runDesktopComposeUiTest(width = 1600, height = 900) {
        board()
        inColumn(BoardColumn.Queued, "write the docs").assertIsDisplayed()
        inColumn(BoardColumn.Working, "fix the build").assertIsDisplayed()
        inColumn(BoardColumn.NeedsYou, "pick a branch").assertIsDisplayed()
        inColumn(BoardColumn.Review, "ship the screen").assertIsDisplayed()
        inColumn(BoardColumn.Done, "old chore").assertIsDisplayed()
        inColumn(BoardColumn.Done, "dropped idea").assertIsDisplayed()
        inColumn(BoardColumn.Done, "cancelled · 1").assertIsDisplayed()
        for (c in BoardColumn.entries) onNodeWithContentDescription("${c.label}: ${if (c == BoardColumn.Done) 2 else 1}").assertIsDisplayed()
        // a card says why it asks, how long it has stood there, and what its agent last wrote
        inColumn(BoardColumn.NeedsYou, "main or dev?").assertIsDisplayed()
        inColumn(BoardColumn.NeedsYou, "needs you 3m").assertIsDisplayed()
        inColumn(BoardColumn.Review, "review 12m").assertIsDisplayed()
        inColumn(BoardColumn.Review, "Ready for a look.").assertIsDisplayed()
        inColumn(BoardColumn.Review, "~tyr · ${io.nisfeb.reins.reins.modelLabel("opus")}").assertIsDisplayed()
        // the host stays in view in a line; its controls wait behind the gear
        onNodeWithText("host ~zod · armed · tick ~m30", substring = true).assertIsDisplayed()
        onNodeWithText("Set tick").assertDoesNotExist()
        onNodeWithText("Add task").assertDoesNotExist()
    }

    @Test
    fun eachColumnOffersItsActions() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val calls = board()
        inColumn(BoardColumn.Queued, "Run now").performClick()
        assertEquals(listOf("0v1"), calls.ran)
        inColumn(BoardColumn.Queued, "Delete").assertIsDisplayed()
        inColumn(BoardColumn.Working, "Open session").performClick()
        inColumn(BoardColumn.NeedsYou, "Open session").performClick()
        inColumn(BoardColumn.Review, "Open session").performClick()
        assertEquals(listOf(sid(2), sid(3), sid(4)), calls.opened)
        inColumn(BoardColumn.Review, "Open changes").performClick()
        assertEquals(listOf(sid(4)), calls.changes)
        inColumn(BoardColumn.Review, "Run again").performClick()
        assertEquals(listOf("0v1", "0v4"), calls.ran)
        inColumn(BoardColumn.Review, "Mark done").performClick()
        assertEquals(listOf("0v4"), calls.done)
        // Done: the done one's Delete comes first
        onAllNodes(hasText("Delete") and hasAnyAncestor(hasTestTag("board-Done")))[0].performClick()
        assertEquals(listOf("0v5"), calls.deleted)
        // what a column leaves out is in the card's menu: a working task can still be cancelled
        onNode(androidx.compose.ui.test.hasContentDescription("Task actions") and hasAnyAncestor(hasTestTag("board-Working"))).performClick()
        onNodeWithText("Cancel").performClick()
        assertEquals(listOf("0v2"), calls.cancelled)
        // and parked; a parked one resumes from its card
        onNode(androidx.compose.ui.test.hasContentDescription("Task actions") and hasAnyAncestor(hasTestTag("board-Working"))).performClick()
        onNodeWithText("Park").performClick()
        assertEquals(listOf("0v2"), calls.parked)
        inColumn(BoardColumn.Parked, "Resume").performClick()
        assertEquals(listOf("0v7"), calls.resumed)
    }

    @Test
    fun theFormAndTheHostControlOpenBesideTheBoard() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val calls = board()
        onNodeWithText("+ New task").performClick()
        onNodeWithText("Add task").assertIsDisplayed()
        inColumn(BoardColumn.Review, "ship the screen").assertIsDisplayed()   // wide: the board stays
        onNodeWithText("Close").performClick()
        onNodeWithText("Add task").assertDoesNotExist()
        onNodeWithContentDescription("Task host settings").performClick()
        onNodeWithText("Set tick").assertIsDisplayed()
        onNodeWithText("~zod ▾", substring = true).assertDoesNotExist()
        onNodeWithContentDescription("Task host settings").performClick()
        onNodeWithText("Set tick").assertDoesNotExist()
        assertNull(calls.host)
    }

    @Test
    fun theGroupChipsFilterTheBoard() = runDesktopComposeUiTest(width = 1600, height = 900) {
        board()
        onNodeWithTag("filter-project-brave/ads").performClick()
        onNodeWithText("old chore").assertIsDisplayed()
        onNodeWithText("ship the screen").assertDoesNotExist()
        onNodeWithContentDescription("Review: 0").assertIsDisplayed()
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
        onNodeWithText("Mark done").performClick()
        assertEquals(listOf("0v4"), calls.done)
        onNodeWithText("Done 2").performScrollTo().performClick()
        onNodeWithText("dropped idea").assertIsDisplayed()
        // the form takes the board's place, and gives it back
        onNodeWithText("+ New task").performClick()
        onNodeWithText("Add task").assertIsDisplayed()
        onNodeWithTag("board-Done").assertDoesNotExist()
        onNodeWithText("Close").performClick()
        onNodeWithTag("board-Done").assertIsDisplayed()
    }

    @Test
    fun anEmptyBoardSaysSo() = runComposeUiTest {
        board(tasks = emptyMap())
        onNodeWithText("No tasks yet").assertIsDisplayed()
        onNodeWithText("+ New task").assertIsDisplayed()
    }
}
