package app.caboose.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Backups as byte arrays, for tests that make and change small ones. */
object BackupFiles {
    class Opened(val doc: BackupDoc, val media: Map<String, ByteArray>)

    fun pack(doc: BackupDoc, header: BackupHeader, media: List<BackupCodec.Media>, pass: String?, progress: (Int) -> Unit = {}): ByteArray =
        ByteArrayOutputStream().also { BackupCodec.pack(doc, header, media, pass, it, progress) }.toByteArray()

    fun <T> file(bytes: ByteArray, use: (File) -> T): T {
        val f = File.createTempFile("backup", ".cbk").apply { writeBytes(bytes) }
        try { return use(f) } finally { f.delete() }
    }

    fun header(bytes: ByteArray) = file(bytes) { BackupCodec.parseHeader(it) }
    fun isSealed(bytes: ByteArray) = file(bytes) { BackupCodec.isSealed(it) }
    fun open(bytes: ByteArray, pass: String?): Opened = file(bytes) { f ->
        val dir = File(f.path + ".media")
        try { BackupCodec.open(f, pass, dir).let { o -> Opened(o.doc, o.media.associateWith { File(dir, it).readBytes() }) } } finally { dir.deleteRecursively() }
    }

    private fun key(pass: String, salt: ByteArray) =
        SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pass.toCharArray(), salt, 210_000, 256)).encoded, "AES")

    /** Seals [zip] with the platform's own AES-GCM, the way backups were written before they were streamed. Without [header] it is the first format. */
    fun sealedByPlatform(zip: ByteArray, header: ByteArray?, pass: String): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val prefix = if (header == null) "CBK1".toByteArray() else "CBK2".toByteArray() + ByteBuffer.allocate(4).putInt(header.size).array() + header
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(pass, salt)); if (header != null) updateAAD(prefix) }
        return prefix + salt + c.iv + c.doFinal(zip)
    }

    /** The zip inside a locked file, opened with the platform's own AES-GCM, as an older app opens it. */
    fun openedByPlatform(bytes: ByteArray, pass: String): ByteArray {
        val p = 8 + ByteBuffer.wrap(bytes, 4, 4).int
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(pass, bytes.copyOfRange(p, p + 16)), GCMParameterSpec(128, bytes.copyOfRange(p + 16, p + 28))); updateAAD(bytes, 0, p)
        }
        return c.doFinal(bytes, p + 28, bytes.size - p - 28)
    }
}
