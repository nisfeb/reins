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
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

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

/**
 * A Bluetooth headset's microphone made the one in use for one dictation.
 * The link puts the headset in call mode (call-quality audio for
 * everything, music too), so it is let go as soon as the dictation ends,
 * and the read-back plays as media.
 */
internal object HeadsetRoute {
    /** Whether the headset's microphone is the one in use now. */
    @Volatile var held = false
        private set
    private var audio: android.media.AudioManager? = null

    /** The headset microphones: the classic hands-free kind, and LE Audio's (newer earbuds). */
    val MICS = setOf(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, android.media.AudioDeviceInfo.TYPE_BLE_HEADSET)

    /** Hold the headset's microphone (main thread); true when the link was newly set up. */
    fun take(context: Context): Boolean {
        if (held) return false
        val a = audio ?: context.getSystemService(android.media.AudioManager::class.java).also { audio = it } ?: return false
        held = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                val dev = a.availableCommunicationDevices.firstOrNull { it.type in MICS }
                dev != null && a.setCommunicationDevice(dev)
            } else {
                val has = a.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS).any { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                @Suppress("DEPRECATION")
                if (has && a.isBluetoothScoAvailableOffCall) { a.startBluetoothSco(); a.isBluetoothScoOn = true; true } else false
            }
        }.getOrDefault(false)
        if (held) HeadsetLog.add("mic: link set up")
        return held
    }

    /** Let the link go now (main thread). */
    fun drop() {
        if (!held) return
        held = false
        HeadsetLog.add("mic: link let go")
        val a = audio ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) a.clearCommunicationDevice()
            else {
                @Suppress("DEPRECATION")
                run { a.isBluetoothScoOn = false; a.stopBluetoothSco() }
            }
        }
    }
}

/** Hands-free's tones: on the headset's link while it is held, else as media. */
internal object Earcon {
    fun play(cue: Cue) = runCatching {
        val (tone, ms) = when (cue) {
            Cue.Listening -> android.media.ToneGenerator.TONE_PROP_BEEP to 120
            Cue.Sent -> android.media.ToneGenerator.TONE_PROP_ACK to 200
            Cue.Done -> android.media.ToneGenerator.TONE_PROP_BEEP2 to 250
            Cue.NeedsYou -> android.media.ToneGenerator.TONE_CDMA_PIP to 400
            Cue.Error -> android.media.ToneGenerator.TONE_PROP_NACK to 300
        }
        val stream = if (HeadsetRoute.held) android.media.AudioManager.STREAM_VOICE_CALL else android.media.AudioManager.STREAM_MUSIC
        val g = android.media.ToneGenerator(stream, 70)
        g.startTone(tone, ms)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ runCatching { g.release() } }, ms + 300L)
    }
}

/** The screen off and Do Not Disturb on (any filter short of letting everything through). */
@Composable
actual fun rememberQuietNow(): () -> Boolean {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val notes = context.getSystemService(android.app.NotificationManager::class.java)
        val quiet: () -> Boolean = {
            val dark = power?.isInteractive == false
            val filter = notes?.currentInterruptionFilter ?: android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            dark && filter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL &&
                filter != android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        }
        quiet
    }
}

/**
 * Other audio (music, a podcast) paused while reins listens or speaks,
 * and resumed when it is done: one thing in the ears at a time. Each
 * dictation and each reading holds the focus; it is let go a moment
 * after the last one ends, so a reading that runs straight into a
 * dictation (hands-free) does not let the music back in between.
 */
internal object VoiceFocus {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
    private var held = 0
    private var request: android.media.AudioFocusRequest? = null
    private var letting: kotlinx.coroutines.Job? = null

    /** How long the focus outlives its last holder. */
    private const val GRACE_MS = 700L

    /** Hold the focus whenever [busy] is true, until the job returned is cancelled. */
    fun follow(context: Context, busy: kotlinx.coroutines.flow.Flow<Boolean>): kotlinx.coroutines.Job? {
        val a = context.applicationContext.getSystemService(android.media.AudioManager::class.java) ?: return null
        return scope.launch {
            var on = false
            try {
                busy.collect { now ->
                    if (now == on) return@collect
                    on = now
                    if (now) take(a) else give(a)
                }
            } finally {
                if (on) give(a)
            }
        }
    }

    // main thread
    private fun take(a: android.media.AudioManager) {
        letting?.cancel(); letting = null
        if (held++ > 0 || request != null) return
        // exclusive: the other app pauses rather than ducks
        val got = runCatching {
            val r = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .build()
            request = r
            a.requestAudioFocus(r)
        }.getOrElse { HeadsetLog.problem("focus: ${it.message ?: it}"); -1 }
        HeadsetLog.add("focus: taken ($got)")
    }

    // main thread
    private fun give(a: android.media.AudioManager) {
        if (held == 0 || --held > 0) return
        letting?.cancel()
        letting = scope.launch {
            kotlinx.coroutines.delay(GRACE_MS)
            letting = null
            if (held > 0) return@launch
            request?.let { r -> runCatching { a.abandonAudioFocusRequest(r) } }
            request = null
            HeadsetLog.add("focus: let go")
        }
    }
}
