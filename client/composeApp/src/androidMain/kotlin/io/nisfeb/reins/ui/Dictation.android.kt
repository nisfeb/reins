package io.nisfeb.reins.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The system SpeechRecognizer, one per dictation and destroyed after
 * it. On-device recognition is used where the system has it (its own
 * recognizer from Android 12, else the prefer-offline hint). The
 * recognizer lives on the main thread, so every call is posted there;
 * [permit] asks for the microphone at the first use.
 */
private class AndroidDictation(
    private val context: Context,
    private val permit: (granted: (Boolean) -> Unit) -> Unit,
) : Dictation {
    override val available: Boolean = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
    private val _state = MutableStateFlow<DictationState>(DictationState.Idle)
    override val state: StateFlow<DictationState> = _state
    private val main = Handler(Looper.getMainLooper())
    // main thread only
    private var recognizer: SpeechRecognizer? = null
    private var asking = false

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) = onMain {
        if (_state.value.active || asking || !available) return@onMain
        _state.value = DictationState.Idle   // a new try clears the last one's error
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            listen(onPartial, onFinal)
            return@onMain
        }
        asking = true
        runCatching {
            permit { granted ->
                onMain {
                    asking = false
                    if (granted) listen(onPartial, onFinal)
                    else _state.value = DictationState.Error("Dictation needs the microphone permission")
                }
            }
        }.onFailure { asking = false; _state.value = DictationState.Error("Couldn't ask for the microphone") }
    }

    private fun listen(onPartial: (String) -> Unit, onFinal: (String) -> Unit, onDevice: Boolean = true) {
        val onDeviceRecognizer = if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching {
            if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else null
        }.getOrNull() else null
        val local = onDeviceRecognizer != null
        val r = onDeviceRecognizer ?: runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        if (r == null) { _state.value = DictationState.Error("No speech recognizer"); return }
        recognizer = r
        fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        // a callback from a recognizer already let go changes nothing
        fun mine() = recognizer === r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onEndOfSpeech() { if (mine()) _state.value = DictationState.Working }
            override fun onPartialResults(partialResults: Bundle?) {
                if (mine()) words(partialResults).takeIf { it.isNotBlank() }?.let(onPartial)
            }
            override fun onResults(results: Bundle?) {
                if (!mine()) return
                release()
                words(results).takeIf { it.isNotBlank() }?.let(onFinal)
                _state.value = DictationState.Idle
            }
            override fun onError(error: Int) {
                if (!mine()) return
                release()
                // the on-device recognizer without this language's model: the system's default one instead
                if (local && (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                        error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)) {
                    listen(onPartial, onFinal, onDevice = false)
                    return
                }
                _state.value = when (error) {
                    // silence is not a failure: the draft is as it was
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> DictationState.Idle
                    else -> DictationState.Error(errorText(error))
                }
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        _state.value = DictationState.Listening
        runCatching { r.startListening(intent) }.onFailure {
            release()
            _state.value = DictationState.Error("Couldn't start the speech recognizer")
        }
    }

    private fun errorText(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Couldn't record from the microphone"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Dictation needs the microphone permission"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
            "The speech recognizer needs a connection"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The speech recognizer is busy"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "The speech recognizer does not have this language"
        else -> "Dictation failed ($error)"
    }

    private fun release() {
        recognizer?.let { r -> runCatching { r.destroy() } }
        recognizer = null
    }

    // the results (or an error) follow in the listener
    override fun stop() = onMain {
        if (_state.value != DictationState.Listening) return@onMain
        _state.value = DictationState.Working
        runCatching { recognizer?.stopListening() }
    }

    override fun cancel() = onMain {
        recognizer?.let { r -> runCatching { r.cancel() } }
        release()
        _state.value = DictationState.Idle
    }

    fun shutdown() = cancel()
}

@Composable
actual fun rememberDictation(): Dictation? {
    val context = LocalContext.current.applicationContext
    // the answer to the one permission request in flight
    val answer = remember { arrayOfNulls<(Boolean) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        answer[0]?.also { answer[0] = null }?.invoke(granted)
    }
    val dictation = remember {
        AndroidDictation(context) { granted -> answer[0] = granted; launcher.launch(Manifest.permission.RECORD_AUDIO) }
    }
    DisposableEffect(dictation) { onDispose { dictation.shutdown() } }
    return dictation
}
