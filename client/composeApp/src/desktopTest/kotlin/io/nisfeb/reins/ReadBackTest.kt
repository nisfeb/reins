package io.nisfeb.reins

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.CommandSpeech
import io.nisfeb.reins.ui.Dictation
import io.nisfeb.reins.ui.DictationState
import io.nisfeb.reins.ui.LocalDictation
import io.nisfeb.reins.ui.LocalForeground
import io.nisfeb.reins.ui.LocalSpeech
import io.nisfeb.reins.ui.LocalVoiceSettings
import io.nisfeb.reins.ui.READ_BACK_SLACK_MS
import io.nisfeb.reins.ui.ReadBackMode
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.Speech
import io.nisfeb.reins.ui.SpeechCommand
import io.nisfeb.reins.ui.VoiceSettings
import io.nisfeb.reins.ui.readBackItems
import io.nisfeb.reins.ui.readBackMark
import io.nisfeb.reins.ui.readBackOn
import io.nisfeb.reins.ui.readBackStart
import io.nisfeb.reins.urbit.MemoryPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun text(s: String) = SessionEvent.Output(OutputContent.Text(s))
private fun user(s: String) = SessionEvent.Output(OutputContent.User(s))

/** A speech that keeps what it is asked: [said] in order, each tagged speak or enqueue. */
private class QueueSpeech : Speech {
    override val available = true
    val said = mutableListOf<String>()
    val spoken = mutableListOf<String>()   // through speak, not enqueue
    var stopped = 0
    override val speaking = MutableStateFlow(false)
    override fun speak(text: String) { spoken.add(text); speaking.value = true }
    override fun enqueue(text: String) { said.add(text); speaking.value = true }
    override fun stop() { stopped++; speaking.value = false }
}

/** A dictation driven by the test: [hear] and [finish] play the recognizer. */
private class FakeDictation(
    private val warmUp: Boolean = false,
    private val askPermission: Boolean = false,
) : Dictation {
    override val available = true
    override val state = MutableStateFlow<DictationState>(DictationState.Idle)
    private var partial: (String) -> Unit = {}
    private var final: (String) -> Unit = {}
    var cancelled = 0
    var holdStarts = 0
    var releasedToTap = 0
    var stopped = 0
    var holding = false
    override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) {
        partial = onPartial; final = onFinal
        if (!askPermission) state.value = if (warmUp) DictationState.Starting else DictationState.Listening
    }
    override fun startHoldToTalk(onPartial: (String) -> Unit, onFinal: (String) -> Unit) {
        holdStarts++
        holding = true
        start(onPartial, onFinal)
    }
    override fun releaseHoldToTap() {
        holding = false
        releasedToTap++
    }
    fun live() { state.value = DictationState.Listening }
    override fun stop() { stopped++; holding = false; state.value = DictationState.Working }
    override fun cancel() { cancelled++; holding = false; state.value = DictationState.Idle }
    fun hear(words: String) = partial(words)
    fun finish(words: String) { holding = false; final(words); state.value = DictationState.Idle }
}

@OptIn(ExperimentalTestApi::class)
class ReadBackTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val log = listOf(
        0L to user("fix the bug"),
        1L to text("Looking at **it** now."),
        2L to SessionEvent.Output(OutputContent.Tool("t1", "Edit", "{}", diff = "- a\n+ b")),
        3L to SessionEvent.Output(OutputContent.ToolResult("t1", true, "edited", false, diff = "- a\n+ b")),
        4L to SessionEvent.Output(OutputContent.ToolUse("Bash", "ls")),
        5L to SessionEvent.Output(OutputContent.Subagent("a1", "Explore", "look around", "done", "", summary = "found it")),
        6L to text("```kotlin\nval x = 1\n```"),
        7L to SessionEvent.Output(OutputContent.Shell("total 0\n")),
        8L to SessionEvent.Output(OutputContent.Note("resumed")),
        9L to SessionEvent.Status("running", "working"),
        10L to text("Fixed in `Foo.kt`:\n\n```kotlin\nval x = 2\n```\n\nTests pass."),
    )

    // what is read

    @Test
    fun onlyAssistantProseIsReadInOrderWithCodeLeftOut() {
        assertEquals(
            listOf(1L to "Looking at it now.", 10L to "Fixed in Foo.kt: Tests pass."),
            readBackItems(log, mark = -1),
        )
        // out of order and repeated in the log: still each once, oldest first
        assertEquals(listOf(1L, 10L), readBackItems(log.reversed() + log, mark = -1).map { it.first })
    }

    @Test
    fun nothingAtOrBelowTheMarkIsRead() {
        assertEquals(listOf(10L), readBackItems(log, mark = 1).map { it.first })
        assertEquals(listOf(10L), readBackItems(log, mark = 9).map { it.first })
        assertEquals(emptyList(), readBackItems(log, mark = 10))
        assertEquals(emptyList(), readBackItems(emptyList(), mark = -1))
    }

    @Test
    fun historyIsNeverReadWhenReadBackComesOn() {
        // the log is loaded: the mark is its newest entry
        assertEquals(10, readBackStart(log, shipEvents = 11))
        assertEquals(emptyList(), readBackItems(log, readBackStart(log, 11)))
        // the session opens before its log loads: the ship's count is the mark
        val mark = readBackStart(emptyList(), shipEvents = 11)
        assertEquals(10, mark)
        assertEquals(emptyList(), readBackItems(log, mark))
        assertEquals(listOf(11L to "A new reply."), readBackItems(log + (11L to text("A new reply.")), mark))
        // neither is known yet
        assertEquals(-1, readBackStart(emptyList(), shipEvents = null))
        assertEquals(10, readBackStart(log, shipEvents = null))
    }

    @Test
    fun aMessageStampedFromBeforeReadBackCameOnIsHistory() {
        val since = 1_000_000_000L
        val stamps = mapOf(1L to since - READ_BACK_SLACK_MS - 1, 10L to since + 5)
        // the mark could not be set (nothing was known), yet the old message stays unread
        assertEquals(listOf(10L), readBackItems(log, mark = -1, stamps = stamps, since = since).map { it.first })
        // within the slack (the ship's clock a little behind) and unstamped messages are read
        assertEquals(listOf(1L, 10L),
            readBackItems(log, mark = -1, stamps = mapOf(1L to since - 1_000), since = since).map { it.first })
    }

    @Test
    fun theMarkOnlyMovesUpAndPassesOverWhatWasSkipped() {
        assertEquals(10, readBackMark(log, mark = -1))
        assertEquals(10, readBackMark(log, mark = 4))
        // a trimmed or not-yet-loaded log never brings it down
        assertEquals(50, readBackMark(log, mark = 50))
        assertEquals(7, readBackMark(emptyList(), mark = 7))
        // read once: after the mark moves, the same log gives nothing
        val mark = readBackMark(log, -1)
        assertEquals(emptyList(), readBackItems(log, mark))
        // the user typed while 11 arrived (passed over); 12 comes later and is read
        val later = log + (11L to text("While you typed.")) + (12L to text("After."))
        assertEquals(listOf(12L to "After."), readBackItems(later, readBackMark(later.dropLast(1), mark)))
    }

    @Test
    fun theSessionsToggleWinsAndDictatedModeFollowsTheLastSend() {
        assertFalse(readBackOn(ReadBackMode.Off, null, dictatedTurn = true))
        assertTrue(readBackOn(ReadBackMode.Always, null, dictatedTurn = false))
        assertTrue(readBackOn(ReadBackMode.Dictated, null, dictatedTurn = true))
        assertFalse(readBackOn(ReadBackMode.Dictated, null, dictatedTurn = false))
        assertTrue(readBackOn(ReadBackMode.Off, override = true, dictatedTurn = false))
        assertFalse(readBackOn(ReadBackMode.Always, override = false, dictatedTurn = true))
    }

    // the settings

    @Test
    fun voiceSettingsRoundTripThroughPrefs() {
        val prefs = MemoryPrefs()
        val fresh = VoiceSettings(prefs)
        assertFalse(fresh.sendOnStop)
        assertEquals("", fresh.dictationCommand)
        assertFalse(fresh.dictationUsed)
        assertEquals(ReadBackMode.Off, fresh.readBack)
        fresh.sendOnStop = true
        fresh.dictationCommand = "whisper-cli -f {file}"
        fresh.readBack = ReadBackMode.Always
        val again = VoiceSettings(prefs)
        assertTrue(again.sendOnStop)
        assertEquals("whisper-cli -f {file}", again.dictationCommand)
        assertEquals(ReadBackMode.Always, again.readBack)
        again.sendOnStop = false
        again.readBack = ReadBackMode.Off
        assertFalse(VoiceSettings(prefs).sendOnStop)
        assertEquals(ReadBackMode.Off, VoiceSettings(prefs).readBack)
    }

    @Test
    fun readBackDefaultsToDictatedOnceDictationHasBeenUsed() {
        val prefs = MemoryPrefs()
        val s = VoiceSettings(prefs)
        assertEquals(ReadBackMode.Off, s.readBack)
        s.noteDictationUsed()
        assertEquals(ReadBackMode.Dictated, s.readBack)
        assertEquals(ReadBackMode.Dictated, VoiceSettings(prefs).readBack)
        // a pick is kept over the default, off included
        s.readBack = ReadBackMode.Off
        assertEquals(ReadBackMode.Off, VoiceSettings(prefs).readBack)
        // a value this version does not know reads as unset
        prefs.put("voice.readBack", "Sometimes")
        assertEquals(ReadBackMode.Dictated, VoiceSettings(prefs).readBack)
    }

    // the desktop queue

    @Test
    fun enqueuedTextsAreReadOneAfterAnotherAndStopDropsTheRest() {
        val started = Collections.synchronizedList(mutableListOf<HeldProc>())
        val speech = CommandSpeech(SpeechCommand(listOf("say"))) { HeldProc().also { started.add(it) } }
        speech.enqueue("one")
        speech.enqueue("two")
        speech.enqueue("three")
        awaitThat("the first to start") { started.size == 1 && started[0].text() == "one" }
        Thread.sleep(50)
        assertEquals(1, started.size, "the second waits for the first")
        assertTrue(speech.speaking.value)
        started[0].end()
        awaitThat("the second to start") { started.size == 2 && started[1].text() == "two" }
        assertTrue(speech.speaking.value, "still speaking between queued texts")
        speech.stop()
        assertFalse(speech.speaking.value)
        awaitThat("the second to be killed") { started[1].destroyed }
        Thread.sleep(50)
        assertEquals(2, started.size, "the third was dropped by the stop")
        // the queue works again after a stop, and speaking clears at its end
        speech.enqueue("four")
        awaitThat("the next to start") { started.size == 3 && started[2].text() == "four" }
        started[2].end()
        awaitThat("speaking to clear") { !speech.speaking.value }
    }

    @Test
    fun speakReplacesTheQueue() {
        val started = Collections.synchronizedList(mutableListOf<HeldProc>())
        val speech = CommandSpeech(SpeechCommand(listOf("say"))) { HeldProc().also { started.add(it) } }
        speech.enqueue("one")
        speech.enqueue("two")
        awaitThat("the first to start") { started.size == 1 }
        speech.speak("instead")
        awaitThat("the replacement to start") { started.size == 2 && started[1].text() == "instead" }
        assertTrue(started[0].destroyed)
        started[1].end()
        awaitThat("speaking to clear") { !speech.speaking.value }
        assertEquals(2, started.size)
    }

    // the session screen

    private var st by mutableStateOf(SessionUiState())
    private val sent = mutableListOf<String>()

    private fun ComposeUiTest.show(speech: Speech, voice: VoiceSettings, dictation: Dictation? = null,
                                   foreground: () -> Boolean = { true }, events: Long? = null) {
        setContent {
            CompositionLocalProvider(LocalSpeech provides speech, LocalVoiceSettings provides voice,
                LocalDictation provides dictation, LocalForeground provides foreground()) {
                SessionScreen(title = "t", state = st, onSend = { sent.add(it) }, onAnswerPermission = { _, _ -> },
                    onEnd = {}, onBack = {},
                    summary = events?.let { SessionSummary(Sid("~zod", "0v1"), "~zod", "claude-code", "/", "running", it) })
            }
        }
    }

    private fun always() = VoiceSettings(MemoryPrefs()).apply { readBack = ReadBackMode.Always }
    private fun arrive(vararg events: SessionEvent) {
        st = st.copy(log = st.log + events.mapIndexed { i, e -> (st.log.size + i).toLong() to e })
    }

    @Test
    fun repliesAreQueuedAsTheyArriveAndHistoryIsNot() = runComposeUiTest {
        val speech = QueueSpeech()
        st = SessionUiState(log = listOf(0L to user("hi"), 1L to text("Old reply.")))
        show(speech, always())
        waitForIdle()
        assertEquals(emptyList(), speech.said)
        arrive(text("First **new** reply."), SessionEvent.Output(OutputContent.ToolUse("Bash", "ls")), text("```\ncode\n```"))
        waitForIdle()
        arrive(text("Second."))
        waitForIdle()
        assertEquals(listOf("First new reply.", "Second."), speech.said)
        assertEquals(emptyList(), speech.spoken, "queued, never cutting the one before off")
        // a recomposition with the same log reads nothing again
        st = st.copy(status = "running")
        waitForIdle()
        assertEquals(2, speech.said.size)
    }

    @Test
    fun historyThatLoadsAfterTheSessionOpensIsNotRead() = runComposeUiTest {
        val speech = QueueSpeech()
        st = SessionUiState()
        show(speech, always(), events = 3)
        waitForIdle()
        arrive(user("hi"), text("Old reply."), text("Older still."))
        waitForIdle()
        assertEquals(emptyList(), speech.said)
        arrive(text("Live."))
        waitForIdle()
        assertEquals(listOf("Live."), speech.said)
    }

    @Test
    fun offReadsNothingAndTheSessionsToggleTurnsItOnAndOffForNow() = runComposeUiTest {
        val speech = QueueSpeech()
        st = SessionUiState(log = listOf(0L to text("Old.")))
        show(speech, VoiceSettings(MemoryPrefs()))
        arrive(text("Unread."))
        waitForIdle()
        assertEquals(emptyList(), speech.said)
        onNodeWithContentDescription("Session menu").performClick()
        onNodeWithText("Read replies aloud: off").performClick()
        waitForIdle()
        assertEquals(emptyList(), speech.said, "turning it on reads nothing already there")
        arrive(text("Read."))
        waitForIdle()
        assertEquals(listOf("Read."), speech.said)
        onNodeWithContentDescription("Session menu").performClick()
        onNodeWithText("Read replies aloud: on").performClick()
        waitForIdle()
        assertEquals(1, speech.stopped, "turning it off stops at once")
        arrive(text("Unread again."))
        waitForIdle()
        assertEquals(listOf("Read."), speech.said)
    }

    @Test
    fun typingSendingAndStopQuietItAndPassOverWhatHadArrived() = runComposeUiTest {
        val speech = QueueSpeech()
        st = SessionUiState()
        show(speech, always())
        arrive(text("One."))
        waitForIdle()
        assertEquals(listOf("One."), speech.said)
        // typing
        onNode(hasSetTextAction()).performTextInput("w")
        waitForIdle()
        assertEquals(1, speech.stopped)
        // later replies are read again
        arrive(text("Two."))
        waitForIdle()
        assertEquals(listOf("One.", "Two."), speech.said)
        // the stop control
        onNodeWithText("Stop reading").performClick()
        waitForIdle()
        assertEquals(2, speech.stopped)
        arrive(text("Three."))
        waitForIdle()
        // sending
        onNode(hasSetTextAction()).performTextInput("ait")
        onNodeWithContentDescription("Send").performClick()
        waitForIdle()
        assertEquals(listOf("wait"), sent)
        assertFalse(speech.speaking.value)
        assertEquals(listOf("One.", "Two.", "Three."), speech.said)
    }

    @Test
    fun nothingIsReadWhileTheAppIsInTheBackground() = runComposeUiTest {
        val speech = QueueSpeech()
        var foreground by mutableStateOf(true)
        st = SessionUiState()
        show(speech, always(), foreground = { foreground })
        arrive(text("One."))
        waitForIdle()
        foreground = false
        waitForIdle()
        assertEquals(1, speech.stopped)
        arrive(text("While away."))
        waitForIdle()
        foreground = true
        waitForIdle()
        arrive(text("Back."))
        waitForIdle()
        assertEquals(listOf("One.", "Back."), speech.said)
    }

    @Test
    fun leavingTheSessionStopsItsReadBack() = runComposeUiTest {
        val speech = QueueSpeech()
        var open by mutableStateOf(true)
        st = SessionUiState()
        setContent {
            CompositionLocalProvider(LocalSpeech provides speech, LocalVoiceSettings provides always()) {
                if (open) SessionScreen("t", st, {}, { _, _ -> }, {}, {})
            }
        }
        arrive(text("One."))
        waitForIdle()
        open = false
        waitForIdle()
        assertEquals(1, speech.stopped)
    }

    // dictation in the composer

    @Test
    fun itSaysSpeakOnlyOnceTheMicrophoneIsLive() = runComposeUiTest {
        val dictation = FakeDictation(warmUp = true)
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithContentDescription("Dictate").performClick()
        waitForIdle()
        onNodeWithTag("dictation-status").assertTextEquals("getting the microphone ready… wait")
        dictation.live()
        waitForIdle()
        onNodeWithTag("dictation-status").assertTextEquals("listening, speak now… tap the microphone to finish")
        // a tap before it is live gives up: there is nothing to finish
        dictation.state.value = DictationState.Starting
        waitForIdle()
        onNodeWithContentDescription("Cancel dictation").performClick()
        waitForIdle()
        assertEquals(DictationState.Idle, dictation.state.value)
    }

    @Test
    fun dictatedWordsGoIntoTheDraftLiveAndStayToEdit() = runComposeUiTest {
        val speech = QueueSpeech().apply { speaking.value = true }
        val dictation = FakeDictation()
        val voice = VoiceSettings(MemoryPrefs())
        st = SessionUiState()
        show(speech, voice, dictation)
        onNode(hasSetTextAction()).performTextInput("note:")
        onNodeWithContentDescription("Dictate").performClick()
        waitForIdle()
        assertEquals(1, speech.stopped, "speaking stops what is being read")
        onNodeWithTag("dictation-status").assertTextEquals("listening, speak now… tap the microphone to finish")
        dictation.hear("buy")
        waitForIdle()
        onNode(hasSetTextAction()).assertTextEquals("note: buy")
        dictation.hear("buy milk")
        waitForIdle()
        onNode(hasSetTextAction()).assertTextEquals("note: buy milk")
        // a second tap ends it; the result replaces the partial words
        onNodeWithContentDescription("Stop dictation").performClick()
        waitForIdle()
        assertEquals(DictationState.Working, dictation.state.value)
        dictation.finish("Buy milk.")
        waitForIdle()
        onNode(hasSetTextAction()).assertTextEquals("note: Buy milk.")
        assertEquals(emptyList(), sent, "the text waits in the draft")
        assertTrue(voice.dictationUsed)
        onNodeWithContentDescription("Dictate").assertExists()
        // typed on, then sent: read-back now defaults to dictated messages, and this was one
        onNode(hasSetTextAction()).performTextInput(" Today")
        onNodeWithContentDescription("Send").performClick()
        waitForIdle()
        assertEquals(listOf("note: Buy milk. Today"), sent)
        arrive(user("note: Buy milk. Today"), text("Noted."))
        waitForIdle()
        assertEquals(listOf("Noted."), speech.said)
        // a typed message's reply is not read
        onNode(hasSetTextAction()).performTextInput("thanks")
        onNodeWithContentDescription("Send").performClick()
        arrive(user("thanks"), text("Welcome."))
        waitForIdle()
        assertEquals(listOf("Noted."), speech.said)
    }

    @Test
    fun onlyTheDictatedMessagesTurnIsReadNotTheOnesAfter() = runComposeUiTest {
        val speech = QueueSpeech()
        val dictation = FakeDictation()
        val voice = VoiceSettings(MemoryPrefs()).apply { readBack = ReadBackMode.Dictated }
        st = SessionUiState()
        show(speech, voice, dictation)
        onNodeWithContentDescription("Dictate").performClick()
        waitForIdle()
        onNodeWithContentDescription("Stop dictation").performClick()
        dictation.finish("Run the tests.")
        waitForIdle()
        onNodeWithContentDescription("Send").performClick()
        waitForIdle()
        arrive(user("Run the tests."), text("All green."), SessionEvent.Status("running", "turn end"))
        waitForIdle()
        assertEquals(listOf("All green."), speech.said)
        val stops = speech.stopped
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(stops, speech.stopped, "the reply is not cut off when its turn ends")
        speech.speaking.value = false
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        // the agent carries on by itself later: not read
        arrive(text("Background job finished."), SessionEvent.Status("running", "turn end"))
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(listOf("All green."), speech.said)
    }

    @Test
    fun sendWhenIStopSpeakingSendsAtTheFinalResult() = runComposeUiTest {
        val dictation = FakeDictation()
        val voice = VoiceSettings(MemoryPrefs()).apply { sendOnStop = true }
        st = SessionUiState()
        show(QueueSpeech(), voice, dictation)
        onNodeWithContentDescription("Dictate").performClick()
        dictation.hear("run the")
        waitForIdle()
        assertEquals(emptyList(), sent, "a partial result never sends")
        dictation.finish("Run the tests.")
        waitForIdle()
        assertEquals(listOf("Run the tests."), sent)
        onNode(hasSetTextAction()).assertTextEquals("")
    }

    @Test
    fun typingIntoTheDictatedWordsEndsTheDictationAndAFailureShows() = runComposeUiTest {
        val dictation = FakeDictation()
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithContentDescription("Dictate").performClick()
        dictation.hear("hello")
        waitForIdle()
        // typed at the cursor, right after the words: beside them, so it carries on
        onNode(hasSetTextAction()).performTextInput("!")
        waitForIdle()
        assertEquals(0, dictation.cancelled)
        dictation.hear("hello there")
        waitForIdle()
        onNode(hasSetTextAction()).assertTextEquals("hello there!")
        // sending mid-dictation drops it
        onNodeWithContentDescription("Send").performClick()
        waitForIdle()
        assertEquals(1, dictation.cancelled)
        assertEquals(listOf("hello there!"), sent)
        // a failure is shown and the microphone stays
        dictation.state.value = DictationState.Error("Dictation needs the microphone permission")
        waitForIdle()
        onNodeWithTag("dictation-status").assertTextEquals("Dictation needs the microphone permission")
        onNodeWithContentDescription("Dictate").assertExists()
    }

    @Test
    fun noDictationNoMicrophone() = runComposeUiTest {
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation = null)
        onNodeWithContentDescription("Dictate").assertDoesNotExist()
        onNodeWithContentDescription("Send").assertExists()
    }

    @Test
    fun holdingMicrophoneIsPushToTalkAndSurvivesPointerDrift() = runComposeUiTest {
        val dictation = FakeDictation()
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithTag("mic").performTouchInput { down(center) }
        mainClock.advanceTimeBy(600)
        waitForIdle()
        assertEquals(1, dictation.holdStarts)
        assertTrue(dictation.holding)
        assertEquals(DictationState.Listening, dictation.state.value)
        onNodeWithTag("dictation-status").assertTextEquals("listening… release the microphone to finish")
        dictation.hear("first thought")
        waitForIdle()
        // drifting off the button while holding does not drop push-to-talk
        onNodeWithTag("mic").performTouchInput { moveBy(Offset(120f, -60f)) }
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertEquals(0, dictation.stopped)
        assertTrue(dictation.holding)
        assertEquals(DictationState.Listening, dictation.state.value)
        dictation.hear("first thought after big gap")
        waitForIdle()
        onNodeWithTag("mic").performTouchInput { up() }
        waitForIdle()
        assertEquals(1, dictation.stopped)
        assertFalse(dictation.holding)
        assertEquals(DictationState.Working, dictation.state.value)
        dictation.finish("First thought after big gap.")
        waitForIdle()
        onNode(hasSetTextAction()).assertTextEquals("First thought after big gap.")
    }

    @Test
    fun quickTapConvertsHoldStartToTapModeAndSecondTapStops() = runComposeUiTest {
        val dictation = FakeDictation()
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithTag("mic").performTouchInput {
            down(center)
            advanceEventTime(80)
            up()
        }
        waitForIdle()
        assertEquals(1, dictation.holdStarts)
        assertEquals(1, dictation.releasedToTap)
        assertFalse(dictation.holding)
        assertEquals(0, dictation.stopped)
        assertEquals(DictationState.Listening, dictation.state.value)
        onNodeWithTag("dictation-status").assertTextEquals("listening, speak now… tap the microphone to finish")
        onNodeWithContentDescription("Stop dictation").performClick()
        waitForIdle()
        assertEquals(1, dictation.stopped)
        assertFalse(dictation.holding)
    }

    @Test
    fun quickTapWhileWarmingUpStaysInTapMode() = runComposeUiTest {
        val dictation = FakeDictation(warmUp = true)
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithTag("mic").performTouchInput {
            down(center)
            advanceEventTime(80)
            up()
        }
        waitForIdle()
        assertFalse(dictation.holding)
        assertEquals(0, dictation.cancelled)
        assertEquals(DictationState.Starting, dictation.state.value)
        onNodeWithTag("dictation-status").assertTextEquals("getting the microphone ready… wait")
    }

    @Test
    fun releasingLongHoldWhileStillStartingCancelsCleanly() = runComposeUiTest {
        val dictation = FakeDictation(warmUp = true)
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithTag("mic").performTouchInput { down(center) }
        mainClock.advanceTimeBy(600)
        waitForIdle()
        onNodeWithTag("dictation-status").assertTextEquals("getting the microphone ready… keep holding")
        onNodeWithTag("mic").performTouchInput { up() }
        waitForIdle()
        assertEquals(1, dictation.cancelled)
        assertFalse(dictation.holding)
        assertEquals(DictationState.Idle, dictation.state.value)
    }

    @Test
    fun releasingDuringPermissionPromptClearsBackendHold() = runComposeUiTest {
        val dictation = FakeDictation(askPermission = true)
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithTag("mic").performTouchInput { down(center) }
        mainClock.advanceTimeBy(600)
        waitForIdle()
        assertTrue(dictation.holding)
        assertEquals(DictationState.Idle, dictation.state.value)
        onNodeWithTag("mic").performTouchInput { up() }
        waitForIdle()
        assertFalse(dictation.holding, "releasing during permission prompt must clear backend hold")
    }

    @Test
    fun systemGestureCancelDuringHoldCancelsWithoutSending() = runComposeUiTest {
        val dictation = FakeDictation()
        val voice = VoiceSettings(MemoryPrefs()).apply { sendOnStop = true }
        st = SessionUiState()
        // SkikoInputDispatcher.enqueueCancel is a no-op, so simulate Android's
        // onCancelPointerInput by consuming the up event on PointerEventPass.Initial.
        var cancelNextUp = false
        setContent {
            CompositionLocalProvider(
                LocalSpeech provides QueueSpeech(),
                LocalVoiceSettings provides voice,
                LocalDictation provides dictation,
                LocalForeground provides true,
            ) {
                Box(
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                if (cancelNextUp) {
                                    ev.changes.filter { !it.pressed }.forEach { it.consume() }
                                }
                            }
                        }
                    },
                ) {
                    SessionScreen(title = "t", state = st, onSend = { sent.add(it) }, onAnswerPermission = { _, _ -> }, onEnd = {}, onBack = {})
                }
            }
        }
        onNodeWithTag("mic").performTouchInput { down(center) }
        mainClock.advanceTimeBy(600)
        waitForIdle()
        dictation.hear("half finished")
        waitForIdle()
        cancelNextUp = true
        onNodeWithTag("mic").performTouchInput { up() }
        waitForIdle()
        assertFalse(dictation.holding)
        assertEquals(0, dictation.stopped, "system cancel must not finish and auto-send")
        assertEquals(1, dictation.cancelled)
        assertEquals(emptyList(), sent)
        assertEquals(DictationState.Idle, dictation.state.value)
    }

    @Test
    fun desktopMouseHoldIgnoresRightClickAndEndsWhenPrimaryReleases() = runComposeUiTest {
        val dictation = FakeDictation()
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithTag("mic").performMouseInput {
            moveTo(center)
            press(MouseButton.Secondary)
            advanceEventTime(600)
            release(MouseButton.Secondary)
        }
        waitForIdle()
        assertEquals(0, dictation.holdStarts)
        assertEquals(DictationState.Idle, dictation.state.value)

        // left down, right down, then left up must still end the hold
        onNodeWithTag("mic").performMouseInput {
            moveTo(center)
            press(MouseButton.Primary)
        }
        mainClock.advanceTimeBy(600)
        waitForIdle()
        assertEquals(1, dictation.holdStarts)
        assertEquals(DictationState.Listening, dictation.state.value)
        onNodeWithTag("mic").performMouseInput {
            press(MouseButton.Secondary)
            release(MouseButton.Primary)
        }
        waitForIdle()
        assertEquals(1, dictation.stopped)
        assertFalse(dictation.holding)
        onNodeWithTag("mic").performMouseInput { release(MouseButton.Secondary) }
        waitForIdle()
    }

    @Test
    fun accessibilityClickStartsTapModeNotHold() = runComposeUiTest {
        val dictation = FakeDictation()
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithTag("mic").performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals(0, dictation.holdStarts)
        assertFalse(dictation.holding)
        assertEquals(DictationState.Listening, dictation.state.value)
        onNodeWithTag("dictation-status").assertTextEquals("listening, speak now… tap the microphone to finish")
    }

    @Test
    fun sendsOnStopWithPushToTalkSendsOnRelease() = runComposeUiTest {
        val dictation = FakeDictation()
        val voice = VoiceSettings(MemoryPrefs()).apply { sendOnStop = true }
        st = SessionUiState()
        show(QueueSpeech(), voice, dictation)
        onNodeWithTag("mic").performTouchInput { down(center) }
        mainClock.advanceTimeBy(600)
        waitForIdle()
        dictation.hear("ship it")
        waitForIdle()
        onNodeWithTag("mic").performTouchInput { up() }
        waitForIdle()
        assertEquals(1, dictation.stopped)
        dictation.finish("Ship it.")
        waitForIdle()
        assertEquals(listOf("Ship it."), sent)
    }

    @Test
    fun sendMidHoldCancelsCleanlyAndAnotherPaneDisablesMic() = runComposeUiTest {
        val dictation = FakeDictation()
        st = SessionUiState()
        show(QueueSpeech(), VoiceSettings(MemoryPrefs()), dictation)
        onNodeWithTag("mic").performTouchInput { down(center) }
        mainClock.advanceTimeBy(600)
        waitForIdle()
        dictation.hear("hello")
        waitForIdle()
        // tap Send with a second finger while the first holds the mic
        onNodeWithContentDescription("Send").performTouchInput {
            down(1, center)
            up(1)
        }
        waitForIdle()
        assertEquals(1, dictation.cancelled)
        assertEquals(listOf("hello"), sent)
        // releasing after Send does nothing
        onNodeWithTag("mic").performTouchInput { up(0) }
        waitForIdle()
        assertEquals(0, dictation.stopped)

        // another pane's active dictation disables this composer's mic
        dictation.state.value = DictationState.Listening
        waitForIdle()
        onNodeWithTag("mic").assertIsNotEnabled()
    }
}

private fun awaitThat(what: String, ms: Long = 5_000, ok: () -> Boolean) {
    val end = System.nanoTime() + ms * 1_000_000
    while (!ok()) {
        if (System.nanoTime() > end) throw AssertionError("timed out waiting for $what")
        Thread.sleep(5)
    }
}

/** A speech process that takes its text on stdin and runs until [end] or destroyed. */
private class HeldProc : Process() {
    private val sink = StringBuilder()
    private val done = CountDownLatch(1)
    @Volatile var destroyed = false
    fun text(): String = synchronized(sink) { sink.toString() }
    fun end() = done.countDown()
    override fun getOutputStream() = object : java.io.OutputStream() {
        override fun write(b: Int) { synchronized(sink) { sink.append(b.toChar()) } }
    }
    override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
    override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
    override fun waitFor(): Int { done.await(); return 0 }
    override fun exitValue(): Int = 0
    override fun destroy() { destroyed = true; done.countDown() }
}
