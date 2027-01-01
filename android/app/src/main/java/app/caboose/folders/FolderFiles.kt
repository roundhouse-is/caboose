package app.caboose.folders

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.scan.PaperPages
import app.caboose.scan.PaperRead
import app.caboose.scan.PaperServer
import app.caboose.scan.PictureLook
import app.caboose.scan.Reader
import app.caboose.mail.*
import app.caboose.net.Told
import app.caboose.share.PicturePdf
import app.caboose.vision.Photo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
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
    /** At most this many old pictures are looked at in one background pass. */
    const val RELOOK_MAX = 3
    /** Anything smaller is a logo and no paper. */
    private const val EDGE = 100
    private const val KEEP_EDGE = 2400
    private val one = Mutex()
    private val asPaperRunning = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val reading = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()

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
        own(ctx, dao, id)
        val mails = dao.mailsOnce(id); val rows = mails.filter { it.isPaper }.map { it.file }.toSet()
        // Tickets that an earlier version kept.
        dao.allFiles().filter { it.folderId == id && it.id !in rows }.forEach { f -> mails.firstOrNull { it.id == f.mailId }?.let { m -> dao.insertMail(FolderPapers.of(m, f.name, f.id, "", 0)) } }
        val todo = missing(mails)
        if (todo.isNotEmpty()) {
            val lost = HashSet<String>(); begins("Keeping the papers on this phone")
            FolderWork.Held(MailHub.linkedAll(ctx)).use { held -> for (m in todo) try {
                // What was sent from the page has no place in the mailbox yet.
                if (m.uid == 0L) { dao.setFiles(m.id, System.currentTimeMillis()); continue }
                val box = m.account.takeIf { it !in lost }?.let(held::of) ?: continue
                val there = withContext(Dispatchers.IO) { box.get(m.box, m.uid) }
                if (there?.header?.messageId == m.messageId) fetch(ctx, dao, box, m, there.files.filter(::paper))
                // Also for a mail that is no longer in the mailbox, which has nothing to give any more.
                dao.setFiles(m.id, System.currentTimeMillis())
            } catch (e: CancellationException) { throw e } catch (e: MailException) { lost += m.account } catch (e: MailToolException) { lost += m.account } catch (e: IOException) { lost += m.account } }
            tidy(ctx)
        }
        return words(ctx, dao, id, begins)
    }

    /**
     * A paper that the folder [id] shows has its file here. An earlier version took the file along when another mail with it was moved: it is
     * copied back. When it went with a folder that was deleted, it comes with its mail once more, and what the person put in keeps its words.
     */
    internal suspend fun own(ctx: Context, dao: FolderDao, id: Long) = FolderWork.writing.withLock {
        val files = dao.allFiles().associateBy { it.id }
        val away = dao.mailsOnce(id).filter { it.isPaper && it.place == FolderMail.IN && it.file != 0L && files[it.file]?.folderId != id }
        for ((file, rows) in away.groupBy { it.file }) {
            val there = files[file]
            if (there == null) rows.forEach { dao.setPaper(it.id, 0); if (it.part != 0L) dao.setFiles(it.part, 0) }
            else withContext(Dispatchers.IO) { duplicate(ctx, there, id, FolderPapers.home(rows.first())) }.takeIf { it != 0L }?.let { new -> rows.forEach { dao.setPaper(it.id, new) } }
        }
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

    class Reading(val words: PaperRead.Words, val couldNotLook: Boolean = false, val damaged: Boolean = false, val covered: Boolean = false, val refused: Boolean = false)
    internal suspend fun words(ctx: Context, dao: FolderDao, id: Long, begins: (String) -> Unit,
        only: Long? = null,
        read: suspend (FolderMail, FolderFile) -> Reading = { p, f ->
            val isHealth = dao.one(id)?.kind == Folder.HEALTH
            val cover: ((ByteArray) -> Pair<ByteArray, Boolean>)? = if (isHealth) HealthCover::coverJpeg else null
            readPaper(ctx, p, f, isHealth, cover)
        }): Boolean {
        val folder = dao.one(id) ?: return false
        val files = dao.allFiles().associateBy { it.id }
        dropOldRests(dao, id, files.values.filter { it.folderId == id }.map { it.id.toString() }.toSet())
        var any = false
        val kind = folder.kind
        val isHealth = kind == Folder.HEALTH
        val isTrip = kind == Folder.TRIP
        val skipped = HashSet<Long>()
        while (true) {
            val p = dao.mailsOnce(id).firstOrNull { it.isPaper && it.place == FolderMail.IN && it.id !in skipped && (only == null || it.id == only) &&
                (it.filesAt == 0L || it.lookedAt in -2L..-1L && it.id !in reading) } ?: break
            val f = files[p.file] ?: run { skipped += p.id; continue }
            begins("Reading the papers on this phone")
            val now = System.currentTimeMillis()
            val key = f.id.toString()
            val rest = FolderTold.of(dao.one(id) ?: folder).pictureRests[key]
            if (rest != null && rest.until > now) { skipped += p.id; continue }
            if (!reading.add(p.id)) { skipped += p.id; continue }
            try {
                try {
                    dao.beginReading(p.id, now)
                    val said = read(p, f).also { coroutineContext.ensureActive() }
                    if (said.couldNotLook) {
                        dao.takeBackReading(p.id, now)
                        if (said.refused) noteRest(dao, id, key, now)
                        skipped += p.id; continue
                    }
                    clearRest(dao, id, key)
                    val at = System.currentTimeMillis()
                    // The mark of this reading is gone when the paper was taken out or moved meanwhile. Then the row that stays is read.
                    suspend fun write(look: suspend () -> Unit) = FolderWork.writing.withLock { (dao.mailsOnce(id).firstOrNull { it.id == p.id }?.filesAt == now).also { if (it) look() } }
                    PrivatePapers.reread(ctx, file(ctx, f), p.text, if (said.damaged) "" else said.words.text)
                    if (said.damaged) {
                        write { dao.setLook(p.id, "", at, "", PictureLook.UNSURE, PictureLook.defaultSentence(PictureLook.UNSURE)) }
                        skipped += p.id
                        if (isTrip) scanned(ctx, p.id, f)
                        continue
                    }
                    val w = said.words
                    val codes = (w.codes ?: if (kind == Folder.BILLS && w.text.isNotEmpty()) codesOf(ctx, f) else null)?.let(FolderBill::keepCodes)
                    if (!write { dao.setLook(p.id, w.text, at, w.by, w.kind, w.shows); if (codes != null) dao.setCodes(p.id, codes) }) { skipped += p.id; continue }
                    any = any || w.text.isNotEmpty()
                    if (isTrip) scanned(ctx, p.id, f)
                    if (said.covered) markCovered(dao, id, p.id)
                } catch (e: CancellationException) {
                    withContext(NonCancellable) { dao.takeBackReading(p.id, now) }; throw e
                }
            } finally { reading.remove(p.id) }
        }
        if (any) PrivatePapers.settle(ctx, chats = false)
        return any
    }

    /** Looks for the tickets on [f], and keeps what a boarding pass among them says for the paper [id]. */
    private suspend fun scanned(ctx: Context, id: Long, f: FolderFile) {
        val found = withContext(Dispatchers.IO) { try { TravelCodeStore.scan(ctx, f) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() } }
        boarding(ctx, mapOf(id to found))
    }

    /** Keeps the codes of the boarding passes among [found], by the paper, so a flight is known by what the airline wrote for its machines. */
    suspend fun boarding(ctx: Context, found: Map<Long, List<DetectedCode>>) {
        val dao = FolderDesk.dao(ctx)
        for ((id, l) in found) if (l.isNotEmpty()) FolderWork.writing.withLock { dao.mailsOf(listOf(id)).firstOrNull()?.let { m -> BoardingCode.keep(m.codes, l.map { it.value })?.let { dao.setCodes(id, it) } } }
    }

    /** A trip has its papers looked at for codes when they come. In another folder only a paper with a flight is worth it: each is looked at once, after its words. */
    suspend fun passes(ctx: Context, id: Long) {
        val dao = FolderDesk.dao(ctx); if (dao.one(id)?.kind.let { it == null || it == Folder.TRIP || it == Folder.BILLS || it == Folder.HEALTH }) return
        val with = dao.entriesOnce(id).filter { it.kind == Leg.KIND && !it.gone && Leg.of(it)?.type == Leg.FLIGHT }.map { it.sourceId }.toSet(); if (with.isEmpty()) return
        val files = dao.allFiles().associateBy { it.id }
        for (p in dao.mailsOnce(id).filter { it.id in with && it.isPaper && it.place == FolderMail.IN && !BoardingCode.has(it) }) files[p.file]?.let { scanned(ctx, p.id, it) }
    }

    /** The codes on the pages of [f], found on this phone with no server. A file that cannot be opened has none. */
    private suspend fun codesOf(ctx: Context, f: FolderFile): List<String> = withContext(Dispatchers.IO) {
        val job = coroutineContext
        if (f.mime == FolderFile.PASS) emptyList()
        else try { PaperPages.read(ctx, file(ctx, f), f.mime == FolderFile.PDF, words = false) { _, _ -> job.ensureActive() }.flatMap { it.codes }.distinct() }
        catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
    }

    /** The papers of Your bills [id] that were read before the app looked for payment codes on them: their pages are looked at once. */
    suspend fun codes(ctx: Context, id: Long) {
        val dao = FolderDesk.dao(ctx); if (dao.one(id)?.let { it.kind == Folder.BILLS && it.state == Folder.KEPT } != true) return
        val files = dao.allFiles().associateBy { it.id }
        for (p in dao.mailsOnce(id).filter { it.isPaper && it.place == FolderMail.IN && it.codes.isEmpty() && it.filesAt > 0L && it.text.isNotEmpty() }) {
            val f = files[p.file]?.takeIf { file(ctx, it).isFile } ?: continue
            dao.setCodes(p.id, FolderBill.keepCodes(codesOf(ctx, f)))
        }
    }

    private suspend fun dropOldRests(dao: FolderDao, folderId: Long, keys: Set<String>) {
        FolderWork.writing.withLock {
            val folder = dao.one(folderId) ?: return@withLock
            val told = FolderTold.of(folder); val kept = told.pictureRests.filterKeys { it in keys }
            if (kept.size != told.pictureRests.size) dao.setTold(folderId, FolderTold.write(told.copy(pictureRests = kept)))
        }
    }
    internal suspend fun clearRests(ctx: Context, folderId: Long) {
        FolderWork.writing.withLock {
            val dao = FolderDesk.dao(ctx); val folder = dao.one(folderId) ?: return@withLock
            val told = FolderTold.of(folder)
            if (told.pictureRests.isNotEmpty()) dao.setTold(folderId, FolderTold.write(told.copy(pictureRests = emptyMap())))
        }
    }
    private suspend fun noteRest(dao: FolderDao, folderId: Long, key: String, now: Long) {
        FolderWork.writing.withLock {
            val folder = dao.one(folderId) ?: return@withLock
            val told = FolderTold.of(folder)
            dao.setTold(folderId, FolderTold.write(told.copy(pictureRests = told.pictureRests + (key to PictureLook.restAfter(told.pictureRests[key], now)))))
        }
    }
    private suspend fun clearRest(dao: FolderDao, folderId: Long, key: String) {
        FolderWork.writing.withLock {
            val folder = dao.one(folderId) ?: return@withLock
            val told = FolderTold.of(folder)
            if (key in told.pictureRests) dao.setTold(folderId, FolderTold.write(told.copy(pictureRests = told.pictureRests - key)))
        }
    }

    private suspend fun readPaper(ctx: Context, p: FolderMail, f: FolderFile, isHealth: Boolean, cover: ((ByteArray) -> Pair<ByteArray, Boolean>)?, onCovered: (() -> Unit)? = null, relook: Boolean = false, asPaper: Boolean = false): Reading {
        if (f.mime == FolderFile.PASS) return Reading(PaperRead.Words(Pass.of(file(ctx, f))?.text().orEmpty(), ""))
        val picture = f.mime.startsWith("image/", true) && !p.added
        val known = if (asPaper || relook && (p.photoKind == PictureLook.PAPER || p.photoBy == PictureLook.BY_PERSON)) PictureLook.PAPER else if (relook) "" else p.photoKind
        if (picture && known.isEmpty()) return lookPicture(ctx, p, f, isHealth, cover, onCovered)
        if (picture && (known == PictureLook.THING || known == PictureLook.UNSURE)) return Reading(PaperRead.Words("", "", known, if (known == p.photoKind) p.shows else PictureLook.defaultSentence(known)))
        return readAsWords(ctx, p, f, picture, known, cover, onCovered)
    }

    private suspend fun lookPicture(ctx: Context, p: FolderMail, f: FolderFile, isHealth: Boolean, cover: ((ByteArray) -> Pair<ByteArray, Boolean>)?, onCovered: (() -> Unit)?): Reading {
        val file = file(ctx, f)
        if (!file.isFile || !file.canRead()) return Reading(PaperRead.Words(""), couldNotLook = true)
        val s = Prefs.get(ctx).value; val covered = java.util.concurrent.atomic.AtomicBoolean(false)
        fun coverOne(jpeg: ByteArray): ByteArray {
            val (sent, changed) = cover?.invoke(jpeg) ?: (jpeg to false)
            if (changed) { covered.set(true); onCovered?.invoke() }
            return sent
        }
        when (PaperServer.eyes(s)) {
            is PaperServer.Eyes.Model -> {}
            PaperServer.Eyes.Away -> return Reading(PaperRead.Words(""), couldNotLook = true)
            PaperServer.Eyes.None -> {
                val phone = try { PaperRead.phone(ctx, file, false) } catch (e: CancellationException) { return Reading(PaperRead.Words(""), couldNotLook = true) } catch (_: Throwable) { return Reading(PaperRead.Words(""), damaged = true) }
                return when (val outcome = PictureLook.byWords(s, phone.text) { words -> askDocument(s, words) }) {
                    is PictureLook.Outcome.Stated -> outcome.look.takeIf { it.kind == PictureLook.PAPER }?.let { Reading(PaperRead.Words(phone.text, phone.by, it.kind, it.sentence)) } ?: Reading(wordsOf(outcome.look))
                    else -> Reading(PaperRead.Words(""), couldNotLook = true)
                }
            }
        }
        val jpeg = try { PaperPages.pictureJpeg(ctx, file) } catch (e: CancellationException) { return Reading(PaperRead.Words(""), couldNotLook = true) } catch (_: Throwable) { return Reading(PaperRead.Words(""), damaged = true) }
        val sent = coverOne(jpeg)
        return when (val outcome = PictureLook.look(s, sent)) {
            is PictureLook.Outcome.Stated -> Reading(wordsOf(outcome.look), covered = covered.get())
            is PictureLook.Outcome.Plain -> when (val worded = PictureLook.byWords(s, outcome.text, fromReader = outcome.reader) { words -> askDocument(s, words) }) {
                is PictureLook.Outcome.Stated -> Reading(wordsOf(worded.look), covered = covered.get())
                else -> Reading(PaperRead.Words(""), couldNotLook = true)
            }
            is PictureLook.Outcome.Refused -> Reading(PaperRead.Words(""), couldNotLook = true, refused = true)
            PictureLook.Outcome.CouldNotLook -> Reading(PaperRead.Words(""), couldNotLook = true)
        }
    }

    private suspend fun readAsWords(ctx: Context, p: FolderMail, f: FolderFile, picture: Boolean, known: String, cover: ((ByteArray) -> Pair<ByteArray, Boolean>)?, onCovered: (() -> Unit)?): Reading {
        val file = file(ctx, f)
        if (!file.isFile || !file.canRead()) return Reading(PaperRead.Words(""), couldNotLook = true)
        val covered = java.util.concurrent.atomic.AtomicBoolean(false); val mark: (() -> Unit)? = { covered.set(true); onCovered?.invoke() }
        return withContext(Dispatchers.IO) {
            try {
                val said = PaperRead.read(ctx, file, f.mime == FolderFile.PDF, Prefs.get(ctx).value, cover = cover, onCovered = mark)
                val words = if (picture && said.kind.isEmpty()) PaperRead.Words(said.text, said.by, if (known.isNotEmpty()) known else PictureLook.PAPER, p.shows, said.codes) else said
                Reading(words, covered = covered.get())
            } catch (e: CancellationException) { throw e } catch (_: Throwable) {
                if (f.mime.startsWith("image/", true)) Reading(PaperRead.Words(""), damaged = true) else Reading(PaperRead.Words("", ""))
            }
        }
    }
    private fun wordsOf(look: PictureLook.Look): PaperRead.Words {
        if (!look.usesWords) return PaperRead.Words("", "", look.kind, look.sentence)
        val text = MailText.clean(look.lines.joinToString("\n")).trim()
        return PaperRead.Words(text, if (text.isEmpty()) "" else Reader.SERVER, look.kind, look.sentence)
    }

    private suspend fun askDocument(s: app.caboose.data.Settings, words: String): Boolean? = PictureLook.document(s, words)
    private val relookKinds = setOf("event", "number", "person")
    private fun protects(e: FolderEntry): Boolean = e.mine || e.confirmed || e.kind !in relookKinds || FolderBill.of(e) != null
    private fun mentioned(t: FolderTold, e: FolderEntry): Boolean {
        val s = e.id.toString()
        fun keys(c: Collection<String>) = c.any { k -> k.split(':').any { it == s } }
        return keys(t.said.keys) || keys(t.out) || keys(t.moved.keys) || keys(t.movedSame.keys) || t.replies.any { it.step == e.id } || e.sourceId in t.health || e.sourceId in t.covered
    }
    private fun oldCandidates(id: Long, mails: List<FolderMail>, entries: List<FolderEntry>, told: FolderTold, files: Map<Long, FolderFile>, skip: Set<Long>): List<FolderMail> {
        val byFile = HashSet<Long>()
        return mails.filter { it.isPaper && it.place == FolderMail.IN && !it.added && it.folderId == id && it.photoKind.isEmpty() && it.photoBy.isEmpty() && it.lookedAt == 0L && it.filesAt > 0L && it.text.isNotBlank() && it.file != 0L && it.id !in skip }
            .sortedBy { it.id }.mapNotNull { m ->
                if (!byFile.add(m.file)) return@mapNotNull null
                if (FolderPapers.speaker(m, mails).id != m.id) return@mapNotNull null
                val f = files[m.file] ?: return@mapNotNull null
                if (!f.mime.startsWith("image/", true)) return@mapNotNull null
                val ids = mails.filter { it.isPaper && it.file == m.file }.map { it.id }.toSet()
                val own = entries.filter { it.source == FolderEntry.MAIL && it.sourceId in ids }
                if (own.any { protects(it) || mentioned(told, it) }) null else m
            }
    }

    /** Sets the kind only when the row is still the paper that was picked, so a late look never writes to a changed or moved one. */
    private suspend fun finishOld(dao: FolderDao, id: Long, pick: FolderMail, kind: String, by: String, at: Long): Int = FolderWork.writing.withLock {
        val cur = dao.mailsOnce(id).firstOrNull { it.id == pick.id }
        if (cur == null || !cur.isPaper || cur.place != FolderMail.IN || cur.file != pick.file || cur.text != pick.text) 0
        else dao.finishOldLook(pick.id, kind, by, at)
    }

    /** How many old pictures one folder tried, and whether a look that could not happen ends the whole pass. */
    data class Relook(val tries: Int = 0, val stopped: Boolean = false)

    /**
     * Looks at up to [most] old paper pictures of folder [id] again, in the background and only when the server can look at pictures. It sets only
     * the kind, keeps the words and entries, rests a refused or failed file, leaves the kind as paper when unsure, and skips a protected picture.
     */
    suspend fun relook(ctx: Context, id: Long, most: Int = RELOOK_MAX, look: suspend (Settings, ByteArray) -> PictureLook.Outcome = { s, j -> PaperServer.look(s, j) }): Relook {
        val dao = FolderDesk.dao(ctx)
        val folder = dao.one(id) ?: return Relook()
        if (folder.state != Folder.KEPT) return Relook()
        if (folder.kind == Folder.HEALTH && AppLock.applies(ctx) && AppLock.shut(ctx)) return Relook()
        val s = Prefs.get(ctx).value
        if (PaperServer.eyes(s) !is PaperServer.Eyes.Model) return Relook()
        val files = dao.allFiles().associateBy { it.id }
        val entries = dao.entriesOnce(id)
        val told = FolderTold.of(folder)
        val skipped = HashSet<Long>()
        var tries = 0
        var stopped = false
        while (tries < most) {
            val mails = dao.mailsOnce(id)
            val pick = oldCandidates(id, mails, entries, told, files, skipped).firstOrNull() ?: break
            skipped += pick.id
            val f = files[pick.file] ?: continue
            val source = file(ctx, f)
            if (!source.isFile || !source.canRead()) continue
            val key = f.id.toString()
            val now = System.currentTimeMillis()
            val rest = FolderTold.of(dao.one(id) ?: folder).pictureRests[key]
            if (rest != null && rest.until > now) continue
            if (dao.markOldLook(pick.id, now) != 1) continue
            tries++
            var covered = false
            val outcome = try {
                val jpeg = PaperPages.pictureJpeg(ctx, source)
                val isHealth = folder.kind == Folder.HEALTH
                val pair = if (isHealth) HealthCover.coverJpeg(jpeg) else jpeg to false
                covered = pair.second
                look(s, pair.first).also { coroutineContext.ensureActive() }
            } catch (e: CancellationException) {
                withContext(NonCancellable) { dao.clearOldLook(pick.id, now) }; throw e
            } catch (e: Error) {
                throw e
            } catch (_: Throwable) {
                finishOld(dao, id, pick, PictureLook.PAPER, "", now)
                continue
            }
            val stated = try {
                when (outcome) {
                    is PictureLook.Outcome.Stated -> outcome.look
                    is PictureLook.Outcome.Plain -> when (val w = PictureLook.byWords(s, outcome.text, fromReader = outcome.reader) { words -> PictureLook.document(s, words) }) {
                        is PictureLook.Outcome.Stated -> w.look.takeIf { it.kind == PictureLook.PAPER } ?: PictureLook.Look(PictureLook.PAPER)
                        else -> null
                    }
                    else -> null
                }.also { coroutineContext.ensureActive() }
            } catch (e: CancellationException) {
                withContext(NonCancellable) { dao.clearOldLook(pick.id, now) }; throw e
            } catch (e: Error) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (stated == null) {
                withContext(NonCancellable) { dao.clearOldLook(pick.id, now) }
                noteRest(dao, id, key, now)
                if (outcome is PictureLook.Outcome.Refused) continue
                stopped = true
                break
            }
            val kind = if (stated.kind == PictureLook.UNSURE) PictureLook.PAPER else stated.kind
            val by = if (stated.kind == PictureLook.THING || stated.kind == PictureLook.LABEL) PictureLook.BY_OLD else ""
            if (finishOld(dao, id, pick, kind, by, now) > 0) {
                clearRest(dao, id, key)
                if (covered) markCovered(dao, id, pick.id)
            }
        }
        return Relook(tries, stopped)
    }

    internal suspend fun readOne(ctx: Context, dao: FolderDao, folderId: Long, paperId: Long): Boolean = words(ctx, dao, folderId, {}, only = paperId)

    internal suspend fun readAsPaper(ctx: Context, paper: FolderMail): String? {
        val dao = FolderDesk.dao(ctx)
        val rows = dao.mailsOnce(paper.folderId)
        val row = rows.firstOrNull { it.id == paper.id } ?: return null
        val current = FolderPapers.speaker(row, rows)
        val key = "${current.folderId}:${current.id}"
        if (!asPaperRunning.add(key)) return null
        try {
            return withContext(Dispatchers.IO) {
                val all = dao.mailsOnce(paper.folderId)
                val latest = all.firstOrNull { it.id == paper.id } ?: return@withContext null
                val tapped = FolderPapers.speaker(latest, all)
                if (!tapped.isPaper || tapped.place != FolderMail.IN || !PictureLook.menuAsPaper(tapped)) return@withContext null
                val f = dao.allFiles().firstOrNull { it.id == tapped.file }?.takeIf { file(ctx, it).isFile } ?: return@withContext "The file is not on this phone, so it cannot be read again."
                val isHealth = dao.one(tapped.folderId)?.kind == Folder.HEALTH
                val cover: ((ByteArray) -> Pair<ByteArray, Boolean>)? = if (isHealth) HealthCover::coverJpeg else null
                val said = readPaper(ctx, tapped, f, isHealth, cover, asPaper = true)
                if (said.couldNotLook || said.damaged || said.words.text.isBlank()) return@withContext "Nothing could be read in it as a paper."
                val now = System.currentTimeMillis()
                PrivatePapers.reread(ctx, file(ctx, f), tapped.text, said.words.text)
                val wrote = FolderWork.writing.withLock {
                    val fresh = dao.mailsOnce(tapped.folderId).firstOrNull { it.id == tapped.id } ?: return@withLock false
                    if (!fresh.isPaper || fresh.place != FolderMail.IN || !PictureLook.menuAsPaper(fresh) || fresh.file != tapped.file) return@withLock false
                    dao.updateMails(listOf(fresh.copy(text = said.words.text, reader = said.words.by, filesAt = now, photoKind = PictureLook.PAPER, shows = "", lookedAt = now, photoBy = PictureLook.BY_PERSON, readAt = 0, termsAt = 0, termsWhy = "")))
                    if (said.covered) markCovered(dao, tapped.folderId, fresh.id)
                    if (fresh.text != said.words.text) forgetValues(dao, tapped.folderId, fresh.id)
                    val told = dao.one(tapped.folderId)?.let(FolderTold::of)
                    if (told != null && f.id.toString() in told.pictureRests) dao.setTold(tapped.folderId, FolderTold.write(told.copy(pictureRests = told.pictureRests - f.id.toString())))
                    true
                }
                if (!wrote) return@withContext null
                FolderDesk.rest(ctx, tapped.folderId)
                null
            }
        } finally { asPaperRunning.remove(key) }
    }

    internal suspend fun markCovered(dao: FolderDao, folderId: Long, paperId: Long) {
        val folder = dao.one(folderId) ?: return
        val t = FolderTold.of(folder)
        if (paperId !in t.covered) dao.setTold(folderId, FolderTold.write(t.copy(covered = t.covered + paperId)))
    }

    /** The paper has new words, so the health values are read from them once more, see [HealthAgain]. */
    private suspend fun forgetValues(dao: FolderDao, folderId: Long, paperId: Long) {
        val told = FolderTold.of(dao.one(folderId) ?: return)
        if (paperId in told.health) dao.setTold(folderId, FolderTold.write(told.copy(health = told.health - paperId)))
    }

    suspend fun again(ctx: Context, paper: FolderMail): String? {
        val dao = FolderDesk.dao(ctx)
        val rows = dao.mailsOnce(paper.folderId)
        val row = rows.firstOrNull { it.id == paper.id } ?: return "The file is not on this phone, so it cannot be read again."
        val voice = FolderPapers.speaker(row, rows)
        val f = dao.allFiles().firstOrNull { it.id == voice.file }?.takeIf { file(ctx, it).isFile } ?: return "The file is not on this phone, so it cannot be read again."
        val isHealth = dao.one(paper.folderId)?.kind == Folder.HEALTH
        val cover: ((ByteArray) -> Pair<ByteArray, Boolean>)? = if (isHealth) HealthCover::coverJpeg else null
        val said = readPaper(ctx, voice, f, isHealth, cover, relook = true)
        if (said.couldNotLook || said.damaged) return "It could not be read again, so the words stay as they were."
        val w = said.words
        if (w.text.isBlank() || w.by == Reader.POOR) return "It could not be read again, so the words stay as they were."
        val now = System.currentTimeMillis()
        var values = false
        PrivatePapers.reread(ctx, file(ctx, f), voice.text, w.text)
        val outcome = FolderWork.writing.withLock {
            val all = dao.mailsOnce(paper.folderId)
            val fresh = all.firstOrNull { it.id == voice.id && it.isPaper && it.place == FolderMail.IN && it.file == f.id } ?: return@withLock null
            dao.setLook(fresh.id, w.text, now, w.by, w.kind, w.shows)
            values = isHealth && fresh.text != w.text
            if (values) forgetValues(dao, paper.folderId, fresh.id)
            if (said.covered) markCovered(dao, paper.folderId, fresh.id)
            val ids = all.filter { it.isPaper && it.file == f.id }.map { it.id }.toSet()
            val changed = PaperRead.recheck(dao.entriesOnce(paper.folderId), ids, w.text)
            if (changed.isNotEmpty()) dao.updateEntries(changed)
            val told = FolderTold.of(dao.one(paper.folderId) ?: return@withLock null)
            if (f.id.toString() in told.pictureRests) dao.setTold(paper.folderId, FolderTold.write(told.copy(pictureRests = told.pictureRests - f.id.toString())))
            changed.size
        } ?: return null
        if (values) FolderDesk.rest(ctx, paper.folderId)
        return if (outcome == 0) null else "$outcome of its entries are not in the new words. Look at them in the folder."
    }

    // ---- what the person puts in ----

    private fun takes(f: Folder?) { if (f?.state != Folder.KEPT) throw PaperFault("This folder is not open any more."); if (f.isPeople) throw PaperFault(People.ONLY) }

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
            PrivatePapers.copied(ctx, came, file)
            one.withLock {
                takes(dao.one(id))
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
        // [tidy] drops a row without its file and a file without its row.
        return one.withLock {
            val id = dao.insertFile(row)
            try { dir(ctx).mkdirs(); src.copyTo(file(ctx, row.copy(id = id)), overwrite = true); id } catch (e: IOException) { dao.dropFiles(listOf(id)); 0L }
        }
    }

    /** A paper that has only words, such as the card of a bill that came without a file. */
    suspend fun add(ctx: Context, id: Long, how: String, name: String, text: String) {
        val dao = FolderDesk.dao(ctx); takes(dao.one(id))
        if (FolderPapers.hasWords(dao.mailsOnce(id), text)) throw PaperFault("This paper is in the folder already.")
        dao.insertMail(FolderPapers.added(id, how, MailText.header(name).take(120), System.currentTimeMillis(), MailText.clean(text))); FolderDesk.rest(ctx, id)
    }

    /**
     * Deletes the files of mails and papers that were taken out, and every file that no folder holds. A single paper can come back with
     * **Undo** until the page is left, see [left], and nobody else may have it.
     */
    suspend fun tidy(ctx: Context, left: Boolean = false) = withContext(Dispatchers.IO) { one.withLock {
        PrivatePapers.settle(ctx, chats = false)
        val dao = FolderDesk.dao(ctx); val mails = dao.allMails().associateBy { it.id }; val papers = mails.values.filter { it.isPaper }
        val allFilesById = dao.allFiles().associateBy { it.id }
        val candidateFiles = ArrayList<File>(); val candidateTexts = ArrayList<String>()
        if (left) {
            val out = papers.filter { it.place != FolderMail.IN && (it.file != 0L || it.added) }
            if (out.isNotEmpty()) {
                val ids = out.map { it.id }.toSet(); dao.dropEntries(dao.allEntries().filter { it.source == FolderEntry.MAIL && it.sourceId in ids }.map { it.id })
                val held = papers.filter { it.place == FolderMail.IN && it.id !in ids }.map { it.file }.toSet()
                val dropFileIds = out.map { it.file }.filter { it !in held }
                dropFileIds.mapNotNull(allFilesById::get).forEach { candidateFiles += file(ctx, it) }
                out.forEach { candidateTexts += it.text }
                dao.dropFiles(dropFileIds); dao.dropMails(out.filter { it.added }.map { it.id })
                // One of a mail stays known, so that it is not fetched again.
                out.filter { !it.added }.forEach { dao.setPaper(it.id, 0); dao.setWords(it.id, "", System.currentTimeMillis(), "") }
            }
        }
        val now = dao.allMails().filter { it.isPaper && it.place == FolderMail.IN }.map { it.file }.toSet()
        val (stay, go) = dao.allFiles().partition { f -> (f.id in now || mails[f.mailId]?.let { it.place == FolderMail.IN || it.added } == true) && file(ctx, f).isFile }
        if (go.isNotEmpty()) {
            go.forEach { candidateFiles += file(ctx, it) }
            dao.dropFiles(go.map { it.id }); val ids = go.map { it.id }.toSet(); papers.filter { it.file in ids }.forEach { dao.setPaper(it.id, 0) }
            go.mapNotNull { mails[it.mailId] }.filter { !it.isPaper }.distinctBy { it.id }.forEach { dao.setFiles(it.id, 0) }
        }
        val candidates = if (candidateFiles.isEmpty() && candidateTexts.isEmpty()) emptySet() else PrivatePapers.hashesOf(ctx, candidateFiles, candidateTexts)
        val names = stay.map { file(ctx, it).name }.toSet()
        dir(ctx).listFiles()?.filter { it.isFile && managedName(it.name) && it.name !in names }?.forEach { it.delete() }
        PrivatePapers.prune(ctx, candidates)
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
