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
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import io.nisfeb.reins.ui.theme.Radii
import io.nisfeb.reins.ui.theme.tint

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
    Connections("Connections"),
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
            ReinsTopBar(
                title = { Text("Settings") },
                navigationIcon = { BackIcon(onBack) },
            )
        },
    ) { padding ->
        if (isDesktopWorkspace) {
            Row(Modifier.fillMaxSize().padding(padding)) {
                SettingsNav(sections, selected, onSelect, onAlerts, logout, onCopyDiagnostics)
                // the section in a readable column, not stretched across a wide window
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 880.dp).fillMaxHeight().padding(horizontal = 16.dp, vertical = 8.dp)) { content(selected) }
                }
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

/** The desktop left nav, styled as the session sidebar: the sections as rounded rows, Alerts and Log out at the foot. */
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
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.width(220.dp).fillMaxHeight(),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
            GroupHeader("Settings")
            Column(Modifier.weight(1f).fillMaxWidth()) {
                sections.forEach { section ->
                    NavItem(section.label, selected == section) { onSelect(section) }
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            NavItem("Alerts", false, quiet = true, onClick = onAlerts)
            onCopyDiagnostics?.let { NavItem("Copy diagnostics", false, quiet = true, onClick = it) }
            NavItem("Log out", false, quiet = true, onClick = onLogout)
            Spacer(Modifier.padding(bottom = 6.dp))
        }
    }
}

/** One row in the desktop nav, washed in the accent when it is the selected section; [quiet] rows are actions. */
@Composable
private fun NavItem(label: String, selected: Boolean, quiet: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        label,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        color = when {
            selected -> colors.primary
            quiet -> colors.onSurfaceVariant
            else -> colors.onSurface
        },
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(Radii.md)
            .background(if (selected) tint(colors.primary, 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
            .selectable(selected = selected, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    )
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
            ChoiceChip(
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
