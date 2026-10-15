package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AccountUsage
import io.nisfeb.reins.reins.DeviceUsage
import io.nisfeb.reins.reins.SpendInfo
import io.nisfeb.reins.reins.UsageWindow
import io.nisfeb.reins.reins.shortShip

/** The window's human label, mirroring Claude Code's own: a 5-hour "session" and 7-day "weekly". */
fun usageWindowLabel(window: String): String = when (window) {
    "five-hour" -> "Session (5h)"
    "seven-day" -> "Weekly (7d)"
    "seven-day-opus" -> "Weekly · Opus"
    "seven-day-sonnet" -> "Weekly · Sonnet"
    else -> window
}

/** "$1.23 of $5.00 today" from cents; just "$1.23 today" when uncapped. */
fun spendLine(s: SpendInfo): String {
    fun d(c: Long) = "$" + (c / 100) + "." + (c % 100).toString().padStart(2, '0')
    return if (s.cap > 0) "${d(s.today)} of ${d(s.cap)} today" else "${d(s.today)} today"
}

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
 * The providers / usage pane: per machine, per Claude account, the rate-limit
 * windows (session + weekly, used % and reset) and today's spend against the cap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersScreen(
    usage: Map<String, DeviceUsage>, nowSec: Long, onRefresh: () -> Unit, onBack: () -> Unit,
    /** Rendered inside the Settings nav: drop the Scaffold + top bar, show just the body. */
    embedded: Boolean = false,
) {
    val body: @Composable (PaddingValues) -> Unit = { pad ->
        val ships = usage.entries.toList()
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (ships.isEmpty()) item {
                Text("No usage reported yet. A machine reports its Claude limits as it runs sessions.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            }
            items(ships, key = { it.key }) { (ship, du) ->
                Column {
                    Text(shortShip(ship), style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp))
                    du.spend?.let {
                        Text(spendLine(it), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, bottom = 4.dp))
                    }
                    du.accounts.forEach { AccountCard(it, nowSec) }
                }
            }
        }
    }
    if (embedded) { body(PaddingValues(0.dp)); return }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Providers") },
            navigationIcon = { BackIcon(onBack) },
            actions = { TextButton(onClick = onRefresh) { Text("Refresh") } },
        )
    }) { pad -> body(pad) }
}

@Composable
private fun AccountCard(acc: AccountUsage, nowSec: Long) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(acc.account.ifBlank { "default" }, fontWeight = FontWeight.SemiBold)
            if (acc.windows.isEmpty()) Text("no limits reported yet", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            acc.windows.forEach { WindowRow(it, nowSec) }
        }
    }
}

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
        )
        Text(resetsIn(w.resets, nowSec), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
