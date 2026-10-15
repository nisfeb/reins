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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AccountState
import io.nisfeb.reins.reins.LoginResult

/**
 * One account's line on the Accounts screen: its id, the machine it lives on,
 * its status, and the last login-verification result ([login], null until it
 * logs in once).
 */
data class AccountRow(val id: String, val host: String, val state: AccountState, val login: LoginResult? = null)

/**
 * The Accounts section: each Claude account the cluster's machines advertise,
 * with a status chip (OK / rate-limited + reset / logged out). [nowSec] is used
 * to phrase a rate-limit's reset time. [embedded] drops the top bar so the
 * screen can sit inside another (full-screen otherwise, with a back arrow).
 *
 * [onLogin] pokes a login for (host, account, pasted token). Each row offers a
 * "Log in" action that opens a dialog explaining how to get a setup-token.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    accounts: List<AccountRow>, nowSec: Long, embedded: Boolean = false,
    onLogin: (host: String, account: String, token: String) -> Unit = { _, _, _ -> },
    onBack: () -> Unit,
) {
    val body: @Composable (Modifier) -> Unit = { mod ->
        LazyColumn(mod.fillMaxSize()) {
            if (accounts.isEmpty()) item {
                Text("No accounts reported yet. A machine lists its Claude accounts in its inventory.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            items(accounts, key = { "${it.host}/${it.id}" }) { row -> AccountStatusCard(row, nowSec, onLogin) }
        }
    }
    if (embedded) body(Modifier)
    else Scaffold(topBar = {
        androidx.compose.material3.TopAppBar(
            title = { Text("Accounts") },
            navigationIcon = { BackIcon(onBack) },
        )
    }) { pad -> body(Modifier.padding(pad)) }
}

@Composable
private fun AccountStatusCard(
    row: AccountRow, nowSec: Long,
    onLogin: (host: String, account: String, token: String) -> Unit,
) {
    var dialogOpen by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(row.id.ifBlank { "default" }, fontWeight = FontWeight.SemiBold)
                    Text(io.nisfeb.reins.reins.shortShip(row.host), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AccountStatusChip(row.state, nowSec)
            }
            // the last login result, when the harness reported one
            row.login?.let { lr ->
                Text(
                    if (lr.ok) "Login verified" else "Login failed: ${lr.detail}",
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (lr.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { dialogOpen = true }) { Text("Log in…") }
            }
        }
    }
    if (dialogOpen) LoginDialog(
        account = row.id.ifBlank { "default" },
        onDismiss = { dialogOpen = false },
        onSubmit = { token -> onLogin(row.host, row.id, token); dialogOpen = false },
    )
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

/** A small status pill, in the sharp-cornered terminal style used elsewhere. */
@Composable
fun AccountStatusChip(state: AccountState, nowSec: Long) {
    val (text, bg, fg) = when (state) {
        is AccountState.OK -> Triple("OK", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
        is AccountState.LoggedOut -> Triple("Logged out", MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)
        is AccountState.RateLimited -> {
            val reset = state.resetsAt?.let { " · ${resetsIn(it, nowSec)}" } ?: ""
            Triple("Rate-limited$reset", MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)
        }
    }
    Chip(text, bg, fg)
}

@Composable
private fun Chip(text: String, bg: Color, fg: Color) {
    Text(
        text,
        modifier = Modifier.background(bg, CornerSharp).padding(horizontal = 8.dp, vertical = 3.dp),
        color = fg,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
    )
}
