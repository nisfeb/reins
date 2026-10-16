package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.isTurnEnd
import kotlinx.coroutines.delay

// Signs of life while an agent works with nothing new to show: a spinner
// and counters on the subagent strip and on a working row above the
// composer. Their clocks run only while something is running, and only
// the strip and the row read them, so the transcript never recomposes on
// a tick.

/** The spinner's frames, a quarter turn each. */
val SPINNER = listOf("◐", "◓", "◑", "◒")

/** `0:42`, `3:15`, `1:02:07`. */
fun fmtElapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = (s % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$sec" else "$m:$sec"
}

/**
 * When a running subagent started: when this client first saw it, less
 * what it had already run by its latest block then.
 */
fun subagentStart(seenAt: Long, durationMs: Long?): Long = seenAt - (durationMs ?: 0L)

/**
 * A running subagent's start for its timer: when its task started on the
 * host, as the harness says ([OutputContent.Subagent.startedAt]); else the
 * first sight here ([seen], kept across rebuilds of the screen), worked out
 * once by [subagentStart] and remembered in [seen].
 */
fun subagentStartOf(a: OutputContent.Subagent, seen: MutableMap<String, Long>, now: Long): Long =
    a.startedAt ?: seen.getOrPut(a.id) { subagentStart(now, a.durationMs) }

/** The seq of the user turn still in flight (sent, its turn not yet ended), if any. */
fun inFlightTurn(log: List<Pair<Long, SessionEvent>>): Long? {
    for ((seq, e) in log.asReversed()) {
        if (isTurnEnd(e)) return null
        if (((e as? SessionEvent.Output)?.content as? OutputContent.Turn)?.working == false) return null
        if ((e as? SessionEvent.Output)?.content is OutputContent.User) return seq
    }
    return null
}

/**
 * The working row shows while the session runs with a turn in flight and
 * nothing asked of the user; a pending prompt is the indicator then.
 */
fun showActivity(inFlight: Boolean, status: String, prompt: Boolean): Boolean =
    inFlight && status == "running" && !prompt

/** `working · 2:14`, then `· last output 45s ago` once quiet for over 15 s. */
fun activityLine(elapsedMs: Long, sinceOutputMs: Long): String =
    "working · ${fmtElapsed(elapsedMs)}" +
        if (sinceOutputMs > QUIET_MS) " · last output ${fmtDuration(sinceOutputMs)} ago" else ""

/** When the working row's turn began and its last output came, in ms. */
data class WorkingTimes(val turnStartAt: Long, val lastOutputAt: Long)

/**
 * The working row's times, kept across a reopen. The log carries no
 * times, so they come from what this client saw: when it first saw the
 * turn logged ([turnSeenAt]) or sent it ([sentAt]), when the newest output
 * came ([outputSeenAt]), and the session's last activity on the ship
 * ([activeAt]), which no turn start can be later than. Each candidate is
 * no earlier than the truth, so the earliest wins for the start; the last
 * output is the latest known. Only with nothing known is it [opened].
 */
fun workingTimes(turnSeenAt: Long?, sentAt: Long?, outputSeenAt: Long?, activeAt: Long?, opened: Long): WorkingTimes {
    val start = listOfNotNull(turnSeenAt, sentAt, activeAt).minOrNull() ?: opened
    val output = listOfNotNull(outputSeenAt, activeAt).maxOrNull() ?: start
    return WorkingTimes(start, output)
}

/** No output for longer than this, and the working row says how long. */
const val QUIET_MS = 15_000L

// ---------------------------------------------------------------------------
// Per-tool activity label (P1)
// ---------------------------------------------------------------------------

/** The basename of a path (its last `/`-separated part), the path itself if none. */
private fun basename(path: String): String = path.substringAfterLast('/').ifBlank { path }

/** An MCP tool's name made readable: `mcp__lattice__memory_recall` -> "lattice memory recall". */
private fun humanizeMcp(name: String): String =
    name.removePrefix("mcp").trim('_')
        .split(Regex("__|_")).filter { it.isNotBlank() }.joinToString(" ")
        .ifBlank { name }

/**
 * A short human label for what a single tool call is doing, from its name and
 * the string fields of its input. PURE and Compose-free so both the working
 * row and the fleet grid (F1) reuse it. Unknown tools show their name.
 */
fun toolActivityLabel(name: String, input: Map<String, String>): String = when (name) {
    "Edit", "Write", "MultiEdit" -> "editing " + basename(input["file_path"].orEmpty())
    "Read" -> "reading " + basename(input["file_path"].orEmpty())
    "Bash" -> "running " + input["command"].orEmpty().trim().substringBefore(' ')
    "Grep", "Glob" -> "searching"
    "WebFetch" -> "fetching"
    "WebSearch" -> "searching web"
    "Task" -> "subagent: " + (input["description"]?.ifBlank { null } ?: input["subagent_type"].orEmpty())
    else -> if (name.contains("__") || name.startsWith("mcp")) humanizeMcp(name) else name
}

/** A tool block's input JSON object as a flat map of its string fields. */
private fun toolInputMap(input: String): Map<String, String> {
    val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(input) as? kotlinx.serialization.json.JsonObject }
        .getOrNull() ?: return emptyMap()
    return o.mapNotNull { (k, v) ->
        (v as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.let { k to it }
    }.toMap()
}

/**
 * The activity label for a session right now, from its log: the latest tool
 * call's label while the turn runs, "thinking" when the newest thing is
 * assistant text between tools, and null (idle) once the turn ends. Reused by
 * the working row and the fleet grid (F1).
 */
fun activityLabel(log: List<Pair<Long, SessionEvent>>): String? {
    for ((_, e) in log.asReversed()) {
        if (isTurnEnd(e)) return null
        val c = (e as? SessionEvent.Output)?.content
        when (c) {
            is OutputContent.Turn -> if (c.working == false) return null
            is OutputContent.Tool -> return toolActivityLabel(c.name, toolInputMap(c.input))
            is OutputContent.Text -> return "thinking"
            else -> {}
        }
    }
    return null
}

/** [clock] once a second while [active]; one ticker for the strip and the row. */
@Composable
fun rememberTicker(active: Boolean, clock: () -> Long): State<Long> {
    val now = remember { mutableLongStateOf(clock()) }
    LaunchedEffect(active) {
        while (active) {
            now.longValue = clock()
            delay(1_000)
        }
    }
    return now
}

/** The spinner's frame index, stepping at 8 fps while [active]. */
@Composable
fun rememberSpinnerFrame(active: Boolean): State<Int> {
    val frame = remember { mutableIntStateOf(0) }
    LaunchedEffect(active) {
        while (active) {
            delay(125)
            frame.intValue = (frame.intValue + 1) % SPINNER.size
        }
    }
    return frame
}
