package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.ui.theme.tint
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AccountEntry
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.SpendInfo
import io.nisfeb.reins.reins.UsageWindow
import io.nisfeb.reins.reins.shortShip

/**
 * The window's human label, mirroring Claude Code's own: a 5-hour "session"
 * and 7-day "weekly". The desk sends hyphenated names; the SDK's underscored
 * ones read the same, should one come through as it is.
 */
fun usageWindowLabel(window: String): String = when (window.replace('_', '-')) {
    "five-hour" -> "Session (5h)"
    "seven-day" -> "Weekly (7d)"
    "seven-day-opus" -> "Weekly · Opus"
    "seven-day-sonnet" -> "Weekly · Sonnet"
    "seven-day-overage-included" -> "Weekly · Extra usage"
    else -> window
}

/** [usageWindowLabel] where there is little room. */
fun shortWindowLabel(window: String): String = when (window.replace('_', '-')) {
    "five-hour" -> "5 hours"
    "seven-day" -> "Week"
    else -> usageWindowLabel(window)
}

/** "$1.23 of $5.00 today" from cents; just "$1.23 today" when uncapped. */
fun spendLine(s: SpendInfo): String {
    fun d(c: Long) = "$" + (c / 100) + "." + (c % 100).toString().padStart(2, '0')
    return if (s.cap > 0) "${d(s.today)} of ${d(s.cap)} today" else "${d(s.today)} today"
}

/** Usage figures older than this are marked "as of", since they only come with an account's turns. */
const val STALE_USAGE_SECS = 24 * 3600L

/** "resets in 2h" / "in 43m" / "soon"; now in unix seconds, resets in unix seconds. */
fun resetsIn(resets: Long, nowSec: Long): String {
    val secs = resets - nowSec
    return when {
        secs <= 0 -> "resets now"
        secs < 3600 -> "resets in ${secs / 60}m"
        secs < 86400 -> "resets in ${secs / 3600}h"
        else -> "resets in ${secs / 86400}d"
    }
}

/**
 * The Accounts section: one card per Claude account the cluster's machines
 * advertise, and one for Antigravity where a machine runs it. A Claude account's rate limits are account-global, so the card
 * shows them once (a status chip plus each window), then a compact per-machine
 * line for login state (each box has its own credential store). [nowSec] is used
 * to phrase a rate-limit's reset time. [embedded] drops the top bar so the
 * screen can sit inside another (full-screen otherwise, with a back arrow).
 *
 * [onLogin] pokes a login for (host, account, pasted token). Each logged-out
 * machine offers a "Log in" action that opens a dialog explaining how to get a
 * setup-token.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    accounts: List<AccountEntry>, nowSec: Long, embedded: Boolean = false,
    onLogin: (host: String, account: String, token: String) -> Unit = { _, _, _ -> },
    onBack: () -> Unit,
    /** Why logging in on a machine is off (this ship is only a member there), or null when it is allowed. */
    ownerReasonOf: (host: String) -> String? = { null },
) {
    val body: @Composable (Modifier) -> Unit = { mod ->
        LazyColumn(mod.fillMaxSize()) {
            if (accounts.isEmpty()) item {
                Text("No accounts reported yet. A machine lists its Claude accounts in its inventory.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            items(accounts, key = { it.id.ifBlank { "default" } }) { entry -> AccountStatusCard(entry, nowSec, onLogin, ownerReasonOf) }
        }
    }
    if (embedded) body(Modifier)
    else Scaffold(topBar = {
        ReinsTopBar(
            title = { Text("Accounts") },
            navigationIcon = { BackIcon(onBack) },
        )
    }) { pad -> body(Modifier.padding(pad)) }
}

@Composable
private fun AccountStatusCard(
    entry: AccountEntry, nowSec: Long,
    onLogin: (host: String, account: String, token: String) -> Unit,
    ownerReasonOf: (host: String) -> String? = { null },
) {
    ReinsCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            // header: the account id and its account-global status chip
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(entry.id.ifBlank { "default" }, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                AccountStatusChip(entry.rateState, nowSec)
            }
            // the account-global rate-limit windows, shown once for the whole account
            if (entry.windows.isEmpty()) Text("no limits reported yet", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            entry.windows.forEach { WindowRow(it, nowSec) }
            // a quiet account's figures are from its last turn, maybe days ago
            if (entry.windows.isNotEmpty() && entry.at > 0 && nowSec - entry.at > STALE_USAGE_SECS)
                Text("as of ${io.nisfeb.reins.reins.localTime(entry.at)}, its last report", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            // the per-machine login line: each box keeps its own credentials
            entry.machines.forEach { m ->
                if (entry.signInHint != null) MachineSignInRow(m.host, m.loggedOut, entry.signInHint)
                else MachineLoginRow(m.host, m.loggedOut, m.account, entry.id, onLogin, ownerReasonOf(m.host))
            }
        }
    }
}

/** One machine's login line for an account: its state, and a Log in action either way. */
@Composable
private fun MachineLoginRow(
    host: String, loggedOut: Boolean, account: String, title: String,
    onLogin: (host: String, account: String, token: String) -> Unit,
    ownerReason: String? = null,
) {
    var dialogOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // the id this machine knows the account by, when the card is titled by its login
        val label = if (account == title) shortShip(host) else "${shortShip(host)} · ${account.ifBlank { "default" }}"
        Text(label, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        if (loggedOut) {
            Text("Logged out", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error)
        } else {
            Text("Logged in ✓", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary)
        }
        // always offered: "logged in" is the best guess (a stored login can
        // have expired), so a login must never wait on the app noticing
        TextButton(onClick = { dialogOpen = true }, enabled = ownerReason == null,
            modifier = Modifier.testTag("login:$host")) { Text(if (loggedOut) "Log in…" else "Log in again…") }
    }
    if (ownerReason != null) Text(ownerReason, style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("ownerOnly:$host"))
    if (dialogOpen) LoginDialog(
        account = account.ifBlank { "default" },
        onDismiss = { dialogOpen = false },
        onSubmit = { token -> onLogin(host, account, token); dialogOpen = false },
    )
}

/**
 * One machine's sign-in line for an agent whose CLI keeps its own login
 * (Antigravity): its state, and when signed out, how to sign in there.
 * Unknown (not checked yet) reads as signed in, like a Claude login.
 */
@Composable
private fun MachineSignInRow(host: String, signedOut: Boolean, hint: String) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(shortShip(host), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (signedOut) Text("Signed out", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            else Text("Signed in ✓", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        if (signedOut) Text("To sign in, $hint", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One rate-limit window: its label, used %, a progress bar and when it resets. */
@Composable
private fun WindowRow(w: UsageWindow, nowSec: Long) {
    val color = when (w.status) {
        "rejected" -> MaterialTheme.colorScheme.error
        "allowed-warning" -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(usageWindowLabel(w.window), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${w.util}%", style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.SemiBold)
        }
        LinearProgressIndicator(
            progress = { (w.util.coerceIn(0, 100)) / 100f },
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), color = color,
            trackColor = tint(color, 0.18f), gapSize = 0.dp, drawStopIndicator = {},
        )
        Text(when {
                // a window with no reset has not started: nothing used in it yet
                w.resets <= 0 -> "not started"
                w.hasReset(nowSec) -> "reset since its last report"
                else -> resetsIn(w.resets, nowSec)
            }, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * The paste-a-token dialog: explains to run `claude setup-token` on any
 * machine with a browser, copy the token, and paste it here. The field is
 * obscured; Log in is disabled until something is typed.
 */
@Composable
fun LoginDialog(account: String, onDismiss: () -> Unit, onSubmit: (token: String) -> Unit) {
    var token by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log in $account") },
        text = {
            Column {
                Text(
                    "On any machine with a browser, run  claude setup-token  , copy the " +
                        "token it prints, and paste it here. The token is stored only on the " +
                        "host and never shown again.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Setup token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(token.trim()) }, enabled = token.isNotBlank()) { Text("Log in") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A small status pill in its tone: OK quiet, rate-limited waiting, logged out an error. */
@Composable
fun AccountStatusChip(state: AccountState, nowSec: Long) = when (state) {
    is AccountState.OK -> TonePill("OK", StatusTone.Quiet)
    is AccountState.LoggedOut -> TonePill("Logged out", StatusTone.Error)
    is AccountState.RateLimited ->
        TonePill("Rate-limited" + (state.resetsAt?.let { " · ${resetsIn(it, nowSec)}" } ?: ""), StatusTone.Attention)
}

