package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.ui.FollowEvent
import io.nisfeb.reins.ui.followAfter
import io.nisfeb.reins.ui.scrollsToEnd
import kotlin.test.assertEquals
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * A burst of output must leave the view pinned to the bottom: the
 * auto-scroll that one event starts can be cut short by the next, and
 * that must not count as the user scrolling away.
 */
@OptIn(ExperimentalTestApi::class)
class FollowTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun text(i: Int) = SessionEvent.Output(OutputContent.Text("line $i " + "word ".repeat(30)))

    @Test
    fun aBurstOfOutputStaysFollowed() = runComposeUiTest {
        var state by mutableStateOf(SessionUiState(log = (0 until 40).map { it.toLong() to text(it) }))
        setContent { SessionScreen("t", state, {}, { _, _ -> }, {}, {}) }
        waitForIdle()
        mainClock.autoAdvance = false
        for (i in 40 until 60) {
            state = state.copy(log = state.log + (i.toLong() to text(i)))
            mainClock.advanceTimeByFrame()
        }
        state = state.copy(log = state.log + (60L to SessionEvent.Output(OutputContent.Text("the very end"))))
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("the very end").assertIsDisplayed()
    }

    @Test
    fun answeringATallPromptThenABurstStaysFollowed() = runComposeUiTest {
        val big = """{"questions":[{"question":"What's goofy about the legend?","header":"Legend","options":[""" +
            (1..4).joinToString(",") { """{"label":"Option $it","description":"${"words ".repeat(40)}"}""" } + """],"multiSelect":true}]}"""
        val req = SessionEvent.PermissionRequest("perm-1", "AskUserQuestion", big)
        val base = (0 until 30).map { it.toLong() to text(it) } + (30L to req)
        var state by mutableStateOf(SessionUiState(log = base, pendingPermission = req))
        setContent {
            SessionScreen("t", state, {}, { _, _ -> state = state.copy(pendingPermission = null) }, {}, {})
        }
        waitForIdle()
        onNodeWithText("allow", substring = true).performClick()
        waitForIdle()
        state = state.copy(log = state.log + (31L to SessionEvent.Output(OutputContent.ToolResult("t", true, "no answer", false))))
        state = state.copy(log = state.log + (32L to SessionEvent.Output(OutputContent.Text("No answer — I'll make the safe, minimal tidy: " + "x ".repeat(80)))))
        waitForIdle()
        for (i in 33 until 45) { state = state.copy(log = state.log + (i.toLong() to text(i))) }
        state = state.copy(log = state.log + (45L to SessionEvent.Output(OutputContent.Text("the very end"))))
        waitForIdle()
        onNodeWithText("the very end").assertIsDisplayed()
    }

    @Test
    fun followingSurvivesResizesAndOnlyAUserScrollChangesIt() {
        assertEquals(true, followAfter(true, FollowEvent.ViewportResized))
        assertEquals(false, followAfter(false, FollowEvent.ViewportResized))
        assertEquals(true, followAfter(true, FollowEvent.AutoScrollSettled(atEnd = false)))   // never unpins
        assertEquals(false, followAfter(true, FollowEvent.UserScrollSettled(atEnd = false)))
        assertEquals(true, followAfter(false, FollowEvent.UserScrollSettled(atEnd = true)))
        assertEquals(true, scrollsToEnd(true, FollowEvent.ViewportResized))
        assertEquals(false, scrollsToEnd(false, FollowEvent.ViewportResized))
    }

    @Test
    fun shrinkingTheViewportKeepsTheLastLineVisible() = runComposeUiTest {
        var height by mutableStateOf(800.dp)
        val state = SessionUiState(log = (0 until 40).map { it.toLong() to text(it) } +
            (40L to SessionEvent.Output(OutputContent.Text("the very end"))))
        setContent { Box(Modifier.height(height)) { SessionScreen("t", state, {}, { _, _ -> }, {}, {}) } }
        waitForIdle()
        onNodeWithText("the very end").assertIsDisplayed()
        height = 400.dp     // the keyboard comes up
        waitForIdle()
        onNodeWithText("the very end").assertIsDisplayed()
        height = 800.dp     // and goes down
        waitForIdle()
        height = 300.dp
        waitForIdle()
        onNodeWithText("the very end").assertIsDisplayed()
    }

    @Test
    fun aUserScrollUpStopsFollowingAndResizesDoNotJump() = runComposeUiTest {
        var height by mutableStateOf(800.dp)
        var state by mutableStateOf(SessionUiState(log = (0 until 40).map { it.toLong() to text(it) }))
        setContent { Box(Modifier.height(height)) { SessionScreen("t", state, {}, { _, _ -> }, {}, {}) } }
        waitForIdle()
        onNode(hasScrollAction()).performTouchInput { swipeDown(durationMillis = 300) }
        waitForIdle()
        height = 400.dp
        state = state.copy(log = state.log + (40L to SessionEvent.Output(OutputContent.Text("the very end"))))
        waitForIdle()
        onNodeWithText("↓ new output").assertIsDisplayed()
        onNodeWithText("the very end").assertDoesNotExist()   // off screen, so not even composed
    }

    @Test
    fun reopeningASessionLandsOnTheLastLine() = runComposeUiTest {
        var showing by mutableStateOf(true)
        var state by mutableStateOf(SessionUiState(log = (0 until 60).map { it.toLong() to text(it) } +
            (60L to SessionEvent.Output(OutputContent.Text("the very end")))))
        setContent {
            if (showing) SessionScreen("t", state, {}, { _, _ -> }, {}, {})
            else androidx.compose.material3.Text("home")
        }
        waitForIdle()
        onNodeWithText("the very end").assertIsDisplayed()
        showing = false     // back
        waitForIdle()
        showing = true      // and in again
        waitForIdle()
        onNodeWithText("the very end").assertIsDisplayed()
    }

    @Test
    fun aLogArrivingInChunksAfterOpeningLandsOnTheLastLine() = runComposeUiTest {
        var state by mutableStateOf(SessionUiState())
        setContent { SessionScreen("t", state, {}, { _, _ -> }, {}, {}) }
        waitForIdle()
        // the backfill lands in chunks
        for (chunk in 0 until 6) {
            state = state.copy(log = state.log + (chunk * 10 until chunk * 10 + 10).map { it.toLong() to text(it) })
            waitForIdle()
        }
        state = state.copy(log = state.log + (60L to SessionEvent.Output(OutputContent.Text("the very end"))))
        waitForIdle()
        onNodeWithText("the very end").assertIsDisplayed()
    }

    @Test
    fun aTapOnTheTranscriptIsNotAScroll() = runComposeUiTest {
        var height by mutableStateOf(800.dp)
        var state by mutableStateOf(SessionUiState(log = (0 until 40).map { it.toLong() to text(it) }))
        setContent { Box(Modifier.height(height)) { SessionScreen("t", state, {}, { _, _ -> }, {}, {}) } }
        waitForIdle()
        // a press that never moves, then a drag that cannot move (already at the end)
        onNode(hasScrollAction()).performTouchInput { down(center); up() }
        onNode(hasScrollAction()).performTouchInput { swipeUp(durationMillis = 200) }
        waitForIdle()
        state = state.copy(log = state.log + (40L to SessionEvent.Output(OutputContent.Text("the very end"))))
        height = 400.dp
        waitForIdle()
        onNodeWithText("the very end").assertIsDisplayed()
    }
}
