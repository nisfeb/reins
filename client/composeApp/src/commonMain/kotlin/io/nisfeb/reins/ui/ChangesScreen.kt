package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.ChangesList
import io.nisfeb.reins.reins.DiffLine
import io.nisfeb.reins.reins.DiffText
import io.nisfeb.reins.reins.Look
import io.nisfeb.reins.reins.diffLineKind

/** The list entry for uncommitted changes; a commit's entry is its sha. */
const val WORKTREE = "worktree"

/** The width past which the list and the diff sit side by side. */
private val TWO_PANE = 720.dp

/**
 * A session's changes, read only: the commits it made and the working tree,
 * and the diff of whichever is [selected]. Side by side when wide; on a phone
 * the list, then the diff once one is picked ([onSelect] null goes back).
 * No push or revert: this only looks.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ChangesScreen(
    title: String,
    list: Look<ChangesList>,
    selected: String?,
    diff: Look<DiffText>?,
    onSelect: (String?) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    /** Unix seconds now, for the commits' ages. */
    now: Long,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= TWO_PANE
        val narrow = maxWidth < NARROW_SCREEN
        // on a phone a picked entry's diff takes the screen; back returns to the list
        val diffOnly = !wide && selected != null
        // and so does the system back, rather than leaving Changes altogether
        PlatformBackHandler(enabled = diffOnly) { onSelect(null) }
        Scaffold(topBar = {
            TopAppBar(
                title = { Text(if (diffOnly) label(selected!!) else "Changes · $title", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackIcon(if (diffOnly) ({ onSelect(null) }) else onBack) },
                actions = { BarAction(RefreshGlyph, "Refresh", narrow, onRefresh) },
            )
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                when {
                    diffOnly -> DiffPane(diff, Modifier.fillMaxSize())
                    wide -> Row(Modifier.fillMaxSize()) {
                        ChangeList(list, selected, onSelect, now, Modifier.width(320.dp).fillMaxHeight())
                        HorizontalDivider(Modifier.fillMaxHeight().width(1.dp))
                        if (selected == null) Hint("Pick a commit or the working tree", Modifier.weight(1f))
                        else DiffPane(diff, Modifier.weight(1f).fillMaxHeight())
                    }
                    else -> ChangeList(list, selected, onSelect, now, Modifier.fillMaxSize())
                }
            }
        }
    }
}

private fun label(selected: String): String = if (selected == WORKTREE) "Working tree" else selected.take(7)

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ChangeList(list: Look<ChangesList>, selected: String?, onSelect: (String?) -> Unit, now: Long, modifier: Modifier) {
    when (list) {
        Look.Loading -> Hint("Loading…", modifier)
        is Look.Failed -> Text(list.reason, modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        is Look.Ready -> {
            val c = list.value
            LazyColumn(modifier) {
                item {
                    Entry(
                        selected == WORKTREE,
                        "Working tree",
                        if (c.dirty.isEmpty()) "clean" else "${c.dirty.size} changed file${if (c.dirty.size == 1) "" else "s"}",
                    ) { onSelect(WORKTREE) }
                }
                item {
                    Text(
                        if (c.sinceStart) "Commits this session" else "Latest commits (this session's start is unknown)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    )
                }
                if (c.commits.isEmpty()) item { Hint("No commits yet") }
                items(c.commits, key = { it.sha }) { cm ->
                    Entry(selected == cm.sha, "${cm.sha.take(7)}  ${cm.subject}",
                        listOfNotNull(cm.author.ifBlank { null }, cm.at.takeIf { it > 0 }?.let { relativeAge(now, it) })
                            .joinToString(" · ")) { onSelect(cm.sha) }
                }
            }
        }
    }
}

@Composable
private fun Entry(selected: Boolean, title: String, sub: String, onClick: () -> Unit) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).semantics { contentDescription = title },
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DiffPane(diff: Look<DiffText>?, modifier: Modifier) {
    when (diff) {
        null, Look.Loading -> Hint("Loading…", modifier)
        is Look.Failed -> Text(diff.reason, modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        is Look.Ready -> {
            val d = diff.value
            val lines = d.text.lines().let { if (it.lastOrNull()?.isEmpty() == true) it.dropLast(1) else it }
            val added = Color(0xFF2E7D32)
            val removed = MaterialTheme.colorScheme.error
            SelectionContainer(modifier) {
                LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    if (d.status.isNotEmpty()) items(d.status) { s ->
                        Text(s, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp))
                    }
                    if (lines.isEmpty()) item { Hint("No changes") }
                    items(lines) { line ->
                        val kind = diffLineKind(line)
                        Text(
                            line.ifEmpty { " " },
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (kind == DiffLine.File) FontWeight.SemiBold else FontWeight.Normal,
                            color = when (kind) {
                                DiffLine.Added -> added
                                DiffLine.Removed -> removed
                                DiffLine.Hunk -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        )
                    }
                    if (d.truncated) item {
                        Text("… cut here: the diff is longer than the panel shows", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
                    }
                }
            }
        }
    }
}
