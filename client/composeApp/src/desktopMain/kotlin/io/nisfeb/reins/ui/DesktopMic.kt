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
 * 50 ms chunk to the current [listen]er.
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

    /**
     * Send what the microphone hears to [to] until [release]; throws when no
     * line can be opened. Returns true when opening this fresh line is expected
     * to trigger a Bluetooth headset profile switch (A2DP to HFP/HSP), so the
     * caller should wait for the Bluetooth input source to become active before
     * advertising Listening.
     */
    fun listen(to: (FloatArray) -> Unit): Boolean {
        synchronized(lock) {
            idle?.cancel(false); idle = null
            if (line != null) {
                sink = to
                HeadsetLog.add("mic: line already open")
                return false
            }
        }
        // Probe pactl outside [lock] so DesktopMic.hold (touched on the UI thread) never stalls on it
        val btSwitch = DesktopBluetoothAudio.switchExpected()
        synchronized(lock) {
            idle?.cancel(false); idle = null
            sink = to
            if (line != null) { HeadsetLog.add("mic: line already open"); return false }
            val l = AudioSystem.getLine(DataLine.Info(TargetDataLine::class.java, DICTATION_FORMAT)) as TargetDataLine
            l.open(DICTATION_FORMAT, RATE / 5 * 2)
            l.start()
            line = l
            HeadsetLog.add(if (btSwitch) "mic: line opened (awaiting bluetooth profile switch)" else "mic: line opened")
            Thread({ read(l) }, "reins-mic").apply { isDaemon = true; start() }
            return btSwitch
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
        val buf = ByteArray(RATE / 20 * 2)   // 50 ms chunks
        while (true) {
            val n = runCatching { l.read(buf, 0, buf.size) }.getOrDefault(-1)
            if (n <= 0 || synchronized(lock) { line !== l }) break
            val s = sink ?: continue
            val samples = FloatArray(n / 2) { i -> ((buf[2 * i].toInt() and 0xff) or (buf[2 * i + 1].toInt() shl 8)).toShort() / 32768f }
            runCatching { s(samples) }
        }
    }
}

/**
 * Detects Linux PipeWire/PulseAudio Bluetooth headset profile switching
 * (A2DP playback to HFP/HSP microphone) via `pactl`, so dictation waits until
 * the Bluetooth input source is actually RUNNING instead of advertising
 * Listening while the headset is still switching profiles.
 */
internal object DesktopBluetoothAudio {
    const val SWITCH_TIMEOUT_MS = 4_000L
    const val BT_SETTLE_MS = 400L
    private val linux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")

    /** True when opening a recording stream is expected to switch a Bluetooth headset into mic mode. */
    fun switchExpected(): Boolean {
        if (!linux) return false
        val sources = runPactl("list", "sources", "short") ?: return false
        if (isBluetoothInputRunning(sources)) return false
        val info = runPactl("info") ?: return false
        val cards = runPactl("list", "cards") ?: ""
        return bluetoothSwitchExpected(info, cards, sources)
    }

    /** True when a Bluetooth microphone source is RUNNING (or on non-Linux / no pactl). */
    fun isInputReady(): Boolean {
        if (!linux) return true
        val sources = runPactl("list", "sources", "short") ?: return true
        return isBluetoothInputRunning(sources)
    }

    private fun runPactl(vararg args: String): String? = runCatching {
        val p = ProcessBuilder(listOf("pactl") + args).redirectErrorStream(true).start()
        var out = ""
        val reader = Thread(
            { out = runCatching { p.inputStream.readAllBytes().decodeToString() }.getOrDefault("") },
            "reins-pactl",
        ).apply { isDaemon = true; start() }
        if (!p.waitFor(500, TimeUnit.MILLISECONDS)) { p.destroyForcibly(); return null }
        reader.join(200)
        if (p.exitValue() != 0) null else out
    }.getOrNull()

    /** Pure parser: true when `pactl info` reports a Bluetooth default sink. */
    internal fun isBluetoothDefaultSink(pactlInfo: String): Boolean =
        pactlInfo.lineSequence()
            .firstOrNull { it.trimStart().startsWith("Default Sink:") }
            ?.substringAfter("Default Sink:")
            ?.trim()
            ?.startsWith("bluez_") == true

    /** Pure parser: true when `pactl info` reports a Bluetooth default input source (not a monitor). */
    internal fun isBluetoothDefaultSource(pactlInfo: String): Boolean {
        val src = pactlInfo.lineSequence()
            .firstOrNull { it.trimStart().startsWith("Default Source:") }
            ?.substringAfter("Default Source:")
            ?.trim() ?: return false
        return isBluetoothMicSourceName(src)
    }

    /** Pure parser: true when a non-monitor Bluetooth input source is RUNNING in `pactl list sources short`. */
    internal fun isBluetoothInputRunning(pactlSourcesShort: String): Boolean =
        pactlSourcesShort.lineSequence().any { line ->
            val cols = line.trim().split(Regex("\\s+"))
            cols.size >= 5 && isBluetoothMicSourceName(cols[1]) && cols.last().equals("RUNNING", ignoreCase = true)
        }

    /** Pure parser: true when a `bluez_card` is currently in an A2DP profile and advertises a headset/handsfree mic profile. */
    internal fun hasA2dpHeadsetCard(pactlCards: String): Boolean {
        var inBluez = false
        var activeA2dp = false
        var hasMicProfile = false
        fun flush(): Boolean = inBluez && activeA2dp && hasMicProfile
        for (raw in pactlCards.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("Card #")) {
                if (flush()) return true
                inBluez = false; activeA2dp = false; hasMicProfile = false
            } else if (line.startsWith("Name:")) {
                inBluez = line.substringAfter("Name:").trim().startsWith("bluez_card.")
            } else if (inBluez) {
                if (line.startsWith("Active Profile:")) {
                    activeA2dp = line.substringAfter("Active Profile:").trim().startsWith("a2dp")
                } else if (line.contains("headset-head-unit") || line.contains("headset_head_unit") || line.contains("handsfree_head_unit")) {
                    if (!line.contains("available: no")) hasMicProfile = true
                }
            }
        }
        return flush()
    }

    /** Pure parser: true when `pactl info` has no real capture mic as Default Source (blank or a `.monitor` sink loopback). */
    internal fun defaultSourceIsMissingOrMonitor(pactlInfo: String): Boolean {
        val src = pactlInfo.lineSequence()
            .firstOrNull { it.trimStart().startsWith("Default Source:") }
            ?.substringAfter("Default Source:")
            ?.trim().orEmpty()
        return src.isEmpty() || src.endsWith(".monitor")
    }

    /**
     * Pure decision: true when a Bluetooth headset will need to switch or wake
     * its mic source before live audio arrives. When a real non-Bluetooth
     * hardware mic (e.g. a laptop or USB mic) is the Default Source, no
     * Bluetooth profile switch occurs even if output is on Bluetooth A2DP.
     */
    internal fun bluetoothSwitchExpected(pactlInfo: String, pactlCards: String, pactlSourcesShort: String): Boolean {
        if (isBluetoothInputRunning(pactlSourcesShort)) return false
        if (isBluetoothDefaultSource(pactlInfo)) return true
        return isBluetoothDefaultSink(pactlInfo) && defaultSourceIsMissingOrMonitor(pactlInfo) && hasA2dpHeadsetCard(pactlCards)
    }

    private fun isBluetoothMicSourceName(name: String): Boolean =
        name.startsWith("bluez_") && !name.endsWith(".monitor")
}
