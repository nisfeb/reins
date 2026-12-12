package io.nisfeb.reins.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Reins's own voice, for phones with no text-to-speech engine to lend
 * (GrapheneOS has none): sherpa-onnx running Piper's hfc_male voice from
 * the app's assets, offline. One thread makes the audio a sentence at a
 * time and another plays it, so a sentence is made while the one before
 * it is heard. Each [speak] starts a new run; work left from an older run
 * is dropped, and only the current run's work keeps [speaking] true.
 */
internal class BuiltInVoice(
    private val context: Context,
    /** The pace, read for each sentence so a change applies at once: 1 is natural. */
    private val speed: () -> Float = { 1.0f },
    /** Optional remote OpenAI-compatible TTS server URL; falls back to local sherpa-onnx when blank or unreachable. */
    private val serverUrl: () -> String = { "" },
    /** Remote voice name (e.g. am_michael, af_heart). */
    private val serverVoice: () -> String = { DEFAULT_REMOTE_VOICE },
) : Speech {
    /** Whether this build carries the voice. */
    val present: Boolean = runCatching { context.assets.open("tts/tokens.txt").close(); true }.getOrDefault(false)
    override val available: Boolean get() = present || serverUrl().isNotBlank()
    override val paced: Boolean get() = true

    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking
    init { VoiceFocus.follow(context, speaking) }

    private val lock = Any()
    private var run = 0L
    private var pending = 0          // the current run's texts and sounds not yet done
    private val texts = LinkedBlockingQueue<Pair<Long, String>>()
    private val sounds = LinkedBlockingQueue<Triple<Long, FloatArray, Int>>()
    private var started = false
    @Volatile private var closed = false

    @Volatile private var engine: OfflineTts? = null
    @Volatile private var known: Set<String> = emptySet()
    @Volatile private var track: AudioTrack? = null
    @Volatile private var rate = 22050
    private var onLink = false   // the track plays on the headset's voice link

    /**
     * A track for the voice: as media, or while the headset's microphone is
     * held, on that same voice link (a headset holding its microphone often
     * pauses its media audio).
     */
    private fun newTrack(link: Boolean): AudioTrack {
        onLink = link
        val attrs = AudioAttributes.Builder()
            .setUsage(if (link) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        return AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT), rate / 5 * 4))
            .build().also { it.play() }
    }

    // the right track for the route & sample rate now, made anew when either changed (play thread)
    private fun trackNow(sampleRate: Int): AudioTrack? {
        val t = track
        if (t != null && HeadsetRoute.held == onLink && rate == sampleRate) return t
        runCatching { t?.pause(); t?.flush(); t?.release() }
        rate = sampleRate
        return runCatching { newTrack(HeadsetRoute.held) }
            .onFailure { HeadsetLog.problem("voice: no speaker: ${it.message ?: it}") }
            .getOrNull().also { track = it }
    }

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
        if (flush) track?.let { t -> runCatching { t.pause(); t.flush(); t.play() } }
    }

    // one piece of the current run done; the last one done ends the speaking
    private fun done(r: Long) = synchronized(lock) {
        if (r != run) return
        pending = (pending - 1).coerceAtLeast(0)
        if (pending == 0) _speaking.value = false
    }

    override fun speak(text: String) = add(text, flush = true)

    override fun enqueue(text: String) { if (text.isNotBlank()) add(text, flush = false) }

    override fun cue(cue: Cue) { Earcon.play(cue) }

    override fun stop() {
        synchronized(lock) { run++; pending = 0; texts.clear(); sounds.clear(); _speaking.value = false }
        track?.let { t -> runCatching { t.pause(); t.flush(); t.play() } }
    }

    fun shutdown() {
        stop()
        closed = true
        texts.put(-1L to "")
        sounds.put(Triple(-1L, FloatArray(0), rate))
    }

    private fun load(): OfflineTts? {
        engine?.let { return it }
        val t0 = SystemClock.elapsedRealtime()
        val e = runCatching {
            OfflineTts(
                context.assets,
                OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(model = "tts/voice.onnx", lexicon = "tts/lexicon.txt", tokens = "tts/tokens.txt"),
                        numThreads = THREADS,
                    ),
                ),
            )
        }.onFailure { HeadsetLog.problem("voice: couldn't load: ${it.message ?: it}") }.getOrNull() ?: return null
        known = runCatching {
            context.assets.open("tts/lexicon.txt").bufferedReader().useLines { lines ->
                lines.filter { !it.startsWith("#") }.mapNotNull { it.substringBefore(" || ", "").takeIf { w -> w.isNotEmpty() } }.toHashSet()
            }
        }.getOrDefault(emptySet())
        rate = e.sampleRate()
        track = newTrack(HeadsetRoute.held)
        HeadsetLog.add("voice: loaded in ${SystemClock.elapsedRealtime() - t0} ms, ${known.size} words")
        engine = e
        return e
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
                                synchronized(lock) { if (r == run) { pending++; sounds.put(Triple(r, samples, e.sampleRate())) } }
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
                    synchronized(lock) { if (r == run) { pending++; sounds.put(Triple(r, samples, e.sampleRate())) } }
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
        var written = 0L       // frames written since the track last started
        while (true) {
            val (r, samples, sampleRate) = sounds.take()
            if (closed) break
            val t = if (samples.isNotEmpty() && current(r)) trackNow(sampleRate) else null
            try {
                if (t == null || !current(r)) continue
                if (t.playbackHeadPosition == 0) written = 0
                var at = 0
                while (at < samples.size && current(r)) {
                    val n = t.write(samples, at, minOf(SLICE, samples.size - at), AudioTrack.WRITE_BLOCKING)
                    if (n <= 0) break
                    at += n
                    written += n
                }
                // the last sound: wait until it has been heard, not only handed over
                if (synchronized(lock) { r == run && pending == 1 }) {
                    val until = SystemClock.elapsedRealtime() + 2_000
                    while (current(r) && (t.playbackHeadPosition.toLong() and 0xffffffffL) < written && SystemClock.elapsedRealtime() < until) Thread.sleep(20)
                }
            } catch (e: Throwable) {
                HeadsetLog.problem("voice: couldn't play: ${e.message ?: e}")
            } finally {
                done(r)
            }
        }
        runCatching { track?.release() }
    }

    private companion object {
        const val THREADS = 3
        const val SLICE = 2048
    }
}
