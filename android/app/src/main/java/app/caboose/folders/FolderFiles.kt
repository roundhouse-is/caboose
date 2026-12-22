package app.caboose.folders

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import app.caboose.data.Prefs
import app.caboose.scan.PaperPages
import app.caboose.scan.PaperRead
import app.caboose.scan.Reader
import app.caboose.mail.*
import app.caboose.net.Told
import app.caboose.share.PicturePdf
import app.caboose.vision.Photo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.zip.ZipFile

/** Why a paper cannot be kept, in words for the person. */
class PaperFault(message: String) : IOException(message), Told

/**
 * The papers of a folder, kept on the phone so that they open without a connection: PDF files, pictures and passes. What a file is, its
 * first bytes say and not its name. A file whose row is gone is deleted by [tidy], whatever way the row went.
 */
object FolderFiles {
    private const val DIR = "media"
    private const val MB = 1024L * 1024
    private const val MAX = FolderPapers.MAX_MB * MB
    private const val ROOM = FolderPapers.ROOM_MB * MB
    /** Anything smaller is a logo and no paper. */
    private const val EDGE = 100
    private const val KEEP_EDGE = 2400
    private val one = Mutex()

    fun dir(ctx: Context) = File(ctx.filesDir, DIR)

    /** The names that belong to folder papers, so tidy leaves chat media in the same folder alone. */
    internal fun managedName(name: String): Boolean = Regex("^\\d+\\.(pdf|pkpass|png|jpg|jpeg|webp)$").matches(name)

    /** Moves papers of an older build from filesDir/folders into the media folder. */
    internal fun moveOld(from: File, to: File) {
        if (!from.isDirectory || from.canonicalPath == to.canonicalPath) return
        to.mkdirs()
        from.listFiles()?.filter { it.isFile }?.forEach { f ->
            val dest = File(to, f.name)
            if (dest.exists()) dest.delete()
            if (!f.renameTo(dest)) f.copyTo(dest, overwrite = true)
            if (dest.isFile) f.delete()
        }
        from.delete()
    }

    fun adoptOld(ctx: Context) = moveOld(File(ctx.filesDir, "folders"), dir(ctx))
    private val ends = mapOf(FolderFile.PDF to "pdf", FolderFile.PASS to "pkpass", "image/png" to "png", "image/jpeg" to "jpg", "image/webp" to "webp")
    fun end(f: FolderFile) = ends[f.mime].orEmpty()
    fun file(ctx: Context, f: FolderFile) = File(dir(ctx), "${f.id}.${end(f)}")

    /**
     * True for what may be a paper by its kind. A picture that stands in the mail itself, with a Content-ID and not as an attachment, is a
     * part of its looks such as a logo, unless it is as large as a photo.
     */
    fun paper(f: MailFile): Boolean {
        val end = f.name.substringAfterLast('.', "").lowercase()
        return f.bytes > 0 && (end == "pdf" || f.mime.equals(FolderFile.PDF, true) || end == "pkpass" || f.mime.equals(FolderFile.PASS, true) || (!f.inline || f.bytes >= FolderPapers.PHOTO) && (f.mime.startsWith("image/", true) || end in setOf("png", "jpg", "jpeg", "webp")))
    }
    fun wanted(f: MailFile): Boolean = f.bytes <= MAX && paper(f)

    /** What [f] is, or null for what is not kept. */
    fun kind(f: File): String? {
        val head = ByteArray(1024); val n = f.inputStream().use { it.read(head) }; if (n < 12) return null
        val s = String(head, 0, n, Charsets.ISO_8859_1)
        return when {
            "%PDF-" in s -> FolderFile.PDF
            s.startsWith("\u0089PNG\r\n") -> "image/png"
            s.startsWith("ÿØÿ") -> "image/jpeg"
            s.startsWith("RIFF") && s.startsWith("WEBP", 8) -> "image/webp"
            s.startsWith("PK") && runCatching { ZipFile(f).use { it.getEntry(Pass.NAME) != null } }.getOrDefault(false) -> FolderFile.PASS
            else -> null
        }
    }
    private fun logo(f: File, mime: String) = mime.startsWith("image/") && BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }.let { maxOf(it.outWidth, it.outHeight) < EDGE }

    /** The mails whose files were not fetched yet. */
    fun missing(mails: List<FolderMail>) = mails.filter { it.place == FolderMail.IN && it.filesAt == 0L && !it.isPaper }

    /**
     * Fetches what the mails of the folder [id] came with and is not on the phone yet, and reads the words of each paper. What fails now is
     * tried at the next visit. [begins] hears when there is something to do, with the words for it. True when there are new words to read.
     */
    suspend fun keep(ctx: Context, id: Long, begins: (String) -> Unit = {}): Boolean {
        tidy(ctx)
        val dao = FolderDesk.dao(ctx); if (dao.one(id)?.state != Folder.KEPT) return false
        val mails = dao.mailsOnce(id); val rows = mails.filter { it.isPaper }.map { it.file }.toSet()
        // Tickets that an earlier version kept.
        dao.allFiles().filter { it.folderId == id && it.id !in rows }.forEach { f -> mails.firstOrNull { it.id == f.mailId }?.let { m -> dao.insertMail(FolderPapers.of(m, f.name, f.id, "", 0)) } }
        val todo = missing(mails)
        if (todo.isNotEmpty()) {
            val boxes = MailHub.linkedAll(ctx).filter { it.trouble == null }.associateBy { it.id }.toMutableMap(); begins("Keeping the papers on this phone")
            for (m in todo) try {
                // What was sent from the page has no place in the mailbox yet.
                if (m.uid == 0L) { dao.setFiles(m.id, System.currentTimeMillis()); continue }
                val box = boxes[m.account]?.open() ?: continue
                val there = withContext(Dispatchers.IO) { box.get(m.box, m.uid) }
                if (there?.header?.messageId == m.messageId) fetch(ctx, dao, box, m, there.files.filter(::paper))
                // Also for a mail that is no longer in the mailbox, which has nothing to give any more.
                dao.setFiles(m.id, System.currentTimeMillis())
            } catch (e: CancellationException) { throw e } catch (e: MailException) { boxes -= m.account } catch (e: MailToolException) { boxes -= m.account } catch (e: IOException) { boxes -= m.account }
            tidy(ctx)
        }
        return words(ctx, dao, id, begins)
    }

    /** The papers [files] of the mail [m]. One that was there before, as after a restore, gets its row back and is not read again. */
    private suspend fun fetch(ctx: Context, dao: FolderDao, box: MailBackend, m: FolderMail, files: List<MailFile>) {
        val old = dao.mailsOnce(m.folderId).filter { it.part == m.id }.toMutableList(); val here = dao.allFiles().associateBy { it.id }
        files.forEachIndexed { i, f ->
            coroutineContext.ensureActive()
            val name = MailText.header(f.name).take(120); val row = old.firstOrNull { it.subject == name }?.also { old -= it }
            if (row != null && (row.place != FolderMail.IN || row.why.isNotEmpty() || row.file in here)) return@forEachIndexed
            val used = dao.allFiles().filter { it.folderId == m.folderId }.sumOf { it.size }
            val why = if (f.bytes > MAX) FolderPapers.BIG else if (i >= FolderPapers.PER_MAIL) FolderPapers.MANY else if (used + f.bytes > ROOM) FolderPapers.FULL else ""
            if (why.isNotEmpty()) { if (row == null) dao.insertMail(FolderPapers.of(m, name, 0, why, System.currentTimeMillis())); return@forEachIndexed }
            withContext(Dispatchers.IO) {
                val sent = File.createTempFile("sent", null, ctx.cacheDir); val plain = File.createTempFile("plain", null, ctx.cacheDir)
                try {
                    val job = coroutineContext
                    box.file(m.box, m.uid, sent, { job.ensureActive() }) { f }
                    MailFiles.decode(sent, plain, f.encoding)
                    val mime = kind(plain)?.takeUnless { logo(plain, it) } ?: return@withContext
                    one.withLock {
                        // Taken out or deleted meanwhile.
                        if (dao.mailsOnce(m.folderId).none { it.id == m.id && it.place == FolderMail.IN }) return@withLock
                        // A reply that carries the same file again points to the one there is, which is not read twice.
                        val same = dao.allFiles().firstOrNull { it.folderId == m.folderId && it.size == plain.length() && file(ctx, it).let { x -> x.isFile && x.readBytes().contentEquals(plain.readBytes()) } }
                        if (same != null) { if (row == null) dao.insertMail(FolderPapers.twin(m, name, same.id, System.currentTimeMillis())) else dao.setPaper(row.id, same.id); return@withLock }
                        val file = put(ctx, dao, FolderFile(folderId = m.folderId, mailId = m.id, name = name, mime = mime, size = plain.length()), plain)
                        if (row == null) dao.insertMail(FolderPapers.of(m, name, file, "", 0)) else dao.setPaper(row.id, file)
                    }
                } finally { sent.delete(); plain.delete() }
            }
        }
    }

    private suspend fun put(ctx: Context, dao: FolderDao, row: FolderFile, from: File): Long {
        val id = dao.insertFile(row); dir(ctx).mkdirs()
        try { from.copyTo(file(ctx, row.copy(id = id)), overwrite = true) } catch (e: IOException) { dao.dropFiles(listOf(id)); throw e }
        return id
    }

    /** Reads the words of the papers, with the best reader there is: the server's models, else this phone. A pass holds only codes and names that its mail has too. */
    private suspend fun words(ctx: Context, dao: FolderDao, id: Long, begins: (String) -> Unit): Boolean {
        val files = dao.allFiles().associateBy { it.id }; var any = false
        val kind = dao.one(id)?.kind
        val isHealth = kind == Folder.HEALTH
        val isTrip = kind == Folder.TRIP
        for (p in dao.mailsOnce(id).filter { it.isPaper && it.place == FolderMail.IN && it.filesAt == 0L }) {
            val f = files[p.file] ?: continue; begins("Reading the papers on this phone")
            // Counted as read before it is read: a paper that takes the app down with it is not read again, and stays without words.
            dao.setFiles(p.id, System.currentTimeMillis())
            val wasCovered = java.util.concurrent.atomic.AtomicBoolean(false)
            val cover: ((ByteArray) -> Pair<ByteArray, Boolean>)? = if (isHealth) HealthCover::coverJpeg else null
            val onCovered: (() -> Unit)? = if (isHealth) ({ wasCovered.set(true) }) else null
            val said = if (f.mime == FolderFile.PASS) PaperRead.Words(Pass.of(file(ctx, f))?.text().orEmpty(), "") else withContext(Dispatchers.IO) { try { PaperRead.read(ctx, file(ctx, f), f.mime == FolderFile.PDF, Prefs.get(ctx).value, cover = cover, onCovered = onCovered) } catch (e: CancellationException) { throw e } catch (_: Throwable) { PaperRead.Words("", "") } }
            dao.setWords(p.id, said.text, System.currentTimeMillis(), said.by); any = any || said.text.isNotEmpty()
            if (isTrip) withContext(Dispatchers.IO) { try { TravelCodeStore.scan(ctx, f) } catch (e: CancellationException) { throw e } catch (_: Exception) {} }
            if (wasCovered.get()) markCovered(dao, id, p.id)
        }
        return any
    }

    /** Reads the words of one paper row [paperId] (applying health code covering for health folders). */
    internal suspend fun readOne(ctx: Context, dao: FolderDao, folderId: Long, paperId: Long): Boolean {
        val kind = dao.one(folderId)?.kind
        val isHealth = kind == Folder.HEALTH
        val isTrip = kind == Folder.TRIP
        val p = dao.mailsOnce(folderId).firstOrNull { it.id == paperId } ?: return false
        if (!p.isPaper || p.place != FolderMail.IN || p.file == 0L) return false
        val f = dao.allFiles().firstOrNull { it.id == p.file } ?: return false
        val wasCovered = java.util.concurrent.atomic.AtomicBoolean(false)
        val cover: ((ByteArray) -> Pair<ByteArray, Boolean>)? = if (isHealth) HealthCover::coverJpeg else null
        val onCovered: (() -> Unit)? = if (isHealth) ({ wasCovered.set(true) }) else null
        val said = if (f.mime == FolderFile.PASS) PaperRead.Words(Pass.of(file(ctx, f))?.text().orEmpty(), "") else withContext(Dispatchers.IO) { try { PaperRead.read(ctx, file(ctx, f), f.mime == FolderFile.PDF, Prefs.get(ctx).value, cover = cover, onCovered = onCovered) } catch (e: CancellationException) { throw e } catch (_: Exception) { PaperRead.Words("", "") } }
        dao.setWords(p.id, said.text, System.currentTimeMillis(), said.by)
        if (isTrip) withContext(Dispatchers.IO) { try { TravelCodeStore.scan(ctx, f) } catch (e: CancellationException) { throw e } catch (_: Exception) {} }
        if (wasCovered.get()) markCovered(dao, folderId, p.id)
        return said.text.isNotEmpty()
    }

    /** Records [paperId] in [FolderTold.covered] for folder [folderId] so the UI notes that codes were covered. */
    internal suspend fun markCovered(dao: FolderDao, folderId: Long, paperId: Long) {
        val folder = dao.one(folderId) ?: return
        val t = FolderTold.of(folder)
        if (paperId !in t.covered) dao.setTold(folderId, FolderTold.write(t.copy(covered = t.covered + paperId)))
    }

    /**
     * Reads the file of [paper] again with the best reader of now, and keeps the new words when the read worked. The entries made from the paper
     * are held against the new words, and one whose sentence is no longer in them is marked for the person to look at. Gives what the person
     * is told, or null when all is well.
     */
    suspend fun again(ctx: Context, paper: FolderMail): String? {
        val dao = FolderDesk.dao(ctx); val f = dao.allFiles().firstOrNull { it.id == paper.file }?.takeIf { file(ctx, it).isFile } ?: return "The file is not on this phone, so it cannot be read again."
        val isHealth = dao.one(paper.folderId)?.kind == Folder.HEALTH
        val wasCovered = java.util.concurrent.atomic.AtomicBoolean(false)
        val cover: ((ByteArray) -> Pair<ByteArray, Boolean>)? = if (isHealth) HealthCover::coverJpeg else null
        val onCovered: (() -> Unit)? = if (isHealth) ({ wasCovered.set(true) }) else null
        val said = if (f.mime == FolderFile.PASS) PaperRead.Words(Pass.of(file(ctx, f))?.text().orEmpty(), "") else withContext(Dispatchers.IO) { try { PaperRead.read(ctx, file(ctx, f), f.mime == FolderFile.PDF, Prefs.get(ctx).value, cover = cover, onCovered = onCovered) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
        if (wasCovered.get()) markCovered(dao, paper.folderId, paper.id)
        if (said == null || said.by == Reader.POOR || said.text.isBlank()) return "It could not be read again, so the words stay as they were."
        dao.setWords(paper.id, said.text, System.currentTimeMillis(), said.by)
        val changed = PaperRead.recheck(dao.entriesOnce(paper.folderId), paper.id, said.text)
        if (changed.isNotEmpty()) dao.updateEntries(changed)
        return if (changed.isEmpty()) null else "${changed.size} of its entries are not in the new words. Look at them in the folder."
    }

    // ---- what the person puts in ----

    /** A paper for the folder [id]: one file under its [name], or photos of its pages, which become one document. Gives why it could not be kept. */
    suspend fun add(ctx: Context, id: Long, how: String, from: List<Uri>, name: String = "", /** The paper that was read poorly and that this picture takes the place of. */ replace: Long = 0, rest: Boolean = true): Swap? = withContext(Dispatchers.IO) {
        val dao = FolderDesk.dao(ctx); var swap: Swap? = null; val temp = ArrayList<File>(); fun temp() = File.createTempFile("paper", null, ctx.cacheDir).also { temp += it }
        try {
            val came = from.map { u -> temp().also { f ->
                (runCatching { ctx.contentResolver.openInputStream(u) }.getOrNull() ?: throw PaperFault("This file could not be opened.")).use { i -> f.outputStream().use { o ->
                    val b = ByteArray(64 * 1024); var n = 0L
                    while (true) { val r = i.read(b); if (r < 0) break; n += r; if (n > MAX) throw PaperFault("This file is larger than ${FolderPapers.MAX_MB} MB, so it cannot be kept here."); o.write(b, 0, r) }
                } }
            } }
            val kinds = came.map { kind(it) }
            val (file, mime) = if (came.size == 1 && (kinds[0] == FolderFile.PDF || kinds[0] == FolderFile.PASS || kinds[0] == "image/png")) came[0] to kinds[0]!! else {
                // A photo loses what its file says about the place and the device. A page that lies on its side is kept upright.
                val l = came.map { f -> temp().also { to -> val b = runCatching { Photo.decode(ctx, Uri.fromFile(f), KEEP_EDGE) }.getOrNull()?.let { PaperPages.upright(ctx, it) } ?: throw PaperFault("Only PDF files, pictures and passes can be kept here."); to.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }; b.recycle() } }
                if (how != FolderMail.CAMERA && l.size == 1) l[0] to "image/jpeg" else temp().also { f -> f.outputStream().use { PicturePdf.write(l, it) } } to FolderFile.PDF
            }
            one.withLock {
                if (dao.one(id)?.state != Folder.KEPT) throw PaperFault("This folder is not open any more.")
                val rows = dao.allFiles().filter { it.folderId == id }; val all = dao.mailsOnce(id); val inside = all.filter { it.isPaper && it.place == FolderMail.IN }.map { it.file }.toSet()
                if (rows.any { r -> r.id in inside && r.size == file.length() && file(ctx, r).let { it.isFile && it.readBytes().contentEquals(file.readBytes()) } }) throw PaperFault("This paper is in the folder already.")
                if (rows.sumOf { it.size } + file.length() > ROOM) throw PaperFault("The papers of this folder take ${FolderPapers.ROOM_MB} MB already. Take some out to make room.")
                val title = MailText.header(name).take(120).ifBlank { FolderPapers.name(LocalDate.now(), all.map { it.subject }) }
                val p = dao.insertMail(FolderPapers.added(id, how, title, System.currentTimeMillis()))
                try { dao.setPaper(p, put(ctx, dao, FolderFile(folderId = id, mailId = p, name = title, mime = mime, size = file.length()), file)) } catch (e: IOException) { dao.dropMails(listOf(p)); throw PaperFault("This phone has too little free space for the paper.") }
                // The poor paper has nothing made from it. It leaves when the new one is there, and comes back with Undo until the page is left.
                dao.mailsOnce(id).firstOrNull { it.id == replace }?.let { old -> FolderPapers.leaving(old)?.let { gone -> dao.updateMails(listOf(gone)); swap = Swap(old, dao.mailsOnce(id).first { it.id == p }) } }
            }
        } finally { temp.forEach { it.delete() } }
        if (rest) FolderDesk.rest(ctx, id)
        swap
    }

    /** A paper that took the place of [old]. Undo puts [old] back and takes [fresh] out. */
    class Swap(val old: FolderMail, val fresh: FolderMail) { val undo get() = listOf(old, fresh.copy(place = FolderMail.OUT, byPerson = true)) }

    /** Keeps a copy of an existing paper of the phone in another folder, under [mailId]. Gives the new file id, or 0 when the file is gone. */
    suspend fun duplicate(ctx: Context, f: FolderFile, folderId: Long, mailId: Long): Long {
        val src = file(ctx, f); if (!src.isFile) return 0L
        val dao = FolderDesk.dao(ctx)
        val row = f.copy(id = 0, folderId = folderId, mailId = mailId)
        val id = dao.insertFile(row)
        try { dir(ctx).mkdirs(); src.copyTo(file(ctx, row.copy(id = id)), overwrite = true) } catch (e: IOException) { dao.dropFiles(listOf(id)); return 0L }
        return id
    }

    /** A paper that has only words, such as the card of a bill that came without a file. */
    suspend fun add(ctx: Context, id: Long, how: String, name: String, text: String) {
        val dao = FolderDesk.dao(ctx); if (dao.one(id)?.state != Folder.KEPT) throw PaperFault("This folder is not open any more.")
        if (FolderPapers.hasWords(dao.mailsOnce(id), text)) throw PaperFault("This paper is in the folder already.")
        dao.insertMail(FolderPapers.added(id, how, MailText.header(name).take(120), System.currentTimeMillis(), MailText.clean(text))); FolderDesk.rest(ctx, id)
    }

    /**
     * Deletes the files of mails and papers that were taken out, and every file that no folder holds. A single paper can come back with
     * **Undo** until the page is left, see [left], and nobody else may have it.
     */
    suspend fun tidy(ctx: Context, left: Boolean = false) = withContext(Dispatchers.IO) { one.withLock {
        val dao = FolderDesk.dao(ctx); val mails = dao.allMails().associateBy { it.id }; val papers = mails.values.filter { it.isPaper }
        if (left) {
            val out = papers.filter { it.place != FolderMail.IN && (it.file != 0L || it.added) }
            if (out.isNotEmpty()) {
                val ids = out.map { it.id }.toSet(); dao.dropEntries(dao.allEntries().filter { it.source == FolderEntry.MAIL && it.sourceId in ids }.map { it.id })
                val held = papers.filter { it.place == FolderMail.IN && it.id !in ids }.map { it.file }.toSet()
                dao.dropFiles(out.map { it.file }.filter { it !in held }); dao.dropMails(out.filter { it.added }.map { it.id })
                // One of a mail stays known, so that it is not fetched again.
                out.filter { !it.added }.forEach { dao.setPaper(it.id, 0); dao.setWords(it.id, "", System.currentTimeMillis(), "") }
            }
        }
        val now = dao.allMails().filter { it.isPaper && it.place == FolderMail.IN }.map { it.file }.toSet()
        val (stay, go) = dao.allFiles().partition { f -> (f.id in now || mails[f.mailId]?.let { it.place == FolderMail.IN || it.added } == true) && file(ctx, f).isFile }
        if (go.isNotEmpty()) {
            dao.dropFiles(go.map { it.id }); val ids = go.map { it.id }.toSet(); papers.filter { it.file in ids }.forEach { dao.setPaper(it.id, 0) }
            go.mapNotNull { mails[it.mailId] }.filter { !it.isPaper }.distinctBy { it.id }.forEach { dao.setFiles(it.id, 0) }
        }
        val names = stay.map { file(ctx, it).name }.toSet()
        dir(ctx).listFiles()?.filter { it.isFile && managedName(it.name) && it.name !in names }?.forEach { it.delete() }
        val stayIds = stay.map { it.id }.toSet()
        PaperMarkFiles.tidy(ctx, stayIds)
        TravelCodeStore.tidy(ctx, stayIds)
    } }

    // ---- the backup ----

    private const val SAVED = "folder-"
    /** The files of [l] under the names that they have in a backup. */
    fun saved(ctx: Context, l: List<FolderFile>): Map<String, File> = l.associate { "$SAVED${it.id}.${end(it)}" to file(ctx, it) }.filterValues { it.isFile }
    /** Moves the files of a restored backup from [media] to their place. */
    fun restored(ctx: Context, media: File, l: List<FolderFile>) { dir(ctx).mkdirs(); l.forEach { f -> File(media, "$SAVED${f.id}.${end(f)}").takeIf { it.isFile }?.let { it.copyTo(file(ctx, f), overwrite = true); it.delete() } } }
}
