package app.caboose.data

import android.content.Context
import androidx.room.withTransaction
import app.caboose.agent.ResearchJob
import app.caboose.agent.Tiles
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
    private const val DAY_MS = 86_400_000L

    /** Held while rows and files change together, so that a backup or a restore never meets one without the other. */
    val lock = Mutex()

    /** Media of a message. `mediaPath` also holds tags and states, which are not paths. */
    fun of(m: Message): List<String> = listOfNotNull(m.mediaPath?.takeIf { (m.kind == "image" || m.kind == "audio") && it.startsWith("/") }) + Tiles.paths(m.tiles) + texts(m.content)
    /** The words of attached files, which the message names but does not hold. */
    private fun texts(content: String) = app.caboose.docs.DocMessage.refs(content).map { it.id }

    /** Compared by name: after a restore on another phone or profile the same file has another folder in front. */
    fun names(paths: List<String>): Set<String> = paths.map { it.substringAfterLast('/') }.toSet()

    fun used(messages: List<Message>, queued: List<QueuedMessage>, kept: List<StoredFile>): Set<String> =
        names(messages.flatMap(::of) + queued.flatMap { it.photoPaths + texts(it.content) } + kept.map { it.path })

    /** Deletes the files of [paths] that are in one of [dirs] and that nothing in [used] names. */
    fun release(paths: List<String>, dirs: List<File>, used: Set<String>): Int =
        (names(paths) - used).sumOf { n -> dirs.map { File(it, n) }.count { it.isFile && it.delete() } }

    /** Files that nothing names. One younger than a day is left alone: its row may still be on the way. */
    fun orphans(dir: File, used: Set<String>, now: Long): List<File> =
        dir.listFiles().orEmpty().filter { it.isFile && it.name !in used && now - it.lastModified() > DAY_MS }

    private fun dirs(ctx: Context) = listOf(File(ctx.filesDir, "media"), File(ctx.cacheDir, "audio"))

    private suspend fun used(db: AppDb) = used(db.dao().mediaMessages(), db.queue().allOnce(), db.dao().filesOnce()) + db.documents().withPictures().flatMap(app.caboose.documents.DocPictures::used)

    /** Deletes a saved chat with all that is only its own: messages, waiting messages, research jobs and files. */
    suspend fun deleteChat(ctx: Context, db: AppDb, id: String) = withContext(Dispatchers.IO + NonCancellable) {
        lock.withLock {
            val dao = db.dao()
            val msgs = dao.messagesOnce(id)
            msgs.filter { it.kind == ResearchJob.KIND }.forEach { ResearchWorker.cancel(ctx, it.id) }
            val paths = msgs.flatMap(::of) + db.queue().allOnce().filter { it.conversationId == id }.flatMap { it.photoPaths + texts(it.content) }
            db.withTransaction { dao.deleteMessages(id); db.documents().deleteOf(id); dao.deleteConversation(id) }
            app.caboose.agent.Sensor.PrefsMemo(ctx).forget(id)
            release(paths, dirs(ctx), used(db))
        }
    }

    /** Deletes one message, the job it stands for and the files only it used. */
    suspend fun deleteMessage(ctx: Context, db: AppDb, m: Message) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (m.kind == ResearchJob.KIND) ResearchWorker.cancel(ctx, m.id)
            db.dao().deleteMessage(m.id)
            release(of(m), dirs(ctx), used(db))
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
            dirs(ctx).flatMap { orphans(it, used, now) }.forEach { it.delete() }
        }
    }
}
