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

    /** A new name in the folder of clips for an m4a. */
    fun file(ctx: Context, prefix: String): File = dir(ctx).resolve("${prefix}_${System.nanoTime()}.$KEPT")

    const val KEPT = "m4a"

    /** The WAV that sound for the m4a [path] is made in, and played from, until it is whole. A WAV of old is its own. */
    fun making(path: String): File = File(if (path.endsWith(".$KEPT")) path.removeSuffix(".$KEPT") + ".wav" else path)

    /** What plays for [path] now: the WAV while it is made, or when the m4a could not be written, else the m4a. */
    fun sound(path: String): File = making(path).takeIf { it.exists() } ?: File(path)

    /** The name a copy of [sound] goes out under: its title, made safe for any file system, else "Caboose audio". */
    fun shareName(title: String, sound: File): String = app.caboose.share.ChatText.fileName(title, or = "Caboose audio") + "." + sound.extension

    fun mime(path: String) = if (path.endsWith(".wav")) "audio/wav" else "audio/mp4"

    /** The rate and the length in ms of what plays for [path]. Zeros while it has no sound. */
    fun info(path: String): Pair<Int, Long> {
        val f = sound(path)
        if (!f.exists()) return 0 to 0L
        if (f.path.endsWith(".wav")) return GrowingWav.rate(f).let { it to GrowingWav.ms(GrowingWav.sound(f), it) }
        return Aac.info(f) ?: (0 to 0L)
    }

    /** Turns the WAV of [path] into its m4a. When that fails the WAV stays and plays, see [sound]. */
    fun seal(path: String) {
        val wav = making(path)
        if (wav.path == path || !wav.exists()) return
        runCatching { wav.inputStream().use { it.skip(GrowingWav.HEADER); Aac.write(it, GrowingWav.rate(wav), File(path)) } }.onSuccess { wav.delete() }
    }

    /** [pcm] kept at [path], an m4a, which [sound] finds. */
    fun keep(path: File, pcm: ByteArray, rate: Int): File {
        val wav = making(path.path).also { it.parentFile?.mkdirs(); it.writeBytes(wav(pcm, rate)) }
        seal(path.path)
        return path
    }

    fun write(ctx: Context, pcm: ByteArray, rate: Int): File = keep(file(ctx, "clip"), pcm, rate)

    fun trim(ctx: Context) {
        val files = dir(ctx).listFiles().orEmpty().filter { it.isFile }
        evict(files.map { Entry(it.path, it.length(), it.lastModified()) }, System.currentTimeMillis()).forEach { File(it).delete() }
    }

    fun size(ctx: Context) = dir(ctx).listFiles().orEmpty().sumOf { it.length() }
}
