package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SentTurn
import io.nisfeb.reins.reins.SessionEvent
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.roundToInt

// Turn images (2026-10-12 turn images spec): the client downscales every
// image before it is sent, so screenshots cross ames quickly.

const val MAX_IMAGES = 4
const val MAX_RAW_IMAGE_BYTES = 20 * 1024 * 1024
/** The long edge Claude reads at full detail. */
const val IMAGE_LONG_EDGE = 1568
const val JPEG_QUALITY = 85

/** An image ready to send: already downscaled and encoded. Equality is identity. */
class PendingImage(val mime: String, val bytes: ByteArray) {
    @OptIn(ExperimentalEncodingApi::class)
    fun base64(): String = Base64.encode(bytes)
}

/** [w]x[h] scaled so the long edge is at most [cap], aspect kept. */
fun scaledSize(w: Int, h: Int, cap: Int = IMAGE_LONG_EDGE): Pair<Int, Int> {
    val long = maxOf(w, h)
    if (long <= cap) return w to h
    val s = cap.toDouble() / long
    return if (w >= h) cap to maxOf(1, (h * s).roundToInt()) else maxOf(1, (w * s).roundToInt()) to cap
}

/** JPEG unless the source was a PNG ([png] non-null) whose PNG encoding is no larger. */
fun pickEncoding(jpeg: ByteArray, png: ByteArray?): PendingImage =
    if (png != null && png.size <= jpeg.size) PendingImage("image/png", png)
    else PendingImage("image/jpeg", jpeg)

/** Downscale and re-encode [raw]; null when it is not a readable image. Blocking: call off the UI thread. */
expect fun downscaleImage(raw: ByteArray): PendingImage?

/** What a picker hands back for a file over [MAX_RAW_IMAGE_BYTES], instead of reading it. */
val OVERSIZED_IMAGE: ByteArray = byteArrayOf(0x4F, 0x56, 0x45, 0x52)

/** Shared and picked images are read only from content:// URIs (never file:// or the network). */
fun acceptsImageUri(scheme: String?): Boolean = scheme == "content"

/** [downscaleImage] with the pick-time refusals, as user-facing messages. */
fun prepareImage(raw: ByteArray): Result<PendingImage> {
    if (raw === OVERSIZED_IMAGE || raw.size > MAX_RAW_IMAGE_BYTES) return Result.failure(IllegalArgumentException("that image is over 20 MB"))
    val img = runCatching { downscaleImage(raw) }.getOrNull()
        ?: return Result.failure(IllegalArgumentException("couldn't read that image"))
    return Result.success(img)
}

/** Add [new] to [current] up to [MAX_IMAGES]; the note says when some did not fit. */
fun addImages(current: List<PendingImage>, new: List<PendingImage>): Pair<List<PendingImage>, String?> {
    val room = (MAX_IMAGES - current.size).coerceAtLeast(0)
    return if (new.size <= room) (current + new) to null
    else (current + new.take(room)) to "at most $MAX_IMAGES images per turn"
}

/**
 * The ship logs only an image count, so the thumbnails come from what this
 * client sent: matched from the newest end, each logged turn with images
 * takes the last unclaimed sent turn with the same text. Both lists drop
 * their oldest entries, so pairing from the end keeps a trimmed log from
 * handing a newer turn an older turn's images. Keyed by log seq.
 */
fun thumbsForLog(log: List<Pair<Long, SessionEvent>>, sent: List<SentTurn>): Map<Long, List<PendingImage>> {
    val left = sent.toMutableList()
    val out = mutableMapOf<Long, List<PendingImage>>()
    for ((seq, e) in log.asReversed()) {
        val u = (e as? SessionEvent.Output)?.content as? OutputContent.User ?: continue
        if (u.images == 0) continue
        val i = left.indexOfLast { it.text == u.text }
        if (i >= 0) out[seq] = left.removeAt(i).images
    }
    return out
}

/** Decode encoded image bytes for display; null when undecodable. */
expect fun decodeThumbnail(bytes: ByteArray): ImageBitmap?

/** A launcher for the platform's image picker; it hands back the raw bytes of what was picked. */
@Composable
expect fun rememberImagePicker(onPicked: (List<ByteArray>) -> Unit): () -> Unit

/** Whether the system clipboard holds an image (cheap; false where unsupported). */
expect fun clipboardHasImage(): Boolean

/** The clipboard image, encoded, or null. Blocking: call off the UI thread. */
expect fun clipboardImage(): ByteArray?
