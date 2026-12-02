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
import com.meta.wearable.dat.core.types.RegistrationState
import io.nisfeb.reins.ui.GlassesCamera
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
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

    override val available: Boolean
        get() = META_AI.any { pkg ->
            runCatching { activity.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
        }

    override suspend fun capture(interactive: Boolean): Result<ByteArray> = one.withLock {
        runCatching {
            withContext(Dispatchers.Main) {
                ready(interactive)
                shoot()
            }
        }.onFailure { if (it !is GlassesError) Log.w(TAG, "capture", it) }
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
        if (granted == PermissionStatus.Denied) {
            if (!interactive) fail("reins doesn't have the glasses camera yet; use the glasses button once")
            val answer = CompletableDeferred<Boolean>().also { cameraAnswer = it }
            cameraAsk.launch(Permission.CAMERA)
            if (!answer.await()) fail("the glasses camera wasn't allowed")
        }
    }

    private suspend fun shoot(): ByteArray {
        val session = Wearables.createSession(AutoDeviceSelector())
            .fold({ it }, { e, _ -> fail("no glasses: ${e.description}") })
        try {
            session.start()
            val up = withTimeoutOrNull(STEP_MS) {
                session.state.first { it == DeviceSessionState.STARTED || it == DeviceSessionState.STOPPED }
            }
            if (up != DeviceSessionState.STARTED) fail("the glasses didn't connect; are they on and out of the case?")
            val camera = session.addCamera(StreamConfiguration(videoQuality = VideoQuality.HIGH, compressVideo = true))
                .fold({ it }, { e, _ -> fail("the glasses camera wouldn't start: ${e.description}") })
            try {
                val stream = camera.stream
                stream.start().errorOrNull()?.let { fail("the glasses camera wouldn't start: ${it.description}") }
                val live = withTimeoutOrNull(STEP_MS) {
                    stream.state.first { it == StreamState.STREAMING || it == StreamState.STOPPED || it == StreamState.CLOSED }
                }
                if (live != StreamState.STREAMING) fail("the glasses camera didn't start")
                val taken = withTimeoutOrNull(STEP_MS) { stream.capturePhoto() } ?: fail("the picture didn't arrive")
                val photo = taken.fold({ it }, { e, _ -> fail("the picture failed: ${e.description}") })
                return withContext(Dispatchers.Default) { jpeg(photo) } ?: fail("the picture couldn't be read")
            } finally {
                runCatching { camera.stop() }
            }
        } finally {
            runCatching { session.stop() }
        }
    }

    companion object {
        private const val TAG = "reins-glasses"
        private const val STEP_MS = 15_000L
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
