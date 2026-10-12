package io.nisfeb.reins

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.nisfeb.reins.ui.App
import io.nisfeb.reins.ui.theme.ReinsTheme
import io.nisfeb.reins.urbit.AndroidPrefs
import io.nisfeb.reins.urbit.AndroidSessionStore
import kotlinx.coroutines.asCoroutineDispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val http = OkHttpClient()

    // Single-threaded dispatcher for ReinsStore (F3). A daemon thread so it
    // doesn't keep the process alive past the activity.
    private val storeDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reins-store").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sessions = AndroidSessionStore(applicationContext)
        val prefs = AndroidPrefs(applicationContext)
        setContent {
            ReinsTheme {
                App(
                    sessionStore = sessions,
                    storeDispatcher = storeDispatcher,
                    httpClient = http,
                    prefs = prefs,
                )
            }
        }
    }
}
