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
 * prefix; only the current run's callbacks move [speaking], so the flush
 * of an older run never clears a newer one.
 */
private class AndroidSpeech(private val context: Context) : Speech {
    override val available = true
    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking
    private val lock = Any()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var disposed = false
    private var pending: String? = null
    private var run = 0L          // the current speak's number
    private var lastId = ""       // its final utterance

    private fun current(id: String) = synchronized(lock) { id.startsWith("reins-$run-") }

    private fun engine(): TextToSpeech? = synchronized(lock) {
        if (disposed) return null
        tts ?: TextToSpeech(context) { status -> onInit(status) }.also { t ->
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String) {}
                override fun onDone(id: String) { if (synchronized(lock) { current(id) && id == lastId }) _speaking.value = false }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String) { if (current(id)) _speaking.value = false }
                override fun onStop(id: String, interrupted: Boolean) { if (current(id)) _speaking.value = false }
            })
            tts = t
        }
    }

    private fun onInit(status: Int) {
        val text = synchronized(lock) {
            if (disposed) return
            if (status != TextToSpeech.SUCCESS) {
                // no engine: forget it all, so the stop control does not stick
                tts?.shutdown(); tts = null; ready = false; pending = null
                _speaking.value = false
                return
            }
            ready = true
            pending.also { pending = null }
        }
        text?.let { say(it) }
    }

    private fun say(text: String) {
        val t = engine() ?: return
        val chunks = speechChunks(text, TextToSpeech.getMaxSpeechInputLength() - 1)
        if (chunks.isEmpty()) { _speaking.value = false; return }
        val n = synchronized(lock) { ++run }
        chunks.forEachIndexed { i, c ->
            val id = "reins-$n-$i"
            if (i == chunks.lastIndex) synchronized(lock) { lastId = id }
            t.speak(c, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
        }
    }

    override fun speak(text: String) {
        if (synchronized(lock) { disposed }) return
        _speaking.value = true
        engine() ?: return
        val now = synchronized(lock) { if (ready) true else { pending = text; false } }
        if (now) say(text)
    }

    override fun stop() {
        synchronized(lock) { pending = null; run++ }
        tts?.stop()
        _speaking.value = false
    }

    fun shutdown() {
        synchronized(lock) {
            disposed = true
            pending = null
            tts?.shutdown()
            tts = null
            ready = false
        }
        _speaking.value = false
    }
}

@Composable
actual fun rememberSpeech(): Speech? {
    val context = LocalContext.current.applicationContext
    val speech = remember { AndroidSpeech(context) }
    DisposableEffect(speech) { onDispose { speech.shutdown() } }
    return speech
}
