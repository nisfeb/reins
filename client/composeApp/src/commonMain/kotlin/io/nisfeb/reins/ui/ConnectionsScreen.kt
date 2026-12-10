package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.ConnEvent
import io.nisfeb.reins.reins.ConnKind
import io.nisfeb.reins.reins.ConnOutcome
import io.nisfeb.reins.reins.SecretDraft
import io.nisfeb.reins.reins.scopesFor
import io.nisfeb.reins.reins.ConnScope
import io.nisfeb.reins.reins.ConnStatus
import io.nisfeb.reins.reins.Connection
import io.nisfeb.reins.reins.GENERAL_GRANT
import io.nisfeb.reins.reins.GmailDraft
import io.nisfeb.reins.reins.GoogleSignIn
import io.nisfeb.reins.reins.ImapDraft
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.connStatusLabel
import io.nisfeb.reins.reins.localTime
import io.nisfeb.reins.reins.parseAllowlist
import io.nisfeb.reins.reins.shortShip

/** What the Connections screen asks of its caller; each is one `reins-connection` poke. */
class ConnectionActions(
    val put: (ImapDraft) -> Unit,
    /** A Gmail sign-in's result, with its refresh token: goes to the host like a password. */
    val putGmail: (GmailDraft, String) -> Unit = { _, _ -> },
    val grant: (Connection, String, Set<ConnScope>) -> Unit,
    val confirm: (Connection, Set<ConnScope>) -> Unit,
    val allow: (Connection, List<String>) -> Unit,
    val rename: (Connection, String) -> Unit,
    val check: (Connection) -> Unit,
    val remove: (Connection) -> Unit,
    /** A plain secret's value: goes to the host like a password. */
    val putSecret: (SecretDraft) -> Unit = {},
    /** Its activity, newest first; null when it can't be read (an older desk). */
    val log: suspend (Connection) -> List<ConnEvent>? = { null },
)

/**
 * Settings > Connections: mail accounts sessions may use. Each is kept on
 * one machine, whose harness holds its password; a project's sessions on
 * that machine get what its grant allows. [connections] null: the desk is
 * older than protocol 20. [machines] are the ships a connection may live
 * on (ours first); [projects] the names a grant may name.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ConnectionsScreen(
    connections: List<Connection>?,
    machines: List<String>,
    projects: List<String>,
    actions: ConnectionActions,
    onBack: () -> Unit,
    embedded: Boolean = false,
    /** Gmail's browser sign-in; null where this device has none (the phone). */
    signIn: GoogleSignIn? = null,
    /** Why adding is off (this ship is only a member of every machine), or null; [machines] are the ones it may add to. */
    lockedReason: String? = null,
) {
    var adding by remember { mutableStateOf<ImapDraft?>(null) }
    var gmail by remember { mutableStateOf<GmailDraft?>(null) }
    var secret by remember { mutableStateOf<SecretDraft?>(null) }
    var removing by remember { mutableStateOf<Connection?>(null) }
    val body = @Composable { mod: Modifier ->
        Column(mod.fillMaxSize()) {
            if (connections == null) {
                Text("This ship's desk has no connections yet. Update it (protocol 20) to use them.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Mail accounts and secrets your sessions may use. Each stays on the machine that keeps it.",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { adding = ImapDraft(host = machines.firstOrNull().orEmpty()) }, enabled = machines.isNotEmpty()) {
                        Text("Add mail account")
                    }
                    if (signIn != null) TextButton(onClick = { gmail = GmailDraft(host = machines.firstOrNull().orEmpty()) },
                        enabled = machines.isNotEmpty()) { Text("Add Gmail") }
                    TextButton(onClick = { secret = SecretDraft(host = machines.firstOrNull().orEmpty()) },
                        enabled = machines.isNotEmpty()) { Text("Add secret") }
                }
                if (lockedReason != null) Text(lockedReason, Modifier.padding(horizontal = 16.dp).testTag("ownerOnly"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (connections.isEmpty()) Text("No connections yet.", Modifier.padding(16.dp))
                LazyColumn(Modifier.fillMaxSize()) {
                    items(connections, key = { it.id }) { c ->
                        ConnectionCard(c, projects, actions,
                            onReplace = {
                                when (c.kind) {
                                    ConnKind.Gmail -> gmail = GmailDraft(id = c.id, name = c.name, host = c.host)
                                    ConnKind.Secret -> secret = SecretDraft(id = c.id, name = c.name, host = c.host, env = c.address)
                                    ConnKind.Imap -> adding = replaceDraft(c)
                                }
                            },
                            canReplace = c.kind != ConnKind.Gmail || signIn != null,
                            onRemove = { removing = c })
                    }
                }
            }
        }
    }
    if (embedded) body(Modifier) else Scaffold(topBar = {
        ReinsTopBar(title = { Text("Connections") }, navigationIcon = { BackIcon(onBack) })
    }) { pad -> body(Modifier.padding(pad)) }

    adding?.let { d ->
        ImapForm(d, machines, onCancel = { adding = null }, onSave = { actions.put(it); adding = null })
    }
    secret?.let { d ->
        SecretForm(d, machines, onCancel = { secret = null }, onSave = { actions.putSecret(it); secret = null })
    }
    gmail?.let { d ->
        if (signIn != null) GmailForm(d, machines, signIn, onCancel = { gmail = null }, onDone = { g, token -> actions.putGmail(g, token); gmail = null })
    }
    removing?.let { c ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove \"${c.name}\"?") },
            text = { Text(if (c.kind == ConnKind.Secret) "${shortShip(c.host)} forgets its value and no session gets it."
                else "${shortShip(c.host)} forgets its password and no session can use it. The account itself is untouched.") },
            confirmButton = { TextButton(onClick = { actions.remove(c); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** The form again for a connection whose password changed: same id, machine and servers, the password empty. */
private fun replaceDraft(c: Connection) = ImapDraft(id = c.id, name = c.name, host = c.host, address = c.address)

private fun statusTone(s: ConnStatus): StatusTone = when (s) {
    ConnStatus.Ok -> StatusTone.Done
    ConnStatus.Failing, ConnStatus.Gone -> StatusTone.Error
    ConnStatus.Reauth -> StatusTone.Attention
    ConnStatus.Unknown -> StatusTone.Quiet
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ConnectionCard(
    c: Connection, projects: List<String>, actions: ConnectionActions,
    onReplace: () -> Unit, onRemove: () -> Unit, canReplace: Boolean = true,
) {
    var open by remember(c.id) { mutableStateOf(false) }
    var activity by remember(c.id) { mutableStateOf(false) }
    var renaming by remember(c.id) { mutableStateOf<String?>(null) }
    ReinsCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOf(c.kind.label, "kept on ${shortShip(c.host)}").joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TonePill(connStatusLabel(c), statusTone(c.status))
            }
            val said = listOfNotNull(c.detail.ifBlank { null }.takeIf { c.status != ConnStatus.Ok },
                c.checked?.let { "checked ${localTime(it)}" }).joinToString(" · ")
            if (said.isNotBlank()) Text(said, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp),
                color = if (c.status == ConnStatus.Ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            val granted = c.grants.filterValues { it.isNotEmpty() }
            Text(
                if (granted.isEmpty()) "No project may use it yet"
                else "Used by " + granted.keys.sortedWith(compareBy({ it != GENERAL_GRANT }, { it })).joinToString(", ") { grantName(it) },
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp),
            )
            if (open) Access(c, projects, actions)
            if (activity) Activity(c, actions)
            FlowRow(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { open = !open }) { Text(if (open) "Hide access" else "Access") }
                TextButton(onClick = { activity = !activity }) { Text(if (activity) "Hide activity" else "Activity") }
                TextButton(onClick = { actions.check(c) }) { Text("Check") }
                if (canReplace) TextButton(onClick = onReplace) {
                    Text(when {
                        c.kind == ConnKind.Gmail -> "Sign in again"
                        c.kind == ConnKind.Secret -> "New value"
                        c.status == ConnStatus.Failing || c.status == ConnStatus.Gone -> "Fix password"
                        else -> "New password"
                    })
                }
                TextButton(onClick = { renaming = c.name }) { Text("Rename") }
                TextButton(onClick = onRemove) { Text("Remove") }
            }
        }
    }
    renaming?.let { n ->
        val ok = n.isNotBlank() && n.trim().encodeToByteArray().size <= io.nisfeb.reins.reins.CONN_NAME_MAX_BYTES
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename") },
            text = { OutlinedTextField(n, { renaming = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(enabled = ok, onClick = { actions.rename(c, n.trim()); renaming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
}

private fun grantName(p: String) = if (p == GENERAL_GRANT) "chats without a project" else p

/**
 * Who may use it and how: a row per project (chats without one first),
 * each with its scopes; which scopes ask you first; and who a send may
 * reach. Each change is its own poke.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Access(c: Connection, projects: List<String>, actions: ConnectionActions) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        FieldHeader("Who may use it")
        Text("A session gets it only on ${shortShip(c.host)}, the machine that keeps it.",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val rows = listOf(GENERAL_GRANT) + (projects + c.grants.keys.filter { it != GENERAL_GRANT }).distinct().sorted()
        if (c.kind == ConnKind.Secret) Text(
            "A session granted Use gets it as \$${c.address.ifBlank { "its variable" }} and can read the value. Grant it only where you trust the session with it.",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        rows.forEach { p ->
            val have = c.grants[p].orEmpty()
            Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(if (p == GENERAL_GRANT) "Chats without a project" else p, style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (have.isNotEmpty()) FontWeight.SemiBold else FontWeight.Normal)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    scopesFor(c.kind).forEach { s ->
                        val on = s in have
                        ChoiceChip(selected = on, onClick = { actions.grant(c, p, if (on) have - s else have + s) },
                            label = { Text(s.label) },
                            modifier = Modifier.semantics { contentDescription = "${s.label} for ${grantName(p)}: ${if (on) "on" else "off"}" })
                    }
                }
            }
        }
        // a secret has no calls to ask about, nor anyone to send to
        if (!c.kind.mail) return@Column
        Spacer(Modifier.height(8.dp))
        FieldHeader("Ask me first")
        Text("A session waits for your yes before it does these.",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            scopesFor(c.kind).filter { it != ConnScope.Read }.forEach { s ->
                val on = s in c.confirm
                ChoiceChip(selected = on, onClick = { actions.confirm(c, if (on) c.confirm - s else c.confirm + s) },
                    label = { Text(s.label) })
            }
        }
        Spacer(Modifier.height(8.dp))
        AllowEditor(c, actions)
    }
}

@Composable
private fun AllowEditor(c: Connection, actions: ConnectionActions) {
    val saved = c.allow.joinToString("\n")
    var text by remember(c.id, saved) { mutableStateOf(saved) }
    val (list, bad) = parseAllowlist(text)
    val over = list.size > io.nisfeb.reins.reins.CONN_ALLOW_MAX
    FieldHeader("Who it may send to")
    Text("One per line: an address, @domain.com for a whole domain, or * for anyone. Empty sends to no one.",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(text, { text = it }, minLines = 2, modifier = Modifier.fillMaxWidth(), isError = bad != null || over)
    when {
        bad != null -> Text("Not an address or @domain: $bad", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
        over -> Text("At most ${io.nisfeb.reins.reins.CONN_ALLOW_MAX} entries", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
        "*" in list -> Text("* lets a session mail anyone.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
    }
    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
        TextButton(enabled = bad == null && !over && list != c.allow, onClick = { actions.allow(c, list) }) { Text("Save list") }
    }
}

/** Add an IMAP account (Fastmail's servers filled in), or give one a new password. */
@Composable
private fun ImapForm(start: ImapDraft, machines: List<String>, onCancel: () -> Unit, onSave: (ImapDraft) -> Unit) {
    var d by remember { mutableStateOf(start) }
    var servers by remember { mutableStateOf(false) }
    val replacing = start.id != null
    FormDialog(
        changed = d != start,
        onCancel = onCancel,
        title = { Text(if (replacing) "New password for ${start.name}" else "Add mail account") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!replacing) {
                    OutlinedTextField(d.name, { d = d.copy(name = it) }, label = { Text("Name") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Choice("Kept on", if (d.host.isBlank()) "Pick a machine" else shortShip(d.host), machines, show = ::shortShip) {
                        d = d.copy(host = it)
                    }
                    Text("Its harness holds the password, and only sessions there can use it.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(d.address, { d = d.copy(address = it) }, label = { Text("Email address") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(d.password, { d = d.copy(password = it) }, label = { Text("App password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                Text("For Fastmail: Settings > Privacy & Security > App passwords, with IMAP and SMTP access.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { servers = !servers }) { Text(if (servers) "Hide servers" else "Servers (Fastmail's)") }
                if (servers) {
                    OutlinedTextField(d.user, { d = d.copy(user = it) }, label = { Text("Login, if not the address") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    Row {
                        OutlinedTextField(d.imapHost, { d = d.copy(imapHost = it) }, label = { Text("IMAP server") }, singleLine = true,
                            modifier = Modifier.weight(1f))
                        PortField(d.imapPort) { d = d.copy(imapPort = it) }
                    }
                    Row {
                        OutlinedTextField(d.smtpHost, { d = d.copy(smtpHost = it) }, label = { Text("SMTP server") }, singleLine = true,
                            modifier = Modifier.weight(1f))
                        PortField(d.smtpPort) { d = d.copy(smtpPort = it) }
                    }
                }
                d.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(d) }, enabled = d.problem == null) { Text(if (replacing) "Save" else "Add") } },
    )
}

@Composable
private fun PortField(value: Int, onValue: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(text, { t -> text = t.filter(Char::isDigit).take(5); onValue(text.toIntOrNull() ?: 0) },
        label = { Text("Port") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(96.dp).padding(start = 8.dp))
}

/**
 * Add a Gmail account, or sign one in again: the user's own OAuth client
 * (a Desktop app client in their Google Cloud project, with the Gmail API
 * on), then Google's consent page in the browser. The refresh token it
 * ends in goes to the host and is not kept here; nor are the client's id
 * and secret, so signing in again asks for them again.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun GmailForm(start: GmailDraft, machines: List<String>, signIn: GoogleSignIn, onCancel: () -> Unit, onDone: (GmailDraft, String) -> Unit) {
    var d by remember { mutableStateOf(start) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val again = start.id != null
    FormDialog(
        changed = d != start,
        onCancel = onCancel,
        title = { Text(if (again) "Sign ${start.name} in again" else "Add Gmail") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!again) {
                    OutlinedTextField(d.name, { d = d.copy(name = it) }, label = { Text("Name") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Choice("Kept on", if (d.host.isBlank()) "Pick a machine" else shortShip(d.host), machines, show = ::shortShip) {
                        d = d.copy(host = it)
                    }
                }
                Text("Your own OAuth client: in Google Cloud, turn on the Gmail API and make a Desktop app client.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(d.clientId, { d = d.copy(clientId = it) }, label = { Text("Client id") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(d.clientSecret, { d = d.copy(clientSecret = it) }, label = { Text("Client secret") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                FieldHeader("Ask Google for")
                Text("Projects get only what you grant them later, within this.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    scopesFor(ConnKind.Gmail).forEach { s ->
                        val on = s in d.scopes
                        ChoiceChip(selected = on, onClick = { d = d.copy(scopes = if (on) d.scopes - s else d.scopes + s) }, label = { Text(s.label) })
                    }
                }
                if (busy) Text("Waiting for Google in your browser...", style = MaterialTheme.typography.labelSmall)
                (failed ?: d.problem)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = d.problem == null && !busy, onClick = {
                busy = true; failed = null
                scope.launch {
                    val r = signIn.signIn(d.clientId, d.clientSecret, d.scopes) { url -> uri.openUri(url) }
                    busy = false
                    r.onSuccess { onDone(d, it) }.onFailure { failed = it.message ?: "sign-in failed" }
                }
            }) { Text("Sign in with Google") }
        },
    )
}

/**
 * A connection's activity: each call a session made on it, newest first,
 * read when opened and again on Refresh.
 */
@Composable
private fun Activity(c: Connection, actions: ConnectionActions) {
    var log by remember(c.id) { mutableStateOf<List<ConnEvent>?>(null) }
    var loaded by remember(c.id) { mutableStateOf(false) }
    var round by remember(c.id) { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(c.id, round) { log = actions.log(c); loaded = true }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FieldHeader("Activity")
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { round++ }) { Text("Refresh") }
        }
        val l = log
        when {
            !loaded -> Text("Reading...", style = MaterialTheme.typography.labelSmall)
            l == null -> Text("This ship's desk keeps no activity yet. Update it to see it.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            l.isEmpty() -> Text("No session has used it yet.", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> l.take(ACTIVITY_SHOWN).forEach { e -> ActivityRow(e) }
        }
    }
}

/** How many entries the card shows; the desk keeps 200. */
private const val ACTIVITY_SHOWN = 50

@Composable
private fun ActivityRow(e: ConnEvent) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(e.tool, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(6.dp))
            TonePill(e.outcome.label, outcomeTone(e.outcome))
            Spacer(Modifier.width(6.dp))
            Text(listOfNotNull(localTime(e.at), e.who.ifBlank { null }).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (e.note.isNotBlank()) Text(e.note, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private fun outcomeTone(o: ConnOutcome): StatusTone = when (o) {
    ConnOutcome.Ok -> StatusTone.Done
    ConnOutcome.Refused, ConnOutcome.Failed -> StatusTone.Error
    ConnOutcome.Denied -> StatusTone.Attention
}

/** Add a plain secret (an API key, a token), or give one a new value. */
@Composable
private fun SecretForm(start: SecretDraft, machines: List<String>, onCancel: () -> Unit, onSave: (SecretDraft) -> Unit) {
    var d by remember { mutableStateOf(start) }
    val replacing = start.id != null
    FormDialog(
        changed = d != start,
        onCancel = onCancel,
        title = { Text(if (replacing) "New value for ${start.name}" else "Add secret") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!replacing) {
                    OutlinedTextField(d.name, { d = d.copy(name = it) }, label = { Text("Name") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Choice("Kept on", if (d.host.isBlank()) "Pick a machine" else shortShip(d.host), machines, show = ::shortShip) {
                        d = d.copy(host = it)
                    }
                }
                OutlinedTextField(d.env, { d = d.copy(env = it.uppercase()) }, label = { Text("Variable name") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(d.value, { d = d.copy(value = it) }, label = { Text("Value") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Text("Sessions you grant it get it in their environment, and can read it. Its machine keeps it; the ship and this app never do.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                d.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(d) }, enabled = d.problem == null) { Text(if (replacing) "Save" else "Add") } },
    )
}
