package io.nisfeb.reins.reins

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File

/**
 * One thing the client did or saw, for a bug report: when ([at], epoch
 * ms), what ([kind], as "pane.close") and a short "key=value" [detail].
 */
data class Action(val at: Long, val kind: String, val detail: String)

/** The log keeps this many actions, the newest. */
const val ACTION_LOG_MAX = 2_000

/** The file is rotated (to one .1 beside it) past this size. */
const val ACTION_FILE_MAX_BYTES = 256 * 1024L

/** A value in an action's detail is clipped to this many characters. */
const val ACTION_VALUE_MAX = 80

private const val KIND_MAX = 40

/** [v] as one short line: whitespace collapsed, secrets scrubbed, clipped to [ACTION_VALUE_MAX]. */
fun actionValue(v: Any?): String {
    val one = scrubSecrets(v.toString()).replace(Regex("""\s+"""), " ").trim()
    return if (one.length <= ACTION_VALUE_MAX) one else one.take(ACTION_VALUE_MAX - 1) + "…"
}

/** A session as the log names it: its controller and key, nothing of what it says. */
fun actionSid(sid: Sid): String = "${sid.controller}/${sid.key}"

/**
 * "k=v k2=v2" from [fields], nulls left out. Every value goes through
 * [actionValue]: callers pass kinds, sids, counts and short reasons,
 * never message text, tokens, cookies or command contents.
 */
fun actionDetail(vararg fields: Pair<String, Any?>): String =
    fields.filter { it.second != null }.joinToString(" ") { (k, v) ->
        "$k=" + actionValue(if (v is Sid) actionSid(v) else v)
    }

/**
 * A bounded log of [Action]s: the newest [max] in memory, and, with a
 * [file], each appended to it as it comes (on [io], in order), the file
 * rotated to "<name>.1" past [maxBytes], so a restart reads the last ones
 * back. Nothing in it is ever more than a kind and short values.
 */
class ActionLog(
    private val file: File? = null,
    private val max: Int = ACTION_LOG_MAX,
    private val maxBytes: Long = ACTION_FILE_MAX_BYTES,
    private val clock: () -> Long = { System.currentTimeMillis() },
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Any()
    private val entries = ArrayDeque<Action>()
    private val lines = Channel<String>(Channel.UNLIMITED)

    init {
        if (file != null) CoroutineScope(SupervisorJob() + io).launch {
            val loaded = load(file)
            synchronized(lock) {
                // read back behind what came while it was read
                val now = entries.toList()
                entries.clear()
                (loaded + now).takeLast(max).forEach { entries.addLast(it) }
            }
            for (line in lines) append(file, line)
        }
    }

    /** Record [kind] with [fields] (see [actionDetail]). */
    fun record(kind: String, vararg fields: Pair<String, Any?>) {
        val a = Action(clock(), kind.filter { !it.isWhitespace() }.take(KIND_MAX), actionDetail(*fields))
        synchronized(lock) {
            entries.addLast(a)
            while (entries.size > max) entries.removeFirst()
        }
        if (file != null) lines.trySend("${a.at}\t${a.kind}\t${a.detail}")
    }

    /** The actions held, oldest first. */
    fun entries(): List<Action> = synchronized(lock) { entries.toList() }

    private fun append(f: File, line: String) {
        runCatching {
            f.parentFile?.mkdirs()
            if (f.length() > maxBytes) {
                val old = File(f.parentFile, "${f.name}.1")
                old.delete()
                f.renameTo(old)
            }
            f.appendText(line + "\n")
        }
    }

    private fun load(f: File): List<Action> {
        val old = File(f.parentFile, "${f.name}.1")
        return listOf(old, f).flatMap { runCatching { it.readLines() }.getOrDefault(emptyList()) }
            .mapNotNull(::parse).takeLast(max)
    }

    private fun parse(line: String): Action? {
        val parts = line.split('\t', limit = 3)
        if (parts.size < 2) return null
        val at = parts[0].toLongOrNull() ?: return null
        return Action(at, parts[1], parts.getOrElse(2) { "" })
    }
}

/**
 * The process's action log: in memory only until the platform's entry
 * point gives it a file ([install]); recorded into from anywhere.
 */
object Actions {
    @Volatile var log: ActionLog = ActionLog()
        private set

    /** Use [log] from now on (once, at start; tests give their own). */
    fun install(log: ActionLog) { this.log = log }

    fun record(kind: String, vararg fields: Pair<String, Any?>) = log.record(kind, *fields)
}
