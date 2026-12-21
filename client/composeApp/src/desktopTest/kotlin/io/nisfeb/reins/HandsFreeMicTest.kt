package io.nisfeb.reins

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.Dictation
import io.nisfeb.reins.ui.DictationState
import io.nisfeb.reins.ui.LocalDictation
import io.nisfeb.reins.ui.LocalSpeech
import io.nisfeb.reins.ui.LocalVoiceLoop
import io.nisfeb.reins.ui.LocalVoiceSettings
import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.Speech
import io.nisfeb.reins.ui.VoiceDesk
import io.nisfeb.reins.ui.VoiceLoop
import io.nisfeb.reins.ui.VoicePrefs
import io.nisfeb.reins.ui.VoiceSettings
import io.nisfeb.reins.urbit.MemoryPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals

private class MicSpeech : Speech {
    override val available = true
    val said = mutableListOf<String>()
    override val speaking = MutableStateFlow(false)
    override fun speak(text: String) { said.add(text) }
    override fun enqueue(text: String) { said.add(text) }
    override fun stop() {}
}

private class MicDictation : Dictation {
    override val available = true
    override val state = MutableStateFlow<DictationState>(DictationState.Idle)
    var starts = 0
    private var partial: (String) -> Unit = {}
    private var final: (String) -> Unit = {}
    override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) {
        starts++; partial = onPartial; final = onFinal; state.value = DictationState.Listening
    }
    override fun stop() { state.value = DictationState.Idle }
    override fun cancel() { state.value = DictationState.Idle }
    fun hearing(words: String) = partial(words)
    fun finish(words: String) { final(words); state.value = DictationState.Idle }
    fun goIdleFirst() { state.value = DictationState.Idle }
    fun deliverFinalAfterIdle(words: String) { final(words) }
}

private class MicDesk(sid: Sid) : VoiceDesk {
    override val sessions = MutableStateFlow(mapOf(sid to SessionUiState(log = listOf(0L to SessionEvent.Output(OutputContent.Text("hi"))), status = "running")))
    override val summaries = MutableStateFlow(listOf(SessionSummary(sid, "~zod", "claude-code", "/", "running", 1, title = "reins")))
    val sent = mutableListOf<Pair<Sid, String>>()
    val drafts = mutableMapOf<Sid, String>()
    var listed = 0
    override fun open(sid: Sid) {}
    override fun list() { listed++ }
    override fun send(sid: Sid, text: String, images: List<PendingImage>) { sent.add(sid to text) }
    override fun answer(sid: Sid, reqId: String, allow: Boolean) {}
    override fun title(sid: Sid) = "reins"
    override fun cwd(sid: Sid) = "/"
    override fun draft(sid: Sid) = drafts[sid] ?: ""
    override fun clearDraft(sid: Sid) { drafts.remove(sid) }
}

private class MicPrefs(override var confirmBeforeSend: Boolean = false, override var voiceSpeed: Float = 1.0f) : VoicePrefs

@OptIn(ExperimentalTestApi::class)
class HandsFreeMicTest {
    private val a = Sid("~zod", "a")

    private fun run(onAtStart: Boolean, inPane: Boolean) = runComposeUiTest {
        val speech = MicSpeech()
        val dictation = MicDictation()
        val desk = MicDesk(a)
        var on by mutableStateOf(onAtStart)
        var loopRef: VoiceLoop? = null
        setContent {
            val scope = rememberCoroutineScope()
            val loop = remember { VoiceLoop(desk, speech, dictation, MicPrefs(), scope).also { loopRef = it } }
            LaunchedEffect(loop, on) { loop.enabled = on }
            CompositionLocalProvider(LocalSpeech provides speech, LocalDictation provides dictation, LocalVoiceLoop provides loop.takeIf { on }) {
                SessionScreen("reins", desk.sessions.value[a]!!, {}, { _, _ -> }, {}, {},
                    showBack = !inPane, sid = a, voiceHere = if (inPane) true else null)
            }
        }
        waitForIdle()
        if (!on) { on = true; waitForIdle() }
        val loop = loopRef!!
        assertEquals(a, loop.at.value, "the loop knows the session on screen")
        onNodeWithContentDescription("Talk").performClick()
        mainClock.advanceTimeBy(3_000)
        waitForIdle()
        assertEquals(0, desk.listed)
        assertEquals(emptyList(), speech.said, "the list is not read")
        assertEquals(1, dictation.starts, "it listens in the session")
    }

    @Test fun onAlready() = run(onAtStart = true, inPane = false)
    @Test fun turnedOnInSession() = run(onAtStart = false, inPane = false)
    @Test fun inAPane() = run(onAtStart = true, inPane = true)

    @Test fun handsFreeAppendsAfterTypedTextAndClearsComposerOnSend() = runComposeUiTest {
        val speech = MicSpeech()
        val dictation = MicDictation()
        val desk = MicDesk(a)
        setContent {
            val scope = rememberCoroutineScope()
            val loop = remember { VoiceLoop(desk, speech, dictation, MicPrefs(), scope).also { it.enabled = true } }
            CompositionLocalProvider(LocalSpeech provides speech, LocalDictation provides dictation, LocalVoiceLoop provides loop) {
                SessionScreen(
                    "reins", desk.sessions.value[a]!!, {}, { _, _ -> }, {}, {},
                    sid = a,
                    initialDraft = desk.draft(a),
                    onDraftChange = { if (it.isEmpty()) desk.drafts.remove(a) else desk.drafts[a] = it },
                )
            }
        }
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("fleet set reins: ~fus")
        waitForIdle()
        assertEquals("fleet set reins: ~fus", desk.draft(a))

        onNodeWithContentDescription("Talk").performClick()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(1, dictation.starts)

        dictation.hearing("fix the bug")
        waitForIdle()
        onNodeWithText("fleet set reins: ~fus fix the bug").assertExists()
        assertEquals("fleet set reins: ~fus", desk.draft(a), "partial preview does not double-store spoken words")
        // Composer is read-only and Send is disabled while previewing so partial words cannot be edited or double-sent
        onNode(hasSetTextAction()).assertDoesNotExist()
        onNodeWithContentDescription("Send").assertIsNotEnabled()
        // A blank partial after a non-blank partial restores the base draft rather than leaving stale words
        dictation.hearing("")
        waitForIdle()
        onNodeWithText("fleet set reins: ~fus").assertExists()

        dictation.finish("fix the bug now")
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(listOf(a to "fleet set reins: ~fus fix the bug now"), desk.sent)
        assertEquals("", desk.draft(a))
        onNode(hasSetTextAction()).assertTextEquals("")
    }

    @Test fun handsFreeStopCommandRestoresTypedDraftInComposer() = runComposeUiTest {
        val speech = MicSpeech()
        val dictation = MicDictation()
        val desk = MicDesk(a)
        setContent {
            val scope = rememberCoroutineScope()
            val loop = remember { VoiceLoop(desk, speech, dictation, MicPrefs(), scope).also { it.enabled = true } }
            CompositionLocalProvider(LocalSpeech provides speech, LocalDictation provides dictation, LocalVoiceLoop provides loop) {
                SessionScreen(
                    "reins", desk.sessions.value[a]!!, {}, { _, _ -> }, {}, {},
                    sid = a,
                    initialDraft = desk.draft(a),
                    onDraftChange = { if (it.isEmpty()) desk.drafts.remove(a) else desk.drafts[a] = it },
                )
            }
        }
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("prefix text")
        waitForIdle()
        onNodeWithContentDescription("Talk").performClick()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        dictation.hearing("stop")
        waitForIdle()
        dictation.finish("stop")
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(emptyList(), desk.sent)
        assertEquals("prefix text", desk.draft(a))
        onNode(hasSetTextAction()).assertTextEquals("prefix text")
    }

    @Test fun composerDictationWithSendOnStopAppendsAndSendsPrefix() = runComposeUiTest {
        val dictation = MicDictation()
        val settings = VoiceSettings(MemoryPrefs()).apply { sendOnStop = true }
        val sent = mutableListOf<String>()
        setContent {
            CompositionLocalProvider(LocalDictation provides dictation, LocalVoiceSettings provides settings) {
                SessionScreen(
                    "reins", SessionUiState(status = "running"),
                    onSend = { sent.add(it) },
                    onAnswerPermission = { _, _ -> },
                    onEnd = {},
                    onBack = {},
                )
            }
        }
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("prefix:")
        waitForIdle()
        onNodeWithContentDescription("Dictate").performClick()
        waitForIdle()
        assertEquals(1, dictation.starts)
        dictation.finish("spoken part")
        waitForIdle()
        assertEquals(listOf("prefix: spoken part"), sent)
        onNode(hasSetTextAction()).assertTextEquals("")
    }

    @Test fun composerDictationSilenceDoesNotCancelLaterHandsFreeListen() = runComposeUiTest {
        val speech = MicSpeech()
        val dictation = MicDictation()
        val desk = MicDesk(a)
        var handsFree by mutableStateOf(false)
        setContent {
            val scope = rememberCoroutineScope()
            val loop = remember { VoiceLoop(desk, speech, dictation, MicPrefs(), scope) }
            LaunchedEffect(loop, handsFree) { loop.enabled = handsFree }
            CompositionLocalProvider(
                LocalSpeech provides speech,
                LocalDictation provides dictation,
                LocalVoiceLoop provides loop.takeIf { handsFree },
            ) {
                SessionScreen(
                    "reins", desk.sessions.value[a]!!, {}, { _, _ -> }, {}, {},
                    sid = a,
                    initialDraft = desk.draft(a),
                    onDraftChange = { if (it.isEmpty()) desk.drafts.remove(a) else desk.drafts[a] = it },
                )
            }
        }
        waitForIdle()
        // start non-hands-free dictation and end in silence
        onNodeWithContentDescription("Dictate").performClick()
        waitForIdle()
        dictation.goIdleFirst()
        waitForIdle()
        // a late onFinal arriving after Idle + manual edit must not overwrite newly typed text
        onNode(hasSetTextAction()).performTextInput("prefix")
        waitForIdle()
        dictation.deliverFinalAfterIdle("stale words")
        waitForIdle()
        onNode(hasSetTextAction()).assertTextEquals("prefix")
        // now enable hands-free and start listening; sending clears the field without cancelling hands-free
        handsFree = true
        waitForIdle()
        onNodeWithContentDescription("Talk").performClick()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(DictationState.Listening, dictation.state.value)
        dictation.finish("hello")
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(listOf(a to "prefix hello"), desk.sent)
        onNode(hasSetTextAction()).assertTextEquals("")
    }

    @Test fun togglingHandsFreeOffAndOnAfterSendKeepsNewTypedDraft() = runComposeUiTest {
        val speech = MicSpeech()
        val dictation = MicDictation()
        val desk = MicDesk(a)
        var handsFree by mutableStateOf(true)
        setContent {
            val scope = rememberCoroutineScope()
            val loop = remember { VoiceLoop(desk, speech, dictation, MicPrefs(), scope) }
            LaunchedEffect(loop, handsFree) { loop.enabled = handsFree }
            CompositionLocalProvider(
                LocalSpeech provides speech,
                LocalDictation provides dictation,
                LocalVoiceLoop provides loop.takeIf { handsFree },
            ) {
                SessionScreen(
                    "reins", desk.sessions.value[a]!!, {}, { _, _ -> }, {}, {},
                    sid = a,
                    initialDraft = desk.draft(a),
                    onDraftChange = { if (it.isEmpty()) desk.drafts.remove(a) else desk.drafts[a] = it },
                )
            }
        }
        waitForIdle()
        // 1. Send once with a draft so draftCleared[a] becomes 1
        onNode(hasSetTextAction()).performTextInput("first prefix")
        waitForIdle()
        onNodeWithContentDescription("Talk").performClick()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        dictation.finish("spoken")
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(listOf(a to "first prefix spoken"), desk.sent)
        onNode(hasSetTextAction()).assertTextEquals("")

        // 2. Turn hands-free off, type a new draft, and turn hands-free back on
        handsFree = false
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("second prefix")
        waitForIdle()
        handsFree = true
        waitForIdle()

        // Both composer field and store draft must keep the newly typed text
        assertEquals("second prefix", desk.draft(a))
        onNode(hasSetTextAction()).assertTextEquals("second prefix")
    }
}
