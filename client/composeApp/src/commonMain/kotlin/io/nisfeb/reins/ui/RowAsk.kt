package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.isGeneral
import io.nisfeb.reins.reins.isLive
import io.nisfeb.reins.reins.isWorking
import io.nisfeb.reins.ui.theme.Radii

/** A button that answers what a session asks: [reqId] is set when it answers a request, else [text] is sent as a message. */
data class AskReply(val label: String, val reqId: String? = null)

/**
 * What a session wants from you, small enough to settle from the list.
 * [allow]: the request is shown whole, so Allow and Deny are offered here;
 * otherwise only opening the session does.
 */
data class RowAsk(
    /** What kind of thing it is: "Run a command", "Asks you". */
    val label: String,
    val text: String? = null,
    /** Shown in a monospace box: a command, a tool's input. */
    val code: String? = null,
    val reqId: String? = null,
    val allow: Boolean = false,
    val replies: List<AskReply> = emptyList(),
    /** It waits for words: Reply opens the session with the cursor in its message box. */
    val canReply: Boolean = false,
    /** A finished result with a pull request to take the rest of the way. */
    val canShip: Boolean = false,
)

/** What [RowAsk] buttons do. */
class AskActions(
    val answer: (SessionSummary, reqId: String, allow: Boolean) -> Unit = { _, _, _ -> },
    val send: (SessionSummary, String) -> Unit = { _, _ -> },
    /** Open the session with the cursor in its message box. */
    val reply: (SessionSummary) -> Unit = {},
)

private const val ASK_CODE_LINES = 12
private const val ASK_CODE_CHARS = 800
private const val ASK_TEXT_LINES = 3
private val PULL_REQUEST = Regex("""\bpull request\b|\bPR\s?#?\d+|/pull/\d+""", RegexOption.IGNORE_CASE)

/** Whether [text]'s last words speak of a pull request. */
fun mentionsPullRequest(text: String): Boolean = PULL_REQUEST.containsMatchIn(text)

/** What [s] wants, from what this client knows of it ([state]), or null when nothing. */
fun rowAsk(s: SessionSummary, state: SessionUiState?, unread: Boolean, canShip: Boolean): RowAsk? {
    if (!s.isLive()) return null
    state?.pendingPermission?.let { p ->
        if (p.tool == "AskUserQuestion") return questionAsk(p.reqId, p.input)
        val t = toolPrompt(p.tool, p.input, s.cwd)
        val code = t.code ?: t.lines.joinToString("\n").ifBlank { null }
        // never a yes to something not seen whole
        val whole = t.diff == null && t.preview == null && listOfNotNull(t.title, t.note, code).none { txt -> txt.lines().any { it.endsWith("…") } } &&
            listOfNotNull(t.title, t.note, code).all { it.length <= ASK_CODE_CHARS && it.lines().size <= ASK_CODE_LINES }
        return RowAsk(t.title, t.note, if (whole) code else code?.lines()?.take(ASK_TEXT_LINES)?.joinToString("\n")?.take(ASK_CODE_CHARS)?.plus("…"),
            reqId = p.reqId, allow = whole)
    }
    val said = state?.recent()?.let(::pendingQuestion)
    val attention = s.needsAttention?.trim()?.takeIf { it.isNotEmpty() }
    if (attention != null) {
        val asks = said != null && '?' in said
        val lines = said?.let(::plainLines).orEmpty()
        // the question itself, else the last words
        val text = lines.lastOrNull { it.endsWith("?") }.takeIf { asks } ?: lines.takeLast(ASK_TEXT_LINES).joinToString("\n").ifBlank { null }
        return RowAsk(if (asks) "Asks you" else attention.replaceFirstChar { it.uppercase() }, text,
            replies = said?.let(::quickReplies).orEmpty().map { AskReply(it) }, canReply = true)
    }
    if (unread && !s.isWorking() && canShip && !s.isGeneral() && said != null && mentionsPullRequest(said))
        return RowAsk("", canShip = true)
    return null
}

private fun questionAsk(reqId: String, input: String): RowAsk {
    val qs = parseQuestions(input).orEmpty()
    val q = qs.singleOrNull()?.takeIf { !it.multiSelect && canAnswer(reqId) }
    val replies = q?.options.orEmpty().map { o -> AskReply(o.label, answersReqId(reqId, mapOf(q!!.question to o.label))) }
    return RowAsk("Asks you", qs.joinToString("\n") { it.question }.ifBlank { null }, reqId = reqId,
        // one answer too big to send: all of them are given in the session
        replies = replies.takeIf { rs -> rs.all { it.reqId != null } }.orEmpty())
}

/** [ask]'s words and buttons. [open] adds an Open button where a press on the row does not open it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskBlock(s: SessionSummary, ask: RowAsk, actions: AskActions, modifier: Modifier = Modifier, open: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    var ship by remember(s.sid) { mutableStateOf(false) }
    // a reply goes once: this ask stands until the ship has it
    var replied by remember(s.sid, ask) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (ask.label.isNotEmpty()) Text(ask.label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        // what Allow says yes to is never cut short
        ask.text?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface, maxLines = if (ask.allow) Int.MAX_VALUE else 8, overflow = TextOverflow.Ellipsis) }
        ask.code?.takeIf { it.isNotBlank() }?.let { MonoBox(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (ask.allow && ask.reqId != null) {
                Button({ actions.answer(s, ask.reqId, true) }, askSize, contentPadding = askPadding) { Text("Allow") }
                AskButton("Deny") { actions.answer(s, ask.reqId, false) }
            }
            ask.replies.forEach { r ->
                AskButton(r.label, enabled = !replied) { replied = true; if (r.reqId != null) actions.answer(s, r.reqId, true) else actions.send(s, r.label) }
            }
            if (ask.canShip) OutlinedButton({ ship = true }, askSize, shape = Radii.md, contentPadding = askPadding) {
                Icon(SendGlyph, null, Modifier.padding(end = 6.dp).size(14.dp), tint = colors.onSurface)
                Text("Ship it", color = colors.onSurface)
            }
            if (ask.canReply) TextButton({ actions.reply(s) }, askSize, contentPadding = askPadding) { Text("Reply") }
            if (open != null && !ask.allow && !ask.canReply) TextButton(open, askSize, contentPadding = askPadding) { Text("Open") }
        }
    }
    if (ship) ShipDialog(onShip = { actions.send(s, it) }, onDismiss = { ship = false })
}

private val askPadding = PaddingValues(horizontal = 12.dp)
private val askSize: Modifier get() = Modifier.heightIn(min = if (isDesktopWorkspace) 30.dp else 44.dp)

@Composable
private fun AskButton(label: String, enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton(onClick, askSize, enabled = enabled, shape = Radii.md, contentPadding = askPadding) {
        Text(label, color = if (enabled) MaterialTheme.colorScheme.onSurface else LocalContentColor.current, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 260.dp))
    }

/** A command or a tool's input, as it is, in an outlined monospace box. */
@Composable
fun MonoBox(text: String, modifier: Modifier = Modifier) = Text(
    text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
    modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, Radii.sm)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, Radii.sm).padding(horizontal = 9.dp, vertical = 7.dp),
)
