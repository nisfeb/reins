package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The OS's own speech command, when one is on hand: espeak-ng or espeak
 * (or spd-say) on Linux, `say` on macOS, SAPI through PowerShell on
 * Windows. The text goes on stdin (or, for PowerShell, as an argument
 * it reads from $args), never through a shell and never as an option.
 */
private class CommandSpeech(private val stdin: Boolean = true, private val command: (String) -> List<String>) : Speech {
    override val available = true
    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking
    @Volatile private var proc: Process? = null

    override fun speak(text: String) {
        stop()
        if (text.isBlank()) return
        val p = runCatching { ProcessBuilder(command(text)).redirectErrorStream(true).start() }.getOrNull() ?: return
        proc = p
        _speaking.value = true
        runCatching { p.outputStream.use { if (stdin) it.write(text.toByteArray()) } }
        Thread {
            runCatching { p.inputStream.readAllBytes(); p.waitFor() }
            if (proc === p) { proc = null; _speaking.value = false }
        }.apply { isDaemon = true }.start()
    }

    override fun stop() {
        proc?.let { proc = null; it.destroy() }
        _speaking.value = false
    }
}

private fun onPath(name: String): Boolean =
    System.getenv("PATH").orEmpty().split(File.pathSeparator).any { File(it, name).canExecute() }

private fun findSpeech(): Speech? {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    return when {
        os.contains("mac") && onPath("say") -> CommandSpeech { listOf("say", "-f", "-") }
        os.contains("win") -> CommandSpeech(stdin = false) { t ->
            // PowerShell reads the text from $args, never parsing it
            listOf("powershell", "-NoProfile", "-Command",
                "Add-Type -AssemblyName System.Speech; (New-Object System.Speech.Synthesis.SpeechSynthesizer).Speak(\$args[0])", t)
        }
        onPath("espeak-ng") -> CommandSpeech { listOf("espeak-ng", "--stdin") }
        onPath("espeak") -> CommandSpeech { listOf("espeak", "--stdin") }
        onPath("spd-say") -> CommandSpeech { listOf("spd-say", "-w", "-e") }
        else -> null
    }
}

@Composable
actual fun rememberSpeech(): Speech? {
    val speech = remember { findSpeech() }
    DisposableEffect(speech) { onDispose { speech?.stop() } }
    return speech
}
