package io.nisfeb.reins.ui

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.groupSessions
import io.nisfeb.reins.reins.isGeneral
import io.nisfeb.reins.reins.isWorking
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.sessionSummaryTitle
import io.nisfeb.reins.reins.shortShip

/**
 * Every session the ship knows, live then finished, newest activity first,
 * with a search box. A finished row's actions (its "⋯", or a swipe on
 * Android) clear it, with five seconds to undo before [onClear], or
 * restart it ([onRestart]); "Clear finished" asks, then [onClearFinished].
 */
@Composable
fun SessionsList(
    sessions: List<SessionSummary>,
    onOpen: (SessionSummary) -> Unit,
    onClear: (SessionSummary) -> Unit = {},
    onClearFinished: () -> Unit = {},
    onRestart: (SessionSummary) -> Unit = {},
    /** A live session's last couple of output lines, for the row's subtext (desktop). */
    preview: (Sid) -> String? = { null },
    /** What a working session's turn is doing right now (P1), shown on its row; null when idle/unknown. */
    activity: (Sid) -> String? = { null },
    /** Whether a session is waiting on the user (a pending permission): a solid accent border. */
    waiting: (Sid) -> Boolean = { false },
    /** Desktop: the Finished group is a header that collapses, default collapsed. */
    collapsibleFinished: Boolean = false,
    /** Desktop: lead each row with the project (prominent), the generated title under it. */
    prominentProject: Boolean = false,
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
) {
    // desktop keeps the finished group collapsed until asked
    var showFinished by remember { mutableStateOf(!collapsibleFinished) }
    var query by remember { mutableStateOf("") }
    // the group of projects shown; null is all. Kept across a rotation or a tab switch
    var groupPick by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    // cleared here, so gone at once; the ship forgets them after the undo window
    var hidden by remember { mutableStateOf(setOf<Sid>()) }
    var undoable by remember { mutableStateOf<SessionSummary?>(null) }
    var confirm by remember { mutableStateOf(false) }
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
    val (live, finished) = groupSessions(shownSessions, query, group)
    val now = clock()
    // transcript sessions that the name filter did not already surface, so one
    // session never shows twice; only when transcript search is wired and asked
    val transcriptHits = if (search != null && query.isNotBlank()) {
        val shown = (live + finished).map { it.sid }.toSet()
        remember(query, shown) { transcriptOnlyHits(search(query), shown) }
    } else emptyList()
    Box(Modifier.fillMaxSize()) {
      Column(Modifier.fillMaxSize()) {
        // one search box for everything: name filter and, on desktop, transcripts
        OutlinedTextField(
            query, { query = it },
            label = { Text("Search") }, singleLine = true,
            leadingIcon = {
                androidx.compose.material3.Icon(SearchGlyph, contentDescription = null,
                    modifier = Modifier.width(18.dp).height(18.dp))
            },
            shape = CornerSharp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .then(if (searchFocus != null) Modifier.focusRequester(searchFocus) else Modifier),
        )
        if (groups.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.FilterChip(selected = group == null, onClick = { groupPick = null }, label = { Text("All") })
                groups.forEach { g ->
                    androidx.compose.material3.FilterChip(selected = group == g, onClick = { groupPick = if (group == g) null else g },
                        label = { Text(g) })
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (sessions.isEmpty()) {
                item { Text("No sessions yet", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
            }
            if (live.isNotEmpty()) item { GroupHeader("Live") }
            items(live, key = { "l" + it.sid.key }) { s ->
                // an orphaned or unreachable one counts as live (it may come
                // back): it can be restarted, never cleared
                SessionRow(s, now, onOpen, preview = preview(s.sid), waiting = waiting(s.sid),
                    activity = activity(s.sid), prominentProject = prominentProject,
                    onOpenInNewTab = onOpenInNewTab, actions = {
                    if (restartLabel(s.agentId, s.status) != null)
                        RowActions(s, onRestart = { onRestart(s) }, onClear = null,
                            onRemove = if (s.canRemove()) ({ confirmRemove = s }) else null)
                })
            }
            if (finished.isNotEmpty()) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // desktop: tap the header to show or hide the finished group
                    if (collapsibleFinished) {
                        TextButton(onClick = { showFinished = !showFinished }) {
                            Text("${if (showFinished) "▾" else "▸"} Finished (${finished.size})",
                                style = MaterialTheme.typography.labelLarge)
                        }
                    } else GroupHeader("Finished")
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { confirm = true }, modifier = Modifier.padding(end = 8.dp)) { Text("Clear finished") }
                }
            }
            if (showFinished) items(finished, key = { "f" + it.sid.key }) { s ->
                val clearable = s.status in CLEARABLE_STATUSES
                Swipeable(enabled = isTapToOpenMenuSupported && clearable, onSwiped = { clear(s) }) {
                    SessionRow(s, now, onOpen, prominentProject = prominentProject, onOpenInNewTab = onOpenInNewTab, actions = {
                        RowActions(s, onRestart = { onRestart(s) }, onClear = if (clearable) ({ clear(s) }) else null)
                    })
                }
            }
            // desktop: sessions matched only by their transcript, under the name
            // matches; tapping opens the session and clears the query
            if (transcriptHits.isNotEmpty()) item { GroupHeader("Matched in transcript") }
            items(transcriptHits, key = { "t" + it.sid.key }) { h ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                    .clickable { onOpenResult(h.sid); query = "" }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(h.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(h.snippet, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
      }
      undoable?.let { s ->
        Surface(
            color = MaterialTheme.colorScheme.inverseSurface, shape = CornerSharp,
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

/** A row's "⋯": Restart (or Start again), Clear, and Remove (unreachable). */
@Composable
private fun RowActions(s: SessionSummary, onRestart: () -> Unit, onClear: (() -> Unit)?, onRemove: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconTooltip("Session actions") {
            TextButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "Session actions" }) {
                Text("⋯")
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            restartLabel(s.agentId, s.status)?.let { label ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onRestart() })
            }
            onClear?.let { c -> DropdownMenuItem(text = { Text("Clear") }, onClick = { open = false; c() }) }
            onRemove?.let { r -> DropdownMenuItem(text = { Text("Remove") }, onClick = { open = false; r() }) }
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

@Composable
private fun GroupHeader(label: String) {
    Text(
        label, style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
    )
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

@Composable
private fun SessionRow(s: SessionSummary, now: Long, onOpen: (SessionSummary) -> Unit,
                       preview: String? = null, waiting: Boolean = false, activity: String? = null,
                       prominentProject: Boolean = false,
                       onOpenInNewTab: ((SessionSummary) -> Unit)? = null,
                       actions: @Composable () -> Unit = {}) {
    // whether Shift was held as this click's press began (desktop)
    var shift by remember { mutableStateOf(false) }
    // waiting on input: a solid accent border. working: a breathing one. else still.
    val border = when {
        waiting -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        s.isWorking() -> {
            val pulse = rememberInfiniteTransition(label = "working")
            val alpha by pulse.animateFloat(
                initialValue = 0.25f, targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "pulse",
            )
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = alpha))
        }
        else -> null
    }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .onPressShift { shift = it }
            .clickable { if (shift && onOpenInNewTab != null) onOpenInNewTab(s) else onOpen(s) },
        border = border,
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (prominentProject) {
                    // project (or General) is the strong element; the generated title sits under it
                    Text(s.project.ifBlank { if (s.isGeneral()) "General" else s.displayTitle() }, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(s.sessionSummaryTitle(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(s.displayTitle(), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        sessionDetails(s, LocalAccountLabel.current), style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                // what the turn is doing right now, while it works (P1)
                if (s.isWorking() && activity != null) Text(
                    activity, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // a live session's last couple of output lines (desktop)
                if (preview != null) Text(
                    preview, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(io.nisfeb.reins.reins.sessionStatusLabel(s), style = MaterialTheme.typography.labelSmall)
                Text(relativeAge(now, s.active), style = MaterialTheme.typography.labelSmall)
            }
            actions()
        }
    }
}
