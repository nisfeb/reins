package io.nisfeb.reins

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.DeviceSessionError
import com.meta.wearable.dat.core.types.RegistrationState
import io.nisfeb.reins.ui.HeadsetLog
import io.nisfeb.reins.ui.GlassesCamera
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

/** A refusal or failure, worded to be shown or said. */
private class GlassesError(message: String) : Exception(message)

private fun fail(why: String): Nothing = throw GlassesError(why)

/**
 * The camera on Meta glasses, through Meta's Wearables Device Access
 * Toolkit and the Meta AI app. Made with the activity, before it starts,
 * since its permission prompts are activity results.
 *
 * Each picture is its own short session: connect, start a video stream,
 * take a still from it, and let go. The stream's still is what Meta's own
 * samples use on hardware; the standalone photo path is experimental.
 * The first picture taken from the composer also connects reins to Meta
 * AI and asks for the camera there; hands-free, with no screen to show
 * Meta AI on, only takes pictures once that is done.
 */
class MetaGlasses(private val activity: ComponentActivity) : GlassesCamera {
    private var nearbyAnswer: CompletableDeferred<Boolean>? = null
    private val nearby = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        nearbyAnswer?.complete(it)
    }
    private var cameraAnswer: CompletableDeferred<Boolean>? = null
    private val cameraAsk = activity.registerForActivityResult(Wearables.RequestPermissionContract()) { r ->
        cameraAnswer?.complete(r.getOrNull() == PermissionStatus.Granted)
    }
    private val one = Mutex()
    // one for the app's life, as Meta's samples keep it: a fresh one has
    // not yet seen the glasses. Made only once the toolkit has started:
    // its constructor reaches into the toolkit, and made with the activity
    // it crashed reins on launch.
    private val selector by lazy { AutoDeviceSelector() }

    override val available: Boolean
        get() = META_AI.any { pkg ->
            runCatching { activity.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
        }

    override suspend fun capture(interactive: Boolean): Result<ByteArray> = one.withLock {
        runCatching {
            withContext(Dispatchers.Main) {
                ready(interactive)
                shoot(interactive)
            }
        }.onFailure {
            // stopped, not failed: nothing to say about it
            if (it is kotlinx.coroutines.CancellationException) throw it
            if (it !is GlassesError) Log.w(TAG, "capture", it)
            HeadsetLog.problem("glasses: ${it.message ?: it}")
        }
            .recoverCatching { if (it is GlassesError) throw it else fail(it.message ?: "the glasses didn't answer") }
    }

    private suspend fun ready(interactive: Boolean) {
        if (Build.VERSION.SDK_INT >= 31 &&
            activity.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            if (!interactive) fail("reins needs the Nearby devices permission first, from the glasses button")
            val answer = CompletableDeferred<Boolean>().also { nearbyAnswer = it }
            nearby.launch(Manifest.permission.BLUETOOTH_CONNECT)
            if (!answer.await()) fail("reins can't reach the glasses without the Nearby devices permission")
        }
        start(activity)
        // the toolkit finds Meta AI a moment after it starts
        val seen = withTimeoutOrNull(5_000) {
            Wearables.registrationState.first { it == RegistrationState.REGISTERED || it == RegistrationState.AVAILABLE }
        }
        note("registration $seen")
        if (seen == null) fail("Meta AI can't be reached; is Developer Mode on in Meta AI?")
        if (seen != RegistrationState.REGISTERED) {
            if (!interactive) fail("reins isn't connected to Meta AI yet; use the glasses button once")
            Wearables.startRegistration(activity)
            withTimeoutOrNull(180_000) { Wearables.registrationState.first { it == RegistrationState.REGISTERED } }
                ?: fail("reins wasn't connected to Meta AI")
        }
        // with no glasses on the link the check fails rather than answers;
        // the session below then says what is wrong
        val granted = Wearables.checkPermissionStatus(Permission.CAMERA).getOrNull()
        note("camera permission ${granted ?: "unknown"}")
        if (granted == PermissionStatus.Denied) {
            if (!interactive) fail("reins doesn't have the glasses camera yet; use the glasses button once")
            val answer = CompletableDeferred<Boolean>().also { cameraAnswer = it }
            cameraAsk.launch(Permission.CAMERA)
            if (!answer.await()) fail("the glasses camera wasn't allowed")
        }
    }

    private suspend fun shoot(interactive: Boolean): ByteArray = coroutineScope {
        // the glasses Meta AI has on its link; the selector learns of them
        // a moment after the toolkit starts
        val device = withTimeoutOrNull(DEVICE_MS) { selector.activeDeviceFlow().first { it != null } }
        note("device ${device ?: "none"}; known ${Wearables.devices.value.size}")
        if (device == null) fail("no glasses on Meta AI's link; are they on, out of the case and connected in Meta AI?")
        val session = Wearables.createSession(selector)
            .fold({ it }, { e, _ -> refused(e, interactive) })
        // the session's errors come apart from its state: the glasses
        // wanting an update, say, arrives once and the session stops
        val errors = mutableListOf<DeviceSessionError>()
        val heard = launch { session.errors.collect { errors.add(it); note("session error $it") } }
        val states = launch { session.state.collect { note("session $it") } }
        try {
            session.start()
            val up = withTimeoutOrNull(STEP_MS) {
                session.state.first { it == DeviceSessionState.STARTED || it == DeviceSessionState.STOPPED }
            }
            if (up != DeviceSessionState.STARTED) {
                errors.firstOrNull()?.let { refused(it, interactive) }
                fail("the glasses didn't start a session (${session.state.value})")
            }
            val camera = session.addCamera(StreamConfiguration(videoQuality = VideoQuality.HIGH, compressVideo = true))
                .fold({ it }, { e, _ -> refused(e, interactive) })
            try {
                val stream = camera.stream
                val streamStates = launch { stream.state.collect { note("stream $it") } }
                try {
                    stream.start().errorOrNull()?.let { fail("the glasses camera wouldn't start: ${it.description}") }
                    val live = withTimeoutOrNull(STEP_MS) {
                        stream.state.first { it == StreamState.STREAMING || it == StreamState.STOPPED || it == StreamState.CLOSED }
                    }
                    if (live != StreamState.STREAMING) {
                        errors.firstOrNull()?.let { refused(it, interactive) }
                        fail("the glasses camera didn't start (${stream.state.value})")
                    }
                    val taken = withTimeoutOrNull(STEP_MS) { stream.capturePhoto() } ?: fail("the picture didn't arrive")
                    val photo = taken.fold({ it }, { e, _ -> fail("the picture failed: ${e.description}") })
                    withContext(Dispatchers.Default) { jpeg(photo) } ?: fail("the picture couldn't be read")
                } finally {
                    streamStates.cancel()
                }
            } finally {
                runCatching { camera.stop() }
            }
        } finally {
            runCatching { session.stop() }
            heard.cancel()
            states.cancel()
        }
    }

    /**
     * Fail for [e]. The glasses keep a small app of reins' own beside
     * their firmware, and Meta AI's firmware check does not cover it: when
     * that wants updating, and someone is at the screen, open the page in
     * Meta AI that updates it.
     */
    private fun refused(e: DeviceSessionError, interactive: Boolean): Nothing {
        if (e != DeviceSessionError.DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED) fail(said(e))
        if (!interactive) fail("the app on the glasses needs an update; use the glasses button on the screen")
        Wearables.openDATGlassesAppUpdate(activity).fold(
            { fail("opening Meta AI to update the app on the glasses; take the picture again once it's done") },
            { n, _ -> note("couldn't open the glasses app update: $n"); fail(said(e)) },
        )
    }

    companion object {
        private const val TAG = "reins-glasses"
        private const val STEP_MS = 20_000L
        private const val DEVICE_MS = 10_000L

        /** A step, for the headset log in Voice settings. */
        private fun note(what: String) {
            Log.i(TAG, what)
            HeadsetLog.add("glasses: $what")
        }

        /** What a session error means, said plainly. */
        private fun said(e: DeviceSessionError): String = when (e) {
            DeviceSessionError.DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED ->
                "the app on the glasses needs an update, apart from their firmware; " +
                    "Meta AI wouldn't open it, so try the glasses button again"
            DeviceSessionError.NO_ELIGIBLE_DEVICE -> "no glasses on Meta AI's link; are they on and connected?"
            DeviceSessionError.DEVICE_DISCONNECTED -> "the glasses disconnected"
            DeviceSessionError.NOT_REGISTERED -> "reins isn't connected to Meta AI; use the glasses button again"
            DeviceSessionError.CAPABILITY_DENIED -> "the glasses camera isn't allowed for reins in Meta AI"
            DeviceSessionError.SESSION_ALREADY_EXISTS -> "another app is using the glasses"
            DeviceSessionError.INSUFFICIENT_SDK_VERSION -> "Meta AI or the glasses are too old for reins; update them"
            DeviceSessionError.THERMAL_CRITICAL, DeviceSessionError.THERMAL_EMERGENCY -> "the glasses are too hot"
            DeviceSessionError.BATTERY_CRITICAL, DeviceSessionError.PEAK_POWER_SHUTDOWN -> "the glasses' battery is too low"
            else -> "the glasses refused: $e"
        }
        private val META_AI = listOf("com.facebook.stella", "com.facebook.stella_debug")
        private var started = false

        private fun start(activity: Activity) {
            if (started) return
            Wearables.initialize(activity.applicationContext)
                .errorOrNull()?.let { fail("Meta's glasses toolkit didn't start: ${it.description}") }
            started = true
        }

        /**
         * A picture as JPEG, turned upright: the glasses keep the turn in
         * EXIF, which decoding ignores, and the rest of reins reads none.
         */
        private fun jpeg(photo: PhotoData): ByteArray? {
            val bmp: Bitmap
            var turn = 0
            when (photo) {
                is PhotoData.Bitmap -> bmp = photo.bitmap
                is PhotoData.HEIC -> {
                    val buf = photo.data.duplicate().apply { rewind() }
                    val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                    bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
                    val o = runCatching {
                        ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                    turn = when (o) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270
                        else -> 0
                    }
                }
            }
            val upright = if (turn == 0) bmp
                else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
            return ByteArrayOutputStream().also { upright.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
        }
    }
}

/**
 * Where Meta AI comes back to once reins is connected to it or given the
 * camera: it brings the running reins forward and goes.
 */
class GlassesReturnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        finish()
    }
}
