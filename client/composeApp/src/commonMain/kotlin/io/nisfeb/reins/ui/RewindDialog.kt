package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.REWIND_SCOPE
import io.nisfeb.reins.reins.RewindView
import io.nisfeb.reins.reins.canConfirmRewind
import io.nisfeb.reins.reins.rewindFileLabel
import io.nisfeb.reins.reins.rewindMore
import io.nisfeb.reins.reins.rewindPreviewSummary
import io.nisfeb.reins.reins.rewoundSummary

/**
 * Rewind a session's files to before one of the user's messages: what the
 * harness says would change, a confirm, then what it did. [view] is where
 * the rewind stands; file paths show from the session's [cwd].
 */
@Composable
fun RewindDialog(view: RewindView, cwd: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val confirmable = (view as? RewindView.Preview)?.let { canConfirmRewind(it.preview) } == true
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("rewindDialog"),
        title = { Text("Rewind files to before this message") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when (view) {
                    RewindView.Asking -> Text("Asking the machine what would change...")
                    RewindView.Rewinding -> Text("Restoring the files...")
                    is RewindView.Preview -> {
                        val p = view.preview
                        Text(rewindPreviewSummary(p), color = if (p.canRewind) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
                        FileList(p.filesChanged, p.files, cwd)
                    }
                    is RewindView.Done -> {
                        val r = view.result
                        Text(rewoundSummary(r), color = if (r.error == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
                        FileList(r.filesChanged, r.files, cwd)
                    }
                }
                Text(REWIND_SCOPE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp))
            }
        },
        confirmButton = {
            if (confirmable) TextButton(onClick = onConfirm, modifier = Modifier.testTag("rewindConfirm")) { Text("Rewind files") }
            else if (view is RewindView.Preview || view is RewindView.Done) TextButton(onClick = onDismiss) { Text("Done") }
        },
        dismissButton = {
            if (confirmable || view == RewindView.Asking) TextButton(onClick = onDismiss) { Text("Cancel") }
            // the restore goes on at the machine either way
            else if (view == RewindView.Rewinding) TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun FileList(named: List<String>, total: Int, cwd: String) {
    if (named.isEmpty()) return
    val mono = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp).padding(top = 8.dp)) {
        items(named) { Text(rewindFileLabel(it, cwd), style = mono) }
        rewindMore(total, named.size)?.let { more ->
            item { Text(more, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
