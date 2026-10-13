package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent

/** The harness marks an always-allowable request's reqId with this suffix (see harness driver.ts). */
private const val ALWAYS_OFFER = "+always"
/** Answering allow with the reqId plus this suffix allows the tool for good. */
private const val ALWAYS_ANSWER = ":always"

fun canAllowAlways(reqId: String): Boolean = ALWAYS_OFFER.removePrefix("+") in reqOffers(reqId)

fun alwaysAnswer(reqId: String): String = reqId + ALWAYS_ANSWER

private const val MAX_OPTIONS = 9

private val YES_NO = Regex("""[(\[]\s*(y(?:es)?)\s*/\s*(n(?:o)?)\s*[)\]]\s*\??\s*$""", RegexOption.IGNORE_CASE)
private val CHOICE_WORDS = Regex("""\b(which|or|options?|choose|pick|prefer)\b""", RegexOption.IGNORE_CASE)
private val NUMBERED = Regex("""^\s*(\d+)[.)]\s+(.+)$""")

/**
 * The explicit options a question offers, as the text a reply would send:
 * a trailing "(y/n)" or "[yes/no]", or a numbered list (1, 2, ... in order,
 * at least two) that a question introduces, or that a question naming a
 * choice (which, or, option, choose, pick, prefer) follows. Anything else,
 * including a numbered list with no question, offers none.
 */
fun quickReplies(text: String): List<String> {
    val lines = text.trim().lines().map { it.trimEnd() }
    val last = lines.lastOrNull { it.isNotBlank() } ?: return emptyList()
    YES_NO.find(last)?.let { m -> return listOf(m.groupValues[1].lowercase(), m.groupValues[2].lowercase()) }

    var i = lines.lastIndex
    var asked = false
    if (!NUMBERED.matches(lines[i]) && lines[i].endsWith("?")) {
        // a question after the list offers it only if it names a choice:
        // "Which do you want?" does, "Want me to commit?" does not
        if (!CHOICE_WORDS.containsMatchIn(lines[i])) return emptyList()
        asked = true
        i--
        while (i >= 0 && lines[i].isBlank()) i--
    }
    val items = mutableListOf<MatchResult>()
    while (i >= 0) {
        val m = NUMBERED.find(lines[i]) ?: break
        items.add(0, m)
        i--
    }
    if (items.size < 2 || items.size > MAX_OPTIONS) return emptyList()
    if (items.withIndex().any { (k, m) -> m.groupValues[1] != (k + 1).toString() }) return emptyList()
    while (i >= 0 && lines[i].isBlank()) i--
    if (!asked && (i < 0 || !lines[i].endsWith("?"))) return emptyList()
    return items.map { it.groupValues[2].replace("**", "").trim() }
}

/**
 * The agent's last words, when nothing has happened since that a reply
 * would answer: no user turn, tool call or permission request after them.
 * Status, mode, model and usage blocks do not count.
 */
fun pendingQuestion(log: List<Pair<Long, SessionEvent>>): String? {
    for ((_, e) in log.asReversed()) {
        when (e) {
            is SessionEvent.PermissionRequest -> return null
            is SessionEvent.Output -> when (val c = e.content) {
                is OutputContent.Text -> return c.text
                is OutputContent.User, is OutputContent.Tool, is OutputContent.ToolUse,
                is OutputContent.ToolResult -> return null
                else -> {}
            }
            else -> {}
        }
    }
    return null
}
