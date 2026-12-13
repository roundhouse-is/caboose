package app.caboose.data

import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.SecretKey
import javax.crypto.spec.IvParameterSpec

/**
 * AES-GCM over a stream, byte for byte what `AES/GCM/NoPadding` makes. Android's own cipher keeps the whole text in memory until
 * the end, and a backup with images does not fit there. Counter mode comes from the platform, and only the check value (GHASH) is
 * worked out here. IVs are 12 bytes.
 */
internal object GcmStream {
    const val TAG = 16

    private fun ctr(mode: Int, key: SecretKey, iv: ByteArray, count: Int): Cipher =
        Cipher.getInstance("AES/CTR/NoPadding").apply { init(mode, key, IvParameterSpec(ByteBuffer.allocate(16).put(iv).putInt(count).array())) }

    private fun ghash(key: SecretKey) = Ghash(ctr(Cipher.ENCRYPT_MODE, key, ByteArray(12), 0).doFinal(ByteArray(16)))

    private fun tag(hash: Ghash, key: SecretKey, iv: ByteArray): ByteArray {
        val mask = ctr(Cipher.ENCRYPT_MODE, key, iv, 1).doFinal(ByteArray(16))
        return hash.finish().also { t -> for (i in t.indices) t[i] = (t[i].toInt() xor mask[i].toInt()).toByte() }
    }

    /** Seals what is written and passes it to [out]. [finish] writes the tag; [out] stays open. */
    class Sealing(private val out: OutputStream, private val key: SecretKey, private val iv: ByteArray, aad: ByteArray) : OutputStream() {
        private val cipher = ctr(Cipher.ENCRYPT_MODE, key, iv, 2)
        private val hash = ghash(key).also { it.aad(aad) }
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray, off: Int, len: Int) { cipher.update(b, off, len)?.let(::put) }
        private fun put(ct: ByteArray) { hash.text(ct, 0, ct.size); out.write(ct) }
        fun finish() { cipher.doFinal()?.let(::put); out.write(tag(hash, key, iv)) }
    }

    /** Whether the [length] sealed bytes of [input] and the tag after them belong to [key] and [aad]. Nothing is opened before this says yes. */
    fun genuine(input: InputStream, length: Long, key: SecretKey, iv: ByteArray, aad: ByteArray): Boolean {
        val hash = ghash(key).also { it.aad(aad) }
        val buf = ByteArray(1 shl 16)
        var left = length
        while (left > 0) {
            val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (n < 0) return false
            hash.text(buf, 0, n); left -= n
        }
        val found = ByteArray(TAG)
        var at = 0
        while (at < TAG) { val n = input.read(found, at, TAG - at); if (n < 0) return false; at += n }
        return MessageDigest.isEqual(found, tag(hash, key, iv))
    }

    fun opening(input: InputStream, length: Long, key: SecretKey, iv: ByteArray): InputStream = CipherInputStream(First(input, length), ctr(Cipher.DECRYPT_MODE, key, iv, 2))

    /** The first [left] bytes, so that the tag at the end is not read as text. */
    private class First(private val input: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int { if (left <= 0) return -1; return input.read().also { if (it >= 0) left-- } }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            return input.read(b, off, minOf(len.toLong(), left).toInt()).also { if (it > 0) left -= it }
        }
        override fun close() = input.close()
    }
}

/** GHASH of NIST SP 800-38D with 4-bit tables. Data goes in as [aad] once, then [text] any number of times. */
internal class Ghash(h: ByteArray) {
    private val hi = LongArray(16)
    private val lo = LongArray(16)
    private var yh = 0L
    private var yl = 0L
    private val part = ByteArray(16)
    private var held = 0
    private var aadBytes = 0L
    private var textBytes = 0L

    init {
        val b = ByteBuffer.wrap(h)
        var vh = b.long; var vl = b.long
        hi[8] = vh; lo[8] = vl
        var i = 4
        while (i > 0) {
            val t = if (vl and 1L != 0L) 0xe1L shl 56 else 0L
            vl = (vh shl 63) or (vl ushr 1); vh = (vh ushr 1) xor t
            hi[i] = vh; lo[i] = vl
            i = i shr 1
        }
        i = 2
        while (i <= 8) { for (j in 1 until i) { hi[i + j] = hi[i] xor hi[j]; lo[i + j] = lo[i] xor lo[j] }; i *= 2 }
    }

    fun aad(b: ByteArray) { add(b, 0, b.size); aadBytes += b.size; pad() }
    fun text(b: ByteArray, off: Int, len: Int) { add(b, off, len); textBytes += len }
    fun finish(): ByteArray {
        pad()
        mix(aadBytes * 8, textBytes * 8)
        return ByteBuffer.allocate(16).putLong(yh).putLong(yl).array()
    }

    private fun pad() { if (held > 0) { part.fill(0, held); held = 0; block(part, 0) } }

    private fun add(b: ByteArray, off: Int, len: Int) {
        var at = off; val end = off + len
        if (held > 0) {
            val n = minOf(16 - held, len)
            b.copyInto(part, held, at, at + n); held += n; at += n
            if (held < 16) return
            held = 0; block(part, 0)
        }
        while (end - at >= 16) { block(b, at); at += 16 }
        if (at < end) { b.copyInto(part, 0, at, end); held = end - at }
    }

    private fun block(b: ByteArray, at: Int) = mix(long(b, at), long(b, at + 8))
    private fun long(b: ByteArray, at: Int): Long { var v = 0L; for (i in at until at + 8) v = (v shl 8) or (b[i].toLong() and 0xff); return v }

    private fun mix(h: Long, l: Long) {
        val xh = yh xor h; val xl = yl xor l
        var zh = 0L; var zl = 0L
        for (n in 0 until 32) {
            val nib = ((if (n < 16) xl ushr (4 * n) else xh ushr (4 * (n - 16))) and 15).toInt()
            if (n > 0) {
                val rem = (zl and 15).toInt()
                zl = (zh shl 60) or (zl ushr 4)
                zh = (zh ushr 4) xor (REDUCE[rem] shl 48)
            }
            zh = zh xor hi[nib]; zl = zl xor lo[nib]
        }
        yh = zh; yl = zl
    }

    private companion object {
        val REDUCE = longArrayOf(0x0000, 0x1c20, 0x3840, 0x2460, 0x7080, 0x6ca0, 0x48c0, 0x54e0, 0xe100, 0xfd20, 0xd940, 0xc560, 0x9180, 0x8da0, 0xa9c0, 0xb5e0)
    }
}
