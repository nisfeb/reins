package io.nisfeb.reins

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import io.nisfeb.reins.ui.readImageUri
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.nisfeb.reins.ui.App
import io.nisfeb.reins.ui.theme.ReinsTheme
import io.nisfeb.reins.urbit.AndroidPrefs
import io.nisfeb.reins.urbit.AndroidSessionStore
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import okhttp3.OkHttpClient
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val http = OkHttpClient()

    // Single-threaded dispatcher for ReinsStore (F3). A daemon thread so it
    // doesn't keep the process alive past the activity.
    private val storeDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reins-store").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    // Each ON_RESUME, so the store retries dropped feeds without waiting.
    private val resumed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    // Images from the system Share sheet; App attaches them to a session.
    private val shared = MutableStateFlow<List<ByteArray>>(emptyList())

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShare(intent)
        setIntent(Intent())
    }

    @Suppress("DEPRECATION")
    private fun sharedUris(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_STREAM),
        )
        Intent.ACTION_SEND_MULTIPLE ->
            (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)).orEmpty()
        else -> emptyList()
    }

    private fun takeShare(intent: Intent?) {
        val uris = intent?.let { sharedUris(it) }.orEmpty()
        if (uris.isEmpty()) return
        // read off the main thread; App downscales them
        Thread {
            val bytes = uris.mapNotNull { readImageUri(contentResolver, it) }
            if (bytes.isNotEmpty()) shared.value = shared.value + bytes
        }.start()
    }

    override fun onResume() {
        super.onResume()
        resumed.tryEmit(Unit)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // draw behind the system bars; Scaffold and imeAbove inset the content,
        // so the keyboard resizes the screen instead of panning it away
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val sessions = AndroidSessionStore(applicationContext)
        val prefs = AndroidPrefs(applicationContext)
        // once per share: a rotation recreates the activity with the same intent
        if (savedInstanceState == null) { takeShare(intent); setIntent(Intent()) }
        setContent {
            ReinsTheme {
                App(
                    sessionStore = sessions,
                    storeDispatcher = storeDispatcher,
                    httpClient = http,
                    prefs = prefs,
                    appResumed = resumed,
                    sharedImages = shared,
                )
            }
        }
    }
}
