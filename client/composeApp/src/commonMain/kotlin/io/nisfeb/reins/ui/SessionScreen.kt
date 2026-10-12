package io.nisfeb.reins.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.OutputContent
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

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(rows) { _, row ->
                    when (row) {
                        is Row.Outgoing -> Bubble(row.text, mine = true)
                        is Row.Event -> EventRow(row.event)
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

@Composable
private fun EventRow(event: SessionEvent) {
    when (event) {
        is SessionEvent.Output -> when (val c = event.content) {
            is OutputContent.Text -> Bubble(c.text, mine = false)
            is OutputContent.ToolUse -> ToolUseRow(c.name, c.input)
            is OutputContent.Raw -> Bubble(c.json, mine = false)
        }
        is SessionEvent.Status -> StatusLine(
            if (event.detail.isBlank()) event.status else "${event.status} — ${event.detail}",
        )
        is SessionEvent.PermissionRequest -> StatusLine("permission requested: ${event.tool}")
        is SessionEvent.Unknown -> StatusLine("· unknown event ·")
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean) {
    val bg = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Surface(
            color = bg,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Text(text, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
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
