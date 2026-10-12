package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.PERMISSION_MODES
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState

/** One row in the rendered transcript: either a server event or a local echo. */
private sealed interface Row {
    data class Event(val event: SessionEvent) : Row
    data class Outgoing(val text: String) : Row
}

/**
 * The conversational session view: a scrolling transcript, a composer, the
 * permission dialog, a status chip and an End action. User turns are echoed
 * optimistically as right-aligned bubbles appended after the server log.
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
    onResume: (() -> Unit)? = null,
    onSetMode: (String) -> Unit = {},
) {
    var draft by remember { mutableStateOf("") }
    val outgoing = remember { mutableStateListOf<String>() }
    val listState = rememberLazyListState()

    val rows: List<Row> =
        state.log.map { Row.Event(it.second) } + outgoing.map { Row.Outgoing(it) }

    // Auto-scroll to the newest row whenever the transcript grows.
    LaunchedEffect(rows.size) {
        if (rows.isNotEmpty()) listState.animateScrollToItem(rows.size - 1)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        if (state.status.isNotBlank()) {
                            Text(state.status, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    state.mode?.let { ModeChip(it, onSetMode) }
                    onResume?.let { TextButton(onClick = it) { Text("Resume") } }
                    TextButton(onClick = onEnd) { Text("End") }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            state.error?.let {
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(it, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.reconnecting) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text("reconnecting…", modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall)
                }
            }

            // One SelectionContainer over the whole transcript, as talon's
            // AssistantScreen does, so a drag or long-press can select
            // across messages and Ctrl+C copies on desktop. The Box holds
            // the weight: SelectionContainer does not pass it on, and the
            // composer would be pushed off screen.
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                SelectionContainer {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(rows) { _, row ->
                            when (row) {
                                is Row.Outgoing -> MessageRow(rawCopyItems(row.text)) {
                                    Bubble(row.text, mine = true)
                                }
                                is Row.Event -> EventRow(row.event)
                            }
                        }
                    }
                }
            }

            // Composer.
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    draft, { draft = it },
                    placeholder = { Text("Message…") },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        val t = draft.trim()
                        if (t.isNotEmpty()) {
                            outgoing.add(t)
                            onSend(t)
                            draft = ""
                        }
                    },
                    enabled = draft.isNotBlank(),
                ) { Text("Send") }
            }
        }
    }

    state.pendingPermission?.let { req ->
        AlertDialog(
            onDismissRequest = { /* require an explicit verdict */ },
            title = { Text("Permission: ${req.tool}") },
            text = {
                Text(
                    prettyJson(req.input),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = { onAnswerPermission(req.reqId, true) }) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = { onAnswerPermission(req.reqId, false) }) { Text("Deny") }
            },
        )
    }
}

/**
 * The session's permission mode as a top-bar chip. Shown only once the agent
 * has reported a mode (Claude Code does; other agents never do). Tapping it
 * opens the four modes; the chip follows what the agent reports back.
 */
@Composable
private fun ModeChip(mode: String, onSetMode: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { open = true },
            modifier = Modifier.semantics { contentDescription = "Permission mode" },
        ) { Text(modeLabel(mode)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            PERMISSION_MODES.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = { open = false; if (value != mode) onSetMode(value) },
                )
            }
        }
    }
}

@Composable
private fun EventRow(event: SessionEvent) {
    when (event) {
        is SessionEvent.Output -> when (val c = event.content) {
            is OutputContent.Text -> MessageRow(markdownCopyItems(c.text)) {
                Bubble(c.text, mine = false, markdown = true)
            }
            is OutputContent.ToolUse -> MessageRow(listOf("Copy" to "${c.name}: ${c.input}")) {
                ToolUseRow(c.name, c.input)
            }
            is OutputContent.Raw -> MessageRow(listOf("Copy" to c.json)) {
                Bubble(c.json, mine = false)
            }
            is OutputContent.Mode -> StatusLine("mode: ${modeLabel(c.mode)}")
        }
        is SessionEvent.Status -> StatusLine(
            if (event.detail.isBlank()) event.status else "${event.status} — ${event.detail}",
        )
        is SessionEvent.PermissionRequest -> StatusLine("permission requested: ${event.tool}")
        is SessionEvent.Unknown -> StatusLine("· unknown event ·")
    }
}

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
private fun MessageRow(items: List<Pair<String, String>>, content: @Composable () -> Unit) {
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
                    menuOpen -> MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                    hovered -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                    else -> Color.Transparent
                },
                RoundedCornerShape(8.dp),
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
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { menuOpen = true }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean, markdown: Boolean = false) {
    val bg = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Surface(
            color = bg,
            shape = MaterialTheme.shapes.medium,
            // Agent markdown gets room for code and tables; the user's own
            // bubbles stay narrow.
            modifier = Modifier.widthIn(max = if (markdown) 720.dp else 320.dp),
        ) {
            if (markdown) {
                MarkdownText(text, modifier = Modifier.padding(12.dp))
            } else {
                Text(text, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ToolUseRow(name: String, input: String) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Surface(
            color = MaterialTheme.colorScheme.tertiaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text("🔧 $name", fontWeight = FontWeight.SemiBold)
                if (input.isNotBlank()) {
                    Text(
                        input,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(text: String) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val prettyJsonFormat = kotlinx.serialization.json.Json { prettyPrint = true }

/** Best-effort pretty indent of a JSON string for the permission dialog. */
private fun prettyJson(raw: String): String =
    runCatching {
        val el = prettyJsonFormat.parseToJsonElement(raw)
        prettyJsonFormat.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), el)
    }.getOrDefault(raw)
