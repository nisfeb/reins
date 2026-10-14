package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.isTurnEnd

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

/** Tool names whose blocks mean the agent changed files. */
private val EDIT_TOOLS = setOf("Edit", "Write", "MultiEdit")

/** Words in assistant text or a Bash command that suggest a test is relevant. */
private val TEST_WORDS = Regex("""\b(tests?|specs?|testing)\b""", RegexOption.IGNORE_CASE)

/** A turn-end detail that means the turn did not succeed. */
private fun isFailedTurn(e: SessionEvent): Boolean =
    (isTurnEnd(e) && (e as SessionEvent.Status).detail.let { it.startsWith("turn failed") || it.startsWith("turn ended") }) ||
        (e is SessionEvent.Status && (e.status == "failed" || e.status == "killed"))

/**
 * Contextual quick replies derived from the session's most recent turn, used
 * only when [quickReplies] finds no explicit options to offer. PURE and
 * Compose-free. The most recent turn is the tail of the log back to the turn
 * end before it; its tool blocks and assistant text drive the chips:
 *
 *  - "commit and push" when that turn edited files (Edit/Write/MultiEdit),
 *  - "run the tests" when its text or Bash commands mention tests, or the
 *    turn ended failed/killed,
 *  - "continue" always, as the last chip.
 *
 * The list is short (max 3), de-duplicated and stable: tests, then commit,
 * then continue.
 */
fun contextReplies(log: List<Pair<Long, SessionEvent>>): List<String> {
    var edited = false
    var tests = false
    var seenEnd = false
    for ((_, e) in log.asReversed()) {
        // the latest turn ends at the first turn end we meet going back; the
        // one before it (seenEnd already true) bounds the turn we read
        if (isFailedTurn(e)) tests = true
        if (isTurnEnd(e) || (e is SessionEvent.Status && e.status in setOf("done", "failed", "killed"))) {
            if (seenEnd) break
            seenEnd = true
            continue
        }
        val c = (e as? SessionEvent.Output)?.content ?: continue
        when (c) {
            is OutputContent.Tool -> {
                if (c.name in EDIT_TOOLS) edited = true
                if (c.name == "Bash") {
                    val cmd = toolInputField(c.input, "command")
                    if (cmd != null && TEST_WORDS.containsMatchIn(cmd)) tests = true
                }
            }
            is OutputContent.Text -> if (TEST_WORDS.containsMatchIn(c.text)) tests = true
            else -> {}
        }
    }
    return buildList {
        if (tests) add("run the tests")
        if (edited) add("commit and push")
        add("continue")
    }
}

/** A single string field of a tool block's input JSON, or null. */
private fun toolInputField(input: String, key: String): String? {
    val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(input) as? kotlinx.serialization.json.JsonObject }
        .getOrNull() ?: return null
    return (o[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
}

/**
 * Whether the session has ended at least one turn and so is idle enough to
 * offer contextual chips: a reply only makes sense once the agent has handed
 * the floor back. A log of plain output with no turn boundary (a backfill
 * still arriving, say) offers none.
 */
private fun hasEndedTurn(log: List<Pair<Long, SessionEvent>>): Boolean =
    inFlightTurn(log) == null && log.any { (_, e) ->
        isTurnEnd(e) || (e is SessionEvent.Status && e.status in setOf("done", "failed", "killed"))
    }

/**
 * The quick replies to offer for a session: the explicit options the agent's
 * last words name, or, when there are none and a turn has ended, the
 * contextual chips from the most recent turn ([contextReplies]). Explicit
 * options always win.
 */
fun sessionReplies(log: List<Pair<Long, SessionEvent>>): List<String> {
    val explicit = pendingQuestion(log)?.let(::quickReplies).orEmpty()
    if (explicit.isNotEmpty()) return explicit
    return if (hasEndedTurn(log)) contextReplies(log) else emptyList()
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
