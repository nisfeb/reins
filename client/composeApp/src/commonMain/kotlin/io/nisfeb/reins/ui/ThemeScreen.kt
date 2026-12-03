package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.ui.theme.AccentMode
import io.nisfeb.reins.ui.theme.AccentSettings
import io.nisfeb.reins.ui.theme.ColorWheel
import io.nisfeb.reins.ui.theme.CustomTheme
import io.nisfeb.reins.ui.theme.ThemePreference
import io.nisfeb.reins.ui.theme.ThemeSettings
import io.nisfeb.reins.ui.theme.customScheme
import io.nisfeb.reins.ui.theme.hex
import io.nisfeb.reins.ui.theme.parseHexColor

/**
 * Theme settings, mirroring talon's (Settings › Appearance, Custom themes,
 * and Custom accent color). [themes] and [accent] are talon's synced
 * entries, so an edit here shows in talon too; [mode] stays on this device.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ThemeScreen(
    mode: ThemePreference.Mode,
    onMode: (ThemePreference.Mode) -> Unit,
    /** Motion and density, this device's. */
    design: io.nisfeb.reins.ui.theme.Design = io.nisfeb.reins.ui.theme.Design(),
    onDesign: (io.nisfeb.reins.ui.theme.Design) -> Unit = {},
    themes: ThemeSettings,
    onThemes: (ThemeSettings) -> Unit,
    accent: AccentSettings,
    onAccent: (AccentSettings) -> Unit,
    /** More than one ship logged in: talon's accent defaults on. */
    multiShip: Boolean,
    /** The ship's %contacts color, the Profile accent's preview; null when unset. */
    profileAccentPreview: Color?,
    onBack: () -> Unit,
    /** Whether talon's themes entry has been read from the ship; edits wait for it. */
    themesKnown: Boolean = true,
    /** Whether talon's accent entry has been read from the ship; edits wait for it. */
    accentKnown: Boolean = true,
    /** Rendered inside the Settings nav: drop the Scaffold + top bar, show just the body. */
    embedded: Boolean = false,
) {
    val body: @Composable (PaddingValues) -> Unit = { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imeAbove(padding)
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Appearance",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemePreference.Mode.entries.forEach { m ->
                    FilterChip(
                        selected = mode == m,
                        onClick = { onMode(m) },
                        label = { Text(m.label()) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Motion", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                io.nisfeb.reins.ui.theme.Motion.entries.forEach { m ->
                    FilterChip(selected = design.motion == m, onClick = { onDesign(design.copy(motion = m)) }, label = { Text(m.label) })
                }
            }
            Text("Density", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                io.nisfeb.reins.ui.theme.RowDensity.entries.forEach { d ->
                    FilterChip(selected = design.density == d, onClick = { onDesign(design.copy(density = d)) }, label = { Text(d.label) })
                }
            }
            Spacer(Modifier.height(8.dp))

            // ── Custom themes ───────────────────────────────────────
            var themeDraft by remember { mutableStateOf<CustomTheme?>(null) }
            val darkNow = MaterialTheme.colorScheme.background.luminance() < 0.5f
            Text("Custom themes", style = MaterialTheme.typography.bodyMedium)
            if (!themesKnown || !accentKnown) {
                Text(
                    "Loading your talon theme…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                "Pick your own colors. Saved themes sync to your ship with " +
                    "your other settings, so they follow you to every device.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                FilterChip(
                    selected = themes.activeId == null,
                    enabled = themesKnown,
                    onClick = { onThemes(themes.copy(activeId = null)) },
                    label = { Text("Built-in") },
                )
                themes.themes.forEach { t ->
                    FilterChip(
                        selected = themes.activeId == t.id,
                        enabled = themesKnown,
                        onClick = { onThemes(themes.copy(activeId = t.id)) },
                        label = { Text(t.name) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = themesKnown, onClick = {
                    themeDraft = CustomTheme.blank(
                        dark = darkNow,
                        id = kotlin.random.Random.nextLong().toString(36).trimStart('-'),
                    )
                }) { Text("New theme") }
                themes.active?.let { t ->
                    OutlinedButton(enabled = themesKnown, onClick = { themeDraft = t }) { Text("Edit") }
                    TextButton(enabled = themesKnown, onClick = {
                        onThemes(themes.copy(themes = themes.themes.filter { it.id != t.id }, activeId = null))
                    }) { Text("Delete") }
                }
            }
            themeDraft?.takeIf { themesKnown }?.let { d ->
                CustomThemeEditor(
                    draft = d,
                    onDraft = { themeDraft = it },
                    onCancel = { themeDraft = null },
                    onSave = {
                        val others = themes.themes.filter { it.id != d.id }
                        onThemes(themes.copy(themes = others + d, activeId = d.id))
                        themeDraft = null
                    },
                )
            }
            Spacer(Modifier.height(8.dp))

            // ── Accent color ────────────────────────────────────────
            val accentEnabled = AccentSettings.isEnabled(accent, multiShip)
            var customHexInput by remember(accent.customHex) { mutableStateOf(accent.customHex.orEmpty()) }
            FeatureToggleRow(
                label = "Custom accent color",
                description = if (multiShip) {
                    "Tints the send icon, focused text fields, and per-" +
                        "ship pip. On for multi-ship users by default."
                } else {
                    "Tints the send icon, focused text fields, and " +
                        "other primary-colored UI. Off keeps the brand " +
                        "amber everywhere."
                },
                enabled = accentEnabled,
                onChange = { on -> onAccent(accent.copy(enabled = on)) },
                switchEnabled = accentKnown,
            )
            if (accentEnabled && accentKnown) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = accent.mode == AccentMode.Profile,
                        onClick = { onAccent(accent.copy(mode = AccentMode.Profile)) },
                        label = { Text("Profile color") },
                    )
                    FilterChip(
                        selected = accent.mode == AccentMode.Custom,
                        onClick = { onAccent(accent.copy(mode = AccentMode.Custom)) },
                        label = { Text("Custom hex") },
                    )
                }
                when (accent.mode) {
                    AccentMode.Profile -> AccentSwatchRow(
                        label = "Pulled from your %contacts profile",
                        color = profileAccentPreview,
                        fallbackHint = "Set a color on your profile to customize.",
                    )
                    AccentMode.Custom -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = customHexInput,
                            onValueChange = { customHexInput = it },
                            placeholder = { Text("#RRGGBB") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        val previewColor = remember(customHexInput) { parseHexColor(customHexInput) }
                        Box(
                            Modifier.size(40.dp).clip(CornerSoft)
                                .background(previewColor ?: MaterialTheme.colorScheme.surfaceVariant),
                        )
                        TextButton(
                            enabled = previewColor != null && customHexInput != accent.customHex,
                            onClick = { onAccent(accent.copy(customHex = customHexInput)) },
                        ) { Text("Apply") }
                    }
                    AccentMode.Brand -> Unit
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
    if (embedded) { body(PaddingValues(0.dp)); return }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Theme") },
                navigationIcon = { BackIcon(onClick = onBack) },
            )
        },
    ) { padding -> body(padding) }
}

private fun ThemePreference.Mode.label(): String = when (this) {
    ThemePreference.Mode.System -> "System"
    ThemePreference.Mode.Light -> "Light"
    ThemePreference.Mode.Dark -> "Dark"
}

@Composable
private fun FeatureToggleRow(
    label: String,
    description: String,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    switchEnabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = enabled, onCheckedChange = onChange, enabled = switchEnabled)
    }
}

@Composable
private fun AccentSwatchRow(label: String, color: Color?, fallbackHint: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            Modifier.size(32.dp).clip(CornerSoft)
                .background(color ?: MaterialTheme.colorScheme.surfaceVariant),
        )
        Text(
            text = if (color != null) label else fallbackHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ColorRow(label: String, value: String, onValue: (String) -> Unit) {
    val parsed = parseHexColor(value)
    var wheelOpen by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(label, Modifier.width(88.dp), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = value,
                onValueChange = onValue,
                placeholder = { Text("#RRGGBB") },
                singleLine = true,
                isError = parsed == null,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier.size(36.dp).clip(CornerSoft)
                    .background(parsed ?: MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { wheelOpen = !wheelOpen },
            )
        }
        if (wheelOpen) {
            ColorWheel(
                color = parsed ?: MaterialTheme.colorScheme.primary,
                onColor = { onValue(it.hex()) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Name, light or dark, five colors, and a live preview of the derived scheme. */
@Composable
private fun CustomThemeEditor(
    draft: CustomTheme,
    onDraft: (CustomTheme) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = draft.name,
                onValueChange = { onDraft(draft.copy(name = it)) },
                label = { Text("Theme name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!draft.dark, { onDraft(draft.copy(dark = false)) }, { Text("Light") })
                FilterChip(draft.dark, { onDraft(draft.copy(dark = true)) }, { Text("Dark") })
            }
            ColorRow("Primary", draft.primary) { onDraft(draft.copy(primary = it)) }
            ColorRow("Secondary", draft.secondary) { onDraft(draft.copy(secondary = it)) }
            ColorRow("Tertiary", draft.tertiary) { onDraft(draft.copy(tertiary = it)) }
            ColorRow("Background", draft.background) { onDraft(draft.copy(background = it)) }
            ColorRow("Surface", draft.surface) { onDraft(draft.copy(surface = it)) }
            MaterialTheme(colorScheme = customScheme(draft)) {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.onBackground,
                    shape = CornerSoft,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Preview", style = MaterialTheme.typography.titleSmall)
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            shape = CornerSoft,
                        ) {
                            Text("A message on a surface.", Modifier.padding(8.dp))
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Button(onClick = {}) { Text("Primary") }
                            FilterChip(true, {}, { Text("Selected") })
                            Text("Tertiary", color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSave, enabled = draft.valid) { Text("Save and use") }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }
    }
}
