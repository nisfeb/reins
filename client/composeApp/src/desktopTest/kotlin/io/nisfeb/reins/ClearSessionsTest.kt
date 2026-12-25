package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.adminForgetFinished
import io.nisfeb.reins.reins.forgetSession
import io.nisfeb.reins.reins.parseForgotten
import io.nisfeb.reins.reins.restartLabel
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.SessionsList
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ClearSessionsTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    // a fixed clock, for the rows and the list alike
    private val now = 1_790_000_000L
    private fun row(key: String, status: String, agent: String = "claude-code", title: String = "t-$key") =
        SessionSummary(Sid("~zod", key), "~zod", agent, "/w", status, 3, title = title, active = now)

    @Test
    fun wireShapes() {
        assertEquals("""{"action":"forget-session","sid":{"controller":"~zod","key":"0v1"}}""",
            forgetSession(Sid("~zod", "0v1")).toString())
        assertEquals("""{"action":"forget-finished"}""", adminForgetFinished(null).toString())
        assertEquals("""{"action":"forget-finished","olderThanDays":7}""", adminForgetFinished(7).toString())
        assertEquals(listOf(Sid("~zod", "0v1")),
            parseForgotten(Json.parseToJsonElement("""{"forgotten":[{"controller":"~zod","key":"0v1"}]}""")))
        assertEquals(emptyList(), parseForgotten(Json.parseToJsonElement("""{"other":1}""")))
    }

    @Test
    fun restartSaysWhatItWillDo() {
        assertEquals("Restart", restartLabel("claude-code", "done"))
        // an ACP agent resumes its conversation too; one that cannot starts afresh
        assertEquals("Restart", restartLabel("hermes", "killed"))
        assertEquals("Restart", restartLabel("antigravity", "done"))
        assertEquals("Start again", restartLabel("shell", "done"))
        assertEquals(null, restartLabel("claude-code", "running"))
        assertEquals(null, restartLabel("claude-code", "starting"))
        assertEquals("Restart", restartLabel("claude-code", "orphaned"))
    }

    @Test
    fun clearingARowWaitsForUndo() = runComposeUiTest {
        val cleared = mutableListOf<String>()
        setContent {
            SessionsList(listOf(row("0v1", "running"), row("0v2", "done")), {}, clock = { now },
                onClear = { cleared.add(it.sid.key) })
        }
        onNodeWithText("Finished").performClick()   // folded until asked for
        waitForIdle()
        mainClock.autoAdvance = false   // the undo window runs on the test clock
        onAllNodesWithContentDescription("Session actions")[0].performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithText("Clear").performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithText("t-0v2").assertDoesNotExist()
        onNodeWithText("Undo").performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithText("t-0v2").assertIsDisplayed()
        mainClock.advanceTimeBy(6_000)
        assertEquals(emptyList(), cleared)
        // again, and let it go
        onAllNodesWithContentDescription("Session actions")[0].performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithText("Clear").performClick()
        mainClock.advanceTimeBy(100)
        mainClock.advanceTimeBy(6_000)
        assertEquals(listOf("0v2"), cleared)
    }

    @Test
    fun liveRowsHaveNoActions() = runComposeUiTest {
        setContent { SessionsList(listOf(row("0v1", "running")), {}, clock = { now }) }
        assertEquals(0, onAllNodesWithContentDescription("Session actions").fetchSemanticsNodes().size)
    }

    @Test
    fun clearFinishedAsksFirst() = runComposeUiTest {
        var asked = 0
        setContent {
            SessionsList(listOf(row("0v1", "running"), row("0v2", "failed")), {}, clock = { now },
                onClearFinished = { asked++ })
        }
        onNodeWithContentDescription("Filter and tidy").performClick()
        onNodeWithText("Clear finished (1)").performClick()
        assertEquals(0, asked)
        onNodeWithText("Clear 1 finished session?", substring = true).assertIsDisplayed()
        onNodeWithText("Clear all").performClick()
        assertEquals(1, asked)
    }

    @Test
    fun aFinishedRowOffersRestartOrStartAgain() = runComposeUiTest {
        val restarted = mutableListOf<String>()
        setContent {
            SessionsList(listOf(row("0v2", "done"), row("0v3", "killed", agent = "shell")), {}, clock = { now },
                onRestart = { restarted.add(it.sid.key) })
        }
        onNodeWithText("Finished").performClick()   // folded until asked for
        onAllNodesWithContentDescription("Session actions")[0].performClick()
        onNodeWithText("Restart").performClick()
        onAllNodesWithContentDescription("Session actions")[1].performClick()
        onNodeWithText("Start again").performClick()
        assertEquals(listOf("0v2", "0v3"), restarted)
    }

    @Test
    fun aFinishedSessionScreenOffersRestart() = runComposeUiTest {
        var restarted = 0
        setContent {
            SessionScreen("t", SessionUiState(status = "done"), {}, { _, _ -> }, {}, {},
                restartLabel = "Restart", onRestart = { restarted++ })
        }
        onNodeWithText("Restart").performClick()
        assertEquals(1, restarted)
    }

    @Test
    fun anOrphanedOrUnreachableRowCanRestartButNotClear() = runComposeUiTest {
        setContent { SessionsList(listOf(row("0v4", "orphaned"), row("0v5", "unreachable")), {}, clock = { now }) }
        onAllNodesWithContentDescription("Session actions")[0].performClick()
        onNodeWithText("Restart").assertIsDisplayed()
        onNodeWithText("Clear").assertDoesNotExist()
    }

    @Test
    fun clearFinishedCountsOnlyWhatItClears() = runComposeUiTest {
        setContent { SessionsList(listOf(row("0v2", "done"), row("0v4", "orphaned")), {}, clock = { now }) }
        onNodeWithContentDescription("Filter and tidy").performClick()
        onNodeWithText("Clear finished (1)").performClick()
        onNodeWithText("Clear 1 finished session?", substring = true).assertIsDisplayed()
        onNodeWithText("Clear all").performClick()
        onNodeWithText("t-0v4").assertIsDisplayed()   // may come back: left listed
        onNodeWithText("t-0v2").assertDoesNotExist()
    }

    @Test
    fun leavingDuringTheUndoWindowClearsAtOnce() = runComposeUiTest {
        val cleared = mutableListOf<String>()
        var showing by androidx.compose.runtime.mutableStateOf(true)
        setContent {
            if (showing) SessionsList(listOf(row("0v2", "done")), {}, clock = { now }, onClear = { cleared.add(it.sid.key) })
        }
        onNodeWithText("Finished").performClick()   // folded until asked for
        waitForIdle()
        mainClock.autoAdvance = false
        onAllNodesWithContentDescription("Session actions")[0].performClick()
        mainClock.advanceTimeBy(100)
        onNodeWithText("Clear").performClick()
        mainClock.advanceTimeBy(100)
        showing = false
        mainClock.advanceTimeBy(100)
        assertEquals(listOf("0v2"), cleared)
    }
}
