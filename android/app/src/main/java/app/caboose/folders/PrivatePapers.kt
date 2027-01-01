package app.caboose.folders

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.caboose.data.AppDb
import app.caboose.docs.DocMessage
import app.caboose.docs.DocScan
import app.caboose.docs.DocText
import app.caboose.documents.DocPictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * What the person said about a file: private, or not private any more. It hangs on the bytes and not on a row or a name, so it holds in every
 * folder, chat and mail, see docs/design/private-papers.md. [first] is the file that this one is a copy of, made smaller or turned by
 * Caboose, and itself for any other: the word stands there and counts for all of them. The iPhone keeps the same rows.
 */
@Serializable @Entity(tableName = "private_papers")
data class PrivatePaper(
    /** SHA-256 of the bytes. */
    @PrimaryKey val hash: String,
    /** With it a file of another size is known to be another one without reading it. */
    val size: Long,
    val first: String = hash,
    /** True for private, false for not private any more, null while the person said nothing. */
    val word: Boolean? = null,
    val at: Long = 0,
)

internal val MIGRATION_PRIVATE_PAPERS = listOf(
    "CREATE TABLE IF NOT EXISTS `private_papers` (`hash` TEXT NOT NULL, `size` INTEGER NOT NULL, `first` TEXT NOT NULL, `word` INTEGER, `at` INTEGER NOT NULL, PRIMARY KEY(`hash`))",
)

@Dao
interface PrivatePaperDao {
    @Query("SELECT * FROM private_papers ORDER BY at, hash") suspend fun once(): List<PrivatePaper>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(rows: List<PrivatePaper>)
    @Query("DELETE FROM private_papers") suspend fun clear()
    @Query("DELETE FROM private_papers WHERE hash IN (:hashes)") suspend fun drop(hashes: List<String>)
    @Transaction suspend fun replace(rows: List<PrivatePaper>) { clear(); put(rows) }
}

/** What asks for the screen lock, held to lock.json on both phones. Pure. */
object PaperLock {
    /** The person's word counts everywhere. Without one only a paper of a medical bill asks, in Your bills and on the cards that were made from there. */
    fun asks(word: Boolean?, medical: Boolean): Boolean = word ?: medical

    /** The mail of a medical bill with [papers], each with the person's word: it asks until none of them does. */
    fun mailAsks(papers: List<Boolean?>): Boolean = papers.isEmpty() || papers.any { asks(it, medical = true) }

    /**
     * The rows of a folder that ask, each with the name that it shows: the bill of a medical one, and the paper's own for one that the person
     * made private. [said] has the person's words by row.
     */
    fun rows(state: FolderState, medical: Map<Long, String>, said: Map<Long, Boolean>): Map<Long, String> =
        medical + state.papers.filter { said[it.id] == true && it.id !in medical }.associate { it.id to (FolderPapers.title(it) ?: it.subject) }

    /** What the page of a bill shows of its papers: those that are [shut], whether one row to [unlock] stands for all of them, and whether [words] out of them show. */
    class Page(val shut: Set<Long>, val unlock: Boolean, val words: Boolean)
    /** [papers] are the rows of the bill, of which those in [covered] ask, and [shut] is the lock. What Caboose read out of them shows in any case. */
    fun page(papers: List<Long>, covered: Set<Long>, shut: Boolean): Page {
        val hidden = if (shut) papers.filter { it in covered }.toSet() else emptySet()
        return Page(hidden, unlock = papers.isNotEmpty() && hidden.containsAll(papers), words = hidden.isEmpty())
    }

    /**
     * The rows of the phone with those of a backup, so that nothing opens that asked before. A file and its copies in either have one word, and
     * private wins. The backup's not private counts only for what is not [filed], in a folder of this phone, without a word here: that one may be
     * of a medical bill, which asks because nothing was said.
     */
    fun merge(here: List<PrivatePaper>, came: List<PrivatePaper>, filed: Set<String>): List<PrivatePaper> {
        val up = HashMap<String, String>()
        fun top(hash: String): String { var h = hash; while (true) h = up[h] ?: return h }
        (here + came).forEach { val a = top(it.hash); val b = top(it.first); if (a != b) up[a] = b }
        fun words(l: List<PrivatePaper>) = l.associateBy { it.hash }.let { by -> l.associate { it.hash to by[it.first]?.word } }
        val mine = words(here); val theirs = words(came)
        return (here + came).distinctBy { it.hash }.groupBy { top(it.hash) }.values.flatMap { l ->
            val first = l.firstOrNull { it.first == it.hash } ?: l[0]; val said = l.flatMap { listOf(mine[it.hash], theirs[it.hash]) }
            val word = when {
                true in said -> true
                false !in said || l.any { it.hash in filed && mine[it.hash] == null } -> null
                else -> false
            }
            l.map { it.copy(first = first.hash, word = word.takeIf { _ -> it === first }) }
        }
    }

    /** What one paper is kept as: its [file] on the phone, null when there is none, and its [words] in each form that is kept of them. */
    class Parts(val file: PrivatePapers.Key?, val words: List<PrivatePapers.Key>)

    /**
     * The words that are not of one file alone, each with the files that have them: those of several of [papers] whose files have nothing to do with
     * each other, such as two copies of a form, and private ones beside a file that was taken back, as another paper that lost its file has them.
     */
    private fun shared(rows: List<PrivatePaper>, papers: List<Parts>): Map<String, Set<String>> {
        val owners = papers.filter { it.file != null }.flatMap { p -> p.words.map { it.hash to p.file!!.hash } }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        val by = rows.associateBy { it.hash }; val top = groups(rows, emptyList(), owners.keys)
        return owners.filter { (w, l) -> l.map(top).distinct().size > 1 || by[by[w]?.first]?.word == true && l.any { f -> by[f]?.first.let { it != by.getValue(w).first && by[it]?.word == false } } }
    }
    /** The one that stands for all that a hash is tied to. What is [apart] is tied to nothing, and those that it stood for stay together. */
    private fun groups(rows: List<PrivatePaper>, papers: List<Parts>, apart: Set<String>): (String) -> String {
        val up = HashMap<String, String>()
        fun top(hash: String): String { var h = hash; while (true) h = up[h] ?: return h }
        fun tie(a: String, b: String) { val x = top(a); val y = top(b); if (x != y) up[x] = y }
        rows.filter { it.hash !in apart }.forEach { tie(it.hash, if (it.first in apart) "${it.first} of others" else it.first) }
        papers.forEach { p -> (listOfNotNull(p.file) + p.words).map { it.hash }.filter { it !in apart }.zipWithNext(::tie) }
        return ::top
    }

    /**
     * The rows [rows] with the parts of each of [papers] tied together, so that one word counts for all of a paper, also when a part of it is
     * gone. When two parts were told different things, private wins. Words that several files have are tied to none of them, and are private while
     * one of those is.
     */
    fun tie(rows: List<PrivatePaper>, papers: List<Parts>, now: Long = 0): List<PrivatePaper> {
        val by = rows.associateBy { it.hash }; val shared = shared(rows, papers); val top = groups(rows, papers, shared.keys)
        val new = papers.flatMap { listOfNotNull(it.file) + it.words }.distinctBy { it.hash }.filter { it.hash !in by }.map { PrivatePaper(it.hash, it.size, at = now) }
        val words = HashMap<String, Boolean>()
        val tied = (rows + new).filter { it.hash !in shared }.groupBy { top(it.hash) }.flatMap { (g, l) ->
            val first = l.firstOrNull { it.first == it.hash } ?: l[0]; val said = l.mapNotNull { by[it.first]?.word }
            val word = if (true in said) true else if (said.isEmpty()) null else false
            word?.let { words[g] = it }; l.map { it.copy(first = first.hash, word = word.takeIf { _ -> it === first }) }
        }
        return tied + (rows + new).filter { it.hash in shared }.map { r -> r.copy(first = r.hash, word = if (shared.getValue(r.hash).any { words[top(it)] == true }) true else by[r.first]?.word) }
    }

    /** What the rows are after the person said [private] about [keys], and the rows as they were before for the way back. */
    fun say(rows: List<PrivatePaper>, papers: List<Parts>, keys: List<PrivatePapers.Key>, private: Boolean, now: Long = 0): Pair<List<PrivatePaper>, List<PrivatePaper>> {
        val all = papers + keys.map { Parts(it, emptyList()) }; val before = tie(rows, all, now); val by = before.associateBy { it.hash }
        val firsts = keys.map { by.getValue(it.hash).first }.toSet()
        // Words that another file has too take the new word, unless that other one is private.
        val shared = shared(rows, all).filterValues { l -> (private || l.size > 1) && l.any { by.getValue(it).first in firsts } && l.none { by.getValue(it).first.let { f -> f !in firsts && by[f]?.word == true } } }.keys
        return before.map { if (it.hash in firsts || it.hash in shared) it.copy(word = private, at = now) else it } to before.filter { it.hash in firsts || it.hash in shared }
    }

    /**
     * Hashes in groups that have no user word (`word == null` across the whole group), intersect [candidates] when given, are older than [before]
     * when given, and have no member in [live]. Groups with any explicit word (`true` or `false`) stay per docs/design/private-papers.md.
     */
    fun unneeded(rows: List<PrivatePaper>, live: Set<String>, candidates: Set<String>? = null, before: Long? = null): Set<String> {
        if (rows.isEmpty()) return emptySet()
        val up = HashMap<String, String>()
        fun top(hash: String): String { var h = hash; while (true) h = up[h] ?: return h }
        rows.forEach { val a = top(it.hash); val b = top(it.first); if (a != b) up[a] = b }
        return rows.groupBy { top(it.hash) }.values.filter { g ->
            g.all { it.word == null } &&
                (candidates == null || g.any { it.hash in candidates }) &&
                (before == null || g.all { it.at < before }) &&
                g.none { it.hash in live }
        }.flatMap { g -> g.map { it.hash } }.toSet()
    }
}

/** The words of the person about files, as the rest of the app asks for them and changes them. */
object PrivatePapers {
    class Key(val hash: String, val size: Long)
    private class Book(val db: AppDb, l: List<PrivatePaper>) {
        val rows = l.associateBy { it.hash }
        fun said(r: PrivatePaper) = rows[r.first]?.word
        /** The sizes of the files with a word. */
        val sizes = l.filter { said(it) != null }.groupBy { it.size }
    }

    private val writing = Mutex()
    @Volatile private var book: Book? = null
    /** Changes with every word, so that what is on the screen asks again. */
    var turn by mutableIntStateOf(0); private set
    private val hashes = ConcurrentHashMap<String, Pair<String, String>>()

    /** The table is small and is read once. Until then the first question waits, so that nothing shows before its answer. */
    private fun book(ctx: Context): Book = book(AppDb.get(ctx))
    private fun book(db: AppDb): Book =
        book?.takeIf { it.db === db } ?: synchronized(this) { book?.takeIf { it.db === db } ?: runBlocking(Dispatchers.IO) { Book(db, db.privatePapers().once()) }.also { book = it } }
    private suspend fun write(ctx: Context, change: (Book) -> List<PrivatePaper>) = withContext(NonCancellable + Dispatchers.IO) { writing.withLock {
        val b = book(ctx); val rows = change(b).ifEmpty { return@withLock }
        b.db.privatePapers().put(rows); book = Book(b.db, (b.rows + rows.associateBy { it.hash }).values.toList()); turn++
    } }

    fun key(f: File) = Key(hash(f), f.length())
    fun key(text: String) = text.toByteArray().let { Key(HealthBring.sha256(it), it.size.toLong()) }
    private fun hash(f: File): String {
        val stamp = "${f.length()} ${f.lastModified()}"
        return hashes[f.path]?.takeIf { it.first == stamp }?.second ?: HealthBring.sha256(f).also { hashes[f.path] = stamp to it }
    }

    /** What the person said about the file [f], null for nothing. One that cannot be read while it may be a private one counts as private. */
    fun word(ctx: Context, f: File): Boolean? {
        turn; val b = book(ctx); val same = b.sizes[f.length()] ?: return null
        val hash = try { hash(f) } catch (_: IOException) { return true.takeIf { same.any { r -> b.said(r) == true } } }
        return b.rows[hash]?.let(b::said)
    }
    /** The same for a paper of which only the words are kept. */
    fun word(ctx: Context, text: String): Boolean? {
        turn; val b = book(ctx)
        if (b.sizes.isEmpty() || text.isEmpty()) return null
        val bytes = text.toByteArray(); return if (bytes.size.toLong() !in b.sizes) null else b.rows[HealthBring.sha256(bytes)]?.let(b::said)
    }
    /** What an attached file of a chat is known by: its PDF while that is here, and else its words, which alone say nothing while its pages are not read. */
    fun kept(words: File): File = File(DocScan.pdf(words.path)).takeIf { words.path.endsWith(".txt") && it.isFile } ?: words

    /** The message [content] as a search on the screen may find it: a sent message holds the words of its files, and those of a private one stay out. */
    fun open(ctx: Context, content: String): String {
        turn; if (book(ctx).sizes.isEmpty()) return content
        val said = DocMessage.bodies(content); return DocMessage.hiding(content) { asks(ctx, File(File(ctx.filesDir, "media"), it.id), said[it.id].orEmpty()) }
    }
    /** True for the attached file of a chat with the [words] on the phone, of which [said] stands in the message: one part of it is enough, also when the others are gone. */
    fun asks(ctx: Context, words: File, said: String): Boolean = asks(ctx, kept(words)) || word(ctx, said) == true && word(ctx, kept(words)) != false

    /** True while the person said something about any file. */
    fun any(ctx: Context): Boolean { turn; return book(ctx).sizes.isNotEmpty() }
    /** True for a file that asks wherever it is. A medical bill in Your bills asks by itself, see [covered], and so does its card in a chat, which says that it is [medical]. */
    fun asks(ctx: Context, f: File, medical: Boolean = false): Boolean = PaperLock.asks(word(ctx, f), medical)
    /** True when a picture of the chat that the document [text] shows asks, so the document asks before it leaves the app. [dir] has the pictures. */
    fun shows(ctx: Context, text: String, dir: File): Boolean = DocPictures.used(text).any { asks(ctx, File(dir, it)) }

    /** The key of the paper [p] of a folder: its file, or its words when that is not on the phone. Null when it has neither, or is a pass, which has to open at the gate. */
    fun key(ctx: Context, p: FolderMail, files: List<FolderFile>): Key? {
        val f = files.firstOrNull { it.id == p.file }; if (f?.mime == FolderFile.PASS) return null
        return f?.let { FolderFiles.file(ctx, it) }?.takeIf { it.isFile }?.let(::key) ?: key(p.text).takeIf { p.text.isNotBlank() }
    }
    /** What the person said about each paper of [state]: about its file, and about its words when that is not here or nothing was said about it yet. */
    fun said(ctx: Context, state: FolderState, files: List<FolderFile>): Map<Long, Boolean> {
        turn; if (book(ctx).sizes.isEmpty()) return emptyMap()
        val byId = files.associateBy { it.id }
        return state.papers.mapNotNull { p ->
            val f = byId[p.file]; if (f?.mime == FolderFile.PASS) return@mapNotNull null
            val file = f?.let { FolderFiles.file(ctx, it) }?.takeIf { it.isFile }; val words = if (p.text.isBlank()) null else word(ctx, p.text)
            (if (file == null) words else word(ctx, file) ?: words.takeIf { it == true })?.let { p.id to it }
        }.toMap()
    }

    /** Says that the files or words [keys] are [private], or not any more, and with them every other part of their papers. Gives the way back to what was said before. */
    suspend fun say(ctx: Context, keys: List<Key>, private: Boolean): suspend () -> Unit {
        var before = emptyList<PrivatePaper>(); val papers = parts(ctx, keys)
        write(ctx) { b -> PaperLock.say(b.rows.values.toList(), papers, keys, private, System.currentTimeMillis()).let { (new, was) -> before = was; new.filter { it != b.rows[it.hash] } } }
        return { write(ctx) { b -> before.map { was -> (b.rows[was.hash] ?: was).copy(word = was.word) } } }
    }

    /** A part of a paper that is hashed only when a known one is as long. */
    private class Part(val size: Long, make: () -> Key?) { val key by lazy { runCatching(make).getOrNull() } }
    private fun part(f: File) = Part(f.length()) { key(f) }
    private fun part(text: String): Part? = if (text.isBlank()) null else text.toByteArray().size.toLong().let { Part(it) { key(text) } }

    /**
     * The papers of the folders, and of the [chats], of which one part has a word or is one of [keys], with all their parts, see [PaperLock.tie].
     * Words of nothing but blank pages are no part, as many scans have them.
     */
    private suspend fun parts(ctx: Context, keys: List<Key>, chats: Boolean = true): List<PaperLock.Parts> = withContext(Dispatchers.IO) {
        val b = book(ctx); val firsts = keys.map { b.rows[it.hash]?.first ?: it.hash }.toSet(); val known = HashMap<Long, MutableSet<String>>()
        fun know(k: Key) = known.getOrPut(k.size) { HashSet() }.add(k.hash)
        keys.forEach(::know); b.rows.values.filter { b.said(it) != null || it.first in firsts }.forEach { know(Key(it.hash, it.size)) }
        if (known.isEmpty()) return@withContext emptyList()
        val db = AppDb.get(ctx); val files = db.folders().allFiles().associateBy { it.id }
        val folders = db.folders().allMails().filter { it.isPaper && files[it.file]?.mime != FolderFile.PASS }.map { p -> files[p.file]?.let { FolderFiles.file(ctx, it) }?.takeIf { it.isFile }?.let(::part) to listOfNotNull(part(p.text)) }
        val dir = File(ctx.filesDir, "media")
        val sent = if (!chats) emptyList() else db.dao().mediaMessages().filter { it.role == "user" }.flatMap { m -> DocMessage.bodies(m.content).map { (id, body) ->
            val words = File(dir, id).takeIf { it.isFile }; val empty = words?.let { f -> runCatching { DocText.decode(f.readText()) }.getOrNull()?.pages?.all { it.isBlank() } } ?: DocMessage.blank(body)
            File(dir, DocScan.pdf(id)).takeIf { it.isFile }?.let(::part) to if (empty) emptyList() else listOfNotNull(words?.let(::part), part(body).takeUnless { DocMessage.blank(body) })
        } }
        val out = ArrayList<PaperLock.Parts>(); var left = folders + sent
        do {
            val (hit, rest) = left.partition { (f, words) -> (words + listOfNotNull(f)).any { p -> known[p.size]?.let { p.key?.hash in it } == true } }
            hit.forEach { (f, words) -> PaperLock.Parts(f?.key, words.mapNotNull { it.key }).let { p -> out += p; (p.words + listOfNotNull(p.file)).forEach(::know) } }
            left = rest
        } while (hit.isNotEmpty())
        out
    }
    /** Ties the parts of each paper with a word together, so that the word stays with what is left when a part is gone. Called before that can be, as for a backup, and for the words from before parts were tied. */
    suspend fun settle(ctx: Context, chats: Boolean = true) {
        if (!any(ctx)) return
        val papers = parts(ctx, emptyList(), chats)
        write(ctx) { b -> PaperLock.tie(b.rows.values.toList(), papers, System.currentTimeMillis()).filter { it != b.rows[it.hash] } }
    }
    /** The words of [file] become [new] in place of [old], said before they are written: a backup may have the old ones, and a word that comes later counts for all. */
    suspend fun reread(ctx: Context, file: File, old: String, new: String) {
        if (old.isBlank() || old == new) return
        val k = withContext(Dispatchers.IO) { runCatching { key(file) }.getOrNull() } ?: return; val words = listOf(old, new).filter { it.isNotBlank() }.map(::key)
        val papers = parts(ctx, words + k) + PaperLock.Parts(k, words)
        write(ctx) { b -> PaperLock.tie(b.rows.values.toList(), papers, System.currentTimeMillis()).filter { it != b.rows[it.hash] } }
    }

    /**
     * Caboose made [to] out of [from], such as a smaller photo. Said before [to] is shown, also when nobody said anything yet: a word that comes
     * later counts for both.
     */
    suspend fun copied(ctx: Context, from: Key, to: Key) {
        if (from.hash == to.hash) return
        write(ctx) { b ->
            val a = b.rows[from.hash]; val c = b.rows[to.hash]; val now = System.currentTimeMillis()
            when {
                // A copy from before there were rows may have a word already.
                a == null && c != null -> listOf(PrivatePaper(from.hash, from.size, c.first, at = now))
                c == null -> listOfNotNull(PrivatePaper(from.hash, from.size, at = now).takeIf { a == null }, PrivatePaper(to.hash, to.size, a?.first ?: from.hash, at = now))
                b.said(c) == null && a != null && b.said(a) != null -> listOf(c.copy(first = a.first))
                else -> emptyList()
            }
        }
    }
    /** The same for [to] out of several files, such as the pages of one document: private when one of them is. */
    suspend fun copied(ctx: Context, from: List<File>, to: File) {
        if (from.size == 1) copied(ctx, key(from.single()), key(to)) else if (from.any { asks(ctx, it) }) say(ctx, listOf(key(to)), true)
    }

    suspend fun all(ctx: Context): List<PrivatePaper> = AppDb.get(ctx).privatePapers().once()
    suspend fun replace(ctx: Context, l: List<PrivatePaper>) = replace(ctx) { l }
    private suspend fun replace(ctx: Context, new: suspend (Book) -> List<PrivatePaper>) = withContext(NonCancellable + Dispatchers.IO) { writing.withLock {
        val b = book(ctx); val l = new(b); b.db.privatePapers().replace(l); book = Book(b.db, l); turn++
    } }
    /** The rows of a backup, before anything of it is on the phone, see [PaperLock.merge]. All in one write, and right also when the rest of the restore fails. */
    suspend fun merge(ctx: Context, came: List<PrivatePaper>) { settle(ctx); replace(ctx) { b ->
        val here = b.rows.values.toList()
        PaperLock.merge(here, came, if (came.none { it.word == false }) emptySet() else filed(ctx, (here + came).map { it.size }.toSet()))
    } }
    /** What the papers in the folders of this phone are known by, their files and their words, of those that are as long as one of [sizes]. */
    private suspend fun filed(ctx: Context, sizes: Set<Long>): Set<String> {
        val dao = AppDb.get(ctx).folders(); val files = dao.allFiles().map { FolderFiles.file(ctx, it) }.filter { it.length() in sizes }
        return (files.mapNotNull { f -> runCatching { hash(f) }.getOrNull() } + dao.allMails().filter { it.isPaper && it.text.isNotBlank() }.map { key(it.text) }.filter { it.size in sizes }.map { it.hash }).toSet()
    }

    /** Hashes of [files] and [texts] that match any unmarked group (`word == null` across the whole group). Used before deleting owning data. */
    suspend fun hashesOf(ctx: Context, files: Iterable<File>, texts: Iterable<String> = emptyList(), db: AppDb = AppDb.get(ctx)): Set<String> = withContext(Dispatchers.IO) {
        val rows = if (db === AppDb.get(ctx)) book(db).rows else db.privatePapers().once().associateBy { it.hash }
        if (rows.isEmpty()) return@withContext emptySet()
        val maybe = PaperLock.unneeded(rows.values.toList(), emptySet())
        if (maybe.isEmpty()) return@withContext emptySet()
        val sizes = maybe.mapNotNull { rows[it]?.size }.toSet()
        val out = HashSet<String>()
        files.forEach { f -> if (f.isFile && f.length() in sizes) runCatching { hash(f) }.getOrNull()?.let { out += it } }
        texts.forEach { t -> if (t.isNotBlank()) { val bytes = t.toByteArray(); if (bytes.size.toLong() in sizes) out += HealthBring.sha256(bytes) } }
        out
    }
    /** Hashes of live files and texts whose byte length is in [sizes], across folders (all states for Undo), chats, queue, Library and documents. */
    private suspend fun liveHashes(ctx: Context, db: AppDb, sizes: Set<Long>): Set<String> {
        if (sizes.isEmpty()) return emptySet()
        val out = HashSet<String>()
        fun addFile(f: File) { if (f.isFile && f.length() in sizes) runCatching { hash(f) }.getOrNull()?.let { out += it } }
        fun addText(t: String) { if (t.isNotBlank()) { val bytes = t.toByteArray(); if (bytes.size.toLong() in sizes) out += HealthBring.sha256(bytes) } }
        val folders = db.folders()
        folders.allFiles().forEach { addFile(FolderFiles.file(ctx, it)) }
        folders.allMails().forEach { m -> if (m.isPaper) addText(m.text) }
        val mediaDir = File(ctx.filesDir, "media")
        val audioDir = File(ctx.cacheDir, "audio")
        fun addPath(p: String) {
            if (p.startsWith("/")) addFile(File(p))
            val name = p.substringAfterLast('/')
            if (name.isNotEmpty()) { addFile(File(mediaDir, name)); addFile(File(audioDir, name)) }
        }
        db.dao().mediaMessages().forEach { m ->
            app.caboose.data.ChatFiles.of(m).forEach(::addPath)
            DocMessage.bodies(m.content).values.forEach { if (!DocMessage.blank(it)) addText(it) }
        }
        db.queue().allOnce().forEach { q ->
            (q.photoPaths + app.caboose.data.ChatFiles.texts(q.content)).forEach(::addPath)
            DocMessage.bodies(q.content).values.forEach { if (!DocMessage.blank(it)) addText(it) }
        }
        db.dao().filesOnce().forEach { addPath(it.path) }
        db.documents().withPictures().forEach { text -> DocPictures.used(text).forEach { addFile(File(mediaDir, it)) } }
        return out
    }
    /**
     * Deletes rows from groups with no user word (`word == null` across the group) and no live owner.
     * Pass [candidates] when deleting specific data so fresh rows are dropped right away; pass [before] on background sweeps to spare in-flight drafts.
     */
    suspend fun prune(ctx: Context, candidates: Set<String>? = null, before: Long? = null, db: AppDb = AppDb.get(ctx)) {
        if (candidates != null && candidates.isEmpty()) return
        withContext(NonCancellable + Dispatchers.IO) { writing.withLock {
            val shared = db === AppDb.get(ctx)
            val rows = if (shared) book(db).rows else db.privatePapers().once().associateBy { it.hash }
            if (rows.isEmpty()) return@withLock
            val maybe = PaperLock.unneeded(rows.values.toList(), emptySet(), candidates, before)
            if (maybe.isEmpty()) return@withLock
            val sizes = maybe.mapNotNull { rows[it]?.size }.toSet()
            val live = liveHashes(ctx, db, sizes)
            val drop = PaperLock.unneeded(rows.values.toList(), live, candidates, before).toList()
            if (drop.isEmpty()) return@withLock
            drop.chunked(500).forEach { db.privatePapers().drop(it) }
            if (shared) { book = Book(db, (rows - drop.toSet()).values.toList()); turn++ }
        } }
    }

    /**
     * The mails and papers of a folder that ask for the lock though the folder does not, each with the name that its row shows meanwhile: those of
     * a medical bill in Your bills, and what the person made private.
     */
    fun covered(ctx: Context, state: FolderState, files: List<FolderFile>, bills: Boolean, zone: java.time.ZoneId, today: java.time.LocalDate): Map<Long, String> {
        val said = said(ctx, state, files)
        return PaperLock.rows(state, if (bills) BillCases.medical(state, files, zone, today, said) else emptyMap(), said)
    }
}
