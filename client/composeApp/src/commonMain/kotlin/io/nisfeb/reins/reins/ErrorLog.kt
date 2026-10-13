package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.suggestAgent
import io.nisfeb.reins.ui.suggestDevice
import io.nisfeb.reins.ui.taskCwd
import kotlinx.coroutines.flow.MutableStateFlow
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

/**
 * A small ring log of [ErrorReport]s in [file], newest first. Every add
 * writes the file at once (temp file, then rename), so a crash handler's
 * report is there for the next launch to show.
 */
class ErrorLog(private val file: File, private val max: Int = ERROR_LOG_MAX) {
    private val lock = Any()
    private val _reports = MutableStateFlow(load())
    /** The reports, newest first. */
    val reports: StateFlow<List<ErrorReport>> = _reports.asStateFlow()

    fun add(report: ErrorReport) = synchronized(lock) {
        val next = (listOf(report) + _reports.value).take(max)
        write(next)
        _reports.value = next
    }

    fun clear() = synchronized(lock) {
        write(emptyList())
        _reports.value = emptyList()
    }

    private fun load(): List<ErrorReport> =
        runCatching { JSON.decodeFromString(ListSerializer(ErrorReport.serializer()), file.readText()) }
            .getOrDefault(emptyList()).take(max)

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
    // Urbit's session cookie, wherever it appears
    Regex("""(urbauth-~[a-z-]+=)[^;\s]+""") to "$1***",
    Regex("""(?i)(cookie:\s*)[^\n]+""") to "$1***",
    Regex("""(?i)(authorization:\s*)[^\n]+""") to "$1***",
    Regex("""(?i)\bbearer\s+\S+""") to "Bearer ***",
    // credentials in a URL, and secret-looking query parameters
    Regex("""(://)[^/\s:@]+:[^/\s@]+@""") to "$1***@",
    Regex("""(?i)([?&](?:code|token|password|key|secret|auth)=)[^&\s]+""") to "$1***",
    // a +code (four Urbit syllable-pairs)
    Regex("""\b[a-z]{6}-[a-z]{6}-[a-z]{6}-[a-z]{6}\b""") to "***",
    // API keys
    Regex("""\bsk-[A-Za-z0-9_-]{8,}""") to "sk-***",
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
        runCatching { log.add(reportFrom(e, "crash", "uncaught on ${thread.name}", version, platform, System.currentTimeMillis())) }
        previous?.uncaughtException(thread, e)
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

/** One task for several reports: how many and the newest first, then each in turn (traces clipped shorter). */
fun reportsTaskItem(rs: List<ErrorReport>): String {
    if (rs.size == 1) return reportTaskItem(rs.single())
    val newest = rs.maxByOrNull { it.at }
    return buildString {
        append("Investigate client errors: ").append(rs.size).append(" reports, newest ")
        append(newest?.message?.lineSequence()?.firstOrNull().orEmpty().take(120)).append("\n\n")
        rs.sortedByDescending { it.at }.forEach { r ->
            append("- ").append(r.kind).append(" in ").append(r.version).append(" on ").append(r.platform)
            append(": ").append(r.message.lineSequence().firstOrNull().orEmpty())
            if (r.action.isNotBlank()) append(" (while: ").append(r.action).append(")")
            append("\n")
            if (r.trace.isNotBlank()) append("\n```\n").append(r.trace.take(1_500).trimEnd()).append("\n```\n\n")
        }
    }.let(::scrubSecrets)
}

/** Who a report's task goes to, as New Task would pick it: the best machine with the project, Claude Code. */
fun reportAssignee(
    dispatch: Dispatch?, devices: List<String>, inventory: Map<String, List<AgentDesc>>, ourPatp: String,
): Pair<Assignee, String> {
    val device = suggestDevice(REPORTS_PROJECT, dispatch, devices) ?: ourPatp
    val agent = suggestAgent(inventory[device]?.map { it.id }.orEmpty()).ifBlank { "claude-code" }
    return Assignee(device, agent, "") to taskCwd(REPORTS_PROJECT, device, dispatch, "")
}
