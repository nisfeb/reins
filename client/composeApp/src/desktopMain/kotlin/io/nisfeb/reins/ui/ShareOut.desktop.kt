package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.EventQueue
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

/**
 * Desktop has no share sheet: sharing copies the text. Saving asks where
 * with the system file dialog, shown later on the AWT event queue so the
 * caller never waits on it, and writes the file off the UI thread.
 */
@Composable
actual fun rememberShareOut(): ShareOut {
    val scope = rememberCoroutineScope()
    return remember(scope) {
        object : ShareOut {
            private val _failure = MutableStateFlow<String?>(null)
            override val failure: StateFlow<String?> = _failure
            override fun clearFailure() { _failure.value = null }

            override fun share(subject: String, text: String) {
                runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
                    .onFailure { _failure.value = "couldn't copy: ${it.message}" }
            }

            override fun save(fileName: String, text: String) {
                // the desktop's own save dialog where there is one, off the UI thread
                val tool = dialogTool()
                if (tool != null) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            val start = File(System.getProperty("user.home").orEmpty(), fileName).path
                            val target = runDialog(saveCommand(tool, "Save session", start)).firstOrNull() ?: return@withContext null
                            runCatching { File(target).writeText(text) }
                        }
                        ok?.onFailure { _failure.value = "couldn't save: ${it.message}" }
                    }
                    return
                }
                EventQueue.invokeLater {
                    val dialog = FileDialog(null as Frame?, "Save session", FileDialog.SAVE).apply { file = fileName }
                    val target = try {
                        dialog.isVisible = true
                        dialog.file?.let { File(dialog.directory, it) }
                    } finally {
                        dialog.dispose()
                    }
                    target ?: return@invokeLater
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { target.writeText(text) } }
                        ok.onFailure { _failure.value = "couldn't save: ${it.message}" }
                    }
                }
            }
        }
    }
}
