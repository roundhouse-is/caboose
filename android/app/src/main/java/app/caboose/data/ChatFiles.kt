package app.caboose.data

import android.content.Context
import androidx.room.withTransaction
import app.caboose.agent.ResearchJob
import app.caboose.agent.Tiles
import app.caboose.scan.LibraryRead
import app.caboose.work.ResearchWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The pictures and clips that belong to saved chats. The rows in the database say what is in use, and a file goes only
 * when no chat, no waiting message and no entry in Library names it.
 */
object ChatFiles {
    internal const val DAY_MS = 86_400_000L
    /** In `Message.mediaPath` once a person deleted the picture or the clip. */
    const val DELETED = "deleted"

    /** Held while rows and files change together, so that a backup or a restore never meets one without the other. */
    val lock = Mutex()

    /** Media of a message. `mediaPath` also holds tags and states, which are not paths. */
    fun of(m: Message): List<String> = listOfNotNull(m.mediaPath?.takeIf { (m.kind == "image" || m.kind == "audio") && it.startsWith("/") }) +
        listOfNotNull(m.mediaPath?.takeIf { m.kind == "audio" && it.startsWith("/") }?.let { app.caboose.audio.AudioStore.making(it).path }?.takeIf { it != m.mediaPath }) + Tiles.paths(m.tiles) + texts(m.content) + app.caboose.bills.BillNote.files(m) + app.caboose.letters.LetterNote.files(m) + app.caboose.forms.FormNote.files(m)
    /** The words of attached files, which the message names but does not hold, and the PDF that stays beside them while pages are unread. */
    fun texts(content: String): List<String> = app.caboose.docs.DocMessage.refs(content).flatMap { withScan(it.id) }
    private fun withScan(path: String) = listOf(path, app.caboose.docs.DocScan.pdf(path))

    /** Compared by name: after a restore on another phone or profile the same file has another folder in front. */
    fun names(paths: List<String>): Set<String> = paths.map { it.substringAfterLast('/') }.flatMap { listOf(it, LibraryRead.words(it)) }.toSet()

    fun used(messages: List<Message>, queued: List<QueuedMessage>, kept: List<StoredFile>): Set<String> =
        names(messages.flatMap(::of) + queued.flatMap { it.photoPaths + texts(it.content) } + kept.map { it.path })

    /** Deletes the files of [paths] that are in one of [dirs] and that nothing in [used] names. */
    fun release(paths: List<String>, dirs: List<File>, used: Set<String>): Int =
        (names(paths) - used).sumOf { n -> dirs.map { File(it, n) }.count { it.isFile && it.delete() } }

    /** Files that nothing names. One younger than a day is left alone: its row may still be on the way. */
    fun orphans(dir: File, used: Set<String>, now: Long): List<File> =
        dir.listFiles().orEmpty().filter { it.isFile && it.name !in used && now - it.lastModified() > DAY_MS }

    private fun dirs(ctx: Context) = listOf(File(ctx.filesDir, "media"), File(ctx.cacheDir, "audio"))

    private fun resolveFiles(ctx: Context, paths: List<String>): List<File> {
        val ds = dirs(ctx)
        return paths.flatMap { p ->
            val name = p.substringAfterLast('/')
            listOfNotNull(File(p).takeIf { p.startsWith("/") }) + if (name.isEmpty()) emptyList() else ds.map { File(it, name) }
        }.distinct()
    }

    private suspend fun folderNames(db: AppDb): Set<String> = db.folders().allFiles().map { "${it.id}.${app.caboose.folders.FolderFiles.end(it)}" }.toSet()

    private suspend fun used(db: AppDb) = used(db.dao().mediaMessages(), db.queue().allOnce(), db.dao().filesOnce()) + db.documents().withPictures().flatMap(app.caboose.documents.DocPictures::used) + folderNames(db)

    /** Deletes a saved chat with all that is only its own: messages, waiting messages, research jobs and files. */
    suspend fun deleteChat(ctx: Context, db: AppDb, id: String) = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            val dao = db.dao()
            val msgs = dao.messagesOnce(id)
            msgs.filter { it.kind == ResearchJob.KIND }.forEach { ResearchWorker.cancel(ctx, it.id) }
            val queued = db.queue().allOnce().filter { it.conversationId == id }
            val paths = msgs.flatMap(::of) + queued.flatMap { it.photoPaths + texts(it.content) }
            val bodyTexts = (msgs.map { it.content } + queued.map { it.content }).flatMap { app.caboose.docs.DocMessage.bodies(it).values }
            val candidates = app.caboose.folders.PrivatePapers.hashesOf(ctx, resolveFiles(ctx, paths), bodyTexts, db)
            // The reminder of a bill that is paid said nothing any more, and it would speak again without its card.
            val bells = msgs.mapNotNull { app.caboose.bills.BillNote.of(it)?.reminder }.filter { it > 0L }.let { l -> if (l.isEmpty()) emptySet() else l.toSet() intersect app.caboose.folders.BillPaid.quiet(db) }
            db.withTransaction { dao.deleteMessages(id); db.documents().deleteOf(id); db.bills().deleteOf(id); db.workSteps().forget(id); dao.deleteConversation(id) }
            app.caboose.letters.LetterKeep.forget(ctx, msgs); bells.forEach { app.caboose.remind.Reminders.done(ctx, it) }
            app.caboose.agent.Sensor.PrefsMemo(ctx).forget(id); app.caboose.computer.ComputerTools.forget(ctx, id)
            app.caboose.folders.FolderChats.forget(ctx, id); app.caboose.folders.FolderOffers.done(ctx, id)
            release(paths, dirs(ctx), used(db))
            app.caboose.folders.PrivatePapers.prune(ctx, candidates, db = db)
        }
    }

    /** [m] without the file at [path]. The message stays, and the thread has a line in the place of the file. */
    fun without(m: Message, path: String): Message {
        val name = path.substringAfterLast('/')
        fun same(p: String?) = p?.startsWith("/") == true && p.substringAfterLast('/') == name
        return m.copy(mediaPath = if (same(m.mediaPath)) DELETED else m.mediaPath, content = app.caboose.docs.DocMessage.without(m.content, name),
            tiles = if (Tiles.paths(m.tiles).any(::same)) Tiles.encode(Tiles.decode(m.tiles).map { if (same(it.path)) app.caboose.agent.Tile(app.caboose.agent.Tile.DELETED) else it }) else m.tiles)
    }

    /** Deletes pictures, clips and files out of their messages. What a person deletes goes even when a document still shows it. */
    suspend fun delete(ctx: Context, db: AppDb, items: List<MediaItem>) = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            val dao = db.dao()
            val paths = items.flatMap { if (it.isText) withScan(it.path) else listOf(it.path) }
            val bodyTexts = items.filter { it.message != 0L && it.isText }.map { it.message }.distinct().mapNotNull { dao.message(it) }.flatMap { app.caboose.docs.DocMessage.bodies(it.content).values }
            val candidates = app.caboose.folders.PrivatePapers.hashesOf(ctx, resolveFiles(ctx, paths), bodyTexts, db)
            db.withTransaction {
                for (i in items) {
                    if (i.message == 0L) { dao.deleteFile(i.key.drop(1).toLong()); continue }
                    dao.message(i.message)?.let { dao.update(without(it, i.path)) }
                    if (i.isText) { forget(db, i.chat, i.name); db.meanings().drop(i.key) }
                }
            }
            release(paths, dirs(ctx), used(db))
            app.caboose.folders.PrivatePapers.prune(ctx, candidates, db = db)
        }
    }

    /** Deletes a document and what the chat would send of it again. A report from before there were documents is cut to its first paragraph. */
    suspend fun deleteDocument(db: AppDb, id: Long) = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock { db.withTransaction {
            val d = db.documents().one(id) ?: return@withTransaction
            db.dao().messagesOnce(d.conversationId).firstOrNull { app.caboose.documents.Reports.of(it, listOf(d)) != null }?.let { db.dao().update(it.copy(content = app.caboose.documents.Reports.lead(it.content))) }
            db.documents().delete(id)
            forget(db, d.conversationId, d.name)
        } }
    }
    private suspend fun forget(db: AppDb, chat: String, name: String) = db.turns().of(chat).forEach { l -> app.caboose.agent.KeptTurn.without(l, name)?.let { db.turns().put(it) } }

    /** Deletes one message, the job it stands for and the files only it used. */
    suspend fun deleteMessage(ctx: Context, db: AppDb, m: Message) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (m.kind == ResearchJob.KIND) ResearchWorker.cancel(ctx, m.id)
            val paths = of(m)
            val bodyTexts = app.caboose.docs.DocMessage.bodies(m.content).values
            val candidates = app.caboose.folders.PrivatePapers.hashesOf(ctx, resolveFiles(ctx, paths), bodyTexts, db)
            db.dao().deleteMessage(m.id)
            // The numbers of a question cover its answers too. They are made again without this one.
            db.meanings().dropOf(m.conversationId)
            release(paths, dirs(ctx), used(db))
            app.caboose.folders.PrivatePapers.prune(ctx, candidates, db = db)
        }
    }

    /** Run at app start. Clears what chats deleted by earlier versions, or cut off by the app closing, left behind. */
    suspend fun sweep(ctx: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            val db = AppDb.get(ctx)
            db.dao().deleteStrayMessages()
            // A list that cannot be read may name any file, so then nothing is cleared.
            if (!db.dao().mediaMessages().all { Tiles.readable(it.tiles) }) return@withLock
            val used = used(db); val now = System.currentTimeMillis()
            val orphanFiles = dirs(ctx).flatMap { orphans(it, used, now) }
            val orphanHashes = app.caboose.folders.PrivatePapers.hashesOf(ctx, orphanFiles, db = db)
            orphanFiles.forEach { it.delete() }
            app.caboose.folders.PrivatePapers.prune(ctx, orphanHashes, db = db)
            app.caboose.folders.PrivatePapers.prune(ctx, before = now - DAY_MS, db = db)
        }
    }
}
