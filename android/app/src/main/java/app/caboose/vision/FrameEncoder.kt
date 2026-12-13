package app.caboose.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import java.io.ByteArrayOutputStream

/**
 * Turns a camera JPEG into the frame that is sent: upright, long edge [Frame.LONG_EDGE], re-encoded.
 * Re-encoding from pixels drops EXIF, so location and device data never leave the phone.
 */
object FrameEncoder {
    fun encode(jpeg: ByteArray, rotationDegrees: Int): ByteArray? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val src = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = Frame.sample(bounds.outWidth, bounds.outHeight) }) ?: return null
        val rotated = if (rotationDegrees % 360 != 0) Bitmap.createBitmap(src, 0, 0, src.width, src.height, Matrix().apply { postRotate(rotationDegrees.toFloat()) }, true) else src
        val (w, h) = Frame.target(rotated.width, rotated.height)
        val out = if (w != rotated.width || h != rotated.height) Bitmap.createScaledBitmap(rotated, w, h, true) else rotated
        Frame.encode { q -> ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray() }
    }.getOrNull()
}
