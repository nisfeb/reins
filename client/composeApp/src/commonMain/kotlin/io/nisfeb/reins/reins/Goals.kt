package io.nisfeb.reins.reins

/**
 * A session's goal (harness goal mode, "/goal"), read from the notes the
 * harness writes into its log: where it stands now, or null when it has
 * none. The harness keeps the goal; the notes are its word on it.
 */
data class GoalView(val goal: String, val turn: Int, val turns: Int, val paused: Boolean)

private val SET = Regex("""^goal set, up to (\d+) turns: ([\s\S]*)$""")
private val TURN = Regex("""^goal, turn (\d+) of (\d+):""")
private val KEPT = Regex("""^goal kept across the restart, paused at turn (\d+) of (\d+)""")
private val PAUSED = Regex("""^goal paused\b""")
private val OVER = Regex("""^goal (done|stopped|dropped)\b""")

fun goalOf(log: List<Pair<Long, SessionEvent>>): GoalView? {
    var g: GoalView? = null
    var text = ""
    for ((_, e) in log) {
        val n = ((e as? SessionEvent.Output)?.content as? OutputContent.Note)?.text ?: continue
        val set = SET.find(n); val turn = TURN.find(n); val kept = KEPT.find(n)
        g = when {
            set != null -> { text = set.groupValues[2]; GoalView(text, 1, set.groupValues[1].toInt(), false) }
            turn != null -> GoalView(g?.goal ?: text, turn.groupValues[1].toInt(), turn.groupValues[2].toInt(), false)
            kept != null -> GoalView(g?.goal ?: text, kept.groupValues[1].toInt(), kept.groupValues[2].toInt(), true)
            PAUSED.containsMatchIn(n) -> g?.copy(paused = true)
            OVER.containsMatchIn(n) -> null
            else -> g
        }
    }
    return g
}

/** The turn that sets [goal] with a budget of [turns]. */
fun goalText(goal: String, turns: Int): String = "/goal turns=$turns ${goal.trim()}"

/** The chip in the session header: "goal 3/20", or "goal paused". */
fun goalChip(g: GoalView): String = if (g.paused) "goal paused" else "goal ${g.turn}/${g.turns}"
