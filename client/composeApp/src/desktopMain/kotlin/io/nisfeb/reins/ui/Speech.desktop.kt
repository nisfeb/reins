package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * An OS speech command. [argv] is fixed: the text to read only ever goes
 * on the process's stdin, never on its command line, so nothing in a
 * message can become an argument or code. [stop], when set, is run to
 * silence a speech daemon that outlives the process.
 */
internal data class SpeechCommand(val argv: List<String>, val stop: List<String>? = null)

/**
 * This OS's speech command: `say` on macOS, SAPI through PowerShell on
 * Windows (its script reads stdin), espeak-ng or espeak, then spd-say,
 * on Linux; null when there is none. [onPath] says whether a tool exists.
 */
internal fun speechCommand(os: String, onPath: (String) -> Boolean): SpeechCommand? {
    val o = os.lowercase()
    return when {
        o.contains("win") -> SpeechCommand(listOf("powershell", "-NoProfile", "-NonInteractive", "-Command",
            "Add-Type -AssemblyName System.Speech; " +
                "(New-Object System.Speech.Synthesis.SpeechSynthesizer).Speak([Console]::In.ReadToEnd())"))
        o.contains("mac") -> if (onPath("say")) SpeechCommand(listOf("say", "-f", "-")) else null
        onPath("espeak-ng") -> SpeechCommand(listOf("espeak-ng", "--stdin"))
        onPath("espeak") -> SpeechCommand(listOf("espeak", "--stdin"))
        onPath("spd-say") -> SpeechCommand(listOf("spd-say", "-w", "-e"), stop = listOf("spd-say", "-S"))
        else -> null
    }
}

/**
 * Speech through [cmd]; [start] runs a process (swapped in tests).
 *
 * Every process runs on one worker thread, in order, so a speech daemon's
 * stop always finishes before the next speech starts, and an enqueued
 * text is read after the one before it. Each speak takes a
 * generation number; a stop moves it on, and the worker checks it before
 * and after starting a process, so a stop that lands while a process is
 * still starting kills that process instead of missing it.
 */
internal class CommandSpeech(
    private val cmd: SpeechCommand,
    private val start: (List<String>) -> Process = { ProcessBuilder(it).redirectErrorStream(true).start() },
) : Speech {
    override val available = true
    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking
    private val lock = Any()
    private var proc: Process? = null
    private var gen = 0L
    private var waiting = 0   // this generation's texts not yet read to their end
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "reins-speech").apply { isDaemon = true }
    }

    override fun speak(text: String) {
        stop()
        enqueue(text)
    }

    // one of generation [g]'s texts is over: the last one clears [speaking]
    private fun done(g: Long) = synchronized(lock) {
        if (gen == g && --waiting == 0) _speaking.value = false
    }

    override fun enqueue(text: String) {
        if (text.isBlank()) return
        val g = synchronized(lock) { waiting++; gen }
        _speaking.value = true
        // start, feed and wait off the UI thread
        worker.execute {
            if (synchronized(lock) { gen != g }) return@execute
            val p = runCatching { start(cmd.argv) }.getOrNull()
            val live = synchronized(lock) { (gen == g).also { if (it) proc = p } }
            if (p == null || !live) {
                p?.destroy()
                done(g)
                return@execute
            }
            runCatching {
                p.outputStream.use { it.write(text.toByteArray()) }
                p.inputStream.readAllBytes()
                p.waitFor()
            }
            synchronized(lock) { if (proc === p) proc = null }
            done(g)
        }
    }

    override fun cue(cue: Cue) = Earcon.play(cue)

    override fun stop() {
        val p = synchronized(lock) {
            gen++
            waiting = 0
            proc.also { proc = null }
        }
        val wasSpeaking = _speaking.value
        _speaking.value = false
        p?.destroy()
        // queued on the worker, so it runs before any speech queued after it
        if (wasSpeaking || p != null) cmd.stop?.let { s -> worker.execute { runCatching { start(s).waitFor() } } }
    }
}

private fun onPath(name: String): Boolean =
    System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, name).canExecute() }

@Composable
actual fun rememberSpeech(voice: VoiceSettings?): Speech? {
    // reins's own voice where the build has it (or a remote voice server is set); else the OS's speech command
    val hasLocal = remember { VoiceModels.present("tts") }
    val useBuiltIn = hasLocal || voice?.voiceServerUrl?.isNotBlank() == true
    val speech = remember(useBuiltIn) {
        if (useBuiltIn) {
            BuiltInVoice(
                speed = { voice?.voiceSpeed ?: 1.0f },
                serverUrl = { voice?.voiceServerUrl.orEmpty() },
                serverVoice = { voice?.voiceServerVoice ?: DEFAULT_REMOTE_VOICE },
            )
        } else {
            speechCommand(System.getProperty("os.name").orEmpty(), ::onPath)?.let { CommandSpeech(it) }
        }
    }
    DisposableEffect(speech) { onDispose { (speech as? BuiltInVoice)?.shutdown() ?: speech?.stop() } }
    return speech
}
