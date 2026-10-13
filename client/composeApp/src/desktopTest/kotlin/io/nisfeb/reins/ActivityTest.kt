package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.activityLine
import io.nisfeb.reins.ui.fmtElapsed
import io.nisfeb.reins.ui.inFlightTurn
import io.nisfeb.reins.ui.showActivity
import io.nisfeb.reins.ui.subagentStart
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
    fun theLineAddsLastOutputOnlyAfterQuiet() {
        assertEquals("working · 2:14", activityLine(134_000, 10_000))
        assertEquals("working · 2:14 · last output 45s ago", activityLine(134_000, 45_000))
        assertEquals("working · 5:00 · last output 1m30s ago", activityLine(300_000, 90_000))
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
        onNodeWithText("working · 0:00", substring = true).assertExists()
        onNodeWithText("dig · reading · 0:00", substring = true).assertExists()
        mainClock.advanceTimeBy(3_000)
        onNodeWithText("working · 0:03", substring = true).assertExists()
        onNodeWithText("dig · reading · 0:03", substring = true).assertExists()
        mainClock.advanceTimeBy(20_000)
        onNodeWithText("working · 0:23 · last output 23s ago", substring = true).assertExists()
        // the turn ends: the row goes
        state = state.copy(log = state.log + (3L to turnDone))
        mainClock.advanceTimeBy(1_000)
        onNodeWithText("working", substring = true).assertDoesNotExist()
    }
}
