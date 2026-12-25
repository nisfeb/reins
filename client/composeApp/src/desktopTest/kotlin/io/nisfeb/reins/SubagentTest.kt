package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.fmtDuration
import io.nisfeb.reins.ui.runningSubagents
import io.nisfeb.reins.ui.subagentLine
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SubagentTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun sa(id: String, status: String, activity: String = "", ms: Long? = null, summary: String? = null) =
        OutputContent.Subagent(id, "Explore", "Find the bug", status, activity, null, ms, summary)

    @Test
    fun blockParses() {
        val ev = parseEvent(buildJsonObject { put("type", "output"); put("content",
            """{"subagent":{"id":"a1","type":"Explore","description":"Find the bug","status":"done","activity":"Grep TODO","tokens":1234,"durationMs":72000,"summary":"Found it"}}""") })
        assertEquals(SessionEvent.Output(OutputContent.Subagent("a1", "Explore", "Find the bug", "done", "Grep TODO", 1234, 72000, "Found it")), ev)
    }

    @Test
    fun theStripHoldsRunningSubagentsAtTheirLatest() {
        val log = listOf(
            0L to SessionEvent.Output(sa("a1", "running")),
            1L to SessionEvent.Output(sa("a2", "running")),
            2L to SessionEvent.Output(sa("a1", "running", "Grep TODO", 3000)),
            3L to SessionEvent.Output(sa("a2", "done", ms = 5000)),
        )
        assertEquals(listOf(sa("a1", "running", "Grep TODO", 3000)), runningSubagents(log))
    }

    @Test
    fun aHarnessRestartStopsTheSubagentsItLeftRunning() = runComposeUiTest {
        mainClock.autoAdvance = false
        val log = listOf(
            0L to SessionEvent.Output(sa("old", "running", "Grep TODO")),
            1L to SessionEvent.Status("orphaned", "harness disconnected"),
            2L to SessionEvent.Status("running", "re-attached"),
            3L to SessionEvent.Output(OutputContent.Note(
                "resumed after harness restart; the last turn was interrupted; send a message to continue")),
            4L to SessionEvent.Output(sa("new", "running", "Read it")),
        )
        // a dropped connection alone ends nothing
        assertEquals(listOf("old"), runningSubagents(log.take(3)).map { it.id })
        assertEquals(listOf("new"), runningSubagents(log).map { it.id })
        setContent { SessionScreen("t", SessionUiState(log = log, status = "running"), {}, { _, _ -> }, {}, {}) }
        mainClock.advanceTimeBy(500)
        onNodeWithText("Agent Explore: Find the bug, stopped").assertIsDisplayed()
        onNodeWithText("1 agent", substring = true).performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithText("Read it", substring = true).assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("Grep TODO", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun durationsAndLines() {
        assertEquals("12s", fmtDuration(12_400))
        assertEquals("1m 12s", fmtDuration(72_000))
        assertEquals("1h 2m", fmtDuration(3_720_000))
        assertEquals("Agent Explore: Find the bug, done in 1m 12s", subagentLine(sa("a1", "done", ms = 72_000)))
        assertEquals("Agent Explore: Find the bug, failed after 5s", subagentLine(sa("a1", "failed", ms = 5_000)))
        assertEquals("Agent Explore: Find the bug, stopped", subagentLine(sa("a1", "stopped")))
    }

    @Test
    fun runningShowsInTheStripAndFinishedFoldsToOneLine() = runComposeUiTest {
        // the strip's spinner and counter tick while a subagent runs
        mainClock.autoAdvance = false
        val log = listOf(
            0L to SessionEvent.Output(sa("a1", "running")),
            1L to SessionEvent.Output(sa("a1", "running", "Grep TODO", 3000)),
            2L to SessionEvent.Output(OutputContent.Subagent("b1", "Plan", "Draft it", "running", "", null, null, null)),
            3L to SessionEvent.Output(OutputContent.Subagent("b1", "Plan", "Draft it", "done", "", null, 72_000, "The plan is X")),
        )
        setContent { SessionScreen("t", SessionUiState(log = log, status = "running"), {}, { _, _ -> }, {}, {}) }
        mainClock.advanceTimeBy(500)
        onNodeWithText("1 agent", substring = true).performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithText("Explore", substring = true).assertIsDisplayed()
        onNodeWithText("Grep TODO", substring = true).assertIsDisplayed()
        onNodeWithText("Agent Plan: Draft it, done in 1m 12s").assertIsDisplayed()
        assertEquals(1, onAllNodesWithText("Draft it", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("The plan is X").fetchSemanticsNodes().size)
        onNodeWithText("Agent Plan: Draft it, done in 1m 12s").performClick()
        mainClock.advanceTimeBy(500)
        onNodeWithText("The plan is X").assertIsDisplayed()
    }

    @Test
    fun aFinishedSessionShowsNoStrip() = runComposeUiTest {
        val log = listOf(0L to SessionEvent.Output(sa("a1", "running", "Grep TODO")))
        setContent { SessionScreen("t", SessionUiState(log = log, status = "done"), {}, { _, _ -> }, {}, {}) }
        assertEquals(0, onAllNodesWithText("Grep TODO", substring = true).fetchSemanticsNodes().size)
    }
}
