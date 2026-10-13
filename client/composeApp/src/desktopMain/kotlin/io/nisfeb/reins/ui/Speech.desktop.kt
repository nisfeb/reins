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

/** Speech through [cmd]; [start] runs a process (swapped in tests). */
internal class CommandSpeech(
    private val cmd: SpeechCommand,
    private val start: (List<String>) -> Process = { ProcessBuilder(it).redirectErrorStream(true).start() },
) : Speech {
    override val available = true
    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking
    @Volatile private var proc: Process? = null

    override fun speak(text: String) {
        stop()
        if (text.isBlank()) return
        _speaking.value = true
        // start, feed and wait off the UI thread
        Thread {
            val p = runCatching { start(cmd.argv) }.getOrNull()
            if (p == null) { _speaking.value = false; return@Thread }
            proc = p
            runCatching {
                p.outputStream.use { it.write(text.toByteArray()) }
                p.inputStream.readAllBytes()
                p.waitFor()
            }
            if (proc === p) { proc = null; _speaking.value = false }
        }.apply { isDaemon = true }.start()
    }

    override fun stop() {
        val p = proc
        proc = null
        val wasSpeaking = _speaking.value
        _speaking.value = false
        p?.destroy()
        if (wasSpeaking || p != null) cmd.stop?.let { s -> Thread { runCatching { start(s).waitFor() } }.apply { isDaemon = true }.start() }
    }
}

private fun onPath(name: String): Boolean =
    System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, name).canExecute() }

@Composable
actual fun rememberSpeech(): Speech? {
    val speech = remember { speechCommand(System.getProperty("os.name").orEmpty(), ::onPath)?.let { CommandSpeech(it) } }
    DisposableEffect(speech) { onDispose { speech?.stop() } }
    return speech
}
