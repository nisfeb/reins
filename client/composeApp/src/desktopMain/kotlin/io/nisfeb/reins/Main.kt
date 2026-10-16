package io.nisfeb.reins

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import io.nisfeb.reins.reins.Sid
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.window.application
import io.nisfeb.reins.ui.App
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

/**
 * Name the X11 window class [name] so Linux panels and docks match reins'
 * windows to reins.desktop (StartupWMClass=reins) and show its icon. AWT
 * otherwise derives the class from the main class, io-nisfeb-reins-MainKt.
 * Reaching the field needs --add-opens java.desktop/sun.awt.X11, which the
 * Linux build adds; anywhere else this is a no-op.
 */
private fun setX11WmClass(name: String) {
    runCatching {
        val toolkit = java.awt.Toolkit.getDefaultToolkit()
        if (toolkit.javaClass.name != "sun.awt.X11.XToolkit") return
        toolkit.javaClass.getDeclaredField("awtAppClassName")
            .apply { isAccessible = true }
            .set(null, name)
    }
}

fun main() {
    // before any window exists: the class is read when a window is created
    setX11WmClass("reins")
    // the client's own errors, kept beside its other files; crashes too
    val platform = "desktop ${System.getProperty("os.name").orEmpty()}"
    val errorLog = io.nisfeb.reins.reins.ErrorLog(java.io.File(FileSessionStore.defaultDir(), "reports.json"))
    io.nisfeb.reins.reins.installCrashHandler(errorLog, io.nisfeb.reins.reins.CLIENT_VERSION, platform)
    val http = OkHttpClient()
    // Single-threaded dispatcher for ReinsStore (F3: its cross-session maps are
    // confined to one thread). A daemon thread so it never blocks JVM shutdown.
    val storeDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reins-store").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    val resumed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    // A clicked notification opens its session.
    val openRequest = MutableStateFlow<Sid?>(null)

    application {
        // icon.png is rendered from branding/icon-src.svg by scripts/build-icons.sh
        @Suppress("DEPRECATION")
        val icon = androidx.compose.ui.res.painterResource("icon.png")
        val trayState = rememberTrayState()
        val windowState = rememberWindowState()
        var awtWindow by remember { mutableStateOf<ComposeWindow?>(null) }
        var lastNotified by remember { mutableStateOf<Sid?>(null) }
        // AWT reports a click on the tray icon or its notification as the
        // tray's action: bring the window up on the last notified session.
        Tray(
            icon = icon,
            state = trayState,
            tooltip = "reins",
            onAction = {
                lastNotified?.let { openRequest.value = it }
                windowState.isMinimized = false
                awtWindow?.apply { isVisible = true; toFront(); requestFocus() }
            },
        )
        Window(
            onCloseRequest = ::exitApplication,
            title = "reins",
            icon = icon,
            state = windowState,
        ) {
            awtWindow = window
            // Regaining focus counts as a resume: dropped feeds retry at once.
            val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
            androidx.compose.runtime.LaunchedEffect(focused) { if (focused) resumed.tryEmit(Unit) }
            App(
                sessionStore = FileSessionStore(),
                errorLog = errorLog,
                platform = platform,
                storeDispatcher = storeDispatcher,
                httpClient = http,
                prefs = FilePrefs(),
                appResumed = resumed,
                // On Linux the desktop notifier shows it; elsewhere the tray.
                // Neither takes actions, so a permission
                // request is answered in the app: a click opens its session.
                notifier = { n ->
                    if (n.sid != null) lastNotified = n.sid
                    val text = listOfNotNull(n.body, n.detail).joinToString("\n")
                    if (isLinux) nativeNotify(n.title, text)
                    else trayState.sendNotification(Notification(n.title, text, Notification.Type.Info))
                },
                openRequest = openRequest,
            )
        }
    }

    shutdownHttp(http)
    exitProcess(0)
}
