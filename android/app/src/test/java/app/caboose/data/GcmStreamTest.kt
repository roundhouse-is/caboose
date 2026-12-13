package app.caboose.data

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Checked against the platform's AES-GCM, which wrote the backups made before. */
class GcmStreamTest {
    private val r = Random(7)
    private fun bytes(n: Int) = ByteArray(n).also { r.nextBytes(it) }
    private fun platform(key: SecretKeySpec, iv: ByteArray, aad: ByteArray, text: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)); updateAAD(aad); doFinal(text) }

    @Test fun sealsLikeThePlatformWhateverTheSizesOfTheWrites() {
        listOf(0, 1, 15, 16, 17, 31, 32, 1000, 70_001).forEach { n ->
            listOf(0, 1, 16, 300).forEach { a ->
                val key = SecretKeySpec(bytes(32), "AES"); val iv = bytes(12); val aad = bytes(a); val text = bytes(n)
                val out = ByteArrayOutputStream()
                val s = GcmStream.Sealing(out, key, iv, aad)
                var at = 0
                while (at < n) { val k = minOf(1 + r.nextInt(5000), n - at); s.write(text, at, k); at += k }
                s.finish()
                assertArrayEquals("$n bytes, $a bound", platform(key, iv, aad, text), out.toByteArray())
            }
        }
    }

    @Test fun opensWhatThePlatformSealed() {
        val key = SecretKeySpec(bytes(32), "AES"); val iv = bytes(12); val aad = bytes(40); val text = bytes(50_003)
        val ct = platform(key, iv, aad, text)
        assertTrue(GcmStream.genuine(ct.inputStream(), text.size.toLong(), key, iv, aad))
        assertArrayEquals(text, GcmStream.opening(ct.inputStream(), text.size.toLong(), key, iv).readBytes())
    }

    @Test fun refusesAnotherKeyAnotherHeaderAndAChangedByte() {
        val key = SecretKeySpec(bytes(32), "AES"); val iv = bytes(12); val aad = bytes(40); val text = bytes(5000)
        val ct = platform(key, iv, aad, text)
        fun ok(c: ByteArray = ct, k: SecretKeySpec = key, a: ByteArray = aad) = GcmStream.genuine(c.inputStream(), text.size.toLong(), k, iv, a)
        assertTrue(ok())
        assertFalse(ok(k = SecretKeySpec(bytes(32), "AES"))); assertFalse(ok(a = bytes(40))); assertFalse(ok(ct.copyOf(ct.size - 1)))
        listOf(0, 2500, ct.size - 1).forEach { i -> assertFalse(ok(ct.copyOf().also { it[i] = (it[i] + 1).toByte() })) }
    }
}
