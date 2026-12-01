package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.isWorking
import io.nisfeb.reins.reins.isTurnEnd
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Hands-free: a conversation by voice, for a headset such as Ray-Ban Meta
 * glasses. A dictated message is sent when the speaker stops, its reply
 * is read aloud, and when the turn is over and the reading done the
 * microphone opens again. Silence ends the loop; a tap on the headset
 * (its play/pause) or the microphone button starts it again.
 *
 * Opening a session briefs it: its name, its state, what it needs and
 * the gist of its last reply. A permission request is read out in full
 * and answered by saying allow or deny; anything less clear is asked
 * once more, then left to the screen. On the session list a tap reads
 * the live sessions, those that need the user first, and a number or a
 * name opens one; "sessions" said in a session goes back to the list.
 */

/** Pause after the reading ends before the microphone opens, so it does not hear the tail. */
const val HANDS_FREE_LISTEN_DELAY_MS = 400L

/**
 * The seq of the turn end that ended the agent's latest turn, or null
 * while a turn is in flight or none has ended since the last message.
 */
fun lastTurnEnd(log: List<Pair<Long, SessionEvent>>): Long? {
    for ((seq, e) in log.asReversed()) {
        if (isTurnEnd(e)) return seq
        if (((e as? SessionEvent.Output)?.content as? OutputContent.Turn)?.working == false) return seq
        if ((e as? SessionEvent.Output)?.content is OutputContent.User) return null
    }
    return null
}

/**
 * The turn end hands-free should answer by listening, or null for none
 * now. It answers only a turn that ended after a dictated message, once
 * nothing is waiting to be sent, nothing is asked of the user, nothing is
 * being read and no dictation is under way, and never the same turn end
 * twice ([answered]): silence after the microphone opens ends the loop.
 */
fun handsFreeListenFor(
    on: Boolean,
    log: List<Pair<Long, SessionEvent>>,
    dictatedTurn: Boolean,
    waiting: Boolean,
    asking: Boolean,
    speaking: Boolean,
    dictating: Boolean,
    answered: Long?,
): Long? {
    if (!on || !dictatedTurn || waiting || asking || speaking || dictating) return null
    val end = lastTurnEnd(log) ?: return null
    return end.takeIf { it != answered }
}

/** The longest piece of a reply a briefing reads. */
const val BRIEF_GIST_CHARS = 280

/** How many sessions the list's briefing names. */
const val BRIEF_MAX_SESSIONS = 6

private fun words(s: String): List<String> =
    s.lowercase().replace(Regex("[^a-z0-9' ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }

/** A name as it is best said: the title's "·" is a pause, not a word. */
fun spokenName(name: String): String = name.replace(" · ", ", ").replace("·", ",").trim()

/** The first sentences of [text], up to about [max] characters. */
fun gist(text: String, max: Int = BRIEF_GIST_CHARS): String {
    val t = text.trim()
    if (t.length <= max) return t
    val cut = t.substring(0, max)
    val end = cut.lastIndexOfAny(charArrayOf('.', '!', '?'))
    return if (end >= max / 3) cut.substring(0, end + 1) else cut.substringBeforeLast(' ') + "…"
}

/**
 * What a session's briefing says: its name, whether it waits on the user
 * or works or is done, a raised hand's reason, and the gist of its last
 * reply. A permission request's details are said after, by the question.
 */
fun sessionBriefing(title: String, state: SessionUiState, summary: SessionSummary?): String {
    val parts = mutableListOf(spokenName(title).trimEnd('.') + ".")
    parts += when {
        state.pendingPermission != null -> "Waiting on you."
        state.status == "done" || summary?.status == "done" -> "Finished."
        state.status == "failed" || summary?.status == "failed" -> "Failed."
        state.status == "killed" || summary?.status == "killed" -> "Stopped."
        inFlightTurn(state.log) != null -> "Working."
        else -> "Waiting for your next message."
    }
    summary?.needsAttention?.takeIf { it.isNotBlank() }?.let { parts += "Needs you: ${it.trimEnd('.')}." }
    val last = state.log.lastOrNull { ((it.second as? SessionEvent.Output)?.content is OutputContent.Text) }
        ?.let { ((it.second as SessionEvent.Output).content as OutputContent.Text).text }
        ?.let { speechText(it) }?.takeIf { it.isNotBlank() }
    if (last != null) parts += "Last said: ${gist(last)}"
    return parts.joinToString(" ")
}

/** A permission request read out in full, ending with what to say. [again] after one not understood. */
fun permissionQuestion(prompt: ToolPrompt, again: Boolean = false): String {
    val what = listOfNotNull(prompt.code, prompt.lines.firstOrNull(), prompt.note)
        .firstOrNull { it.isNotBlank() }?.let { gist(it.replace('\n', ' '), 200) }
    val ask = if (what != null) "${prompt.title} wants permission: $what." else "${prompt.title} wants permission."
    return if (again) "I didn't catch that. $ask Say allow or deny." else "$ask Say allow or deny."
}

private val YES = setOf("allow", "allowed", "yes", "yeah", "yep", "approve", "approved", "accept", "okay", "ok", "sure")
private val NO = setOf("deny", "denied", "no", "nope", "reject", "decline", "don't", "dont", "cancel", "stop")

/**
 * Words heard as an answer to a permission request: true to allow, false
 * to deny, null when neither or both were said ("don't allow"), so a
 * mishearing is asked again rather than taken as yes.
 */
fun permissionAnswer(heard: String): Boolean? {
    val w = words(heard)
    val yes = w.any { it in YES }
    val no = w.any { it in NO }
    return when {
        yes && !no -> true
        no && !yes -> false
        else -> null
    }
}

private val SESSIONS_COMMANDS = setOf(
    "sessions", "list sessions", "show sessions", "session list", "switch session", "switch sessions",
    "other sessions", "back to sessions", "go to sessions",
)

/** A whole dictation that asks for the session list rather than being a message. */
fun isSessionsCommand(heard: String): Boolean = words(heard).joinToString(" ") in SESSIONS_COMMANDS

private val NUMBERS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
private val ORDINALS = listOf("", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth")
private val NOISE = setOf("the", "a", "an", "session", "number", "open", "go", "to", "please", "one's", "that")

/**
 * Which of [names] was picked by [heard]: a number as said in the
 * briefing (1 is the first), or else the name sharing the most words
 * with it, when exactly one does. Null for no clear pick.
 */
fun pickSession(heard: String, names: List<String>): Int? {
    val w = words(heard)
    for (t in w) {
        val n = t.toIntOrNull() ?: NUMBERS.indexOf(t).takeIf { it >= 0 } ?: ORDINALS.indexOf(t).takeIf { it > 0 }
        if (n != null) return (n - 1).takeIf { it in names.indices }
    }
    val said = w.filter { it !in NOISE }.toSet()
    if (said.isEmpty()) return null
    // a name's words heard, each as near as it was said: "littuce" is lattice
    val scores = names.map { n -> words(n).toSet().sumOf { nw -> said.maxOf { likeness(nw, it) } } }
    val best = scores.maxOrNull() ?: return null
    if (best == 0.0 || scores.count { it == best } > 1) return null
    return scores.indexOf(best)
}

/** How alike two words are, 1 for the same, 0 for too far apart to be a mishearing. */
private fun likeness(a: String, b: String): Double {
    if (a == b) return 1.0
    if (a.length < 4 || b.length < 4) return 0.0
    val d = editDistance(a, b)
    val r = 1.0 - d.toDouble() / maxOf(a.length, b.length)
    return if (r >= 0.6) r else 0.0
}

private fun editDistance(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val cur = IntArray(b.length + 1)
        cur[0] = i
        for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        prev = cur
    }
    return prev[b.length]
}

/** A session as the list's briefing names it. */
data class SpokenSession(val summary: SessionSummary, val needsYou: Boolean, val working: Boolean)

/** The live sessions to name, those that need the user first, then those working, at most [max]. */
fun spokenSessions(live: List<SessionSummary>, waiting: (SessionSummary) -> Boolean, max: Int = BRIEF_MAX_SESSIONS): List<SpokenSession> =
    live.map { s -> SpokenSession(s, waiting(s) || !s.needsAttention.isNullOrBlank(), s.isWorking()) }
        .sortedBy { if (it.needsYou) 0 else if (it.working) 1 else 2 }
        .take(max)

/** What the list's briefing says: how many, then each by number with its state, then what to say. */
fun sessionsBriefing(list: List<SpokenSession>, total: Int = list.size): String {
    if (list.isEmpty()) return "No live sessions."
    val head = if (total == 1) "One live session." else "$total live sessions."
    val more = if (total > list.size) " The ${list.size} most pressing:" else ""
    val each = list.mapIndexed { i, s ->
        val state = when {
            s.needsYou -> "needs you"
            s.working -> "working"
            else -> "idle"
        }
        "${i + 1}, ${spokenName(s.summary.displayTitle())}, $state."
    }
    return "$head$more ${each.joinToString(" ")} Say a number or a name."
}

/** Say [text], replacing anything being read, and return once it has been said. */
suspend fun Speech.sayAndWait(text: String) {
    speak(text)
    withTimeoutOrNull(120_000) { speaking.first { !it } }
}

/** The longest a one-off dictation (a pick, an allow or deny) may run before it is given up. */
const val HEAR_ONCE_MAX_MS = 20_000L

/**
 * One dictation's words, not into a draft: null when nothing was heard,
 * it failed, or another dictation was already under way.
 */
suspend fun Dictation.hearOnce(): String? {
    if (state.value.active) return null
    var got: String? = null
    start(onPartial = {}, onFinal = { got = it })
    if (withTimeoutOrNull(5_000) { state.first { it.active } } == null) return null
    if (withTimeoutOrNull(HEAR_ONCE_MAX_MS) { state.first { !it.active } } == null) { cancel(); return null }
    return got
}

/**
 * The headset's play/pause button (a tap on the glasses' temple), while
 * [on]: each press is one item. Null where the platform has no media
 * buttons.
 */
@Composable
expect fun rememberHeadsetTaps(on: Boolean): Flow<Unit>?

/** Keep the screen awake while [on]: the app reads aloud only in the foreground. */
@Composable
expect fun KeepScreenOn(on: Boolean)

/**
 * The last buttons the platform reported (key events and media-session
 * buttons, with the device they came from), shown under Settings > Voice
 * so a headset's buttons can be seen without a debugger.
 */
object HeadsetLog {
    val events = kotlinx.coroutines.flow.MutableStateFlow<List<String>>(emptyList())
    private val start = kotlin.time.TimeSource.Monotonic.markNow()
    fun add(what: String) {
        val t = start.elapsedNow().inWholeMilliseconds / 100 / 10.0
        events.value = (listOf("$t $what") + events.value).take(30)
    }
}
