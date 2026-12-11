package io.nisfeb.reins

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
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
import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.Speech
import io.nisfeb.reins.ui.VoiceDesk
import io.nisfeb.reins.ui.VoiceLoop
import io.nisfeb.reins.ui.VoicePrefs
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
    override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) { starts++; state.value = DictationState.Listening }
    override fun stop() { state.value = DictationState.Idle }
    override fun cancel() { state.value = DictationState.Idle }
}

private class MicDesk(sid: Sid) : VoiceDesk {
    override val sessions = MutableStateFlow(mapOf(sid to SessionUiState(log = listOf(0L to SessionEvent.Output(OutputContent.Text("hi"))), status = "running")))
    override val summaries = MutableStateFlow(listOf(SessionSummary(sid, "~zod", "claude-code", "/", "running", 1, title = "reins")))
    var listed = 0
    override fun open(sid: Sid) {}
    override fun list() { listed++ }
    override fun send(sid: Sid, text: String, images: List<PendingImage>) {}
    override fun answer(sid: Sid, reqId: String, allow: Boolean) {}
    override fun title(sid: Sid) = "reins"
    override fun cwd(sid: Sid) = "/"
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
}
