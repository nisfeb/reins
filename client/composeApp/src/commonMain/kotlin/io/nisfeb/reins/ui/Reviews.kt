package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReviewFinding
import io.nisfeb.reins.reins.SessionEvent

// A peer review in a session's log: the harness sends a {"review":{...}}
// block each time the review moves. One card per round, at its latest
// block, so "reviewing" turns into the round's verdict in place.

private fun reviewBlocks(log: List<Pair<Long, SessionEvent>>): List<Pair<Long, OutputContent.Review>> =
    log.mapNotNull { (seq, e) -> ((e as? SessionEvent.Output)?.content as? OutputContent.Review)?.let { seq to it } }

/** The seqs of the review blocks shown: the latest of each review's round. */
fun shownReviewSeqs(log: List<Pair<Long, SessionEvent>>): Set<Long> {
    val out = LinkedHashMap<Pair<String, Int>, Long>()
    reviewBlocks(log).forEach { (seq, r) -> out[r.id to r.round] = seq }
    return out.values.toSet()
}

private val LIVE = setOf("reviewing", "author")

/** The review still running in this log, at its latest block, or null. */
fun runningReview(log: List<Pair<Long, SessionEvent>>): OutputContent.Review? =
    reviewBlocks(log).lastOrNull()?.second?.takeIf { it.status in LIVE }

/** Who reviews a session of [agentId]: Neon for Claude, Claude for Antigravity, else nobody. */
fun reviewerFor(agentId: String): String? = when (agentId) {
    "claude-code" -> "Neon"
    "antigravity" -> "Claude"
    else -> null
}

private fun name(r: OutputContent.Review) = when (r.reviewer) {
    "neon" -> "Neon"
    "claude" -> "Claude"
    else -> r.reviewer
}

private fun open(f: ReviewFinding) = f.status != "fixed" && f.status != "withdrawn"

/** The card's headline: who, which round, and where it stands. */
fun reviewLine(r: OutputContent.Review): String {
    val who = name(r) + (r.model?.let { " ($it)" } ?: "")
    val round = "round ${r.round}/${r.rounds}"
    val left = r.findings.count(::open)
    val state = when (r.status) {
        "reviewing" -> "reviewing…"
        "author" -> "$left finding${if (left == 1) "" else "s"}, sent to the agent"
        "pass" -> "pass"
        "cap" -> "$left still open at the round cap"
        "stopped" -> "stopped"
        "failed" -> "failed"
        else -> r.status
    }
    return "● review by $who, $round: $state"
}

/** The card's body as markdown: the summary, each finding, and how it ended. */
fun reviewMarkdown(r: OutputContent.Review): String = buildList {
    r.summary?.takeIf { it.isNotBlank() }?.let { add(it) }
    if (r.findings.isNotEmpty()) add(r.findings.joinToString("\n") { f ->
        val at = f.file?.let { " `$it${f.line?.let { l -> ":$l" } ?: ""}`" } ?: ""
        val mark = when (f.status) { "fixed" -> " (fixed)"; "withdrawn" -> " (withdrawn)"; else -> "" }
        val text = "${f.id}. **${f.severity}**$at: ${f.issue}$mark" + (f.fix?.let { "\n   Fix: $it" } ?: "")
        if (open(f)) text else text.lineSequence().first()
    })
    r.detail?.takeIf { it.isNotBlank() && r.status != "reviewing" }?.let { add("_${it}_") }
    r.comment?.let { add("[PR comment]($it)") }
}.joinToString("\n\n")
