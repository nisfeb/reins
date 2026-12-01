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
import io.nisfeb.reins.ui.handsFreeListenFor
import io.nisfeb.reins.ui.isSessionsCommand
import io.nisfeb.reins.ui.lastTurnEnd
import io.nisfeb.reins.ui.permissionAnswer
import io.nisfeb.reins.ui.permissionQuestion
import io.nisfeb.reins.ui.pickSession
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
    fun itListensOnceForATurnThatAnsweredADictatedMessage() {
        val log = listOf(0L to asked("hi"), 1L to said("Hello."), 2L to turnEnd)
        fun at(on: Boolean = true, dictated: Boolean = true, waiting: Boolean = false, asking: Boolean = false,
               speaking: Boolean = false, dictating: Boolean = false, answered: Long? = null) =
            handsFreeListenFor(on, log, dictated, waiting, asking, speaking, dictating, answered)
        assertEquals(2L, at())
        assertNull(at(on = false))
        assertNull(at(dictated = false), "a typed message's turn")
        assertNull(at(waiting = true))
        assertNull(at(asking = true), "a permission is answered first")
        assertNull(at(speaking = true), "the reply is still being read")
        assertNull(at(dictating = true))
        assertNull(at(answered = 2L), "never the same turn twice")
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
        assertTrue(isSessionsCommand("Sessions."))
        assertTrue(isSessionsCommand("switch session"))
        assertFalse(isSessionsCommand("list the sessions that failed yesterday"))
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

        val idle = summary("a", "idle one", "/p/idle", active = 3)
        val busy = summary("b", "busy one", "/p/busy", turn = TurnState.Working, active = 2)
        val asks = summary("c", "asks", "/p/asks", active = 1)
        val spoken = spokenSessions(listOf(idle, busy, asks), waiting = { it == asks })
        assertEquals(listOf(asks, busy, idle), spoken.map { it.summary })
        assertEquals("3 live sessions. 1, asks, needs you. 2, busy one, working. 3, idle one, idle. Say a number or a name.",
            sessionsBriefing(spoken))
        assertEquals("No live sessions.", sessionsBriefing(emptyList()))
    }

    // the session screen

    private var st by mutableStateOf(SessionUiState())
    private val sent = mutableListOf<String>()
    private val answers = mutableListOf<Pair<String, Boolean>>()
    private var backs = 0

    private fun ComposeUiTest.show(speech: Speech, voice: VoiceSettings, dictation: Dictation) {
        setContent {
            CompositionLocalProvider(LocalSpeech provides speech, LocalVoiceSettings provides voice,
                LocalDictation provides dictation) {
                SessionScreen(title = "reins · voice", state = st, onSend = { sent.add(it) },
                    onAnswerPermission = { id, allow -> answers.add(id to allow) },
                    onEnd = {}, onBack = { backs++ })
            }
        }
    }

    private fun arrive(vararg events: SessionEvent) {
        st = st.copy(log = st.log + events.mapIndexed { i, e -> (st.log.size + i).toLong() to e })
    }

    private fun handsFree() = VoiceSettings(MemoryPrefs()).apply { handsFree = true }

    @Test
    fun stoppingTheReadingDoesNotOpenTheMicrophone() = runComposeUiTest {
        val speech = HeldSpeech()
        val dictation = TestDictation()
        val voice = handsFree()
        st = SessionUiState(log = listOf(0L to asked("old"), 1L to said("Old news."), 2L to turnEnd), status = "running")
        show(speech, voice, dictation)
        waitForIdle()
        assertEquals(1, speech.said.size, "the briefing")
        onNodeWithText("■ stop reading").performClick()
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals(0, dictation.starts, "a stopped briefing does not listen")
        // a conversation the user starts: its reply, stopped, does not listen either
        onNodeWithContentDescription("Dictate").performClick()
        waitUntil(timeoutMillis = 5_000) { dictation.starts == 1 }
        dictation.finish("Run the tests.")
        waitForIdle()
        arrive(asked("Run the tests."), said("All green."), turnEnd)
        waitForIdle()
        assertEquals("All green.", speech.said.last())
        onNodeWithText("■ stop reading").performClick()
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals(1, dictation.starts, "a stopped reply does not listen")
    }

    @Test
    fun openingBriefsThenAConversationRunsUntilSilence() = runComposeUiTest {
        val speech = HeldSpeech()
        val dictation = TestDictation()
        val voice = handsFree()
        assertEquals(ReadBackMode.Dictated, voice.readBackNow, "hands-free reads dictated replies with read-back off")
        assertTrue(voice.sendsOnStop)
        st = SessionUiState(log = listOf(0L to asked("old"), 1L to said("Old news."), 2L to turnEnd), status = "running")
        show(speech, voice, dictation)
        waitForIdle()
        assertEquals(listOf("reins, voice. Waiting for your next message. Last said: Old news."), speech.said)
        assertEquals(0, dictation.starts, "not while the briefing is said")
        speech.done()
        waitUntil(timeoutMillis = 5_000) { dictation.starts == 1 }
        dictation.finish("Run the tests.")
        waitForIdle()
        assertEquals(listOf("Run the tests."), sent, "sent when the speaker stops")
        arrive(asked("Run the tests."), said("All green."))
        waitForIdle()
        assertEquals("All green.", speech.said.last(), "the reply is read, history is not")
        assertEquals(2, speech.said.size)
        arrive(turnEnd)
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(1, dictation.starts, "not while the reply is read")
        speech.done()
        waitUntil(timeoutMillis = 5_000) { dictation.starts == 2 }
        dictation.silence()
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals(2, dictation.starts, "silence ends the loop")
        assertEquals(listOf("Run the tests."), sent)
        // a turn the agent starts on its own afterwards is not read
        arrive(said("Background job finished."), turnEnd)
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals("All green.", speech.said.last(), "only the dictated message's reply is read")
    }

    @Test
    fun openingASessionHandsFreeDoesNotReadWhatComesNext() = runComposeUiTest {
        val speech = HeldSpeech()
        val dictation = TestDictation()
        st = SessionUiState(log = listOf(0L to asked("old"), 1L to said("Old news."), 2L to turnEnd), status = "running")
        show(speech, handsFree(), dictation)
        waitForIdle()
        speech.done()
        waitUntil(timeoutMillis = 5_000) { dictation.starts == 1 }
        dictation.silence()
        waitForIdle()
        arrive(asked("typed on the desktop"), said("A reply to it."), turnEnd)
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals(1, speech.said.size, "the briefing only")
        assertEquals(1, dictation.starts)
    }

    @Test
    fun aWaitingPermissionIsReadOutAndAnsweredByVoice() = runComposeUiTest {
        val speech = HeldSpeech()
        val dictation = TestDictation()
        st = SessionUiState(log = listOf(0L to asked("clean up")), status = "running",
            pendingPermission = SessionEvent.PermissionRequest("r1", "Bash", """{"command":"rm -r build"}"""))
        show(speech, handsFree(), dictation)
        waitForIdle()
        assertEquals("reins, voice. Waiting on you.", speech.said.single())
        speech.done()
        waitUntil(timeoutMillis = 5_000) { speech.said.size == 2 }
        assertTrue(speech.said[1].endsWith("Say allow or deny."), speech.said[1])
        assertTrue("rm -r build" in speech.said[1], speech.said[1])
        speech.done()
        waitUntil(timeoutMillis = 5_000) { dictation.starts == 1 }
        dictation.finish("hmm")
        waitUntil(timeoutMillis = 5_000) { speech.said.size == 3 }
        assertTrue(speech.said[2].startsWith("I didn't catch that."), "asked once more")
        speech.done()
        waitUntil(timeoutMillis = 5_000) { dictation.starts == 2 }
        dictation.finish("Allow.")
        waitUntil(timeoutMillis = 5_000) { answers.isNotEmpty() }
        assertEquals(listOf("r1" to true), answers)
        assertEquals("Allowed.", speech.said.last())
        assertEquals(emptyList(), sent, "an answer is never sent as a message")
    }

    @Test
    fun twoUnclearAnswersLeaveItToTheScreen() = runComposeUiTest {
        val speech = HeldSpeech()
        val dictation = TestDictation()
        st = SessionUiState(log = listOf(0L to asked("x")), status = "running",
            pendingPermission = SessionEvent.PermissionRequest("r1", "Bash", """{"command":"ls"}"""))
        show(speech, handsFree(), dictation)
        repeat(2) { n ->
            waitForIdle(); speech.done()
            waitUntil(timeoutMillis = 5_000) { speech.said.size == n + 2 }
            speech.done()
            waitUntil(timeoutMillis = 5_000) { dictation.starts == n + 1 }
            dictation.finish("maybe")
        }
        waitUntil(timeoutMillis = 5_000) { speech.said.last() == "Answer on the screen." }
        assertEquals(emptyList(), answers)
    }

    @Test
    fun sayingSessionsGoesBackToTheList() = runComposeUiTest {
        val speech = HeldSpeech()
        val dictation = TestDictation()
        val voice = handsFree()
        st = SessionUiState(status = "running")
        show(speech, voice, dictation)
        waitForIdle(); speech.done()
        waitUntil(timeoutMillis = 5_000) { dictation.starts == 1 }
        dictation.finish("Sessions.")
        waitForIdle()
        assertEquals(1, backs)
        assertTrue(voice.listRequested)
        assertEquals(emptyList(), sent)
    }

    @Test
    fun withHandsFreeOffNothingSpeaksOrListensByItself() = runComposeUiTest {
        val speech = HeldSpeech()
        val dictation = TestDictation()
        val voice = VoiceSettings(MemoryPrefs()).apply { sendOnStop = true }
        st = SessionUiState(status = "running")
        show(speech, voice, dictation)
        waitForIdle()
        assertEquals(emptyList(), speech.said, "no briefing")
        onNodeWithContentDescription("Dictate").performClick()
        dictation.finish("Hi.")
        arrive(asked("Hi."), said("Hello."), turnEnd)
        waitForIdle()
        speech.done()
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals(1, dictation.starts)
        onNode(hasSetTextAction()).performTextInput("typed")
        onNodeWithContentDescription("Send").performClick()
        waitForIdle()
        assertEquals(listOf("Hi.", "typed"), sent)
    }

    // the session list

    @Test
    fun theListIsReadOutAndASessionPickedByVoice() = runComposeUiTest {
        val speech = HeldSpeech()
        val dictation = TestDictation()
        val voice = handsFree()
        val opened = mutableListOf<SessionSummary>()
        val a = summary("a", "census", "/p/lattice", active = 3)
        val b = summary("b", "task parking", "/p/reins", active = 2)
        setContent {
            CompositionLocalProvider(LocalSpeech provides speech, LocalVoiceSettings provides voice,
                LocalDictation provides dictation) {
                HandsFreeSessionPicker(listOf(a, b), waiting = { it == b }, onOpen = { opened.add(it) })
            }
        }
        waitForIdle()
        assertEquals(emptyList(), speech.said, "nothing until asked")
        voice.listRequested = true
        waitForIdle()
        assertEquals("2 live sessions. 1, reins, task parking, needs you. 2, lattice, census, idle. Say a number or a name.",
            speech.said.single())
        assertFalse(voice.listRequested)
        speech.done()
        waitUntil(timeoutMillis = 5_000) { dictation.starts == 1 }
        dictation.finish("lattice")
        waitForIdle()
        assertEquals(listOf(a), opened)
    }

    @Test
    fun theListsButtonStartsAndStopsItWithoutAHeadset() = runComposeUiTest {
        val speech = HeldSpeech()
        val dictation = TestDictation()
        val voice = handsFree()
        val a = summary("a", "census", "/p/lattice", active = 1)
        setContent {
            CompositionLocalProvider(LocalSpeech provides speech, LocalVoiceSettings provides voice,
                LocalDictation provides dictation) {
                HandsFreeSessionPicker(listOf(a), waiting = { false }, onOpen = {})
            }
        }
        onNodeWithTag("handsFreeList").assertTextContains("Talk", substring = true).performClick()
        waitForIdle()
        assertEquals("One live session. 1, lattice, census, idle. Say a number or a name.", speech.said.single())
        onNodeWithTag("handsFreeList").assertTextContains("Stop").performClick()
        waitForIdle()
        assertFalse(speech.speaking.value)
        onNodeWithTag("handsFreeList").assertTextContains("Talk", substring = true)
    }

    @Test
    fun theListsButtonIsHiddenWithHandsFreeOff() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalSpeech provides HeldSpeech(), LocalVoiceSettings provides VoiceSettings(MemoryPrefs()),
                LocalDictation provides TestDictation()) {
                HandsFreeSessionPicker(emptyList(), waiting = { false }, onOpen = {})
            }
        }
        onNodeWithTag("handsFreeList").assertDoesNotExist()
    }
}
