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

/** The system TextToSpeech, started on first use and shut down with the screen. */
private class AndroidSpeech(private val context: Context) : Speech {
    override val available = true
    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var last = ""

    private fun engine(): TextToSpeech = tts ?: TextToSpeech(context) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (!ready) { _speaking.value = false; return@TextToSpeech }
        pending?.let { pending = null; say(it) }
    }.also { t ->
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { if (id == last) _speaking.value = false }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { _speaking.value = false }
            override fun onStop(id: String, interrupted: Boolean) { _speaking.value = false }
        })
        tts = t
    }

    private fun say(text: String) {
        val t = engine()
        val chunks = speechChunks(text, TextToSpeech.getMaxSpeechInputLength() - 1)
        if (chunks.isEmpty()) { _speaking.value = false; return }
        chunks.forEachIndexed { i, c ->
            val id = "reins-$i-${System.nanoTime()}"
            if (i == chunks.lastIndex) last = id
            t.speak(c, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
        }
    }

    override fun speak(text: String) {
        _speaking.value = true
        engine()
        if (ready) say(text) else pending = text
    }

    override fun stop() {
        pending = null
        tts?.stop()
        _speaking.value = false
    }

    fun shutdown() { tts?.shutdown(); tts = null; ready = false }
}

@Composable
actual fun rememberSpeech(): Speech? {
    val context = LocalContext.current.applicationContext
    val speech = remember { AndroidSpeech(context) }
    DisposableEffect(speech) { onDispose { speech.shutdown() } }
    return speech
}
