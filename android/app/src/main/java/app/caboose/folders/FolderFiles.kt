package app.caboose.folders

import android.content.Context
import app.caboose.mail.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.io.File
import java.util.zip.ZipFile

/**
 * The tickets of a trip, kept with its folder so that they open without a connection: PDF files, pictures and passes. What a file is, its
 * first bytes say and not its name. A file whose row is gone is deleted by [tidy], whatever way the row went.
 */
object FolderFiles {
    private const val DIR = "folders"
    private const val PER_MAIL = 10
    private const val MAX = MailFiles.MAX_MB * 1024 * 1024
    private val one = Mutex()

    fun dir(ctx: Context) = File(ctx.filesDir, DIR)
    private val ends = mapOf(FolderFile.PDF to "pdf", FolderFile.PASS to "pkpass", "image/png" to "png", "image/jpeg" to "jpg", "image/webp" to "webp")
    fun file(ctx: Context, f: FolderFile) = File(dir(ctx), "${f.id}.${ends[f.mime]}")

    /** True for what may be a ticket by its name. A picture that stands in the mail itself is a part of its looks. */
    fun wanted(f: MailFile): Boolean {
        val end = f.name.substringAfterLast('.', "").lowercase()
        return f.bytes in 1..MAX && (end == "pdf" || f.mime.equals(FolderFile.PDF, true) || end == "pkpass" || f.mime.equals(FolderFile.PASS, true) || !f.inline && (f.mime.startsWith("image/", true) || end in setOf("png", "jpg", "jpeg", "webp")))
    }

    /** What [f] is, or null for what is not kept. */
    fun kind(f: File): String? {
        val head = ByteArray(1024); val n = f.inputStream().use { it.read(head) }; if (n < 12) return null
        val s = String(head, 0, n, Charsets.ISO_8859_1)
        return when {
            "%PDF-" in s -> FolderFile.PDF
            s.startsWith("\u0089PNG\r\n") -> "image/png"
            s.startsWith("\u00ff\u00d8\u00ff") -> "image/jpeg"
            s.startsWith("RIFF") && s.startsWith("WEBP", 8) -> "image/webp"
            s.startsWith("PK") && runCatching { ZipFile(f).use { it.getEntry(Pass.NAME) != null } }.getOrDefault(false) -> FolderFile.PASS
            else -> null
        }
    }

    /** The mails of a trip whose files were not fetched yet. */
    fun missing(mails: List<FolderMail>) = mails.filter { it.place == FolderMail.IN && it.filesAt == 0L && !it.own }

    /** Fetches what the mails of the trip [id] came with and is not on the phone yet. What fails now is tried at the next visit. */
    suspend fun keep(ctx: Context, id: Long, begins: () -> Unit = {}) {
        tidy(ctx)
        val dao = FolderDesk.dao(ctx); if (dao.one(id)?.state != Folder.KEPT) return
        val mails = dao.mailsOnce(id); if (FolderState(mails, dao.entriesOnce(id)).trip == null) return
        val boxes = MailHub.linkedAll(ctx).filter { it.trouble == null }.associateBy { it.id }.toMutableMap()
        val todo = missing(mails).ifEmpty { return }; begins()
        for (m in todo) try {
            val box = boxes[m.account]?.open() ?: continue
            val there = withContext(Dispatchers.IO) { box.get(m.box, m.uid) }
            if (there?.header?.messageId == m.messageId) {
                // What a broken attempt left is fetched again, since two travellers can have tickets of the same name.
                dao.dropFiles(dao.allFiles().filter { it.mailId == m.id }.map { it.id })
                for (f in there.files.filter(::wanted).take(PER_MAIL)) fetch(ctx, dao, box, m, f)
            }
            // Also for a mail that is no longer in the mailbox, which has nothing to give any more.
            dao.setFiles(m.id, System.currentTimeMillis())
        } catch (e: CancellationException) { throw e } catch (e: MailException) { boxes -= m.account } catch (e: MailToolException) { boxes -= m.account } catch (e: java.io.IOException) { boxes -= m.account }
        tidy(ctx)
    }

    private suspend fun fetch(ctx: Context, dao: FolderDao, box: MailBackend, m: FolderMail, f: MailFile) = withContext(Dispatchers.IO) {
        val sent = File.createTempFile("sent", null, ctx.cacheDir); val plain = File.createTempFile("plain", null, ctx.cacheDir)
        try {
            val job = coroutineContext
            box.file(m.box, m.uid, sent, { job.ensureActive() }) { f }
            MailFiles.decode(sent, plain, f.encoding)
            val mime = kind(plain) ?: return@withContext
            one.withLock {
                // Taken out or deleted meanwhile.
                if (dao.mailsOnce(m.folderId).none { it.id == m.id && it.place == FolderMail.IN }) return@withLock
                val row = FolderFile(folderId = m.folderId, mailId = m.id, name = MailText.header(f.name).take(120), mime = mime, size = plain.length())
                val to = file(ctx, row.copy(id = dao.insertFile(row))); dir(ctx).mkdirs()
                plain.copyTo(to, overwrite = true)
            }
        } finally { sent.delete(); plain.delete() }
    }

    /** Deletes the files of mails that were taken out, and every file that no folder holds. */
    suspend fun tidy(ctx: Context) = withContext(Dispatchers.IO) { one.withLock {
        val dao = FolderDesk.dao(ctx); val rows = dao.allFiles(); val here = dao.allMails().filter { it.place == FolderMail.IN }.map { it.id }.toSet()
        val (stay, go) = rows.partition { it.mailId in here && file(ctx, it).isFile }
        if (go.isNotEmpty()) { dao.dropFiles(go.map { it.id }); go.map { it.mailId }.distinct().forEach { dao.setFiles(it, 0) } }
        val names = stay.map { file(ctx, it).name }.toSet()
        dir(ctx).listFiles()?.filter { it.name !in names }?.forEach { it.delete() }
    } }
}
