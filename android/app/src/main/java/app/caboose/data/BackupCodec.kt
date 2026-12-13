package app.caboose.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BackupDoc(
    val version: Int = 1,
    val createdAt: Long,
    val conversations: List<Conversation>,
    val messages: List<Message>,
    val memories: List<Memory>,
    val automations: List<Automation>,
    val servers: List<McpServer>,
    val chatModel: String, val imageModel: String, val sttModel: String, val ttsModel: String, val ttsVoice: String,
    val theme: String, val instructions: String,
    val toolOn: Map<String, Boolean>, val toolPerm: Map<String, String>,
    val files: List<StoredFile> = emptyList(),
    /** Skills travel with a backup; their usage log never does. [skillsIncluded] tells an older backup from one with no skills. */
    val skillsIncluded: Boolean = false,
    val skills: List<app.caboose.skills.SkillRow> = emptyList(),
    val skillVersions: List<app.caboose.skills.SkillVersionRow> = emptyList(),
    val skillFiles: List<app.caboose.skills.SkillFileRow> = emptyList(),
    /** Ids of chats set to "do not sync" with Mem, so a restore does not send one. */
    val memSkip: Set<String> = emptySet(),
    /** The kept runs of every schedule. Empty in a backup made before they were kept. */
    val runs: List<AutomationRun> = emptyList(),
    /** The tools each automation may use, by its id. One that is missing had no list. */
    val runTools: Map<Long, Set<String>> = emptyMap(),
    /** Absent in files from before there could be several. The single model names above are still written, for an app that old. */
    val modelServers: List<ServerCopy> = emptyList(),
    val jobs: Map<String, JobPick> = emptyMap(),
    /** The search service and the addresses, without keys. Null in a file from before there was a choice. */
    val searchBy: String? = null,
    val searchUrls: Map<String, String> = emptyMap(),
)

/**
 * What a backup file says about itself without being opened. For a locked backup it is readable before the passphrase
 * is typed (and is bound to the sealed data, so a changed header fails to open). It holds counts and sizes, no text.
 */
@Serializable
data class BackupHeader(
    val version: Int = 2,
    val createdAt: Long,
    val encrypted: Boolean,
    val chats: Int, val memories: Int, val automations: Int, val servers: Int = 0,
    val files: Int = 0,
    val mediaFiles: Int = 0, val mediaBytes: Long = 0,
    val mediaIncluded: Boolean = true,
    val device: String = "",
) {
    fun counts() = countsLine(chats, memories, automations)
}

fun countsLine(chats: Int, memories: Int, automations: Int) =
    "${plural(chats, "chat")}, ${plural(memories, "memory", "memories")}, ${plural(automations, "automation")}"

fun plural(n: Int, one: String, many: String = one + "s") = "$n " + if (n == 1) one else many

fun humanSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    bytes < 1024L * 1024 * 1024 -> String.format(java.util.Locale.ENGLISH, "%.1f MB", bytes / 1048576.0)
    else -> String.format(java.util.Locale.ENGLISH, "%.1f GB", bytes / 1073741824.0)
}

/** A 64-character key as an alternative to a passphrase. 256 bits from a secure random source, written as hex. */
object BackupKey {
    fun generate(random: java.util.Random = SecureRandom()): String {
        val b = ByteArray(32).also { random.nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }
    }
    /** Eight groups of eight, for reading and copying. */
    fun format(key: String) = key.chunked(8).joinToString(" ")
    fun isKey(s: String) = s.length == 64 && s.all { it in '0'..'9' || it in 'a'..'f' }

    /** A key typed back with spaces, dashes or capitals means the same key. Anything else is a passphrase and is left alone. */
    fun normalize(input: String): String {
        val t = input.filter { !it.isWhitespace() && it != '-' }.lowercase()
        return if (isKey(t)) t else input
    }

    /** Why the two fields cannot be saved yet, or null when they can. */
    fun saveProblem(p1: String, p2: String): String? = if (p1.isEmpty()) "Type a passphrase first." else passphraseProblem(p1)
        ?: if (p2.isEmpty()) "Type it again in the second field." else if (p1 != p2) "The two do not match." else null

    fun passphraseProblem(p: String): String? = if (p.length < 8) "Use at least 8 characters." else null
}

/** The file format, with no Android types: build and open a backup from values, so it can be tested. */
object BackupCodec {
    private val MAGIC1 = "CBK1".toByteArray()
    private val MAGIC2 = "CBK2".toByteArray()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private const val ITERATIONS = 210_000

    class Media(val name: String, val size: Long, val read: () -> ByteArray)
    class Opened(val doc: BackupDoc, val media: Map<String, ByteArray>)

    private fun derive(pass: String, salt: ByteArray): SecretKeySpec {
        val k = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(BackupKey.normalize(pass).toCharArray(), salt, ITERATIONS, 256))
        return SecretKeySpec(k.encoded, "AES")
    }

    fun isSealed(bytes: ByteArray) = bytes.size > 4 && (bytes.startsWith(MAGIC1) || bytes.startsWith(MAGIC2))
    private fun ByteArray.startsWith(p: ByteArray) = size >= p.size && copyOfRange(0, p.size).contentEquals(p)

    /** [progress] is called with 0..100. A blank [pass] writes an unlocked file; the caller decides whether that is allowed. */
    fun pack(doc: BackupDoc, header: BackupHeader, media: List<Media>, pass: String?, progress: (Int) -> Unit = {}): ByteArray {
        progress(5)
        val headerBytes = json.encodeToString(header).toByteArray()
        val zip = ByteArrayOutputStream()
        val total = media.sumOf { it.size }.coerceAtLeast(1)
        var done = 0L
        ZipOutputStream(zip).use { z ->
            if (pass.isNullOrEmpty()) { z.putNextEntry(ZipEntry("header.json")); z.write(headerBytes); z.closeEntry() }
            z.putNextEntry(ZipEntry("backup.json")); z.write(json.encodeToString(doc).toByteArray()); z.closeEntry()
            progress(10)
            media.forEach { m ->
                z.putNextEntry(ZipEntry("media/${m.name}")); z.write(m.read()); z.closeEntry()
                done += m.size; progress(10 + (done * 70 / total).toInt())
            }
        }
        val raw = zip.toByteArray()
        progress(85)
        if (pass.isNullOrEmpty()) { progress(100); return raw }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val prefix = MAGIC2 + ByteBuffer.allocate(4).putInt(headerBytes.size).array() + headerBytes
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, derive(pass, salt)); updateAAD(prefix) }
        val out = prefix + salt + c.iv + c.doFinal(raw)
        progress(100)
        return out
    }

    /** The header, without a passphrase. Null for a locked file made before headers existed. Throws for a file that is not a backup. */
    fun parseHeader(bytes: ByteArray): BackupHeader? {
        if (bytes.startsWith(MAGIC2)) {
            if (bytes.size < 8) throw IllegalArgumentException("This is not a Caboose backup.")
            val n = ByteBuffer.wrap(bytes, 4, 4).int
            if (n < 2 || n > 4096 || bytes.size < 8 + n) throw IllegalArgumentException("This is not a Caboose backup.")
            return runCatching { json.decodeFromString<BackupHeader>(String(bytes, 8, n)) }.getOrElse { throw IllegalArgumentException("This is not a Caboose backup.") }
        }
        if (bytes.startsWith(MAGIC1)) return null
        var found: BackupHeader? = null
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                var e = z.nextEntry
                while (e != null && found == null) {
                    if (e.name == "header.json") found = json.decodeFromString(String(z.readBytes()))
                    else if (e.name == "backup.json") {
                        val d = json.decodeFromString<BackupDoc>(String(z.readBytes()))
                        found = headerOf(d, 0, 0, true, false)
                    }
                    e = z.nextEntry
                }
            }
        } catch (e: Exception) { throw IllegalArgumentException("This is not a Caboose backup.") }
        return found ?: throw IllegalArgumentException("This is not a Caboose backup.")
    }

    fun headerOf(d: BackupDoc, mediaFiles: Int, mediaBytes: Long, mediaIncluded: Boolean, encrypted: Boolean, device: String = "") =
        BackupHeader(createdAt = d.createdAt, encrypted = encrypted, chats = d.conversations.size, memories = d.memories.size,
            automations = d.automations.size, servers = d.servers.size, files = d.files.size, mediaFiles = mediaFiles, mediaBytes = mediaBytes,
            mediaIncluded = mediaIncluded, device = device)

    private fun unseal(bytes: ByteArray, pass: String?): ByteArray {
        if (!isSealed(bytes)) return bytes
        if (pass.isNullOrEmpty()) throw IllegalArgumentException("This backup is locked. Enter its passphrase.")
        return try {
            if (bytes.startsWith(MAGIC2)) {
                val n = ByteBuffer.wrap(bytes, 4, 4).int
                val p = 8 + n
                val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(Cipher.DECRYPT_MODE, derive(pass, bytes.copyOfRange(p, p + 16)), GCMParameterSpec(128, bytes.copyOfRange(p + 16, p + 28)))
                    updateAAD(bytes, 0, p)
                }
                c.doFinal(bytes, p + 28, bytes.size - p - 28)
            } else {
                val salt = bytes.copyOfRange(4, 20); val iv = bytes.copyOfRange(20, 32)
                val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, derive(pass, salt), GCMParameterSpec(128, iv)) }
                c.doFinal(bytes, 32, bytes.size - 32)
            }
        } catch (e: Exception) { throw IllegalArgumentException("That passphrase does not open this backup.") }
    }

    fun open(bytes: ByteArray, pass: String?): Opened {
        val raw = unseal(bytes, pass)
        var doc: BackupDoc? = null
        val media = linkedMapOf<String, ByteArray>()
        try {
            ZipInputStream(ByteArrayInputStream(raw)).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    val data = z.readBytes()
                    if (e.name == "backup.json") doc = json.decodeFromString(String(data))
                    else if (e.name.startsWith("media/")) {
                        val n = e.name.removePrefix("media/")
                        if (n.isNotEmpty() && !n.contains("..") && !n.contains('/') && !n.contains('\\')) media[n] = data
                    }
                    e = z.nextEntry
                }
            }
        } catch (e: Exception) { throw IllegalArgumentException("This is not a Caboose backup.") }
        return Opened(doc ?: throw IllegalArgumentException("This is not a Caboose backup."), media)
    }
}
