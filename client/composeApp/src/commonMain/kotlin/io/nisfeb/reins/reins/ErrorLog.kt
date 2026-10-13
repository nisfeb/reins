package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.suggestAgent
import io.nisfeb.reins.ui.suggestDevice
import io.nisfeb.reins.ui.taskCwd
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * One thing that went wrong in the client: an uncaught exception
 * ("crash"), one a coroutine caught ("error"), or an action the ship
 * refused or left unconfirmed ("refused"). [at] is epoch ms.
 */
@Serializable
data class ErrorReport(
    val at: Long, val version: String, val platform: String, val kind: String,
    val action: String, val message: String, val trace: String,
)

/** The log keeps this many reports, the newest. */
const val ERROR_LOG_MAX = 200

/** A report's stack trace is clipped to this many characters. */
const val TRACE_MAX = 4_000

/** Field caps, so one report can never be huge. */
private const val ACTION_MAX = 500
private const val MESSAGE_MAX = 2_000
private const val SHORT_MAX = 100

/** [r] with every field scrubbed of secrets and capped. */
fun cleanReport(r: ErrorReport): ErrorReport = r.copy(
    version = scrubSecrets(r.version).take(SHORT_MAX),
    platform = scrubSecrets(r.platform).take(SHORT_MAX),
    kind = r.kind.take(SHORT_MAX),
    action = scrubSecrets(r.action).take(ACTION_MAX),
    message = scrubSecrets(r.message).take(MESSAGE_MAX),
    trace = scrubSecrets(r.trace).let { if (it.length <= TRACE_MAX) it else it.take(TRACE_MAX - 2) + "\n…" },
)

/**
 * A small ring log of [ErrorReport]s in [file], newest first, every one
 * scrubbed as it comes in, so neither the file nor the screen ever holds
 * a raw secret. The file is read and written on [io]; only [addNow], for
 * the crash handler, writes on the caller's thread, so the report is
 * there for the next launch.
 */
class ErrorLog(
    private val file: File,
    private val max: Int = ERROR_LOG_MAX,
    private val io: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
) {
    private val lock = Any()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + io)
    private val _reports = MutableStateFlow<List<ErrorReport>>(emptyList())
    /** The reports, newest first (empty until the file is read). */
    val reports: StateFlow<List<ErrorReport>> = _reports.asStateFlow()

    init {
        scope.launch {
            val loaded = load()
            synchronized(lock) { _reports.value = (_reports.value + loaded).take(max) }
        }
    }

    /** Keep [report]; the file is written on [io]. */
    fun add(report: ErrorReport) {
        val next = synchronized(lock) { (listOf(cleanReport(report)) + _reports.value).take(max).also { _reports.value = it } }
        scope.launch { synchronized(lock) { write(next) } }
    }

    /** Keep [report] and write the file now, on this thread: for a crash, before the process ends. */
    fun addNow(report: ErrorReport) = synchronized(lock) {
        val onDisk = if (_reports.value.isEmpty()) load() else _reports.value
        val next = (listOf(cleanReport(report)) + onDisk).take(max)
        write(next)
        _reports.value = next
    }

    fun clear() {
        synchronized(lock) { _reports.value = emptyList() }
        scope.launch { synchronized(lock) { write(emptyList()) } }
    }

    private fun load(): List<ErrorReport> =
        runCatching { JSON.decodeFromString(ListSerializer(ErrorReport.serializer()), file.readText()) }
            .getOrDefault(emptyList()).take(max).map(::cleanReport)

    private fun write(list: List<ErrorReport>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(JSON.encodeToString(ListSerializer(ErrorReport.serializer()), list))
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
    }
}

private val SECRETS = listOf(
    // data URIs and long base64 runs: images, keys, blobs
    Regex("""data:[^\s,]*,\S*""") to "[data]",
    Regex("""[A-Za-z0-9+/]{200,}={0,2}""") to "[data]",
    // Urbit's session cookie, wherever it appears
    Regex("""(urbauth-~[a-z-]+=)[^;\s]+""") to "$1***",
    Regex("""(?i)(cookie:\s*)[^\n]+""") to "$1***",
    Regex("""(?i)(authorization:\s*)[^\n]+""") to "$1***",
    Regex("""(?i)\bbearer\s+\S+""") to "Bearer ***",
    // credentials in a URL, secret-looking query parameters and JSON values
    Regex("""(://)[^/\s:@]+:[^/\s@]+@""") to "$1***@",
    Regex("""(?i)([?&][A-Za-z_]*(?:token|key|secret|password|code|auth)[A-Za-z_]*=)[^&\s]+""") to "$1***",
    Regex("""(?i)("[A-Za-z_]*(?:token|key|secret|password|auth)[A-Za-z_]*"\s*:\s*")[^"]*(")""") to "$1***$2",
    // a +code (four Urbit syllable-pairs)
    Regex("""\b[a-z]{6}-[a-z]{6}-[a-z]{6}-[a-z]{6}\b""") to "***",
    // API keys, then any long opaque token mixing letters and digits
    Regex("""\bsk-[A-Za-z0-9_-]{8,}""") to "sk-***",
    Regex("""(?<![A-Za-z0-9_-])(?=[A-Za-z0-9_-]*\d)(?=[A-Za-z0-9_-]*[A-Za-z])[A-Za-z0-9_-]{32,}(?![A-Za-z0-9_-])""") to "[secret]",
)

/** [text] with cookies, tokens, keys, +codes and URL credentials replaced by ***. */
fun scrubSecrets(text: String): String = SECRETS.fold(text) { t, (re, with) -> re.replace(t, with) }

/** A report of [e]: its message and stack trace, scrubbed, the trace clipped to [TRACE_MAX]. */
fun reportFrom(e: Throwable, kind: String, action: String, version: String, platform: String, now: Long): ErrorReport {
    val trace = scrubSecrets(e.stackTraceToString())
    return ErrorReport(
        at = now, version = version, platform = platform, kind = kind, action = action,
        message = scrubSecrets("${e::class.simpleName ?: "Throwable"}: ${e.message.orEmpty()}"),
        trace = if (trace.length <= TRACE_MAX) trace else trace.take(TRACE_MAX - 2) + "\n…",
    )
}

/**
 * Report every uncaught exception into [log] before handing it on to
 * whatever handler was there (on Android, the one that ends the process).
 * The report is written synchronously, so the next launch has it.
 */
fun installCrashHandler(log: ErrorLog, version: String, platform: String) {
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, e ->
        runCatching { log.addNow(reportFrom(e, "crash", "uncaught on ${thread.name}", version, platform, System.currentTimeMillis())) }
        // with no handler before ours, say it the way the JVM would have
        if (previous != null) previous.uncaughtException(thread, e)
        else { System.err.print("Exception in thread \"${thread.name}\" "); e.printStackTrace() }
    }
}

/** The project a client error report is filed against. */
const val REPORTS_PROJECT = "personal/reins"

/** The task item that files [r] for Claude: a first line to read, then where and what. */
fun reportTaskItem(r: ErrorReport): String {
    val first = r.message.lineSequence().firstOrNull().orEmpty().take(120)
    return buildString {
        append("Investigate client error: ").append(first).append("\n\n")
        append("reins client ").append(r.version).append(" on ").append(r.platform)
        append(", ").append(r.kind)
        if (r.action.isNotBlank()) append(", while: ").append(r.action)
        append(", at ").append(java.time.Instant.ofEpochMilli(r.at)).append(".\n")
        if (r.trace.isNotBlank()) append("\n```\n").append(r.trace.trimEnd()).append("\n```\n")
    }.let(::scrubSecrets)
}

/** "Send all" files at most this many reports... */
const val SEND_ALL_MAX = 20
/** ...in an item of at most this many characters. */
const val SEND_ALL_CHARS = 16_000

/**
 * One task for several reports: how many and the newest first, then the
 * newest [SEND_ALL_MAX] in turn, each message line and trace clipped, the
 * whole held under [SEND_ALL_CHARS] with a note of how many were left out.
 */
fun reportsTaskItem(rs: List<ErrorReport>): String {
    if (rs.size == 1) return reportTaskItem(rs.single())
    val sorted = rs.sortedByDescending { it.at }
    val head = "Investigate client errors: ${rs.size} reports, newest " +
        sorted.firstOrNull()?.message?.lineSequence()?.firstOrNull().orEmpty().take(120) + "\n\n"
    val out = StringBuilder(head)
    var included = 0
    for (r in sorted.take(SEND_ALL_MAX)) {
        val part = buildString {
            append("- ").append(r.kind).append(" in ").append(r.version).append(" on ").append(r.platform)
            append(": ").append(r.message.lineSequence().firstOrNull().orEmpty().take(200))
            if (r.action.isNotBlank()) append(" (while: ").append(r.action.take(120)).append(")")
            append("\n")
            if (r.trace.isNotBlank()) append("\n```\n").append(r.trace.take(1_500).trimEnd()).append("\n```\n\n")
        }
        if (out.length + part.length > SEND_ALL_CHARS - 60) break
        out.append(part)
        included++
    }
    if (included < rs.size) out.append("… ").append(rs.size - included).append(" more not included\n")
    return scrubSecrets(out.toString())
}

/** Who a report's task goes to, as New Task would pick it: the best machine with the project, Claude Code. */
fun reportAssignee(
    dispatch: Dispatch?, devices: List<String>, inventory: Map<String, List<AgentDesc>>, ourPatp: String,
): Pair<Assignee, String> {
    val device = suggestDevice(REPORTS_PROJECT, dispatch, devices) ?: ourPatp
    val agent = suggestAgent(inventory[device]?.map { it.id }.orEmpty()).ifBlank { "claude-code" }
    return Assignee(device, agent, "") to taskCwd(REPORTS_PROJECT, device, dispatch, "")
}
