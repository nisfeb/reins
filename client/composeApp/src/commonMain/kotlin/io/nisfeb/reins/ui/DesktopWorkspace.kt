package io.nisfeb.reins.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.ui.theme.LocalDesign
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.tint
import io.nisfeb.reins.ui.theme.toneColor
import androidx.compose.foundation.background
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.isLive

/** Ctrl/Cmd + 1..9 focuses the Nth pane of the active tab. */
private val PANE_NUMBER_KEYS = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

/** The side pane's default width, and the range a drag may pull it between. */
const val SIDE_PANE_WIDTH_DEFAULT = 284f
const val SIDE_PANE_WIDTH_MIN = 220f
const val SIDE_PANE_WIDTH_MAX = 560f

/** Keep a dragged side-pane width within [SIDE_PANE_WIDTH_MIN]..[SIDE_PANE_WIDTH_MAX]. */
fun clampSidePaneWidth(width: Float): Float = width.coerceIn(SIDE_PANE_WIDTH_MIN, SIDE_PANE_WIDTH_MAX)

/** One full-text search hit: the matching session, its title, and a snippet around the match. */
data class SessionSearchHit(val sid: Sid, val title: String, val snippet: String)

/**
 * A pane drag in flight: the dragged pane's [sid] and [title], and the current
 * cursor point [at] in window coords. Shared up at the workspace so both the
 * drop-target highlight and the floating ghost can read it live.
 */
data class PaneDrag(val sid: Sid, val title: String, val at: Offset)

/**
 * The pane whose window [Rect] in [bounds] contains [at], excluding [exclude]
 * (the pane being dragged); null when [at] falls in a gap or over nothing else.
 * Pure: the drop selector, shared by onDrop and the live drop-target highlight.
 *
 * [bounds] accumulates rects for panes that are no longer visible (closed, or in
 * another tab) because they are not pruned on dispose; [among], when given,
 * restricts the result to that set (the active tab's current sids) so a drop can
 * never resolve to a stale or cross-tab pane. A drop that did would feed
 * [WorkspaceState.swap] a cross-tab target and could land two sids sharing a key
 * in the active tab, crashing the render on a duplicate SaveableStateProvider key.
 */
/** Where a pane dropped on the tab strip goes: into tab [index], or a new tab. */
sealed interface TabDrop {
    data class Into(val index: Int) : TabDrop
    data object New : TabDrop
}

/**
 * The tab strip target under [at]: the tab whose rect in [tabs] holds it,
 * a new tab for the rest of the [strip], or null off the strip. Rects for
 * tab indices past [tabCount] are stale (a closed tab) and ignored.
 */
fun tabDropAt(strip: Rect?, tabs: Map<Int, Rect>, at: Offset, tabCount: Int): TabDrop? {
    if (strip == null || !strip.contains(at)) return null
    val i = tabs.entries.firstOrNull { it.key in 0 until tabCount && it.value.contains(at) }?.key
    return if (i != null) TabDrop.Into(i) else TabDrop.New
}

/** [workspace] with [sid] moved as [drop] says; the same workspace when the move changes nothing. */
fun WorkspaceState.dropOnTabs(sid: Sid, drop: TabDrop, dir: SplitDir): WorkspaceState = when (drop) {
    is TabDrop.Into -> moveToTabBy(sid, drop.index, dir)
    TabDrop.New -> moveToNewTabBy(sid)
}

fun paneAt(bounds: Map<Sid, Rect>, at: Offset, exclude: Sid, among: Set<Sid>? = null): Sid? =
    bounds.entries.firstOrNull {
        it.key != exclude && (among == null || it.key in among) && it.value.contains(at)
    }?.key

/**
 * The pane [step] places away from the focused one in the active tab, wrapping
 * around; null when the tab has no panes. Pure, for the next/prev-pane keys.
 */
fun stepPane(workspace: WorkspaceState, step: Int): Sid? {
    val sids = workspace.activeSids()
    if (sids.isEmpty()) return null
    val i = sids.indexOf(workspace.focused).let { if (it < 0) 0 else it }
    return sids[((i + step) % sids.size + sids.size) % sids.size]
}

/**
 * The tab index [step] places from the active one, wrapping around; null when
 * there are no tabs. Pure, for the next/prev-tab keys.
 */
fun stepTab(workspace: WorkspaceState, step: Int): Int? {
    val n = workspace.tabs.size
    if (n == 0) return null
    return ((workspace.activeTab + step) % n + n) % n
}

/**
 * The desktop: the [Sidebar] with every place and the session list, and
 * beside it the [WorkspaceState] workspace where open sessions tile into
 * resizable panes, or the page ([main]) the sidebar opened.
 */
@Composable
fun DesktopShell(
    workspace: WorkspaceState,
    onWorkspace: (WorkspaceState) -> Unit,
    paneOpen: Boolean,
    onTogglePane: () -> Unit,
    /** The side pane's current width in dp; dragging its inner divider rewrites it. */
    sidePaneWidth: Float,
    onSidePaneWidth: (Float) -> Unit,
    listSessions: List<SessionSummary>,
    /** Opens a session's store feed; the shell then tiles it into the workspace. */
    onOpenSession: (SessionSummary) -> Unit,
    onClearSession: (SessionSummary) -> Unit,
    onClearFinished: () -> Unit,
    onRestartSession: (SessionSummary) -> Unit,
    onEndSession: ((SessionSummary) -> Unit)? = null,
    onEndIdle: ((List<SessionSummary>) -> Unit)? = null,
    titleOf: (Sid) -> String,
    /** A session's project, shown prominent in the pane header; null when unknown. */
    projectOf: (Sid) -> String?,
    waiting: (Sid) -> Boolean,
    /** Whether an idle session has a result you have not seen (the sidebar marks it). */
    unread: (SessionSummary) -> Boolean = { false },
    /** Whether a session is starred/bookmarked, and callback to toggle it. */
    starred: (SessionSummary) -> Boolean = { it.starred },
    onToggleStar: ((SessionSummary) -> Unit)? = null,
    /** A session with a turn in flight: its pane breathes, as its row in the list does. */
    working: (Sid) -> Boolean = { false },
    /** A live session's last couple of output lines, for the pane row's subtext. */
    preview: (Sid) -> String?,
    /** What a working session's turn is doing right now (P1); null when idle/unknown. */
    activity: (Sid) -> String? = { null },
    /** What a session wants from you, and what answering it from the list does. */
    ask: (SessionSummary) -> RowAsk? = { null },
    askActions: AskActions = AskActions(),
    /** Whether "Go to anything" is open, for a page's own button to open it. */
    goToOpen: androidx.compose.runtime.MutableState<Boolean> = remember { mutableStateOf(false) },
    /** A refused or failed action to show, dismissable; null shows nothing. */
    problem: String?,
    onClearProblem: () -> Unit,
    /** Full-text search across session transcripts. */
    search: (String) -> List<SessionSearchHit>,
    /** Open (or focus) a search hit's session. */
    onOpenResult: (Sid) -> Unit,
    onOpenOverlay: (Screen) -> Unit,
    onLogout: () -> Unit,
    /** The global keyboard shortcuts driving the shell's navigation actions. */
    keymap: Keymap = Keymap.defaults(),
    /** New session / new project (Ctrl+N, Ctrl+Shift+N): open the overlay screens. */
    onNewSession: () -> Unit = {},
    onNewProject: () -> Unit = {},
    /** Interrupt the given session's turn (Ctrl+.). */
    onStopSession: (Sid) -> Unit = {},
    /** Pull focus to the given pane's composer (Ctrl+L). */
    onFocusComposer: (Sid) -> Unit = {},
    /** A pane took focus from inside (its composer or a field in it), so the cursor is already there. */
    onPaneFocusInside: (Sid) -> Unit = {},
    /** The place the sidebar marks, and a press on one. */
    dest: NavDest = NavDest.Sessions,
    onDest: (NavDest) -> Unit = {},
    badges: NavBadges = NavBadges(),
    /** Our ship and its connection, at the sidebar's foot. */
    ship: String? = null,
    connection: (() -> Pip)? = null,
    /** A page shown beside the sidebar in place of the panes; null shows the panes. */
    main: (@Composable () -> Unit)? = null,
    /** Leave [main] for the panes. */
    onShowPanes: () -> Unit = {},
    pane: @Composable (Sid) -> Unit,
) {
    // A gesture outlives the composition that set it up (pointerInput keeps
    // its first lambda until its keys change), so a resize or swap that
    // captured [workspace] would write back a workspace from before a tab
    // was opened, dropping that tab. Every change applies to the workspace
    // as it is now.
    val currentWorkspace by rememberUpdatedState(workspace)
    val currentOnWorkspace by rememberUpdatedState(onWorkspace)
    fun update(change: (WorkspaceState) -> WorkspaceState) = currentOnWorkspace(change(currentWorkspace))
    // how the next opened session tiles the focused pane
    var splitDir by remember { mutableStateOf(SplitDir.Vertical) }
    // keeps each pane's transcript scroll (and follow state) across close/reopen
    val paneState = rememberSaveableStateHolder()
    // Each pane's content is movable and made once per session, so a pane
    // that changes place in the split tree (closing its neighbour lifts it
    // a level) moves with its state instead of being made again at the new
    // place. Made again, its saved-state key was claimed there before the
    // old place let it go: "Key ... was used multiple times", which crashed
    // the app on closing a pane (beast, 2026-11-18).
    val currentPane by rememberUpdatedState(pane)
    val paneContent = remember { HashMap<Sid, @Composable () -> Unit>() }
    paneContent.keys.retainAll(workspace.openSids())
    fun paneOf(sid: Sid): @Composable () -> Unit = paneContent.getOrPut(sid) {
        movableContentOf {
            // keyed by the whole Sid: two controllers can share a bare key
            paneState.SaveableStateProvider("${sid.controller}/${sid.key}") { currentPane(sid) }
        }
    }
    // Ctrl+F focuses the session pane's transcript-search field rather than toggling a panel
    val searchFocus = remember { FocusRequester() }
    // each pane's window rect, for resolving which pane a dragged grip is dropped on
    val paneBounds = remember { mutableStateMapOf<Sid, Rect>() }
    // a pane drag in flight (grip being dragged), driving the ghost + drop highlight
    var paneDrag by remember { mutableStateOf<PaneDrag?>(null) }
    // the tab strip's and each tab's window rect, for dropping a pane on a tab
    val tabBounds = remember { mutableStateMapOf<Int, Rect>() }
    var stripBounds by remember { mutableStateOf<Rect?>(null) }
    // the tab strip target a pane dropped at [at] would move to, or null when
    // off the strip or when the move would change nothing (its own tab)
    fun tabTarget(sid: Sid, at: Offset): TabDrop? =
        tabDropAt(stripBounds, tabBounds, at, workspace.tabs.size)
            ?.takeIf { workspace.dropOnTabs(sid, it, splitDir) != workspace }
    // a click tiles it into the active tab (filling an empty one); Shift+click
    // gives it a tab of its own
    fun openInto(sum: SessionSummary) {
        onOpenSession(sum)
        update { w -> w.openBy(sum.sid, "session-list", splitDir) }
        onShowPanes()
    }
    fun openInNewTab(sum: SessionSummary) {
        onOpenSession(sum)
        update { w -> w.openInNewTabBy(sum.sid, "session-list") }
        onShowPanes()
    }
    // Keyboard: the configurable [keymap] drives the global/navigation actions
    // (new session/project, new tab, close/next/prev pane, next/prev tab, jump
    // to waiting, focus composer, search, stop, show/hide the session list).
    // Ctrl/Cmd + 1..9 stays a fixed family that focuses the Nth pane. Moving
    // focus to a pane also puts the cursor in its composer (the caller follows
    // [WorkspaceState.focused]). Plain keys fall through to that composer.
    var goingTo by goToOpen
    fun run(cmd: KeyCommand) {
        when (cmd) {
            KeyCommand.NewSession -> onNewSession()
            KeyCommand.NewProject -> onNewProject()
            KeyCommand.NewTab -> update { w -> w.newTabBy("keyboard") }
            // an empty tab has no pane to close: close the tab itself
            KeyCommand.ClosePane -> workspace.focused?.let { update { w -> w.closeBy(it, "keyboard") } }
                ?: update { w -> w.closeTabBy(w.activeTab, "keyboard") }
            KeyCommand.NextPane -> stepPane(workspace, +1)?.let { update { w -> w.focus(it) } }
            KeyCommand.PrevPane -> stepPane(workspace, -1)?.let { update { w -> w.focus(it) } }
            KeyCommand.NextTab -> stepTab(workspace, +1)?.let { update { w -> w.focusTab(it) } }
            KeyCommand.PrevTab -> stepTab(workspace, -1)?.let { update { w -> w.focusTab(it) } }
            KeyCommand.JumpWaiting -> {
                val w = workspace.allSidsOrdered().filter(waiting)
                if (w.isNotEmpty()) update { ws -> ws.focus(w[(w.indexOf(ws.focused) + 1) % w.size]) }
            }
            KeyCommand.FocusComposer -> workspace.focused?.let(onFocusComposer)
            KeyCommand.OpenSearch -> runCatching { searchFocus.requestFocus() }
            KeyCommand.StopTurn -> workspace.focused?.let(onStopSession)
            KeyCommand.ToggleSessions -> onTogglePane()
            // one place to go from, under both its old chords; the same chord again closes it
            KeyCommand.SessionPicker, KeyCommand.CommandPalette -> goingTo = !goingTo
        }
    }
    fun onShellKey(ev: KeyEvent): Boolean {
        if (ev.type != KeyEventType.KeyDown) return false
        if (main != null) {
            // the panes are out of sight: only what still makes sense, and
            // what goes to a pane takes you back to them
            val cmd = keymap.match(ev) ?: return false
            when (cmd) {
                KeyCommand.ClosePane, KeyCommand.NextPane, KeyCommand.PrevPane, KeyCommand.StopTurn, KeyCommand.FocusComposer -> return false
                KeyCommand.NextTab, KeyCommand.PrevTab, KeyCommand.JumpWaiting, KeyCommand.NewTab -> { run(cmd); onShowPanes() }
                else -> run(cmd)
            }
            return true
        }
        // the fixed pane-number family, never rebindable
        val ctrlOnly = (ev.isCtrlPressed || ev.isMetaPressed) && !ev.isAltPressed && !ev.isShiftPressed
        if (ctrlOnly) {
            val n = PANE_NUMBER_KEYS.indexOf(ev.key)
            if (n >= 0) { workspace.activeSids().getOrNull(n)?.let { update { w -> w.focus(it) } }; return true }
        }
        val cmd = keymap.match(ev) ?: return false
        run(cmd)
        return true
    }
    // Keys only reach the shell through whatever holds focus. An empty tab
    // (Ctrl+T) has no composer to hold it, so the shell takes focus itself;
    // otherwise the next shortcut would go nowhere.
    val shellFocus = remember { FocusRequester() }
    val noPane = workspace.focused == null
    val takesFocus = noPane || main != null
    LaunchedEffect(workspace.activeTab, takesFocus, dest) {
        if (takesFocus) runCatching { shellFocus.requestFocus() }
    }
    Box(
        // a page's own fields read keys first (the shortcut editor captures chords)
        Modifier.fillMaxSize().onPreviewKeyEvent { main == null && onShellKey(it) }.onKeyEvent { main != null && onShellKey(it) }
            .focusProperties { canFocus = takesFocus }.focusRequester(shellFocus).focusable(),
    ) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            val sidebar: @Composable () -> Unit = {
                Sidebar(
                    wide = paneOpen, onToggle = onTogglePane, dest = dest, onDest = onDest, badges = badges,
                    onNewSession = onNewSession, ship = ship, connection = connection,
                ) {
                    SessionsList(
                        sessions = listSessions,
                        onOpen = ::openInto,
                        onClear = onClearSession,
                        onClearFinished = onClearFinished,
                        onRestart = onRestartSession,
                        onEndSession = onEndSession,
                        onEndIdle = onEndIdle,
                        preview = preview,
                        activity = activity,
                        waiting = waiting,
                        unread = unread,
                        starred = starred,
                        onToggleStar = onToggleStar,
                        ask = ask, askActions = askActions,
                        // the page beside it has the same requests with their buttons
                        quietAsks = main != null && dest == NavDest.Sessions,
                        search = search,
                        onOpenResult = onOpenResult,
                        searchFocus = searchFocus,
                        onOpenInNewTab = ::openInNewTab,
                        isOpen = { it in workspace.openSids() },
                        focused = workspace.tabs.getOrNull(workspace.activeTab)?.focus,
                    )
                }
            }
            if (paneOpen) SidePane(width = sidePaneWidth, onWidth = onSidePaneWidth, content = sidebar) else sidebar()
            // a page keeps the panes out of the composition but the tabs in reach
            // on the sessions page, where they are the way back
            if (main != null && (dest != NavDest.Sessions || workspace.tabs.isEmpty())) {
                Box(Modifier.weight(1f).fillMaxHeight().background(MaterialTheme.colorScheme.background)) { main() }
                return@Row
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TabStrip(
                    workspace = workspace, shown = main == null, titleOf = titleOf, waiting = waiting, working = working,
                    splitDir = splitDir, onToggleSplitDir = { splitDir = if (splitDir == SplitDir.Vertical) SplitDir.Horizontal else SplitDir.Vertical },
                    onFocusTab = { update { w -> w.focusTab(it) }; onShowPanes() },
                    onCloseTab = { update { w -> w.closeTabBy(it, "tab-close") } },
                    onRenameTab = { i, name -> update { w -> w.renameTabBy(i, name) } },
                    dropTarget = paneDrag?.let { tabTarget(it.sid, it.at) },
                    dragging = paneDrag != null,
                    onTabBounds = { i, r -> tabBounds[i] = r },
                    onStripBounds = { stripBounds = it },
                )
                // the workspace's own window origin, so the ghost can convert the
                // drag's window coords into this Box's local offset
                var boxOrigin by remember { mutableStateOf(Offset.Zero) }
                if (main != null) {
                    Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.background)) { main() }
                    return@Column
                }
                Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 3.dp, vertical = 1.dp).onGloballyPositioned { boxOrigin = it.positionInWindow() }) {
                    val tab = workspace.active
                    val root = tab?.root
                    if (root == null) {
                        // no tab yet, or an empty one (Ctrl+T): what fills it
                        val hint = listOfNotNull(
                            "Open a session from the list",
                            keymap.chordFor(KeyCommand.NewSession)?.let { "or start one with ${it.label}" },
                        ).joinToString(" ")
                        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (tab == null) "Pick a session" else "Empty tab", style = MaterialTheme.typography.bodyLarge)
                            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        val drag = paneDrag
                        // a drop may only target a pane currently in the active tab;
                        // paneBounds also holds stale/other-tab rects, which must not
                        // resolve as targets (they would feed a cross-tab swap and could
                        // land two same-key sids here, crashing on a duplicate render key)
                        val activeSids = workspace.activeSids().toSet()
                        // the pane the drag would drop onto, for its highlight
                        val target = drag?.let { paneAt(paneBounds, it.at, exclude = it.sid, among = activeSids) }
                        WorkspacePanes(
                            working = working,
                            node = root,
                            path = emptyList(),
                            focused = tab.focus,
                            paneOf = ::paneOf,
                            paneBounds = paneBounds,
                            activeSids = activeSids,
                            onSwap = { a, b -> update { w -> w.swapBy(a, b) } },
                            // the pane being picked up (faded) and the live drop target (highlit)
                            draggingSid = drag?.sid,
                            dropTarget = target,
                            onPaneDrag = { sid, title, start -> paneDrag = PaneDrag(sid, title, start) },
                            onPaneDragMove = { at -> paneDrag = paneDrag?.copy(at = at) },
                            onPaneDragEnd = { paneDrag = null },
                            // dropped on the tab strip: into that tab, or a new one
                            onTabDrop = { sid, at ->
                                val t = tabTarget(sid, at)
                                if (t != null) update { w -> w.dropOnTabs(sid, t, splitDir) }
                                t != null
                            },
                            titleOf = titleOf,
                            projectOf = projectOf,
                            waiting = waiting,
                            onFocus = { update { w -> w.focus(it) } },
                            // typing into a dimmed pane focuses it, leaving the cursor where it is
                            onFocusInside = { onPaneFocusInside(it); update { w -> w.focus(it) } },
                            // a pane's split control focuses it and aims the next open
                            onSplit = { sid, dir -> update { w -> w.focus(sid) }; splitDir = dir },
                            onClose = { update { w -> w.closeBy(it, "close-button") } },
                            onResize = { p, r -> update { w -> w.resize(w.activeTab, p, r) } },
                        )
                        // the floating ghost of the dragged pane, trailing the cursor
                        if (drag != null) {
                            val density = LocalDensity.current
                            val local = drag.at - boxOrigin
                            Surface(
                                shape = Radii.md,
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                                tonalElevation = 6.dp,
                                shadowElevation = 6.dp,
                                modifier = Modifier
                                    .offset { with(density) { IntOffset((local.x + 8.dp.toPx()).toInt(), (local.y + 8.dp.toPx()).toInt()) } }
                                    .border(1.dp, MaterialTheme.colorScheme.primaryFixed, Radii.md),
                            ) {
                                Text(drag.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.widthIn(max = 200.dp).padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    // refused or failed actions stay until dismissed; a session you are not
    // looking at that starts needing you, or fails, passes by in the corner
    val toasts = remember { androidx.compose.runtime.mutableStateListOf<Toast>() }
    val asking = listSessions.filter { it.isLive() && (waiting(it.sid) || it.needsAttention != null) }.map { it.sid }.toSet()
    var askedBefore by remember { mutableStateOf<Set<Sid>?>(null) }
    androidx.compose.runtime.LaunchedEffect(asking) {
        for (sid in newlyAsking(askedBefore, asking, workspace.focused.takeIf { main == null })) {
            val s = listSessions.firstOrNull { it.sid == sid } ?: continue
            val st = io.nisfeb.reins.reins.rowStatus(s, waiting(sid))
            toasts.removeAll { it.id == "ask-$sid" }
            toasts += Toast("ask-$sid", st.tone, s.displayTitle(), st.message, action = "Open" to { openInto(s) })
        }
        askedBefore = asking
    }
    val shownToasts = listOfNotNull(problem?.let { Toast("problem", StatusTone.Error, it, ttlMs = null) }) + toasts
    ToastHost(shownToasts, onDismiss = { id -> if (id == "problem") onClearProblem() else toasts.removeAll { it.id == id } },
        modifier = Modifier.align(Alignment.BottomEnd))
    if (goingTo) QuickPicker(
        placeholder = "Go to anything",
        items = remember(listSessions, workspace, keymap) {
            sessionPicks(listSessions, waiting, activity, preview, workspace.openSids(),
                onOpen = { s, newTab -> if (newTab) openInNewTab(s) else openInto(s) }) +
                commandPicks(keymap, ::run, onOpenOverlay)
        },
        onDismiss = { goingTo = false },
        empty = "Nothing matches",
    )
    }
}

/**
 * The toggleable left side pane: its [content] in a [width]-dp Surface, with a
 * draggable [ResizeDivider] on its inner edge (the same affordance as the split
 * dividers: a wide hit zone, a thin hover-brightening line, and grip dots). A
 * horizontal drag rewrites the width through [onWidth], clamped to
 * [SIDE_PANE_WIDTH_MIN]..[SIDE_PANE_WIDTH_MAX].
 */
@Composable
private fun SidePane(width: Float, onWidth: (Float) -> Unit, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxHeight()) {
        Surface(Modifier.width(width.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surface) { content() }
        val density = LocalDensity.current
        // the drag lives across recompositions: read the width and setter as they are now
        val currentWidth by rememberUpdatedState(width)
        val setWidth by rememberUpdatedState(onWidth)
        val dragInput = Modifier.pointerInput(Unit) {
            var w = 0f
            detectDragGestures(
                onDragStart = { w = currentWidth },
                onDrag = { change, d ->
                    change.consume()
                    w = clampSidePaneWidth(w + with(density) { d.x.toDp().value })
                    setWidth(w)
                },
            )
        }
        ResizeDivider(horizontal = true, dragInput = dragInput)
    }
}

/**
 * The workspace's tab bar: one chip per tab (its [name] or focused session's
 * title, "New tab" while empty; tap to switch, click the active one's label to
 * rename it inline, ✕ to close), plus the split direction (side by side or
 * stacked) for the next open. A new tab is Ctrl+T or Shift+click in the list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabStrip(
    workspace: WorkspaceState,
    /** Whether the panes show; on the sessions page no tab is the active one. */
    shown: Boolean,
    titleOf: (Sid) -> String,
    waiting: (Sid) -> Boolean,
    working: (Sid) -> Boolean,
    splitDir: SplitDir,
    onToggleSplitDir: () -> Unit,
    onFocusTab: (Int) -> Unit,
    onCloseTab: (Int) -> Unit,
    /** Commit tab [i]'s new name; a blank reverts it to the generated label. */
    onRenameTab: (i: Int, name: String?) -> Unit,
    /** Where a pane being dragged would drop on the strip (highlit), or null. */
    dropTarget: TabDrop? = null,
    /** A pane drag is in flight: the strip offers a new-tab target. */
    dragging: Boolean = false,
    onTabBounds: (Int, Rect) -> Unit = { _, _ -> },
    onStripBounds: (Rect) -> Unit = {},
) {
    // which tab is being renamed inline, or null for none
    var editing by remember { mutableStateOf<Int?>(null) }
    // which tab's right-click context menu is open, or null for none
    var menuTab by remember { mutableStateOf<Int?>(null) }
    // the last click on a tab label (which tab, when), to tell a double click
    var lastClick by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    val colors = MaterialTheme.colorScheme
    val motion = LocalDesign.current.motion
    Surface(color = colors.surfaceContainerLow) {
        Row(
            Modifier.fillMaxWidth().height(40.dp).onGloballyPositioned { onStripBounds(it.boundsInWindow()) }
                .horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            workspace.tabs.forEachIndexed { i, tab ->
                val active = shown && i == workspace.activeTab
                val label = tab.name ?: tab.focus?.let(titleOf) ?: "New tab"
                // the tab's badge: the most pressing state among its panes
                val sids = tab.root?.sids().orEmpty()
                val asking = sids.count(waiting)
                val tone = when {
                    asking > 0 -> StatusTone.Attention
                    sids.any(working) -> StatusTone.Working
                    else -> null
                }
                val hover = remember { MutableInteractionSource() }
                val hovered by hover.collectIsHoveredAsState()
                val dropHere = dropTarget == TabDrop.Into(i)
                val bg by animateColorAsState(when {
                    dropHere -> tint(colors.primaryFixed, 0.16f)
                    active -> colors.surface
                    hovered -> colors.surfaceContainerHigh
                    else -> colors.surfaceContainerLow
                }, motion.spec(), label = "tab")
                Box(Modifier.onGloballyPositioned { onTabBounds(i, it.boundsInWindow()) }) {
                    Row(
                        // a left click selects; a right click anywhere on the tab (label
                        // included) opens the context menu below
                        Modifier.height(30.dp).clip(Radii.md).background(bg)
                            .then(when {
                                dropHere -> Modifier.border(1.dp, colors.primaryFixed, Radii.md)
                                active -> Modifier.border(1.dp, colors.outlineVariant, Radii.md)
                                else -> Modifier
                            })
                            .hoverable(hover)
                            .clickable { onFocusTab(i) }
                            .pointerInput(i) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) {
                                            menuTab = i
                                            ev.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                            .padding(start = 10.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (tone != null) StatusDot(tone, size = 7.dp)
                        if (editing == i) {
                            TabNameField(
                                initial = label,
                                onCommit = { onRenameTab(i, it); editing = null },
                                onCancel = { editing = null },
                            )
                        } else {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) colors.onSurface else colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium,
                                // a plain click, so selecting is immediate (no double-tap
                                // wait). A double click renames; a single click on the
                                // tab you are on used to, and text meant for a session
                                // went into the tab's name.
                                modifier = Modifier.widthIn(max = 180.dp).clickable(
                                    interactionSource = null, indication = null,
                                ) {
                                    val now = System.currentTimeMillis()
                                    val again = lastClick?.let { (t, at) -> t == i && now - at < DOUBLE_CLICK_MS } == true
                                    lastClick = i to now
                                    if (again) { lastClick = null; onFocusTab(i); editing = i } else onFocusTab(i)
                                }.semantics { contentDescription = "Tab ${i + 1}: $label" })
                        }
                        // more than one pane asking: say how many
                        if (asking > 1) Text("$asking", style = MaterialTheme.typography.labelSmall,
                            color = colors.onPrimaryFixed, modifier = Modifier.background(colors.primaryFixed, Radii.pill).padding(horizontal = 5.dp))
                        Box(Modifier.alpha(if (active || hovered) 1f else 0f)) { PaneControl(CloseGlyph, "Close tab") { onCloseTab(i) } }
                    }
                    DropdownMenu(expanded = menuTab == i, onDismissRequest = { menuTab = null }) {
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { onFocusTab(i); editing = i; menuTab = null })
                        DropdownMenuItem(text = { Text("Close tab") }, onClick = { menuTab = null; onCloseTab(i) })
                    }
                }
            }
            // while a pane is dragged: drop on a tab to move it there, or
            // anywhere else on the strip for a tab of its own
            if (dragging) {
                val newHere = dropTarget == TabDrop.New
                Box(Modifier.height(30.dp).clip(Radii.md)
                    .background(if (newHere) tint(colors.primaryFixed, 0.16f) else colors.surfaceContainerLow)
                    .border(1.dp, if (newHere) colors.primary else colors.outlineVariant, Radii.md)
                    .padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                    Text("+ New tab", maxLines = 1, style = MaterialTheme.typography.labelMedium,
                        color = if (newHere) colors.primary else colors.onSurfaceVariant)
                }
            }
            Spacer(Modifier.weight(1f))
            // the next open's tiling direction
            val vertical = splitDir == SplitDir.Vertical
            TextButton(onClick = onToggleSplitDir, contentPadding = PaddingValues(horizontal = 10.dp)) {
                androidx.compose.material3.Icon(if (vertical) SplitRightGlyph else SplitDownGlyph, contentDescription = null,
                    modifier = Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                Text(if (vertical) "split right" else "split down", style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant)
            }
        }
    }
}

/**
 * The inline rename field shown in place of a tab's label: a small text box
 * seeded with [initial], committing on Enter or blur, cancelling on Esc.
 */
@Composable
private fun TabNameField(initial: String, onCommit: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val focusRequester = remember { FocusRequester() }
    // once committed/cancelled a blur must not fire a second commit
    var done by remember { mutableStateOf(false) }
    // a field reports unfocused as it appears, before it takes focus: only a
    // blur after it was focused commits
    var focusedOnce by remember { mutableStateOf(false) }
    // an unchanged name is a cancel, so the generated label is not pinned as a name
    fun commit() { if (!done) { done = true; if (text == initial) onCancel() else onCommit(text) } }
    fun cancel() { if (!done) { done = true; onCancel() } }
    androidx.compose.runtime.LaunchedEffect(Unit) { focusRequester.requestFocus() }
    BasicTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        textStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.onSurface),
        modifier = Modifier.widthIn(max = 160.dp).width(120.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) focusedOnce = true else if (focusedOnce) commit() }
            .semantics { contentDescription = "Rename tab" }
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) false
                else when (ev.key) {
                    Key.Enter, Key.NumPadEnter -> { commit(); true }
                    Key.Escape -> { cancel(); true }
                    else -> false
                }
            },
    )
}

/**
 * Lay out one [PaneNode] in the active tab. A [Leaf] is a framed session; a
 * [Split] is a [Row] (side by side) or [Column] (stacked) of its two children
 * weighted by its ratio, with a draggable divider that writes a new ratio back
 * through [onResize]. [path] is the child-index path to this node, for [onResize].
 */
@Composable
private fun WorkspacePanes(
    node: PaneNode,
    path: List<Int>,
    focused: Sid?,
    /** The movable content showing a session; the same each time for a session. */
    paneOf: (Sid) -> @Composable () -> Unit,
    paneBounds: MutableMap<Sid, Rect>,
    /** The active tab's current sids: the only panes a drop may resolve onto. */
    activeSids: Set<Sid>,
    onSwap: (Sid, Sid) -> Unit,
    /** The pane currently being dragged (faded), or null when no drag is in flight. */
    draggingSid: Sid?,
    /** The pane a live drag would drop onto (highlit), or null. */
    dropTarget: Sid?,
    /** Report a drag's start: the pane's sid, title, and the grip point in window coords. */
    onPaneDrag: (Sid, String, Offset) -> Unit,
    /** Report the drag's current window point as it moves. */
    onPaneDragMove: (Offset) -> Unit,
    /** The drag ended or cancelled; clear the shared drag state. */
    onPaneDragEnd: () -> Unit,
    titleOf: (Sid) -> String,
    projectOf: (Sid) -> String?,
    waiting: (Sid) -> Boolean,
    onFocus: (Sid) -> Unit,
    onFocusInside: (Sid) -> Unit,
    onSplit: (Sid, SplitDir) -> Unit,
    onClose: (Sid) -> Unit,
    working: (Sid) -> Boolean = { false },
    onResize: (List<Int>, Float) -> Unit,
    /** A pane dropped at a window point: true when the tab strip took it. */
    onTabDrop: (Sid, Offset) -> Boolean = { _, _ -> false },
) {
    when (node) {
        // key by sid so a pane's composition identity follows its session, not
        // its position in the tree. Without this, switching tabs or splitting
        // reuses the slot in place and the previous session's remembered state
        // (the composer, its optimistic "sending" echoes) bleeds onto whatever
        // session now sits at that position, crossing sends between panes.
        is Leaf -> key(node.sid) {
            val title = titleOf(node.sid)
            // this pane leaving (closed, tab switched, swapped away) must drop its
            // rect, so paneBounds never offers a stale/other-tab target to a drop
            DisposableEffect(node.sid) { onDispose { paneBounds.remove(node.sid) } }
            PaneFrame(
                project = projectOf(node.sid),
                title = title,
                focused = focused == node.sid,
                dimmed = focused != null && focused != node.sid && focused in activeSids,
                waiting = waiting(node.sid),
                working = working(node.sid),
                // picked up (this pane is dragging) / drop target under the cursor
                dragging = draggingSid == node.sid,
                dropTarget = dropTarget == node.sid,
                onFocus = { onFocus(node.sid) },
                onFocusInside = { onFocusInside(node.sid) },
                onSplit = { onSplit(node.sid, it) },
                onClose = { onClose(node.sid) },
                onBounds = { paneBounds[node.sid] = it },
                onDragStart = { pt -> onPaneDrag(node.sid, title, pt) },
                onDragMove = onPaneDragMove,
                // dropped on another pane's rect: swap the two sessions, then clear.
                // only panes in the active tab are valid targets (paneBounds also
                // holds stale/other-tab rects), so a drop can never swap in a sid
                // that collides with one already here.
                onDrop = { pt ->
                    if (!onTabDrop(node.sid, pt))
                        paneAt(paneBounds, pt, exclude = node.sid, among = activeSids)?.let { t -> onSwap(node.sid, t) }
                    onPaneDragEnd()
                },
                onDragCancel = onPaneDragEnd,
            ) { paneOf(node.sid)() }
        }
        is Split -> {
            val sideBySide = node.dir == SplitDir.Vertical
            val ratio by rememberUpdatedState(node.ratio)
            // a drag set up before the workspace changed must still resize the current one
            val resize by rememberUpdatedState(onResize)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val totalPx = with(LocalDensity.current) { (if (sideBySide) maxWidth else maxHeight).toPx() }
                val dragInput = Modifier.pointerInput(path, totalPx) {
                    var r = 0f
                    detectDragGestures(
                        onDragStart = { r = ratio },
                        onDrag = { change, d ->
                            change.consume()
                            r += (if (sideBySide) d.x else d.y) / totalPx
                            resize(path, r)
                        },
                    )
                }
                val first = @Composable {
                    WorkspacePanes(node.first, path + 0, focused, paneOf, paneBounds, activeSids, onSwap, draggingSid, dropTarget, onPaneDrag, onPaneDragMove, onPaneDragEnd, titleOf, projectOf, waiting, onFocus, onFocusInside, onSplit, onClose, onResize = onResize, working = working, onTabDrop = onTabDrop)
                }
                val second = @Composable {
                    WorkspacePanes(node.second, path + 1, focused, paneOf, paneBounds, activeSids, onSwap, draggingSid, dropTarget, onPaneDrag, onPaneDragMove, onPaneDragEnd, titleOf, projectOf, waiting, onFocus, onFocusInside, onSplit, onClose, onResize = onResize, working = working, onTabDrop = onTabDrop)
                }
                if (sideBySide) Row(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxHeight().weight(node.ratio)) { first() }
                    ResizeDivider(horizontal = true, dragInput = dragInput)
                    Box(Modifier.fillMaxHeight().weight(1f - node.ratio)) { second() }
                } else Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().weight(node.ratio)) { first() }
                    ResizeDivider(horizontal = false, dragInput = dragInput)
                    Box(Modifier.fillMaxWidth().weight(1f - node.ratio)) { second() }
                }
            }
        }
    }
}

/**
 * A draggable resize handle sitting between two panes. The grabbable zone is
 * [RESIZE_HIT]-dp thick (easy to hit), transparent, and carries the drag via
 * [dragInput] plus the resize cursor. Centred inside it a thin visible line
 * brightens from [outlineVariant][androidx.compose.material3.ColorScheme.outlineVariant]
 * to [primary][androidx.compose.material3.ColorScheme.primary] on hover, with a
 * short run of grip dots so the handle reads as interactive. [horizontal] is
 * the drag axis: true for a side-by-side split (drag left/right), false for a
 * stacked one (drag up/down).
 */
@Composable
private fun ResizeDivider(horizontal: Boolean, dragInput: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val lineColor = if (hovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val gripColor = if (hovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    // the hit zone spans the full cross axis; its thickness is the grabbable band
    val hit = if (horizontal) Modifier.width(RESIZE_HIT.dp).fillMaxHeight()
    else Modifier.height(RESIZE_HIT.dp).fillMaxWidth()
    Box(
        hit.testTag(PANE_DIVIDER_TAG).hoverable(interaction).resizeCursor(horizontal).then(dragInput),
        contentAlignment = Alignment.Center,
    ) {
        // the thin visible line down the centre of the band
        Box(
            (if (horizontal) Modifier.width(RESIZE_LINE.dp).fillMaxHeight()
            else Modifier.height(RESIZE_LINE.dp).fillMaxWidth())
                .background(lineColor),
        )
        // a short run of dots, stacked along the divider, marking the grip
        val dots = @Composable {
            repeat(3) { Box(Modifier.size(RESIZE_DOT.dp).background(gripColor, CornerSoftSmall)) }
        }
        if (horizontal) Column(
            verticalArrangement = Arrangement.spacedBy(RESIZE_DOT.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { dots() } else Row(
            horizontalArrangement = Arrangement.spacedBy(RESIZE_DOT.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { dots() }
    }
}

/** Two clicks on one tab label this close together rename it. */
private const val DOUBLE_CLICK_MS = 400L

/** Test handle for the resize divider's grabbable band. */
internal const val PANE_DIVIDER_TAG = "pane-divider"

/** Resize handle sizing: grabbable band, visible line, and grip-dot, in dp. */
private const val RESIZE_HIT = 12f
private const val RESIZE_LINE = 2f
private const val RESIZE_DOT = 2f

/** What a pane's border says, most pressing first. */
enum class PaneSignal { Drop, Waiting, Working, Quiet }

/** A drop target outranks all; then waiting on the user; then a turn in flight. */
fun paneSignal(dropTarget: Boolean, waiting: Boolean, working: Boolean): PaneSignal = when {
    dropTarget -> PaneSignal.Drop
    waiting -> PaneSignal.Waiting
    working -> PaneSignal.Working
    else -> PaneSignal.Quiet
}

/** The same, in words, for the header and for a screen reader. */
fun paneSignalLabel(s: PaneSignal): String = when (s) {
    PaneSignal.Waiting -> "waiting on you"
    PaneSignal.Working -> "working"
    else -> ""
}

/**
 * A single session pane: a rounded card with a slim header over its content.
 * The header leads with a status mark, then the [project] and the generated
 * [title], and its split and close controls show on hover or focus. The
 * focused pane carries an accent edge along its top; the others are [dimmed].
 * A pane waiting on you is outlined in the accent whether focused or not.
 */
@Composable
private fun PaneFrame(
    project: String?,
    title: String,
    focused: Boolean,
    waiting: Boolean,
    /** Its session has a turn in flight: a spinner in the header, as on its row in the session list. */
    working: Boolean = false,
    /** Another pane in this tab has focus: lay a faint scrim over this one. */
    dimmed: Boolean = false,
    /** This pane is the one being dragged: fade it so it reads as "picked up". */
    dragging: Boolean = false,
    /** A live drag would drop here: draw the primary border + tinted scrim. */
    dropTarget: Boolean = false,
    onFocus: () -> Unit,
    /** Something inside the pane took keyboard focus while another pane was focused. */
    onFocusInside: () -> Unit = {},
    onSplit: (SplitDir) -> Unit,
    onClose: () -> Unit,
    onBounds: (Rect) -> Unit,
    /** Drag of the grip began at window point [Offset]. */
    onDragStart: (Offset) -> Unit = {},
    /** Grip drag moved to window point [Offset]. */
    onDragMove: (Offset) -> Unit = {},
    onDrop: (Offset) -> Unit,
    /** Grip drag was cancelled. */
    onDragCancel: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = LocalDesign.current.motion
    val state = paneSignal(dropTarget, waiting, working)
    val tone = when (state) {
        PaneSignal.Drop, PaneSignal.Waiting -> StatusTone.Attention
        PaneSignal.Working -> StatusTone.Working
        PaneSignal.Quiet -> StatusTone.Quiet
    }
    val border by animateColorAsState(when (state) {
        PaneSignal.Drop, PaneSignal.Waiting -> colors.primary
        else -> if (focused) colors.outline else colors.outlineVariant
    }, motion.spec(), label = "paneBorder")
    val scrim by animateFloatAsState(if (dimmed && !dropTarget && state != PaneSignal.Waiting) 0.4f else 0f, motion.spec(), label = "paneDim")
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val controls by animateFloatAsState(if (hovered || focused) 1f else 0f, motion.spec(), label = "paneControls")
    val scrimColor = colors.background
    val accent = colors.primary
    Column(Modifier.fillMaxSize().padding(3.dp)
        .alpha(if (dragging) 0.4f else 1f)
        .clip(Radii.lg)
        .background(colors.background)
        .border(if (state == PaneSignal.Quiet) 1.dp else 1.5.dp, border, Radii.lg)
        .hoverable(hover)
        .semantics { stateDescription = paneSignalLabel(state) }
        .onGloballyPositioned { onBounds(it.boundsInWindow()) }) {
        Row(
            Modifier.fillMaxWidth().height(if (LocalDesign.current.density == io.nisfeb.reins.ui.theme.RowDensity.Compact) 32.dp else 38.dp)
                .background(when {
                    state == PaneSignal.Waiting -> tint(colors.primaryFixed, 0.08f)
                    focused -> colors.surfaceContainer
                    else -> colors.surfaceContainerLow
                })
                .drawBehind {
                    // the focused pane's accent edge, under the card's rounded top
                    if (focused) drawRect(accent, topLeft = Offset(0f, 0f),
                        size = androidx.compose.ui.geometry.Size(size.width, 3.dp.toPx()))
                }
                .clickable(onClick = onFocus).padding(start = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // drag this grip onto another pane to swap their sessions
            var gripOrigin by remember { mutableStateOf(Offset.Zero) }
            // the drag lives across recompositions: call the handlers as they are now
            val start by rememberUpdatedState(onDragStart)
            val move by rememberUpdatedState(onDragMove)
            val drop by rememberUpdatedState(onDrop)
            val cancel by rememberUpdatedState(onDragCancel)
            Text("⠿", color = colors.outline.copy(alpha = 0.4f + 0.6f * controls), style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .onGloballyPositioned { gripOrigin = it.positionInWindow() }
                    .pointerInput(Unit) {
                        var pt = Offset.Zero
                        detectDragGestures(
                            onDragStart = { pt = gripOrigin + it; start(pt) },
                            // where the pointer is, not a sum of deltas: the sum misses the move
                            // that crossed the touch slop, so the drop landed short of the cursor
                            onDrag = { change, _ -> change.consume(); pt = gripOrigin + change.position; move(pt) },
                            onDragEnd = { drop(pt) },
                            onDragCancel = { cancel() },
                        )
                    })
            StatusDot(tone)
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                // project leads; the generated title follows, muted
                Text(project ?: title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                    color = if (focused) colors.onSurface else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false))
                if (project != null) Text("  $title", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f, fill = false))
            }
            // the status in a word, for when colour alone is not enough
            paneSignalLabel(state).takeIf { it.isNotEmpty() }?.let { word ->
                Text(word, maxLines = 1, color = toneColor(tone), style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.background(tint(toneColor(tone), 0.12f), Radii.pill).padding(horizontal = 8.dp, vertical = 2.dp))
            }
            Row(Modifier.alpha(controls)) {
                PaneControl(SplitRightGlyph, "Split right") { onSplit(SplitDir.Vertical) }
                PaneControl(SplitDownGlyph, "Split down") { onSplit(SplitDir.Horizontal) }
                PaneControl(CloseGlyph, "Close pane", onClose)
            }
        }
        val focusedNow by rememberUpdatedState(focused)
        val focusInside by rememberUpdatedState(onFocusInside)
        Box(Modifier.fillMaxSize().onFocusChanged { if (it.hasFocus && !focusedNow) focusInside() }.drawWithContent {
            drawContent()
            // unfocused panes recede; the drop target lights up
            if (scrim > 0f) drawRect(scrimColor.copy(alpha = scrim))
            if (dropTarget) drawRect(accent.copy(alpha = 0.12f))
        }) {
            content()
        }
    }
}

/** A small square header control: a glyph, named by [label] for screen readers and its tooltip. */
@Composable
private fun PaneControl(glyph: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    IconTooltip(label) {
        Box(
            Modifier.size(28.dp).clip(Radii.sm).clickable(onClick = onClick).semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) { androidx.compose.material3.Icon(glyph, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
