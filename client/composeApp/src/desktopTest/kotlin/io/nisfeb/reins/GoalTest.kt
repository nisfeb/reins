package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.GoalView
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.SessionScreen
import androidx.compose.ui.test.assertTextEquals
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.goalChip
import io.nisfeb.reins.reins.goalOf
import io.nisfeb.reins.reins.goalText
import io.nisfeb.reins.reins.parseEvent
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class GoalTest {
    private fun note(text: String) = parseEvent(buildJsonObject {
        put("type", "output"); put("content", buildJsonObject { put("note", text) }.toString())
    })
    private fun log(vararg notes: String): List<Pair<Long, SessionEvent>> = notes.mapIndexed { i, n -> i.toLong() to note(n) }

    @Test fun noGoalWithoutNotes() = assertNull(goalOf(log("hello")))

    @Test fun setThenTurns() {
        val g = goalOf(log("goal set, up to 20 turns: make the tests pass", "goal, turn 3 of 20: run them again"))
        assertEquals(GoalView("make the tests pass", 3, 20, false), g)
        assertEquals("goal 3/20", goalChip(g!!))
    }

    @Test fun pausedThenCarriesOn() {
        val p = goalOf(log("goal set, up to 5 turns: x", "goal paused, needs you: which account?. Reply and it carries on"))
        assertEquals(true, p?.paused)
        assertEquals("goal paused", goalChip(p!!))
        assertEquals(false, goalOf(log("goal set, up to 5 turns: x", "goal paused, interrupted.", "goal, turn 2 of 5: go"))?.paused)
    }

    @Test fun overEndsIt() {
        for (end in listOf("goal done after 2 turns: ok", "goal stopped: its 5-turn budget is used up", "goal dropped"))
            assertNull(goalOf(log("goal set, up to 5 turns: x", end)), end)
    }

    @Test fun keptAcrossRestart() =
        assertEquals(GoalView("", 4, 9, true), goalOf(log("goal kept across the restart, paused at turn 4 of 9: /goal resume carries on")))

    @Test fun text() = assertEquals("/goal turns=7 ship it", goalText("  ship it ", 7))

    @Test fun headerShowsTheGoal() = runComposeUiTest {
        val st = SessionUiState(status = "running", log = log("goal set, up to 20 turns: x", "goal, turn 3 of 20: go"))
        setContent { SessionScreen("t", st, {}, { _, _ -> }, {}, {}) }
        onNodeWithTag("goalChip", useUnmergedTree = true).assertIsDisplayed().assertTextEquals("goal 3/20")
    }
}
