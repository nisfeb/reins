package io.nisfeb.reins

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.ui.Cue
import io.nisfeb.reins.ui.Dictation
import io.nisfeb.reins.ui.DictationState
import io.nisfeb.reins.ui.Speech
import io.nisfeb.reins.ui.VoiceCommand
import io.nisfeb.reins.ui.VoiceDesk
import io.nisfeb.reins.ui.QUIET_GRACE_MS
import io.nisfeb.reins.ui.VoiceLoop
import io.nisfeb.reins.ui.VoicePrefs
import io.nisfeb.reins.ui.VoiceStage
import io.nisfeb.reins.ui.spokenReplies
import io.nisfeb.reins.ui.reviewVoiceTurn
import io.nisfeb.reins.ui.spokenReview
import io.nisfeb.reins.reins.ReviewFinding
import io.nisfeb.reins.ui.voiceCommand
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import io.nisfeb.reins.ui.GlassesCamera
import io.nisfeb.reins.ui.LOOK_DEFAULT
import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.ui.lookVoiceTurn
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun said(s: String) = SessionEvent.Output(OutputContent.Text(s))
private fun asked(s: String) = SessionEvent.Output(OutputContent.User(s))
private val turnEnd = SessionEvent.Status("running", "turn end")

private class LoopSpeech(override val paced: Boolean = true) : Speech {
    override val available = true
    val said = mutableListOf<String>()
    val cues = mutableListOf<Cue>()
    override val speaking = MutableStateFlow(false)
    override fun speak(text: String) { said.add(text); speaking.value = true }
    override fun enqueue(text: String) { said.add(text); speaking.value = true }
    override fun stop() { speaking.value = false }
    override fun cue(cue: Cue) { cues.add(cue) }
    fun done() { speaking.value = false }
}

private class LoopDictation : Dictation {
    override val available = true
    override val state = MutableStateFlow<DictationState>(DictationState.Idle)
    private var final: (String) -> Unit = {}
    private var partial: (String) -> Unit = {}
    var starts = 0
    override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) {
        starts++; final = onFinal; partial = onPartial; state.value = DictationState.Listening
    }
    override fun stop() { state.value = DictationState.Working }
    override fun cancel() { state.value = DictationState.Idle }
    fun hearing(words: String) = partial(words)
    fun finish(words: String) { final(words); state.value = DictationState.Idle }
    fun silence() { state.value = DictationState.Idle }
}

private class LoopDesk : VoiceDesk {
    override val sessions = MutableStateFlow<Map<Sid, SessionUiState>>(emptyMap())
    override val summaries = MutableStateFlow<List<SessionSummary>>(emptyList())
    val sent = mutableListOf<Pair<Sid, String>>()
    val answers = mutableListOf<Pair<String, Boolean>>()
    val opened = mutableListOf<Sid>()
    val markedRead = mutableListOf<Pair<Sid, Long>>()
    val drafts = mutableMapOf<Sid, String>()
    var listed = 0
    override fun open(sid: Sid) { opened.add(sid) }
    override fun list() { listed++ }
    override fun markRead(sid: Sid, events: Long) { markedRead.add(sid to events) }
    val pictures = mutableListOf<List<PendingImage>>()
    override fun send(sid: Sid, text: String, images: List<PendingImage>) {
        sent.add(sid to text)
        if (images.isNotEmpty()) pictures.add(images)
    }
    override fun answer(sid: Sid, reqId: String, allow: Boolean) {
        answers.add(reqId to allow)
        update(sid) { it.copy(pendingPermission = null) }
    }
    override fun title(sid: Sid) = summaries.value.firstOrNull { it.sid == sid }?.title ?: sid.key
    override fun cwd(sid: Sid) = "/"
    override fun draft(sid: Sid) = drafts[sid] ?: ""
    override fun clearDraft(sid: Sid) { drafts.remove(sid) }

    fun update(sid: Sid, f: (SessionUiState) -> SessionUiState) {
        sessions.value = sessions.value + (sid to f(sessions.value[sid] ?: SessionUiState()))
    }
    fun arrive(sid: Sid, vararg events: SessionEvent) = update(sid) { st ->
        st.copy(log = st.log + events.mapIndexed { i, e -> (st.log.size + i).toLong() to e })
    }
    fun summary(s: SessionSummary) { summaries.value = summaries.value.filter { it.sid != s.sid } + s }
}

private class LoopPrefs(override var confirmBeforeSend: Boolean = false, override var voiceSpeed: Float = 1.0f) : VoicePrefs

private fun summary(key: String, title: String, turn: TurnState? = null, needs: String? = null, active: Long = 0) =
    SessionSummary(Sid("~zod", key), "~zod", "claude-code", "/", "running", 3, title = title,
        turn = turn, needsAttention = needs, active = active)

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceLoopTest {
    private val speech = LoopSpeech()
    private val dictation = LoopDictation()
    private val desk = LoopDesk()
    private val prefs = LoopPrefs()
    private val a = summary("a", "reins").also { desk.summary(it) }.sid

    private var night = false

    private fun TestScope.loop(): VoiceLoop =
        VoiceLoop(desk, speech, dictation, prefs, backgroundScope, night = { night }, clock = { testScheduler.currentTime })
            .also { it.enabled = true }

    private fun TestScope.settle(ms: Long = 1_000) { advanceTimeBy(ms); runCurrent() }

    private fun history() = desk.update(a) {
        SessionUiState(log = listOf(0L to asked("old"), 1L to said("Old news."), 2L to turnEnd), status = "running")
    }

    @Test
    fun openingSaysNothingAndATapStartsAConversationThatRunsUntilSilence() = runTest {
        history()
        val loop = loop()
        loop.enter(a)
        settle(5_000)
        assertTrue(speech.said.isEmpty(), "what is looked at is not read")
        assertEquals(0, dictation.starts, "and nothing listens unasked")
        desk.arrive(a, said("Something new."))
        settle(5_000)
        assertTrue(speech.said.isEmpty(), "nor what arrives while it is looked at")
        loop.tap()
        settle()
        assertTrue(speech.said.isEmpty(), "a tap listens at once, with no briefing")
        assertEquals(1, dictation.starts)
        dictation.hearing("Run the")
        assertEquals("Run the", loop.heard.value, "what is heard shows as it comes")
        dictation.finish("Run the tests.")
        settle()
        assertEquals(listOf(a to "Run the tests."), desk.sent)
        assertTrue(Cue.Sent in speech.cues)
        desk.arrive(a, asked("Run the tests."), said("All green."))
        settle()
        assertEquals("All green.", speech.said.last(), "the reply is read, history is not")
        desk.arrive(a, turnEnd)
        settle()
        assertEquals(1, dictation.starts, "not while the reply is read")
        speech.done()
        settle()
        assertEquals(Cue.Done, speech.cues.last(), "a tone when the turn is over")
        assertEquals(2, dictation.starts, "then the microphone opens again")
        dictation.silence()
        settle(5_000)
        assertEquals(2, dictation.starts, "silence ends the loop")
        assertFalse(loop.running.value)
        desk.arrive(a, said("Background job finished."), turnEnd)
        settle(5_000)
        assertEquals("All green.", speech.said.last(), "a turn the agent starts itself is not read")
    }

    @Test
    fun aSessionOpenedBeforeHandsFreeIsOnIsWhereATapTalks() = runTest {
        history()
        // the screen enters the session before the switch reaches the loop
        val loop = VoiceLoop(desk, speech, dictation, prefs, backgroundScope, clock = { testScheduler.currentTime })
        loop.enter(a)
        loop.enabled = true
        assertEquals(a, loop.at.value)
        loop.tap()
        settle()
        assertTrue(speech.said.isEmpty(), "the list is not read")
        assertEquals(1, dictation.starts, "it listens in the session")
    }

    @Test
    fun typingQuietsItAndOnlyADictatedTurnIsRead() = runTest {
        history()
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        assertEquals(1, dictation.starts)
        loop.typed(a)
        settle()
        assertFalse(loop.running.value, "a key pressed in the composer ends the conversation")
        assertEquals(DictationState.Idle, dictation.state.value, "and the microphone with it")
        loop.typed(a, sent = true)
        desk.arrive(a, asked("typed this"), said("Typed reply."), turnEnd)
        settle(5_000)
        assertFalse("Typed reply." in speech.said, "a reply to a typed message is not read")

        // a dictated turn: its reply is read, and is in the briefing on coming back
        loop.tap(); settle()
        dictation.finish("Spoken ask."); settle()
        desk.arrive(a, asked("Spoken ask."), said("Spoken reply."), turnEnd)
        settle(); speech.done(); settle()
        assertEquals("Spoken reply.", speech.said.last())
        val said = speech.said.size
        loop.leave(a); settle()
        loop.enter(a); settle(5_000)
        assertEquals(said, speech.said.size, "coming back reads nothing")
    }

    @Test
    fun aTapWhileReadingStopsItAndNothingListens() = runTest {
        history()
        val loop = loop()
        loop.enter(a); loop.tap()
        settle()
        dictation.finish("Explain it.")
        settle()
        desk.arrive(a, asked("Explain it."), said("A long answer."))
        settle()
        assertTrue(speech.speaking.value)
        loop.tap()
        settle(5_000)
        assertFalse(speech.speaking.value)
        assertEquals(1, dictation.starts, "a stopped reading does not listen")
        assertFalse(loop.running.value)
        loop.tap()
        settle()
        assertEquals(2, dictation.starts, "a tap with nothing going on listens")
        loop.tap()
        settle()
        assertFalse(loop.running.value, "a tap while listening to nothing ends the conversation")
        assertEquals(DictationState.Idle, dictation.state.value)
        loop.tap()
        settle()
        dictation.hearing("Fix the")
        settle()
        loop.tap()
        assertEquals(DictationState.Working, dictation.state.value, "a tap while words come finishes them")
    }

    @Test
    fun aPermissionIsAskedAloudAndAnsweredByVoice() = runTest {
        desk.update(a) {
            SessionUiState(log = listOf(0L to asked("clean up")), status = "running",
                pendingPermission = SessionEvent.PermissionRequest("r1", "Bash", """{"command":"rm -r build"}"""))
        }
        loop().run { enter(a); tap() }
        settle()
        assertEquals(Cue.NeedsYou, speech.cues.last(), "asked only once tapped")
        assertTrue("rm -r build" in speech.said[0] && speech.said[0].endsWith("Say allow or deny."), speech.said[0])
        speech.done()
        settle()
        dictation.finish("hmm")
        settle()
        assertTrue(speech.said[1].startsWith("I didn't catch that."), "asked once more")
        speech.done()
        settle()
        dictation.finish("Allow.")
        settle()
        assertEquals(listOf("r1" to true), desk.answers)
        assertEquals("Allowed.", speech.said.last())
    }

    @Test
    fun twoUnclearAnswersLeaveItToTheScreen() = runTest {
        desk.update(a) {
            SessionUiState(log = listOf(0L to asked("clean up")), status = "running",
                pendingPermission = SessionEvent.PermissionRequest("r1", "Bash", """{"command":"ls"}"""))
        }
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()   // the briefing, then the question
        repeat(2) {
            speech.done(); settle()
            dictation.finish("purple")
            settle()
        }
        assertEquals("Answer on the screen.", speech.said.last())
        speech.done()
        settle(5_000)
        assertTrue(desk.answers.isEmpty())
        assertFalse(loop.running.value)
    }

    @Test
    fun aMessageIsReadBackAndSentOnlyOnSend() = runTest {
        history()
        prefs.confirmBeforeSend = true
        loop().run { enter(a); tap() }
        settle(); speech.done(); settle()
        dictation.finish("Fix it")
        settle()
        assertEquals("Fix it. Say send, cancel, or say it again.", speech.said.last())
        assertTrue(desk.sent.isEmpty())
        speech.done(); settle()
        dictation.finish("Fix the build")
        settle()
        assertEquals("Fix the build. Send it?", speech.said.last(), "said again, it replaces the message")
        speech.done(); settle()
        dictation.finish("Send.")
        settle()
        assertEquals(listOf(a to "Fix the build"), desk.sent)
    }

    @Test
    fun aCancelledMessageIsNotSentAndTheMicrophoneOpensAgain() = runTest {
        history()
        prefs.confirmBeforeSend = true
        loop().run { enter(a); tap() }
        settle(); speech.done(); settle()
        dictation.finish("Delete everything")
        settle(); speech.done(); settle()
        dictation.finish("cancel")
        settle()
        assertEquals("Cancelled.", speech.said.last())
        speech.done(); settle()
        assertEquals(3, dictation.starts)
        assertTrue(desk.sent.isEmpty())
    }

    @Test
    fun aLongReplyIsReadInFullWithoutAskingForMore() = runTest {
        history()
        loop().run { enter(a); tap() }
        settle(); speech.done(); settle()
        dictation.finish("Explain it.")
        settle()
        val long = (1..30).joinToString(" ") { "This is sentence number $it of the reply." }
        desk.arrive(a, asked("Explain it."), said(long), turnEnd)
        settle()
        assertEquals(long, speech.said.last())
        speech.done(); settle()
        assertEquals(listOf(long), speech.said, "never truncated or followed by a 'say more' prompt")
        assertEquals(Cue.Done, speech.cues.last())
        assertEquals(listOf(a to 6L), desk.markedRead, "heard reply marks the session read")
        assertEquals(2, dictation.starts)
    }

    @Test
    fun slowerSlowsTheVoiceAndListensAgain() = runTest {
        history()
        loop().run { enter(a); tap() }
        settle(); speech.done(); settle()
        dictation.finish("Slower.")
        settle()
        assertEquals(0.85f, prefs.voiceSpeed)
        assertEquals("Slower.", speech.said.last())
        speech.done(); settle()
        assertEquals(2, dictation.starts)
        assertTrue(desk.sent.isEmpty())
    }

    @Test
    fun readThatAgainRepeatsTheLastReply() = runTest {
        history()
        loop().run { enter(a); tap() }
        settle(); speech.done(); settle()
        dictation.finish("read that again")
        settle()
        assertEquals("Old news.", speech.said.last())
    }

    @Test
    fun sayingSessionsReadsTheListAndANameOpensOne() = runTest {
        history()
        val b = summary("b", "lattice", active = 5).also { desk.summary(it) }.sid
        desk.update(b) { SessionUiState(log = listOf(0L to said("Ready.")), status = "running") }
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.finish("Sessions.")
        settle()
        assertEquals(1, desk.listed)
        assertNull(loop.at.value)
        assertTrue(speech.said.last().startsWith("2 live sessions."), speech.said.last())
        speech.done(); settle()
        dictation.finish("lattice")
        settle()
        assertEquals(listOf(b), desk.opened)
        assertEquals(b, loop.at.value)
        assertTrue(speech.said.last().startsWith("lattice."), speech.said.last())
    }

    @Test
    fun otherSessionsAreAnnouncedAndNextSessionGoesThere() = runTest {
        history()
        val b = summary("b", "lattice", turn = TurnState.Working).also { desk.summary(it) }
        desk.update(b.sid) { SessionUiState(log = listOf(0L to said("Done.")), status = "running") }
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.silence()
        settle(5_000)
        val said = speech.said.size
        desk.summary(b.copy(turn = TurnState.Idle))
        settle()
        assertEquals(Cue.Done, speech.cues.last(), "a tone")
        desk.summary(b.copy(turn = TurnState.Idle, needsAttention = "pick a branch"))
        settle()
        assertEquals(Cue.NeedsYou, speech.cues.last())
        assertEquals(said, speech.said.size, "but nothing said unasked")
        loop.tap()
        settle()
        assertEquals(said, speech.said.size, "nor when the user next talks here")
        dictation.finish("next session")
        settle()
        assertEquals(listOf(b.sid), desk.opened)
        assertEquals(b.sid, loop.at.value)
    }

    // other sessions working, then a quiet loop in [a], ready for their news
    private fun TestScope.others(vararg names: String): Pair<VoiceLoop, List<SessionSummary>> {
        history()
        val them = names.map { n -> summary(n, n, turn = TurnState.Working).also { desk.summary(it) } }
        them.forEach { s -> desk.update(s.sid) { SessionUiState(log = listOf(0L to said("Done.")), status = "running") } }
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.silence()
        settle(5_000)
        return loop to them
    }

    @Test
    fun aTapInASessionListensThereAndReadsNoNews() = runTest {
        val (loop, them) = others("lattice", "orrery", "talon")
        val b = them.first()
        them.forEach { desk.summary(it.copy(turn = TurnState.Idle)) }
        desk.summary(b.copy(turn = TurnState.Idle, needsAttention = "pick a branch"))
        settle()
        val before = speech.said.size
        val starts = dictation.starts
        loop.tap()
        settle()
        assertEquals(before, speech.said.size, "no other session's status is read")
        assertEquals(starts + 1, dictation.starts, "it listens at once")
        assertEquals(a, loop.at.value)
        assertEquals(0, desk.listed)
    }

    @Test
    fun atNightOtherSessionsWaitUntilTheUserSpeaks() = runTest {
        history()
        val b = summary("b", "lattice", turn = TurnState.Working).also { desk.summary(it) }
        desk.update(b.sid) { SessionUiState(log = listOf(0L to said("Done.")), status = "running") }
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.silence()
        settle(5_000)
        night = true
        val before = speech.said.size
        val cues = speech.cues.size
        desk.summary(b.copy(turn = TurnState.Idle))
        settle(60_000)
        assertEquals(before, speech.said.size, "a loop finishing at night says nothing")
        assertEquals(cues, speech.cues.size, "not even a tone")
        // morning: a tap listens here, and the news stays unsaid
        night = false
        val starts = dictation.starts
        loop.tap()
        settle()
        assertEquals(before, speech.said.size)
        assertEquals(starts + 1, dictation.starts)
    }

    @Test
    fun atNightALongTurnEndsWithoutASoundAndWaitsForAgain() = runTest {
        history()
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.finish("Run the overnight job.")
        settle()
        night = true
        val starts = dictation.starts
        val cues = speech.cues.size
        settle(QUIET_GRACE_MS + 60_000)
        desk.arrive(a, asked("Run the overnight job."), said("All done overnight."), turnEnd)
        settle(10_000)
        assertFalse("All done overnight." in speech.said, "not read while the user sleeps")
        assertEquals(cues, speech.cues.size, "no tone")
        assertEquals(starts, dictation.starts, "and the microphone stays shut")
        assertFalse(loop.running.value)
        night = false
        loop.tap(); settle()
        dictation.finish("read that again")
        settle()
        assertEquals("All done overnight.", speech.said.last(), "kept for the morning")
    }

    @Test
    fun atNightAReplyJustAskedForIsStillRead() = runTest {
        history()
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        night = true
        dictation.finish("What time is it?")
        settle()
        desk.arrive(a, asked("What time is it?"), said("Late."), turnEnd)
        settle()
        assertEquals("Late.", speech.said.last(), "the user just spoke: the answer is read")
    }

    @Test
    fun hereItIsNotAnnounced() = runTest {
        history()
        desk.summary(summary("a", "reins", turn = TurnState.Working))
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.silence()
        settle(5_000)
        val before = speech.said.size
        desk.summary(summary("a", "reins", turn = TurnState.Idle))
        settle()
        assertEquals(before, speech.said.size)
    }

    @Test
    fun offStopsEverything() = runTest {
        history()
        val loop = loop()
        loop.enter(a); loop.tap()
        settle()
        assertEquals(1, dictation.starts)
        loop.enabled = false
        settle(5_000)
        assertFalse(speech.speaking.value)
        assertEquals(DictationState.Idle, dictation.state.value)
        assertFalse(loop.running.value)
        loop.tap()
        settle()
        assertEquals(1, dictation.starts, "a tap does nothing with hands-free off")
    }

    // pure parts

    @Test
    fun commandsDependOnWhereTheyAreSaid() {
        assertNull(voiceCommand("No."), "a no to the agent's question is a message")
        assertEquals(VoiceCommand.Cancel, voiceCommand("No.", VoiceStage.Confirm))
        assertEquals(VoiceCommand.Send, voiceCommand("Yes, send it.", VoiceStage.Confirm))
        assertEquals(VoiceCommand.Stop, voiceCommand("That's all."))
        assertEquals(VoiceCommand.Next, voiceCommand("Next session."))
        assertEquals(VoiceCommand.Again, voiceCommand("Read that again"))
        assertEquals(VoiceCommand.Stop, voiceCommand("Stop."))
        assertEquals(VoiceCommand.Stop, voiceCommand("Okay, I'm done."))
        assertEquals(VoiceCommand.Stop, voiceCommand("Stop listening, please"))
        assertNull(voiceCommand("stop the build"), "only the whole utterance is a command")
        assertNull(voiceCommand("read that again and fix the test"))
    }

    @Test
    fun codeIsNamedNotDropped() {
        val md = "Here it is:\n\n```kotlin\nfun a() = 1\nfun b() = 2\nfun c() = 3\n```\n\nDone."
        assertEquals("Here it is: A 3 line Kotlin block. Done.", spokenReplies(listOf(0L to said(md)), -1L).single().second)
        assertEquals("A one line code block.", spokenReplies(listOf(0L to said("```\nls\n```")), -1L).single().second)
    }

    @Test
    fun aLookIsAskedForInPlainWordsOnly() {
        assertEquals(LOOK_DEFAULT, lookVoiceTurn("Look."))
        assertEquals(LOOK_DEFAULT, lookVoiceTurn("take a picture"))
        assertEquals(LOOK_DEFAULT, lookVoiceTurn("What am I looking at?"))
        assertEquals(LOOK_DEFAULT, lookVoiceTurn("please have a look"))
        assertEquals("Look, what plant is this?", lookVoiceTurn("Look, what plant is this?"))
        assertEquals("Take a picture and read the sign.", lookVoiceTurn("Take a picture and read the sign."))
        assertEquals("look and tell me the price", lookVoiceTurn("look and tell me the price"))
        assertNull(lookVoiceTurn("Look into the failing test."))
        assertNull(lookVoiceTurn("look at this function again"))
        assertNull(lookVoiceTurn("Run the tests."))
        assertNull(lookVoiceTurn("I took a picture yesterday"))
    }

    private class Lens(override val available: Boolean = true, val result: () -> Result<ByteArray>) : GlassesCamera {
        val asks = mutableListOf<Boolean>()
        override suspend fun capture(interactive: Boolean): Result<ByteArray> { asks.add(interactive); return result() }
    }

    private fun jpeg(): ByteArray = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB), "jpg", it)
    }.toByteArray()

    private fun TestScope.lookLoop(lens: Lens): VoiceLoop =
        VoiceLoop(desk, speech, dictation, prefs, backgroundScope, night = { night }, clock = { testScheduler.currentTime }, glasses = lens)
            .also { it.enabled = true }

    @Test
    fun aLookSendsAPictureFromTheGlassesWithoutAsking() = runTest {
        history()
        prefs.confirmBeforeSend = true
        val lens = Lens { Result.success(jpeg()) }
        val loop = lookLoop(lens)
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.finish("Look, what plant is this?")
        settle(); speech.done(); settle()
        assertEquals(listOf(false), lens.asks, "hands-free never starts the Meta AI setup")
        assertEquals(listOf(a to "Look, what plant is this?"), desk.sent, "sent at once, not read back")
        assertEquals(1, desk.pictures.single().size)
        assertTrue("Looking." in speech.said)
        assertTrue(Cue.Sent in speech.cues)
    }

    @Test
    fun aLookThatFailsSaysWhyAndSendsNothing() = runTest {
        history()
        val lens = Lens { Result.failure(IllegalStateException("the glasses didn't connect")) }
        val loop = lookLoop(lens)
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.finish("take a picture")
        settle(); speech.done(); settle()
        assertTrue(desk.sent.isEmpty())
        assertTrue("No picture: the glasses didn't connect." in speech.said)
        speech.done(); settle()
        assertEquals(2, dictation.starts, "and listens again")
    }

    @Test
    fun aLookWithNoGlassesSaysSo() = runTest {
        history()
        val loop = lookLoop(Lens(available = false) { error("not asked") })
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.finish("look")
        settle()
        assertTrue(desk.sent.isEmpty())
        assertTrue("There's no glasses camera here." in speech.said)
    }

    @Test
    fun aReviewIsAskedForInPlainWordsOnly() {
        assertEquals("/review", reviewVoiceTurn("Review this."))
        assertEquals("/review", reviewVoiceTurn("start a peer review"))
        assertEquals("/review", reviewVoiceTurn("Please do a review"))
        assertEquals("/review neon", reviewVoiceTurn("Have Neon review this"))
        assertEquals("/review neon pr=12", reviewVoiceTurn("ask Gemini to review PR 12"))
        assertEquals("/review claude pr=7", reviewVoiceTurn("review pull request 7 with Claude"))
        assertEquals("/review pr=3", reviewVoiceTurn("review PR number 3"))
        assertEquals("/review stop", reviewVoiceTurn("Stop the review."))
        assertEquals("/review stop", reviewVoiceTurn("cancel review"))
        // work for the agent, not a review
        assertNull(reviewVoiceTurn("review"))
        assertNull(reviewVoiceTurn("review the parser and fix the bug"))
        assertNull(reviewVoiceTurn("review this and then push"))
        assertNull(reviewVoiceTurn("reviewer"))
        assertNull(reviewVoiceTurn("what did the review say"))
    }

    @Test
    fun aReviewIsSaidAsItMoves() {
        fun rv(round: Int, status: String, open: Int = 0, comment: String? = null) = OutputContent.Review(
            "rv1", "neon", null, round, 3, status, summary = "isEven is inverted.",
            findings = List(open) { ReviewFinding(it + 1, "major", "bug $it") }, comment = comment)
        assertEquals("Neon is reviewing.", spokenReview(rv(1, "reviewing")))
        assertEquals("Neon is checking the fix.", spokenReview(rv(2, "reviewing")))
        assertEquals("Neon found 2 issues and sent them to the agent. isEven is inverted.", spokenReview(rv(1, "author", 2)))
        assertEquals("Neon passed the review after 2 rounds, and commented on the PR.", spokenReview(rv(2, "pass", comment = "https://x")))
        assertEquals("Neon still sees 1 issue after 3 rounds. It's over to you.", spokenReview(rv(3, "cap", 1)))
    }

    @Test
    fun aSpokenReviewIsSentAtOnceAndFollowedToItsEnd() = runTest {
        prefs.confirmBeforeSend = true   // a review is a command: never read back
        history()
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.finish("Have Neon review PR 12")
        settle()
        assertEquals(listOf(a to "/review neon pr=12"), desk.sent)
        fun rv(round: Int, status: String, open: Int = 0) = SessionEvent.Output(OutputContent.Review(
            "rv1", "neon", null, round, 3, status, findings = List(open) { ReviewFinding(it + 1, "major", "bug") }))
        desk.arrive(a, SessionEvent.Output(OutputContent.Note("starting a review")), rv(1, "reviewing"))
        settle()
        assertEquals("Neon is reviewing.", speech.said.last())
        desk.arrive(a, rv(1, "author", 1), said("Fixed it."), turnEnd)
        settle()
        assertEquals(listOf("Neon found 1 issue and sent it to the agent.", "Fixed it."), speech.said.takeLast(2))
        speech.done(); settle()
        assertEquals(1, dictation.starts, "the author's turn ending is not the end of the review")
        desk.arrive(a, rv(2, "reviewing"), rv(2, "pass"))
        settle()
        assertEquals("Neon passed the review after 2 rounds.", speech.said.last())
        speech.done(); settle()
        assertEquals(Cue.Done, speech.cues.last())
        assertEquals(2, dictation.starts, "then the microphone opens again")

        // a review that cannot start says why, and ends there
        dictation.finish("stop the review")
        settle()
        assertEquals(a to "/review stop", desk.sent.last())
        desk.arrive(a, SessionEvent.Output(OutputContent.Note("no review is running")))
        settle()
        assertEquals("No review is running", speech.said.last())
        speech.done(); settle()
        assertEquals(3, dictation.starts)
    }

    @Test
    fun anOlderHarnessThatTakesNoReviewIsNotWaitedOn() = runTest {
        history()
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.finish("review this")
        settle()
        assertEquals(listOf(a to "/review"), desk.sent)
        // no note, no review block: the agent got the turn and answered it
        desk.arrive(a, said("Looks fine to me."), turnEnd)
        settle()
        assertEquals("Looks fine to me.", speech.said.last())
        speech.done(); settle()
        assertEquals(2, dictation.starts, "the microphone opens again")
    }

    @Test
    fun aSessionThatCannotBeReviewedSaysSo() = runTest {
        desk.summary(summary("a", "reins").copy(agentId = "shell"))
        history()
        val loop = loop()
        loop.enter(a); loop.tap()
        settle(); speech.done(); settle()
        dictation.finish("review this")
        settle()
        assertTrue(desk.sent.isEmpty())
        assertEquals("Only a Claude or Antigravity project session can be reviewed.", speech.said.last())
    }

    @Test
    fun aTypedDraftIsPrependedToSpokenTextAndClearedOnSend() = runTest {
        history()
        desk.drafts[a] = "fleet set reins: ~fus http://localhost:8131, ~dux http://localhost:8132"
        val loop = loop()
        loop.enter(a); loop.tap()
        settle()
        assertTrue(loop.drafting.value)
        dictation.finish("Fix the speech to text prefix.")
        settle()
        assertEquals(
            listOf(a to "fleet set reins: ~fus http://localhost:8131, ~dux http://localhost:8132 Fix the speech to text prefix."),
            desk.sent,
        )
        assertEquals("", desk.draft(a), "draft is cleared after send")
        assertEquals(1L, loop.draftCleared.value[a], "composer is notified to clear the field")
        // next turn in the same conversation sends without the old prefix
        desk.arrive(a, asked(desk.sent.single().second), said("Done."), turnEnd)
        settle(); speech.done(); settle()
        dictation.finish("Run tests.")
        settle()
        assertEquals(a to "Run tests.", desk.sent.last())
    }

    @Test
    fun aTypedDraftEndingWithNewlinesPreservesWhitespace() = runTest {
        history()
        desk.drafts[a] = "fleet set reins: ~fus http://localhost:8131\n\n"
        val loop = loop()
        loop.enter(a); loop.tap()
        settle()
        dictation.finish("Fix this")
        settle()
        assertEquals(listOf(a to "fleet set reins: ~fus http://localhost:8131\n\nFix this"), desk.sent)
        assertEquals("", desk.draft(a))
    }

    @Test
    fun voiceCommandsAndSilenceLeaveATypedDraftIntact() = runTest {
        history()
        desk.drafts[a] = "keep this prefix"
        val loop = loop()
        loop.enter(a); loop.tap()
        settle()
        dictation.finish("slower")
        settle(); speech.done(); settle()
        assertEquals("keep this prefix", desk.draft(a), "slower does not clear draft")
        assertTrue(desk.sent.isEmpty())
        dictation.finish("stop")
        settle(); speech.done(); settle()
        assertEquals("keep this prefix", desk.draft(a), "stop does not clear draft")
        assertNull(loop.draftCleared.value[a])
        loop.tap(); settle()
        dictation.silence()
        settle()
        assertEquals("keep this prefix", desk.draft(a), "silence does not clear draft")
    }

    @Test
    fun confirmBeforeSendReadsBackCombinedDraftKeepsItOnCancelAndSendsItOnSend() = runTest {
        history()
        prefs.confirmBeforeSend = true
        desk.drafts[a] = "prefix:"
        val loop = loop()
        loop.enter(a); loop.tap()
        settle()
        dictation.finish("wrong thing")
        settle()
        assertEquals("prefix: wrong thing. Say send, cancel, or say it again.", speech.said.last())
        speech.done(); settle()
        dictation.finish("cancel")
        settle(); speech.done(); settle()
        assertEquals("prefix:", desk.draft(a), "cancelled message leaves draft intact")
        assertTrue(desk.sent.isEmpty())
        dictation.finish("right thing")
        settle()
        assertEquals("prefix: right thing. Say send, cancel, or say it again.", speech.said.last())
        speech.done(); settle()
        dictation.finish("actually better thing")
        settle()
        assertEquals("prefix: actually better thing. Send it?", speech.said.last())
        speech.done(); settle()
        dictation.finish("send")
        settle()
        assertEquals(listOf(a to "prefix: actually better thing"), desk.sent)
        assertEquals("", desk.draft(a))
    }

    @Test
    fun aTypedDraftPreventsReviewStartShortcutButStillAllowsStopReview() = runTest {
        history()
        desk.drafts[a] = "Context: PR 42."
        val loop = loop()
        loop.enter(a); loop.tap()
        settle()
        dictation.finish("stop the review")
        settle()
        assertEquals(listOf(a to "/review stop"), desk.sent)
        assertEquals("Context: PR 42.", desk.draft(a), "stopping a review leaves the typed draft intact")
        desk.arrive(a, SessionEvent.Output(OutputContent.Note("no review is running")))
        settle(); speech.done(); settle()

        dictation.finish("review this")
        settle()
        assertEquals(a to "Context: PR 42. review this", desk.sent.last())
        assertEquals("", desk.draft(a))
    }

    @Test
    fun aLookWithATypedDraftCombinesThemAndClearsOnlyWhenSent() = runTest {
        history()
        desk.drafts[a] = "Context:"
        val failLoop = lookLoop(Lens { Result.failure(IllegalStateException("no camera")) })
        failLoop.enter(a); failLoop.tap()
        settle()
        dictation.finish("take a picture")
        settle(); speech.done(); settle()
        assertEquals("Context:", desk.draft(a), "failed capture keeps the draft")
        failLoop.quiet()

        val okLoop = lookLoop(Lens {
            // simulate a draft change arriving while the glasses capture is in flight
            desk.drafts[a] = "Context updated:"
            Result.success(jpeg())
        })
        okLoop.enter(a); okLoop.tap()
        settle()
        dictation.finish("Look, what plant is this?")
        settle(); speech.done(); settle()
        assertEquals(listOf(a to "Context updated: Look, what plant is this?"), desk.sent)
        assertEquals("", desk.draft(a))
    }

    @Test
    fun listenForMessageClearsStaleHeardBeforeAdvertisingDrafting() = runTest {
        history()
        desk.drafts[a] = "prefix"
        val loop = loop()
        loop.enter(a); loop.tap()
        settle()
        dictation.hearing("slower")
        dictation.finish("slower")
        settle(); speech.done()
        // advance past speaking but still inside HANDS_FREE_LISTEN_DELAY_MS (before listen() clears _heard)
        advanceTimeBy(100); runCurrent()
        assertTrue(loop.drafting.value, "next message listen is active during listen delay")
        assertEquals("", loop.heard.value, "stale words from the prior turn are cleared before drafting turns true")
    }
}
