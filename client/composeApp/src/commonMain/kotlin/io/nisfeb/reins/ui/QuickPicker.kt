package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.isGeneral
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.ui.theme.Radii

/**
 * One choice in a [QuickPicker]: what it is called, a muted [detail] under
 * it, a [hint] at the right (a shortcut, an age), an optional [leading] mark,
 * and what picking it does. [newTab] is true when it was picked with Shift.
 */
class PickItem(
    val key: String,
    val title: String,
    val detail: String? = null,
    val hint: String? = null,
    /** Extra text the filter matches on but does not show. */
    val keywords: String = "",
    val leading: (@Composable () -> Unit)? = null,
    val onPick: (newTab: Boolean) -> Unit,
)

/**
 * How well [query] matches [text], lower is better, or null for no match.
 * Every query character must appear in order (case-insensitive). A run of
 * the whole query beats a scattered match, and an earlier one beats a later
 * one; a match starting a word beats one inside it.
 */
fun fuzzyScore(query: String, text: String): Int? {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return 0
    val t = text.lowercase()
    val at = t.indexOf(q)
    if (at >= 0) {
        val wordStart = at == 0 || !t[at - 1].isLetterOrDigit()
        return at + if (wordStart) 0 else 50
    }
    // scattered: in order, scored by how far the characters are spread
    var i = 0
    var first = -1
    var last = -1
    for ((j, c) in t.withIndex()) {
        if (i < q.length && c == q[i]) {
            if (first < 0) first = j
            last = j
            i++
        }
    }
    if (i < q.length) return null
    return 1000 + (last - first) + first
}

/** [items] matching [query], best first; a blank query keeps them all in order. */
fun rankPicks(query: String, items: List<PickItem>): List<PickItem> {
    if (query.isBlank()) return items
    return items.mapNotNull { item ->
        val hay = listOf(item.title, item.detail.orEmpty(), item.keywords).joinToString(" ")
        // the best of the title alone and of everything, so a title hit leads
        val s = listOfNotNull(fuzzyScore(query, item.title), fuzzyScore(query, hay)?.plus(10)).minOrNull()
        s?.let { item to it }
    }.sortedBy { it.second }.map { it.first }
}

/**
 * A floating search-and-pick overlay over the whole window: a field, then the
 * [items] that match it. Up and Down move, Enter picks (Shift+Enter passes
 * newTab), Esc or a click outside dismisses.
 */
@Composable
fun QuickPicker(
    placeholder: String,
    items: List<PickItem>,
    onDismiss: () -> Unit,
    /** Shown when nothing matches. */
    empty: String = "Nothing matches",
) {
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableIntStateOf(0) }
    val shown = remember(query, items) { rankPicks(query, items) }
    if (selected >= shown.size) selected = (shown.size - 1).coerceAtLeast(0)
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(selected) { if (shown.isNotEmpty()) list.animateScrollToItem(selected) }
    fun pick(i: Int, newTab: Boolean) {
        val item = shown.getOrNull(i) ?: return
        onDismiss()
        item.onPick(newTab)
    }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(colors.scrim.copy(alpha = 0.2f))
            .clickable(interactionSource = null, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.TopCenter,
    ) {
        Surface(
            color = colors.surfaceContainerHigh, shape = Radii.lg, shadowElevation = 16.dp, tonalElevation = 2.dp,
            modifier = Modifier.padding(top = 72.dp, start = 24.dp, end = 24.dp).widthIn(max = 640.dp).fillMaxWidth()
                .border(1.dp, colors.outlineVariant, Radii.lg)
                // a click inside the card is not a click outside it
                .clickable(interactionSource = null, indication = null) {},
        ) {
            Column {
                BasicTextField(
                    value = query,
                    onValueChange = { query = it; selected = 0 },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)
                        .focusRequester(focus)
                        .semantics { contentDescription = placeholder }
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (ev.key) {
                                Key.DirectionDown -> { if (shown.isNotEmpty()) selected = (selected + 1) % shown.size; true }
                                Key.DirectionUp -> { if (shown.isNotEmpty()) selected = (selected - 1 + shown.size) % shown.size; true }
                                Key.Enter, Key.NumPadEnter -> { pick(selected, ev.isShiftPressed); true }
                                Key.Escape -> { onDismiss(); true }
                                else -> false
                            }
                        },
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) Text(placeholder, style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
                            inner()
                        }
                    },
                )
                HorizontalDivider(color = colors.outlineVariant)
                if (shown.isEmpty()) {
                    Text(empty, Modifier.padding(18.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                } else LazyColumn(Modifier.heightIn(max = 420.dp).padding(6.dp), state = list) {
                    itemsIndexed(shown, key = { _, it -> it.key }) { i, item ->
                        PickRow(item, selected = i == selected, onHover = { selected = i }, onClick = { pick(i, false) })
                    }
                }
            }
        }
    }
}

@Composable
private fun PickRow(item: PickItem, selected: Boolean, onHover: () -> Unit, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered) onHover() }
    Row(
        Modifier.fillMaxWidth().clip(Radii.md)
            .background(if (selected) colors.primaryFixed.copy(alpha = 0.14f).compositeOver(colors.surfaceContainerHigh) else colors.surfaceContainerHigh)
            .hoverable(hover).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item.leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = colors.onSurface)
            item.detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant)
            }
        }
        item.hint?.let {
            Spacer(Modifier.width(4.dp))
            Text(it, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
        }
    }
}

/**
 * The session picker's choices: live sessions most pressing first (needs you,
 * working, idle), then finished ones newest first. Each says what it is doing.
 */
fun sessionPicks(
    sessions: List<io.nisfeb.reins.reins.SessionSummary>,
    waiting: (io.nisfeb.reins.reins.Sid) -> Boolean,
    activity: (io.nisfeb.reins.reins.Sid) -> String?,
    preview: (io.nisfeb.reins.reins.Sid) -> String?,
    open: Set<io.nisfeb.reins.reins.Sid>,
    onOpen: (io.nisfeb.reins.reins.SessionSummary, newTab: Boolean) -> Unit,
): List<PickItem> {
    val status = sessions.associate { it.sid to io.nisfeb.reins.reins.rowStatus(it, waiting(it.sid), activity(it.sid), preview(it.sid)) }
    return sessions
        .sortedWith(compareBy<io.nisfeb.reins.reins.SessionSummary> { status.getValue(it.sid).group.ordinal }.thenByDescending { it.active })
        .map { s ->
            val st = status.getValue(s.sid)
            val where = listOf(s.project.ifBlank { if (s.isGeneral()) "General" else "" }, shortShip(s.host)).filter { it.isNotBlank() }.joinToString(" · ")
            PickItem(
                key = s.sid.toString(),
                title = s.displayTitle(),
                detail = listOfNotNull(where, st.message).filter { it.isNotBlank() }.joinToString("  ·  "),
                hint = if (s.sid in open) "open" else null,
                keywords = s.agentId,
                leading = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width(14.dp), contentAlignment = Alignment.Center) { StatusDot(st.tone) }
                    AgentCapsule(s.agentId)
                } },
                onPick = { newTab -> onOpen(s, newTab) },
            )
        }
}

/**
 * The command palette's choices: every keyboard command with its chord, then
 * the screens the rail and Settings reach.
 */
fun commandPicks(keymap: Keymap, run: (KeyCommand) -> Unit, openOverlay: (Screen) -> Unit): List<PickItem> {
    val commands = KeyCommand.entries
        .filter { it != KeyCommand.CommandPalette }
        .map { c -> PickItem("cmd-" + c.name, c.label, hint = keymap.chordFor(c)?.label, onPick = { run(c) }) }
    val screens = listOf(
        "New project" to Screen.NewProject,
        "Board" to Screen.Tasks,
        "Schedules" to Screen.Schedules,
        "Machines" to Screen.Machines(),
        "Accounts" to Screen.Machines(accounts = true),
        "Settings" to Screen.Settings(),
        "Look" to Screen.Settings(SettingsSection.Theme),
        "Keyboard shortcuts" to Screen.Settings(SettingsSection.Keyboard),
        "Backups" to Screen.Settings(SettingsSection.Backups),
        "About reins" to Screen.Settings(SettingsSection.About),
    ).filter { (label, _) -> commands.none { it.title == label } }
        .map { (label, screen) -> PickItem("screen-$label", label, detail = "Open", onPick = { openOverlay(screen) }) }
    return commands + screens
}
