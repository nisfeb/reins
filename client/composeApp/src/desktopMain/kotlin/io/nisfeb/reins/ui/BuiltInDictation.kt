package io.nisfeb.reins.ui

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Dictation inside reins on the desktop, as on Android: sherpa-onnx
 * running the Kroko English streaming model, offline, with the words so
 * far as it hears them and an end at a pause. The model loads at the
 * first dictation and stays loaded; sound heard while it loads is kept,
 * so the first words are not lost. The microphone is [DesktopMic]'s.
 */
internal class BuiltInDictation(
    /** Hands-free, where a shorter pause ends the turn; else tapped dictation waits longer. */
    private val handsFree: () -> Boolean = { false },
    /** Optional remote OpenAI-compatible STT server URL; refines the final transcript via GPU Whisper when reachable. */
    private val serverUrl: () -> String = { "" },
) : Dictation {
    override val available: Boolean = VoiceModels.present("stt") && hasMicrophone()
    private val _state = MutableStateFlow<DictationState>(DictationState.Idle)
    override val state: StateFlow<DictationState> = _state

    @Volatile private var model: OnlineRecognizer? = null
    @Volatile private var loadFailed: String? = null
    private val loading = Any()
    private val lock = Any()
    private var run: Run? = null

    private fun load(): OnlineRecognizer? = synchronized(loading) {
        model?.let { return it }
        val t0 = System.currentTimeMillis()
        runCatching {
            val dir = VoiceModels.dir("stt") ?: error("its files couldn't be unpacked")
            OnlineRecognizer(
                OnlineRecognizerConfig.builder()
                    .setFeatureConfig(FeatureConfig.builder().setSampleRate(DesktopMic.RATE).setFeatureDim(80).build())
                    .setOnlineModelConfig(
                        OnlineModelConfig.builder()
                            .setTransducer(
                                OnlineTransducerModelConfig.builder()
                                    .setEncoder("$dir/encoder.onnx").setDecoder("$dir/decoder.onnx").setJoiner("$dir/joiner.onnx").build(),
                            )
                            .setTokens("$dir/tokens.txt").setNumThreads(2).setDebug(false).build(),
                    )
                    // the end is judged here, by each run's own SpeechEnd
                    .setEnableEndpoint(false)
                    .build(),
            )
        }.onFailure { loadFailed = it.message ?: it.toString(); HeadsetLog.problem("mic: model failed: $loadFailed") }
            .getOrNull()?.also { model = it; HeadsetLog.add("mic: model loaded in ${System.currentTimeMillis() - t0} ms") }
    }

    /** One dictation: sound from the microphone in [heard], worked through on a thread of its own. */
    private inner class Run(val onPartial: (String) -> Unit, val onFinal: (String) -> Unit, holdToTalk: Boolean) {
        val heard = LinkedBlockingQueue<FloatArray>()
        val sink: (FloatArray) -> Unit = { heard.put(it) }
        @Volatile var holdToTalk = holdToTalk
        @Volatile var finishing = false
        @Volatile var finishAt = 0L
        @Volatile var cancelled = false

        fun requestFinish() {
            if (!finishing) {
                finishAt = System.nanoTime() + FINISH_TAIL_NS
                finishing = true
            }
        }

        fun mine() = synchronized(lock) { run === this }

        fun go() {
            if (model == null) thread(name = "reins-speech-model", isDaemon = true) { load() }
            val btSwitch = try {
                DesktopMic.listen(sink)
            } catch (e: Exception) {
                HeadsetLog.problem("mic: couldn't open: ${e.message ?: e}")
                end("", "Couldn't open the microphone: ${e.message ?: e::class.simpleName}")
                return
            }
            var stream: OnlineStream? = null
            var said = ""
            var error: String? = null
            val endRule = if (handsFree()) SpeechEnd.handsFree(DesktopMic.RATE) else SpeechEnd.tapped(DesktopMic.RATE)
            val startGate = MicStartGate<FloatArray>(
                needsRouteWait = btSwitch,
                checkRouteReady = { DesktopBluetoothAudio.isInputReady() },
                routeTimeoutMs = DesktopBluetoothAudio.SWITCH_TIMEOUT_MS,
                onRouteReady = { timedOut ->
                    if (btSwitch) HeadsetLog.add(
                        if (timedOut) "mic: bluetooth input timed out, using active mic" else "mic: bluetooth input running",
                    )
                },
            )
            try { work@ do {
                val early = ArrayList<FloatArray>()
                val captured = ArrayList<FloatArray>()
                var capturedSamples = 0
                var captureOverflow = false
                val maxCaptured = DesktopMic.RATE * LONGEST_S.toInt()
                val remoteUrl = serverUrl().trim()
                fun capture(samples: FloatArray) {
                    if (remoteUrl.isEmpty() || captureOverflow) return
                    if (capturedSamples + samples.size > maxCaptured) {
                        captureOverflow = true
                        captured.clear()
                        capturedSamples = 0
                        return
                    }
                    captured += samples
                    capturedSamples += samples.size
                }
                fun feed(m: OnlineRecognizer, s: OnlineStream, samples: FloatArray): Boolean {
                    s.acceptWaveform(samples, DesktopMic.RATE)
                    while (m.isReady(s)) m.decode(s)
                    val text = tidy(m.getResult(s).text)
                    if (text != said) { said = text; if (text.isNotEmpty() && mine()) onPartial(text) }
                    return endRule.heard(samples.size, said, holdToTalk = holdToTalk)
                }
                fun consume(samples: FloatArray): Boolean {
                    capture(samples)
                    val m = model
                    if (m == null) {
                        loadFailed?.let { error = "Speech recognition couldn't start: $it"; return true }
                        early += samples
                        return false
                    }
                    val s = stream ?: m.createStream().also { s -> stream = s }
                    var over = false
                    if (early.isNotEmpty()) { early.forEach { if (feed(m, s, it)) over = true }; early.clear() }
                    return feed(m, s, samples) || over
                }
                fun tailDone(): Boolean = finishing && System.nanoTime() >= finishAt
                while (!cancelled) {
                    val samples = heard.poll(100, TimeUnit.MILLISECONDS)
                    if (samples == null) { if (tailDone()) break else continue }
                    when (val res = startGate.step(samples) { it.feedFloats(samples) }) {
                        MicStartOutcome.Waiting -> { if (finishing) break else continue }
                        MicStartOutcome.TimedOut -> { HeadsetLog.add("mic: no audio timed out"); break }
                        is MicStartOutcome.Ready -> {
                            HeadsetLog.add("mic: hearing")
                            if (mine()) _state.compareAndSet(DictationState.Starting, DictationState.Listening)
                            var over = false
                            res.chunks.forEach { if (consume(it)) over = true }
                            if (over) {
                                if (error != null) break@work
                                HeadsetLog.add("mic: endpoint"); break
                            }
                            if (tailDone()) { HeadsetLog.add("mic: finish"); break }
                        }
                        MicStartOutcome.Live -> {
                            if (consume(samples)) {
                                if (error != null) break@work
                                HeadsetLog.add("mic: endpoint"); break
                            }
                            if (tailDone()) { HeadsetLog.add("mic: finish"); break }
                        }
                    }
                }
                DesktopMic.release(sink)
                if (cancelled || !startGate.isLive) break@work
                if (mine()) _state.value = DictationState.Working
                // stopped before the model was ready: recognize what was heard
                val m = model ?: load()
                if (m == null) { error = "Speech recognition couldn't start: $loadFailed"; break@work }
                val s = stream ?: m.createStream().also { s -> stream = s }
                early.forEach { feed(m, s, it) }; early.clear()
                // drain any audio that arrived before the mic was released
                generateSequence { heard.poll() }.forEach {
                    capture(it)
                    feed(m, s, it)
                }
                // a moment of silence lets the last word through, then the end
                feed(m, s, FloatArray(DesktopMic.RATE * 6 / 10))
                s.inputFinished()
                while (m.isReady(s)) m.decode(s)
                said = tidy(m.getResult(s).text)
                if (remoteUrl.isNotEmpty() && !captureOverflow && said.isNotEmpty() && capturedSamples >= DesktopMic.RATE / 4) {
                    val pcm = FloatArray(capturedSamples)
                    var off = 0
                    for (chunk in captured) { chunk.copyInto(pcm, off); off += chunk.size }
                    val remote = RemoteVoiceApi.transcribe(remoteUrl, pcm, DesktopMic.RATE)
                    if (!remote.isNullOrBlank()) {
                        said = tidy(remote)
                        HeadsetLog.add("mic: remote whisper \"$said\"")
                    }
                }
            } while (false) } catch (e: Exception) {
                error = "Dictation failed: ${e.message ?: e}"
            } finally {
                DesktopMic.release(sink)
                runCatching { stream?.release() }
            }
            if (!cancelled) end(said, error)
        }

        private fun end(words: String, error: String?) {
            if (error != null) HeadsetLog.problem("mic: $error") else HeadsetLog.add("mic: done \"$words\"")
            synchronized(lock) {
                if (run !== this) return
                run = null
            }
            if (error != null) { _state.value = DictationState.Error(error); return }
            words.takeIf { it.isNotBlank() }?.let { runCatching { onFinal(it) } }
            _state.value = DictationState.Idle
        }
    }

    override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) =
        startInternal(onPartial, onFinal, holdToTalk = false)

    override fun startHoldToTalk(onPartial: (String) -> Unit, onFinal: (String) -> Unit) =
        startInternal(onPartial, onFinal, holdToTalk = true)

    override fun releaseHoldToTap() {
        synchronized(lock) { run }?.holdToTalk = false
    }

    private fun startInternal(onPartial: (String) -> Unit, onFinal: (String) -> Unit, holdToTalk: Boolean) {
        val r = synchronized(lock) {
            if (_state.value.active) return
            if (!available) { _state.value = DictationState.Error("Dictation is not set up"); return }
            Run(onPartial, onFinal, holdToTalk).also { run = it; _state.value = DictationState.Starting }
        }
        thread(name = "reins-dictation", isDaemon = true) { r.go() }
    }

    override fun stop() {
        if (_state.value == DictationState.Starting) { cancel(); return }
        synchronized(lock) { run }?.requestFinish()
    }

    override fun cancel() {
        val r = synchronized(lock) { run.also { run = null } } ?: return
        r.cancelled = true
        _state.value = DictationState.Idle
    }

    override fun prepare() {
        if (available && model == null && loadFailed == null) thread(name = "reins-speech-model", isDaemon = true) { load() }
    }

    private companion object {
        const val LONGEST_S = 120f
        /** Tail capture after release so audio still in flight is not clipped. */
        const val FINISH_TAIL_NS = 250_000_000L

        /** The model's words with its first letter capitalized. */
        fun tidy(text: String): String = text.trim().replaceFirstChar { it.uppercase() }
    }
}
