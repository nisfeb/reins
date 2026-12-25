package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.canRemove
import io.nisfeb.reins.reins.restartLabel
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import io.nisfeb.reins.reins.CLEARABLE_STATUSES
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.alpha
import io.nisfeb.reins.reins.placeOf
import io.nisfeb.reins.ui.theme.toneFill
import kotlinx.coroutines.delay
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.groupSessions
import io.nisfeb.reins.reins.isGeneral
import io.nisfeb.reins.reins.isWorking
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.sessionSummaryTitle
import io.nisfeb.reins.reins.shortShip
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import io.nisfeb.reins.reins.RowStatus
import io.nisfeb.reins.reins.SidebarGrouping
import io.nisfeb.reins.reins.StatusGroup
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.TurnState
import io.nisfeb.reins.reins.endIdleConfirmText
import io.nisfeb.reins.reins.endableIdleSessions
import io.nisfeb.reins.reins.isEndableIdle
import io.nisfeb.reins.reins.isSystemSession
import io.nisfeb.reins.reins.rowStatus
import io.nisfeb.reins.reins.sidebarSections
import io.nisfeb.reins.ui.theme.LocalDesign
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.RowDensity
import io.nisfeb.reins.ui.theme.tint
import io.nisfeb.reins.ui.theme.toneColor

/**
 * Every session the ship knows, live then finished, newest activity first,
 * with a search box. A finished row's actions (its "⋯", or a swipe on
 * Android) clear it, with five seconds to undo before [onClear], or
 * restart it ([onRestart]); "Clear finished" asks, then [onClearFinished].
 * When [onEndIdle] is set, "End idle" asks, then ends unstarred idle sessions.
 */
@Composable
fun SessionsList(
    sessions: List<SessionSummary>,
    onOpen: (SessionSummary) -> Unit,
    onClear: (SessionSummary) -> Unit = {},
    onClearFinished: () -> Unit = {},
    onRestart: (SessionSummary) -> Unit = {},
    /** End a single running session from its row menu; null hides the action. */
    onEndSession: ((SessionSummary) -> Unit)? = null,
    /** Bulk-end idle sessions after confirmation; null hides "End idle" actions. */
    onEndIdle: ((List<SessionSummary>) -> Unit)? = null,
    /** A live session's last couple of output lines, for the row's subtext (desktop). */
    preview: (Sid) -> String? = { null },
    /** What a working session's turn is doing right now (P1), shown on its row; null when idle/unknown. */
    activity: (Sid) -> String? = { null },
    /** Whether a session is waiting on the user (a pending permission): a solid accent border. */
    waiting: (Sid) -> Boolean = { false },
    /** Whether an idle session has a result you have not seen: it leads Idle, marked. */
    unread: (SessionSummary) -> Boolean = { false },
    /** Whether a session is starred/bookmarked: pinned near the top and kept out of Clear finished. */
    starred: (SessionSummary) -> Boolean = { it.starred },
    /** Toggle a session's star/bookmark; null hides star actions (for tests/read-only callers). */
    onToggleStar: ((SessionSummary) -> Unit)? = null,
    /** What a session wants from you, answered from its row ([askActions]); null shows its status line. */
    ask: (SessionSummary) -> RowAsk? = { null },
    askActions: AskActions = AskActions(),
    /** Whether rows only say what is asked, because the buttons are next to the list (the desktop's sessions page). */
    quietAsks: Boolean = false,
    /**
     * Desktop: full-text search across session transcripts. When non-null a
     * non-blank query also matches transcript content, with those extra hits
     * shown under the name matches. Null (phone) keeps the plain name filter.
     */
    search: ((String) -> List<SessionSearchHit>)? = null,
    /** Open (or focus) a transcript hit's session; the query clears after. */
    onOpenResult: (Sid) -> Unit = {},
    /** A request to pull keyboard focus to the search field (Ctrl+F). */
    searchFocus: FocusRequester? = null,
    /** Desktop: Shift+click opens a row's session in a new tab; null keeps every click [onOpen]. */
    onOpenInNewTab: ((SessionSummary) -> Unit)? = null,
    /** Now, in unix seconds; a test fixes it. */
    clock: () -> Long = { System.currentTimeMillis() / 1000 },
    /** Desktop: whether a session is open in a pane, which tints its row. */
    isOpen: (Sid) -> Boolean = { false },
    /** Desktop: the focused pane's session, whose row is marked most strongly. */
    focused: Sid? = null,
    /** More items for the filter menu (the phone's Refresh); call the given lambda to close it. */
    menuExtra: @Composable (close: () -> Unit) -> Unit = {},
    /**
     * What stands over the list, given the search field and the filter
     * button: side by side here, in the page's top bar on a phone.
     */
    header: @Composable (field: @Composable (Modifier) -> Unit, filter: @Composable () -> Unit) -> Unit = { field, filter ->
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            field(Modifier.weight(1f))
            filter()
        }
    },
) {
    // the sections folded away; what ended stays folded until asked for
    var folded by androidx.compose.runtime.saveable.rememberSaveable(saver = foldedSaver) { mutableStateOf(setOf(StatusGroup.Finished.label)) }
    var query by remember { mutableStateOf("") }
    // the group of projects shown; null is all. Kept across a rotation or a tab switch
    var groupPick by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    // cleared here, so gone at once; the ship forgets them after the undo window
    var hidden by remember { mutableStateOf(setOf<Sid>()) }
    var undoable by remember { mutableStateOf<SessionSummary?>(null) }
    var confirm by remember { mutableStateOf(false) }
    // idle sessions queued for bulk-end confirmation, paired with an optional scope label
    var confirmEndIdle by remember { mutableStateOf<Pair<Set<Sid>, String?>?>(null) }
    // a running row that is working, starred, Needs you, or unknown-turn, awaiting End confirmation
    var confirmEndRow by remember { mutableStateOf<SessionSummary?>(null) }
    // a live-but-unreachable session the user asked to remove, awaiting the warning
    var confirmRemove by remember { mutableStateOf<SessionSummary?>(null) }
    LaunchedEffect(undoable) {
        val s = undoable ?: return@LaunchedEffect
        delay(UNDO_MS)
        onClear(s)
        undoable = null
    }
    // leaving during the undo window clears at once, rather than dropping it
    val pendingClear by rememberUpdatedState(undoable)
    val clearNow by rememberUpdatedState(onClear)
    DisposableEffect(Unit) { onDispose { pendingClear?.let(clearNow) } }
    fun clear(s: SessionSummary) {
        undoable?.let { onClear(it) }   // a second clear lets the first go at once
        hidden = hidden + s.sid
        undoable = s
    }
    val shownSessions = sessions.filter { it.sid !in hidden }
    // work and personal apart: a chip per group of projects, when there are two or more
    val groups = io.nisfeb.reins.reins.sessionGroups(shownSessions)
    val group = groupPick?.takeIf { it in groups }
    val (live, allFinished) = groupSessions(shownSessions, query, group)
    val (starredFinished, finished) = allFinished.partition(starred)
    val now = clock()
    // transcript sessions that the name filter did not already surface, so one
    // session never shows twice; only when transcript search is wired and asked
    val transcriptHits = if (search != null && query.isNotBlank()) {
        val shown = (live + allFinished).map { it.sid }.toSet()
        remember(query, shown) { transcriptOnlyHits(search(query), shown) }
    } else emptyList()
    var grouping by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SidebarGrouping.Status) }
    val statusOf: (SessionSummary) -> RowStatus = { s -> rowStatus(s, waiting(s.sid), activity(s.sid), preview(s.sid), unread(s)) }
    val sections = sidebarSections(live, grouping, statusOf, starredFinished, starred)
    val endableIdle = if (onEndIdle != null) endableIdleSessions(live, waiting = waiting, starred = starred) else emptyList()
    val trimmedQuery = query.trim()
    val listScope = when {
        trimmedQuery.isNotEmpty() && group != null -> "in $group matching \"$trimmedQuery\""
        trimmedQuery.isNotEmpty() -> "matching \"$trimmedQuery\""
        group != null -> "in $group"
        else -> null
    }
    // a search looks inside the folded ones too
    fun shows(title: String) = trimmedQuery.isNotEmpty() || title !in folded
    @Composable
    fun Heading(title: String, count: Int, tone: StatusTone? = null, trailing: @Composable () -> Unit = {}) =
        SectionHeader(title, count, Modifier.clickable(onClickLabel = if (shows(title)) "Fold" else "Unfold") {
            folded = if (title in folded) folded - title else folded + title
        }, tone, open = shows(title), trailing = trailing)
    Box(Modifier.fillMaxSize()) {
      Column(Modifier.fillMaxSize()) {
        // one search box for everything: name filter and, on desktop, transcripts
        header(
            { m -> CompactSearchField(query, { query = it }, "Find a session", m, searchFocus) },
            {
                FilterButton(
                    grouping, { grouping = it }, groups, group, { groupPick = it },
                    endIdle = endableIdle.size, onEndIdle = { confirmEndIdle = endableIdle.map { it.sid }.toSet() to listScope },
                    clearable = finished.count { it.status in CLEARABLE_STATUSES }, onClearFinished = { confirm = true },
                    extra = menuExtra,
                )
            },
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp)) {
            if (sessions.isEmpty()) {
                item { Text("No sessions yet", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            sections.forEach { (title, ss) ->
                val sectionEndable = when {
                    // by status, the filter menu's "End idle" covers it
                    onEndIdle == null || title == "Starred" || grouping == SidebarGrouping.Status -> emptyList()
                    else -> endableIdleSessions(ss, waiting = waiting, starred = starred)
                }
                val sectionScope = when (grouping) {
                    SidebarGrouping.Status -> listScope
                    SidebarGrouping.Project -> if (trimmedQuery.isNotEmpty()) "in $title matching \"$trimmedQuery\"" else "in $title"
                    SidebarGrouping.Machine -> if (trimmedQuery.isNotEmpty()) "on $title matching \"$trimmedQuery\"" else "on $title"
                }
                item(key = "h$title") {
                    Heading(title, ss.size) {
                        if (sectionEndable.isNotEmpty()) {
                            val cd = sectionScope?.let { "End idle $it" } ?: "End idle"
                            Text(
                                "End idle",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clip(Radii.sm)
                                    .clickable(role = Role.Button) { confirmEndIdle = sectionEndable.map { it.sid }.toSet() to sectionScope }
                                    .semantics { contentDescription = cd }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                if (shows(title)) items(ss, key = { "l" + it.sid.key }) { s ->
                    val isStar = starred(s)
                    val isFin = statusOf(s).group == StatusGroup.Finished
                    val clearable = isFin && s.status in CLEARABLE_STATUSES
                    val canRestart = restartLabel(s.agentId, s.status) != null
                    val canEnd = !isFin && s.status == "running" && !isSystemSession(s.agentId) && onEndSession != null
                    val hasMenu = canRestart || clearable || (!isFin && s.canRemove()) || canEnd || onToggleStar != null
                    SessionRow(
                        s, now, onOpen, statusOf(s), open = isOpen(s.sid), focused = focused == s.sid,
                        onOpenInNewTab = onOpenInNewTab,
                        starred = isStar, ask = ask(s), askActions = askActions, quietAsk = quietAsks || focused == s.sid,
                        actions = if (!hasMenu) null else { open, close ->
                                RowActions(
                                    open, close,
                                    s,
                                    onRestart = { onRestart(s) },
                                    onClear = if (clearable) ({ clear(s) }) else null,
                                    onRemove = if (!isFin && s.canRemove()) ({ confirmRemove = s }) else null,
                                    onEnd = if (canEnd) ({
                                        if (isEndableIdle(s, waiting(s.sid), isStar)) onEndSession(s)
                                        else confirmEndRow = s
                                    }) else null,
                                    starred = isStar,
                                    onToggleStar = onToggleStar?.let { fn -> { fn(s) } },
                                )
                        },
                    )
                }
            }
            if (finished.isNotEmpty()) item(key = "hfinished") { Heading(StatusGroup.Finished.label, finished.size) }
            if (shows(StatusGroup.Finished.label)) items(finished, key = { "f" + it.sid.key }) { s ->
                val clearable = s.status in CLEARABLE_STATUSES
                Swipeable(enabled = isTapToOpenMenuSupported && clearable, onSwiped = { clear(s) }) {
                    SessionRow(
                        s, now, onOpen, statusOf(s), open = isOpen(s.sid), focused = focused == s.sid,
                        onOpenInNewTab = onOpenInNewTab,
                        actions = { open, close ->
                            RowActions(
                                open, close,
                                s,
                                onRestart = { onRestart(s) },
                                onClear = if (clearable) ({ clear(s) }) else null,
                                starred = false,
                                onToggleStar = onToggleStar?.let { fn -> { fn(s) } },
                            )
                        },
                    )
                }
            }
            // desktop: sessions matched only by their transcript, under the name
            // matches; tapping opens the session and clears the query
            if (transcriptHits.isNotEmpty()) item { SectionHeader("Matched in transcript", transcriptHits.size) }
            items(transcriptHits, key = { "t" + it.sid.key }) { h ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).clip(Radii.md)
                    .clickable { onOpenResult(h.sid); query = "" }.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(h.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(h.snippet, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
      }
      undoable?.let { s ->
        Surface(
            color = MaterialTheme.colorScheme.inverseSurface, shape = Radii.md, shadowElevation = 6.dp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
        ) {
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Cleared ${s.displayTitle()}", color = MaterialTheme.colorScheme.inverseOnSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                TextButton(onClick = { hidden = hidden - s.sid; undoable = null }) {
                    Text("Undo", color = MaterialTheme.colorScheme.inversePrimary)
                }
            }
        }
      }
    }
    confirmRemove?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            text = { Text("Remove ${s.displayTitle()}? ${shortShip(s.host)} is out of reach. If it comes back, this session won't reappear here.") },
            confirmButton = { TextButton(onClick = { confirmRemove = null; clear(s) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
    // Re-check against current state so a session that started working or
    // got starred while the dialog was open is never ended.
    val pendingEndIdle = confirmEndIdle
    val liveEndIdleTargets = if (pendingEndIdle != null) {
        val (targetSids, _) = pendingEndIdle
        endableIdleSessions(sessions.filter { it.sid in targetSids }, waiting = waiting, starred = starred)
    } else emptyList()
    LaunchedEffect(pendingEndIdle, liveEndIdleTargets.isEmpty()) {
        if (pendingEndIdle != null && liveEndIdleTargets.isEmpty()) confirmEndIdle = null
    }
    if (pendingEndIdle != null && liveEndIdleTargets.isNotEmpty()) {
        val (_, scope) = pendingEndIdle
        val unreadCount = liveEndIdleTargets.count(unread)
        AlertDialog(
            onDismissRequest = { confirmEndIdle = null },
            text = { Text(endIdleConfirmText(liveEndIdleTargets.size, unreadCount, scope)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmEndIdle = null
                    onEndIdle?.invoke(liveEndIdleTargets)
                }) { Text(if (liveEndIdleTargets.size == 1) "End" else "End all") }
            },
            dismissButton = { TextButton(onClick = { confirmEndIdle = null }) { Text("Cancel") } },
        )
    }
    confirmEndRow?.let { s ->
        val st = statusOf(s)
        val why = when {
            st.group == StatusGroup.NeedsYou -> "It is waiting for your attention."
            st.group == StatusGroup.Working -> "It is currently working."
            s.turn != TurnState.Idle -> "Its turn state is unknown and it may still be working."
            starred(s) -> "It is starred."
            else -> "It is still active."
        }
        AlertDialog(
            onDismissRequest = { confirmEndRow = null },
            text = { Text("End ${s.displayTitle()}? $why Its transcript stays in Finished.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmEndRow = null
                    onEndSession?.invoke(s)
                }) { Text("End") }
            },
            dismissButton = { TextButton(onClick = { confirmEndRow = null }) { Text("Cancel") } },
        )
    }
    if (confirm) {
        val clearable = finished.filter { it.status in CLEARABLE_STATUSES }
        val n = clearable.size
        AlertDialog(
            onDismissRequest = { confirm = false },
            text = { Text("Clear $n finished session${if (n == 1) "" else "s"}? Their logs are deleted.") },
            confirmButton = { TextButton(onClick = {
                confirm = false
                undoable?.let { onClear(it) }
                undoable = null
                hidden = hidden + clearable.map { it.sid }
                onClearFinished()
            }) { Text("Clear all") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}

/**
 * Transcript [hits] whose session isn't already shown by the name filter
 * ([shownSids] = the live + finished sids from [groupSessions]), so a session
 * never appears twice in the merged list. Order is preserved.
 */
fun transcriptOnlyHits(hits: List<SessionSearchHit>, shownSids: Set<Sid>): List<SessionSearchHit> =
    hits.filter { it.sid !in shownSids }

/** The undo window before a cleared session is forgotten on the ship. */
private const val UNDO_MS = 5_000L

/** A row's menu: Star/Unstar, End (running), Restart (or Start again), Clear, and Remove (unreachable). */
@Composable
private fun RowActions(
    open: Boolean,
    onClose: () -> Unit,
    s: SessionSummary,
    onRestart: () -> Unit,
    onClear: (() -> Unit)?,
    onRemove: (() -> Unit)? = null,
    onEnd: (() -> Unit)? = null,
    starred: Boolean = false,
    onToggleStar: (() -> Unit)? = null,
) {
    @Composable
    fun Item(label: String, act: () -> Unit) = DropdownMenuItem(text = { Text(label) }, onClick = { onClose(); act() })
    DropdownMenu(expanded = open, onDismissRequest = onClose) {
        onToggleStar?.let { Item(if (starred) "Unstar" else "Star", it) }
        onEnd?.let { Item("End", it) }
        restartLabel(s.agentId, s.status)?.let { Item(it, onRestart) }
        onClear?.let { Item("Clear", it) }
        onRemove?.let { Item("Remove", it) }
    }
}

private val foldedSaver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.MutableState<Set<String>>, ArrayList<String>>(
    save = { ArrayList(it.value) }, restore = { mutableStateOf(it.toSet()) })

/** How the list is grouped and what it shows, and the clean-ups that cover all of it. */
@Composable
private fun FilterButton(
    grouping: SidebarGrouping, onGrouping: (SidebarGrouping) -> Unit,
    groups: List<String>, group: String?, onGroup: (String?) -> Unit,
    endIdle: Int, onEndIdle: () -> Unit,
    clearable: Int, onClearFinished: () -> Unit,
    extra: @Composable (close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    @Composable
    fun Choice(label: String, chosen: Boolean, pick: () -> Unit) = DropdownMenuItem(
        text = { Text(label, color = if (chosen) colors.primary else colors.onSurface, fontWeight = if (chosen) FontWeight.SemiBold else null) },
        modifier = Modifier.semantics { selected = chosen }, onClick = { open = false; pick() })
    @Composable
    fun Heading(text: String) = Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    Box {
        IconTooltip("Filter and tidy") {
            androidx.compose.material3.IconButton({ open = true }, Modifier.semantics { contentDescription = "Filter and tidy" }) {
                androidx.compose.material3.Icon(FilterGlyph, null, Modifier.size(20.dp),
                    // a filter that hides sessions says so
                    tint = if (group != null) colors.primary else colors.onSurfaceVariant)
            }
        }
        DropdownMenu(open, { open = false }) {
            Heading("Group by")
            SidebarGrouping.entries.forEach { g -> Choice(g.label, grouping == g) { onGrouping(g) } }
            if (groups.isNotEmpty()) {
                androidx.compose.material3.HorizontalDivider(color = colors.outlineVariant)
                Heading("Show")
                Choice("All projects", group == null) { onGroup(null) }
                groups.forEach { g -> Choice(g, group == g) { onGroup(g) } }
            }
            if (endIdle > 0 || clearable > 0) androidx.compose.material3.HorizontalDivider(color = colors.outlineVariant)
            if (endIdle > 0) DropdownMenuItem(text = { Text("End idle ($endIdle)") }, onClick = { open = false; onEndIdle() })
            if (clearable > 0) DropdownMenuItem(text = { Text("Clear finished ($clearable)") }, onClick = { open = false; onClearFinished() })
            extra { open = false }
        }
    }
}

/** Android: swipe a finished row away to clear it. Desktop: as it is. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Swipeable(enabled: Boolean, onSwiped: () -> Unit, content: @Composable () -> Unit) {
    if (!enabled) return content()
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        if (v != SwipeToDismissBoxValue.Settled) onSwiped()
        v != SwipeToDismissBoxValue.Settled
    })
    SwipeToDismissBox(state, backgroundContent = {}) { content() }
}

/** The second line: project (or General), machine (short), account and mode, whichever are known. */
fun sessionDetails(s: SessionSummary, labelOf: (host: String, account: String) -> String = { _, a -> a }): String =
    listOf(
        s.project.ifBlank { if (s.isGeneral()) "General" else "" },
        shortShip(s.host),
        s.account.ifEmpty { null }?.let { labelOf(s.host, it) }.orEmpty(),
        s.mode.takeIf { it.isNotEmpty() }?.let(::modeLabel).orEmpty(),
        // a running session: whether a turn is in flight, when known
        s.turn?.takeIf { s.status in io.nisfeb.reins.reins.RUNNING_STATUSES }?.name?.lowercase().orEmpty(),
    )
        .filter { it.isNotEmpty() }
        .joinToString(" · ")

/** A session's mark: its status, or a solid dot for a result you have not read. */
@Composable
internal fun SessionMark(status: RowStatus, modifier: Modifier = Modifier) =
    Box(modifier.size(14.dp), contentAlignment = Alignment.Center) {
        if (status.unread) Box(Modifier.size(8.dp).background(toneFill(StatusTone.Working), CircleShape).semantics { contentDescription = "Unread" })
        else StatusDot(status.tone)
    }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(s: SessionSummary, now: Long, onOpen: (SessionSummary) -> Unit, status: RowStatus,
                       open: Boolean = false, focused: Boolean = false,
                       onOpenInNewTab: ((SessionSummary) -> Unit)? = null,
                       starred: Boolean = false,
                       ask: RowAsk? = null, askActions: AskActions = AskActions(),
                       /** Say what is asked in a line, without the buttons. */
                       quietAsk: Boolean = false,
                       /** The row's menu, given whether it is open and how to close it; null without one. */
                       actions: (@Composable (open: Boolean, close: () -> Unit) -> Unit)? = null) {
    // whether Shift was held as this click's press began (desktop)
    var shift by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    fun press() = if (shift && onOpenInNewTab != null) onOpenInNewTab(s) else onOpen(s)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val colors = MaterialTheme.colorScheme
    val compact = LocalDesign.current.density == RowDensity.Compact
    val target = when {
        focused -> colors.surfaceContainerHighest
        open -> colors.surfaceContainerHigh
        hovered -> colors.surfaceContainer
        else -> Color.Transparent
    }
    val bg by animateColorAsState(target, LocalDesign.current.motion.spec(), label = "row")
    val finished = status.group == StatusGroup.Finished
    val small = MaterialTheme.typography.bodySmall
    // a phone has no hover: a long press opens the menu, and what ended shows the button
    val menuShown = menu || (if (isDesktopWorkspace) hovered else finished)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).clip(Radii.md).background(bg)
            .hoverable(interaction)
            .onPressShift { shift = it }
            // a click also takes the keyboard, which combinedClickable does not do
            .then(if (actions == null || isDesktopWorkspace) Modifier.clickable(interaction, LocalIndication.current) { press() }
                else Modifier.combinedClickable(interaction, LocalIndication.current, onLongClickLabel = "Session actions",
                    onLongClick = { menu = true }) { press() })
            .padding(start = 8.dp, end = 10.dp, top = if (compact) 5.dp else 8.dp, bottom = if (compact) 5.dp else 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        SessionMark(status, Modifier.padding(top = 3.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.sessionSummaryTitle(), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                    color = if (finished) colors.onSurfaceVariant else colors.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (starred) androidx.compose.material3.Icon(StarGlyph, contentDescription = "Starred", tint = colors.primary,
                    modifier = Modifier.padding(start = 6.dp).size(13.dp))
                Spacer(Modifier.width(8.dp))
                // the age makes room for the menu's button
                Box(contentAlignment = Alignment.CenterEnd) {
                    Text(if (finished) io.nisfeb.reins.reins.sessionStatusLabel(s) else relativeAge(now, s.active),
                        style = small, color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(end = if (!isDesktopWorkspace && menuShown && actions != null) 44.dp else 0.dp)
                            .alpha(if (isDesktopWorkspace && menuShown && actions != null) 0f else 1f))
                    if (actions != null && (isDesktopWorkspace || menuShown)) {
                        Box(Modifier.size(if (isDesktopWorkspace) 22.dp else 40.dp).alpha(if (menuShown) 1f else 0f).clip(Radii.sm)
                            .clickable(role = Role.Button) { menu = true }.semantics { contentDescription = "Session actions" },
                            contentAlignment = Alignment.Center) {
                            androidx.compose.material3.Icon(MoreHorizGlyph, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                        }
                    }
                    actions?.invoke(menu) { menu = false }
                }
            }
            Text(placeOf(s), style = small, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // why it is here: what it asks, what it is doing, or its last words
            val message = if (ask != null && status.group == StatusGroup.NeedsYou) ask.code ?: ask.text ?: status.message else status.message
            val asks = ask != null && status.group == StatusGroup.NeedsYou && !quietAsk
            if (!asks) message?.takeIf { !finished && (!compact || status.group != StatusGroup.Idle || status.unread) }?.let { m ->
                Text(m, style = small, color = if (status.tone == StatusTone.Error) toneColor(status.tone) else colors.onSurfaceVariant,
                    maxLines = if (status.unread) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
            }
            if (ask != null && !quietAsk) AskBlock(s, ask, askActions, Modifier.padding(top = 5.dp, bottom = 3.dp))
        }
    }
}

/** A short filled search box with a glyph and a placeholder, in place of a tall outlined field. */
@Composable
internal fun CompactSearchField(
    value: String, onValue: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, focus: FocusRequester? = null,
) {
    val colors = MaterialTheme.colorScheme
    androidx.compose.foundation.text.BasicTextField(
        value, onValue, singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
        modifier = modifier.then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .semantics { contentDescription = "Search" },
        decorationBox = { inner ->
            Row(Modifier.clip(Radii.sm).background(colors.surface).border(1.dp, colors.outlineVariant, Radii.sm)
                .height(if (isDesktopWorkspace) 32.dp else 40.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Icon(SearchGlyph, contentDescription = null,
                    tint = colors.onSurfaceVariant, modifier = Modifier.width(15.dp).height(15.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant)
                    inner()
                }
            }
        },
    )
}
