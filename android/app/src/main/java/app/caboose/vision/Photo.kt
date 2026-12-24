package app.caboose.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream

/** Every photo a person adds is read here: from the camera, the picker, a share or a file. */
object Photo {
    const val LONG_EDGE = 1280

    /**
     * The picture upright and no longer than [longEdge]. BitmapFactory leaves the direction of EXIF or HEIF to its caller,
     * ImageDecoder applies it. It also decodes straight to the small size, so a large photo never fills the memory.
     */
    fun decode(ctx: Context, uri: Uri, longEdge: Int): Bitmap = pngTurn(ctx, uri)?.let { png(ctx, uri, longEdge, it) } ?: ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
        // A hardware bitmap has no pixels to read.
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        // A photo whose end is missing is still worth showing.
        d.setOnPartialImageListener { true }
        val scale = longEdge.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1f) d.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
    }

    /** Android 15 still ignores the direction in a PNG, and a later one may not. So such a file goes to the decoder that never applies it. Null for any other file. */
    private fun pngTurn(ctx: Context, uri: Uri): Matrix? {
        val head = ByteArray(4)
        ctx.contentResolver.openInputStream(uri)!!.use { it.read(head) }
        if (!head.contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))) return null
        val exif = runCatching { ctx.contentResolver.openInputStream(uri)!!.use { ExifInterface(it) } }.getOrNull() ?: return null
        if (exif.rotationDegrees == 0 && !exif.isFlipped) return null
        return Matrix().apply { if (exif.isFlipped) postScale(-1f, 1f); postRotate(exif.rotationDegrees.toFloat()) }
    }

    private fun png(ctx: Context, uri: Uri, longEdge: Int, turn: Matrix): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        val long = maxOf(o.outWidth, o.outHeight)
        var sample = 1; while (long / (sample * 2) >= longEdge) sample *= 2
        val b = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
        val scale = longEdge.toFloat() / maxOf(b.width, b.height)
        if (scale < 1f) turn.postScale(scale, scale)
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, turn, true)
    }

    /** How often each picture was turned on this screen, so that it is drawn again. */
    val turned = androidx.compose.runtime.mutableStateMapOf<String, Int>()

    /**
     * Turns the stored picture [f] a quarter to the right, for good. Photos from before they were turned when added lie on their side,
     * and nothing in the file says so any more. [made] gets the turned picture before it takes the place of [f].
     */
    fun turn(f: java.io.File, made: (java.io.File) -> Unit = {}): Boolean = runCatching {
        val b = BitmapFactory.decodeFile(f.path) ?: return false
        val t = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(90f) }, true)
        val png = f.name.endsWith(".png", true)
        val next = java.io.File(f.parentFile, f.name + ".new")
        next.outputStream().use { t.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it) }
        made(next); next.renameTo(f)
    }.getOrDefault(false)

    /** What is stored and sent, or null for a file that is no picture. A new JPEG from pixels carries no EXIF, so no place and no device. */
    fun jpeg(ctx: Context, uri: Uri): ByteArray? = runCatching {
        ByteArrayOutputStream().also { decode(ctx, uri, LONG_EDGE).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }.getOrNull()
}
