package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.StateFlow

/**
 * Where a dictation is: waiting, getting the microphone ready, hearing it,
 * turning sound into words, or failed.
 */
sealed interface DictationState {
    data object Idle : DictationState
    /** Started, but no sound has come from the microphone yet: anything said now is lost. */
    data object Starting : DictationState
    /** Sound is coming from the microphone. */
    data object Listening : DictationState
    /** The microphone is closed and the words are being worked out. */
    data object Working : DictationState
    /** The last dictation failed, and why; the next [Dictation.start] clears it. */
    data class Error(val text: String) : DictationState
}

/** True while a dictation holds the composer: starting, listening or working. */
val DictationState.active: Boolean get() =
    this is DictationState.Starting || this is DictationState.Listening || this is DictationState.Working

/**
 * Speaking a message instead of typing it. [available] false hides the
 * composer's microphone. The callbacks may come on any thread.
 */
interface Dictation {
    val available: Boolean
    val state: StateFlow<DictationState>
    /**
     * Start listening. [onPartial] takes everything heard so far, each
     * call replacing the last (a platform without live results never
     * calls it); [onFinal] takes the finished text, once, before [state]
     * goes back to idle, and is not called when nothing was heard or the
     * dictation failed. Ignored while one is already [active].
     */
    fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit)
    /** Stop listening and finish with what was heard. */
    fun stop()
    /** Drop the dictation: nothing more is delivered. */
    fun cancel()
    /** Get ready to listen (load what takes time), so the first dictation starts at once. */
    fun prepare() {}
}

/** The app's dictation, if this platform has any; null or unavailable hides the microphone. */
val LocalDictation = staticCompositionLocalOf<Dictation?> { null }

/** This platform's dictation, released when it leaves composition; null when there is none. */
@Composable
expect fun rememberDictation(): Dictation?

/**
 * A draft with dictated words going into it: the text [before] and
 * [after] the cursor where the dictation began, and what has been
 * [spoken] since. Each partial result replaces [spoken] alone, so what
 * the user typed on either side is never touched.
 */
data class DictationDraft(val before: String, val after: String, val spoken: String = "") {
    /** The draft as the composer shows it. */
    val text: String get() = before + spoken + after
    /** Where the cursor sits: just after the dictated words. */
    val cursor: Int get() = before.length + spoken.length

    /**
     * Everything heard so far is now [words], in place of what was heard
     * before. The first words bring a space on each side where they
     * would otherwise run into the text there; it stays with that text.
     */
    fun heard(words: String): DictationDraft {
        val w = words.trim()
        if (w.isEmpty()) return copy(spoken = "")
        val b = if (before.isEmpty() || before.last().isWhitespace()) before else "$before "
        val a = if (after.isEmpty() || after.first().isWhitespace() || after.first() in ".,;:!?)") after else " $after"
        return DictationDraft(b, a, w)
    }

    /**
     * The user changed the draft to [newText] mid-dictation. An edit on
     * either side of the dictated words moves [before] or [after] and the
     * dictation carries on; one that reaches into the words themselves
     * gives null: they are the user's now, and the dictation should end.
     */
    fun edited(newText: String): DictationDraft? {
        val old = text
        if (newText == old) return this
        var p = 0
        while (p < old.length && p < newText.length && old[p] == newText[p]) p++
        var s = 0
        while (s < old.length - p && s < newText.length - p && old[old.length - 1 - s] == newText[newText.length - 1 - s]) s++
        val from = before.length                 // the dictated words in the old text
        val to = old.length - after.length
        return when {
            // the edit ends at or before the words: typing at the cursor of an empty dictation lands here
            old.length - s <= from -> copy(before = newText.substring(0, newText.length - (old.length - from)))
            p >= to -> copy(after = newText.substring(to))
            else -> null
        }
    }
}

/**
 * A dictation into a draft holding [text] with the selection [selMin] to
 * [selMax]: the words go in after the selection, which is kept.
 */
fun dictationInto(text: String, selMin: Int, selMax: Int): DictationDraft {
    val at = maxOf(selMin, selMax).coerceIn(0, text.length)
    return DictationDraft(text.substring(0, at), text.substring(at))
}

/**
 * When a dictation is over, judged on the sound itself (counted in
 * samples, so a slow phone hears the same pauses as a fast one): [noSpeechS]
 * of sound with no words at all, a pause of [pauseS] after words (no new
 * word in that long), or [longestS] in all.
 */
class SpeechEnd(
    private val rate: Int,
    private val noSpeechS: Float,
    private val pauseS: Float,
    private val longestS: Float,
) {
    private var total = 0L
    private var lastWord = 0L
    private var said = ""

    /** [n] more samples were heard, and the words so far are [text]; true when the dictation is done. */
    fun heard(n: Int, text: String): Boolean {
        total += n
        if (text != said) { said = text; lastWord = total }
        return when {
            total >= longestS * rate -> true
            said.isBlank() -> total >= noSpeechS * rate
            else -> total - lastWord >= pauseS * rate
        }
    }

    companion object {
        /** A tap to finish is the way to end it, so a pause to think does not. */
        fun tapped(rate: Int) = SpeechEnd(rate, noSpeechS = 10f, pauseS = 3.5f, longestS = 120f)
        /** Hands-free: a pause is the only way to end it. */
        fun handsFree(rate: Int) = SpeechEnd(rate, noSpeechS = 8f, pauseS = 2f, longestS = 120f)
    }
}

/**
 * Decides when a microphone stream is genuinely delivering live audio rather
 * than pre-route zeros, a constant DC level, or a transient click during a
 * Bluetooth profile switch.
 *
 * Requires [requiredChunks] consecutive chunks with non-constant samples
 * (`min != max`) and peak amplitude at least [minPeak] (in 16-bit PCM units,
 * out of 32768), with at least [settleMs] elapsed since [routeActive]. Any
 * silent or flat chunk before ready resets the streak.
 */
class MicReadyGate(
    private val requiredChunks: Int = 3,
    private val minPeak: Int = 2,
    private val settleMs: Long = 0L,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private var ready = false
    private var streak = 0
    private var routeReadyAt = -1L

    /** Whether live audio has been confirmed. */
    val isReady: Boolean get() = ready

    /** Record when the target input route (e.g. Bluetooth SCO or HFP) became active. */
    fun routeActive() {
        if (routeReadyAt < 0L) routeReadyAt = clock()
    }

    /** Clear any partial progress while waiting for an input route switch. */
    fun resetRoute() {
        if (ready) return
        streak = 0
        routeReadyAt = -1L
    }

    /** Feed [n] 16-bit PCM samples; returns true once live audio is confirmed. */
    fun feedShorts(samples: ShortArray, n: Int): Boolean {
        if (ready) return true
        return step(hasLiveShorts(samples, n, minPeak))
    }

    /** Feed normalized float PCM samples in -1..1; returns true once live audio is confirmed. */
    fun feedFloats(samples: FloatArray): Boolean {
        if (ready) return true
        return step(hasLiveFloats(samples, minPeak / 32768f))
    }

    /** Feed [len] bytes of 16-bit little-endian mono PCM; returns true once live audio is confirmed. */
    fun feedPcm16Le(buf: ByteArray, len: Int): Boolean {
        if (ready) return true
        return step(hasLivePcm16Le(buf, len, minPeak))
    }

    private fun step(live: Boolean): Boolean {
        if (!live) {
            streak = 0
            return false
        }
        if (routeReadyAt < 0L) routeReadyAt = clock()
        streak++
        if (streak >= requiredChunks && clock() - routeReadyAt >= settleMs) {
            ready = true
            return true
        }
        return false
    }

    companion object {
        internal fun hasLiveShorts(samples: ShortArray, n: Int, minPeak: Int): Boolean {
            val count = minOf(n, samples.size)
            if (count < 2) return false
            var min = Int.MAX_VALUE
            var max = Int.MIN_VALUE
            var peak = 0
            for (i in 0 until count) {
                val v = samples[i].toInt()
                if (v < min) min = v
                if (v > max) max = v
                val a = kotlin.math.abs(v)
                if (a > peak) peak = a
            }
            return min != max && peak >= minPeak
        }

        internal fun hasLiveFloats(samples: FloatArray, minPeak: Float): Boolean {
            if (samples.size < 2) return false
            var min = Float.POSITIVE_INFINITY
            var max = Float.NEGATIVE_INFINITY
            var peak = 0f
            for (v in samples) {
                if (v < min) min = v
                if (v > max) max = v
                val a = kotlin.math.abs(v)
                if (a > peak) peak = a
            }
            return min != max && peak >= minPeak
        }

        internal fun hasLivePcm16Le(buf: ByteArray, len: Int, minPeak: Int): Boolean {
            val end = minOf(len, buf.size)
            if (end < 4) return false
            var min = Int.MAX_VALUE
            var max = Int.MIN_VALUE
            var peak = 0
            var i = 0
            while (i + 1 < end) {
                val v = ((buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8)).toShort().toInt()
                if (v < min) min = v
                if (v > max) max = v
                val a = kotlin.math.abs(v)
                if (a > peak) peak = a
                i += 2
            }
            return min != max && peak >= minPeak
        }
    }
}
