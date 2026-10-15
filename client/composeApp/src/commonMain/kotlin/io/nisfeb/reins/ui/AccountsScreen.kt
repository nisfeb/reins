package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AccountState

/** One account's line on the Accounts screen: its id, the machine it lives on, and its status. */
data class AccountRow(val id: String, val host: String, val state: AccountState)

/**
 * The Accounts section: each Claude account the cluster's machines advertise,
 * with a status chip (OK / rate-limited + reset / logged out). [nowSec] is used
 * to phrase a rate-limit's reset time. [embedded] drops the top bar so the
 * screen can sit inside another (full-screen otherwise, with a back arrow).
 *
 * Note: room is left for a per-row "Log in" action; none is shown until the
 * harness gains a /login path (a later change), so no dead control appears.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(accounts: List<AccountRow>, nowSec: Long, embedded: Boolean = false, onBack: () -> Unit) {
    val body: @Composable (Modifier) -> Unit = { mod ->
        LazyColumn(mod.fillMaxSize()) {
            if (accounts.isEmpty()) item {
                Text("No accounts reported yet. A machine lists its Claude accounts in its inventory.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            items(accounts, key = { "${it.host}/${it.id}" }) { row -> AccountStatusCard(row, nowSec) }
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
private fun AccountStatusCard(row: AccountRow, nowSec: Long) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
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
    }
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
