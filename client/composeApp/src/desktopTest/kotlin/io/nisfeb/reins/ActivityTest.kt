package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.activityLine
import io.nisfeb.reins.ui.alsoLine
import io.nisfeb.reins.ui.fmtElapsed
import io.nisfeb.reins.ui.inFlightTurn
import io.nisfeb.reins.ui.showActivity
import io.nisfeb.reins.ui.subagentStart
import io.nisfeb.reins.ui.subagentStartOf
import io.nisfeb.reins.ui.workingTimes
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ActivityTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun user(t: String) = SessionEvent.Output(OutputContent.User(t))
    private fun text(t: String) = SessionEvent.Output(OutputContent.Text(t))
    private val turnDone = SessionEvent.Status("running", "turn done")

    @Test
    fun elapsed() {
        assertEquals("0:00", fmtElapsed(0))
        assertEquals("0:42", fmtElapsed(42_999))
        assertEquals("3:15", fmtElapsed(195_000))
        assertEquals("1:02:07", fmtElapsed(3_727_000))
        assertEquals("0:00", fmtElapsed(-5))
    }

    @Test
    fun aSubagentStartedWhenFirstSeenLessWhatItHadRun() {
        assertEquals(1_000L, subagentStart(seenAt = 1_000, durationMs = null))
        assertEquals(400L, subagentStart(seenAt = 1_000, durationMs = 600))
    }

    @Test
    fun aTurnIsInFlightFromItsUserTurnToItsEnd() {
        assertNull(inFlightTurn(emptyList()))
        assertEquals(1L, inFlightTurn(listOf(0L to turnDone, 1L to user("go"), 2L to text("on it"))))
        assertNull(inFlightTurn(listOf(1L to user("go"), 2L to text("ok"), 3L to turnDone)))
        assertEquals(4L, inFlightTurn(listOf(1L to user("a"), 3L to turnDone, 4L to user("b"))))
    }

    @Test
    fun shownWhileRunningWithNoPrompt() {
        assertTrue(showActivity(inFlight = true, status = "running", prompt = false))
        assertFalse(showActivity(inFlight = true, status = "running", prompt = true))
        assertFalse(showActivity(inFlight = false, status = "running", prompt = false))
        assertFalse(showActivity(inFlight = true, status = "done", prompt = false))
    }

    @Test
    fun theStatusLineSaysWhatItDoesForHowLongAndWhenItHasGoneQuiet() {
        assertEquals("Working, 5s", activityLine(null, 5_000, 1_000))
        assertEquals("Running gradlew, 2m 14s", activityLine("running gradlew", 134_000, 3_000))
        assertEquals("Working, 2m 14s, no output for 45s", activityLine("", 134_000, 45_000))
        assertEquals("2 agents, 1 queued", alsoLine(2, 1))
        assertEquals("1 agent", alsoLine(1, 0))
        assertEquals("", alsoLine(0, 0))
    }

    @Test
    fun theCounterAdvancesWithTheClock() = runComposeUiTest {
        mainClock.autoAdvance = false
        var state by mutableStateOf(SessionUiState(
            status = "running",
            log = listOf(0L to user("go"), 1L to text("thinking"),
                2L to SessionEvent.Output(OutputContent.Subagent("a1", "general", "dig", "running", "reading"))),
        ))
        setContent {
            SessionScreen(
                title = "t", state = state, onSend = {}, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {}, clock = { mainClock.currentTime },
            )
        }
        mainClock.advanceTimeByFrame()
        onNodeWithText("Thinking, 0s", substring = true).performClick()   // unfolds the agents
        mainClock.advanceTimeBy(100)
        onNodeWithText("Thinking, 0s", substring = true).assertExists()
        onNodeWithText("General: dig, reading, 0s", substring = true).assertExists()
        mainClock.advanceTimeBy(3_000)
        onNodeWithText("Thinking, 3s", substring = true).assertExists()
        onNodeWithText("General: dig, reading, 3s", substring = true).assertExists()
        mainClock.advanceTimeBy(20_000)
        onNodeWithText("Thinking, 23s, no output for 23s", substring = true).assertExists()
        // the turn ends: the row goes
        state = state.copy(log = state.log + (3L to turnDone))
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("Thinking", substring = true).assertDoesNotExist()
    }

    @Test
    fun theCounterRunsFromTheShipsTimesNotWhenThisDeviceSawThem() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            SessionScreen(
                title = "t", state = SessionUiState(status = "running",
                    log = listOf(0L to user("go"), 1L to text("thinking"), 2L to SessionEvent.Output(OutputContent.Raw("""{"account":"b"}"""))),
                    stamps = mapOf(0L to 1_000_000L, 1L to 1_055_000L, 2L to 1_055_000L)),
                onSend = {}, onAnswerPermission = { _, _ -> }, onEnd = {}, onBack = {},
                knownAt = { 1_059_000L }, activeAt = 1_055_000L, clock = { 1_060_000L },
            )
        }
        mainClock.advanceTimeByFrame()
        onNodeWithText("1m", substring = true).assertExists()
        // the account a run went on with is told by its note, not as JSON
        onNodeWithText("account\"", substring = true).assertDoesNotExist()
    }

    @Test
    fun reopeningKeepsTheTurnsStartAndLastOutput() {
        // known from the log: the turn when this client first saw it, the output when it came
        assertEquals(1_000L to 5_000L, workingTimes(turnSeenAt = 1_000, sentAt = null, outputSeenAt = 5_000, activeAt = null, opened = 9_000).let { it.turnStartAt to it.lastOutputAt })
        // sent from here before it was logged: the send is earlier
        assertEquals(800L, workingTimes(turnSeenAt = 1_000, sentAt = 800, outputSeenAt = null, activeAt = null, opened = 9_000).turnStartAt)
        // nothing seen live (a reopen after a restart): the session's last
        // activity bounds both, never the moment the screen opened
        val cold = workingTimes(turnSeenAt = null, sentAt = null, outputSeenAt = null, activeAt = 4_000, opened = 9_000)
        assertEquals(4_000L, cold.turnStartAt)
        assertEquals(4_000L, cold.lastOutputAt)
        // the ship's last activity is newer than any output seen here
        assertEquals(6_000L, workingTimes(turnSeenAt = 1_000, sentAt = null, outputSeenAt = 5_000, activeAt = 6_000, opened = 9_000).lastOutputAt)
        // knowing nothing at all, the screen's opening is all there is
        assertEquals(9_000L, workingTimes(null, null, null, null, opened = 9_000).turnStartAt)
    }

    @Test
    fun aSubagentsStartIsTheHostsWhenItSaysElseFirstSightKept() {
        val seen = HashMap<String, Long>()
        val withStart = OutputContent.Subagent("a1", "general", "dig", "running", "", durationMs = 5_000, startedAt = 1_000)
        assertEquals(1_000L, subagentStartOf(withStart, seen, now = 99_000))
        assertTrue(seen.isEmpty())                                   // nothing to remember
        val old = OutputContent.Subagent("a2", "general", "dig", "running", "", durationMs = 5_000)
        assertEquals(95_000L, subagentStartOf(old, seen, now = 100_000))
        // asked again later (the screen built again): the first answer stands
        assertEquals(95_000L, subagentStartOf(old.copy(durationMs = 40_000), seen, now = 200_000))
    }

    @Test
    fun theStartedAtFieldParses() {
        val content = """{"subagent":{"id":"a1","type":"Explore","description":"d","status":"running","activity":"","startedAt":1792182648026}}"""
        val e = io.nisfeb.reins.reins.parseEvent(kotlinx.serialization.json.buildJsonObject {
            put("type", kotlinx.serialization.json.JsonPrimitive("output")); put("content", kotlinx.serialization.json.JsonPrimitive(content))
        })
        assertEquals(1792182648026L, ((e as SessionEvent.Output).content as OutputContent.Subagent).startedAt)
    }

    @Test
    fun aSubagentsTimerCountsFromTheHostsStartNotFromWhenTheScreenOpened() = runComposeUiTest {
        mainClock.autoAdvance = false
        val now0 = mainClock.currentTime
        // it started on the host 90 s before this screen first opens
        val state = SessionUiState(status = "running", log = listOf(0L to user("go"),
            1L to SessionEvent.Output(OutputContent.Subagent("a1", "general", "dig", "running", "reading", startedAt = now0 - 90_000))))
        var shown by mutableStateOf(true)
        setContent {
            if (shown) SessionScreen(title = "t", state = state, onSend = {}, onAnswerPermission = { _, _ -> },
                onEnd = {}, onBack = {}, clock = { mainClock.currentTime })
        }
        mainClock.advanceTimeByFrame()
        onNodeWithText("1 agent", substring = true).performClick()
        mainClock.advanceTimeByFrame()
        onNodeWithText("General: dig, reading, 1m 30s", substring = true).assertExists()
        // switched away for 20 s and back: a fresh screen, the count goes on
        shown = false; mainClock.advanceTimeBy(20_000)
        shown = true; mainClock.advanceTimeByFrame(); mainClock.advanceTimeByFrame()
        onNodeWithText("1 agent", substring = true).performClick()
        mainClock.advanceTimeByFrame()
        onNodeWithText("General: dig, reading, 1m 50s", substring = true).assertExists()
    }
}

