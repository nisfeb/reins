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
                val tools = dialogTools()
                if (tools.isNotEmpty()) {
                    scope.launch {
                        val start = File(System.getProperty("user.home").orEmpty(), fileName).path
                        val picked = withContext(Dispatchers.IO) { pickWith(tools, { saveCommand(it, "Save session", start) }) }
                        if (picked == null) { EventQueue.invokeLater { saveWithAwt(fileName, text) }; return@launch }
                        val target = picked.firstOrNull() ?: return@launch
                        withContext(Dispatchers.IO) { runCatching { File(target).writeText(text) } }
                            .onFailure { _failure.value = "couldn't save: ${it.message}" }
                    }
                    return
                }
                EventQueue.invokeLater { saveWithAwt(fileName, text) }
            }

            // AWT's own dialog: the native one off Linux, the last resort on it
            private fun saveWithAwt(fileName: String, text: String) {
                run {
                    val dialog = FileDialog(null as Frame?, "Save session", FileDialog.SAVE).apply { file = fileName }
                    val target = try {
                        dialog.isVisible = true
                        dialog.file?.let { File(dialog.directory, it) }
                    } finally {
                        dialog.dispose()
                    }
                    target ?: return@run
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { target.writeText(text) } }
                        ok.onFailure { _failure.value = "couldn't save: ${it.message}" }
                    }
                }
            }
        }
    }
}
