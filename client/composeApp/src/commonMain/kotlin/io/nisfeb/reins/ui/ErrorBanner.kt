package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

/**
 * An error message the user can read, copy and dismiss. The text is in a
 * [SelectionContainer] so a drag selects it (Ctrl+C on desktop); Copy puts it
 * on the clipboard; ✕ calls [onClose]. [action] is an optional leading button,
 * e.g. "Retry". Replaces the old dead-end banners that could not be closed.
 */
@Composable
fun ErrorBanner(
    text: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    action: @Composable RowScope.() -> Unit = {},
) {
    val clipboard = LocalClipboardManager.current
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(Modifier.weight(1f)) {
                Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
            action()
            TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) { Text("Copy") }
            IconTooltip("Dismiss error") {
                TextButton(onClick = onClose, modifier = Modifier.semantics { contentDescription = "Dismiss error" }) {
                    androidx.compose.material3.Icon(CloseGlyph, contentDescription = null, modifier = androidx.compose.ui.Modifier.size(18.dp))
                }
            }
        }
    }
}
