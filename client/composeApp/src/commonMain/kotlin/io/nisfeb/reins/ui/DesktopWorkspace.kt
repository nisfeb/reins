package io.nisfeb.reins.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.Sid

/**
 * The desktop home: a toolbar rail, a toggleable session pane, and the
 * [WorkspaceState] workspace where open sessions tile into resizable panes.
 * Scaffold stage: the rail opens the existing screens as overlays, the left
 * pane reuses [SessionsList], and the workspace renders the split tree with
 * draggable dividers. Live previews, the collapsible finished group, and
 * per-pane split controls come in the polish stage.
 */
@Composable
fun DesktopShell(
    workspace: WorkspaceState,
    onWorkspace: (WorkspaceState) -> Unit,
    paneOpen: Boolean,
    onTogglePane: () -> Unit,
    listSessions: List<SessionSummary>,
    /** Opens a session's store feed; the shell then tiles it into the workspace. */
    onOpenSession: (SessionSummary) -> Unit,
    onClearSession: (SessionSummary) -> Unit,
    onClearFinished: () -> Unit,
    onRestartSession: (SessionSummary) -> Unit,
    titleOf: (Sid) -> String,
    /** A session's project, shown prominent in the pane header; null when unknown. */
    projectOf: (Sid) -> String?,
    waiting: (Sid) -> Boolean,
    /** A live session's last couple of output lines, for the pane row's subtext. */
    preview: (Sid) -> String?,
    /** A refused or failed action to show, dismissable; null shows nothing. */
    problem: String?,
    onClearProblem: () -> Unit,
    onOpenOverlay: (Screen) -> Unit,
    onLogout: () -> Unit,
    pane: @Composable (Sid) -> Unit,
) {
    // how the next opened session tiles the focused pane, and whether in a new tab
    var splitDir by remember { mutableStateOf(SplitDir.Vertical) }
    var newTab by remember { mutableStateOf(false) }
    fun openInto(sum: SessionSummary) {
        onOpenSession(sum)
        onWorkspace(if (newTab) workspace.openInNewTab(sum.sid) else workspace.open(sum.sid, splitDir))
        newTab = false
    }
    Column(Modifier.fillMaxSize()) {
        // refused/failed actions, dismissable (nothing showed them on desktop before)
        if (problem != null) ErrorBanner(problem, onClose = onClearProblem)
        Row(Modifier.fillMaxSize()) {
            // Toolbar rail: glyph buttons that open the existing screens as overlays.
            Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxHeight().width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    RailButton("☰", "Toggle sessions", onTogglePane)
                    RailButton("+", "New session") { onOpenOverlay(Screen.NewSession()) }
                    RailButton("⚙", "Devices") { onOpenOverlay(Screen.Devices) }
                    RailButton("✓", "Tasks") { onOpenOverlay(Screen.Tasks) }
                    RailButton("◐", "Theme") { onOpenOverlay(Screen.Theme) }
                    RailButton("⟳", "Fleet update") { onOpenOverlay(Screen.FleetUpdate) }
                    Spacer(Modifier.weight(1f))
                    RailButton("⏻", "Log out", onLogout)
                }
            }
            if (paneOpen) {
                Surface(Modifier.width(320.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surface) {
                    SessionsList(
                        sessions = listSessions,
                        onOpen = ::openInto,
                        onClear = onClearSession,
                        onClearFinished = onClearFinished,
                        onRestart = onRestartSession,
                        preview = preview,
                        waiting = waiting,
                        collapsibleFinished = true,
                        prominentProject = true,
                    )
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                TabStrip(
                    workspace = workspace, titleOf = titleOf,
                    splitDir = splitDir, onToggleSplitDir = { splitDir = if (splitDir == SplitDir.Vertical) SplitDir.Horizontal else SplitDir.Vertical },
                    newTab = newTab, onToggleNewTab = { newTab = !newTab },
                    onFocusTab = { onWorkspace(workspace.focusTab(it)) },
                    onCloseTab = { onWorkspace(workspace.closeTab(it)) },
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val tab = workspace.active
                    if (tab == null) {
                        Text("Pick a session", Modifier.align(Alignment.Center), style = MaterialTheme.typography.bodyLarge)
                    } else {
                        WorkspacePanes(
                            node = tab.root,
                            path = emptyList(),
                            focused = tab.focus,
                            titleOf = titleOf,
                            projectOf = projectOf,
                            waiting = waiting,
                            onFocus = { onWorkspace(workspace.focus(it)) },
                            // a pane's split control focuses it and aims the next open
                            onSplit = { sid, dir -> onWorkspace(workspace.focus(sid)); splitDir = dir },
                            onClose = { onWorkspace(workspace.close(it)) },
                            onResize = { p, r -> onWorkspace(workspace.resize(workspace.activeTab, p, r)) },
                            pane = pane,
                        )
                    }
                }
            }
        }
    }
}

/**
 * The workspace's tab bar: one chip per tab (its focused session's title, tap
 * to switch, ✕ to close), plus the controls for the next open: the split
 * direction (side by side or stacked) and whether it lands in a new tab.
 */
@Composable
private fun TabStrip(
    workspace: WorkspaceState,
    titleOf: (Sid) -> String,
    splitDir: SplitDir,
    onToggleSplitDir: () -> Unit,
    newTab: Boolean,
    onToggleNewTab: () -> Unit,
    onFocusTab: (Int) -> Unit,
    onCloseTab: (Int) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            workspace.tabs.forEachIndexed { i, tab ->
                val active = i == workspace.activeTab
                Surface(
                    color = if (active) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.padding(2.dp).clickable { onFocusTab(i) },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp)) {
                        Text(titleOf(tab.focus), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            style = MaterialTheme.typography.labelMedium, modifier = Modifier.widthIn(max = 160.dp))
                        TextButton(onClick = { onCloseTab(i) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("✕") }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            // next-open controls: tiling direction, and new-tab arm
            TextButton(onClick = onToggleSplitDir) {
                Text(if (splitDir == SplitDir.Vertical) "split →" else "split ↓", style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = onToggleNewTab) {
                Text(if (newTab) "＋tab ✓" else "＋tab", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun RailButton(glyph: String, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(vertical = 2.dp)) {
        Text(glyph, style = MaterialTheme.typography.titleMedium)
    }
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
    focused: Sid,
    titleOf: (Sid) -> String,
    projectOf: (Sid) -> String?,
    waiting: (Sid) -> Boolean,
    onFocus: (Sid) -> Unit,
    onSplit: (Sid, SplitDir) -> Unit,
    onClose: (Sid) -> Unit,
    onResize: (List<Int>, Float) -> Unit,
    pane: @Composable (Sid) -> Unit,
) {
    when (node) {
        is Leaf -> PaneFrame(
            project = projectOf(node.sid),
            title = titleOf(node.sid),
            focused = focused == node.sid,
            waiting = waiting(node.sid),
            onFocus = { onFocus(node.sid) },
            onSplit = { onSplit(node.sid, it) },
            onClose = { onClose(node.sid) },
        ) { pane(node.sid) }
        is Split -> {
            val sideBySide = node.dir == SplitDir.Vertical
            val ratio by rememberUpdatedState(node.ratio)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val totalPx = with(LocalDensity.current) { (if (sideBySide) maxWidth else maxHeight).toPx() }
                val divider = Modifier
                    .then(if (sideBySide) Modifier.width(6.dp).fillMaxHeight() else Modifier.fillMaxWidth().height(6.dp))
                    .pointerInput(path, totalPx) {
                        var r = 0f
                        detectDragGestures(
                            onDragStart = { r = ratio },
                            onDrag = { change, d ->
                                change.consume()
                                r += (if (sideBySide) d.x else d.y) / totalPx
                                onResize(path, r)
                            },
                        )
                    }
                val first = @Composable {
                    WorkspacePanes(node.first, path + 0, focused, titleOf, projectOf, waiting, onFocus, onSplit, onClose, onResize, pane)
                }
                val second = @Composable {
                    WorkspacePanes(node.second, path + 1, focused, titleOf, projectOf, waiting, onFocus, onSplit, onClose, onResize, pane)
                }
                if (sideBySide) Row(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxHeight().weight(node.ratio)) { first() }
                    Surface(divider, color = MaterialTheme.colorScheme.outlineVariant) {}
                    Box(Modifier.fillMaxHeight().weight(1f - node.ratio)) { second() }
                } else Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().weight(node.ratio)) { first() }
                    Surface(divider, color = MaterialTheme.colorScheme.outlineVariant) {}
                    Box(Modifier.fillMaxWidth().weight(1f - node.ratio)) { second() }
                }
            }
        }
    }
}

/**
 * A single session pane: a header over its content, with a focus/waiting
 * border. The header leads with the [project] (prominent), the generated
 * [title] under it, then split-right, split-down and close controls.
 */
@Composable
private fun PaneFrame(
    project: String?,
    title: String,
    focused: Boolean,
    waiting: Boolean,
    onFocus: () -> Unit,
    onSplit: (SplitDir) -> Unit,
    onClose: () -> Unit,
    content: @Composable () -> Unit,
) {
    val border = when {
        waiting -> MaterialTheme.colorScheme.primary
        focused -> MaterialTheme.colorScheme.outline
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    Column(Modifier.fillMaxSize().padding(2.dp).border((if (waiting) 2 else 1).dp, border)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onFocus).padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Column(Modifier.weight(1f)) {
                // project prominent; the generated title is the secondary line
                Text(project ?: title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge)
                if (project != null) Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = { onSplit(SplitDir.Vertical) }, contentPadding = PaddingValues(horizontal = 6.dp),
                modifier = Modifier.semantics { contentDescription = "Split right" }) { Text("⊞") }
            TextButton(onClick = { onSplit(SplitDir.Horizontal) }, contentPadding = PaddingValues(horizontal = 6.dp),
                modifier = Modifier.semantics { contentDescription = "Split down" }) { Text("⊟") }
            TextButton(onClick = onClose, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("✕") }
        }
        Box(Modifier.fillMaxSize()) { content() }
    }
}
