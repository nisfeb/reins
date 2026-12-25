package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AccountEntry
import io.nisfeb.reins.reins.RowStatus
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.StatusGroup
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.reins.isLive
import io.nisfeb.reins.reins.placeOf
import io.nisfeb.reins.reins.sessionSummaryTitle
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.toneColor

/** The widest a page's cards get on a desktop window. */
val PAGE_WIDTH = 860.dp

/** How a limit or a disk [pct] full is coloured: fine, soon, or nearly out. */
fun limitTone(pct: Int): StatusTone = when {
    pct >= 90 -> StatusTone.Error
    pct >= 70 -> StatusTone.Attention
    else -> StatusTone.Working
}

/**
 * The desktop's sessions page: what waits for you, what came back, what is at
 * work, and how much of each account is left. The list itself is in the sidebar.
 */
@Composable
fun SessionsOverview(
    sessions: List<SessionSummary>,
    statusOf: (SessionSummary) -> RowStatus,
    ask: (SessionSummary) -> RowAsk?,
    askActions: AskActions,
    onOpen: (SessionSummary) -> Unit,
    accounts: List<AccountEntry>,
    onAccounts: () -> Unit,
    onGoToAnything: () -> Unit,
    banner: String? = null,
    nowSec: Long = System.currentTimeMillis() / 1000,
) {
    val rows = sessions.filter { it.isLive() }.map { it to statusOf(it) }.sortedByDescending { it.first.active }
    val needs = rows.filter { it.second.group == StatusGroup.NeedsYou }
    val fresh = rows.filter { it.second.unread }
    val working = rows.filter { it.second.group == StatusGroup.Working }
    Scaffold(topBar = {
        ReinsTopBar(title = { PageTitle("Sessions") }, actions = {
            OutlinedButton(onGoToAnything, Modifier.padding(end = 8.dp), shape = Radii.md, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(SearchGlyph, null, Modifier.padding(end = 8.dp).size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Go to anything", color = MaterialTheme.colorScheme.onSurface)
            }
        })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            banner?.let { item { PageNote(it, modifier = Modifier.widthIn(max = PAGE_WIDTH)) } }
            if (needs.isEmpty() && fresh.isEmpty() && working.isEmpty()) item {
                Text(if (rows.isEmpty()) "No sessions are open. Start one with New session." else "Nothing needs you, and nothing is at work.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            fun section(title: String, of: List<Pair<SessionSummary, RowStatus>>) {
                if (of.isEmpty()) return
                item(key = title) { PageHeading(title) }
                items(of, key = { title + it.first.sid }) { (s, st) -> SessionCard(s, st, ask(s), askActions, nowSec) { onOpen(s) } }
            }
            section("Needs you", needs)
            section("New results", fresh)
            section("Working", working)
            val limited = accounts.filter { it.windows.isNotEmpty() }
            if (limited.isNotEmpty()) {
                item(key = "limits") { PageHeading("Account limits") }
                item(key = "limitsCard") {
                    Panel(Modifier.widthIn(max = PAGE_WIDTH), onClick = onAccounts) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { limited.forEach { LimitRow(it, nowSec) } }
                    }
                }
            }
        }
    }
}

/** A heading between a page's cards. */
@Composable
fun PageHeading(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)

@Composable
private fun SessionCard(s: SessionSummary, status: RowStatus, ask: RowAsk?, actions: AskActions, nowSec: Long, onOpen: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Panel(Modifier.widthIn(max = PAGE_WIDTH), tone = status.tone, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SessionMark(status)
            Text(s.sessionSummaryTitle(), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(placeOf(s), relativeAge(nowSec, s.active)).filter { it.isNotBlank() }.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.padding(start = 20.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (ask == null || status.group != StatusGroup.NeedsYou) status.message?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = if (status.tone == StatusTone.Error) toneColor(status.tone) else muted)
            }
            if (ask != null) AskBlock(s, ask, actions, open = onOpen)
        }
    }
}

/** One account's limits in a line: its name, then each window and how full it is. */
@Composable
private fun LimitRow(a: AccountEntry, nowSec: Long) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(a.id.ifBlank { "default" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        a.windows.take(2).forEach { w ->
            val pct = w.asOf(nowSec).util.toInt()
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(shortWindowLabel(w.window), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("$pct%", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                    color = limitTone(pct).let { if (it == StatusTone.Working) MaterialTheme.colorScheme.onSurface else toneColor(it) })
            }
        }
    }
}
