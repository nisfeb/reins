package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.awt.Color
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Image
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

private fun isPng(b: ByteArray) =
    b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte()

private fun scaled(src: Image, w: Int, h: Int, type: Int, bg: Color?): BufferedImage {
    val out = BufferedImage(w, h, type)
    val g = out.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
    if (bg != null) { g.color = bg; g.fillRect(0, 0, w, h) }
    g.drawImage(src, 0, 0, w, h, null)
    g.dispose()
    return out
}

private fun jpeg(img: BufferedImage): ByteArray {
    val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
    val out = ByteArrayOutputStream()
    ImageIO.createImageOutputStream(out).use { ios ->
        writer.output = ios
        val p = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = JPEG_QUALITY / 100f
        }
        writer.write(null, IIOImage(img, null, null), p)
    }
    writer.dispose()
    return out.toByteArray()
}

private fun png(img: BufferedImage): ByteArray =
    ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()

actual fun downscaleImage(raw: ByteArray): PendingImage? {
    val src = runCatching { ImageIO.read(ByteArrayInputStream(raw)) }.getOrNull() ?: return null
    val (w, h) = scaledSize(src.width, src.height)
    // a smooth pre-shrink first: one bicubic pass from far above aliases
    val source: Image = if (w < src.width / 2) src.getScaledInstance(w, h, Image.SCALE_AREA_AVERAGING) else src
    val asJpeg = jpeg(scaled(source, w, h, BufferedImage.TYPE_INT_RGB, Color.WHITE))
    val asPng = if (isPng(raw)) {
        png(scaled(source, w, h, if (src.colorModel.hasAlpha()) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB, null))
    } else null
    return pickEncoding(asJpeg, asPng)
}

actual fun decodeThumbnail(bytes: ByteArray): ImageBitmap? =
    runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()

private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
// where the last pick was made, so the next dialog opens there
private var lastPickDir: String = System.getProperty("user.home").orEmpty()

@Composable
actual fun rememberImagePicker(onPicked: (List<ByteArray>) -> Unit): () -> Unit {
    val latest by rememberUpdatedState(onPicked)
    val scope = rememberCoroutineScope()
    return remember {
        {
            scope.launch {
                // the desktop's own picker where there is one (Linux: the
                // portal, kdialog or zenity), off the UI thread; AWT's elsewhere
                val native = withContext(Dispatchers.IO) {
                    pickWith(dialogTools(), { openCommand(it, "Attach images", IMAGE_EXTS, lastPickDir) })
                }
                val files: List<java.io.File> = if (native != null) native.map { java.io.File(it) } else {
                    val dialog = FileDialog(null as Frame?, "Attach images", FileDialog.LOAD).apply {
                        isMultipleMode = true
                        setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in IMAGE_EXTS }
                    }
                    try { dialog.isVisible = true; dialog.files.orEmpty().toList() } finally { dialog.dispose() }
                }
                if (files.isEmpty()) return@launch
                files.first().parent?.let { lastPickDir = it }
                // read off the UI thread; an oversized file is refused by its size, unread
                val bytes = withContext(Dispatchers.IO) {
                    files.map { f ->
                        runCatching { if (f.length() > MAX_RAW_IMAGE_BYTES) OVERSIZED_IMAGE else f.readBytes() }
                            .getOrDefault(ByteArray(0))
                    }
                }
                latest(bytes)
            }
        }
    }
}

actual fun clipboardHasImage(): Boolean = runCatching {
    Toolkit.getDefaultToolkit().systemClipboard.isDataFlavorAvailable(DataFlavor.imageFlavor)
}.getOrDefault(false)

actual fun clipboardImage(): ByteArray? = runCatching {
    val cb = Toolkit.getDefaultToolkit().systemClipboard
    if (!cb.isDataFlavorAvailable(DataFlavor.imageFlavor)) return null
    val img = cb.getData(DataFlavor.imageFlavor) as? Image ?: return null
    val buf = img as? BufferedImage ?: scaled(img, img.getWidth(null), img.getHeight(null), BufferedImage.TYPE_INT_ARGB, null)
    png(buf)
}.getOrNull()
