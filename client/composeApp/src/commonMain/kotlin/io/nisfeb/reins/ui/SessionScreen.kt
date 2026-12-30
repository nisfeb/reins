package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.clearAndSetSemantics
import io.nisfeb.reins.reins.goalChip
import io.nisfeb.reins.reins.goalOf

import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.BorderStroke
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.ui.theme.tint
import io.nisfeb.reins.ui.theme.toneColor
import io.nisfeb.reins.ui.theme.Radii
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.nisfeb.reins.reins.persists
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.isGeneral
import io.nisfeb.reins.reins.PERMISSION_MODES
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SentTurn
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.MODELS
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.reins.sessionUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.layout.ContentScale

// ---------------------------------------------------------------------------
// Pure helpers (unit-tested)
// ---------------------------------------------------------------------------

/**
 * A turn the user sent from this screen, shown dim until the host logs it.
 * [afterSeq] is the newest log seq when it was sent: only a turn logged
 * after it can clear the echo, so an earlier identical turn ("yes"), or
 * one the client's log trim has dropped, never does.
 */
data class Echo(val text: String, val afterSeq: Long, val images: List<PendingImage> = emptyList())

/** The user's turns as the host logged them, in log order. */
private fun userTurns(log: List<Pair<Long, SessionEvent>>): List<String> =
    log.mapNotNull { ((it.second as? SessionEvent.Output)?.content as? OutputContent.User)?.text }
        // a rewind's control turn is not something to recall and send again
        .filterNot { io.nisfeb.reins.reins.isRewindTurn(it) }

/** The newest seq in [log], or -1 for an empty one. */
fun lastSeq(log: List<Pair<Long, SessionEvent>>): Long = log.maxOfOrNull { it.first } ?: -1L

/**
 * The echoes whose logged turn has not arrived yet. Each echo, oldest
 * first, claims the first unclaimed logged turn with its text after its
 * [Echo.afterSeq]; a kept echo's [Echo.afterSeq] moves past the turns
 * an earlier identical echo claimed, so dropping the matched echoes
 * leaves the rest still waiting for turns of their own.
 */
fun pendingEchoes(log: List<Pair<Long, SessionEvent>>, echoes: List<Echo>): List<Echo> {
    val turns = log.mapNotNull { (seq, e) ->
        ((e as? SessionEvent.Output)?.content as? OutputContent.User)?.text?.let { seq to it }
    }
    val claimed = HashSet<Int>()
    val claimedTo = HashMap<String, Long>()
    return echoes.mapNotNull { e ->
        val after = maxOf(e.afterSeq, claimedTo[e.text] ?: Long.MIN_VALUE)
        val i = turns.indices.firstOrNull { it !in claimed && turns[it].second == e.text && turns[it].first > after }
        if (i == null) e.copy(afterSeq = after)
        else { claimed += i; claimedTo[e.text] = turns[i].first; null }
    }
}

/** What to do when the transcript grows. */
enum class GrowAction { Follow, ShowPill }

/** Follow new output only while the view is pinned to the bottom. */
fun onTranscriptGrow(following: Boolean): GrowAction =
    if (following) GrowAction.Follow else GrowAction.ShowPill

/** What can move the transcript's follow-the-bottom state. */
sealed interface FollowEvent {
    /** A scroll the user made (drag, wheel, fling) came to rest. */
    data class UserScrollSettled(val atEnd: Boolean) : FollowEvent
    /** The view's own scroll to the end came to rest, perhaps cut short. */
    data class AutoScrollSettled(val atEnd: Boolean) : FollowEvent
    /** The viewport changed size: keyboard, rotation, composer or strip. */
    data object ViewportResized : FollowEvent
}

/** Following after [e]: only the user's own scroll unpins, and coming back to the end pins again. */
fun followAfter(following: Boolean, e: FollowEvent): Boolean = when (e) {
    is FollowEvent.UserScrollSettled -> e.atEnd
    else -> following
}

/** Whether [e] should bring the last line back into view. */
fun scrollsToEnd(following: Boolean, e: FollowEvent): Boolean = following && e is FollowEvent.ViewportResized

/**
 * Whether the composer takes focus when a session screen opens: on a
 * session this client just started, and always on desktop. Re-entering a
 * session on a phone does not raise the keyboard.
 */
fun focusComposerOnOpen(fresh: Boolean, desktop: Boolean): Boolean = fresh || desktop

private const val TOOL_INPUT_MAX = 80

private const val HEADER_ARG_MAX = 80

/** The input fields that best name what a tool call touches, in order of preference. */
private val TOOL_ARG_KEYS = listOf("file_path", "notebook_path", "path", "command", "pattern", "url", "query", "description")

/** `● Name main-argument`: the tool and the one input field that says what it acts on. */
fun toolHeader(name: String, input: String): String {
    val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(input) as? kotlinx.serialization.json.JsonObject }.getOrNull()
    val arg = TOOL_ARG_KEYS.firstNotNullOfOrNull { k ->
        ((o?.get(k) as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content)?.takeIf { it.isNotBlank() }
    }?.replace('\n', ' ') ?: return "● $name"
    val short = if (arg.length > HEADER_ARG_MAX) arg.take(HEADER_ARG_MAX - 1) + "…" else arg
    return "● $name $short"
}

/** Each tool call's result in [log], by tool id, so the call's line can fold it in. */
fun toolResults(log: List<Pair<Long, SessionEvent>>): Map<String, OutputContent.ToolResult> =
    log.mapNotNull { ((it.second as? SessionEvent.Output)?.content as? OutputContent.ToolResult) }.associateBy { it.id }

/** The tool ids called in [log]: their results are shown under the call, not as lines. */
private fun toolIds(log: List<Pair<Long, SessionEvent>>): Set<String> =
    log.mapNotNull { ((it.second as? SessionEvent.Output)?.content as? OutputContent.Tool)?.id }.toSet()

/**
 * The user-message line to pin at the top of the transcript, or null for
 * none. [userLines] are the indices of user-message lines, ascending.
 * [firstVisibleIndex] / [firstVisibleOffset] are the list's scroll
 * position (the offset is how far the first visible item is clipped above
 * the viewport top, >= 0).
 *
 * The rule: pin the most-recent (highest-index) user line whose header is
 * scrolled above the viewport top. A line is above the fold when its index
 * is below the first visible item, or it *is* the first visible item but
 * clipped (a positive offset, so its header is not on screen). Null when no
 * user line is above the fold: scrolled to the top, or the latest is still
 * in view inline at the bottom.
 */
fun pinnedUserLine(userLines: List<Int>, firstVisibleIndex: Int, firstVisibleOffset: Int): Int? =
    userLines.lastOrNull { it < firstVisibleIndex || (it == firstVisibleIndex && firstVisibleOffset > 0) }

// ---------------------------------------------------------------------------
// Terminal look
// ---------------------------------------------------------------------------

/** One transcript line: a logged event, a not-yet-logged echo, or the open permission prompt. */
private sealed interface Line {
    /** The list item's key: stable while the line stays, unique in the transcript. */
    val key: Any
    data class Event(val event: SessionEvent, val seq: Long, val thumbs: List<PendingImage> = emptyList(), override val key: Any) : Line
    /** Tool calls that followed one another, shown as one line. */
    data class Tools(val calls: List<Event>, override val key: Any) : Line
    data class Sending(val text: String, val images: List<PendingImage>, override val key: Any) : Line
    /** [seq] is null for a prompt not (yet) in the log. */
    data class Ask(val req: SessionEvent.PermissionRequest, val seq: Long?, override val key: Any) : Line
}

private val Line.Event.content get() = (event as? SessionEvent.Output)?.content

/** [lines] with each run of tool calls as one [Line.Tools], keyed by its first so it stays put as the run grows. */
private fun foldTools(lines: List<Line>): List<Line> = buildList {
    val run = mutableListOf<Line.Event>()
    fun flush() { if (run.isNotEmpty()) { add(Line.Tools(run.toList(), "tools:${run.first().key}")); run.clear() } }
    lines.forEach { l ->
        if (l is Line.Event && (l.content is OutputContent.Tool || l.content is OutputContent.ToolUse)) run += l
        else { flush(); add(l) }
    }
    flush()
}

/**
 * The session view, styled as a terminal after Claude Code's own UI: a
 * monospace transcript of `›` user lines, agent markdown, dim `⏺` tool and
 * `·` status lines, an inline `?` permission prompt, and a `›` prompt line
 * pinned at the bottom. Desktop: Enter sends, Shift+Enter breaks the line,
 * Up/Down recall this session's inputs, and Alt+A/Alt+D answer a
 * permission prompt.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SessionScreen(
    title: String,
    state: SessionUiState,
    onSend: (String) -> Unit,
    onAnswerPermission: (reqId: String, allow: Boolean) -> Unit,
    onEnd: () -> Unit,
    onBack: () -> Unit,
    /**
     * The header's Back. Off in a desktop workspace pane ([LocalPaneBar]),
     * which closes with its ✕ at the other end: there Back sat right against
     * the divider, so a slightly-off grab at a resize closed the pane.
     */
    showBack: Boolean = true,
    /** This session, for hands-free to know where the user is. */
    sid: io.nisfeb.reins.reins.Sid? = null,
    /** Hands-free talks in this session: the phone's open one, or the desktop's focused pane. Null: when it has Back. */
    voiceHere: Boolean? = null,
    /** Stop the current turn and its subagents (keeps the session); null hides the control. */
    onStop: (() -> Unit)? = null,
    /** Stop one running background task or subagent by id; null hides the per-task control. */
    onStopTask: ((String) -> Unit)? = null,
    /**
     * Sends a rewind's control turn (see [io.nisfeb.reins.reins.rewindText]) at once and unseen;
     * null hides "Rewind files" (a finished session, or an agent with no checkpoints).
     */
    onRewind: ((String) -> Unit)? = null,
    /** Carry this session on in a fresh one (its summary goes along); null hides it. */
    onRollover: (() -> Unit)? = null,
    /** Opens the schedule form filled in from this session; null hides the action. */
    onSchedule: (() -> Unit)? = null,
    /** The session is long enough that a fresh one is worth suggesting. */
    longSession: Boolean = false,
    onResume: (() -> Unit)? = null,
    /** A finished session's Restart ("Restart" resumes Claude's conversation, "Start again" starts afresh). */
    restartLabel: String? = null,
    onRestart: (() -> Unit)? = null,
    onSetMode: (String) -> Unit = {},
    /** Sends a turn with its images; defaults to [onSend] for text-only callers. */
    onSendWithImages: (String, List<PendingImage>) -> Unit = { t, _ -> onSend(t) },
    /** Turns sent from here with images, for the logged lines' thumbnails. */
    sentTurns: List<SentTurn> = emptyList(),
    /** Images handed in from outside (the Android Share sheet) to attach to the composer. */
    incomingImages: List<PendingImage> = emptyList(),
    onIncomingConsumed: () -> Unit = {},
    /** Shown above the composer, e.g. a new-project run's next step. */
    footer: @Composable () -> Unit = {},
    /** /clear: a new session in the same project, machine and account; null hides it. */
    onClear: (() -> Unit)? = null,
    /** The session's working directory: paths inside it show relative. */
    cwd: String = "",
    /** Under the title: where it runs, "inkwell on zod, main account, Claude Code". */
    subtitle: String = "",
    /** The machine it runs on, for a request's words; blank leaves it out. */
    machine: String = "",
    /** The transcript and composer's text size, 0.8–1.8. */
    textScale: Float = 1f,
    /** Step the text size: +1, -1, or 0 to reset (Ctrl+= / Ctrl+- / Ctrl+0, or the volume keys). */
    onTextScale: (Int) -> Unit = {},
    /** Focus the composer when the screen opens, raising the soft keyboard on Android. */
    focusComposer: Boolean = false,
    /** A changing value (Ctrl+L) that pulls focus to the composer; null never does. */
    refocusComposer: Int? = null,
    /** This session's turns sent from here and whether each was delivered. */
    turnSends: List<io.nisfeb.reins.reins.TurnSend> = emptyList(),
    /** Send a turn that was not delivered again; its text stays put meanwhile. */
    onRetry: (io.nisfeb.reins.reins.TurnSend) -> Unit = {},
    /** Send an unconfirmed start again; null hides the button. */
    onRetryStart: (() -> Unit)? = null,
    /** Shown before the title: the connection pip. */
    statusPip: @Composable () -> Unit = {},
    /** A line-mode shell session: a red SHELL badge by the title. */
    shell: Boolean = false,
    /** Hand the session off to another machine or account, from its details sheet; null hides it. */
    onHandoff: (() -> Unit)? = null,
    /** Move the session to another machine with its work; when set, the details sheet offers it instead of the handoff. */
    onMove: (() -> Unit)? = null,
    /** Rename the session from its details sheet: a new title (blank reverts); null hides it. */
    onRename: ((String) -> Unit)? = null,
    /** The other Claude accounts on this session's machine, to switch to; empty hides the control. */
    switchAccounts: List<String> = emptyList(),
    /** Restart the session under the chosen account (all else from its summary); null hides the control. */
    onSwitchAccount: ((String) -> Unit)? = null,
    /** Set when the account is blocked (logged out or rate-limited): a short reason for the banner, else null. */
    accountBlocked: String? = null,
    /**
     * Log the session's account in on its machine with a pasted setup-token;
     * set only while it is logged out (the CLI's own /login can't run headless).
     * [loginAccount] names it in the dialog.
     */
    onLogin: ((token: String) -> Unit)? = null,
    loginAccount: String = "",
    /** The banner's error was dismissed: clear it where it is kept, so it stays gone. */
    onDismissError: () -> Unit = {},
    /** The queue notice was dismissed or acted on: clear it where it is kept. */
    onDismissNotice: () -> Unit = {},
    /** Switch the model without a turn (protocol 13); null falls back to sending "/model x". */
    onSetModel: ((String) -> Unit)? = null,
    /** How an account on this session's machine is shown ([accountLabel]): its login, not its id. */
    accountName: (String) -> String = { it.ifBlank { "default" } },
    /** The session's machine's spend against its daily cost cap, e.g. "$1.23 of $5.00 today"; null without one. */
    capsLine: String? = null,
    /** The session's details, shown when its title is tapped; null makes the title inert. */
    details: List<DetailRow>? = null,
    /** Opens the session's Changes panel (its commits and diffs); null hides the action. */
    onOpenChanges: (() -> Unit)? = null,
    /** The harness takes "/ship": the work out to its release on one approval. */
    canShip: Boolean = false,
    /** The session's summary, for the "Export report" action (P3); null hides that action. */
    summary: io.nisfeb.reins.reins.SessionSummary? = null,
    /** When this client saw a logged event (by seq) arrive live, ms; for the working row. */
    knownAt: (Long) -> Long? = { null },
    /** When the session was last active on the ship, ms; null when unknown. */
    activeAt: Long? = null,
    /** Milliseconds now, for the working counters; a test's virtual clock. */
    clock: () -> Long = { System.currentTimeMillis() },
    /** Where Share and Save send the session or a message: the platform's by default. */
    shareOut: ShareOut = rememberShareOut(),
    /** This session's messages queued on our ship, oldest first, shown above the composer. */
    queued: List<io.nisfeb.reins.reins.QueuedMsg> = emptyList(),
    onEditQueued: (id: String, text: String) -> Unit = { _, _ -> },
    onDeleteQueued: (id: String) -> Unit = {},
    /** Move a queued message to place `to` among the others. */
    onMoveQueued: (id: String, to: Int) -> Unit = { _, _ -> },
    onSendQueuedNow: (id: String) -> Unit = {},
    /** Change a send waiting for a connection (by its [io.nisfeb.reins.reins.TurnSend.id]); nothing goes to the ship. */
    onEditOffline: (id: Long, text: String) -> Unit = { _, _ -> },
    /** Take back a send waiting for a connection. */
    onDeleteOffline: (id: Long) -> Unit = {},
    /** A long press on Send: into the running turn ("send now"); null makes it a plain send. */
    onSendNow: ((String, List<PendingImage>) -> Unit)? = null,
    /** Identifies whose draft the composer holds; a change re-seeds the field. */
    draftKey: Any? = Unit,
    /** The kept unsent composer text to start with (survives a composition drop). */
    initialDraft: String = "",
    /** Keep (or, with "", clear) the unsent composer text as it changes. */
    onDraftChange: (String) -> Unit = {},
    /** Whether this session is starred/bookmarked, and callback to toggle it; null hides the star button. */
    starred: Boolean = false,
    onToggleStar: (() -> Unit)? = null,
) {
    val echoes = remember { mutableStateListOf<Echo>() }
    // a send our ship queued shows in the queue, not as "sending"
    // the transcript's derived data is rebuilt when its inputs change, not
    // on every recomposition (a tick, a keystroke, a scroll)
    val echoList = echoes.toList()
    val waiting = remember(state.log, echoList) { pendingEchoes(state.log, echoList) }
    // an echo leaves once its turn is logged, so a later log trim cannot
    // bring it back as "sending"
    LaunchedEffect(waiting) {
        val now = echoes.toList()
        val kept = pendingEchoes(state.log, now)
        if (kept != now) { echoes.clear(); echoes.addAll(kept) }
    }
    val pending = remember(waiting, turnSends) {
        waiting
            .filter { !echoHidden(sendFor(it.text, turnSends)) }
    }
    val ask = state.pendingPermission
    // rows show the time alone today, the date too before: a day, so the
    // rows see a new value when the day turns, not on every tick
    val today = dayOf(clock())

    val thumbs = remember(state.log, sentTurns) { thumbsForLog(state.log, sentTurns) }
    val results = remember(state.log) { toolResults(state.log) }
    val called = remember(state.log) { toolIds(state.log) }
    val finishedAgents = remember(state.log) { finishedSubagents(state.log) }
    val shownReviews = remember(state.log) { shownReviewSeqs(state.log) }
    val flat: List<Line> = remember(state.log, pending, ask, thumbs, called, finishedAgents, shownReviews) { buildList {
        var asked = false
        // a seq logged twice still gets a key of its own
        val seen = HashMap<Long, Int>()
        state.log.forEach { (seq, logged) ->
            // a finished subagent as it ended, which its last block may not say
            val e = finishedAgents[seq]?.let { SessionEvent.Output(it) } ?: logged
            val c = (e as? SessionEvent.Output)?.content
            // results fold into their call; usage sums into the status line
            if ((c as? OutputContent.ToolResult)?.id in called || c is OutputContent.Usage || c is OutputContent.Commands ||
                c is OutputContent.Spend || c is OutputContent.Label || io.nisfeb.reins.reins.isSignalStatus(e)) return@forEach
            // the account a run went on with: the note before it says so
            if (c is OutputContent.Raw && c.json.startsWith("{\"account\":")) return@forEach
            // a subagent shows once, as its finished line; running ones sit in the strip
            if (c is OutputContent.Subagent && seq !in finishedAgents) return@forEach
            // a review shows each round once, at its latest block
            if (c is OutputContent.Review && seq !in shownReviews) return@forEach
            // a per-task stop is a control, not something the user said
            if (c is OutputContent.User && io.nisfeb.reins.reins.isStopTask(c.text)) return@forEach
            // nor a rewind's two turns, and what the harness answers them
            // with: the dialog shows those, and a checkpoint is its turn's menu
            if (c is OutputContent.User && io.nisfeb.reins.reins.isRewindTurn(c.text)) return@forEach
            if (c is OutputContent.Checkpoint || c is OutputContent.RewindPreview || c is OutputContent.Rewound) return@forEach
            val n = seen.merge(seq, 1, Int::plus)!!
            val key: Any = if (n == 1) seq else "$seq#$n"
            if (e is SessionEvent.PermissionRequest && e.reqId == ask?.reqId) {
                add(Line.Ask(e, seq, key)); asked = true
            } else add(Line.Event(e, seq, thumbs[seq].orEmpty(), key))
        }
        pending.forEachIndexed { i, it -> add(Line.Sending(it.text, it.images, "sending:$i")) }
        if (ask != null && !asked) add(Line.Ask(ask, null, "ask"))
    } }
    // runs of tool calls fold into one line; a search looks at each of them
    var searching by remember { mutableStateOf(false) }
    val lines = remember(flat, searching) { if (searching) flat else foldTools(flat) }
    // each user turn's checkpoint, and the rewind the user has open
    val checkpoints = remember(state.log) { io.nisfeb.reins.reins.checkpointsByTurn(state.log) }
    var rewindAsk by remember { mutableStateOf<io.nisfeb.reins.reins.RewindAsk?>(null) }
    // A clock for the in-flight turns' labels: it ticks once when the next
    // unacked send passes 3 s and its "sending…" turns to "reconnecting…".
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(turnSends, now) {
        val t = System.currentTimeMillis()
        val next = turnSends.filter { it.state == io.nisfeb.reins.reins.SendState.Pending }
            .map { it.startedAt + SEND_SLOW_MS - t }.filter { it > 0 }.minOrNull() ?: return@LaunchedEffect
        kotlinx.coroutines.delay(next)
        now = System.currentTimeMillis()
    }
    // Shell-like history: this session's logged turns, then any still in flight.
    val history = remember(state.log, pending) { userTurns(state.log) + pending.map { it.text } }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // The index and text of each user-message line, for the pinned top bar.
    val userLines = remember(lines) {
        lines.mapIndexedNotNull { i, line ->
            val text = when (line) {
                is Line.Sending -> line.text
                is Line.Event -> ((line.event as? SessionEvent.Output)?.content as? OutputContent.User)?.text
                else -> null
            }
            text?.let { i to it }
        }
    }
    // Which user line pins at the top, recomputed as the list scrolls: the
    // newest user message above the fold, or null (nothing above, or the
    // latest is in view inline). Derived so scrolling alone drives it.
    val pinned by remember(userLines) {
        derivedStateOf {
            pinnedUserLine(userLines.map { it.first },
                listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                ?.let { idx -> userLines.firstOrNull { it.first == idx } }
        }
    }
    // saveable so a pane reopened in the desktop workspace keeps its scroll
    // (the list state is saveable too); a user who scrolled up stays unpinned
    var following by rememberSaveable { mutableStateOf(true) }
    var pill by remember { mutableStateOf(false) }
    // A user scroll (drag, wheel, fling) passes through nested scrolling;
    // the view's own scrollToItem/scrollBy never does. Only a user scroll
    // that settles away from the bottom unpins the view.
    var userScrolled by remember { mutableStateOf(false) }
    // A settled scroll, applied once: the user's mark is spent on it.
    fun settle() {
        val atEnd = !listState.canScrollForward
        val e = if (userScrolled) FollowEvent.UserScrollSettled(atEnd) else FollowEvent.AutoScrollSettled(atEnd)
        userScrolled = false
        following = followAfter(following, e)
        if (following) pill = false
    }
    val userScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available != Offset.Zero) userScrolled = true
                return Offset.Zero
            }
            // every drag ends in a fling, even one that never moved the list.
            // With the scroll already at rest, settle it here: the collector
            // below may see the rest before or after this, so it cannot be
            // left to clear the mark (it would read a user scroll as the
            // view's own, and never unpin).
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!listState.isScrollInProgress && userScrolled) settle()
                return Velocity.Zero
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) settle()
        }
    }
    // While following, a resize (keyboard up or down, rotation, the composer
    // or agents strip growing) keeps the last line in view, and so does the
    // list taking in new items: a log that lands in chunks (a backfill on
    // opening) is followed once the list has laid them out, not before.
    val lineCount by rememberUpdatedState(lines.size)
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.viewportSize to listState.layoutInfo.totalItemsCount }.collect {
            if (!scrollsToEnd(following, FollowEvent.ViewportResized)) return@collect
            // the size is read inside a layout pass: scroll on the next frame
            androidx.compose.runtime.withFrameNanos { }
            listState.scrollToEnd(lineCount)
        }
    }
    LaunchedEffect(flat.size) {
        if (lines.isEmpty()) return@LaunchedEffect
        when (onTranscriptGrow(following)) {
            GrowAction.Follow -> listState.scrollToEnd(lines.size)
            GrowAction.ShowPill -> pill = true
        }
    }

    // Search inside the transcript: the hits of [query] over every line's
    // text (the whole backfilled log; a tool's result only once expanded),
    // the current one scrolled into view. Following pauses while it is open.
    var query by remember { mutableStateOf("") }
    var hitIndex by remember { mutableStateOf(-1) }
    val expandedTools = remember { mutableStateListOf<String>() }
    val expandedSet by remember { derivedStateOf { expandedTools.toSet() } }
    val hits = remember(searching, query, lines, results, expandedSet) {
        if (!searching || query.isBlank()) emptyList() else findHits(lines.map { line ->
            when (line) {
                is Line.Event -> searchText(line.event, results, expandedSet)
                is Line.Sending -> line.text
                else -> ""
            }
        }, query)
    }
    LaunchedEffect(query, searching) { hitIndex = if (hits.isEmpty()) -1 else 0 }
    LaunchedEffect(hits.size) { if (hitIndex !in hits.indices) hitIndex = if (hits.isEmpty()) -1 else 0 }
    LaunchedEffect(hitIndex, searching, hits.size) {
        val h = hits.getOrNull(hitIndex) ?: return@LaunchedEffect
        following = false
        listState.scrollToItem(h.line)
    }
    fun openSearch() {
        // the lines unfold: stay at the one on top, by the key its fold took from it
        val top = lines.getOrNull(listState.firstVisibleItemIndex)?.key?.toString()?.removePrefix("tools:")
        val offset = listState.firstVisibleItemScrollOffset
        searching = true; following = false; pill = false
        val at = flat.indexOfFirst { it.key.toString() == top }
        if (at >= 0) scope.launch { androidx.compose.runtime.withFrameNanos {}; if (query.isBlank()) listState.scrollToItem(at, offset) }
    }
    fun closeSearch() {
        searching = false; query = ""; hitIndex = -1
        following = true
        scope.launch { listState.scrollToEnd(lines.size) }
    }
    PlatformBackHandler(enabled = searching) { closeSearch() }
    rewindAsk?.let { ask ->
        RewindDialog(
            remember(state.log, ask) { io.nisfeb.reins.reins.rewindView(state.log, ask) }, cwd,
            onConfirm = {
                rewindAsk = ask.copy(confirmedAfter = lastSeq(state.log))
                onRewind?.invoke(io.nisfeb.reins.reins.rewindConfirmText(ask.id))
            },
            onDismiss = { rewindAsk = null },
        )
    }
    val hitStyle = androidx.compose.ui.text.SpanStyle(
        background = MaterialTheme.colorScheme.tertiaryContainer, color = MaterialTheme.colorScheme.onTertiaryContainer)
    val currentHitStyle = androidx.compose.ui.text.SpanStyle(
        background = MaterialTheme.colorScheme.inverseSurface, color = MaterialTheme.colorScheme.inverseOnSurface)

    // Replies read aloud as they arrive. [readMark] is the high-water mark:
    // nothing at or below it is read, so history never is, and a message is
    // read once however often this screen is rebuilt. Null while read-back is off.
    val speech = LocalSpeech.current?.takeIf { it.available }
    val voice = LocalVoiceSettings.current
    var readOverride by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Boolean?>(null) }
    var dictatedTurn by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var readMark by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Long?>(null) }
    var readSince by remember { mutableStateOf(0L) }
    // Hands-free (VoiceLoop.kt) briefs this session and talks in it, and
    // reads the replies itself: read-back here stays out of its way.
    val loop = LocalVoiceLoop.current?.takeIf { (voiceHere ?: showBack) && sid != null }
    // with hands-free on anywhere, it alone reads aloud, not every pane
    val anyLoop = LocalVoiceLoop.current
    val handsFree = anyLoop != null
    androidx.compose.runtime.DisposableEffect(loop, sid) {
        if (loop != null && sid != null) loop.enter(sid)
        onDispose { if (loop != null && sid != null) loop.leave(sid) }
    }
    val reading = speech != null && !handsFree && readBackOn(voice?.readBackNow ?: ReadBackMode.Off, readOverride, dictatedTurn)
    val readActive = reading && LocalForeground.current
    val latestLog by androidx.compose.runtime.rememberUpdatedState(state.log)
    LaunchedEffect(readActive) {
        if (readActive) {
            // from here on: whatever the log or the ship already holds is history
            readMark = maxOf(readMark ?: -1L, readBackStart(latestLog, summary?.events))
            readSince = clock()
        } else if (readMark != null) {
            readMark = null
            speech?.stop()
        }
    }
    LaunchedEffect(readActive, state.log, readMark) {
        val mark = readMark ?: return@LaunchedEffect
        if (!readActive || speech == null) return@LaunchedEffect
        readBackItems(state.log, mark, state.stamps, readSince).forEach { (_, words) -> speech.enqueue(words) }
        readMark = readBackMark(state.log, mark)
    }
    // the user dictates, types, sends or taps stop: quiet at once, and
    // what has arrived so far is passed over, not read later
    fun hush() {
        val mark = readMark ?: return
        if (speech?.speaking?.value == true) speech.stop()
        readMark = readBackMark(latestLog, mark)
    }
    // leaving the session ends its read-back
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (readMark != null) speech?.stop() } }

    // a dictated message's turn read, later turns (ones the agent starts
    // itself) are not: [heardEnd] is the turn end last answered
    var heardEnd by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Long?>(null) }
    val speakingNow = speech?.speaking?.collectAsState()?.value ?: false
    val turnEndNow = lastTurnEnd(state.log)
    LaunchedEffect(dictatedTurn, turnEndNow, speakingNow) {
        if (!dictatedTurn || turnEndNow == null || turnEndNow == heardEnd || speakingNow) return@LaunchedEffect
        kotlinx.coroutines.delay(500)   // the reply may only now be handed to the voice
        if (speech?.speaking?.value == true) return@LaunchedEffect
        heardEnd = turnEndNow
        dictatedTurn = false
    }

    // the user stopped the reading: quiet, and the microphone stays shut
    fun stopReading() {
        dictatedTurn = false
        heardEnd = lastTurnEnd(latestLog) ?: heardEnd
        if (loop != null) loop.quiet() else speech?.stop()
        hush()
    }

    fun send(text: String, images: List<PendingImage>, now: Boolean = false, dictated: Boolean = false) {
        val t = text.trim()
        if (t.isEmpty() && images.isEmpty()) return
        hush()
        dictatedTurn = dictated
        // typed while hands-free is on: it goes quiet, and this turn's reply is not read
        if (!dictated && sid != null) anyLoop?.typed(sid, sent = true)
        // the turn before this message is not one to answer
        heardEnd = lastTurnEnd(state.log) ?: heardEnd
        echoes.add(Echo(t, lastSeq(state.log), images))
        val sendNow = onSendNow
        if (now && sendNow != null) sendNow(t, images) else onSendWithImages(t, images)
        following = true
    }

    // a model picked from the top bar or the composer's /model: switched
    // quietly where both desks can, else sent as a "/model x" turn
    fun pickModel(m: String) { onSetModel?.invoke(m) ?: send("/model $m", emptyList()) }

    // Back puts the keyboard away and lets go of the composer first, so the
    // keyboard's inset animation never plays over the screen underneath.
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    fun leave() {
        keyboard?.hide()
        focusManager.clearFocus(force = true)
        onBack()
    }

    // a brief "text 120%" when the size changes
    var scaleToast by remember { mutableStateOf<String?>(null) }
    var shownScale by remember { mutableStateOf(textScale) }
    LaunchedEffect(textScale) {
        if (textScale == shownScale) return@LaunchedEffect
        shownScale = textScale
        scaleToast = TextScale.label(textScale)
        kotlinx.coroutines.delay(1500)
        scaleToast = null
    }

    var barWidth by remember { mutableStateOf(0) }
    val widthDp = with(androidx.compose.ui.platform.LocalDensity.current) { barWidth.toDp() }
    val narrow = barWidth > 0 && widthDp < NARROW_SCREEN
    val agents = remember(state.log, state.status) {
        if (state.status !in setOf("done", "failed", "killed")) runningSubagents(state.log) else emptyList()
    }
    val inFlight = remember(state.log) { inFlightTurn(state.log) != null } || pending.isNotEmpty()
    val working = showActivity(inFlight, state.status, prompt = ask != null)
    // goal mode: where the session's goal stands, from the harness's notes
    val goal = remember(state.log.size) { goalOf(state.log) }
    // the details sit beside the talk where there is room, else over it
    var showDetails by remember { mutableStateOf(false) }
    val beside = widthDp >= DETAILS_BESIDE
    fun openDetails() { focusManager.clearFocus(); showDetails = !showDetails }
    PlatformBackHandler(enabled = showDetails) { showDetails = false }
    var showShip by remember { mutableStateOf(false) }
    if (showShip) ShipDialog(onShip = { send(it, emptyList()) }, onDismiss = { showShip = false })
    var showGoal by remember { mutableStateOf(false) }
    if (showGoal) GoalDialog(onSet = { send(it, emptyList()) }, onDismiss = { showGoal = false })
    var renaming by remember { mutableStateOf(false) }
    if (renaming && onRename != null) RenameSessionDialog(initial = title,
        onConfirm = { renaming = false; onRename(it) }, onCancel = { renaming = false })
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val detailsPanel: @Composable (Modifier, Boolean) -> Unit = { modifier, page ->
        fun markdown() = sessionMarkdown(title, details.orEmpty(), state.log, state.stamps)
        fun report() = summary?.let { sessionReport(it, state.log) }
        // a page covers the talk: what it starts is seen by going back to it
        fun go(act: () -> Unit) { if (page) showDetails = false; act() }
        val rows = details.orEmpty() + listOfNotNull(capsLine?.let { DetailRow("Spent today", it) })
        SessionDetailsPanel(rows, buildList {
            fun add(label: String, glyph: androidx.compose.ui.graphics.vector.ImageVector, act: () -> Unit) { add(DetailAction(label, glyph) { go(act) }) }
            onOpenChanges?.let { add("Changes", ChecklistGlyph, it) }
            // a peer review by the other agent family, run by the harness
            val reviewer = summary?.takeIf { !it.isGeneral() && !shell }?.let { reviewerFor(it.agentId) }
            if (reviewer != null) {
                if (runningReview(state.log) != null) add("Stop review", EyeGlyph) { send("/review stop", emptyList()) }
                else add("Review with $reviewer", EyeGlyph) { send("/review", emptyList()) }
            }
            // goal mode: Claude and agy sessions, which the harness can judge
            if ((summary?.agentId == "claude-code" || summary?.agentId == "antigravity") && !shell) when {
                goal == null -> {
                    if (canShip && !summary.isGeneral()) add("Ship it…", SendGlyph) { showShip = true }
                    add("Set a goal…", FlagGlyph) { showGoal = true }
                }
                goal.paused -> {
                    add("Resume goal", FlagGlyph) { send("/goal resume", emptyList()) }
                    add("Drop goal", CloseGlyph) { send("/goal stop", emptyList()) }
                }
                else -> add("Drop goal", CloseGlyph) { send("/goal stop", emptyList()) }
            }
            onToggleStar?.let { add(DetailAction(if (starred) "Unstar" else "Star", if (starred) StarGlyph else StarOutlineGlyph, onClick = it)) }
            if (onRename != null) add("Rename…", PencilGlyph) { renaming = true }
            // a long session carries on in a fresh one: this one writes a summary and closes
            onRollover?.let { add("Continue in a fresh session", RefreshGlyph, it) }
            onSchedule?.let { add("Repeat on a schedule…", ScheduleGlyph, it) }
            // where both ends can, a move (its work goes too); else the transcript-only handoff
            if (onMove != null) add("Move to another machine…", MachinesGlyph, onMove)
            else onHandoff?.let { add("Hand off to another agent…", ForwardGlyph, it) }
            if (onSwitchAccount != null && switchAccounts.isNotEmpty())
                add(DetailAction("Switch account…", PersonGlyph, menu = switchAccounts.map { acc -> accountName(acc) to { go { onSwitchAccount(acc) } } }))
            add(DetailAction("Export or share", ShareGlyph, menu = buildList<Pair<String, () -> Unit>> {
                add("Copy as markdown" to { clipboard.setText(AnnotatedString(markdown())) })
                add("Save as file" to { shareOut.save(exportFileName(title), markdown()) })
                add("Share session" to { shareOut.share(title, markdown()) })
                // P3: a one-page report, offered where the full export lives
                if (summary != null) {
                    add("Copy report" to { report()?.let { clipboard.setText(AnnotatedString(it)) }; Unit })
                    add("Save report" to { report()?.let { shareOut.save(exportFileName("$title report"), it) }; Unit })
                    add("Share report" to { report()?.let { shareOut.share(title, it) }; Unit })
                }
            }))
            onResume?.let { add("Resume", RefreshGlyph, it) }
            add(DetailAction("End session", StopGlyph, error = true, onClick = onEnd))
        }, onClose = { showDetails = false }, modifier = modifier, page = page)
    }
    // the mode as last reported, else as the session started; always offered
    // where the agent has modes, so a session whose report is out of view (or
    // never came) can still be switched
    val modeNow = state.mode ?: summary?.mode?.ifBlank { null }
    val modeSwitch: ((String) -> Unit)? =
        if (!shell && (summary?.agentId?.ifBlank { null } ?: "claude-code") in MODE_AGENTS) onSetMode else null
    // read replies aloud, for this session and for now; the standing choice is in Settings
    val onReading: ((Boolean) -> Unit)? = if (speech != null && !shell) { on -> readOverride = on } else null
    val covered = showDetails && !beside && details != null
    Box(Modifier.fillMaxSize().onSizeChanged { barWidth = it.width }) {
    Scaffold(
        modifier = Modifier.then(if (covered) Modifier.clearAndSetSemantics {} else Modifier).onPreviewKeyEvent { ev ->
            val ctrl = (ev.isCtrlPressed || ev.isMetaPressed) && !ev.isAltPressed
            val dir = when (ev.key) {
                Key.Equals, Key.Plus, Key.NumPadAdd -> 1
                Key.Minus, Key.NumPadSubtract -> -1
                Key.Zero, Key.NumPad0 -> 0
                else -> null
            }
            if (!ctrl || dir == null) return@onPreviewKeyEvent false
            if (ev.type == KeyEventType.KeyDown) onTextScale(dir)
            true
        },
        containerColor = TermBg,
        topBar = {
            val (tone, status) = when {
                ask != null -> StatusTone.Attention to "waiting on you"
                working || agents.isNotEmpty() -> StatusTone.Working to "working"
                accountBlocked != null || state.status == "failed" -> StatusTone.Error to state.status
                else -> StatusTone.Quiet to state.status
            }
            SessionHeader(title, subtitle, tone, status, onBack = if (showBack) ::leave else null,
                onDetails = if (details == null) null else ::openDetails,
                marks = {
                    if (shell) HeaderMark("SHELL", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)
                    goal?.let {
                        HeaderMark(goalChip(it), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer,
                            Modifier.testTag("goalChip"))
                    }
                    statusPip()
                }) {
                onOpenChanges?.let { open -> ChangesButton(remember(state.log.size) { sessionDiffCount(state.log) }, open) }
                if (!narrow) SmallIcon(SearchGlyph, "Search", { if (searching) closeSearch() else openSearch() }, selected = searching)
                SessionMenu(
                    onSearch = if (narrow) ::openSearch else null,
                    reading = reading, onReading = onReading,
                    onDetails = if (details == null) null else ::openDetails,
                    onResume = onResume, onEnd = onEnd,
                )
            }
        },
    ) { padding ->
      // the conversation's own size, apart from the interface's around it
      MaterialTheme(typography = TalkTypography.scaled(textScale)) {
       Row(Modifier.fillMaxSize().padding(padding)) {
        Column(modifier = Modifier.weight(1f).fillMaxHeight().imeAbove(padding).background(TermBg)) {
            if (searching) SearchBar(
                query = query, onQuery = { query = it },
                count = if (hits.isEmpty()) "0 of 0" else "${hitIndex + 1} of ${hits.size}",
                onStep = { forward -> hitIndex = stepHit(hitIndex, hits.size, forward) },
                onClose = ::closeSearch,
            )
            // One SelectionContainer over the whole transcript, so a drag or
            // long-press selects across lines and Ctrl+C copies on desktop.
            // The Box holds the weight: SelectionContainer does not pass it on.
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
              val liveReview = remember(state.log) { runningReview(state.log)?.let { it.id to it.round } }
              CompositionLocalProvider(LocalSendTurn provides { t: String -> send(t, emptyList()) }, LocalLiveReview provides liveReview) {
                val stamps = state.stamps
                // A prominent selection colour so a drag reads clearly, even
                // through a translucent code chip or tinted on top of one.
                val selColors = TextSelectionColors(
                    handleColor = MaterialTheme.colorScheme.primary,
                    backgroundColor = MaterialTheme.colorScheme.primaryFixed.copy(alpha = 0.4f),
                )
                CompositionLocalProvider(LocalTextSelectionColors provides selColors) {
                SelectionContainer {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().nestedScroll(userScroll),
                        contentPadding = PaddingValues(horizontal = if (narrow) 14.dp else 18.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(lines, key = { _, line -> line.key }) { i, line ->
                          val mark = if (searching && query.isNotBlank())
                              SearchMark(query, if (hits.getOrNull(hitIndex)?.line == i) currentHitStyle else hitStyle) else null
                          // when it happened: logged (or seen arriving), or, not logged yet, sent from here
                          val at = when (line) {
                              is Line.Event -> stamps[line.seq]
                              is Line.Tools -> stamps[line.calls.first().seq]
                              is Line.Ask -> line.seq?.let { stamps[it] }
                              is Line.Sending -> sendFor(line.text, turnSends)?.startedAt?.takeIf { it > 0 }
                          }
                          val time = at?.let { rowTimeLabel(it, today, narrow) }
                          val toggle = { id: String -> if (id in expandedTools) expandedTools.remove(id) else expandedTools.add(id); Unit }
                          CompositionLocalProvider(LocalSearchMark provides mark, LocalShareOut provides shareOut) {
                           Box(Modifier.widthIn(max = TALK_WIDTH)) {
                            when (line) {
                                is Line.Tools -> TimedRow(time) { ToolsLine(line, results, cwd, expandedSet, toggle) }
                                is Line.Event -> if (isUserTurn(line.event)) EventLine(line.event, line.thumbs, time = time,
                                    // a turn with a checkpoint, in a live session: its files as they were before it
                                    actions = listOfNotNull(checkpoints[line.seq]?.takeIf { onRewind != null }?.let { cp ->
                                        "Rewind files to before this" to {
                                            rewindAsk = io.nisfeb.reins.reins.RewindAsk(cp.id, lastSeq(state.log))
                                            onRewind?.invoke(io.nisfeb.reins.reins.rewindText(cp.id))
                                        }
                                    }))
                                else TimedRow(time) {
                                    EventLine(line.event, line.thumbs, results, cwd,
                                        expanded = expandedSet,
                                        onToggleTool = toggle)
                                }
                                is Line.Sending -> MessageRow(rawCopyItems(line.text)) {
                                    val send = sendFor(line.text, turnSends)
                                    val stuck = send?.state == io.nisfeb.reins.reins.SendState.Failed ||
                                        send?.state == io.nisfeb.reins.reins.SendState.Unconfirmed
                                    UserTurnBand(time) {
                                        val p = terminalPalette(MaterialTheme.colorScheme)
                                        Text(LocalSearchMark.current.mark(userTurnText(line.text, p, note = sendLabel(send, now), noteColor = if (stuck) TermWarn else p.userDim)),
                                            style = MaterialTheme.typography.bodyLarge)
                                        if (stuck && send != null) {
                                            TextButton(onClick = { onRetry(send) }) { Text("Retry", color = p.userAccent) }
                                        }
                                        SentThumbs(line.images, line.images.size)
                                    }
                                }
                                is Line.Ask -> TimedRow(time) {
                                    AskLine(line.req, toolPrompt(line.req.tool, line.req.input, cwd), onAnswerPermission, machine, cwd, narrow)
                                }
                            }
                           }
                          }
                        }
                    }
                }
                }
              }
                // The newest user message above the fold, pinned to the top as
                // a compact one/two-line bar; a tap jumps to its real place.
                pinned?.let { (realIndex, text) ->
                    val p = terminalPalette(MaterialTheme.colorScheme)
                    Row(
                        Modifier
                            .align(Alignment.TopStart)
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .background(p.userBand)
                            .clickable { scope.launch { listState.animateScrollToItem(realIndex) } }
                            .testTag("pinnedUserTurn"),
                    ) {
                        Box(Modifier.width(3.dp).fillMaxHeight().background(p.userAccent))
                        Text(
                            userTurnText(text, p),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                                .padding(start = 9.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                        )
                    }
                }
                scaleToast?.let {
                    Surface(color = TermPanel, shape = CornerSoft,
                        modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)) {
                        Text(it, color = TermBright, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
                if (pill) {
                    Surface(
                        color = TermPanel,
                        shape = Radii.pill,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(8.dp)
                            .clip(Radii.pill)
                            .clickable {
                                pill = false; following = true
                                scope.launch { listState.scrollToEnd(lines.size) }
                            },
                    ) {
                        Text("↓ new output", color = TermAccent, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                    }
                }
            }

            footer()
            if (restartLabel != null && onRestart != null) {
                TextButton(onClick = onRestart, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text(restartLabel, color = TermAccent)
                }
            }
            LocalSpeech.current?.let { speech ->
                val speaking by speech.speaking.collectAsState()
                if (speaking) {
                    TextButton(onClick = { stopReading() }, modifier = Modifier.padding(horizontal = 4.dp)) {
                        Text("Stop reading", color = TermAccent, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            // hands-free: what it hears as it hears it
            loop?.let { l ->
                val doing by l.doing.collectAsState()
                val heard by l.heard.collectAsState()
                val running by l.running.collectAsState()
                if (running) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    val status = when {
                        doing == VoiceDoing.Starting -> "getting the microphone ready…"
                        doing != VoiceDoing.Listening -> ""
                        heard.isBlank() -> "listening…"
                        else -> "hearing: $heard"
                    }
                    Text(status,
                        color = TermDim, style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 2.dp).testTag("handsFreeHeard"))
                    // ends the conversation: nothing is read or heard after
                    TextButton(onClick = { l.quiet() }, modifier = Modifier.padding(horizontal = 4.dp).testTag("handsFreeStop")) {
                        Text(if (doing == VoiceDoing.Listening) "Stop listening" else "Stop",
                            color = TermAccent, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            val outbox = remember(turnSends) { turnSends.filter { it.state == io.nisfeb.reins.reins.SendState.Offline } }
            val alive = agents.isNotEmpty() || working
            val tick = rememberTicker(alive, clock)
            // the host's start time when it says; else first sight here, kept
            // across rebuilds of this screen (a tab switch) so it never restarts
            val agentSeen = androidx.compose.runtime.saveable.rememberSaveable { HashMap<String, Long>() }
            val agentStarts = agents.associate { a -> a.id to subagentStartOf(a, agentSeen, clock()) }
            // kept across a reopen: from when the turn and the newest output
            // were seen, or the session's last activity, not from now
            val opened = remember(inFlight) { clock() }
            // the log is scanned when it grows, not on every tick
            val (turnSeq, turnText, outputSeq) = remember(state.log.size) {
                val seq = inFlightTurn(state.log)
                val text = seq?.let { s ->
                    ((state.log.firstOrNull { it.first == s }?.second as? SessionEvent.Output)?.content as? OutputContent.User)?.text
                }
                val out = state.log.lastOrNull { (_, e) -> e is SessionEvent.Output && e.content !is OutputContent.User }?.first
                Triple(seq, text, out)
            }
            val sentAt = (turnText ?: pending.firstOrNull()?.text)?.let { text -> sendFor(text, turnSends)?.startedAt }
            fun loggedAt(seq: Long) = state.stamps[seq] ?: knownAt(seq)
            val times = workingTimes(turnSeq?.let(::loggedAt), sentAt, outputSeq?.let(::loggedAt), activeAt, opened)
            val label = remember(state.log.size) { activityLabel(state.log) }

            // one notice at a time, the most serious first
            var errorSeen by remember { mutableStateOf<String?>(null) }
            var blockedSeen by remember { mutableStateOf<String?>(null) }
            var loggingIn by remember { mutableStateOf(false) }
            if (loggingIn && onLogin != null) LoginDialog(
                account = accountName(loginAccount),
                onDismiss = { loggingIn = false },
                onSubmit = { token -> onLogin(token); loggingIn = false },
            )
            var rolloverHintDismissed by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            val shareFailure = shareOut.failure.collectAsState().value
            LaunchedEffect(shareFailure) { if (shareFailure != null) { kotlinx.coroutines.delay(6_000); shareOut.clearFailure() } }
            val canSwitch = onSwitchAccount != null && switchAccounts.isNotEmpty()
            val error = state.error
            val note = state.notice
            when {
                // dismissable per message: a new error text shows again
                error != null && error != errorSeen -> NoticeLine(error, StatusTone.Error, copy = true,
                    onDismiss = { errorSeen = error; onDismissError() }, dismissLabel = "Dismiss error") {
                    onRetryStart?.let { retry -> TextButton(onClick = retry) { Text("Retry start") } }
                }
                // logged out or rate-limited: log it back in, or switch to
                // another account on the same machine, right where it is stuck
                accountBlocked != null && accountBlocked != blockedSeen && (canSwitch || onLogin != null) ->
                    NoticeLine(accountBlocked, StatusTone.Error, onDismiss = { blockedSeen = accountBlocked }) {
                        if (onLogin != null) TextButton(onClick = { loggingIn = true }) { Text("Log in…") }
                        if (canSwitch) Box {
                            var pick by remember { mutableStateOf(false) }
                            TextButton(onClick = { pick = true }) { Text("Switch account") }
                            DropdownMenu(expanded = pick, onDismissRequest = { pick = false }) {
                                switchAccounts.forEach { acc -> MenuRow(accountName(acc)) { pick = false; onSwitchAccount!!(acc) } }
                            }
                        }
                    }
                // a queued message's edit or delete that could not be made: why,
                // and for an edit of one sent meanwhile, its text as a new message
                note != null -> NoticeLine(note.text, StatusTone.Attention, Modifier.testTag("queue-notice"), onDismiss = onDismissNotice) {
                    note.resend?.let { t -> TextButton(onClick = { onDismissNotice(); send(t, emptyList()) }) { Text("Send edited text") } }
                }
                shareFailure != null -> NoticeLine(shareFailure, StatusTone.Error)
                state.reconnecting -> NoticeLine("reconnecting…", StatusTone.Working)
                // a long session: every resume reads all of it. Offer the fresh start once, quietly
                longSession && onRollover != null && !rolloverHintDismissed ->
                    NoticeLine("This session is long. A fresh one starts faster and keeps a summary.", onDismiss = { rolloverHintDismissed = true }) {
                        TextButton(onClick = onRollover) { Text("Continue fresh") }
                    }
            }
            if (alive || queued.isNotEmpty() || outbox.isNotEmpty()) {
                // folded until asked, but what cannot go by itself is shown
                var statusOpen by remember { mutableStateOf<Boolean?>(null) }
                val open = statusOpen ?: (queued.any { it.held } || outbox.isNotEmpty())
                StatusLine(
                    doing = if (working) { { activityLine(label, tick.value - times.turnStartAt, tick.value - times.lastOutputAt) } } else null,
                    agents = agents, starts = agentStarts, tick = tick, queued = queued.size + outbox.size,
                    open = open, onToggle = { statusOpen = !open }, onStop = if (alive) onStop else null, onStopTask = onStopTask,
                ) {
                    if (queued.isNotEmpty() || outbox.isNotEmpty()) QueueRows(queued, onEditQueued, onDeleteQueued, onMoveQueued, onSendQueuedNow, today,
                        outbox, onEditOffline, onDeleteOffline)
                }
            }
            val replies = remember(state.log, ask, pending) {
                if (ask == null && pending.isEmpty()) sessionReplies(state.log) else emptyList()
            }
            if (replies.isNotEmpty()) QuickReplies(replies) { send(it, emptyList()) }
            Composer(
                // hands-free: the microphone is the loop's, as the headset's button is
                onMic = loop?.let { l -> { l.tap() } },
                voiceLoop = loop,
                voiceSid = sid,
                history = history,
                ask = ask,
                commands = slashItems(
                    slashCommands(claude = state.mode != null, canClear = onClear != null),
                    remember(state.log.size) { sessionCommands(state.log) },
                ),
                onSetMode = onSetMode,
                onPickModel = ::pickModel,
                onClear = onClear ?: {},
                onSend = { t, i, dictated -> send(t, i, dictated = dictated) },
                onSendNow = if (onSendNow != null) { t, i, dictated -> send(t, i, now = true, dictated = dictated) } else null,
                onTyped = { hush(); if (sid != null) anyLoop?.typed(sid) },
                // speaking stops anything being read, whoever started it
                onDictating = { hush(); speech?.stop() },
                onAnswerPermission = onAnswerPermission,
                incomingImages = incomingImages,
                onIncomingConsumed = onIncomingConsumed,
                focusOnOpen = focusComposer,
                refocus = refocusComposer,
                draftKey = draftKey,
                initialDraft = initialDraft,
                onDraftChange = onDraftChange,
                placeholder = when {
                    shell -> "Type a command"
                    working -> "Add a message for when it is done"
                    else -> "Message, or / for commands"
                },
            ) {
                modeSwitch?.let { ModeChip(modeNow, it) }
                // always offered (except on a shell), so the model can be picked even
                // when the session started on the default, which emits no model output;
                // switched quietly where the ships can (protocol 13), else as a "/model" turn
                if (!shell) ModelChip(state.model ?: "default", ::pickModel)
            }
        }
        if (showDetails && beside && details != null) {
            androidx.compose.material3.VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            // its words keep the interface's size
            MaterialTheme(typography = io.nisfeb.reins.ui.theme.TalonTypography) { detailsPanel(Modifier.width(300.dp), false) }
        }
       }
      }
    }
    if (covered) detailsPanel(Modifier.fillMaxSize(), true)
    }
}

/** A session at least this wide shows its details beside the talk. */
private val DETAILS_BESIDE = 760.dp
/** The talk reads a step smaller than a page of prose does. */
private val TalkTypography = io.nisfeb.reins.ui.theme.TalonTypography.run { copy(bodyLarge = bodyLarge.copy(fontSize = 15.sp, lineHeight = 22.sp)) }
/** Lines longer than this are hard to read back along. */
private val TALK_WIDTH = 760.dp

/** Scroll to the very end, past the top of a tall last line. */
private suspend fun LazyListState.scrollToEnd(count: Int) {
    if (count == 0) return
    scrollToItem(count - 1)
    scrollBy(1_000_000f)
}

/**
 * The `›` prompt line: monospace, growing to six lines. Desktop keys:
 * Enter sends, Shift+Enter inserts a newline, Up at the very start and
 * Down at the very end walk [history], Alt+A/Alt+D answer [ask].
 * Android: Enter inserts a newline and the Send button sends.
 *
 * Where the platform can take dictation, a microphone sits by Send: a
 * tap starts it, the words go into the draft at the cursor as they are
 * heard, and a second tap or a pause ends it, leaving them to edit.
 */
@Composable
private fun Composer(
    history: List<String>,
    ask: SessionEvent.PermissionRequest?,
    commands: List<SlashItem>,
    onSetMode: (String) -> Unit,
    onPickModel: (String) -> Unit,
    onClear: () -> Unit,
    /** Sends the draft; the flag says its words were dictated. */
    onSend: (String, List<PendingImage>, Boolean) -> Unit,
    onSendNow: ((String, List<PendingImage>, Boolean) -> Unit)? = null,
    /** The user changed the draft by hand. */
    onTyped: () -> Unit = {},
    /** A dictation is about to start: anything being read aloud stops first. */
    onDictating: () -> Unit = {},
    onAnswerPermission: (reqId: String, allow: Boolean) -> Unit,
    incomingImages: List<PendingImage>,
    onIncomingConsumed: () -> Unit,
    focusOnOpen: Boolean = false,
    refocus: Int? = null,
    /** Identifies whose draft this is; a switch to another re-seeds the field. */
    draftKey: Any? = Unit,
    /** The kept unsent text to start the field with (survives a composition drop). */
    initialDraft: String = "",
    /** Called with the field's text whenever it changes, to keep the draft. */
    onDraftChange: (String) -> Unit = {},
    /** Hands-free: the microphone button taps the conversation instead of dictating into the draft. */
    onMic: (() -> Unit)? = null,
    /** Active hands-free loop for this session, collected inside Composer to avoid redrawing the transcript on partials. */
    voiceLoop: VoiceLoop? = null,
    /** Session id paired with [voiceLoop]. */
    voiceSid: Sid? = null,
    placeholder: String = "",
    /** Under the text, by the paperclip: the mode and the model. */
    chips: @Composable () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        if (!focusOnOpen) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }   // after the first frame, once the field is placed
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    // the shell's focus moved here (or Ctrl+L): pull the cursor in whenever the
    // signal changes, after a frame so a pane that just appeared is placed
    LaunchedEffect(refocus) {
        if (refocus == null) return@LaunchedEffect
        androidx.compose.runtime.withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
    // Seeded from the kept draft on first composition for this session (and
    // when the session changes): the cursor goes to the end. A composition
    // drop (an overlay opening) reconstructs the field from the draft, not "".
    var field by remember(draftKey) {
        mutableStateOf(TextFieldValue(initialDraft, TextRange(initialDraft.length)))
    }
    var images by remember { mutableStateOf(listOf<PendingImage>()) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun attach(new: List<PendingImage>) {
        val (all, note) = addImages(images, new)
        images = all
        notice = note
    }
    // raw picks and pastes are downscaled off the UI thread
    fun attachRaw(raws: List<ByteArray>) {
        if (images.size >= MAX_IMAGES) { notice = "at most $MAX_IMAGES images per turn"; return }
        scope.launch {
            val results = withContext(Dispatchers.Default) { raws.map { prepareImage(it) } }
            attach(results.mapNotNull { it.getOrNull() })
            results.firstNotNullOfOrNull { it.exceptionOrNull()?.message }?.let { notice = it }
        }
    }
    val pick = rememberImagePicker(::attachRaw)
    // a picture from the glasses (Android, with Meta AI installed)
    val glasses = LocalGlassesCamera.current?.takeIf { it.available }
    var shooting by remember { mutableStateOf(false) }
    fun shoot() {
        val cam = glasses ?: return
        if (shooting) return
        if (images.size >= MAX_IMAGES) { notice = "at most $MAX_IMAGES images per turn"; return }
        shooting = true
        notice = "taking a picture on the glasses…"
        scope.launch {
            val shot = cam.capture(interactive = true)
            shooting = false
            notice = null
            shot.onSuccess { attachRaw(listOf(it)) }
                .onFailure { notice = "no picture: ${it.message ?: "the glasses didn't answer"}" }
        }
    }
    LaunchedEffect(incomingImages) {
        if (incomingImages.isNotEmpty()) { attach(incomingImages); onIncomingConsumed() }
    }
    var histIndex by remember { mutableStateOf<Int?>(null) }
    var stash by remember { mutableStateOf("") }
    // After Alt+A/Alt+D answers a prompt, swallow the rest of that keystroke so the
    // letter is not typed once the prompt clears.
    var swallow by remember { mutableStateOf<Key?>(null) }

    var picker by remember { mutableStateOf<Slash?>(null) }

    // Dictation. [dictating] is the draft the words are going into, from the
    // tap that starts one until it ends; another pane's dictation is not ours.
    val dictation = LocalDictation.current?.takeIf { it.available }
    val voice = LocalVoiceSettings.current
    val dictState = dictation?.state?.collectAsState()?.value ?: DictationState.Idle
    var dictating by remember(draftKey) { mutableStateOf<DictationDraft?>(null) }
    var pendingDictation by remember(draftKey) { mutableStateOf<DictationDraft?>(null) }
    var dictationRun by remember(draftKey) { mutableStateOf(0) }
    var holdingMic by remember(draftKey) { mutableStateOf(false) }
    var dictated by remember(draftKey) { mutableStateOf(false) }   // the draft holds dictated words
    var dictError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(dictState) {
        if (!dictState.active) {
            dictating = null
            holdingMic = false
            // BuiltInDictation, CommandDictation, and AndroidDictation invoke onFinal
            // right before setting Idle, so yield once to let an already-queued onFinal
            // coroutine consume pendingDictation; on silence or error it is cleared cleanly.
            if (dictState is DictationState.Error) {
                pendingDictation = null
            } else if (pendingDictation != null) {
                val run = dictationRun
                kotlinx.coroutines.yield()
                if (dictationRun == run) pendingDictation = null
            }
        }
        dictError = (dictState as? DictationState.Error)?.text
        if (dictError == null) return@LaunchedEffect
        kotlinx.coroutines.delay(6_000)
        dictError = null
    }
    androidx.compose.runtime.DisposableEffect(dictation, draftKey) {
        onDispose { if (dictating != null) dictation?.cancel() }
    }
    fun endDictation() {
        holdingMic = false
        val hadActive = dictating != null
        if (!hadActive && pendingDictation == null) return
        dictationRun++
        dictating = null
        pendingDictation = null
        // only cancel the shared Dictation when this composer owns an active run;
        // never cancel a hands-free loop's listen because of a stale pendingDictation
        if (hadActive) dictation?.cancel()
    }
    // Hands-free preview/clear coordination: collected inside Composer so partial
    // words do not recompose the transcript above it.
    val loopHeard = voiceLoop?.let { l ->
        val at by l.at.collectAsState()
        val drafting by l.drafting.collectAsState()
        val heard by l.heard.collectAsState()
        if (voiceSid != null && at == voiceSid && drafting) heard else null
    }
    var loopPreviewBase by remember(draftKey) { mutableStateOf<TextFieldValue?>(null) }
    // a change by hand: beside the dictated words it carries on, into them it ends
    fun typed(v: TextFieldValue) {
        if (loopPreviewBase != null) return
        if (v.text != field.text) {
            onTyped()
            if (dictState.active) dictating?.let { d ->
                d.edited(v.text)?.also { dictating = it; pendingDictation = it } ?: endDictation()
            } else {
                pendingDictation = null
            }
            if (v.text.isBlank()) dictated = false
        }
        field = v
        onDraftChange(v.text)
    }

    fun set(text: String) {
        endDictation()
        loopPreviewBase = null
        if (text.isBlank()) dictated = false
        field = TextFieldValue(text, TextRange(text.length)); onDraftChange(text)
    }
    LaunchedEffect(draftKey, voiceLoop, voiceSid) {
        val loop = voiceLoop ?: return@LaunchedEffect
        val sid = voiceSid ?: return@LaunchedEffect
        loop.draftCleared.map { it[sid] }.distinctUntilChanged().drop(1).collect {
            loopPreviewBase = null
            set("")
        }
    }
    LaunchedEffect(draftKey, loopHeard) {
        if (loopHeard == null) {
            val base = loopPreviewBase
            if (base != null) {
                loopPreviewBase = null
                field = base
            }
            return@LaunchedEffect
        }
        if (loopHeard.isBlank()) {
            loopPreviewBase?.let { field = it }
            return@LaunchedEffect
        }
        val base = loopPreviewBase ?: field.takeIf { it.text.isNotBlank() }?.also { loopPreviewBase = it } ?: return@LaunchedEffect
        val preview = appendDictation(base.text, loopHeard)
        field = TextFieldValue(preview, TextRange(preview.length))
    }
    fun runSlash(item: SlashItem) {
        if (loopPreviewBase != null) return
        // a session command goes in the composer, to send with any arguments
        val cmd = item.own ?: run { set("${item.command} "); return }
        set("")
        when (cmd) {
            Slash.Model, Slash.Mode -> picker = cmd
            Slash.Clear -> onClear()
            Slash.Compact -> onSend("/compact", emptyList(), false)
        }
    }
    fun submit(now: Boolean = false) {
        if (loopPreviewBase != null) return
        if (field.text.isBlank() && images.isEmpty()) return
        val action = if (images.isEmpty()) parseSlash(field.text) else null
        val handled = when (action) {
            SlashAction.PickModel -> commands.any { it.own == Slash.Model } && run { picker = Slash.Model; true }
            SlashAction.PickMode -> commands.any { it.own == Slash.Mode } && run { picker = Slash.Mode; true }
            is SlashAction.SetMode -> commands.any { it.own == Slash.Mode } && run { onSetMode(action.mode); true }
            SlashAction.Clear -> commands.any { it.own == Slash.Clear } && run { onClear(); true }
            null -> false
        }
        if (handled) { set(""); histIndex = null; return }
        val sendNow = onSendNow
        if (now && sendNow != null) sendNow(field.text, images, dictated) else onSend(field.text, images, dictated)
        set(""); histIndex = null; images = emptyList(); notice = null
    }

    val latestSubmit by androidx.compose.runtime.rememberUpdatedState { submit() }
    fun show(d: DictationDraft) {
        dictating = d
        pendingDictation = d
        field = TextFieldValue(d.text, TextRange(d.cursor))
        onDraftChange(d.text)
    }
    fun startDictation(holdToTalk: Boolean) {
        val d = dictation ?: return
        if (d.state.value.active) return
        onDictating()
        holdingMic = holdToTalk
        val run = ++dictationRun
        val start = dictationInto(field.text, field.selection.min, field.selection.max)
        dictating = start
        pendingDictation = start
        val onPartial: (String) -> Unit = { words -> scope.launch { if (dictationRun == run) dictating?.let { show(it.heard(words)) } } }
        val onFinal: (String) -> Unit = { words ->
            scope.launch {
                if (dictationRun != run) return@launch
                val into = dictating ?: pendingDictation ?: return@launch
                show(into.heard(words))
                dictating = null
                pendingDictation = null
                holdingMic = false
                dictated = true
                voice?.noteDictationUsed()
                if (voice?.sendsOnStop == true) latestSubmit()
            }
        }
        // the callbacks come on any thread: back to this one
        if (holdToTalk) d.startHoldToTalk(onPartial, onFinal) else d.start(onPartial, onFinal)
    }
    // the microphone: start, or end what is being heard, or give up on what is being worked out
    fun toggleDictation() {
        val d = dictation ?: return
        val cur = d.state.value
        when {
            dictating != null && cur is DictationState.Starting -> { endDictation(); return }
            dictating != null && cur is DictationState.Listening -> { holdingMic = false; d.stop(); return }
            dictating != null && cur is DictationState.Working -> { endDictation(); return }
            cur.active -> return   // another pane's
        }
        startDictation(holdToTalk = false)
    }
    // release after a push-to-talk press: quick tap switches to normal tapped mode,
    // holding past the system long-press threshold finishes what was heard (or cancels if still starting)
    fun finishMicHold(heldMs: Long, holdThresholdMs: Long, cancelled: Boolean) {
        val d = dictation ?: return
        if (!holdingMic) return
        holdingMic = false
        // always clear backend hold state (covers lifting during an Android permission prompt while still Idle)
        d.releaseHoldToTap()
        if (cancelled) {
            endDictation()
            return
        }
        if (heldMs < holdThresholdMs) return
        val cur = d.state.value
        when {
            dictating != null && cur is DictationState.Listening -> d.stop()
            dictating != null && cur is DictationState.Starting -> endDictation()
        }
    }


    fun onKey(ev: KeyEvent): Boolean {
        if (swallow != null && ev.key == swallow) {
            if (ev.type == KeyEventType.KeyUp) swallow = null
            return true
        }
        if (ev.type != KeyEventType.KeyDown) return false
        val plain = !ev.isShiftPressed && !ev.isCtrlPressed && !ev.isAltPressed && !ev.isMetaPressed
        val altOnly = ev.isAltPressed && !ev.isShiftPressed && !ev.isCtrlPressed && !ev.isMetaPressed
        val text = field.text
        val sel = field.selection
        // while hands-free is previewing words into a draft, block composer editing and history keys
        if (loopPreviewBase != null && (ev.key == Key.Enter || ev.key == Key.NumPadEnter || ev.key == Key.DirectionUp || ev.key == Key.DirectionDown)) return true
        // an untouched recall may be walked further from anywhere in it
        val recalled = histIndex?.let { history.getOrNull(it) == text } == true
        return when {
            // Ctrl+V (Cmd+V) with an image on the clipboard attaches it; text pastes as before
            ev.key == Key.V && (ev.isCtrlPressed || ev.isMetaPressed) && !ev.isAltPressed -> {
                if (!clipboardHasImage()) return false
                if (images.size >= MAX_IMAGES) { notice = "at most $MAX_IMAGES images per turn"; return true }
                scope.launch {
                    val img = withContext(Dispatchers.Default) { clipboardImage() }
                    if (img == null) notice = "couldn't read that image" else attachRaw(listOf(img))
                }
                true
            }
            isEnterToSendSupported && (ev.key == Key.Enter || ev.key == Key.NumPadEnter) -> {
                if (ev.isShiftPressed) {
                    val t = text.replaceRange(sel.min, sel.max, "\n")
                    typed(TextFieldValue(t, TextRange(sel.min + 1)))
                } else submit()
                true
            }
            ev.key == Key.DirectionUp && plain && sel.collapsed && (sel.start == 0 || recalled) -> {
                val idx = (histIndex ?: history.size) - 1
                if (idx >= 0) {
                    if (histIndex == null) stash = text
                    histIndex = idx; set(history[idx])
                }
                true
            }
            ev.key == Key.DirectionDown && plain && histIndex != null && sel.collapsed &&
                (sel.end == text.length || recalled) -> {
                val idx = histIndex!! + 1
                if (idx >= history.size) { histIndex = null; set(stash) } else { histIndex = idx; set(history[idx]) }
                true
            }
            // Alt+A / Alt+D, never bare letters: typing "actually" must not approve a tool
            // a question is answered on its card, not with a bare allow
            ask != null && !isQuestion(ask) && altOnly && (ev.key == Key.A || ev.key == Key.D) -> {
                onAnswerPermission(ask.reqId, ev.key == Key.A)
                swallow = ev.key
                true
            }
            else -> false
        }
    }

    var focused by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).testTag("composer").clip(Radii.lg).background(colors.surface)
        .border(1.dp, if (focused) colors.outline else colors.outlineVariant, Radii.lg)) {
      Column {
        slashMenu(field.text, commands).forEach { cmd ->
            Row(Modifier.fillMaxWidth().clickable { runSlash(cmd) }.padding(horizontal = 14.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(cmd.command, color = colors.onSurface, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                if (cmd.help.isNotBlank()) OneLine(cmd.help, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Box {
            val items = when (picker) {
                Slash.Model -> sessionModels()
                Slash.Mode -> PERMISSION_MODES
                else -> emptyList()
            }
            DropdownMenu(expanded = picker != null, onDismissRequest = { picker = null }) {
                items.forEach { (value, label) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = {
                        val p = picker
                        picker = null
                        if (p == Slash.Model) onPickModel(value) else onSetMode(value)
                    })
                }
            }
        }
        notice?.let {
            Text(it, color = TermWarn, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(start = 12.dp, top = 6.dp))
        }
        val dictationLine = when {
            dictating != null && dictState is DictationState.Starting ->
                (if (holdingMic) "getting the microphone ready… keep holding" else "getting the microphone ready… wait") to TermDim
            dictating != null && dictState is DictationState.Listening ->
                (if (holdingMic) "listening… release the microphone to finish" else "listening, speak now… tap the microphone to finish") to TermAccent
            dictating != null && dictState is DictationState.Working -> "working out what you said…" to TermDim
            else -> dictError?.let { it to TermWarn }
        }
        dictationLine?.let { (text, color) ->
            Text(text, color = color, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.testTag("dictation-status").padding(start = 12.dp, top = 6.dp))
        }
        if (images.isNotEmpty()) {
            Row(
                modifier = Modifier.padding(start = 12.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                images.forEachIndexed { i, img ->
                    val remove = { images = images.filterIndexed { j, _ -> j != i }; notice = null }
                    if (LocalTouchTargets.current) {
                        // a finger-sized target centred on the thumbnail's corner:
                        // the item grows by half of it up and to the right, so the
                        // target stays inside the item and off the next thumbnail
                        Box(Modifier.size(48.dp + TOUCH_TARGET / 2)) {
                            Box(Modifier.align(Alignment.BottomStart)) { Thumb(img, 48, "Attached image ${i + 1}") }
                            Box(
                                Modifier.align(Alignment.TopEnd).size(TOUCH_TARGET)
                                    .semantics { contentDescription = "Remove image ${i + 1}" }
                                    .clickable(onClick = remove),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("×", color = TermBright, style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.clip(CornerSoft).background(TermBg.copy(alpha = 0.7f))
                                        .padding(horizontal = 6.dp))
                            }
                        }
                    } else Box {
                        Thumb(img, 48, "Attached image ${i + 1}")
                        Text(
                            "×", color = TermBright, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .semantics { contentDescription = "Remove image ${i + 1}" }
                                .clip(CornerSoft)
                                .background(TermBg.copy(alpha = 0.7f))
                                .clickable(onClick = remove)
                                .padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
        val canSend = (field.text.isNotBlank() || images.isNotEmpty()) && loopPreviewBase == null
        BasicTextField(
            value = field,
            onValueChange = ::typed,
            readOnly = loopPreviewBase != null,
            modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.focusRequester(focus).onPreviewKeyEvent(::onKey),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = TermBright),
            cursorBrush = SolidColor(TermAccent),
            maxLines = 6,
            // the soft keyboard's Enter inserts a newline; Send sends
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
            // inside the field, so a press anywhere above the buttons lands in it
            decorationBox = { inner ->
                Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 11.dp, bottom = 5.dp)) {
                    if (field.text.isEmpty()) OneLine(placeholder, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    inner()
                }
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphButton(PaperclipGlyph, "Attach", enabled = true, tint = TermDim, onClick = pick)
            if (glasses != null)
                GlyphButton(GlassesGlyph, "Picture from the glasses", enabled = !shooting, tint = TermDim, onClick = ::shoot)
            // the chips give way before the buttons do
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { chips() }
            if (onMic != null) {
                val loopListening = dictState is DictationState.Listening
                GlyphButton(if (loopListening) StopGlyph else MicGlyph, if (loopListening) "Stop listening" else "Talk",
                    enabled = true, tint = if (dictState.active) TermAccent else TermDim, onClick = onMic)
            } else if (dictation != null) {
                val ours = dictating != null
                val micGlyph = if (ours && dictState is DictationState.Listening && !holdingMic) StopGlyph else MicGlyph
                val micLabel = when {
                    ours && dictState is DictationState.Listening -> "Stop dictation"
                    ours && (dictState is DictationState.Starting || dictState is DictationState.Working) -> "Cancel dictation"
                    else -> "Dictate"
                }
                val micEnabled = ours && dictState.active || !dictState.active
                val micTint = when {
                    ours && dictState is DictationState.Starting -> if (holdingMic) TermAccent else TermDim
                    ours && dictState is DictationState.Listening -> TermWarn
                    ours && dictState is DictationState.Working -> TermAccent
                    else -> TermDim
                }
                MicHoldButton(
                    key = dictation,
                    glyph = micGlyph,
                    label = micLabel,
                    enabled = micEnabled,
                    tint = micTint,
                    isActive = { dictation.state.value.active },
                    onPressIdle = { startDictation(holdToTalk = true) },
                    onReleaseHold = { heldMs, thresholdMs, cancelled -> finishMicHold(heldMs, thresholdMs, cancelled) },
                    onTapActive = { toggleDictation() },
                )
            }
            // a long press sends now, into the running turn
            GlyphButton(UpGlyph, "Send", enabled = canSend, tint = colors.onPrimaryFixed, onClick = { submit() },
                onLongClick = if (onSendNow != null) { { submit(now = true) } } else null, fill = colors.primaryFixed)
        }
      }
    }
}

/**
 * The search row under the top bar: the query field, "3 of 17", previous
 * and next, and close. Enter is next, Shift+Enter previous, Esc closes.
 */
@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, count: String, onStep: (Boolean) -> Unit, onClose: () -> Unit) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Surface(color = TermPanel, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = query, onValueChange = onQuery, singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = TermBright),
                cursorBrush = SolidColor(TermAccent),
                modifier = Modifier.weight(1f).focusRequester(focus)
                    .semantics { contentDescription = "Search transcript" }
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (ev.key) {
                            Key.Enter, Key.NumPadEnter -> { onStep(!ev.isShiftPressed); true }
                            Key.Escape -> { onClose(); true }
                            else -> false
                        }
                    },
                decorationBox = { inner ->
                    Box { if (query.isEmpty()) Text("Search", color = TermDim, style = MaterialTheme.typography.bodyMedium); inner() }
                },
            )
            Text(count, color = TermDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp))
            IconTooltip("Previous match") {
                TextButton(onClick = { onStep(false) }, modifier = Modifier.semantics { contentDescription = "Previous match" }) { Text("↑", color = TermAccent) }
            }
            IconTooltip("Next match") {
                TextButton(onClick = { onStep(true) }, modifier = Modifier.semantics { contentDescription = "Next match" }) { Text("↓", color = TermAccent) }
            }
            IconTooltip("Close search") {
                TextButton(onClick = onClose, modifier = Modifier.semantics { contentDescription = "Close search" }) { Text("✕", color = TermDim) }
            }
        }
    }
}

/** Sends a turn from inside the transcript (a note's action); null outside a session screen. */
val LocalSendTurn = androidx.compose.runtime.staticCompositionLocalOf<((String) -> Unit)?> { null }

/** The running review's (id, round): only its card offers Stop. */
val LocalLiveReview = androidx.compose.runtime.compositionLocalOf<Pair<String, Int>?> { null }

/** The smallest tap target for a finger. */
private val TOUCH_TARGET = 48.dp

/**
 * Whether controls are sized for a finger (Android) rather than a pointer
 * (desktop, where the composer stays compact). A local so a test can ask
 * for either.
 */
val LocalTouchTargets = androidx.compose.runtime.staticCompositionLocalOf { !isDesktopWorkspace }

/**
 * Composer microphone button with both quick-tap (toggle) and press-and-hold
 * (push-to-talk). Rendered at one stable call site so its [pointerInput]
 * gesture survives state changes from Idle through Starting to Listening, and
 * tracks pointer release even if the finger or cursor drifts off the button.
 */
@Composable
private fun MicHoldButton(
    key: Any,
    glyph: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    isActive: () -> Boolean,
    onPressIdle: () -> Unit,
    onReleaseHold: (heldMs: Long, holdThresholdMs: Long, cancelled: Boolean) -> Unit,
    onTapActive: () -> Unit,
) {
    val latestEnabled by rememberUpdatedState(enabled)
    val latestIsActive by rememberUpdatedState(isActive)
    val latestPressIdle by rememberUpdatedState(onPressIdle)
    val latestReleaseHold by rememberUpdatedState(onReleaseHold)
    val latestTapActive by rememberUpdatedState(onTapActive)
    var pressed by remember { mutableStateOf(false) }
    // No IconTooltip wrapper here: TooltipBox intercepts long-press on touch,
    // which directly fights push-to-talk.
    Box(
        modifier = Modifier.testTag("mic")
            .size(if (LocalTouchTargets.current) TOUCH_TARGET else 32.dp)
            .clip(CornerSoft)
            .then(if (pressed) Modifier.background(TermAccent.copy(alpha = 0.16f)) else Modifier)
            .focusable(enabled = enabled)
            .onKeyEvent { ev ->
                if (!latestEnabled || ev.type != KeyEventType.KeyUp) return@onKeyEvent false
                if (ev.key == Key.Enter || ev.key == Key.NumPadEnter || ev.key == Key.Spacebar) {
                    latestTapActive()
                    true
                } else false
            }
            .pointerInput(key) {
                val holdThresholdMs = viewConfiguration.longPressTimeoutMillis
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!latestEnabled) return@awaitEachGesture
                    if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    down.consume()
                    val startedHold = !latestIsActive()
                    pressed = true
                    if (startedHold) latestPressIdle()
                    var upTime = down.uptimeMillis
                    var released = false
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            val mousePrimaryReleased = down.type == PointerType.Mouse && !ev.buttons.isPrimaryPressed
                            if (!ch.pressed || mousePrimaryReleased) {
                                // Compose turns system gesture cancel into an already-consumed up event
                                if (!ch.pressed && ch.isConsumed && !mousePrimaryReleased) break
                                upTime = ch.uptimeMillis
                                ch.consume()
                                released = true
                                break
                            }
                            if (startedHold) ch.consume()
                        }
                    } finally {
                        pressed = false
                        if (startedHold) {
                            latestReleaseHold((upTime - down.uptimeMillis).coerceAtLeast(0L), holdThresholdMs, !released)
                        } else if (released) {
                            latestTapActive()
                        }
                    }
                }
            }
            .semantics {
                contentDescription = label
                role = Role.Button
                if (!enabled) disabled()
                else onClick(label = label) {
                    if (!latestEnabled) return@onClick false
                    latestTapActive()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(
            glyph,
            contentDescription = null,
            tint = if (enabled) tint else TermDim.copy(alpha = 0.4f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** A compact icon button: 32dp square for a pointer, 48dp for a finger, the glyph 20dp either way. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal fun GlyphButton(glyph: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean,
                         tint: Color, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, fill: Color? = null) {
    IconTooltip(label) {
    Box(
        modifier = Modifier.size(if (LocalTouchTargets.current) TOUCH_TARGET else 32.dp).clip(CornerSoft)
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(if (fill == null) Modifier else Modifier.size(32.dp).background(if (enabled) fill else MaterialTheme.colorScheme.surfaceContainerHigh, Radii.md),
            contentAlignment = Alignment.Center) {
            androidx.compose.material3.Icon(glyph, contentDescription = null,
                tint = if (enabled) tint else TermDim.copy(alpha = 0.4f), modifier = Modifier.size(20.dp))
        }
    }
    }
}

/** What a queued message's chip says: its text, its images if any, and whether its host never answered. */
fun queuedLabel(m: io.nisfeb.reins.reins.QueuedMsg): String {
    val base = when (m.images) {
        0 -> m.text
        1 -> if (m.text.isEmpty()) "1 image" else "${m.text} · 1 image"
        else -> if (m.text.isEmpty()) "${m.images} images" else "${m.text} · ${m.images} images"
    }
    return if (m.held) "$base · no answer from host; tap send now or delete" else base
}

/**
 * When a message was queued, as its chip says it: "queued 14:03". [at]
 * is unix seconds as the ship sends it (ms taken too); null when unknown.
 */
fun queuedAtLabel(at: Long, today: java.time.LocalDate, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
                  locale: java.util.Locale = java.util.Locale.getDefault()): String? {
    if (at <= 0) return null
    val ms = if (at < 100_000_000_000L) at * 1000 else at
    return "queued ${rowTime(ms, today, zone, locale)}"
}

/**
 * What a send waiting for a connection says in the queue: its text, its
 * images if any, and that it waits; one too large to be kept across a
 * restart says that too.
 */
fun offlineLabel(s: io.nisfeb.reins.reins.TurnSend): String {
    val n = s.images.size
    val base = when (n) {
        0 -> s.text
        1 -> if (s.text.isEmpty()) "1 image" else "${s.text} · 1 image"
        else -> if (s.text.isEmpty()) "$n images" else "${s.text} · $n images"
    }
    return if (s.persists()) "$base · waiting for connection" else "$base · waiting for connection (lost if the app closes)"
}

/**
 * A queued message's menu takes no focus, so the composer keeps it and
 * the keyboard stays up: taken away, it would drop and the chips would
 * jump down under the finger, then come back after the tap.
 */
private val QUEUE_MENU = androidx.compose.ui.window.PopupProperties(focusable = false)

/**
 * The session's queued messages, oldest first, under the status line: tap one to edit it in place; its menu moves it, reads it
 * aloud, sends it now or deletes it. Each change goes to our ship, which every client follows.
 * After them, the sends waiting here for the connection ([outbox]), in
 * their order: edited or deleted here alone, as nothing has gone yet.
 */
@Composable
private fun QueueRows(
    queued: List<io.nisfeb.reins.reins.QueuedMsg>,
    onEdit: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onNow: (String) -> Unit,
    today: java.time.LocalDate,
    outbox: List<io.nisfeb.reins.reins.TurnSend> = emptyList(),
    onEditOffline: (Long, String) -> Unit = { _, _ -> },
    onDeleteOffline: (Long) -> Unit = {},
) {
    var editing by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    // a message waiting its turn can be heard before it goes
    val speech = LocalSpeech.current?.takeIf { it.available }
    Column(modifier = Modifier.fillMaxWidth().testTag("queue")) {
        queued.forEachIndexed { i, m ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (m.sending) {
                    // handed to its host: no longer changed from here
                    Text(
                        "${queuedLabel(m)} · sending…", color = TermDim, style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                    )
                } else if (editing == m.id) {
                    BasicTextField(
                        value = draft, onValueChange = { draft = it },
                        modifier = Modifier.weight(1f),
                        textStyle = MaterialTheme.typography.bodySmall.copy(color = TermBright),
                        cursorBrush = SolidColor(TermAccent), maxLines = 6,
                    )
                    TextButton(onClick = { editing = null; if (draft.isNotBlank() && draft != m.text) onEdit(m.id, draft) }) {
                        Text("Save", color = TermAccent)
                    }
                    TextButton(onClick = { editing = null }) { Text("Cancel", color = TermDim) }
                } else {
                    Text(
                        queuedLabel(m), color = if (m.held) TermWarn else TermDim, style = MaterialTheme.typography.bodySmall, maxLines = 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable { editing = m.id; draft = m.text }
                            .padding(vertical = 4.dp),
                    )
                    queuedAtLabel(m.at, today)?.let {
                        RowTime(it, TermDim)
                    }
                    var menu by remember(m.id) { mutableStateOf(false) }
                    Box {
                        SmallIcon(MoreVertGlyph, "Queued message ${i + 1} menu", { menu = true })
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, properties = QUEUE_MENU) {
                            if (i > 0) DropdownMenuItem(text = { Text("Move up") }, onClick = { menu = false; onMove(m.id, i - 1) })
                            if (i < queued.size - 1) DropdownMenuItem(text = { Text("Move down") }, onClick = { menu = false; onMove(m.id, i + 1) })
                            speech?.let { sp -> DropdownMenuItem(text = { Text("Read aloud") }, onClick = { menu = false; sp.speak(speechText(m.text)) }) }
                            DropdownMenuItem(text = { Text("Send now") }, onClick = { menu = false; onNow(m.id) })
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete(m.id) })
                        }
                    }
                }
            }
        }
        outbox.forEachIndexed { i, s ->
            val key = "offline:${s.id}"
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (editing == key) {
                    BasicTextField(
                        value = draft, onValueChange = { draft = it },
                        modifier = Modifier.weight(1f),
                        textStyle = MaterialTheme.typography.bodySmall.copy(color = TermBright),
                        cursorBrush = SolidColor(TermAccent), maxLines = 6,
                    )
                    TextButton(onClick = { editing = null; if (draft.isNotBlank() && draft != s.text) onEditOffline(s.id, draft) }) {
                        Text("Save", color = TermAccent)
                    }
                    TextButton(onClick = { editing = null }) { Text("Cancel", color = TermDim) }
                } else {
                    Text(
                        offlineLabel(s), color = TermDim, style = MaterialTheme.typography.bodySmall, maxLines = 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable { editing = key; draft = s.text }
                            .padding(vertical = 4.dp),
                    )
                    var menu by remember(key) { mutableStateOf(false) }
                    Box {
                        SmallIcon(MoreVertGlyph, "Waiting message ${i + 1} menu", { menu = true })
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, properties = QUEUE_MENU) {
                            speech?.let { sp -> DropdownMenuItem(text = { Text("Read aloud") }, onClick = { menu = false; sp.speak(speechText(s.text)) }) }
                            DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDeleteOffline(s.id) })
                        }
                    }
                }
            }
        }
    }
}

/** A small image, or a dim placeholder when it cannot be decoded. */
@Composable
private fun Thumb(img: PendingImage, sizeDp: Int, label: String) {
    val bmp = remember(img) { decodeThumbnail(img.bytes) }
    val mod = Modifier.size(sizeDp.dp).clip(CornerSoft).semantics { contentDescription = label }
    if (bmp != null) Image(bmp, contentDescription = label, modifier = mod, contentScale = ContentScale.Crop)
    else Box(mod.background(TermLine))
}

/** Under a user turn: the local thumbnails, or `[N images]` when this client has none (sent elsewhere). */
@Composable
private fun SentThumbs(thumbs: List<PendingImage>, count: Int) {
    if (count == 0) return
    if (thumbs.isEmpty()) {
        DimLine("[$count image${if (count == 1) "" else "s"}]")
        return
    }
    Row(modifier = Modifier.padding(start = 16.dp, top = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        thumbs.forEachIndexed { i, img -> Thumb(img, 36, "Sent image ${i + 1}") }
    }
}

/** One button per option the agent's question offers; a tap sends that option as a turn. */
@Composable
private fun QuickReplies(options: List<String>, onPick: (String) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { o ->
            OutlinedButton(onClick = { onPick(o) }) {
                Text(if (o.length > 40) o.take(39) + "…" else o, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** An AskUserQuestion this harness takes answers for: shown as a question card. */
private fun isQuestion(req: SessionEvent.PermissionRequest): Boolean =
    req.tool == "AskUserQuestion" && canAnswer(req.reqId) && parseQuestions(req.input) != null

/**
 * The open permission prompt, a card: its question, then the command,
 * note, fields, diff or a collapsed preview, where it runs, and the answers.
 * An AskUserQuestion the harness takes answers for is a question card.
 */
@Composable
private fun AskLine(
    req: SessionEvent.PermissionRequest, prompt: ToolPrompt, onAnswer: (String, Boolean) -> Unit,
    machine: String = "", cwd: String = "", narrow: Boolean = false,
) {
    if (isQuestion(req)) return QuestionCard(req, parseQuestions(req.input)!!, onAnswer)
    var always by remember(req.reqId) { mutableStateOf(false) }
    if (always) AlertDialog(
        onDismissRequest = { always = false },
        title = { Text("Always allow this?") },
        text = { Text("Requests like this one will run without asking you again.") },
        confirmButton = { Button(onClick = { always = false; onAnswer(alwaysAnswer(req.reqId), true) }) { Text("Always allow") } },
        dismissButton = { TextButton(onClick = { always = false }) { Text("Cancel") } },
    )
    Panel(Modifier.padding(vertical = 4.dp), tone = StatusTone.Attention) {
        Text(askTitle(req.tool, prompt, machine), color = TermBright, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        PromptBody(prompt)
        if (cwd.isNotBlank()) Text("In ${homePath(cwd)}", Modifier.padding(top = 6.dp), color = TermDim, style = MaterialTheme.typography.bodySmall)
        DisableSelection {
            val alwaysButton: @Composable () -> Unit = {
                if (canAllowAlways(req.reqId)) TextButton(onClick = { always = true }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Always allow…") }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!narrow) alwaysButton()
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = { onAnswer(req.reqId, false) }) { Text("Deny") }
                Button(onClick = { onAnswer(req.reqId, true) }) { Text("Allow") }
            }
            if (narrow) alwaysButton()
            if (isAltKeyShortcutSupported) Text("Alt+D denies, Alt+A allows", Modifier.align(Alignment.End).padding(top = 4.dp),
                color = TermDim, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** A request as a question: "Run this command on zod?", "Edit App.kt?". */
internal fun askTitle(tool: String, prompt: ToolPrompt, machine: String): String =
    if (tool == "Bash") "Run this command" + (if (machine.isBlank()) "?" else " on $machine?") else prompt.title.removeSuffix("?") + "?"

/** A path with the user's home as ~. */
internal fun homePath(path: String): String = path.replace(Regex("^/(?:home|Users)/[^/]+"), "~")

@Composable
private fun PromptBody(prompt: ToolPrompt) {
    Column(modifier = Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        prompt.code?.let { MonoBox(it) }
        prompt.note?.let { Text(it, color = TermDim, style = MaterialTheme.typography.bodySmall) }
        prompt.lines.forEach { Text(it, color = TermFg, style = MaterialTheme.typography.bodySmall.mono()) }
        prompt.diff?.takeIf { it.isNotEmpty() }?.let { DiffView(it, prompt.diffTruncated) }
        prompt.preview?.takeIf { it.isNotEmpty() }?.let { p ->
            var open by remember(p) { mutableStateOf(false) }
            Text(if (open) "Hide content" else "Show content", color = TermAccent, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.clickable { open = !open })
            if (open) Text(p, color = TermFg, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
    }
}

/**
 * AskUserQuestion as questions: each with its header chip, its text, one
 * choice per option (checkboxes for a multi-select) with its description,
 * and an Other field. Submit allows with the answers; Skip denies.
 */
@Composable
private fun QuestionCard(req: SessionEvent.PermissionRequest, questions: List<Question>, onAnswer: (String, Boolean) -> Unit) {
    val picked = remember(req.reqId) { mutableStateListOf<Set<String>>().apply { repeat(questions.size) { add(emptySet()) } } }
    val other = remember(req.reqId) { mutableStateListOf<String>().apply { repeat(questions.size) { add("") } } }
    val answers = questions.mapIndexed { i, q -> answerFor(q, picked[i], other[i]) }
    val encoded = if (answers.all { it != null }) answersReqId(req.reqId,
        questions.mapIndexed { i, q -> q.question to answers[i]!! }.toMap()) else null
    DisableSelection {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            questions.forEachIndexed { i, q ->
                Column {
                    if (q.header.isNotBlank()) {
                        Surface(color = TermPanel, shape = CornerSoft) {
                            Text(q.header, color = TermAccent, style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                    }
                    Text(q.question, color = TermBright, style = MaterialTheme.typography.bodyMedium)
                    q.options.forEach { op ->
                        val on = op.label in picked[i]
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                picked[i] = if (q.multiSelect) (if (on) picked[i] - op.label else picked[i] + op.label)
                                    else setOf(op.label)
                            }.padding(vertical = 2.dp),
                        ) {
                            Text(if (q.multiSelect) (if (on) "[x] " else "[ ] ") else (if (on) "(•) " else "( ) "),
                                color = TermAccent, style = MaterialTheme.typography.bodyMedium.mono())
                            Column {
                                Text(op.label, color = TermFg, style = MaterialTheme.typography.bodyMedium)
                                if (op.description.isNotBlank()) {
                                    Text(op.description, color = TermDim, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    BasicTextField(
                        value = other[i], onValueChange = { other[i] = it },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = TermBright),
                        cursorBrush = SolidColor(TermAccent),
                        modifier = Modifier.fillMaxWidth().background(TermPanel, CornerSoft)
                            .semantics { contentDescription = "Other" }.padding(6.dp),
                        decorationBox = { inner ->
                            Box {
                                if (other[i].isEmpty()) Text("Other…", color = TermDim, style = MaterialTheme.typography.bodyMedium)
                                inner()
                            }
                        },
                    )
                }
            }
            // the answers would not fit the 8 KB a reqId may carry
            if (answers.all { it != null } && encoded == null) {
                Text("answers are over the 8 KB limit; shorten the Other text", color = TermWarn,
                    style = MaterialTheme.typography.bodySmall)
            }
            Row {
                TextButton(onClick = { encoded?.let { onAnswer(it, true) } }, enabled = encoded != null) {
                    Text("Submit", color = if (encoded != null) TermAccent else TermDim)
                }
                TextButton(onClick = { onAnswer(req.reqId, false) }) { Text("Skip", color = TermWarn) }
            }
        }
    }
}

@Composable
private fun EventLine(
    event: SessionEvent,
    thumbs: List<PendingImage> = emptyList(),
    results: Map<String, OutputContent.ToolResult> = emptyMap(),
    cwd: String = "",
    expanded: Set<String> = emptySet(),
    onToggleTool: (String) -> Unit = {},
    /** A user turn's time, shown in its band; other rows take theirs from [TimedRow]. */
    time: String? = null,
    /** A tool call by itself, not in a run of them. */
    alone: Boolean = false,
    /** What a user turn's menu offers besides copying. */
    actions: List<Pair<String, () -> Unit>> = emptyList(),
) {
    when (event) {
        is SessionEvent.Output -> when (val c = event.content) {
            is OutputContent.User -> MessageRow(rawCopyItems(c.text), actions = actions) {
                UserTurnBand(time) {
                    Text(LocalSearchMark.current.mark(userTurnText(c.text, terminalPalette(MaterialTheme.colorScheme))),
                        style = MaterialTheme.typography.bodyLarge)
                    SentThumbs(thumbs, c.images)
                }
            }
            is OutputContent.Text -> {
                val speech = LocalSpeech.current?.takeIf { it.available }
                val share = LocalShareOut.current
                MessageRow(markdownCopyItems(c.text),
                    actions = listOfNotNull(
                        speech?.let { s -> "Read aloud" to { s.speak(speechText(c.text)) } },
                        share?.let { sh -> "Share" to { sh.share("reins", c.text) } },
                    )) {
                    MarkdownText(c.text)
                }
            }
            is OutputContent.ToolUse -> MessageRow(listOf("Copy" to "${c.name}: ${c.input}")) {
                DimLine(toolSentence(c.name, c.input))
            }
            is OutputContent.Tool -> ToolLine(c, results[c.id], c.id in expanded, cwd, alone) { onToggleTool(c.id) }
            // a result whose call is not in the log
            is OutputContent.ToolResult -> MessageRow(listOf("Copy" to c.text)) {
                DimLine("${c.text.lineSequence().firstOrNull().orEmpty()}")
            }
            is OutputContent.Usage -> {}
            is OutputContent.Subagent -> SubagentLine(c)
            is OutputContent.Review -> ReviewCard(c)
            is OutputContent.Mode -> DimLine("Mode: ${modeLabel(c.mode)}")
            is OutputContent.Model -> DimLine("Model: ${modelLabel(c.model)}")
            is OutputContent.Note -> if (c.action == "override-cap") {
                val sendTurn = LocalSendTurn.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { DimLine("${c.text}") }
                    TextButton(onClick = { sendTurn?.invoke("/override-cap") }) { Text("Override cap", color = TermAccent) }
                }
            } else DimLine("${c.text}")
            is OutputContent.Raw -> MessageRow(listOf("Copy" to c.json)) { DimLine("${c.json}") }
            is OutputContent.Shell -> MessageRow(listOf("Copy" to c.text)) {
                Text(c.text.removeSuffix("\n"), style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
            }
            is OutputContent.Commands -> {} // feeds the slash menu
            is OutputContent.Turn -> {}     // the turn state, shown in the list and details
            is OutputContent.Spend -> {}    // the desk's spend total
            is OutputContent.Label -> {}    // the session's label, shown as its title
            is OutputContent.Checkpoint, is OutputContent.RewindPreview, is OutputContent.Rewound -> {} // the rewind dialog's
        }
        is SessionEvent.Status -> if (!io.nisfeb.reins.reins.isSignalStatus(event)) DimLine("${event.detail.ifBlank { event.status }}")
        is SessionEvent.PermissionRequest -> DimLine("Asked: ${toolPrompt(event.tool, event.input, cwd).title}")
        is SessionEvent.Unknown -> DimLine("unknown event")
    }
}

/** A run of tool calls as one line, "Read 2 files, searched twice", over the calls themselves; one call alone is just its own line. */
@Composable
private fun ToolsLine(line: Line.Tools, results: Map<String, OutputContent.ToolResult>, cwd: String, expanded: Set<String>, onToggle: (String) -> Unit) {
    @Composable fun call(e: Line.Event, alone: Boolean = false) = EventLine(e.event, results = results, cwd = cwd, expanded = expanded, onToggleTool = onToggle, alone = alone)
    if (line.calls.size == 1) return call(line.calls.first(), alone = true)
    val key = line.key.toString()
    val open = key in expanded
    val summary = remember(line.calls) {
        toolsSummary(line.calls.map { e -> when (val c = e.content) {
            is OutputContent.Tool -> c.name to c.input
            is OutputContent.ToolUse -> c.name to c.input
            else -> "" to ""
        } })
    }
    val failed = line.calls.count { e -> (e.content as? OutputContent.Tool)?.let { results[it.id]?.ok } == false }
    Column(Modifier.fillMaxWidth()) {
        FoldRow(open, summary, if (failed > 0) "$failed failed" else null) { onToggle(key) }
        if (open) Column(Modifier.padding(start = 20.dp)) { line.calls.forEach { call(it) } }
    }
}

/** A dim line behind a chevron; [warn] follows it in the warning colour. */
@Composable
private fun FoldRow(open: Boolean, text: String, warn: String? = null, color: Color = TermDim, onClick: () -> Unit) {
    val search = LocalSearchMark.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = if (isDesktopWorkspace) 2.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.compose.material3.Icon(if (open) ChevronDownGlyph else ChevronRightGlyph, null, Modifier.size(16.dp), tint = TermDim)
        Text(search.mark(AnnotatedString(text)), Modifier.weight(1f, fill = false), color = color, style = MaterialTheme.typography.bodySmall,
            maxLines = if (open) 6 else 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        warn?.let { Text(it, color = TermWarn, style = MaterialTheme.typography.bodySmall) }
    }
}

/**
 * A tool call as one dim sentence, folded. A press opens its diff
 * (Edit/MultiEdit/Write) or its result; a failed one shows in the
 * warning colour. A short change [alone] between words is shown as it
 * is, and a press folds it.
 */
@Composable
private fun ToolLine(tool: OutputContent.Tool, result: OutputContent.ToolResult?, toggled: Boolean, cwd: String, alone: Boolean, onToggle: () -> Unit) {
    val search = LocalSearchMark.current
    val diff = result?.diff ?: tool.diff
    val diffCut = if (result?.diff != null) result.diffTruncated else tool.diffTruncated
    val shown = alone && result?.ok != false && diff != null && remember(diff) { diffLines(diff).size <= SHOWN_DIFF_LINES }
    val open = toggled != shown
    val copy = listOf("Copy" to "${tool.name}: ${tool.input}") +
        (result?.let { listOf("Copy result" to it.text) } ?: emptyList())
    MessageRow(copy) {
        if (shown && open) return@MessageRow DiffView(diff!!, diffCut, toolInputMap(tool.input)["file_path"]?.let { relPath(it, cwd) }, onToggle)
        Column(modifier = Modifier.fillMaxWidth()) {
            FoldRow(open, toolSentence(tool.name, tool.input), color = if (result?.ok == false) TermWarn else TermDim, onClick = onToggle)
            // a search's hits inside the collapsed result: counted, a tap away
            if (!open && search != null) {
                val inside = hitCount(toolResultText(result, tool), search.query)
                if (inside > 0) Text("$inside hit${if (inside == 1) "" else "s"} inside: tap to open", color = TermAccent,
                    style = MaterialTheme.typography.labelSmall, modifier = Modifier.clickable(onClick = onToggle).padding(start = 20.dp))
            }
            if (open) {
                Column(modifier = Modifier.padding(start = 20.dp, top = 2.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // the whole command, which the line above may have cut
                    toolInputMap(tool.input)["command"]?.let { MonoBox(it) }
                    if (diff != null) DiffView(diff, diffCut, toolInputMap(tool.input)["file_path"]?.let { relPath(it, cwd) })
                    if (result != null && (diff == null || !result.ok)) {
                        Text(search.mark(AnnotatedString(result.text)), color = if (result.ok) TermFg else TermWarn,
                            style = MaterialTheme.typography.bodySmall.mono())
                        if (result.truncated) DimLine("… truncated")
                    }
                    if (diff == null && result == null) DimLine("(no result yet)")
                }
            }
        }
    }
}

/**
 * A user turn, set apart from the agent's words: a filled block with a
 * 3 dp accent edge on its left. Every turn is one, from this device or another.
 */
@Composable
private fun UserTurnBand(time: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val p = terminalPalette(MaterialTheme.colorScheme)
    Row(
        Modifier.padding(vertical = 8.dp).testTag("userTurn").height(IntrinsicSize.Min).clip(Radii.md).background(p.userBand),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(p.userAccent))
        Column(Modifier.weight(1f).padding(start = 11.dp, end = if (time == null) 12.dp else 0.dp, top = 8.dp, bottom = 8.dp),
            content = content)
        time?.let { RowTime(it, p.userDim, Modifier.padding(top = 9.dp, end = 12.dp)) }
    }
}

/** Whether [e] is a user turn, which shows its time in its own band. */
private fun isUserTurn(e: SessionEvent): Boolean = (e as? SessionEvent.Output)?.content is OutputContent.User

/**
 * A row's time, from [rowTime]; on a narrow screen a date goes over the
 * time, so the gutter stays as narrow as the time alone.
 */
private fun rowTimeLabel(ms: Long, today: java.time.LocalDate, narrow: Boolean): String {
    val t = rowTime(ms, today)
    if (!narrow) return t
    val cut = t.lastIndexOf(' ')
    return if (cut < 0) t else t.substring(0, cut) + "\n" + t.substring(cut + 1)
}

/**
 * [content] with [time] small and dim at its right, level with its first
 * line; just [content] when there is no time. The time is kept out of
 * selection, so a copied drag holds only the transcript.
 */
@Composable
private fun TimedRow(time: String?, content: @Composable () -> Unit) {
    if (time == null) return content()
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f)) { content() }
        RowTime(time, TermDim, Modifier.padding(top = 2.dp))
    }
}

/** A row's time: label size, unselectable, never wrapped mid-time. */
@Composable
private fun RowTime(time: String, color: Color, modifier: Modifier = Modifier) {
    DisableSelection {
        Text(time, color = color, style = MaterialTheme.typography.labelSmall, softWrap = false,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = modifier.padding(start = 6.dp).testTag("rowTime"))
    }
}

/** The user's words; [note] after, dim. */
private fun userTurnText(text: String, p: TerminalPalette, note: String? = null, noteColor: Color = p.userDim) =
    androidx.compose.ui.text.buildAnnotatedString {
        withStyle(androidx.compose.ui.text.SpanStyle(color = p.userText)) { append(text) }
        note?.let { withStyle(androidx.compose.ui.text.SpanStyle(color = noteColor)) { append("  $it") } }
    }

/** A peer review's round: its headline, then its findings; Stop while it runs. */
@Composable
private fun ReviewCard(r: OutputContent.Review) {
    val body = remember(r) { reviewMarkdown(r) }
    val sendTurn = LocalSendTurn.current
    MessageRow(listOf("Copy" to listOf(reviewLine(r), body).filter { it.isNotBlank() }.joinToString("\n\n"))) {
        Column(modifier = Modifier.fillMaxWidth().testTag("review-card")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(reviewLine(r), color = when (r.status) { "pass" -> TermAccent; "cap", "failed" -> TermWarn; else -> TermDim },
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                if (LocalLiveReview.current == (r.id to r.round)) {
                    TextButton(onClick = { sendTurn?.invoke("/review stop") }) { Text("Stop review", color = TermAccent) }
                }
            }
            if (body.isNotBlank()) Box(Modifier.padding(start = 16.dp)) { MarkdownText(body) }
        }
    }
}

/** A finished subagent: one line; a tap shows its summary when it sent one. */
@Composable
private fun SubagentLine(a: OutputContent.Subagent) {
    var open by remember(a.id) { mutableStateOf(false) }
    MessageRow(listOfNotNull("Copy" to subagentLine(a), a.summary?.let { "Copy summary" to it })) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(subagentLine(a), color = if (a.status == "done") TermDim else TermWarn,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().clickable(enabled = a.summary != null) { open = !open })
            if (open) a.summary?.let { Box(Modifier.padding(start = 16.dp)) { MarkdownText(it) } }
        }
    }
}

/** A change this short is shown where it was made; a longer one is a press away. */
private const val SHOWN_DIFF_LINES = 24

/** A unified diff as a card: its file and counts, then its lines as the Changes panel shows them. */
@Composable
private fun DiffView(diff: String, truncated: Boolean, path: String? = null, onFold: (() -> Unit)? = null) {
    val lines = remember(diff) { diffLines(diff) }
    val scheme = MaterialTheme.colorScheme
    val p = remember(scheme) { terminalPalette(scheme) }
    val count = remember(diff) { diffCount(diff) }
    Panel(Modifier.padding(vertical = 6.dp), padding = false) {
        Row((if (onFold == null) Modifier else Modifier.clickable(onClickLabel = "Fold", onClick = onFold)).fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(path.orEmpty(), Modifier.weight(1f), color = p.fg, style = MaterialTheme.typography.bodySmall.mono(),
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.StartEllipsis)
            Text("+${count.added}", color = p.add, style = MaterialTheme.typography.labelMedium)
            Text("-${count.removed}", color = p.remove, style = MaterialTheme.typography.labelMedium)
        }
        androidx.compose.material3.HorizontalDivider(color = scheme.outlineVariant)
        lines.forEach { DiffLineText(it, p, Modifier.fillMaxWidth()) }
        if (truncated) Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { DimLine("… diff truncated") }
    }
}

@Composable
private fun DimLine(text: String) {
    Text(LocalSearchMark.current.mark(AnnotatedString(text)), color = TermDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
}

/** The agents whose sessions take a permission mode switch. */
private val MODE_AGENTS = setOf("claude-code", "antigravity")

/**
 * The session's permission mode, offered for every session of an agent
 * with modes. [mode] is the last reported one, null when none is in view
 * (it then reads "Mode"); the chip follows what the agent reports back.
 */
@Composable
private fun ModeChip(mode: String?, onSetMode: (String) -> Unit) =
    PickChip(mode?.let(::modeLabel) ?: "Mode", "Permission mode", PERMISSION_MODES, mode, onSetMode)

/** What the header's one menu holds: the pane, search on a phone, reading replies aloud, the details, and ending it. */
@Composable
private fun SessionMenu(
    onSearch: (() -> Unit)?,
    reading: Boolean, onReading: ((Boolean) -> Unit)?,
    onDetails: (() -> Unit)?, onResume: (() -> Unit)?, onEnd: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    fun pick(act: () -> Unit): () -> Unit = { open = false; act() }
    val pane = LocalPaneBar.current
    Box {
        SmallIcon(MoreHorizGlyph, "Session menu", { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            pane?.let { p ->
                MenuRow("Open another beside it", SplitRightGlyph, onClick = pick { p.onSplit(SplitDir.Vertical) })
                MenuRow("Open another below it", SplitDownGlyph, onClick = pick { p.onSplit(SplitDir.Horizontal) })
                if (p.split) MenuRow(if (p.filled) "Show the other panes" else "Fill the window", SidebarGlyph, onClick = pick(p.onFill))
            }
            onSearch?.let { MenuRow("Search in this session", SearchGlyph, onClick = pick(it)) }
            onReading?.let { set -> MenuRow("Read replies aloud: ${if (reading) "on" else "off"}", SpeakerGlyph, onClick = pick { set(!reading) }) }
            onDetails?.let { MenuRow("Details", InfoGlyph, onClick = pick(it)) }
            onResume?.let { MenuRow("Resume", RefreshGlyph, onClick = pick(it)) }
            PanelDivider()
            MenuRow("End session", StopGlyph, error = true, onClick = pick(onEnd))
        }
    }
}

/** A quiet word with a chevron, opening [choices]; the one in use carries the accent. */
@Composable
private fun PickChip(text: String, name: String, choices: List<Pair<String, String>>, current: String?, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(Radii.md).clickable { open = true }.semantics { contentDescription = name }
                .heightIn(min = if (LocalTouchTargets.current) TOUCH_TARGET else 32.dp).padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OneLine(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.material3.Icon(ChevronDownGlyph, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label, color = if (value == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                    onClick = { open = false; if (value != current) onPick(value) })
            }
        }
    }
}

/** The session's model; picking another switches it, or sends "/model <alias>". */
@Composable
private fun ModelChip(model: String, onPick: (String) -> Unit) = PickChip(modelLabel(model), "Model", sessionModels(), model, onPick)

/** The user's own words: both items copy exactly what was typed. */
private fun rawCopyItems(text: String): List<Pair<String, String>> =
    listOf("Copy text" to text, "Copy as Markdown" to text)

/** "Copy text" gives the flattened text, "Copy as Markdown" the source. */
private fun markdownCopyItems(md: String): List<Pair<String, String>> =
    listOf("Copy text" to markdownToPlainText(md), "Copy as Markdown" to md)

/**
 * A transcript row with a whole-message copy menu, after talon's
 * DmChatScreen.MessageRow. [items] pairs a menu label with the text that
 * item puts on the clipboard. Android opens the menu with a tap on the
 * row. Desktop opens it with a right-click or the hover "⋯", and leaves
 * left-drag to the transcript's SelectionContainer.
 */
@Composable
private fun MessageRow(
    items: List<Pair<String, String>>,
    /** Menu items that do something other than copy, e.g. "Read aloud". */
    actions: List<Pair<String, () -> Unit>> = emptyList(),
    content: @Composable () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var menuOpen by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .hoverable(interactionSource)
            .background(
                when {
                    menuOpen -> MaterialTheme.colorScheme.primaryFixed.copy(alpha = 0.12f)
                    hovered -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                    else -> Color.Transparent
                },
                CornerSoft,
            )
            // Touch only. On desktop a row clickable would swallow the
            // left-drag that text selection needs.
            .then(if (isTapToOpenMenuSupported) Modifier.clickable { menuOpen = true } else Modifier)
            .onSecondaryClick { menuOpen = true },
    ) {
        Box(modifier = Modifier.weight(1f)) {
            content()
            // The popup inherits the transcript's SelectionContainer.
            // Without DisableSelection a click on an item starts a text
            // selection across two layout trees and crashes.
            DisableSelection {
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    items.forEach { (label, text) ->
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = {
                                clipboard.setText(AnnotatedString(text))
                                menuOpen = false
                            },
                        )
                    }
                    actions.forEach { (label, act) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { menuOpen = false; act() })
                    }
                }
            }
        }
        // Desktop: a hover "⋯" in its own slot beside the message, kept out
        // of selection. The SelectionContainer eats a right-click over the
        // text, so this is the reliable way in. Alpha-toggled so the slot
        // never shifts.
        if (!isTapToOpenMenuSupported) {
            DisableSelection {
                Text(
                    "⋯",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.Top)
                        .alpha(if (hovered || menuOpen) 1f else 0f)
                        .semantics { contentDescription = "Message actions" }
                        .clip(CornerSoft)
                        .clickable { menuOpen = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}


/** The models a session's menus offer: its agent's ([LocalSessionModels]), else Claude's. */
val LocalSessionModels = androidx.compose.runtime.staticCompositionLocalOf<List<Pair<String, String>>?> { null }

@Composable
private fun sessionModels(): List<Pair<String, String>> = LocalSessionModels.current ?: MODELS
