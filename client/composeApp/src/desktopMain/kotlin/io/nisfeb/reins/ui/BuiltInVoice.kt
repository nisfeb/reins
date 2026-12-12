package io.nisfeb.reins.ui

import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Float samples as 16-bit little-endian PCM, clipped. */
internal fun pcm16(samples: FloatArray, from: Int = 0, count: Int = samples.size - from): ByteArray {
    val out = ByteArray(count * 2)
    for (i in 0 until count) {
        val v = (samples[from + i].coerceIn(-1f, 1f) * 32767f).toInt()
        out[2 * i] = v.toByte()
        out[2 * i + 1] = (v shr 8).toByte()
    }
    return out
}

/**
 * Reins's own voice on the desktop, the same as Android's: sherpa-onnx
 * running Piper's hfc_male with reins's pronunciation dictionary, offline.
 * One thread makes the audio a sentence at a time and another plays it, so
 * a sentence is made while the one before it is heard. Each [speak]
 * starts a new run; work left from an older run is dropped, and only the
 * current run's work keeps [speaking] true.
 */
internal class BuiltInVoice(
    /** The pace, read for each sentence so a change applies at once: 1 is natural. */
    private val speed: () -> Float = { 1.0f },
    /** Optional remote OpenAI-compatible TTS server URL; falls back to local sherpa-onnx when blank or unreachable. */
    private val serverUrl: () -> String = { "" },
    /** Remote voice name (e.g. am_michael, af_heart). */
    private val serverVoice: () -> String = { DEFAULT_REMOTE_VOICE },
) : Speech {
    val present: Boolean = VoiceModels.present("tts")
    override val available: Boolean get() = present || serverUrl().isNotBlank()
    override val paced: Boolean get() = true

    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking

    private val lock = Any()
    private var run = 0L
    private var pending = 0
    private val texts = LinkedBlockingQueue<Pair<Long, String>>()
    private val sounds = LinkedBlockingQueue<Triple<Long, FloatArray, Int>>()
    private var started = false
    @Volatile private var closed = false

    @Volatile private var engine: OfflineTts? = null
    @Volatile private var known: Set<String> = emptySet()
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var rate = 22050

    private fun current(r: Long) = synchronized(lock) { r == run && !closed }

    private fun add(text: String, flush: Boolean) {
        if (!available || closed) return
        synchronized(lock) {
            if (flush) { run++; pending = 0; texts.clear(); sounds.clear() }
            pending++
            texts.put(run to text)
            _speaking.value = true
            if (!started) { started = true; thread(name = "reins-voice-make", isDaemon = true) { make() }; thread(name = "reins-voice-play", isDaemon = true) { play() } }
        }
        if (flush) line?.let { runCatching { it.flush() } }
    }

    private fun done(r: Long) = synchronized(lock) {
        if (r != run) return
        pending = (pending - 1).coerceAtLeast(0)
        if (pending == 0) _speaking.value = false
    }

    override fun speak(text: String) = add(text, flush = true)

    override fun enqueue(text: String) { if (text.isNotBlank()) add(text, flush = false) }

    override fun cue(cue: Cue) = Earcon.play(cue)

    override fun stop() {
        synchronized(lock) { run++; pending = 0; texts.clear(); sounds.clear(); _speaking.value = false }
        line?.let { runCatching { it.flush() } }
    }

    fun shutdown() {
        stop()
        closed = true
        texts.put(-1L to "")
        sounds.put(Triple(-1L, FloatArray(0), rate))
    }

    private fun load(): OfflineTts? {
        engine?.let { return it }
        val t0 = System.currentTimeMillis()
        val dir: File = VoiceModels.dir("tts") ?: return null
        val e = runCatching {
            OfflineTts(
                OfflineTtsConfig.builder().setModel(
                    OfflineTtsModelConfig.builder()
                        .setVits(OfflineTtsVitsModelConfig.builder().setModel("$dir/voice.onnx").setLexicon("$dir/lexicon.txt").setTokens("$dir/tokens.txt").build())
                        .setNumThreads(THREADS).setDebug(false).build(),
                ).build(),
            )
        }.onFailure { HeadsetLog.problem("voice: couldn't load: ${it.message ?: it}") }.getOrNull() ?: return null
        known = runCatching {
            File(dir, "lexicon.txt").bufferedReader().useLines { lines ->
                lines.filter { !it.startsWith("#") }.mapNotNull { it.substringBefore(" || ", "").takeIf { w -> w.isNotEmpty() } }.toHashSet()
            }
        }.getOrDefault(emptySet())
        rate = e.sampleRate
        line = runCatching { openLine(rate) }.onFailure { HeadsetLog.problem("voice: no speaker: ${it.message ?: it}") }.getOrNull()
        HeadsetLog.add("voice: loaded in ${System.currentTimeMillis() - t0} ms, ${known.size} words")
        engine = e
        return e
    }

    private fun lineFor(sampleRate: Int): SourceDataLine? {
        val cur = line
        if (cur != null && rate == sampleRate) return cur
        runCatching { cur?.close() }
        rate = sampleRate
        return runCatching { openLine(sampleRate) }
            .onFailure { HeadsetLog.problem("voice: no speaker: ${it.message ?: it}") }
            .getOrNull().also { line = it }
    }

    private fun make() {
        while (true) {
            val (r, text) = texts.take()
            if (closed) break
            try {
                if (!current(r)) continue
                val remote = serverUrl().trim()
                if (remote.isNotEmpty()) {
                    var failed = false
                    for (s in voiceSentences(text)) {
                        if (!current(r)) break
                        val audio = if (!failed) RemoteVoiceApi.synthesize(remote, s, serverVoice(), speed()) else null
                        if (audio != null && audio.samples.isNotEmpty()) {
                            synchronized(lock) { if (r == run) { pending++; sounds.put(Triple(r, audio.samples, audio.sampleRate)) } }
                        } else {
                            failed = true
                            val e = load() ?: continue
                            val words = known
                            for (ls in voiceSentences(voiceText(s, spelled = { HeadsetLog.add("voice: spelled out \"$it\"") }) { it in words })) {
                                if (!current(r)) break
                                val samples = e.generate(ls, 0, speed()).samples
                                if (samples.isEmpty()) continue
                                synchronized(lock) { if (r == run) { pending++; sounds.put(Triple(r, samples, e.sampleRate)) } }
                            }
                        }
                    }
                    continue
                }
                val e = load() ?: continue
                val words = known
                for (s in voiceSentences(voiceText(text, spelled = { HeadsetLog.add("voice: spelled out \"$it\"") }) { it in words })) {
                    if (!current(r)) break
                    val samples = e.generate(s, 0, speed()).samples
                    if (samples.isEmpty()) continue
                    synchronized(lock) { if (r == run) { pending++; sounds.put(Triple(r, samples, e.sampleRate)) } }
                }
            } catch (t: Throwable) {
                HeadsetLog.problem("voice: failed: ${t.message ?: t}")
            } finally {
                done(r)
            }
        }
        runCatching { engine?.release() }
    }

    private fun play() {
        while (true) {
            val (r, samples, sampleRate) = sounds.take()
            if (closed) break
            val l = if (samples.isNotEmpty() && current(r)) lineFor(sampleRate) else null
            try {
                if (l == null || !current(r)) continue
                var at = 0
                while (at < samples.size && current(r)) {
                    val n = minOf(SLICE, samples.size - at)
                    l.write(pcm16(samples, at, n), 0, n * 2)
                    at += n
                }
                // the last sound: wait until it has been heard, not only handed over
                if (synchronized(lock) { r == run && pending == 1 }) {
                    val until = System.currentTimeMillis() + 2_000
                    while (current(r) && l.available() < l.bufferSize && System.currentTimeMillis() < until) Thread.sleep(20)
                }
            } catch (e: Throwable) {
                HeadsetLog.problem("voice: couldn't play: ${e.message ?: e}")
            } finally {
                done(r)
            }
        }
        runCatching { line?.close() }
    }

    private companion object {
        const val THREADS = 3
        const val SLICE = 2048

        fun openLine(rate: Int): SourceDataLine {
            val f = AudioFormat(rate.toFloat(), 16, 1, true, false)
            return AudioSystem.getSourceDataLine(f).apply { open(f, rate / 5 * 2); start() }
        }
    }
}

/**
 * Short tones for what happens in a hands-free conversation, made here
 * (sine tones with a soft edge) and played on a line of their own.
 */
internal object Earcon {
    private const val RATE = 22050

    /** [cue] as notes: frequency in Hz and length in ms, 0 Hz a rest. */
    fun notes(cue: Cue): List<Pair<Int, Int>> = when (cue) {
        Cue.Listening -> listOf(880 to 110)
        Cue.Sent -> listOf(660 to 80, 0 to 30, 990 to 110)
        Cue.Done -> listOf(990 to 90, 0 to 30, 660 to 150)
        Cue.NeedsYou -> listOf(1175 to 70, 0 to 60, 1175 to 70, 0 to 60, 1175 to 70)
        Cue.Error -> listOf(330 to 300)
    }

    fun samples(cue: Cue): FloatArray {
        val out = ArrayList<Float>()
        for ((hz, ms) in notes(cue)) {
            val n = RATE * ms / 1000
            val edge = minOf(n / 4, RATE / 200)
            for (i in 0 until n) {
                val env = if (edge == 0) 1f else minOf(1f, i / edge.toFloat(), (n - 1 - i) / edge.toFloat())
                out += if (hz == 0) 0f else (kotlin.math.sin(2 * Math.PI * hz * i / RATE).toFloat() * 0.35f * env)
            }
        }
        return out.toFloatArray()
    }

    fun play(cue: Cue) {
        thread(name = "reins-earcon", isDaemon = true) {
            runCatching {
                val f = AudioFormat(RATE.toFloat(), 16, 1, true, false)
                val l = AudioSystem.getSourceDataLine(f)
                l.open(f)
                l.start()
                val b = pcm16(samples(cue))
                l.write(b, 0, b.size)
                l.drain()
                l.close()
            }.onFailure { HeadsetLog.problem("tone: couldn't play: ${it.message ?: it}") }
        }
    }
}
