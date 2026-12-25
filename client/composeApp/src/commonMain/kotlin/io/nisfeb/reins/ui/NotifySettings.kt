package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.NotifyPrefs

/** A switch per notification trigger; each change applies at once. */
@Composable
fun NotifySettingsContent(prefs: NotifyPrefs, onChange: (NotifyPrefs) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(if (isDesktopWorkspace) 0.dp else 16.dp)) {
        Panel(padding = false) {
            PanelRow("Permission requests", trailing = { Switch(prefs.permission, { onChange(prefs.copy(permission = it)) }) })
            PanelDivider()
            PanelRow("Turn done", subtitle = "When a turn took over 30 seconds", trailing = { Switch(prefs.turnDone, { onChange(prefs.copy(turnDone = it)) }) })
            PanelDivider()
            PanelRow("Session ended", trailing = { Switch(prefs.ended, { onChange(prefs.copy(ended = it)) }) })
            PanelDivider()
            PanelRow("Needs attention", subtitle = "A session raises its hand", trailing = { Switch(prefs.needsAttention, { onChange(prefs.copy(needsAttention = it)) }) })
            PanelDivider()
            PanelRow("Machine health", subtitle = "Offline, harness down or the disk nearly full", trailing = { Switch(prefs.health, { onChange(prefs.copy(health = it)) }) })
            PanelDivider()
            PanelRow("Health alert", subtitle = "Disk, memory or Claude usage near its limit", trailing = { Switch(prefs.healthAlert, { onChange(prefs.copy(healthAlert = it)) }) })
        }
    }
}

/** What the phone's settings list says beside Notifications. */
fun notifyLabel(p: NotifyPrefs): String =
    listOf(p.permission, p.turnDone, p.ended, p.needsAttention, p.health, p.healthAlert).count { it }.let {
        when (it) { 6 -> "All on"; 0 -> "Off"; else -> "$it of 6 on" }
    }
