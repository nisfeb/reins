package io.nisfeb.reins.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private fun isPng(b: ByteArray) =
    b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte()

actual fun downscaleImage(raw: ByteArray): PendingImage? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val (w, h) = scaledSize(bounds.outWidth, bounds.outHeight)
    // decode at the largest power-of-two shrink that stays above the target
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= w && bounds.outHeight / (sample * 2) >= h) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    val bmp = if (decoded.width == w && decoded.height == h) decoded else Bitmap.createScaledBitmap(decoded, w, h, true)
    fun enc(fmt: Bitmap.CompressFormat, q: Int) =
        ByteArrayOutputStream().also { bmp.compress(fmt, q, it) }.toByteArray()
    // JPEG has no alpha: flatten onto white first
    val opaque = if (bmp.hasAlpha()) {
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { out ->
            android.graphics.Canvas(out).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
        }
    } else bmp
    val jpeg = ByteArrayOutputStream().also { opaque.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
    val png = if (isPng(raw)) enc(Bitmap.CompressFormat.PNG, 100) else null
    return pickEncoding(jpeg, png)
}

actual fun decodeThumbnail(bytes: ByteArray): ImageBitmap? =
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()

/** The bytes behind [uri]; an oversized one is refused by its size, without reading it all. */
fun readImageUri(resolver: ContentResolver, uri: Uri): ByteArray? = runCatching {
    if (!acceptsImageUri(uri.scheme)) return null
    val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    if (size > MAX_RAW_IMAGE_BYTES) OVERSIZED_IMAGE
    else resolver.openInputStream(uri)?.use { it.readBytes() }
}.getOrNull()

@Composable
actual fun rememberImagePicker(onPicked: (List<ByteArray>) -> Unit): () -> Unit {
    val latest by rememberUpdatedState(onPicked)
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMAGES),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { uris.mapNotNull { readImageUri(resolver, it) } }
            latest(bytes)
        }
    }
    return {
        launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
}

actual fun clipboardHasImage(): Boolean = false

actual fun clipboardImage(): ByteArray? = null
