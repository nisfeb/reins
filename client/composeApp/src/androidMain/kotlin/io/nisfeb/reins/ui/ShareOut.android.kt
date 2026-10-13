package io.nisfeb.reins.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Android: the share sheet, and the system's create-document picker for a file. */
@Composable
actual fun rememberShareOut(): ShareOut {
    val ctx = LocalContext.current
    // the text waiting for the picker to say where it goes
    val pending = remember { arrayOfNulls<String>(1) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val text = pending[0]
        pending[0] = null
        if (uri != null && text != null) {
            runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } }
        }
    }
    return remember(saver) {
        object : ShareOut {
            override fun share(subject: String, text: String) {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/markdown"
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching {
                    ctx.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }

            override fun save(fileName: String, text: String) {
                pending[0] = text
                runCatching { saver.launch(fileName) }
            }
        }
    }
}
