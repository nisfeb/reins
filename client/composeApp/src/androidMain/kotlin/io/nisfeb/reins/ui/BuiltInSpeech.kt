package io.nisfeb.reins.ui

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Speech recognition inside reins, for phones with no recognizer of their
 * own to lend (GrapheneOS has none): sherpa-onnx running the Kroko English
 * streaming model (CC-BY-SA, Banafo) from the app's assets, fully offline.
 * The model loads ahead of time ([warm]) or at the first dictation, and
 * stays loaded; audio heard while it loads is kept and recognized once it
 * is ready, so the first words are not lost. The microphone is read on a
 * thread that does nothing else, so slow recognition never makes it drop
 * sound.
 */
internal class BuiltInSpeech(
    private val context: Context,
    /** Optional remote OpenAI-compatible STT server URL; refines the final transcript via GPU Whisper when reachable. */
    private val serverUrl: () -> String = { "" },
) {
    /** Whether this build carries the model. */
    val present: Boolean = runCatching { context.assets.open("stt/tokens.txt").close(); true }.getOrDefault(false)

    @Volatile private var model: OnlineRecognizer? = null
    @Volatile private var loadFailed: String? = null
    private val loading = Any()

    /** Load the model now, off the calling thread, so the next dictation need not wait for it. */
    fun warm() {
        if (present && model == null && loadFailed == null) thread(name = "reins-speech-model", isDaemon = true) { load() }
    }

    private fun load(): OnlineRecognizer? = synchronized(loading) {
        model?.let { return it }
        runCatching {
            OnlineRecognizer(
                context.assets,
                OnlineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig("stt/encoder.onnx", "stt/decoder.onnx", "stt/joiner.onnx"),
                        tokens = "stt/tokens.txt",
                        numThreads = 2,
                    ),
                    // the end is judged here, by each session's own SpeechEnd
                    enableEndpoint = false,
                ),
            )
        }.onFailure { loadFailed = it.message ?: it.toString() }.getOrNull()?.also { model = it }
    }

    /**
     * One dictation on a thread of its own, from [mic] (null for the
     * default microphone). [onPartial] has the words so far; [onDone] is
     * called once, with the words (empty when nothing was said) or an
     * error. Both are called from that thread.
     */
    inner class Session(
        private val mic: AudioDeviceInfo?,
        /** Hands-free, where only a pause ends it; else a tap does, and a pause may be longer. */
        handsFree: Boolean,
        /** Called once, when sound first comes from the microphone. */
        private val onHearing: () -> Unit,
        private val onPartial: (String) -> Unit,
        private val onDone: (text: String, error: String?) -> Unit,
    ) {
        @Volatile private var finishing = false
        @Volatile private var cancelled = false
        @Volatile private var stopped = false   // the recognizer has done with the microphone
        @Volatile private var micError: String? = null
        @Volatile private var micDone = false
        private val end = if (handsFree) SpeechEnd.handsFree(RATE) else SpeechEnd.tapped(RATE)

        /** Stop listening and recognize what was heard. */
        fun finish() { finishing = true }

        /** Stop listening and say nothing. */
        fun cancel() { cancelled = true }

        fun begin() { thread(name = "reins-dictation", isDaemon = true) { run() } }

        private fun run() {
            if (model == null) thread(name = "reins-speech-model", isDaemon = true) { load() }
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val source = if (mic != null) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
            val rec = try {
                // room for a few seconds, in bytes, should the reader ever fall behind
                AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE * 2 * MIC_BUFFER_S))
            } catch (e: SecurityException) {
                onDone("", "Dictation needs the microphone permission"); return
            } catch (e: Exception) {
                onDone("", "Couldn't record from the microphone"); return
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); onDone("", "Couldn't record from the microphone"); return }
            mic?.let { rec.preferredDevice = it }
            // the microphone's sound, read by a thread that only reads, so none is
            // dropped while the model loads or works through a backlog
            val sound = LinkedBlockingQueue<FloatArray>()
            var stream: OnlineStream? = null
            var said = ""
            var error: String? = null
            try { run work@{
                rec.startRecording()
                HeadsetLog.add("mic: recording from ${rec.routedDevice?.productName ?: "?"} (${rec.routedDevice?.type})")
                val reader = thread(name = "reins-mic", isDaemon = true) {
                    val chunk = ShortArray(RATE / 20)
                    val gate = MicReadyGate(
                        requiredChunks = if (mic != null) 4 else 3,
                        minPeak = 2,
                        settleMs = if (mic != null) BT_SETTLE_MS else 0L,
                    )
                    val preRoll = ArrayList<FloatArray>()
                    val startedAt = System.currentTimeMillis()
                    var heard = false
                    var routeLogged = false
                    try {
                        while (!cancelled && !finishing && !stopped) {
                            val n = rec.read(chunk, 0, chunk.size)
                            if (n < 0) { micError = "Couldn't record from the microphone"; break }
                            if (n == 0) continue
                            if (!heard) {
                                // When a Bluetooth headset mic was requested, wait until AudioRecord
                                // is actually routed to a Bluetooth mic (not temporarily reading the
                                // phone mic while SCO settles), then require sustained varying audio.
                                val routedType = rec.routedDevice?.type
                                val routeOk = mic == null || routedType in HeadsetRoute.MICS ||
                                    System.currentTimeMillis() - startedAt >= ROUTE_FALLBACK_MS
                                if (!routeOk) {
                                    gate.resetRoute()
                                    preRoll.clear()
                                    continue
                                }
                                if (mic != null && !routeLogged) {
                                    routeLogged = true
                                    HeadsetLog.add("mic: routed to ${rec.routedDevice?.productName ?: "?"} ($routedType)")
                                }
                                gate.routeActive()
                                val floats = FloatArray(n) { chunk[it] / 32768f }
                                if (gate.feedShorts(chunk, n)) {
                                    heard = true
                                    HeadsetLog.add("mic: hearing")
                                    onHearing()
                                    preRoll.forEach { sound.put(it) }
                                    preRoll.clear()
                                    sound.put(floats)
                                } else {
                                    if (preRoll.size >= PRE_ROLL_CHUNKS) preRoll.removeAt(0)
                                    preRoll.add(floats)
                                }
                                continue
                            }
                            sound.put(FloatArray(n) { chunk[it] / 32768f })
                        }
                    } catch (e: Exception) {
                        micError = "Couldn't record from the microphone"
                    } finally { micDone = true }
                }
                fun feed(m: OnlineRecognizer, s: OnlineStream, samples: FloatArray): Boolean {
                    s.acceptWaveform(samples, RATE)
                    while (m.isReady(s)) m.decode(s)
                    val text = tidy(m.getResult(s).text)
                    if (text != said) { said = text; if (text.isNotEmpty()) onPartial(text) }
                    return end.heard(samples.size, said)
                }
                val early = ArrayList<FloatArray>()   // heard while the model loads
                val captured = ArrayList<FloatArray>()
                var capturedSamples = 0
                val maxCaptured = RATE * 120
                val remoteUrl = serverUrl().trim()
                while (!cancelled) {
                    val samples = sound.poll(100, TimeUnit.MILLISECONDS)
                    if (samples == null) {
                        if (micDone) break else continue
                    }
                    if (remoteUrl.isNotEmpty() && capturedSamples < maxCaptured) {
                        captured += samples
                        capturedSamples += samples.size
                    }
                    val m = model
                    if (m == null) {
                        loadFailed?.let { error = "Speech recognition couldn't start: $it"; return@work }
                        early += samples
                        continue
                    }
                    val s = stream ?: m.createStream().also { s -> stream = s }
                    var over = false
                    if (early.isNotEmpty()) { early.forEach { if (feed(m, s, it)) over = true }; early.clear() }
                    if (feed(m, s, samples) || over) { HeadsetLog.add("mic: endpoint"); break }
                }
                stopped = true
                reader.join(1_000)
                runCatching { rec.stop() }
                micError?.let { if (said.isEmpty()) { error = it; return@work } }
                if (cancelled) return@work
                if (finishing) HeadsetLog.add("mic: finish")
                // stopped before the model was ready: recognize what was heard
                val m = model ?: load() ?: run { error = "Speech recognition couldn't start: $loadFailed"; return@work }
                val s = stream ?: m.createStream().also { s -> stream = s }
                // what was heard and not yet worked through, then a moment of
                // silence to let the last word through, then the end
                early.forEach { feed(m, s, it) }; early.clear()
                generateSequence { sound.poll() }.forEach {
                    if (remoteUrl.isNotEmpty() && capturedSamples < maxCaptured) {
                        captured += it
                        capturedSamples += it.size
                    }
                    feed(m, s, it)
                }
                feed(m, s, FloatArray(RATE * 6 / 10))
                s.inputFinished()
                while (m.isReady(s)) m.decode(s)
                said = tidy(m.getResult(s).text)
                if (remoteUrl.isNotEmpty() && said.isNotEmpty() && capturedSamples >= RATE / 4) {
                    val pcm = FloatArray(capturedSamples)
                    var off = 0
                    for (chunk in captured) { chunk.copyInto(pcm, off); off += chunk.size }
                    val remote = RemoteVoiceApi.transcribe(remoteUrl, pcm, RATE)
                    if (!remote.isNullOrBlank()) {
                        said = tidy(remote)
                        HeadsetLog.add("mic: remote whisper \"$said\"")
                    }
                }
            } } catch (e: Exception) {
                error = "Dictation failed: ${e.message ?: e}"
            } finally {
                stopped = true
                runCatching { rec.release() }
                runCatching { stream?.release() }
            }
            if (!cancelled) onDone(said, error)
        }
    }

    private companion object {
        const val RATE = 16000
        /** The microphone's own buffer, in seconds of sound. */
        const val MIC_BUFFER_S = 4
        /** Minimum settle time after Bluetooth routing becomes active before declaring live. */
        const val BT_SETTLE_MS = 400L
        /** Safety fallback if AudioRecord never reports a Bluetooth routedDevice. */
        const val ROUTE_FALLBACK_MS = 3_000L
        /** Chunks kept while MicReadyGate confirms live audio so the first word is not clipped. */
        const val PRE_ROLL_CHUNKS = 6

        /** The model's words with its first letter capitalized. */
        fun tidy(text: String): String = text.trim().replaceFirstChar { it.uppercase() }
    }
}
