package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.DEFAULT_PERMISSION_MODE
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MODELS
import io.nisfeb.reins.reins.PERMISSION_MODES
import io.nisfeb.reins.reins.Request
import io.nisfeb.reins.reins.RequestRun
import io.nisfeb.reins.reins.RequestStatus
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.modelLabel
import io.nisfeb.reins.reins.queuePlace
import io.nisfeb.reins.reins.requestRun
import io.nisfeb.reins.reins.requestsByApp
import io.nisfeb.reins.reins.shortShip

/**
 * Feature requests: write one for an app and it waits, held, until Start.
 * Started ones queue per app and run one at a time, each a fresh session.
 * [requests] null: the ship's desk has none (too old), so this says to
 * update it. [dispatch] feeds the app list and Start's machine picker.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RequestsScreen(
    requests: List<Request>?,
    dispatch: Dispatch?,
    onAdd: (app: String, text: String) -> Unit,
    onEdit: (Request, app: String, text: String) -> Unit,
    onStart: (Request, RequestRun) -> Unit,
    onUnqueue: (Request) -> Unit,
    onMove: (Request, up: Boolean) -> Unit,
    onStop: (Request) -> Unit,
    onRemove: (Request) -> Unit,
    onOpen: (Request) -> Unit,
    onBack: () -> Unit,
) {
    // the write/edit form: null closed; a request to edit, or a blank one
    var writing by remember { mutableStateOf<Request?>(null) }
    var newOne by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf<Request?>(null) }
    var removing by remember { mutableStateOf<Request?>(null) }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Feature requests") },
            navigationIcon = { BackIcon(onBack) },
            actions = { if (requests != null) TextButton(onClick = { newOne = true }) { Text("New request") } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when {
                requests == null -> Text("This ship's desk has no feature requests yet. Update it (protocol 14) to use them.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                requests.isEmpty() -> Text("None yet. Write one for an app; it waits until you start it.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    requestsByApp(requests).forEach { (app, list) ->
                        item(key = "app:$app") {
                            Text(app, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp))
                        }
                        items(list, key = { it.id }) { r ->
                            RequestCard(r, queuePlace(r, requests),
                                onStart = { starting = r }, onEdit = { writing = r }, onUnqueue = { onUnqueue(r) },
                                onMove = { up -> onMove(r, up) }, onStop = { onStop(r) },
                                onRemove = { removing = r }, onOpen = { onOpen(r) })
                        }
                    }
                }
            }
        }
    }
    if (newOne || writing != null) {
        val r = writing
        WriteForm(r, dispatch, onCancel = { newOne = false; writing = null }) { app, text ->
            if (r == null) onAdd(app, text) else onEdit(r, app, text)
            newOne = false; writing = null
        }
    }
    starting?.let { r ->
        StartForm(r, dispatch, onCancel = { starting = null }) { run -> onStart(r, run); starting = null }
    }
    removing?.let { r ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Delete this request?") },
            text = { Text(r.text, maxLines = 4, overflow = TextOverflow.Ellipsis) },
            confirmButton = { TextButton(onClick = { onRemove(r); removing = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** What a request's status reads as: "Held", "Queued · 2nd", "Running", "Done", "Stopped". */
fun requestStatusLabel(r: Request, place: Int?): String = when (r.status) {
    RequestStatus.Held -> "Held"
    RequestStatus.Queued -> if (place == 1) "Queued · next" else "Queued · #${place ?: "?"}"
    RequestStatus.Running -> "Running"
    RequestStatus.Done -> "Done"
    RequestStatus.Stopped -> "Stopped"
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RequestCard(
    r: Request, place: Int?,
    onStart: () -> Unit, onEdit: () -> Unit, onUnqueue: () -> Unit, onMove: (Boolean) -> Unit,
    onStop: () -> Unit, onRemove: () -> Unit, onOpen: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(requestStatusLabel(r, place), style = MaterialTheme.typography.labelMedium,
                    color = when (r.status) {
                        RequestStatus.Running -> MaterialTheme.colorScheme.primary
                        RequestStatus.Stopped -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }, modifier = Modifier.weight(1f))
                r.run?.let { Text(shortShip(it.host), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Text(r.text, maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            if (r.note.isNotBlank() && r.note != "done") Text(r.note, style = MaterialTheme.typography.labelSmall,
                color = if (r.status == RequestStatus.Stopped) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                when (r.status) {
                    RequestStatus.Held -> {
                        TextButton(onClick = onStart) { Text("Start") }
                        TextButton(onClick = onEdit) { Text("Edit") }
                        TextButton(onClick = onRemove) { Text("Delete") }
                    }
                    RequestStatus.Queued -> {
                        TextButton(onClick = { onMove(true) }, modifier = Modifier.semantics { contentDescription = "Move up" }) { Text("↑") }
                        TextButton(onClick = { onMove(false) }, modifier = Modifier.semantics { contentDescription = "Move down" }) { Text("↓") }
                        TextButton(onClick = onEdit) { Text("Edit") }
                        TextButton(onClick = onUnqueue) { Text("Back to held") }
                    }
                    RequestStatus.Running -> {
                        TextButton(onClick = onOpen) { Text("Open") }
                        TextButton(onClick = onStop) { Text("Stop") }
                    }
                    RequestStatus.Done, RequestStatus.Stopped -> {
                        if (r.sid != null) TextButton(onClick = onOpen) { Text("Open") }
                        TextButton(onClick = onStart) { Text("Start again") }
                        TextButton(onClick = onEdit) { Text("Edit") }
                        TextButton(onClick = onRemove) { Text("Delete") }
                    }
                }
            }
        }
    }
}

/** Write a request, or edit one: its app and what you want. */
@Composable
private fun WriteForm(r: Request?, dispatch: Dispatch?, onCancel: () -> Unit, onSave: (app: String, text: String) -> Unit) {
    var app by remember { mutableStateOf(r?.app ?: "") }
    var text by remember { mutableStateOf(r?.text ?: "") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (r == null) "New feature request" else "Edit request") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Choice("App", app.ifBlank { "Pick an app" }, dispatch?.projects.orEmpty().map { it.name }) { app = it }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it }, label = { Text("What should it do?") }, minLines = 5,
                    modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(app, text.trim()) }, enabled = app.isNotBlank() && text.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Start: where it runs, preset to the app's best machine, as New session does. */
@Composable
private fun StartForm(r: Request, dispatch: Dispatch?, onCancel: () -> Unit, onStart: (RequestRun) -> Unit) {
    val machines = dispatch?.projects?.firstOrNull { it.name == r.app }?.machines.orEmpty()
    var ship by remember { mutableStateOf(r.run?.host ?: machines.firstOrNull()?.ship ?: "") }
    var account by remember { mutableStateOf(dispatch?.accounts?.firstOrNull()?.account) }
    var model by remember { mutableStateOf("default") }
    var mode by remember { mutableStateOf(DEFAULT_PERMISSION_MODE) }
    val labelOf = LocalAccountLabel.current
    val cwd = machines.firstOrNull { it.ship == ship }?.path ?: r.run?.cwd.orEmpty()
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Start: ${r.app}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (machines.isEmpty() && r.run == null) Text("No machine has ${r.app}.", color = MaterialTheme.colorScheme.error)
                Choice("Machine", if (ship.isBlank()) "Pick a machine" else shortShip(ship), machines.map { it.ship }, show = ::shortShip) { ship = it }
                val accounts = dispatch?.accounts.orEmpty().map { it.account }
                if (accounts.isNotEmpty()) Choice("Account", account?.let { a -> ship.ifBlank { null }?.let { labelOf(it, a) } ?: a } ?: "Default",
                    accounts, show = { a -> ship.ifBlank { null }?.let { labelOf(it, a) } ?: a }) { account = it }
                Choice("Model", modelLabel(model), MODELS.map { it.first }, show = ::modelLabel) { model = it }
                Choice("Permission mode", modeLabel(mode), PERMISSION_MODES.map { it.first }, show = ::modeLabel) { mode = it }
                Text("It waits its turn behind any other request for ${r.app} already started.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = { onStart(requestRun(r.app, ship, cwd, account, model, mode)) },
                enabled = ship.isNotBlank() && cwd.isNotBlank()) { Text("Start") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun Choice(label: String, current: String, options: List<String>, show: (String) -> String = { it }, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = label }) { Text(current) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { o -> DropdownMenuItem(text = { Text(show(o)) }, onClick = { open = false; onPick(o) }) }
            }
        }
    }
}
