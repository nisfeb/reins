package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.selectedLook

/** One page of the settings. [words] is what else finds it in the search. */
enum class SettingsSection(val label: String, val glyph: ImageVector, val words: String) {
    Theme("Look", LookGlyph, "theme dark light custom accent colour color motion spacing density"),
    Text("Text size", TextGlyph, "font zoom scale bigger smaller"),
    Keyboard("Keyboard", KeyboardGlyph, "shortcuts keys keymap chords"),
    Voice("Voice", MicGlyph, "dictation speech hands-free read aloud microphone"),
    Notifications("Notifications", BellGlyph, "alerts sound buzz"),
    Connections("Connections", LinkGlyph, "mail gmail secrets google accounts"),
    Reports("Problem reports", FlagGlyph, "errors crash diagnostics log"),
    Backups("Backups", ArchiveGlyph, "archive restore desk prune"),
    About("About", InfoGlyph, "version licence release"),
}

/** The [sections] whose name or words hold [query]. */
fun matchSettings(sections: List<SettingsSection>, query: String): List<SettingsSection> =
    query.trim().let { q -> sections.filter { q.isEmpty() || it.label.contains(q, true) || it.words.contains(q, true) } }

/**
 * The settings. The desktop shows the page list beside the [selected] page's
 * [content]; the phone shows the list with each page's current [value], and a
 * page of its own once one is [selected].
 */
@Composable
fun SettingsScreen(
    sections: List<SettingsSection>,
    /** The page shown; null is the phone's list. */
    selected: SettingsSection?,
    onSelect: (SettingsSection) -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit,
    /** What a page is set to now, for the phone's list. */
    value: (SettingsSection) -> String? = { null },
    content: @Composable (SettingsSection) -> Unit,
) {
    val logout = rememberConfirmedLogout(onLogout)
    var query by remember { mutableStateOf("") }
    val found = matchSettings(sections, query)
    Scaffold(topBar = {
        ReinsTopBar(
            title = { if (!isDesktopWorkspace && selected != null) Text(selected.label) else PageTitle("Settings") },
            navigationIcon = { BackIcon(onBack) },
        )
    }) { padding ->
        if (isDesktopWorkspace) {
            Row(Modifier.fillMaxSize().padding(padding)) {
                Column(Modifier.width(210.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    CompactSearchField(query, { query = it }, "Search settings", Modifier.fillMaxWidth().padding(bottom = 6.dp))
                    found.forEach { NavItem(it, selected == it) { onSelect(it) } }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    TextButton(onClick = logout) { Text("Log out", color = MaterialTheme.colorScheme.error) }
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                // the page in a readable column, not stretched across a wide window
                Box(Modifier.weight(1f).fillMaxHeight()) { Column(Modifier.fillMaxHeight().widthIn(max = 680.dp).padding(horizontal = 20.dp, vertical = 14.dp)) {
                    if (selected != null) {
                        Text(selected.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() })
                        Box(Modifier.weight(1f)) { content(selected) }
                    }
                } }
            }
        } else if (selected != null) {
            Box(Modifier.fillMaxSize().padding(padding).imeAbove(padding)) { content(selected) }
        } else {
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CompactSearchField(query, { query = it }, "Search settings", Modifier.fillMaxWidth())
                Panel(Modifier.fillMaxWidth(), padding = false) {
                    found.forEachIndexed { i, s ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            Modifier.fillMaxWidth().clickable { onSelect(s) }.heightIn(min = 52.dp).padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                            Icon(s.glyph, null, Modifier.size(18.dp), tint = quiet)
                            Text(s.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                            value(s)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1) }
                            Icon(ChevronRightGlyph, null, Modifier.size(18.dp), tint = quiet)
                        }
                    }
                }
                TextButton(onClick = logout) { Text("Log out", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/**
 * [onLogout] behind a confirmation: the returned action asks first and logs
 * out only on a yes, so a stray tap (say on the phone's scrolling tab strip)
 * never drops the ship's login.
 */
@Composable
fun rememberConfirmedLogout(onLogout: () -> Unit): () -> Unit {
    var asking by remember { mutableStateOf(false) }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Log out?") },
        text = { Text("This device forgets the ship's login. Logging in again needs its +code.") },
        confirmButton = { TextButton(onClick = { asking = false; onLogout() }) { Text("Log out") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
    return { asking = true }
}

/** One row in the desktop's page list. */
@Composable
private fun NavItem(section: SettingsSection, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().selectedLook(selected).clip(Radii.sm).selectable(selected = selected, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(section.glyph, null, Modifier.size(16.dp), tint = if (selected) scheme.primary else scheme.onSurfaceVariant)
        Text(section.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
            color = if (selected) scheme.primary else scheme.onSurface)
    }
}
