package io.nisfeb.reins.ui

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * A media session that takes the headset's play/pause (a single tap on
 * Ray-Ban Meta's temple) while hands-free is on. Android sends media
 * buttons to the app that last played audio, and the read-back's audio
 * comes from the speech engine's own process, so a moment of silence is
 * played from this one to claim them.
 */
internal class HeadsetButton(private val context: Context) {
    val taps = MutableSharedFlow<Unit>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var session: MediaSession? = null

    fun start() {
        if (session != null) return
        val s = runCatching { MediaSession(context, "reins-hands-free") }.getOrNull() ?: return
        s.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(intent: Intent): Boolean {
                @Suppress("DEPRECATION")
                val ev = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
                if (ev.action == KeyEvent.ACTION_DOWN) HeadsetLog.add("media session: ${KeyEvent.keyCodeToString(ev.keyCode)} (${ev.device?.name ?: "no device"})")
                if (ev.keyCode !in BUTTONS) return false
                if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) taps.tryEmit(Unit)
                return true
            }
        })
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE)
                .setState(PlaybackState.STATE_PAUSED, 0, 1f)
                .build(),
        )
        s.isActive = true
        session = s
        claimButtons()
    }

    fun stop() {
        session?.let { runCatching { it.isActive = false; it.release() } }
        session = null
    }

    /** Play a moment of silence, so this app is again the one that last played audio. */
    fun claimButtons() = runCatching {
        if (session == null) return@runCatching
        val rate = 8000
        val bytes = rate / 5 * 2   // 200 ms of 16-bit silence
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(ByteArray(bytes), 0, bytes)
        track.setNotificationMarkerPosition(bytes / 2 - 1)
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(t: AudioTrack) { runCatching { t.release() } }
            override fun onPeriodicNotification(t: AudioTrack) {}
        })
        track.play()
    }

    /** A media key that reached the activity instead of the session: a tap all the same. */
    fun key(ev: KeyEvent): Boolean {
        if (session == null || ev.keyCode !in BUTTONS) return false
        if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) taps.tryEmit(Unit)
        return true
    }

    companion object {
        val BUTTONS = setOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK)
    }
}

/**
 * One media session for the whole app, held while any screen wants taps:
 * a session per screen left Android sending the button to the one just
 * closed when the session list came back.
 */
internal object Headset {
    private var button: HeadsetButton? = null
    private var users = 0

    fun take(context: Context): HeadsetButton {
        val b = button ?: HeadsetButton(context.applicationContext).also { button = it }
        if (users++ == 0) b.start() else b.claimButtons()
        HeadsetLog.add("button: taken ($users)")
        return b
    }

    /** A key event from the activity; true when it was a tap taken here. */
    fun key(ev: KeyEvent): Boolean = users > 0 && button?.key(ev) == true

    fun give() {
        if (--users == 0) button?.stop()
        HeadsetLog.add("button: given ($users)")
    }
}

@Composable
actual fun rememberHeadsetTaps(on: Boolean): Flow<Unit>? {
    val context = LocalContext.current.applicationContext
    var button by remember { mutableStateOf<HeadsetButton?>(null) }
    DisposableEffect(on) {
        if (on) button = Headset.take(context)
        onDispose { if (on) { Headset.give(); button = null } }
    }
    // the speech engine played last: claim the buttons back after each reading
    val speech = LocalSpeech.current
    LaunchedEffect(button, speech) {
        val b = button ?: return@LaunchedEffect
        speech?.speaking?.collect { if (!it) b.claimButtons() }
    }
    return button?.taps
}

@Composable
actual fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        if (on) view.keepScreenOn = true
        onDispose { if (on) view.keepScreenOn = false }
    }
}
