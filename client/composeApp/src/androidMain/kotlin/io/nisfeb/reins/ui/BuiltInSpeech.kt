package io.nisfeb.reins.ui

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlin.concurrent.thread

/**
 * Speech recognition inside reins, for phones with no recognizer of their
 * own to lend (GrapheneOS has none): sherpa-onnx running the Kroko English
 * streaming model (CC-BY-SA, Banafo) from the app's assets, fully offline.
 * The model loads at the first dictation and stays loaded; audio heard
 * while it loads is kept and recognized once it is ready, so the first
 * words are not lost.
 */
internal class BuiltInSpeech(private val context: Context) {
    /** Whether this build carries the model. */
    val present: Boolean = runCatching { context.assets.open("stt/tokens.txt").close(); true }.getOrDefault(false)

    @Volatile private var model: OnlineRecognizer? = null
    @Volatile private var loadFailed: String? = null
    private val loading = Any()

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
                    endpointConfig = EndpointConfig(
                        // nothing said at all: give up
                        rule1 = EndpointRule(false, NO_SPEECH_S, 0f),
                        // a pause after speech: the message is done
                        rule2 = EndpointRule(true, PAUSE_S, 0f),
                        rule3 = EndpointRule(false, 0f, LONGEST_S),
                    ),
                    enableEndpoint = true,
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
        /** Called once, when sound first comes from the microphone. */
        private val onHearing: () -> Unit,
        private val onPartial: (String) -> Unit,
        private val onDone: (text: String, error: String?) -> Unit,
    ) {
        @Volatile private var finishing = false
        @Volatile private var cancelled = false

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
                AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
            } catch (e: SecurityException) {
                onDone("", "Dictation needs the microphone permission"); return
            } catch (e: Exception) {
                onDone("", "Couldn't record from the microphone"); return
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); onDone("", "Couldn't record from the microphone"); return }
            mic?.let { rec.preferredDevice = it }
            var stream: OnlineStream? = null
            var said = ""
            var heard = false
            var error: String? = null
            try { run work@{
                rec.startRecording()
                HeadsetLog.add("mic: recording from ${rec.routedDevice?.productName ?: "?"} (${rec.routedDevice?.type})")
                val chunk = ShortArray(RATE / 10)
                val early = ArrayList<FloatArray>()   // heard while the model loads
                fun feed(m: OnlineRecognizer, s: OnlineStream, samples: FloatArray) {
                    s.acceptWaveform(samples, RATE)
                    while (m.isReady(s)) m.decode(s)
                    val text = tidy(m.getResult(s).text)
                    if (text != said) { said = text; if (text.isNotEmpty()) onPartial(text) }
                }
                while (!cancelled) {
                    val n = rec.read(chunk, 0, chunk.size)
                    if (n < 0) { error = "Couldn't record from the microphone"; break }
                    val samples = FloatArray(n) { chunk[it] / 32768f }
                    // a microphone (a headset's most of all) gives silence, exact zeros,
                    // until it is really running; real sound is never all zero
                    if (!heard && (0 until n).any { chunk[it] != 0.toShort() }) { heard = true; HeadsetLog.add("mic: hearing"); onHearing() }
                    val m = model
                    if (m == null) {
                        loadFailed?.let { error = "Speech recognition couldn't start: $it"; return@work }
                        early += samples
                        if (finishing) break else continue
                    }
                    val s = stream ?: m.createStream().also { s -> stream = s; early.forEach { feed(m, s, it) }; early.clear() }
                    feed(m, s, samples)
                    if (m.isEndpoint(s) || finishing) { HeadsetLog.add("mic: ${if (finishing) "finish" else "endpoint"}"); break }
                }
                rec.stop()
                if (cancelled) return@work
                // stopped before the model was ready: recognize what was heard
                val m = model ?: load() ?: run { error = "Speech recognition couldn't start: $loadFailed"; return@work }
                val s = stream ?: m.createStream().also { s -> stream = s; early.forEach { feed(m, s, it) }; early.clear() }
                // a moment of silence lets the last word through, then the end
                feed(m, s, FloatArray(RATE * 6 / 10))
                s.inputFinished()
                while (m.isReady(s)) m.decode(s)
                said = tidy(m.getResult(s).text)
            } } catch (e: Exception) {
                error = "Dictation failed: ${e.message ?: e}"
            } finally {
                runCatching { rec.release() }
                runCatching { stream?.release() }
            }
            if (!cancelled) onDone(said, error)
        }
    }

    private companion object {
        const val RATE = 16000
        const val NO_SPEECH_S = 6f
        const val PAUSE_S = 1.6f
        const val LONGEST_S = 120f

        /** The model's words with its first letter capitalized. */
        fun tidy(text: String): String = text.trim().replaceFirstChar { it.uppercase() }
    }
}
