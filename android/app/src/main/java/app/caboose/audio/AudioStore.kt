package app.caboose.audio

import android.content.Context
import java.io.File

/**
 * Clips that speak a text. They live in the cache folder, which is not backed up, and are evicted oldest first.
 * The gateway can make a clip again from its text, so a missing file is a normal state, not an error.
 */
object AudioStore {
    /** Placeholders in `Message.mediaPath` while a clip is being made or after it failed. */
    const val MAKING = "making"
    const val FAILED = "failed"
    const val MAX_CHARS = 2000
    const val MAX_BYTES = 200L * 1024 * 1024
    const val MAX_AGE_MS = 14L * 24 * 3600 * 1000

    class Entry(val path: String, val size: Long, val modified: Long)

    /** A 16-bit mono PCM clip as a WAV file, which every Android player opens. */
    fun wav(pcm: ByteArray, rate: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(pcm.size + 44)
        fun i32(v: Int) = out.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
        fun i16(v: Int) = out.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
        out.write("RIFF".toByteArray()); i32(36 + pcm.size); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
        out.write("data".toByteArray()); i32(pcm.size); out.write(pcm)
        return out.toByteArray()
    }

    /** Files to delete: anything older than the age limit, then the oldest until the folder fits. */
    fun evict(files: List<Entry>, now: Long, maxBytes: Long = MAX_BYTES, maxAgeMs: Long = MAX_AGE_MS): List<String> {
        val old = files.filter { now - it.modified > maxAgeMs }
        var left = files - old.toSet()
        var total = left.sumOf { it.size }
        val over = mutableListOf<Entry>()
        for (e in left.sortedBy { it.modified }) { if (total <= maxBytes) break; over += e; total -= e.size }
        return (old + over).map { it.path }
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "audio").apply { mkdirs() }

    /** A new file name in the folder of clips. */
    fun file(ctx: Context, prefix: String): File = dir(ctx).resolve("${prefix}_${System.nanoTime()}.wav")

    fun write(ctx: Context, pcm: ByteArray, rate: Int): File =
        dir(ctx).resolve("clip_${System.nanoTime()}.wav").also { it.writeBytes(wav(pcm, rate)) }

    fun trim(ctx: Context) {
        val files = dir(ctx).listFiles().orEmpty().filter { it.isFile }
        evict(files.map { Entry(it.path, it.length(), it.lastModified()) }, System.currentTimeMillis()).forEach { File(it).delete() }
    }

    fun size(ctx: Context) = dir(ctx).listFiles().orEmpty().sumOf { it.length() }
}
