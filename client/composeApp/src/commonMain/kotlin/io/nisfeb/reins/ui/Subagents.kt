package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent

private fun subagentBlocks(log: List<Pair<Long, SessionEvent>>): List<Pair<Long, OutputContent.Subagent>> =
    log.mapNotNull { (seq, e) -> ((e as? SessionEvent.Output)?.content as? OutputContent.Subagent)?.let { seq to it } }

/** Each subagent at its latest block, in the order they started. */
private fun latest(log: List<Pair<Long, SessionEvent>>): Map<String, Pair<Long, OutputContent.Subagent>> {
    val out = LinkedHashMap<String, Pair<Long, OutputContent.Subagent>>()
    subagentBlocks(log).forEach { (seq, a) -> out[a.id] = seq to a }
    return out
}

/** The subagents still running, each as its latest block. */
fun runningSubagents(log: List<Pair<Long, SessionEvent>>): List<OutputContent.Subagent> =
    latest(log).values.map { it.second }.filter { it.status == "running" }

/** The seqs of finished subagents' last blocks: the only subagent blocks shown as transcript lines. */
fun finishedSubagentSeqs(log: List<Pair<Long, SessionEvent>>): Set<Long> =
    latest(log).values.filter { it.second.status != "running" }.map { it.first }.toSet()

/** `12s`, `1m12s`, `1h2m`. */
fun fmtDuration(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60}m${s % 60}s"
        else -> "${s / 3600}h${(s % 3600) / 60}m"
    }
}

/** A finished subagent's transcript line. */
fun subagentLine(a: OutputContent.Subagent): String {
    val end = when (a.status) {
        "done" -> "done" + (a.durationMs?.let { " in ${fmtDuration(it)}" } ?: "")
        "failed" -> "failed" + (a.durationMs?.let { " after ${fmtDuration(it)}" } ?: "")
        else -> a.status
    }
    return "● agent ${a.type}: ${a.description} — $end"
}
