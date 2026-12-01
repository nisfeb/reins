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
