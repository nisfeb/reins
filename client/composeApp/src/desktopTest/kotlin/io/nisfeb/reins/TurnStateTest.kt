package io.nisfeb.reins

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.DeviceInfo
import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.fleetPlan
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.reins.parseSessions
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.turnState
import io.nisfeb.reins.reins.withLiveTurns
import io.nisfeb.reins.reins.isWorking
import io.nisfeb.reins.reins.workingOn
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.SessionsList
import io.nisfeb.reins.ui.inFlightTurn
import io.nisfeb.reins.ui.sessionDetails
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class TurnStateTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun turn(w: Boolean?) = SessionEvent.Output(OutputContent.Turn(w))
    private fun summary(key: String, host: String, status: String = "running", turn: TurnState? = null) =
        SessionSummary(Sid("~zod", key), host, "claude-code", "/w", status, 3, title = "t-$key", turn = turn)

    @Test
    fun turnMarksAndTheShipsWordParse() {
        fun out(c: String) = parseEvent(buildJsonObject { put("type", "output"); put("content", c) })
        assertEquals(turn(true), out("""{"turn":"working"}"""))
        assertEquals(turn(false), out("""{"turn":"idle"}"""))
        assertEquals(turn(null), out("""{"turn":"unknown"}"""))
        val rows = parseSessions(Json.parseToJsonElement("""[
            {"sid":{"controller":"~zod","key":"0v1"},"host":"~dux","working":true},
            {"sid":{"controller":"~zod","key":"0v2"},"host":"~dux","working":false},
            {"sid":{"controller":"~zod","key":"0v3"},"host":"~dux","working":null},
            {"sid":{"controller":"~zod","key":"0v4"},"host":"~dux"}]"""))
        assertEquals(listOf(TurnState.Working, TurnState.Idle, null, null), rows.map { it.turn })
    }

    @Test
    fun theLastMarkSaysWhetherATurnIsInFlight() {
        val user = SessionEvent.Output(OutputContent.User("hi", 0))
        assertNull(turnState(listOf(0L to user)))
        assertEquals(TurnState.Working, turnState(listOf(0L to user, 1L to turn(true))))
        assertEquals(TurnState.Idle, turnState(listOf(0L to user, 1L to turn(true), 2L to turn(false))))
        // a turn the harness marked unknown (silent too long) is unknown again
        assertEquals(TurnState.Unknown, turnState(listOf(0L to user, 1L to turn(false), 2L to turn(null))))
        // the working row's turn ends at an idle mark too
        assertNull(inFlightTurn(listOf(0L to user, 1L to turn(true), 2L to turn(false))))
    }

    // the ship's list is only as new as its last fetch: a session it still
    // lists as working whose log has since marked the turn idle reads idle
    // everywhere, the sidebar and the pane's header and tab alike
    @Test
    fun aLiveMarkBeatsTheListsStaleTurn() {
        val s = summary("0v1.aaaaa", "~fus", turn = TurnState.Working)
        val t = summary("0v1.bbbbb", "~fus", turn = TurnState.Working)
        val idleLog = SessionUiState(log = listOf(0L to SessionEvent.Output(OutputContent.User("hi", 0)), 1L to turn(true), 2L to turn(false)))
        val live = withLiveTurns(listOf(s, t), mapOf(s.sid to idleLog))
        assertEquals(TurnState.Idle, live[0].turn)
        assertEquals(false, live[0].isWorking())
        // a session with no log here keeps the list's word
        assertEquals(true, live[1].isWorking())
    }

    // a message sent after the last mark is a turn under way, even when its
    // working mark never reached this client: the sidebar agrees with the
    // pane's working row, which reads the same log
    @Test
    fun aMessageSentAfterAnIdleMarkReadsWorking() {
        fun user(t: String) = SessionEvent.Output(OutputContent.User(t, 0))
        val missed = listOf(0L to user("hi"), 1L to turn(true), 2L to turn(false), 3L to user("again"))
        assertEquals(TurnState.Working, turnState(missed))
        val s = summary("0v1.aaaaa", "~fus", turn = TurnState.Idle)
        assertEquals(true, withLiveTurns(listOf(s), mapOf(s.sid to SessionUiState(log = missed)))[0].isWorking())
        // its turn ending, by a mark or the harness's turn-end status, settles it
        assertEquals(TurnState.Idle, turnState(missed + (4L to turn(false))))
        assertEquals(TurnState.Unknown, turnState(missed + (4L to turn(null))))
        assertEquals(TurnState.Idle, turnState(missed + (4L to SessionEvent.Status("running", "turn done"))))
        // before any mark (a driver that never marks turns) it stays unknown here
        assertNull(turnState(listOf(0L to user("hi"))))
        assertNull(turnState(emptyList()))
    }

    @Test
    fun onlyWorkingSessionsBlockAnUpdate() {
        val s = listOf(summary("0v1", "~dux", turn = TurnState.Idle), summary("0v2", "~dux", turn = TurnState.Working),
            summary("0v3", "~dux", turn = null), summary("0v4", "~dux", "done"), summary("0v5", "~bus", turn = TurnState.Idle))
        assertEquals(2, workingOn("~dux", s, emptyMap(), emptyMap()))   // working, and unknown taken as working
        // what this client saw live is newer than the ship's list
        assertEquals(1, workingOn("~dux", s, emptyMap(), mapOf(Sid("~zod", "0v2") to TurnState.Idle)))
        // a live unknown is its own state: a stale idle from the ship does not win
        assertEquals(3, workingOn("~dux", s, emptyMap(), mapOf(Sid("~zod", "0v1") to TurnState.Unknown)))
        assertEquals(0, workingOn("~bus", s, emptyMap(), emptyMap()))
        val hv = HarnessVersion("0.2.14", "aaa", 10)
        val info = DeviceInfo(listOf(Device("~bus", true, "up", protocol = 10, harnessVersion = hv),
            Device("~dux", true, "up", protocol = 10, harnessVersion = hv)), protocol = 10, selfHarness = hv)
        val plan = fleetPlan("~zod", info, s, emptyMap())
        assertEquals(0, plan.machines.first { it.ship == "~bus" }.running)
        assertEquals(2, plan.machines.first { it.ship == "~dux" }.running)
    }

    @Test
    fun theListAndDetailsGateTheSame() {
        // a starting session shows its turn state in both
        val starting = summary("0v1", "~dux", status = "starting", turn = TurnState.Working)
        assertEquals(true, io.nisfeb.reins.ui.sessionDetails(starting).endsWith("working"))
        val rows = sessionDetails(starting.sid, starting, null, null, emptyList(), "~zod", 0)
        assertEquals("working", rows.first { it.label == "Turn" }.value)
        val done = summary("0v2", "~dux", status = "done", turn = TurnState.Idle)
        assertEquals(false, io.nisfeb.reins.ui.sessionDetails(done).endsWith("idle"))
        assertEquals(null, sessionDetails(done.sid, done, null, null, emptyList(), "~zod", 0).firstOrNull { it.label == "Turn" })
    }

    @Test
    fun theListAndDetailsSayIdleOrWorking() = runComposeUiTest {
        setContent {
            SessionsList(listOf(summary("0v1", "~dux", turn = TurnState.Idle), summary("0v2", "~dux", turn = TurnState.Working),
                summary("0v3", "~dux", turn = TurnState.Unknown)), {})
        }
        // the sidebar groups by turn: a working turn under Working, idle and unknown under Idle
        onAllNodesWithText("Working", ignoreCase = true).onFirst().assertIsDisplayed()
        onAllNodesWithText("Idle", ignoreCase = true).onFirst().assertIsDisplayed()
    }

    @Test
    fun detailsSayTheTurnState() {
        val st = SessionUiState(status = "running", log = listOf(1L to turn(true)))
        val rows = sessionDetails(Sid("~zod", "0v1"), summary("0v1", "~dux", turn = TurnState.Idle), null, st, emptyList(), "~zod", 0)
        assertEquals("working", rows.first { it.label == "Turn" }.value)
        val idle = sessionDetails(Sid("~zod", "0v1"), summary("0v1", "~dux", turn = TurnState.Idle), null, null, emptyList(), "~zod", 0)
        assertEquals("idle", idle.first { it.label == "Turn" }.value)
        // a live unknown wins over the ship's stale idle
        val unk = SessionUiState(status = "running", log = listOf(1L to turn(null)))
        assertEquals("unknown", sessionDetails(Sid("~zod", "0v1"), summary("0v1", "~dux", turn = TurnState.Idle), null, unk, emptyList(), "~zod", 0)
            .first { it.label == "Turn" }.value)
    }

    @Test
    fun aTurnMarkShowsNoLine() = runComposeUiTest {
        val st = SessionUiState(status = "running", log = listOf(0L to SessionEvent.Output(OutputContent.Text("hello")), 1L to turn(false)))
        setContent { SessionScreen("t", st, {}, { _, _ -> }, {}, {}) }
        onNodeWithText("hello").assertIsDisplayed()
        onNodeWithText("turn", substring = true).assertDoesNotExist()
    }
}
