package io.nisfeb.reins.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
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
    onOpenSession: (SessionSummary) -> Unit,
    onClearSession: (SessionSummary) -> Unit,
    onClearFinished: () -> Unit,
    onRestartSession: (SessionSummary) -> Unit,
    titleOf: (Sid) -> String,
    waiting: (Sid) -> Boolean,
    onOpenOverlay: (Screen) -> Unit,
    onLogout: () -> Unit,
    pane: @Composable (Sid) -> Unit,
) {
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
                    onOpen = onOpenSession,
                    onClear = onClearSession,
                    onClearFinished = onClearFinished,
                    onRestart = onRestartSession,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            val tab = workspace.active
            if (tab == null) {
                Text("Pick a session", Modifier.align(Alignment.Center), style = MaterialTheme.typography.bodyLarge)
            } else {
                WorkspacePanes(
                    node = tab.root,
                    path = emptyList(),
                    focused = tab.focus,
                    titleOf = titleOf,
                    waiting = waiting,
                    onFocus = { onWorkspace(workspace.focus(it)) },
                    onClose = { onWorkspace(workspace.close(it)) },
                    onResize = { p, r -> onWorkspace(workspace.resize(workspace.activeTab, p, r)) },
                    pane = pane,
                )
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
    waiting: (Sid) -> Boolean,
    onFocus: (Sid) -> Unit,
    onClose: (Sid) -> Unit,
    onResize: (List<Int>, Float) -> Unit,
    pane: @Composable (Sid) -> Unit,
) {
    when (node) {
        is Leaf -> PaneFrame(
            title = titleOf(node.sid),
            focused = focused == node.sid,
            waiting = waiting(node.sid),
            onFocus = { onFocus(node.sid) },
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
                    WorkspacePanes(node.first, path + 0, focused, titleOf, waiting, onFocus, onClose, onResize, pane)
                }
                val second = @Composable {
                    WorkspacePanes(node.second, path + 1, focused, titleOf, waiting, onFocus, onClose, onResize, pane)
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

/** A single session pane: a header (title, focus, close) over its content, with a focus/waiting border. */
@Composable
private fun PaneFrame(
    title: String,
    focused: Boolean,
    waiting: Boolean,
    onFocus: () -> Unit,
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
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal,
                style = MaterialTheme.typography.labelLarge,
            )
            TextButton(onClick = onClose) { Text("✕") }
        }
        Box(Modifier.fillMaxSize()) { content() }
    }
}
