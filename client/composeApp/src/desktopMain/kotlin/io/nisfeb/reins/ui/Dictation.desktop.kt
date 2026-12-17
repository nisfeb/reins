package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine

/**
 * The argv for a dictation command [template] run on the recording at
 * [file]. No shell is involved, so the rule is small and fixed:
 *
 * - whitespace separates arguments;
 * - `'single quotes'` keep everything inside as it is;
 * - `"double quotes"` keep spaces, and inside them `\"` and `\\` are a
 *   quote and a backslash;
 * - outside quotes a backslash before a space, a quote or a backslash
 *   makes it plain; any other backslash is kept (a Windows path);
 * - an unquoted argument starting `~/` starts at [home];
 * - `{file}` becomes [file] wherever it stands, after the split, so the
 *   path is always part of one argument; a template without it gets the
 *   path as its last argument.
 *
 * Nothing else is special: no variables, globs, pipes or redirects.
 * Fails on an empty template or an unclosed quote.
 */
internal fun dictationArgv(template: String, file: String, home: String = System.getProperty("user.home").orEmpty()): Result<List<String>> {
    val args = mutableListOf<String>()
    val cur = StringBuilder()
    var started = false       // an argument is open (so '' is an empty one)
    var tilde = false         // it began with an unquoted ~/
    var quote: Char? = null
    var i = 0
    fun close() {
        if (!started) return
        val a = cur.toString()
        args.add(if (tilde) home.trimEnd('/', '\\') + a.substring(1) else a)
        cur.clear(); started = false; tilde = false
    }
    while (i < template.length) {
        val c = template[i]
        val next = template.getOrNull(i + 1)
        when {
            quote == '\'' -> if (c == '\'') quote = null else cur.append(c)
            quote == '"' -> when {
                c == '"' -> quote = null
                c == '\\' && (next == '"' || next == '\\') -> { cur.append(next); i++ }
                else -> cur.append(c)
            }
            c == '\'' || c == '"' -> { quote = c; started = true }
            c.isWhitespace() -> close()
            c == '\\' && next != null && (next.isWhitespace() || next == '\'' || next == '"' || next == '\\') -> {
                cur.append(next); started = true; i++
            }
            else -> {
                if (!started && c == '~' && next == '/') tilde = true
                cur.append(c); started = true
            }
        }
        i++
    }
    if (quote != null) return Result.failure(IllegalArgumentException("the dictation command has an unclosed $quote"))
    close()
    if (args.isEmpty()) return Result.failure(IllegalArgumentException("no dictation command is set"))
    val out = if (args.any { "{file}" in it }) args.map { it.replace("{file}", file) } else args + file
    return Result.success(out)
}

/** A speech-to-text tool's output as one line of text: whitespace collapsed, whisper's silence marker dropped. */
internal fun dictationOutput(stdout: String): String =
    stdout.replace("[BLANK_AUDIO]", " ").replace(Regex("\\s+"), " ").trim()

/** The recording's format: 16 kHz, 16-bit, mono, signed little-endian, what speech models take. */
internal val DICTATION_FORMAT = AudioFormat(16_000f, 16, 1, true, false)

/**
 * Hears a pause: fed 16-bit little-endian mono samples, [feed] turns
 * true once something louder than [threshold] (of 32768) has been heard
 * and then [quietMs] have passed without it. Silence before any speech
 * never ends a dictation.
 */
internal class PauseDetector(
    private val sampleRate: Int = 16_000,
    private val threshold: Int = 1_200,
    private val quietMs: Int = 2_000,
) {
    private var spoke = false
    private var quiet = 0L   // samples since the last loud one

    fun feed(buf: ByteArray, len: Int): Boolean {
        var i = 0
        while (i + 1 < len) {
            val v = (buf[i].toInt() and 0xff) or (buf[i + 1].toInt() shl 8)
            if (kotlin.math.abs(v) >= threshold) { spoke = true; quiet = 0 } else quiet++
            i += 2
        }
        return spoke && quiet * 1000 / sampleRate >= quietMs
    }
}

/** A microphone recording in progress. */
internal interface Recording {
    /** Stop and write what was heard to [file] as a WAV; false when nothing was recorded. */
    fun finish(file: File): Boolean
    /** Stop and keep nothing. */
    fun discard()
}

/** Opens the microphone; [onHearing] fires once live audio flows, [onPause] when the speaker pauses or time is up. */
internal interface Recorder {
    fun start(onPause: () -> Unit, onHearing: () -> Unit = {}, holdToTalk: () -> Boolean = { false }): Recording
}

/** Whether this machine has a microphone line for [DICTATION_FORMAT]. */
internal fun hasMicrophone(): Boolean =
    runCatching { AudioSystem.isLineSupported(DataLine.Info(TargetDataLine::class.java, DICTATION_FORMAT)) }.getOrDefault(false)

/** Whether [LineRecorder] should stop after buffering [bytes] with [paused] detected. */
internal fun lineRecorderShouldStop(bytes: Int, limitBytes: Int, holdToTalk: Boolean, paused: Boolean): Boolean =
    bytes >= limitBytes || (!holdToTalk && paused)

/**
 * The default microphone through javax.sound.sampled, held in memory
 * (32 kB a second) until [Recording.finish] writes the WAV. Recording
 * ends by itself at a pause (unless held for push-to-talk) or after [maxSeconds].
 */
internal class LineRecorder(private val maxSeconds: Int = 120) : Recorder {
    override fun start(onPause: () -> Unit, onHearing: () -> Unit, holdToTalk: () -> Boolean): Recording {
        val btSwitch = DesktopBluetoothAudio.switchExpected()
        val line = AudioSystem.getLine(DataLine.Info(TargetDataLine::class.java, DICTATION_FORMAT)) as TargetDataLine
        line.open(DICTATION_FORMAT)
        line.start()
        val heard = ByteArrayOutputStream()
        val reader = Thread({
            val buf = ByteArray(1_600)   // 50 ms
            val pause = PauseDetector()
            val startGate = MicStartGate<ByteArray>(
                needsRouteWait = btSwitch,
                checkRouteReady = { DesktopBluetoothAudio.isInputReady() },
                routeTimeoutMs = DesktopBluetoothAudio.SWITCH_TIMEOUT_MS,
            )
            val limit = maxSeconds * 32_000
            var told = false
            while (true) {
                val n = runCatching { line.read(buf, 0, buf.size) }.getOrDefault(-1)
                if (n <= 0) break
                val copy = buf.copyOf(n)
                when (val res = startGate.step(copy) { it.feedPcm16Le(buf, n) }) {
                    MicStartOutcome.Waiting -> continue
                    MicStartOutcome.TimedOut -> {
                        if (!told) { told = true; onPause() }
                        break
                    }
                    is MicStartOutcome.Ready -> {
                        onHearing()
                        val bytes = synchronized(heard) {
                            res.chunks.forEach { heard.write(it, 0, it.size) }
                            heard.size()
                        }
                        val paused = res.chunks.any { pause.feed(it, it.size) }
                        if (!told && lineRecorderShouldStop(bytes, limit, holdToTalk(), paused)) { told = true; onPause() }
                        if (bytes >= limit) break
                    }
                    MicStartOutcome.Live -> {
                        val bytes = synchronized(heard) { heard.write(buf, 0, n); heard.size() }
                        val paused = pause.feed(buf, n)
                        if (!told && lineRecorderShouldStop(bytes, limit, holdToTalk(), paused)) { told = true; onPause() }
                        if (bytes >= limit) break
                    }
                }
            }
        }, "reins-dictation-mic").apply { isDaemon = true; start() }
        fun close() {
            runCatching { line.stop() }
            runCatching { line.close() }
            if (Thread.currentThread() !== reader) runCatching { reader.join(1_000) }
        }
        return object : Recording {
            override fun finish(file: File): Boolean {
                close()
                val bytes = synchronized(heard) { heard.toByteArray() }
                if (bytes.isEmpty()) return false
                AudioInputStream(ByteArrayInputStream(bytes), DICTATION_FORMAT, (bytes.size / 2).toLong()).use {
                    AudioSystem.write(it, AudioFileFormat.Type.WAVE, file)
                }
                return true
            }
            override fun discard() = close()
        }
    }
}

/** A finished run of the dictation command. */
internal data class CommandResult(val exit: Int, val stdout: String, val stderr: String)

/** Runs an argv to its end; [kill] is handed the way to stop it early. Null when [timeoutMs] ran out. */
internal fun interface CommandRunner {
    fun run(argv: List<String>, timeoutMs: Long, kill: (() -> Unit) -> Unit): CommandResult?
}

/** The real runner: no shell, stdin closed, output kept in temp files so a chatty tool never blocks. */
internal val ProcessRunner = CommandRunner { argv, timeoutMs, kill ->
    val out = File.createTempFile("reins-dictation", ".out")
    val err = File.createTempFile("reins-dictation", ".err")
    try {
        val p = ProcessBuilder(argv).redirectOutput(out).redirectError(err).start()
        kill { p.destroyForcibly() }
        runCatching { p.outputStream.close() }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) { p.destroyForcibly(); null }
        else CommandResult(p.exitValue(), out.readText(), err.readText())
    } finally {
        out.delete(); err.delete()
    }
}

/**
 * Dictation through a command the user sets, there being no system
 * speech-to-text to call: the microphone is recorded to a temp WAV
 * while listening, then [command] (see [dictationArgv]) is run on it
 * and what it prints is the text. There are no partial results: the
 * state is working while the command runs. The WAV is deleted after.
 *
 * Unavailable until a command is set and [microphone] says a line
 * exists. Each dictation takes a generation number; a cancel or a new
 * start moves it on, so a late pause or a finished command from an
 * older one changes nothing. Nothing here throws: a failure becomes
 * [DictationState.Error].
 */
internal class CommandDictation(
    private val command: () -> String,
    private val recorder: Recorder = LineRecorder(),
    private val runner: CommandRunner = ProcessRunner,
    microphone: () -> Boolean = ::hasMicrophone,
    private val timeoutMs: Long = 60_000,
    private val tempFile: () -> File = { File.createTempFile("reins-dictation", ".wav") },
) : Dictation {
    // asked once, and only after a command is set: it walks the sound system's mixers
    private val microphone by lazy(microphone)
    override val available: Boolean get() = command().isNotBlank() && microphone
    private val _state = MutableStateFlow<DictationState>(DictationState.Idle)
    override val state: StateFlow<DictationState> = _state
    private val lock = Any()
    private var gen = 0L
    private var recording: Recording? = null
    private var onFinal: (String) -> Unit = {}
    private var kill: (() -> Unit)? = null
    @Volatile private var holding = false
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "reins-dictation").apply { isDaemon = true }
    }

    override fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit) =
        startInternal(onPartial, onFinal, holdToTalk = false)

    override fun startHoldToTalk(onPartial: (String) -> Unit, onFinal: (String) -> Unit) =
        startInternal(onPartial, onFinal, holdToTalk = true)

    override fun releaseHoldToTap() {
        holding = false
    }

    private fun startInternal(onPartial: (String) -> Unit, onFinal: (String) -> Unit, holdToTalk: Boolean) {
        val g = synchronized(lock) {
            if (_state.value.active) return
            if (!available) { _state.value = DictationState.Error("Dictation is not set up"); return }
            this.onFinal = onFinal
            holding = holdToTalk
            // stay in Starting until the microphone is actually open and delivering audio
            _state.value = DictationState.Starting
            ++gen
        }
        // opening the line can block: off the UI thread
        worker.execute {
            val rec = runCatching {
                recorder.start(
                    onPause = {
                        val starting = synchronized(lock) { gen == g && _state.value == DictationState.Starting }
                        if (starting) cancel() else finish(g)
                    },
                    onHearing = {
                        synchronized(lock) {
                            if (gen == g && _state.value == DictationState.Starting) _state.value = DictationState.Listening
                        }
                    },
                    holdToTalk = { holding && synchronized(lock) { gen == g } },
                )
            }
            synchronized(lock) {
                if (gen != g) { rec.getOrNull()?.discard(); return@execute }
                rec.onSuccess { recording = it }
                    .onFailure { _state.value = DictationState.Error("Couldn't open the microphone: ${it.message ?: it::class.simpleName}") }
            }
        }
    }

    override fun stop() {
        holding = false
        val (starting, g) = synchronized(lock) { (_state.value == DictationState.Starting) to gen }
        if (starting) cancel() else finish(g)
    }

    // the recording of dictation [g] ends: run the command on it
    private fun finish(g: Long) {
        synchronized(lock) {
            if (gen != g || _state.value != DictationState.Listening) return
            _state.value = DictationState.Working
        }
        worker.execute {
            val (rec, done) = synchronized(lock) {
                if (gen != g) return@execute
                recording.also { recording = null } to onFinal
            }
            val file = runCatching { tempFile() }.getOrNull()
            val result: Result<String> = runCatching {
                if (rec == null || file == null || !rec.finish(file)) error("Nothing was recorded")
                val argv = dictationArgv(command(), file.absolutePath).getOrThrow()
                val r = runner.run(argv, timeoutMs) { k ->
                    val late = synchronized(lock) { if (gen == g) { kill = k; false } else true }
                    if (late) k()
                } ?: error("The dictation command timed out after ${timeoutMs / 1000} s")
                if (r.exit != 0) error("The dictation command failed (${r.exit})" +
                    r.stderr.lineSequence().lastOrNull { it.isNotBlank() }?.let { ": ${it.trim().take(200)}" }.orEmpty())
                dictationOutput(r.stdout)
            }
            runCatching { file?.delete() }
            if (synchronized(lock) { kill = null; gen != g }) return@execute
            // the text first, then idle: whoever watches the state already has the words
            result.getOrNull()?.takeIf { it.isNotEmpty() }?.let { text -> runCatching { done(text) } }
            synchronized(lock) {
                if (gen == g) _state.value = result.fold(
                    { DictationState.Idle },
                    { DictationState.Error(it.message ?: "Dictation failed") },
                )
            }
        }
    }

    override fun cancel() {
        holding = false
        val (rec, k) = synchronized(lock) {
            gen++
            _state.value = DictationState.Idle
            Pair(recording, kill).also { recording = null; kill = null }
        }
        k?.invoke()
        rec?.let { r -> worker.execute { runCatching { r.discard() } } }
    }
}

@Composable
actual fun rememberDictation(): Dictation? {
    val settings = LocalVoiceSettings.current ?: return null
    // the command the user set, when there is one; else reins's own recognizer
    val byCommand = settings.dictationCommand.isNotBlank() || !VoiceModels.present("stt")
    val dictation = remember(settings, byCommand) {
        if (byCommand) CommandDictation(command = { settings.dictationCommand })
        else BuiltInDictation(handsFree = { settings.handsFree }, serverUrl = { settings.voiceServerUrl })
    }
    DisposableEffect(dictation) { onDispose { dictation.cancel() } }
    androidx.compose.runtime.LaunchedEffect(dictation) {
        if (settings.dictationUsed || settings.handsFree) dictation.prepare()
    }
    return dictation
}
