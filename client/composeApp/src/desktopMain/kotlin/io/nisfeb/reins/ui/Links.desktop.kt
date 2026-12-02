package io.nisfeb.reins.ui

import androidx.compose.ui.platform.UriHandler
import java.util.concurrent.TimeUnit

private val isLinux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")

// Linux: xdg-open, which goes to the desktop's own browser and to whatever
// registered urb:// (lattice's desktop app does, each time it starts). AWT's
// browse needs GNOME libraries and fails silently on many desktops.
actual fun openOutside(uri: String, fallback: UriHandler) {
    if (isLinux && runCatching { ProcessBuilder("xdg-open", uri).inheritIO().start() }.isSuccess) return
    fallback.openUri(uri)
}

// Asked again at most once a minute: lattice may be installed (and register
// itself) while reins runs.
@Volatile private var urbChecked = 0L
@Volatile private var urbHandled = false

actual fun latticeAppHandlesUrb(): Boolean {
    val now = System.currentTimeMillis()
    if (now - urbChecked < 60_000) return urbHandled
    urbChecked = now
    urbHandled = when {
        isLinux -> runCatching {
            val p = ProcessBuilder("xdg-mime", "query", "default", "x-scheme-handler/urb")
                .redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            p.waitFor(3, TimeUnit.SECONDS) && p.exitValue() == 0 && out.endsWith(".desktop")
        }.getOrDefault(false)
        // macOS registers the scheme when the app is installed: there is no
        // cheap way to ask, so a lattice link goes to the web app there
        else -> false
    }
    return urbHandled
}
