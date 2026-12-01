package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.ui.theme.TalonTypography

/**
 * Settings › Text size: the interface's size and the conversation's,
 * each stepped 10% at a time between 80% and 180%. They are this
 * device's and sit apart from the theme, so changing one never touches
 * the other.
 */
@Composable
fun TextSizeSettings(sizes: TextSizes) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Text size", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
        Text(
            "Kept on this device and apart from the theme: changing the theme leaves these as they are.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SizeRow(
            "Interface", "Lists, menus, settings and top bars.",
            sizes.ui, sizes::stepUi,
        )
        SizeRow(
            "Conversation", "A session's messages and the composer. Ctrl+= and Ctrl+- in a session, or the volume keys on Android, change it too.",
            sizes.conversation, sizes::stepConversation,
        )
        Text(
            "The conversation looks like this.",
            style = TalonTypography.bodyMedium.scaled(sizes.conversation),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun SizeRow(label: String, help: String, value: Float, step: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { step(-1) }, modifier = Modifier.semantics { contentDescription = "$label text smaller" }) { Text("A−") }
            Text(
                TextScale.percent(value), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 56.dp).semantics { contentDescription = "$label text size" },
            )
            OutlinedButton(onClick = { step(1) }, modifier = Modifier.semantics { contentDescription = "$label text larger" }) { Text("A+") }
            if (value != 1f) TextButton(onClick = { step(0) }) { Text("Reset") }
        }
    }
}
