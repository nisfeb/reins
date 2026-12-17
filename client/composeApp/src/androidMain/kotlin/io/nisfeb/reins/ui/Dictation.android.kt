package io.nisfeb.reins.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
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
import kotlinx.coroutines.flow.map

/**
 * The system SpeechRecognizer, one per dictation and destroyed after
 * it. On-device recognition is used where the system has it (its own
 * recognizer from Android 12, else the prefer-offline hint). The
 * recognizer lives on the main thread, so every call is posted there;
 * [permit] asks for the microphone at the first use. While [headset]
 * says so (hands-free), a Bluetooth headset's microphone is made the
 * communication device for each dictation, so the recognizer hears the
 * glasses rather than the phone in a pocket.
 */
private class AndroidDictation(
    private val context: Context,
    private val permit: (granted: (Boolean) -> Unit) -> Unit,
    private val headset: () -> Boolean = { false },
    private val serverUrl: () -> String = { "" },
    // the system's own speech prompt (an activity), the last resort; null where there is none
    private val prompt: ((Intent, (String?) -> Unit) -> Unit)? = null,
) : Dictation {
    private val builtIn = BuiltInSpeech(context, serverUrl = serverUrl)
    override val available: Boolean = builtIn.present ||
        runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
    private val _state = MutableStateFlow<DictationState>(DictationState.Idle)
    override val state: StateFlow<DictationState> = _state
    private val main = Handler(Looper.getMainLooper())
    // main thread only
    private var recognizer: SpeechRecognizer? = null
    private var session: BuiltInSpeech.Session? = null
    private var asking = false
    private val audio: AudioManager? = context.getSystemService(AudioManager::class.java)
    private var routed = false
    private var starts = 0   // which start an async link wait belongs to
    private var cancelLinkWait: (() -> Unit)? = null
    private var firstStage = 0   // the first recognizer that worked, tried first next time
    private var holding = false
    private var heldPrefix = ""
    // other audio paused from the start of each dictation to its end
    private val focus = VoiceFocus.follow(context, state.map { it.active })

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) =
        startInternal(onPartial, onFinal, holdToTalk = false)

    override fun startHoldToTalk(onPartial: (String) -> Unit, onFinal: (String) -> Unit) =
        startInternal(onPartial, onFinal, holdToTalk = true)

    override fun releaseHoldToTap() = onMain {
        holding = false
        session?.holdToTalk = false
    }

    private fun startInternal(onPartial: (String) -> Unit, onFinal: (String) -> Unit, holdToTalk: Boolean) = onMain {
        if (_state.value.active || asking || !available) return@onMain
        holding = holdToTalk
        heldPrefix = ""
        _state.value = DictationState.Idle   // a new try clears the last one's error
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            begin(onPartial, onFinal)
            return@onMain
        }
        asking = true
        runCatching {
            permit { granted ->
                onMain {
                    asking = false
                    if (granted) begin(onPartial, onFinal)
                    else { holding = false; _state.value = DictationState.Error("Dictation needs the microphone permission") }
                }
            }
        }.onFailure { asking = false; holding = false; _state.value = DictationState.Error("Couldn't ask for the microphone") }
    }

    // the headset route first where hands-free wants it, waiting for Android
    // to confirm the Bluetooth communication link is actually active
    private fun begin(onPartial: (String) -> Unit, onFinal: (String) -> Unit, stage: Int = firstStage) {
        // active at once, so the music pauses before the headset's link goes to call mode
        _state.value = DictationState.Starting
        if (stage >= STAGE_PROMPT) { unroute(); listen(onPartial, onFinal, stage); return }
        routeToHeadset()
        if (!routed) { listen(onPartial, onFinal, stage); return }
        val mine = ++starts
        _state.value = DictationState.Starting
        cancelLinkWait?.invoke()
        cancelLinkWait = HeadsetRoute.awaitLink(context, HEADSET_LINK_TIMEOUT_MS) { connected ->
            cancelLinkWait = null
            if (mine != starts || recognizer != null || session != null) return@awaitLink
            when (_state.value) {
                DictationState.Starting -> {
                    if (!connected) unroute()
                    listen(onPartial, onFinal, stage)
                }
                // stopped before it began: nothing was heard
                else -> { unroute(); _state.value = DictationState.Idle }
            }
        }
    }

    /** Hold a Bluetooth headset's microphone when hands-free wants it, updating [routed]. */
    private fun routeToHeadset() {
        if (!headset()) { HeadsetRoute.drop(); routed = false; return }
        HeadsetRoute.take(context)
        routed = HeadsetRoute.held
    }

    // the dictation is over: the link goes at once. Held, it keeps the headset
    // in call mode, and music and the read-back play in call quality
    private fun unroute() {
        if (!routed) return
        routed = false
        HeadsetRoute.drop()
    }

    /** Google's recognition service, named, for phones whose default one turns other apps away. */
    private fun googleService(): ComponentName? = runCatching {
        context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
            .sortedBy { if (it.packageName == "com.google.android.googlequicksearchbox") 0 else 1 }
            .firstOrNull { it.packageName.startsWith("com.google.") }
    }.getOrNull()

    /** The recognizer for [stage], or null where the phone has none of that kind. */
    private fun recognizerFor(stage: Int): SpeechRecognizer? = runCatching {
        when (stage) {
            STAGE_ON_DEVICE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else null
            STAGE_GOOGLE -> googleService()?.let { SpeechRecognizer.createSpeechRecognizer(context, it) }
            STAGE_DEFAULT -> SpeechRecognizer.createSpeechRecognizer(context)
            else -> null
        }
    }.getOrNull()

    private fun listen(onPartial: (String) -> Unit, onFinal: (String) -> Unit, from: Int = firstStage) {
        if (from == STAGE_BUILT_IN) {
            if (builtIn.present) { hear(onPartial, onFinal); return }
            listen(onPartial, onFinal, STAGE_BUILT_IN + 1); return
        }
        var stage = from
        var r: SpeechRecognizer? = null
        while (r == null && stage < STAGE_PROMPT) { r = recognizerFor(stage); if (r == null) stage++ }
        if (r == null) { ask(onFinal); return }
        val viaHeadset = routed
        // the next recognizer along, after one that turned this dictation away
        fun next() { release(); begin(onPartial, onFinal, stage + 1) }
        recognizer = r
        fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        // a callback from a recognizer already let go changes nothing
        fun mine() = recognizer === r
        fun combined(chunk: String): String =
            listOf(heldPrefix, chunk.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        fun restartHeld() {
            recognizer?.let { old -> runCatching { old.destroy() } }
            recognizer = null
            listen(onPartial, onFinal, stage)
        }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (!mine()) return
                firstStage = stage
                if (_state.value == DictationState.Starting) hearing(viaHeadset)
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onEndOfSpeech() { if (mine() && !holding) _state.value = DictationState.Working }
            override fun onPartialResults(partialResults: Bundle?) {
                if (!mine()) return
                val all = combined(words(partialResults))
                if (all.isNotBlank()) onPartial(all)
            }
            override fun onResults(results: Bundle?) {
                if (!mine()) return
                val all = combined(words(results))
                if (holding) {
                    heldPrefix = all
                    if (all.isNotBlank()) onPartial(all)
                    restartHeld()
                    return
                }
                release()
                heldPrefix = ""
                all.takeIf { it.isNotBlank() }?.let(onFinal)
                _state.value = DictationState.Idle
            }
            override fun onError(error: Int) {
                if (!mine()) return
                // a recognizer that will not take this dictation: the next one
                if (error in TURNED_AWAY && stage < STAGE_PROMPT) { next(); return }
                val silence = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                if (holding && silence) { restartHeld(); return }
                val prefix = heldPrefix
                release()
                heldPrefix = ""
                if (silence && prefix.isNotBlank()) {
                    onFinal(prefix)
                    _state.value = DictationState.Idle
                    return
                }
                _state.value = when (error) {
                    // silence is not a failure: the draft is as it was
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> DictationState.Idle
                    else -> DictationState.Error(errorText(error, stage, viaHeadset))
                }
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        if (holding) {
            intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 60_000L)
            intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 60_000L)
            intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 60_000L)
        }
        if (_state.value != DictationState.Listening) _state.value = DictationState.Starting
        runCatching { r.startListening(intent) }.onFailure { next() }
    }

    /** Dictation by reins's own recognizer, from the headset's microphone when routed there. */
    private fun hear(onPartial: (String) -> Unit, onFinal: (String) -> Unit) {
        HeadsetLog.add("mic: built-in, routed=$routed")
        val mic = if (routed) audio?.getDevices(AudioManager.GET_DEVICES_INPUTS)
            ?.firstOrNull { it.type in HeadsetRoute.MICS } else null
        lateinit var s: BuiltInSpeech.Session
        s = builtIn.Session(
            mic,
            handsFree = headset(),
            holdToTalk = holding,
            onHearing = { onMain { if (session === s && _state.value == DictationState.Starting) hearing(mic != null) } },
            onPartial = { words -> onMain { if (session === s) onPartial(words) } },
            onDone = { words, error ->
                onMain {
                    if (error != null) HeadsetLog.problem("mic: $error") else HeadsetLog.add("mic: done \"$words\"")
                    if (session !== s) return@onMain
                    session = null
                    holding = false
                    heldPrefix = ""
                    unroute()
                    if (error != null) { _state.value = DictationState.Error(error); return@onMain }
                    words.takeIf { it.isNotBlank() }?.let(onFinal)
                    _state.value = DictationState.Idle
                }
            },
        )
        session = s
        _state.value = DictationState.Starting
        s.begin()
    }

    /** The system's speech prompt, as a screen of its own: the last resort. */
    private fun ask(onFinal: (String) -> Unit) {
        unroute()
        val p = prompt ?: run { _state.value = DictationState.Error("No speech recognizer would listen"); return }
        val mine = ++starts
        _state.value = DictationState.Listening
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        runCatching {
            p(intent) { text ->
                onMain {
                    if (mine != starts) return@onMain
                    firstStage = STAGE_PROMPT
                    text?.takeIf { it.isNotBlank() }?.let(onFinal)
                    _state.value = DictationState.Idle
                }
            }
        }.onFailure { _state.value = DictationState.Error("No speech recognizer would listen") }
    }

    private fun errorText(error: Int, stage: Int, viaHeadset: Boolean): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Couldn't record from the microphone"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Dictation needs the microphone permission"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
            "The speech recognizer needs a connection"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "The speech recognizer is busy"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "The speech recognizer does not have this language"
        else -> "Dictation failed ($error, ${STAGE_NAMES.getOrElse(stage) { "?" }} recognizer, " +
            "${if (viaHeadset) "headset" else "phone"} mic)"
    }

    /**
     * The microphone is live: say so, and on a headset (no screen to look
     * at) sound a short beep, so nothing is said before it can be heard.
     */
    private fun hearing(headset: Boolean) {
        _state.value = DictationState.Listening
        if (headset) Earcon.play(Cue.Listening)
    }

    private fun release() {
        recognizer?.let { r -> runCatching { r.destroy() } }
        recognizer = null
        unroute()
    }

    // the results (or an error) follow in the listener
    override fun stop() = onMain {
        holding = false
        val now = _state.value
        if (now != DictationState.Listening && now != DictationState.Starting) return@onMain
        // nothing heard yet: there is nothing to finish
        if (now == DictationState.Starting) { cancel(); return@onMain }
        session?.let { it.holdToTalk = false; _state.value = DictationState.Working; it.finish(); return@onMain }
        // still waiting on the headset: there is nothing to finish
        if (recognizer == null) { starts++; heldPrefix = ""; unroute(); _state.value = DictationState.Idle; return@onMain }
        _state.value = DictationState.Working
        runCatching { recognizer?.stopListening() }
    }

    override fun cancel() = onMain {
        holding = false
        heldPrefix = ""
        starts++
        cancelLinkWait?.invoke()
        cancelLinkWait = null
        session?.cancel()
        session = null
        recognizer?.let { r -> runCatching { r.cancel() } }
        release()
        _state.value = DictationState.Idle
    }

    // the model, loaded now so the first dictation need not wait for it
    override fun prepare() { if (firstStage == STAGE_BUILT_IN) builtIn.warm() }

    fun shutdown() { cancel(); onMain { focus?.cancel(); HeadsetRoute.drop() } }

    private companion object {
        /** Max wait for Android to confirm a Bluetooth headset's communication/SCO link is active. */
        const val HEADSET_LINK_TIMEOUT_MS = 4_000L

        // the recognizers tried in turn
        const val STAGE_BUILT_IN = 0
        const val STAGE_ON_DEVICE = 1
        const val STAGE_GOOGLE = 2
        const val STAGE_DEFAULT = 3
        const val STAGE_PROMPT = 4
        val STAGE_NAMES = listOf("built-in", "on-device", "Google", "default", "prompt")

        /** Errors that mean this recognizer will not listen, rather than that nothing was said. */
        val TURNED_AWAY = setOf(SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_AUDIO,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
    }
}

@Composable
actual fun rememberDictation(): Dictation? {
    val context = LocalContext.current.applicationContext
    // the answer to the one permission request in flight
    val answer = remember { arrayOfNulls<(Boolean) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        answer[0]?.also { answer[0] = null }?.invoke(granted)
    }
    // the words from the system's speech prompt, when it is used
    val heard = remember { arrayOfNulls<(String?) -> Unit>(1) }
    val promptLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = if (r.resultCode == android.app.Activity.RESULT_OK)
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() else null
        heard[0]?.also { heard[0] = null }?.invoke(text)
    }
    // read at each dictation, so a change in Settings applies to the next one
    val voice = LocalVoiceSettings.current
    val dictation = remember {
        AndroidDictation(
            context,
            permit = { granted -> answer[0] = granted; launcher.launch(Manifest.permission.RECORD_AUDIO) },
            headset = { voice?.handsFree == true },
            serverUrl = { voice?.voiceServerUrl.orEmpty() },
            prompt = { intent, got -> heard[0] = got; promptLauncher.launch(intent) },
        )
    }
    DisposableEffect(dictation) { onDispose { dictation.shutdown() } }
    // someone who dictates: ready before the first tap, not after it
    androidx.compose.runtime.LaunchedEffect(dictation) { if (voice?.dictationUsed == true || voice?.handsFree == true) dictation.prepare() }
    // hands-free turned off: the headset's link is not held any longer
    androidx.compose.runtime.LaunchedEffect(voice) {
        androidx.compose.runtime.snapshotFlow { voice?.handsFree == true }.collect { if (!it) HeadsetRoute.drop() }
    }
    return dictation
}
