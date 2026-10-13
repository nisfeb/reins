package io.nisfeb.reins.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android: the share sheet, and the system's create-document picker for a file (written off the UI thread). */
@Composable
actual fun rememberShareOut(): ShareOut {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val failure = remember { MutableStateFlow<String?>(null) }
    // the text waiting for the picker to say where it goes
    val pending = remember { arrayOfNulls<String>(1) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val text = pending[0]
        pending[0] = null
        if (uri == null || text == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    (ctx.contentResolver.openOutputStream(uri) ?: error("no stream")).use { it.write(text.toByteArray()) }
                }
            }
            ok.onFailure { failure.value = "couldn't save: ${it.message}" }
        }
    }
    return remember(saver) {
        object : ShareOut {
            override val failure: StateFlow<String?> = failure
            override fun clearFailure() { failure.value = null }

            override fun share(subject: String, text: String) {
                // text/plain: what share targets take; markdown reads fine as text
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { ctx.startActivity(Intent.createChooser(send, "Share")) }
                    .onFailure { failure.value = "couldn't share: ${it.message}" }
            }

            override fun save(fileName: String, text: String) {
                pending[0] = text
                runCatching { saver.launch(fileName) }.onFailure { failure.value = "couldn't save: ${it.message}" }
            }
        }
    }
}
