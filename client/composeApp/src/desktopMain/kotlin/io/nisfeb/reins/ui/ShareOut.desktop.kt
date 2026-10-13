package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

/** Desktop has no share sheet: sharing copies the text; saving asks where with the system file dialog. */
@Composable
actual fun rememberShareOut(): ShareOut = remember {
    object : ShareOut {
        override fun share(subject: String, text: String) {
            runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
        }

        override fun save(fileName: String, text: String) {
            val dialog = FileDialog(null as Frame?, "Save session", FileDialog.SAVE).apply { file = fileName }
            dialog.isVisible = true
            val name = dialog.file ?: return
            runCatching { File(dialog.directory, name).writeText(text) }
        }
    }
}
