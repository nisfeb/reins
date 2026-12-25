package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.StatusTone
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.selectedLook

/** A root page's name: large on a phone, where nothing else says where you are. */
@Composable
fun PageTitle(text: String) = Text(
    text, maxLines = 1, fontWeight = FontWeight.Bold,
    style = if (isDesktopWorkspace) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
)

/** A page's main action in its header: a filled button, or the plus alone on a phone. */
@Composable
fun NewButton(label: String, onClick: () -> Unit) {
    if (isDesktopWorkspace) Button(onClick, Modifier.padding(start = 4.dp, end = 8.dp).height(34.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
        androidx.compose.material3.Icon(PlusGlyph, null, Modifier.padding(end = 6.dp).size(16.dp))
        Text(label)
    } else BarIcon(PlusGlyph, label, onClick)
}

/** A note across a page's top: a shared image waiting, a refused action. */
@Composable
fun PageNote(text: String, tone: StatusTone? = null, modifier: Modifier = Modifier) =
    Panel(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), tone = tone) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }

/** Two or three exclusive choices side by side, the chosen one outlined. */
@Composable
fun Segments(options: List<String>, chosen: Int, onChoose: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        options.forEachIndexed { i, label ->
            Box(
                Modifier.heightIn(min = if (isDesktopWorkspace) 32.dp else 40.dp).selectedLook(i == chosen).clip(Radii.sm)
                    .clickable { onChoose(i) }.semantics(mergeDescendants = true) { selected = i == chosen }
                    .padding(horizontal = if (isDesktopWorkspace) 12.dp else 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    color = if (i == chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * The phone's home: every session, with search, filter and New session in the
 * top bar. [list] draws the session list under the header it is given.
 */
@Composable
fun SessionsPage(
    onNewSession: () -> Unit,
    /** A note across the top, e.g. a shared image waiting for a session. */
    banner: String? = null,
    list: @Composable (header: @Composable (field: @Composable (Modifier) -> Unit, filter: @Composable () -> Unit) -> Unit) -> Unit,
) {
    var searching by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    // the bar is part of the list, so the insets above are its own to add
    val sides = androidx.compose.foundation.layout.WindowInsetsSides.Horizontal + androidx.compose.foundation.layout.WindowInsetsSides.Bottom
    Scaffold(contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(sides)) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imeAbove(padding)) {
            list { field, filter ->
                ReinsTopBar(title = { PageTitle("Sessions") }, modifier = Modifier.testTag("homeTopBar"), actions = {
                    BarIcon(SearchGlyph, "Find a session") { searching = !searching }
                    filter()
                    BarIcon(PlusGlyph, "New session", onNewSession)
                })
                if (searching) field(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp))
                banner?.let { PageNote(it, modifier = Modifier.padding(top = 6.dp)) }
                HandsFreeSessionPicker()
            }
        }
    }
}

/** Machines and the accounts on them: two tabs of one page. [onAdd] sets up another machine. */
@Composable
fun MachinesPage(
    accounts: Boolean,
    onAccounts: (Boolean) -> Unit,
    onBack: () -> Unit,
    onAdd: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    Scaffold(topBar = {
        ReinsTopBar(title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (isDesktopWorkspace) 14.dp else 6.dp)) {
                PageTitle("Machines")
                Segments(listOf("Machines", "Accounts"), if (accounts) 1 else 0, { onAccounts(it == 1) })
            }
        }, navigationIcon = { BackIcon(onBack) }, actions = {
            if (accounts) Unit
            else if (isDesktopWorkspace) OutlinedButton(onAdd, Modifier.padding(end = 8.dp).testTag("addMachine")) {
                androidx.compose.material3.Icon(PlusGlyph, null, Modifier.padding(end = 6.dp).size(15.dp))
                Text("Add machine")
            } else BarIcon(PlusGlyph, "Add machine", onAdd)
        })
    }) { padding -> Box(Modifier.fillMaxSize().padding(padding).imeAbove(padding)) { content() } }
}

/** What the phone's bottom bar has no room for. */
@Composable
fun MorePage(
    onSettings: () -> Unit,
    onAccounts: () -> Unit,
    onNotifications: () -> Unit,
    /** Null without an error log. */
    onReports: (() -> Unit)?,
    ship: String,
    connection: () -> Pip,
) {
    Scaffold(topBar = { ReinsTopBar(title = { PageTitle("More") }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MoreRow("Settings", "Look, text size, connections, backups", onSettings)
            MoreRow("Accounts", "Limits and logins", onAccounts)
            MoreRow("Notifications", "What may buzz, and when", onNotifications)
            onReports?.let { MoreRow("Problem reports", "Errors this device kept", it) }
            ConnectionLine(ship, connection)
        }
    }
}

@Composable
private fun MoreRow(title: String, subtitle: String, onClick: () -> Unit) = Panel(Modifier.fillMaxWidth(), onClick = onClick) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Icon(ChevronRightGlyph, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
