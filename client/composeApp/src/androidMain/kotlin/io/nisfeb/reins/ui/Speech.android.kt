package io.nisfeb.reins.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The system TextToSpeech, started on first use and shut down with the
 * app's composition. Each speak is a run of utterances sharing one id
 * prefix, and an enqueue adds to the run; only the current run's
 * callbacks move [speaking], so the flush of an older run never clears a
 * newer one.
 */
private class AndroidSpeech(private val context: Context) : Speech {
    override val available = true
    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking
    private val focus = VoiceFocus.follow(context, speaking)
    private val lock = Any()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var disposed = false
    // asked for before the engine was ready: each text, and whether it replaces what came before
    private val pending = mutableListOf<Pair<String, Boolean>>()
    private var run = 0L          // the current speak's number
    private var next = 0          // its next utterance's number
    private var lastId = ""       // its final utterance

    private fun current(id: String) = synchronized(lock) { id.startsWith("reins-$run-") }

    private fun engine(): TextToSpeech? = synchronized(lock) {
        if (disposed) return null
        tts ?: TextToSpeech(context) { status -> onInit(status) }.also { t ->
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) { if (synchronized(lock) { current(id) && id == lastId }) _speaking.value = false }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String) { HeadsetLog.problem("tts: error $id"); if (current(id)) _speaking.value = false }
                override fun onStop(id: String, interrupted: Boolean) { if (current(id)) _speaking.value = false }
            })
            tts = t
        }
    }

    private fun onInit(status: Int) {
        val text: List<Pair<String, Boolean>> = synchronized(lock) {
            if (disposed) return
            if (status != TextToSpeech.SUCCESS) HeadsetLog.problem("tts: no engine ($status)")
            if (status != TextToSpeech.SUCCESS) {
                // no engine: forget it all, so the stop control does not stick
                tts?.shutdown(); tts = null; ready = false; pending.clear()
                _speaking.value = false
                return
            }
            ready = true
            pending.toList().also { pending.clear() }
        }
        text.forEach { (t, flush) -> say(t, flush) }
    }

    // [flush] starts a new run in place of what is being read; else the text joins the run's end
    private fun say(text: String, flush: Boolean) {
        val t = engine() ?: return
        val chunks = speechChunks(text, TextToSpeech.getMaxSpeechInputLength() - 1)
        if (chunks.isEmpty()) { if (flush) stop(); return }
        // the run's last id is set before the engine has any of them, so its end is never missed
        val (n, first) = synchronized(lock) {
            if (flush) { run++; next = 0 }
            (run to next).also { next += chunks.size; lastId = "reins-$run-${next - 1}" }
        }
        chunks.forEachIndexed { i, c ->
            t.speak(c, if (flush && i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "reins-$n-${first + i}")
        }
    }

    private fun ask(text: String, flush: Boolean) {
        if (synchronized(lock) { disposed }) return
        if (!flush && text.isBlank()) return
        _speaking.value = true
        engine() ?: return
        val now = synchronized(lock) {
            if (ready) true else {
                if (flush) pending.clear()
                pending.add(text to flush)
                false
            }
        }
        if (now) say(text, flush)
    }

    override fun speak(text: String) = ask(text, flush = true)

    override fun enqueue(text: String) = ask(text, flush = false)

    override fun stop() {
        synchronized(lock) { pending.clear(); run++; next = 0; lastId = "" }
        tts?.stop()
        _speaking.value = false
    }

    override fun cue(cue: Cue) { Earcon.play(cue) }

    fun shutdown() {
        synchronized(lock) {
            disposed = true
            pending.clear()
            tts?.shutdown()
            tts = null
            ready = false
        }
        focus?.cancel()
        _speaking.value = false
    }
}

@Composable
actual fun rememberSpeech(voice: VoiceSettings?): Speech? {
    val context = LocalContext.current.applicationContext
    // reins's own voice where the build has it (or a remote voice server is configured)
    val hasLocal = remember(context) {
        runCatching { context.assets.open("tts/tokens.txt").close(); true }.getOrDefault(false)
    }
    val useBuiltIn = hasLocal || voice?.voiceServerUrl?.isNotBlank() == true
    val speech = remember(useBuiltIn) {
        if (useBuiltIn) {
            BuiltInVoice(
                context,
                speed = { voice?.voiceSpeed ?: 1.0f },
                serverUrl = { voice?.voiceServerUrl.orEmpty() },
                serverVoice = { voice?.voiceServerVoice ?: DEFAULT_REMOTE_VOICE },
            )
        } else {
            AndroidSpeech(context)
        }
    }
    DisposableEffect(speech) {
        onDispose { (speech as? BuiltInVoice)?.shutdown() ?: (speech as? AndroidSpeech)?.shutdown() }
    }
    return speech
}
