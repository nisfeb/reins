package io.nisfeb.reins.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * The settings sections, each a pane of the restructured Settings screen. Order
 * here is the order they list in the nav. Reports and Backups are only offered
 * where they apply (a client error log, a harness with the backups agent), so
 * the caller builds the list it hands in. Alerts and Log out are actions, not
 * sections, and sit apart.
 */
enum class SettingsSection(val label: String) {
    Machines("Machines"),
    Accounts("Accounts"),
    Schedules("Schedules"),
    Fleet("Fleet"),
    FleetUpdate("Fleet update"),
    Theme("Theme"),
    Text("Text size"),
    Keyboard("Keyboard"),
    Voice("Voice"),
    Reports("Reports"),
    Backups("Backups"),
    About("About"),
}

/**
 * The restructured settings: one screen with the sections inside it, mirroring
 * talon's settings. Desktop lays a left nav pane (section list, with Alerts and
 * Log out pinned at the foot) beside the selected section's [content]; the phone
 * stacks a scrollable row of section tabs over the [content]. Each section's
 * body is handed in through [content] so this screen stays presentation only.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    sections: List<SettingsSection>,
    selected: SettingsSection,
    onSelect: (SettingsSection) -> Unit,
    onAlerts: () -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit,
    /** Copies the diagnostics text for a bug report; no action when null. */
    onCopyDiagnostics: (() -> Unit)? = null,
    content: @Composable (SettingsSection) -> Unit,
) {
    val logout = rememberConfirmedLogout(onLogout)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { BackIcon(onBack) },
            )
        },
    ) { padding ->
        if (isDesktopWorkspace) {
            Row(Modifier.fillMaxSize().padding(padding)) {
                SettingsNav(sections, selected, onSelect, onAlerts, logout, onCopyDiagnostics)
                HorizontalDivider(
                    Modifier.fillMaxHeight().width(1.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Box(Modifier.weight(1f).fillMaxHeight()) { content(selected) }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(padding)) {
                SettingsTabs(sections, selected, onSelect, onAlerts, logout, onCopyDiagnostics)
                HorizontalDivider()
                Box(Modifier.weight(1f).fillMaxWidth()) { content(selected) }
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

/** The desktop left nav: the sections as a selectable list, Alerts and Log out at the foot. */
@Composable
private fun SettingsNav(
    sections: List<SettingsSection>,
    selected: SettingsSection,
    onSelect: (SettingsSection) -> Unit,
    onAlerts: () -> Unit,
    onLogout: () -> Unit,
    onCopyDiagnostics: (() -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.width(220.dp).fillMaxHeight(),
    ) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth()) {
                sections.forEach { section ->
                    NavItem(section.label, selected == section) { onSelect(section) }
                }
            }
            HorizontalDivider()
            NavAction("Alerts", onAlerts)
            onCopyDiagnostics?.let { NavAction("Copy diagnostics", it) }
            NavAction("Log out", onLogout)
            Spacer(Modifier.padding(bottom = 4.dp))
        }
    }
}

/** One section row in the desktop nav: highlighted when it is the selected one. */
@Composable
private fun NavItem(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant,
        shape = CornerSharp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 1.dp)
            .selectable(selected = selected, onClick = onClick),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}

/** A pinned action at the foot of the desktop nav (Alerts, Log out). */
@Composable
private fun NavAction(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
    ) {
        Text(label, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium)
    }
}

/** The phone's horizontally scrollable section tabs, with Alerts and Log out at the end. */
@Composable
private fun SettingsTabs(
    sections: List<SettingsSection>,
    selected: SettingsSection,
    onSelect: (SettingsSection) -> Unit,
    onAlerts: () -> Unit,
    onLogout: () -> Unit,
    onCopyDiagnostics: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        sections.forEach { section ->
            FilterChip(
                selected = selected == section,
                onClick = { onSelect(section) },
                label = { Text(section.label) },
            )
        }
        TextButton(onClick = onAlerts) { Text("Alerts") }
        onCopyDiagnostics?.let { TextButton(onClick = it) { Text("Copy diagnostics") } }
        TextButton(onClick = onLogout) { Text("Log out") }
    }
}
