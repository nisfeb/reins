package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.groupSessions
import io.nisfeb.reins.reins.modeLabel
import io.nisfeb.reins.reins.shortShip

/** Every session the ship knows, live then finished, newest activity first, with a search box. */
@Composable
fun SessionsList(sessions: List<SessionSummary>, onOpen: (SessionSummary) -> Unit) {
    var query by remember { mutableStateOf("") }
    val (live, finished) = groupSessions(sessions, query)
    val now = System.currentTimeMillis() / 1000
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            query, { query = it },
            label = { Text("Search title, project, machine") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            if (sessions.isEmpty()) {
                item { Text("No sessions yet", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium) }
            }
            if (live.isNotEmpty()) item { GroupHeader("Live") }
            items(live, key = { "l" + it.sid.key }) { SessionRow(it, now, onOpen) }
            if (finished.isNotEmpty()) item { GroupHeader("Finished") }
            items(finished, key = { "f" + it.sid.key }) { SessionRow(it, now, onOpen) }
        }
    }
}

@Composable
private fun GroupHeader(label: String) {
    Text(
        label, style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}

/** The second line: project, machine (short), account and mode, whichever are known. */
fun sessionDetails(s: SessionSummary): String =
    listOf(s.project, shortShip(s.host), s.account, s.mode.takeIf { it.isNotEmpty() }?.let(::modeLabel).orEmpty())
        .filter { it.isNotEmpty() }
        .joinToString(" · ")

@Composable
private fun SessionRow(s: SessionSummary, now: Long, onOpen: (SessionSummary) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clickable { onOpen(s) },
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.displayTitle(), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    sessionDetails(s), style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(s.status, style = MaterialTheme.typography.labelSmall)
                Text(relativeAge(now, s.active), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
