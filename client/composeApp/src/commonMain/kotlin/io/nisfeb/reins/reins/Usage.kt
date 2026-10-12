package io.nisfeb.reins.reins

import kotlin.math.roundToLong

/** A session's spend so far: tokens (input + output + cache reads) and dollars, null when no cost was reported. */
data class UsageTotals(val tokens: Long, val costUsd: Double?)

/** Sum every turn's usage block in [log]; null when there are none. */
fun sessionUsage(log: List<Pair<Long, SessionEvent>>): UsageTotals? {
    val turns = log.mapNotNull { (it.second as? SessionEvent.Output)?.content as? OutputContent.Usage }
    if (turns.isEmpty()) return null
    val costs = turns.mapNotNull { it.costUsd }
    return UsageTotals(
        turns.sumOf { it.inputTokens + it.outputTokens + it.cacheRead },
        if (costs.isEmpty()) null else (costs.sum() * 1e6).roundToLong() / 1e6,
    )
}

private fun tenths(x: Double): String {
    val t = (x * 10).roundToLong()
    return "${t / 10}.${t % 10}"
}

/** `12.4k tok · $0.31`, or tokens alone when no cost is known. */
fun usageLabel(u: UsageTotals): String {
    val tok = when {
        u.tokens >= 1_000_000 -> tenths(u.tokens / 1_000_000.0) + "M"
        u.tokens >= 1_000 -> tenths(u.tokens / 1_000.0) + "k"
        else -> u.tokens.toString()
    }
    val cost = u.costUsd?.let {
        val cents = (it * 100).roundToLong()
        " · $" + (cents / 100) + "." + (cents % 100).toString().padStart(2, '0')
    } ?: ""
    return "$tok tok$cost"
}

/** The session's top-bar status line: its status, then its usage when any. */
fun statusLine(status: String, usage: UsageTotals?): String =
    listOfNotNull(status.ifBlank { null }, usage?.let(::usageLabel)).joinToString(" · ")
