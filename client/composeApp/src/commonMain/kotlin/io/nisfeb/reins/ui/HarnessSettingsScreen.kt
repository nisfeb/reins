package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.AUTO_ALLOW_CHOICES
import io.nisfeb.reins.reins.BACKUPS_GLOB
import io.nisfeb.reins.reins.autoAllowLabel
import io.nisfeb.reins.reins.HarnessSettingsView
import io.nisfeb.reins.reins.SettingsForm
import io.nisfeb.reins.reins.parseSettingsForm
import io.nisfeb.reins.reins.removals
import io.nisfeb.reins.reins.settingsForm
import io.nisfeb.reins.reins.settingsSetOpts

private val SECTION_NAMES = mapOf(
    "claudeCaps" to "cost caps", "backups" to "backups", "shell" to "shell", "shellControllers" to "shell controllers",
    "autoAllowSeconds" to "auto-allow",
)

/**
 * A machine's harness settings: cost caps, desk backups and the shell.
 * [onSave] gets the set request; turning the shell on, or removing the
 * caps or backups, asks first and names the machine.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HarnessSettingsScreen(
    ship: String,
    view: HarnessSettingsView,
    onSave: (String) -> Unit,
    onReload: () -> Unit,
    onBack: () -> Unit,
    /** Why saving is off (this ship is only a member of the machine), or null when it is allowed. */
    ownerReason: String? = null,
) {
    val loaded = view.settings
    var form by remember(loaded) { mutableStateOf(loaded?.let { settingsForm(it) }) }
    var errors by remember(loaded) { mutableStateOf(emptyList<String>()) }
    var confirm by remember { mutableStateOf<Pair<List<String>, String>?>(null) }

    Scaffold(
        topBar = {
            ReinsTopBar(
                title = { Text("Harness settings") },
                navigationIcon = { BackIcon(onClick = onBack) },
                actions = { TextButton(onClick = onReload, enabled = !view.loading) { Text("Reload") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().readable().padding(padding).imeAbove(padding).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(ship, style = MaterialTheme.typography.titleSmall)
            when {
                view.loading -> Text("Reading the harness settings…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                view.updateFirst -> Text("Update this harness first: it is too old to have settings here.",
                    color = MaterialTheme.colorScheme.error)
                view.readOnly -> Text(
                    "Read-only from the app. Only this machine's owner, its comet or its only allowed ship, " +
                        "can see or change its harness settings. With two or more allowed ships they are read-only " +
                        "from the app; the comet itself can still change them.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                view.error != null -> Text(view.error, color = MaterialTheme.colorScheme.error)
            }
            if (view.restart.isNotEmpty()) {
                Text("Saved. Restart the harness on $ship to apply: ${view.restart.joinToString(", ") { SECTION_NAMES[it] ?: it }}.",
                    color = MaterialTheme.colorScheme.primary)
            }
            if (view.applied.isNotEmpty()) {
                Text("In force now: ${view.applied.joinToString(", ") { SECTION_NAMES[it] ?: it }}." +
                    if ("claudeCaps" in view.applied) " Caps count for sessions already running." else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val f = form
            if (loaded != null && f != null) {
                SettingsFields(f) { form = it }
                errors.forEach { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Button(onClick = {
                    val (after, errs) = parseSettingsForm(f, loaded)
                    errors = errs
                    if (after == null) return@Button
                    val opts = settingsSetOpts(loaded, after) ?: return@Button
                    val asks = removals(loaded, after).map { "Remove $it on $ship?" } +
                        listOfNotNull(if (after.shell && !loaded.shell) "Turn on the shell on $ship? " +
                            "${after.shellControllers.joinToString(", ")} will be able to run any command there " +
                            "as the harness's user. It takes effect after a harness restart." else null)
                    if (asks.isEmpty()) onSave(opts) else confirm = asks to opts
                }, enabled = ownerReason == null, modifier = Modifier.testTag("saveSettings")) { Text("Save") }
                if (ownerReason != null) Text(ownerReason, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("ownerOnly"))
            }
        }
    }
    confirm?.let { (asks, opts) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Change $ship?") },
            text = { Text(asks.joinToString("\n\n")) },
            confirmButton = { TextButton(onClick = { confirm = null; onSave(opts) }) { Text("Confirm") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Toggle(label: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Switch(checked = on, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun Field(label: String, value: String, tag: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(tag))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsFields(f: SettingsForm, set: (SettingsForm) -> Unit) {
    ReinsCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Toggle("Claude cost caps", f.capsOn, "capsToggle") { set(f.copy(capsOn = it)) }
            if (f.capsOn) {
                Field("Per session (USD)", f.perSessionUsd, "capPerSession") { set(f.copy(perSessionUsd = it)) }
                Field("Per day (USD)", f.perDayUsd, "capPerDay") { set(f.copy(perDayUsd = it)) }
                Field("Warn at (%, 80 if blank)", f.warnPct, "capWarn") { set(f.copy(warnPct = it)) }
            }
        }
    }
    ReinsCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Toggle("Desk backups", f.backupsOn, "backupsToggle") { set(f.copy(backupsOn = it)) }
            if (f.backupsOn) {
                Field("ssh target (user@host)", f.sshTarget, "backupsTarget") { set(f.copy(sshTarget = it)) }
                Field("ssh port", f.sshPort, "backupsPort") { set(f.copy(sshPort = it)) }
                Field("Keep (newest)", f.keep, "backupsKeep") { set(f.copy(keep = it)) }
                Text("Backups: $BACKUPS_GLOB", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    ReinsCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Toggle("Shell", f.shell, "shellToggle") { set(f.copy(shell = it)) }
            Field("Shell controllers (ships, space separated)", f.controllers, "shellControllers") { set(f.copy(controllers = it)) }
        }
    }
    ReinsCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Auto-allow", style = MaterialTheme.typography.titleSmall)
            Text("A permission request nobody answers is allowed after this wait, once. " +
                "A question gets \"no answer in time\" and the agent goes on.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // a wait set by hand (in harness.json) that is not a choice is shown as one too
            val choices = (listOf<Int?>(null) + AUTO_ALLOW_CHOICES +
                listOfNotNull(f.autoAllowSeconds?.takeIf { it !in AUTO_ALLOW_CHOICES })).distinct()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                choices.forEach { c ->
                    ChoiceChip(selected = f.autoAllowSeconds == c, onClick = { set(f.copy(autoAllowSeconds = c)) },
                        label = { Text(autoAllowLabel(c)) }, modifier = Modifier.testTag("autoAllow-${c ?: "off"}"))
                }
            }
        }
    }
}
