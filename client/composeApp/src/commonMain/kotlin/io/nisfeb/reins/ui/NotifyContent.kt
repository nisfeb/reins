package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.Notice
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.noticeText
import kotlinx.coroutines.CancellationException

/** A notification's text clipped to this many characters. */
const val NOTIFY_LINE_MAX = 120

/** A permission request a notification can answer in place: where the answer goes, and as which [ship]. */
data class PermissionAsk(val sid: Sid, val reqId: String, val host: String, val ship: String)

/**
 * What a notification shows: its [title] and [body], the session's last
 * output line as [detail], and, for a permission request it can answer
 * with Allow and Deny, the [ask].
 */
data class NoticeContent(
    val sid: Sid?, val title: String, val body: String, val detail: String?, val ask: PermissionAsk?,
    /** A permission request (answerable here or not). */
    val permission: Boolean = false,
)

/**
 * The session's last line of output, as plain text: the last non-blank
 * line of its newest agent text with markdown dropped, clipped to
 * [NOTIFY_LINE_MAX] characters.
 */
fun lastOutputLine(log: List<Pair<Long, SessionEvent>>): String? {
    val md = log.lastOrNull { ((it.second as? SessionEvent.Output)?.content is OutputContent.Text) }
        ?.let { ((it.second as SessionEvent.Output).content as OutputContent.Text).text } ?: return null
    val line = plainLines(md).lastOrNull() ?: return null
    return if (line.length <= NOTIFY_LINE_MAX) line else line.take(NOTIFY_LINE_MAX - 1).trimEnd() + "…"
}

/** The last [n] plain lines of the newest text output, joined; null if none. The desktop pane's live preview. */
fun lastOutputLines(log: List<Pair<Long, SessionEvent>>, n: Int = 2): String? {
    val md = log.lastOrNull { ((it.second as? SessionEvent.Output)?.content is OutputContent.Text) }
        ?.let { ((it.second as SessionEvent.Output).content as OutputContent.Text).text } ?: return null
    return plainLines(md).takeLast(n).joinToString("\n").ifBlank { null }
}

/** Agent text as plain lines: markdown dropped, blank lines gone. */
fun plainLines(md: String): List<String> = md.lines().map { speechText(it) }.filter { it.isNotBlank() }

/** The lines of a task result a card shows. */
const val RESULT_LINES = 4

/**
 * A task result's text as its card shows it: plain lines without the
 * done token, the first [RESULT_LINES] of them, "…" when there are more.
 */
fun taskResultText(text: String): String {
    val lines = plainLines(text.replace(DONE_TOKEN, ""))
    val shown = lines.take(RESULT_LINES).joinToString("\n")
    return if (lines.size > RESULT_LINES) shown + "…" else shown
}

/** The token an agent writes when its task is complete (lib/reins +done-token). */
const val DONE_TOKEN = "%%reins-task-done%%"

/**
 * A notice as a notification. A permission request offers Allow and Deny
 * when its [host] is known, except an AskUserQuestion, which is answered
 * in the app.
 */
fun noticeContent(n: Notice, title: String, lastLine: String?, host: String?, ship: String): NoticeContent {
    val (t, body) = noticeText(n, title)
    val ask = (n as? Notice.Permission)
        ?.takeIf { it.tool != "AskUserQuestion" && it.reqId.isNotBlank() && host != null }
        ?.let { PermissionAsk(it.sid, it.reqId, host!!, ship) }
    return NoticeContent(n.sid, t, body, lastLine, ask, permission = n is Notice.Permission)
}

/** What a locked screen shows instead: no tool, no output. */
fun noticePublicText(n: NoticeContent): Pair<String, String> =
    "reins" to if (n.permission) "Permission requested" else "Session update"

/** The app answered or cleared this request itself, so the notification has nothing left to answer. */
class AlreadyAnswered : Exception("already answered")

/**
 * The permission requests that [after] no longer has open, by session:
 * answered or cleared in the app, so their notifications can go.
 */
fun settledPermissions(before: Map<Sid, String?>, after: Map<Sid, String?>): List<Pair<Sid, String>> =
    before.mapNotNull { (sid, req) -> req?.takeIf { after[sid] != it }?.let { sid to it } }

/**
 * The answer a notification action sends: the reqId as the harness
 * offered it, with a plain allow or deny. Never allow-always, never
 * answers: an id already carrying an answer (a ':' suffix) is refused.
 */
fun notificationAnswer(reqId: String, allow: Boolean): Pair<String, Boolean>? =
    if (':' in reqId) null else reqId to allow

/** Sends a permission answer: (session, reqId, host, allow); throws when it could not. */
typealias PermissionAnswerer = suspend (Sid, String, String, Boolean) -> Unit

/** What an answered notification says instead of its question. */
const val ANSWER_FAILED = "couldn't answer — open reins"

/**
 * Answer a permission request from its notification: through the running
 * app's channel when there is one ([live]), else a short-lived one made
 * from the saved login ([fresh], null without one). Returns what the
 * notification should say now.
 */
suspend fun answerFromNotification(
    sid: Sid, reqId: String, host: String, allow: Boolean,
    live: PermissionAnswerer?, fresh: suspend () -> PermissionAnswerer?,
): String {
    val (id, verdict) = notificationAnswer(reqId, allow) ?: return ANSWER_FAILED
    return try {
        val answer = live ?: fresh() ?: return ANSWER_FAILED
        answer(sid, id, host, verdict)
        if (verdict) "Allowed" else "Denied"
    } catch (c: CancellationException) {
        throw c
    } catch (_: AlreadyAnswered) {
        "Already answered"
    } catch (_: Exception) {
        ANSWER_FAILED
    }
}

/**
 * The running app's way to answer, set while a ship is logged in, so a
 * notification action answers over the live channel rather than a new one.
 */
object LiveAnswerer {
    /** The logged-in ship and its answerer; null when none is logged in. */
    @Volatile var current: Pair<String, PermissionAnswerer>? = null

    /** The live answerer if it answers as [ship]; another ship's notification needs its own login. */
    fun forShip(ship: String): PermissionAnswerer? = current?.takeIf { it.first == ship }?.second
}
