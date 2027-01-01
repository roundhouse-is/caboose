package app.caboose.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.SecretKeyFactory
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
    /** The person's language, empty for the phone's. */
    val language: String = "",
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
    val reminders: List<app.caboose.remind.PlainReminder> = emptyList(),
    /** The tools each automation may use, by its id. One that is missing had no list. */
    val runTools: Map<Long, Set<String>> = emptyMap(),
    /** False in a file from when those lists did not hold for helpers, see [app.caboose.surfaces.RunTools.before]. */
    val runToolsForHelpers: Boolean = false,
    /** Absent in files from before there could be several. The single model names above are still written, for an app that old. */
    val modelServers: List<ServerCopy> = emptyList(),
    val jobs: Map<String, JobPick> = emptyMap(),
    /** The search service and the addresses, without keys. Null in a file from before there was a choice. */
    val searchBy: String? = null,
    val searchUrls: Map<String, String> = emptyMap(),
    /** Free services the person chose not to use. */
    val searchOff: Set<String> = emptySet(),
    /** Null in a file from before there was a choice. */
    val ttsSpeed: Float? = null,
    /** Null in a file from before the phone could speak. */
    val phoneSpeaks: Boolean? = null,
    /** Documents of the chats with their last versions. Empty in a file from before there were any. */
    val documents: List<Document> = emptyList(),
    val documentVersions: List<DocVersion> = emptyList(),
    /** Payees and paid bills. Only in a locked backup. Null in one that is not locked and in a file from before there were any. */
    val bills: List<app.caboose.bills.BillRow>? = null,
    /** Folders with the words of their mails, under the same rule as [bills]. */
    val folders: app.caboose.folders.FolderCopy? = null,
    /** Shopping pages, watches, prices and deals, under the same rule as [bills]. */
    val shop: app.caboose.shop.ShopCopy? = null,
    /** The parcels to pick up with their codes, under the same rule as [bills]. */
    val parcels: app.caboose.parcel.ParcelCopy? = null,
    /** Quiet suggestions switch and offer ledger, so a restored phone does not re-offer kinds. */
    val suggestionsOn: Boolean? = null,
    /** About me was turned off. Null in a file from before there was a choice. */
    val aboutOff: Boolean? = null,
    /** False when About me counts nothing, and what was counted and deleted there. Null in a file from before it counted. */
    val aboutCount: Boolean? = null, val aboutGone: Map<String, Long>? = null,
    val suggestionLedger: app.caboose.suggestions.SuggestionLedger? = null,
    /** Places said not for the person, under the same rule as [bills]. */
    val notSuggested: List<app.caboose.notforme.NotSuggested>? = null,
    /** The folders that chats were begun about, also in a backup that is not locked, which does not say which of them are about health. It holds no words. Null in a file from before. */
    val chatFolders: List<app.caboose.folders.ChatFolder>? = null,
    /** What the person made private, also in a backup that is not locked: its chats have the files. Null in a file from before there was such a word. */
    val privatePapers: List<app.caboose.folders.PrivatePaper>? = null,
    /** The private notes about people with the chats begun from them, under the same rule as [bills]. They are in no other part of any file, so an app from before them shows none. */
    val privateNotes: app.caboose.folders.PrivateCopy? = null,
    /** Standing watches, sources (without baseline snapshots/raw HTML), and short event quotes, under the same rule as [bills]. */
    val watches: app.caboose.watch.WatchCopy? = null,
)

/** The chats to restore. A question keeps its folder only when the file holds that folder; otherwise it is a chat of Chats. */
fun BackupDoc.homed(): List<Conversation> {
    val held = folders?.folders.orEmpty().map { it.id }.toSet()
    return conversations.map { if (it.folder == 0L || it.folder in held) it else it.copy(folder = 0L) }
}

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
    val documents: Int = 0,
) {
    fun counts() = countsLine(chats, memories, automations, documents)
}

/** Documents are named only where there are some. */
fun countsLine(chats: Int, memories: Int, automations: Int, documents: Int = 0) =
    "${plural(chats, "chat")}, ${if (documents > 0) plural(documents, "document") + ", " else ""}${plural(memories, "thing about you", "things about you")}, ${plural(automations, "scheduled run")}"

fun plural(n: Int, one: String, many: String = one + "s") = "$n " + if (n == 1) one else many

/** Why a backup was not made or not opened, in words for the person who wants it. [passing]: worth another try without the person. */
class BackupFault(message: String, val passing: Boolean = false) : IllegalArgumentException(message), app.caboose.net.Told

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

/** The file format, with no Android types: build and open a backup from values, so it can be tested. Files are read and written as streams, because one with images can be larger than the memory an app gets. */
object BackupCodec {
    private val MAGIC1 = "CBK1".toByteArray()
    private val MAGIC2 = "CBK2".toByteArray()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    const val WRONG_PASS = "That passphrase does not open this backup, or the file is damaged."
    private const val ITERATIONS = 210_000
    private const val SALT = 16
    private const val IV = 12

    class Media(val name: String, val size: Long, val open: () -> InputStream)
    /** [media]: the names of the files that were put into the folder given to [open]. */
    class Opened(val doc: BackupDoc, val media: List<String>)

    private fun notOurs() = IllegalArgumentException("This is not a Caboose backup.")

    private fun derive(pass: String, salt: ByteArray): SecretKeySpec {
        val k = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(BackupKey.normalize(pass).toCharArray(), salt, ITERATIONS, 256))
        return SecretKeySpec(k.encoded, "AES")
    }

    private fun magic(file: File): ByteArray = file.inputStream().use { i -> ByteArray(4).also { i.fill(it) } }
    fun isSealed(file: File) = file.length() > 4 && magic(file).let { it.contentEquals(MAGIC1) || it.contentEquals(MAGIC2) }

    private fun InputStream.fill(b: ByteArray): Boolean {
        var at = 0
        while (at < b.size) { val n = read(b, at, b.size - at); if (n < 0) return false; at += n }
        return true
    }

    /** Writes to [out] and leaves it open. [progress] is called with 0..100. A blank [pass] writes an unlocked file; the caller decides whether that is allowed. */
    fun pack(doc: BackupDoc, header: BackupHeader, media: List<Media>, pass: String?, out: OutputStream, progress: (Int) -> Unit = {}) {
        progress(5)
        val headerBytes = json.encodeToString(header).toByteArray()
        val sealing = if (pass.isNullOrEmpty()) null else {
            val fresh = SecureRandom()
            val salt = ByteArray(SALT).also { fresh.nextBytes(it) }
            val iv = ByteArray(IV).also { fresh.nextBytes(it) }
            val prefix = MAGIC2 + ByteBuffer.allocate(4).putInt(headerBytes.size).array() + headerBytes
            out.write(prefix); out.write(salt); out.write(iv)
            GcmStream.Sealing(out, derive(pass, salt), iv, prefix)
        }
        val total = media.sumOf { it.size }.coerceAtLeast(1)
        var done = 0L
        val z = ZipOutputStream(BufferedOutputStream(sealing ?: out, 1 shl 16))
        if (sealing == null) { z.putNextEntry(ZipEntry("header.json")); z.write(headerBytes); z.closeEntry() }
        z.putNextEntry(ZipEntry("backup.json")); z.write(json.encodeToString(doc).toByteArray()); z.closeEntry()
        progress(10)
        media.forEach { m ->
            z.putNextEntry(ZipEntry("media/${m.name}")); m.open().use { it.copyTo(z) }; z.closeEntry()
            done += m.size; progress(10 + (done * 85 / total).toInt())
        }
        z.finish(); z.flush()
        sealing?.finish()
        progress(100)
    }

    /** The header, without a passphrase. Null for a locked file made before headers existed. Throws for a file that is not a backup. */
    fun parseHeader(file: File): BackupHeader? = file.inputStream().buffered().use { input ->
        val start = magic(file)
        if (start.contentEquals(MAGIC2)) return prefix(input).let { p -> runCatching { json.decodeFromString<BackupHeader>(String(p, 8, p.size - 8)) }.getOrElse { throw notOurs() } }
        if (start.contentEquals(MAGIC1)) return null
        var found: BackupHeader? = null
        try {
            ZipInputStream(input).use { z ->
                var e = z.nextEntry
                while (e != null && found == null) {
                    if (e.name == "header.json") found = json.decodeFromString(String(z.readBytes()))
                    else if (e.name == "backup.json") found = headerOf(json.decodeFromString<BackupDoc>(String(z.readBytes())), 0, 0, true, false)
                    e = z.nextEntry
                }
            }
        } catch (e: Exception) { throw notOurs() }
        found ?: throw notOurs()
    }

    fun headerOf(d: BackupDoc, mediaFiles: Int, mediaBytes: Long, mediaIncluded: Boolean, encrypted: Boolean, device: String = "") =
        BackupHeader(createdAt = d.createdAt, encrypted = encrypted, chats = d.conversations.size, memories = d.memories.size,
            automations = d.automations.size, servers = d.servers.size, files = d.files.size, mediaFiles = mediaFiles, mediaBytes = mediaBytes,
            mediaIncluded = mediaIncluded, device = device, documents = d.documents.size)

    /** What stands before the salt: the mark, and in a newer file the length of the header and the header. The whole of it is bound to the sealed part. */
    private fun prefix(input: InputStream): ByteArray {
        val mark = ByteArray(4)
        if (!input.fill(mark)) throw notOurs()
        if (!mark.contentEquals(MAGIC2)) return mark
        val size = ByteArray(4)
        if (!input.fill(size)) throw notOurs()
        val n = ByteBuffer.wrap(size).int
        if (n < 2 || n > 4096) throw notOurs()
        val text = ByteArray(n)
        if (!input.fill(text)) throw notOurs()
        return mark + size + text
    }

    /**
     * Checks the passphrase over the whole file before anything in it is read. Media goes into [mediaTo], which is emptied first, and the
     * file was read to its end when this returns, so the caller can replace what is on the phone afterwards.
     */
    fun open(file: File, pass: String?, mediaTo: File): Opened {
        val input: InputStream = if (!isSealed(file)) file.inputStream().buffered() else {
            if (pass.isNullOrEmpty()) throw BackupFault("This backup is locked. Enter its passphrase.")
            unlocked(file, pass) ?: throw BackupFault(WRONG_PASS)
        }
        mediaTo.deleteRecursively(); mediaTo.mkdirs()
        var doc: BackupDoc? = null
        val media = mutableListOf<String>()
        input.use {
            try {
                val z = ZipInputStream(input)
                var e = z.nextEntry
                while (e != null) {
                    if (e.name == "backup.json") doc = json.decodeFromString(String(z.readBytes()))
                    else if (e.name.startsWith("media/")) {
                        val n = e.name.removePrefix("media/")
                        if (n.isNotEmpty() && !n.contains("..") && !n.contains('/') && !n.contains('\\')) { File(mediaTo, n).outputStream().use { f -> z.copyTo(f) }; media += n }
                    }
                    e = z.nextEntry
                }
            } catch (e: Exception) {
                if (noSpace(e)) throw BackupFault("This phone has too little free space to open the backup.")
                throw notOurs()
            }
        }
        return Opened(doc ?: throw notOurs(), media)
    }

    /** The text of a locked file, or null when [pass] is not the one it was locked with or the file was changed. */
    private fun unlocked(file: File, pass: String): InputStream? {
        fun at(read: (InputStream, ByteArray, ByteArray, ByteArray, Long) -> InputStream?): InputStream? {
            val input = file.inputStream().buffered(1 shl 16)
            val prefix = prefix(input)
            val salt = ByteArray(SALT); val iv = ByteArray(IV)
            val length = file.length() - prefix.size - SALT - IV - GcmStream.TAG
            if (length < 0 || !input.fill(salt) || !input.fill(iv)) { input.close(); return null }
            return read(input, prefix, salt, iv, length)
        }
        var key: SecretKeySpec? = null
        // The first files bound nothing to the sealed part.
        val ok = at { i, p, salt, iv, n -> key = derive(pass, salt); i.takeIf { GcmStream.genuine(it, n, key!!, iv, if (p.size == 4) ByteArray(0) else p) }.also { i.close() } } != null
        return if (ok) at { i, _, _, iv, n -> GcmStream.opening(i, n, key!!, iv) } else null
    }
}

/** True when the phone ran out of storage. Java has no exception of its own for it. */
fun noSpace(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(5).any { it.message?.contains("ENOSPC") == true || it.message?.contains("No space left") == true }
