package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * A headset's play/pause, while [on]: on Linux reins joins the session
 * bus as an MPRIS player (Mpris.kt), which is where the desktop sends a
 * Bluetooth headset's buttons. While on, the microphone is also held open
 * between dictations, as Android holds the headset's link. Null on other
 * systems: there the screen's microphone starts each turn.
 */
@Composable
actual fun rememberHeadsetTaps(on: Boolean): Flow<Unit>? {
    val linux = remember { System.getProperty("os.name").orEmpty().lowercase().contains("linux") }
    val taps = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 4) }
    DisposableEffect(on) {
        DesktopMic.hold = on
        val player = if (on && linux) MprisPlayer(onTap = { taps.tryEmit(Unit) }).takeIf { it.start() } else null
        onDispose {
            player?.stop()
            DesktopMic.hold = false
        }
    }
    return if (linux) taps else null
}

/**
 * On Linux: the session locked (logind's LockedHint) and Do Not Disturb
 * on (the notification server's Inhibited, as KDE and GNOME set it). Each
 * is asked of a small command, at most every [QuietCheck.EVERY_MS].
 * Never quiet elsewhere.
 */
@Composable
actual fun rememberQuietNow(): () -> Boolean = remember { QuietCheck::now }

internal object QuietCheck {
    const val EVERY_MS = 15_000L
    private val linux = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
    @Volatile private var at = 0L
    @Volatile private var last = false

    fun now(): Boolean {
        if (!linux) return false
        val t = System.currentTimeMillis()
        if (t - at < EVERY_MS) return last
        at = t
        last = runCatching { locked() && disturbOff() }.getOrDefault(false)
        return last
    }

    private fun run(vararg cmd: String): String? = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); return null }
        p.inputStream.readAllBytes().decodeToString().trim()
    }.getOrNull()

    private fun locked(): Boolean {
        val user = System.getProperty("user.name") ?: return false
        val session = run("loginctl", "show-user", user, "-p", "Display", "--value")?.takeIf { it.isNotEmpty() } ?: return false
        return lockedHint(run("loginctl", "show-session", session, "-p", "LockedHint", "--value"))
    }

    // "Do Not Disturb" is the notification server holding notifications back
    private fun disturbOff(): Boolean = inhibited(run("busctl", "--user", "get-property", "org.freedesktop.Notifications",
        "/org/freedesktop/Notifications", "org.freedesktop.Notifications", "Inhibited"))

    fun lockedHint(out: String?): Boolean = out?.trim() == "yes"
    fun inhibited(out: String?): Boolean = out?.trim() == "b true"
}
