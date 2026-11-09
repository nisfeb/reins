package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent

/** Whether the app is in the foreground: replies are read aloud only then. */
val LocalForeground = androidx.compose.runtime.compositionLocalOf { true }

/** When the agent's replies are read aloud as they arrive. */
enum class ReadBackMode(val label: String) {
    Off("Off"),
    /** For the replies to a message that was dictated. */
    Dictated("When I dictated the message"),
    Always("Always"),
}

/**
 * Whether replies are read right now: the session's quick toggle
 * ([override], null until it is used) wins over the setting, and
 * [ReadBackMode.Dictated] reads only while the latest message sent from
 * here was dictated.
 */
fun readBackOn(mode: ReadBackMode, override: Boolean?, dictatedTurn: Boolean): Boolean =
    override ?: when (mode) {
        ReadBackMode.Off -> false
        ReadBackMode.Dictated -> dictatedTurn
        ReadBackMode.Always -> true
    }

/** History younger than this may be read when a session opens before its log has loaded. */
const val READ_BACK_SLACK_MS = 60_000L

/**
 * The high-water mark for read-back turned on now: nothing at or below
 * it is ever read. It is the newest seq in [log], or the newest the ship
 * is known to hold ([shipEvents], its count for the session) when the
 * log has not loaded that far, so history that arrives late stays unread.
 */
fun readBackStart(log: List<Pair<Long, SessionEvent>>, shipEvents: Long?): Long =
    maxOf(lastSeq(log), (shipEvents ?: 0L) - 1)

/**
 * What read-back says next from [log]: each assistant message above
 * [mark] as its seq and the words to say, oldest first. Only prose is
 * read: tool calls, results, diffs, subagent lines, shell output and
 * notes are not assistant text, and [speechText] leaves code blocks out
 * (a message that is all code says nothing and is skipped). The log
 * holds whole messages, so each is read from its start.
 *
 * A message stamped ([stamps], by seq) from well before read-back came
 * on ([since], ms) is history whatever its seq: this covers a session
 * opened before the ship's count was known.
 */
fun readBackItems(
    log: List<Pair<Long, SessionEvent>>,
    mark: Long,
    stamps: Map<Long, Long> = emptyMap(),
    since: Long = 0L,
): List<Pair<Long, String>> = log.asSequence()
    .filter { (seq, _) -> seq > mark && (stamps[seq] ?: Long.MAX_VALUE) >= since - READ_BACK_SLACK_MS }
    .mapNotNull { (seq, e) ->
        val text = ((e as? SessionEvent.Output)?.content as? OutputContent.Text)?.text ?: return@mapNotNull null
        speechText(text).takeIf { it.isNotBlank() }?.let { seq to it }
    }
    .sortedBy { it.first }
    .distinctBy { it.first }
    .toList()

/**
 * The high-water mark once [log] has been looked at from [mark]: its
 * newest seq, read or skipped, and never lower than [mark]. Used after
 * queueing [readBackItems], and to pass over what arrives while
 * read-back is stopped (the user is typing, dictating or away).
 */
fun readBackMark(log: List<Pair<Long, SessionEvent>>, mark: Long): Long = maxOf(mark, lastSeq(log))
