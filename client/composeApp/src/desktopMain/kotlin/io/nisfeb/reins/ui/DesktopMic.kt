package io.nisfeb.reins.ui

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine

/**
 * The default microphone, shared by the built-in dictation. Opening it is
 * what switches a Bluetooth headset (glasses) to its microphone profile,
 * which takes a moment and often a beep, so while hands-free [hold]s it
 * the line stays open between dictations, the sound in between thrown
 * away, and closes after [IDLE_MS] unused. One reader thread hands each
 * tenth of a second to the current [listen]er.
 */
internal object DesktopMic {
    const val RATE = 16_000
    const val IDLE_MS = 5 * 60_000L

    private val lock = Any()
    private var line: TargetDataLine? = null
    @Volatile private var sink: ((FloatArray) -> Unit)? = null
    private var idle: ScheduledFuture<*>? = null
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "reins-mic-idle").apply { isDaemon = true } }

    /** Keep the line open between dictations (hands-free); false closes it if nothing is listening. */
    @Volatile var hold: Boolean = false
        set(on) {
            field = on
            if (!on) synchronized(lock) { if (sink == null) close("released") }
        }

    /** Whether the line is open now. */
    val open: Boolean get() = synchronized(lock) { line != null }

    /** Send what the microphone hears to [to] until [release]; throws when no line can be opened. */
    fun listen(to: (FloatArray) -> Unit) {
        synchronized(lock) {
            idle?.cancel(false); idle = null
            sink = to
            if (line != null) { HeadsetLog.add("mic: line already open"); return }
            val l = AudioSystem.getLine(DataLine.Info(TargetDataLine::class.java, DICTATION_FORMAT)) as TargetDataLine
            l.open(DICTATION_FORMAT, RATE / 5 * 2)
            l.start()
            line = l
            HeadsetLog.add("mic: line opened")
            Thread({ read(l) }, "reins-mic").apply { isDaemon = true; start() }
        }
    }

    /** Stop sending to [from]; the line closes now, or after [IDLE_MS] when held. */
    fun release(from: (FloatArray) -> Unit) = synchronized(lock) {
        if (sink !== from) return
        sink = null
        if (!hold) close("released")
        else { idle?.cancel(false); idle = timer.schedule({ synchronized(lock) { if (sink == null) close("idle") } }, IDLE_MS, TimeUnit.MILLISECONDS) }
    }

    private fun close(why: String) {
        val l = line ?: return
        line = null
        idle?.cancel(false); idle = null
        runCatching { l.stop() }
        runCatching { l.close() }
        HeadsetLog.add("mic: line closed ($why)")
    }

    private fun read(l: TargetDataLine) {
        val buf = ByteArray(RATE / 10 * 2)
        while (true) {
            val n = runCatching { l.read(buf, 0, buf.size) }.getOrDefault(-1)
            if (n <= 0 || synchronized(lock) { line !== l }) break
            val s = sink ?: continue
            val samples = FloatArray(n / 2) { i -> ((buf[2 * i].toInt() and 0xff) or (buf[2 * i + 1].toInt() shl 8)).toShort() / 32768f }
            runCatching { s(samples) }
        }
    }
}
