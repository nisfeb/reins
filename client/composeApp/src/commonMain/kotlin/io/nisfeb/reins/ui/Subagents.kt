package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent

/** How the harness's note on a resumed session begins (harness.ts RESUMED_NOTE); more may follow it. */
private const val RESUMED_NOTE = "resumed after harness restart"

/**
 * Each subagent at its latest block, in the order they started. One still
 * running when its harness restarted ended with it: a harness that was killed
 * never said so, so the resume note stops it here.
 */
private fun latest(log: List<Pair<Long, SessionEvent>>): Map<String, Pair<Long, OutputContent.Subagent>> {
    val out = LinkedHashMap<String, Pair<Long, OutputContent.Subagent>>()
    log.forEach { (seq, e) ->
        val c = (e as? SessionEvent.Output)?.content
        if (c is OutputContent.Subagent) out[c.id] = seq to c
        else if (c is OutputContent.Note && c.text.startsWith(RESUMED_NOTE)) out.entries.forEach { en ->
            val (at, a) = en.value
            if (a.status == "running") en.setValue(at to a.copy(status = "stopped"))
        }
    }
    return out
}

/** The subagents still running, each as its latest block. */
fun runningSubagents(log: List<Pair<Long, SessionEvent>>): List<OutputContent.Subagent> =
    latest(log).values.map { it.second }.filter { it.status == "running" }

/** Finished subagents as they ended, by their last block's seq: the only subagent blocks shown as transcript lines. */
fun finishedSubagents(log: List<Pair<Long, SessionEvent>>): Map<Long, OutputContent.Subagent> =
    latest(log).values.filter { it.second.status != "running" }.toMap()

/** `12s`, `1m 12s`, `1h 2m`. */
fun fmtDuration(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60}m ${s % 60}s"
        else -> "${s / 3600}h ${(s % 3600) / 60}m"
    }
}

/** A finished subagent's transcript line. */
fun subagentLine(a: OutputContent.Subagent): String {
    val end = when (a.status) {
        "done" -> "done" + (a.durationMs?.let { " in ${fmtDuration(it)}" } ?: "")
        "failed" -> "failed" + (a.durationMs?.let { " after ${fmtDuration(it)}" } ?: "")
        else -> a.status
    }
    return "Agent ${a.type}: ${a.description}, $end"
}
