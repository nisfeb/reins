package io.nisfeb.reins

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.nisfeb.reins.ui.App
import io.nisfeb.reins.ui.theme.ReinsTheme
import io.nisfeb.reins.urbit.FilePrefs
import io.nisfeb.reins.urbit.FileSessionStore
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import okhttp3.OkHttpClient
import java.util.concurrent.Executors
import kotlin.system.exitProcess

/**
 * Tear down [http] so the JVM can exit promptly. OkHttp's dispatcher uses
 * non-daemon worker threads and the SSE stream parks one in a blocking read,
 * so without this the process lingers after the window closes.
 */
private fun shutdownHttp(http: OkHttpClient) {
    runCatching { http.dispatcher.cancelAll() }
    runCatching { http.dispatcher.executorService.shutdownNow() }
    runCatching { http.connectionPool.evictAll() }
}

fun main() {
    val http = OkHttpClient()
    // Single-threaded dispatcher for ReinsStore (F3: its cross-session maps are
    // confined to one thread). A daemon thread so it never blocks JVM shutdown.
    val storeDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reins-store").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    val resumed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    application {
        // icon.png is rendered from branding/icon-src.svg by scripts/build-icons.sh
        @Suppress("DEPRECATION")
        Window(
            onCloseRequest = ::exitApplication,
            title = "reins",
            icon = androidx.compose.ui.res.painterResource("icon.png"),
        ) {
            // Regaining focus counts as a resume: dropped feeds retry at once.
            val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
            androidx.compose.runtime.LaunchedEffect(focused) { if (focused) resumed.tryEmit(Unit) }
            ReinsTheme {
                App(
                    sessionStore = FileSessionStore(),
                    storeDispatcher = storeDispatcher,
                    httpClient = http,
                    prefs = FilePrefs(),
                    appResumed = resumed,
                )
            }
        }
    }

    shutdownHttp(http)
    exitProcess(0)
}
