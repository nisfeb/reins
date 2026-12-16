package io.nisfeb.reins

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.DesktopBluetoothAudio
import io.nisfeb.reins.ui.Dictation
import io.nisfeb.reins.ui.DictationState
import io.nisfeb.reins.ui.LocalDictation
import io.nisfeb.reins.ui.LocalSpeech
import io.nisfeb.reins.ui.LocalVoiceLoop
import io.nisfeb.reins.ui.MicReadyGate
import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.Speech
import io.nisfeb.reins.ui.VoiceDesk
import io.nisfeb.reins.ui.VoiceDoing
import io.nisfeb.reins.ui.VoiceLoop
import io.nisfeb.reins.ui.VoicePrefs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MicReadyGateTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    // -- MicReadyGate -------------------------------------------------------

    private fun shorts(vararg v: Int) = ShortArray(v.size) { v[it].toShort() }

    @Test
    fun rejectsZerosFlatDcTinyFlickerAndSingleClick() {
        val g = MicReadyGate(requiredChunks = 3, minPeak = 2)
        val zeros = ShortArray(80)
        val flatDc = ShortArray(80) { 25 }
        val flicker = shorts(0, 1, 0, -1, 0, 0)
        val live = shorts(-12, 18, -5, 9, 22, -14)

        repeat(5) { assertFalse(g.feedShorts(zeros, zeros.size)) }
        repeat(5) { assertFalse(g.feedShorts(flatDc, flatDc.size)) }
        repeat(5) { assertFalse(g.feedShorts(flicker, flicker.size)) }

        // A single click/pop followed by zeros resets the streak
        assertFalse(g.feedShorts(live, live.size))
        assertFalse(g.feedShorts(zeros, zeros.size))
        assertFalse(g.feedShorts(live, live.size))
        assertFalse(g.feedShorts(live, live.size))
        assertTrue(g.feedShorts(live, live.size), "third consecutive live chunk confirms ready")
        assertTrue(g.isReady)
    }

    @Test
    fun waitsOutBluetoothSettleWindowAndResetsOnRouteSwitch() {
        var now = 1_000L
        val g = MicReadyGate(requiredChunks = 3, minPeak = 2, settleMs = 400L, clock = { now })
        val live = FloatArray(80) { if (it % 2 == 0) 0.01f else -0.01f }

        g.routeActive()
        assertFalse(g.feedFloats(live))
        now += 100
        assertFalse(g.feedFloats(live))
        now += 100
        // 3 consecutive chunks, but only 200ms elapsed (< 400ms settleMs)
        assertFalse(g.feedFloats(live))
        // Route switched mid-startup: resets both streak and settle timer
        g.resetRoute()
        now += 500
        g.routeActive()
        assertFalse(g.feedFloats(live))
        now += 200
        assertFalse(g.feedFloats(live))
        now += 250
        assertTrue(g.feedFloats(live), "ready once streak and settleMs both pass")
    }

    @Test
    fun pcm16LeDetectsVaryingSignalAndRejectsFlatBuffer() {
        val g = MicReadyGate(requiredChunks = 2, minPeak = 2)
        val flat = ByteArray(16)
        assertFalse(g.feedPcm16Le(flat, flat.size))
        // Alternating +50 and -50 in little-endian 16-bit PCM
        val live = ByteArray(16) { i ->
            val v = if ((i / 2) % 2 == 0) 50 else -50
            if (i % 2 == 0) (v and 0xff).toByte() else (v shr 8).toByte()
        }
        assertFalse(g.feedPcm16Le(live, live.size))
        assertTrue(g.feedPcm16Le(live, live.size))
    }

    // -- DesktopBluetoothAudio pactl parsers --------------------------------

    @Test
    fun detectsWhenLinuxBluetoothHeadsetNeedsProfileSwitch() {
        val btInfo = """
            Server Name: PulseAudio (on PipeWire 1.2.7)
            Default Sink: bluez_output.AA_BB_CC_DD_EE_FF.1
            Default Source: alsa_input.pci-0000_00_1f.3.analog-stereo
        """.trimIndent()
        val a2dpHeadsetCards = """
            Card #42
                Name: bluez_card.AA_BB_CC_DD_EE_FF
                Profiles:
                    a2dp-sink: High Fidelity Playback (A2DP Sink) (sinks: 1, sources: 0, priority: 18, available: yes)
                    headset-head-unit: Headset Head Unit (HSP/HFP) (sinks: 1, sources: 1, priority: 1, available: yes)
                Active Profile: a2dp-sink
        """.trimIndent()
        val noBtSources = "0\talsa_input.pci-0000_00_1f.3.analog-stereo\tPipeWire\ts16le 2ch 48000Hz\tIDLE"
        val runningBtSources = "7\tbluez_input.AA_BB_CC_DD_EE_FF.0\tPipeWire\tfloat32le 1ch 16000Hz\tRUNNING"
        val monitorOnlySources = "8\tbluez_output.AA_BB_CC_DD_EE_FF.1.monitor\tPipeWire\tfloat32le 2ch 48000Hz\tRUNNING"

        assertTrue(DesktopBluetoothAudio.bluetoothSwitchExpected(btInfo, a2dpHeadsetCards, noBtSources))
        assertTrue(DesktopBluetoothAudio.bluetoothSwitchExpected(btInfo, a2dpHeadsetCards, monitorOnlySources))
        assertFalse(DesktopBluetoothAudio.bluetoothSwitchExpected(btInfo, a2dpHeadsetCards, runningBtSources))
        assertTrue(DesktopBluetoothAudio.isBluetoothInputRunning(runningBtSources))
        assertFalse(DesktopBluetoothAudio.isBluetoothInputRunning(monitorOnlySources))

        // A2DP-only Bluetooth headphones (no headset mic profile available) do not wait
        val a2dpOnlyCards = """
            Card #42
                Name: bluez_card.AA_BB_CC_DD_EE_FF
                Profiles:
                    a2dp-sink: High Fidelity Playback (A2DP Sink) (sinks: 1, sources: 0, priority: 18, available: yes)
                    headset-head-unit: Headset Head Unit (HSP/HFP) (sinks: 1, sources: 1, priority: 1, available: no)
                Active Profile: a2dp-sink
        """.trimIndent()
        assertFalse(DesktopBluetoothAudio.bluetoothSwitchExpected(btInfo, a2dpOnlyCards, noBtSources))

        // Non-Bluetooth default sink and source do not wait
        val wiredInfo = """
            Default Sink: alsa_output.pci-0000_00_1f.3.analog-stereo
            Default Source: alsa_input.pci-0000_00_1f.3.analog-stereo
        """.trimIndent()
        assertFalse(DesktopBluetoothAudio.bluetoothSwitchExpected(wiredInfo, a2dpHeadsetCards, noBtSources))
    }

    // -- Hands-free UI never shows "listening" during Starting --------------

    private class SlowMicDictation : Dictation {
        override val available = true
        override val state = MutableStateFlow<DictationState>(DictationState.Idle)
        override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) {
            state.value = DictationState.Starting
        }
        override fun stop() { state.value = DictationState.Idle }
        override fun cancel() { state.value = DictationState.Idle }
        fun becomeLive() { state.value = DictationState.Listening }
    }

    private class SilentSpeech : Speech {
        override val available = true
        override val speaking = MutableStateFlow(false)
        override fun speak(text: String) {}
        override fun enqueue(text: String) {}
        override fun stop() {}
    }

    @Test
    fun handsFreeUiDoesNotShowListeningUntilMicrophoneIsLive() = runComposeUiTest {
        val sid = Sid("~zod", "bt")
        val speech = SilentSpeech()
        val dictation = SlowMicDictation()
        val desk = object : VoiceDesk {
            override val sessions = MutableStateFlow(mapOf(sid to SessionUiState(
                log = listOf(0L to SessionEvent.Output(OutputContent.Text("ready"))), status = "running")))
            override val summaries = MutableStateFlow(listOf(
                SessionSummary(sid, "~zod", "claude-code", "/", "running", 1, title = "reins")))
            override fun open(sid: Sid) {}
            override fun list() {}
            override fun send(sid: Sid, text: String, images: List<PendingImage>) {}
            override fun answer(sid: Sid, reqId: String, allow: Boolean) {}
            override fun title(sid: Sid) = "reins"
            override fun cwd(sid: Sid) = "/"
        }
        val prefs = object : VoicePrefs {
            override val confirmBeforeSend = false
            override var voiceSpeed = 1.0f
        }
        var loopRef: VoiceLoop? = null
        setContent {
            val scope = rememberCoroutineScope()
            val loop = remember { VoiceLoop(desk, speech, dictation, prefs, scope).also { loopRef = it } }
            LaunchedEffect(loop) { loop.enabled = true }
            CompositionLocalProvider(LocalSpeech provides speech, LocalDictation provides dictation, LocalVoiceLoop provides loop) {
                SessionScreen("reins", desk.sessions.value[sid]!!, {}, { _, _ -> }, {}, {}, sid = sid, voiceHere = true)
            }
        }
        waitForIdle()
        onNodeWithContentDescription("Talk").performClick()
        mainClock.advanceTimeBy(1_000)
        waitForIdle()

        // While Bluetooth/mic is still starting: NO "listening" text anywhere in the UI
        assertEquals(VoiceDoing.Starting, loopRef!!.doing.value)
        onNodeWithTag("handsFreeHeard").assertTextEquals("getting the microphone ready…")
        onNodeWithTag("handsFreeStop").assertTextEquals("■ stop")
        assertTrue(
            onAllNodesWithText("listening", substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty(),
            "the word listening must not appear while the mic is still starting",
        )

        // Once real audio arrives and DictationState becomes Listening: now show listening
        dictation.becomeLive()
        waitForIdle()
        assertEquals(VoiceDoing.Listening, loopRef!!.doing.value)
        onNodeWithTag("handsFreeHeard").assertTextEquals("listening…")
        onNodeWithTag("handsFreeStop").assertTextEquals("■ stop listening")
    }
}
