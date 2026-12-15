package app.caboose.audio

import java.io.File
import java.io.RandomAccessFile

/**
 * A WAV file of 16-bit mono sound that grows part by part. The header is written again after each part, so a file that is cut off
 * at any moment is a whole file, only shorter. Every part takes the rate of the first one.
 */
class GrowingWav(val file: File) {
    var rate = 0; private set
    /** Bytes of sound so far, without the header. */
    var bytes = 0L; private set

    fun add(pcm: ByteArray, from: Int) {
        if (from <= 0) return
        if (rate == 0) rate = from
        val sound = Pcm.resample(pcm, from, rate).let { if (it.size % 2 == 0) it else it.copyOf(it.size - 1) }
        if (sound.isEmpty()) return
        RandomAccessFile(file, "rw").use { f ->
            f.seek(HEADER + bytes); f.write(sound); bytes += sound.size
            f.seek(0); f.write(header(rate, bytes))
        }
    }

    companion object {
        const val HEADER = 44L

        fun header(rate: Int, size: Long): ByteArray {
            val n = size.coerceAtMost(Int.MAX_VALUE - 36L).toInt()
            return AudioStore.wav(ByteArray(0), rate).also { h ->
                fun i32(at: Int, v: Int) { h[at] = v.toByte(); h[at + 1] = (v shr 8).toByte(); h[at + 2] = (v shr 16).toByte(); h[at + 3] = (v shr 24).toByte() }
                i32(4, 36 + n); i32(40, n)
            }
        }

        /** The rate in the header of [file], or 0 while it has none. */
        fun rate(file: File): Int = runCatching {
            if (file.length() < HEADER) return 0
            RandomAccessFile(file, "r").use { f -> f.seek(24); val b = ByteArray(4); f.readFully(b); (b[0].toInt() and 0xff) or ((b[1].toInt() and 0xff) shl 8) or ((b[2].toInt() and 0xff) shl 16) or ((b[3].toInt() and 0xff) shl 24) }
        }.getOrDefault(0)

        /** Bytes of sound in [file]. */
        fun sound(file: File): Long = (file.length() - HEADER).coerceAtLeast(0) and 1L.inv()

        fun ms(bytes: Long, rate: Int): Long = if (rate <= 0) 0 else bytes / 2 * 1000 / rate
    }
}

/** 16-bit little-endian mono sound. */
object Pcm {
    /** [pcm] at another rate, by straight lines between samples. Speech has little above 4 kHz, so this is enough for it. */
    fun resample(pcm: ByteArray, from: Int, to: Int): ByteArray {
        if (from == to || from <= 0 || to <= 0 || pcm.size < 4) return pcm
        val n = pcm.size / 2
        val m = (n.toLong() * to / from).toInt().coerceAtLeast(1)
        fun at(i: Int) = ((pcm[2 * i].toInt() and 0xff) or (pcm[2 * i + 1].toInt() shl 8)).toShort().toInt()
        val out = ByteArray(m * 2)
        for (j in 0 until m) {
            val x = j.toDouble() * from / to
            val i = x.toInt().coerceAtMost(n - 1)
            val f = x - i
            val v = (at(i) * (1 - f) + at(minOf(i + 1, n - 1)) * f).toInt().coerceIn(-32768, 32767)
            out[2 * j] = v.toByte(); out[2 * j + 1] = (v shr 8).toByte()
        }
        return out
    }
}
