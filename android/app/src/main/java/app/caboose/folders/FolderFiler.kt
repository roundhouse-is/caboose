package app.caboose.folders

import app.caboose.drive.DriveApi
import app.caboose.share.Piece
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

/** A file in the folder of a matter. [mark] says what is in it, where the place can keep that. */
internal class FiledCopy(val ref: String, val name: String, val mark: String = "")

/** Where the person can have readable copies of the papers: their Google Drive, or the folder they picked for backups. */
internal interface FiledPlace {
    /** Which place it is. A yes counts for this one only. */
    val id: String
    /** The folder for [f]: the [known] one while it is there, one that was made for it before, or a new one. [taken] are those of other matters. */
    suspend fun dir(f: Folder, known: String?, taken: Set<String>): String
    suspend fun there(dir: String, f: Folder): List<FiledCopy>
    /** Puts [from] into [dir], or in place of what [onto] holds. */
    suspend fun put(dir: String, f: Folder, name: String, mime: String, mark: String, from: File, onto: String?): FiledCopy
    /** True when [c] is the same as [from] with [mark], so that nothing is there twice after a restore. [made] is a file that the app writes anew each time. */
    suspend fun same(c: FiledCopy, mark: String, from: File, made: Boolean): Boolean
    /** Deletes what the app made there. One that is gone already is fine. */
    suspend fun delete(ref: String)
}

/**
 * Copies the papers of each folder to a [place] that the person allowed for it, and the mails and an overview as PDFs. From the phone to
 * the place only: nothing there is read back, and what somebody deletes there does not come again. Nothing is deleted there but what the
 * person said, see [Filed.gone]. Every step is written down at once, so a lost connection costs one file at most.
 */
internal class FolderFiler(private val dao: FolderDao, private val place: FiledPlace, private val temp: File, private val file: (FolderFile) -> File, private val now: () -> Long = System::currentTimeMillis, private val zone: ZoneId = ZoneId.systemDefault(),
    private val write: (name: String, pieces: List<Piece>, to: File) -> Unit) {

    suspend fun run() {
        sweep()
        dao.allOnce().filter { it.filed == place.id && (it.state == Folder.KEPT || it.state == Folder.CLOSED) }.sortedBy { it.id }.forEach { file(it) }
    }

    /** Deletes at this place what the person said. */
    suspend fun sweep() {
        val folders = dao.allOnce().associateBy { it.id }
        for (r in dao.allFiled()) when {
            // One that was deleted on its page can still come back.
            folders[r.folderId]?.state == Folder.REMOVED -> {}
            !r.gone -> if (r.folderId !in folders) dao.dropFiled(listOf(r.id))
            // The folder in the drive stays, empty: others may have put something into it, which the app cannot see.
            r.source == Filed.DIR -> dao.dropFiled(listOf(r.id))
            r.place == place.id -> { place.delete(r.ref); dao.dropFiled(listOf(r.id)) }
        }
    }

    private suspend fun rows(id: Long) = dao.allFiled().filter { it.folderId == id && it.place == place.id && !it.gone }

    private suspend fun file(f: Folder) {
        val s = FolderState(dao.mailsOnce(f.id), dao.entriesOnce(f.id), zone); val l = wanted(s); if (l.isEmpty()) return
        val had = rows(f.id); val todo = l.filter { m -> had.none { it.source == m.id } }
        val pieces = FolderBook(f.shown, f.said, s, FolderBook.Part.entries.toSet() - FolderBook.Part.Mails, emptySet(), Instant.ofEpochMilli(now()), zone).pieces()
        // The second line says when it was made, which is no reason to make it again.
        val mark = md5(pieces.filterIndexed { i, _ -> i != 1 }.joinToString("\n").toByteArray()); val page = had.firstOrNull { it.source == Filed.PAGE }
        if (todo.isEmpty() && page?.mark == mark) return
        val old = had.firstOrNull { it.source == Filed.DIR }; val dir = place.dir(f, old?.ref, dao.allFiled().filter { it.source == Filed.DIR && it.folderId != f.id }.map { it.ref }.toSet())
        if (old?.ref != dir) dao.putFiled(Filed(old?.id ?: 0, f.id, Filed.DIR, place.id, dir, f.shown))
        val there = place.there(dir, f).toMutableList(); val mine = had.map { it.ref }.toMutableSet(); val files = dao.allFiles().associateBy { it.id }
        for (m in todo.sortedBy { it.at }) {
            if (dao.one(f.id)?.filed != place.id) return
            val kept = files[m.file]; val out = if (kept != null) file(kept) else File(temp, "filed.pdf")
            try {
                if (kept == null) write(m.subject, paper(m), out) else if (!out.isFile) continue
                val mime = kept?.mime ?: FolderFile.PDF; val sum = if (kept != null) md5(out) else md5("${m.messageId}\n${m.at}\n${m.text}".toByteArray())
                add(f, dir, Filed(0, f.id, m.id, place.id, "", name(m, kept, zone), sum), mime, out, kept == null, there, mine)
            } finally { if (kept == null) out.delete() }
        }
        val out = File(temp, "filed.pdf")
        try {
            write(f.shown, pieces, out)
            if (page != null && there.any { it.ref == page.ref }) { place.put(dir, f, page.name, FolderFile.PDF, PAGE, out, page.ref); dao.putFiled(page.copy(mark = mark)) }
            else add(f, dir, Filed(page?.id ?: 0, f.id, Filed.PAGE, place.id, "", "Overview.pdf", mark), FolderFile.PDF, out, true, there, mine, PAGE)
        } finally { out.delete() }
    }

    /** Files one under a name that is free. The same file under that name, left by an earlier time, is taken over and not filed twice. An overview
     * without a mark may be that of an older folder with this name, whose copies the person kept, so it is left alone. */
    private suspend fun add(f: Folder, dir: String, row: Filed, mime: String, from: File, made: Boolean, there: MutableList<FiledCopy>, mine: MutableSet<String>, mark: String = row.mark) {
        there.firstOrNull { it.ref !in mine && it.mark.isNotEmpty() && it.mark == mark }?.let { c -> took(f, dir, row, mime, from, c, mine, mark); return }
        val (stem, end) = row.name.substringBeforeLast('.') to row.name.substringAfterLast('.'); var n = 1
        while (true) {
            val name = if (n == 1) row.name else "$stem ($n).$end"; n++
            val c = there.firstOrNull { it.name.equals(name, true) }
            if (c != null) { if (c.ref !in mine && c.mark.isEmpty() && row.source != Filed.PAGE && place.same(c, mark, from, made)) { took(f, dir, row, mime, from, c, mine, mark); return }; continue }
            place.put(dir, f, name, mime, mark, from, null).let { dao.putFiled(row.copy(ref = it.ref, name = it.name)); there += it; mine += it.ref }
            return
        }
    }
    private suspend fun took(f: Folder, dir: String, row: Filed, mime: String, from: File, c: FiledCopy, mine: MutableSet<String>, mark: String) {
        if (row.source == Filed.PAGE) place.put(dir, f, c.name, mime, mark, from, c.ref)
        dao.putFiled(row.copy(ref = c.ref, name = c.name)); mine += c.ref
    }

    private fun paper(m: FolderMail): List<Piece> = listOfNotNull(Piece.Head(m.subject.ifBlank { "No subject" }, 1),
        if (m.isPaper) null else Piece.Words((if (m.own) "Sent by you" else "From ${listOf(m.senderName, m.sender).filter { it.isNotBlank() }.distinct().joinToString(", ")}") + ", ${FolderState.on(Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate())}", quiet = true),
        Piece.Words(m.text.ifBlank { "This mail has no text." }))

    companion object {
        private const val PAGE = "page"
        /** What belongs in the drive: every mail, and every paper that is on the phone. */
        fun wanted(s: FolderState): List<FolderMail> = s.inside + s.papers.filter { it.file != 0L || it.added && it.text.isNotBlank() }.distinctBy { if (it.file != 0L) "file ${it.file}" else "row ${it.id}" }

        private val bad = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+")
        /** A mail begins with its day, so that they stand in order. A paper keeps the name that it came with. */
        internal fun name(m: FolderMail, f: FolderFile?, zone: ZoneId): String {
            val end = f?.let { FolderFiles.end(it) } ?: "pdf"
            val stem = m.subject.replace(bad, " ").replace(Regex("\\s+"), " ").trim(' ', '.').let { if (it.endsWith(".$end", true) || end == "jpg" && it.endsWith(".jpeg", true)) it.substringBeforeLast('.') else it }
            val short = stem.take(80).trim(' ', '.').ifEmpty { if (m.isPaper) "Paper" else "Mail" }
            return (if (m.isPaper) "" else "${Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate()} ") + "$short.$end"
        }
        fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
        fun md5(f: File) = DriveApi.md5(f)
    }
}

/** In the person's Google Drive, with the sign-in of the backup. Only files that Caboose made can be seen there, and a private mark on each says which folder it is of. */
internal class DriveFiled(private val api: DriveApi, email: String) : FiledPlace {
    override val id = id(email)
    private fun of(f: Folder) = f.createdAt.toString()
    override suspend fun dir(f: Folder, known: String?, taken: Set<String>) = api.matter(of(f), f.shown, known)
    override suspend fun there(dir: String, f: Folder) = api.papers(of(f)).map { FiledCopy(it.id, it.name, it.mark) }
    override suspend fun put(dir: String, f: Folder, name: String, mime: String, mark: String, from: File, onto: String?) = api.file(dir, of(f), name, mime, mark, from, onto).let { FiledCopy(it.id, it.name, it.mark) }
    override suspend fun same(c: FiledCopy, mark: String, from: File, made: Boolean) = false
    override suspend fun delete(ref: String) = api.delete(ref)
    companion object { fun id(email: String) = "drive:$email" }
}
