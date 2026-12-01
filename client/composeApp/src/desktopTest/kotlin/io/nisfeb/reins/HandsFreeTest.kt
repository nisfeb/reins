package io.nisfeb.reins

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.ui.Dictation
import io.nisfeb.reins.ui.DictationState
import io.nisfeb.reins.ui.HandsFreeSessionPicker
import io.nisfeb.reins.ui.LocalDictation
import io.nisfeb.reins.ui.LocalSpeech
import io.nisfeb.reins.ui.LocalVoiceSettings
import io.nisfeb.reins.ui.ReadBackMode
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.Speech
import io.nisfeb.reins.ui.ToolPrompt
import io.nisfeb.reins.ui.VoiceSettings
import io.nisfeb.reins.ui.gist
import io.nisfeb.reins.ui.VoiceCommand
import io.nisfeb.reins.ui.voiceCommand
import io.nisfeb.reins.ui.lastTurnEnd
import io.nisfeb.reins.ui.permissionAnswer
import io.nisfeb.reins.ui.permissionQuestion
import io.nisfeb.reins.ui.pickSession
import io.nisfeb.reins.ui.askedAloud
import io.nisfeb.reins.ui.sessionBriefing
import io.nisfeb.reins.ui.sessionsBriefing
import io.nisfeb.reins.ui.spokenSessions
import io.nisfeb.reins.urbit.MemoryPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun said(s: String) = SessionEvent.Output(OutputContent.Text(s))
private fun asked(s: String) = SessionEvent.Output(OutputContent.User(s))
private val turnEnd = SessionEvent.Status("running", "turn end")

private class HeldSpeech : Speech {
    override val available = true
    val said = mutableListOf<String>()
    override val speaking = MutableStateFlow(false)
    override fun speak(text: String) { said.add(text); speaking.value = true }
    override fun enqueue(text: String) { said.add(text); speaking.value = true }
    override fun stop() { speaking.value = false }
    fun done() { speaking.value = false }
}

private class TestDictation : Dictation {
    override val available = true
    override val state = MutableStateFlow<DictationState>(DictationState.Idle)
    private var final: (String) -> Unit = {}
    var starts = 0
    override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) {
        starts++; final = onFinal; state.value = DictationState.Listening
    }
    override fun stop() { state.value = DictationState.Working }
    override fun cancel() { state.value = DictationState.Idle }
    fun finish(words: String) { final(words); state.value = DictationState.Idle }
    fun silence() { state.value = DictationState.Idle }
}

private fun summary(key: String, title: String, project: String = "", turn: TurnState? = null, needs: String? = null, active: Long = 0) =
    SessionSummary(Sid("~zod", key), "~zod", "claude-code", "/", "running", 3, title = title, project = project,
        turn = turn, needsAttention = needs, active = active)

@OptIn(ExperimentalTestApi::class)
class HandsFreeTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    // pure parts

    @Test
    fun theLatestTurnEndCountsOnlyAfterTheLastMessage() {
        assertEquals(2L, lastTurnEnd(listOf(0L to asked("hi"), 1L to said("Hello."), 2L to turnEnd)))
        assertNull(lastTurnEnd(listOf(0L to asked("hi"), 1L to said("Hello."), 2L to turnEnd, 3L to asked("more"))))
        assertEquals(1L, lastTurnEnd(listOf(0L to asked("hi"), 1L to SessionEvent.Output(OutputContent.Turn(false)))))
        assertNull(lastTurnEnd(emptyList()))
    }

    @Test
    fun permissionAnswersAreClearOrAskedAgain() {
        assertEquals(true, permissionAnswer("Allow."))
        assertEquals(true, permissionAnswer("yes please"))
        assertEquals(false, permissionAnswer("Deny"))
        assertEquals(false, permissionAnswer("no"))
        assertNull(permissionAnswer("don't allow it"), "both: ask again rather than guess")
        assertNull(permissionAnswer("what was that"))
        assertEquals("Bash wants permission: rm -r build. Say allow or deny.",
            permissionQuestion(ToolPrompt("Bash", code = "rm -r build")))
        assertEquals("I didn't catch that. Edit wants permission. Say allow or deny.",
            permissionQuestion(ToolPrompt("Edit"), again = true))
    }

    @Test
    fun aSessionIsPickedByNumberOrByName() {
        val names = listOf("reins · task parking", "lattice · census", "talon · inbox sync")
        assertEquals(1, pickSession("two", names))
        assertEquals(0, pickSession("Number 1.", names))
        assertEquals(2, pickSession("the third one", names))
        assertEquals(1, pickSession("lattice", names))
        assertEquals(0, pickSession("open task parking", names))
        // as the recognizer mishears them
        assertEquals(1, pickSession("Littuce.", names))
        assertEquals(1, pickSession("Senses", names))
        assertNull(pickSession("seven", names))
        assertNull(pickSession("something else", names))
        assertEquals(VoiceCommand.Sessions, voiceCommand("Sessions."))
        assertEquals(VoiceCommand.Sessions, voiceCommand("switch session"))
        assertNull(voiceCommand("list the sessions that failed yesterday"))
    }

    @Test
    fun briefingsSayStateNeedsAndTheGist() {
        val long = "First sentence here. " + "Then a great deal more that goes on and on. ".repeat(10)
        assertEquals("First sentence here.", gist(long, 40))
        val state = SessionUiState(log = listOf(0L to asked("go"), 1L to said("All **tests** pass."), 2L to turnEnd), status = "running")
        assertEquals("reins, task parking. Waiting for your next message. Last said: All tests pass.",
            sessionBriefing("reins · task parking", state, null))
        val asking = state.copy(pendingPermission = SessionEvent.PermissionRequest("r", "Bash", "{}"))
        assertEquals("reins. Waiting on you. Needs you: review the plan. Last said: All tests pass.",
            sessionBriefing("reins", asking, summary("a", "x", needs = "review the plan")))
        val working = SessionUiState(log = listOf(0L to asked("go")), status = "running")
        assertEquals("reins. Working.", sessionBriefing("reins", working, null))
        assertEquals("reins. Waiting for your next message.", sessionBriefing("reins", state, null, withLast = false))
        assertTrue(askedAloud(state.log, " go "))
        assertFalse(askedAloud(state.log, "went"))
        assertFalse(askedAloud(state.log, null))

        val idle = summary("a", "idle one", "/p/idle", active = 3)
        val busy = summary("b", "busy one", "/p/busy", turn = TurnState.Working, active = 2)
        val asks = summary("c", "asks", "/p/asks", active = 1)
        val spoken = spokenSessions(listOf(idle, busy, asks), waiting = { it == asks })
        assertEquals(listOf(asks, busy, idle), spoken.map { it.summary })
        assertEquals("3 live sessions. 1, asks, needs you. 2, busy one, working. 3, idle one, idle. Say a number or a name.",
            sessionsBriefing(spoken))
        assertEquals("No live sessions.", sessionsBriefing(emptyList()))
    }
}
