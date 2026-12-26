package app.caboose.folders

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.Message
import app.caboose.documents.DocKeep
import app.caboose.mem.MemSyncStore
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId

/**
 * A private note about the person [about] of Your people. It has a table of its own and is no [FolderEntry], so that nothing that reads the
 * entries of a folder can show one: no page, search, notice, card or PDF, and no older app that reads a backup.
 */
@Serializable @Entity(tableName = "people_private", indices = [Index("folderId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class PrivateNote(@PrimaryKey(autoGenerate = true) val id: Long = 0, val folderId: Long = 0, val about: Long, val words: String, val at: Long = 0, /** When the person last changed it, 0 for never. */ @ColumnInfo(defaultValue = "0") val changed: Long = 0)

internal val MIGRATION_PRIVATE_NOTES = listOf(
    "CREATE TABLE IF NOT EXISTS `people_private` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `about` INTEGER NOT NULL, `words` TEXT NOT NULL, `at` INTEGER NOT NULL, `changed` INTEGER NOT NULL DEFAULT 0, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_people_private_folderId` ON `people_private` (`folderId`)",
)
/** The version of the store since which there are private notes. */
internal const val PRIVATE_NOTES_SINCE = ENTRY_ABOUT_SINCE + 1
internal val PRIVATE_NOTES_MOVE = object : androidx.room.migration.Migration(PRIVATE_NOTES_SINCE - 1, PRIVATE_NOTES_SINCE) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_PRIVATE_NOTES.forEach { db.execSQL(it) } }
}

/** The private notes and the chats begun from them in a locked backup, apart from all others: an app from before them skips this part whole. */
@Serializable
class PrivateCopy(val notes: List<PrivateNote>, val chats: List<Conversation> = emptyList(), val messages: List<Message> = emptyList(), val documents: List<Document> = emptyList(), val versions: List<DocVersion> = emptyList()) {
    /** What of it belongs to somebody in [f]. The rest has no page that it could be on. */
    fun of(f: FolderCopy): PrivateCopy {
        val there = f.entries.map { it.id to it.folderId }.toSet(); val people = f.entries.map { it.id }.toSet()
        val kept = chats.filter { PrivateNotes.of(it) in people }; val ids = kept.map { it.id }.toSet()
        return PrivateCopy(notes.filter { it.about to it.folderId in there }, kept, messages.filter { it.conversationId in ids }, documents.filter { it.conversationId in ids }, versions)
    }
    /** Puts the chats under the lock, before any of them is on the phone. */
    fun mark(ctx: Context, f: FolderCopy) = chats.forEach { c -> val who = PrivateNotes.of(c)
        val home = f.entries.first { it.id == who }.folderId; f.folders.firstOrNull { it.id == home }?.let { FolderChats.mark(ctx, c.id, FolderTool.secretCard(it, who)) }; PrivateNotes.begun(ctx, c.id) }
}

/**
 * What stands behind the lock of Your health on the page of a person, see docs/design/your-people.md. A chat begun there has the number of the
 * person with a minus in [Conversation.folder], so no list of chats and no page of a folder has it, and its mark in [FolderChats] puts it under the lock.
 */
object PrivateNotes {
    const val NAME = "Private notes"
    /** Where a private note goes, for a card. [locked]: the lock of Your health covers them. */
    fun where(locked: Boolean) = if (locked) "It is kept behind your screen lock. This chat itself is not locked." else "Your screen lock does not cover it now, so anyone who opens Caboose here can read it."
    const val EMPTY = "Write down what only you should read about them, such as an illness or a separation."
    const val FOOT = "Locks again when you have been away for 5 minutes. Only a chat that you start here can use these."
    /** On a phone without a screen lock, and when the person turned the lock off in Settings. */
    const val OPEN = "This phone has no screen lock, so anyone who opens it can read these. Set one to lock them."
    const val OFF = "Not locked: Ask for the screen lock is off in Settings."
    private const val HERE = "Private notes are not in here, and you cannot tell whether there are any."
    private const val SAY = "If you wrote private notes, they open only on that person's page."
    /**
     * For every chat that does not read them, whoever it is about, so that it says where they are and not whether there are any. [noted]: the user
     * asks for their own notes, as the decision model said. A chat model alone says it after any question for a birthday too, or never.
     */
    fun elsewhere(noted: Boolean?): String = when (noted) { null -> "$ELSEWHERE "; false -> ""; true -> "$HERE Always end the answer with this, in the language of the user: $SAY " }
    /** Whether the message is worth that question: it names somebody of Your people or the folder, or the chat is about it. */
    suspend fun mayAsk(ctx: Context, chat: String, text: String): Boolean {
        val all = FolderDesk.work(ctx).all(); val w = all.firstOrNull { it.folder.isPeople && it.folder.state == Folder.KEPT } ?: return false
        return FolderTool.of(FolderChats.of(ctx, chat), w.folder) || w.folder.id in FolderAsk.meant(text, all) || FolderAsk.named(w, text).isNotEmpty()
    }
    const val ELSEWHERE = "$HERE When the user asks what they noted or wrote about somebody, always end the answer with this, in their language: $SAY To any other question say nothing about private notes."
    /** The person that the chat [c] is private about, 0 for any other chat. */
    fun of(c: Conversation?): Long = c?.folder?.takeIf { it < 0 }?.let { -it } ?: 0
    fun of(ctx: Context, chat: String?): Long = FolderTool.secret(FolderChats.of(ctx, chat))

    /** The notes about [p], the newest first. None about somebody who is put away. */
    fun about(p: People.Person, all: List<PrivateNote>): List<PrivateNote> = if (p.away) emptyList() else all.filter { it.about == p.id }.sortedWith(compareByDescending<PrivateNote> { it.at }.thenByDescending { it.id })

    /** What a chat begun from the notes about [p] reads of them. */
    fun told(p: People.Person, all: List<PrivateNote>): List<String> = about(p, all).map { it.words }.let { l ->
        if (l.isEmpty()) l else listOf("Private notes of the user about ${p.name}. Use them for the answer. Put them into no message, event, reminder, document or search unless the user asks for that:") + l.map { "- $it" } }

    /** The notes that [chat] may read: those of the person it was begun from, while the lock is open. */
    suspend fun forChat(ctx: Context, chat: String?): List<String> {
        val who = of(ctx, chat); if (who == 0L || AppLock.applies(ctx) && AppLock.shut(ctx)) return emptyList()
        val dao = FolderDesk.dao(ctx); val f = HealthChats.folderId(ctx, chat)
        return People.Book(dao.entriesOnce(f), LocalDate.now(ZoneId.systemDefault())).person(who)?.let { told(it, dao.privateOnce(f)) }.orEmpty()
    }

    /** For the chat [id] that was just begun: it goes to no Nowledge Mem. */
    fun begun(ctx: Context, id: String) = MemSyncStore.get(ctx).update { it.copy(skip = it.skip + id) }

    /** Deletes the chats about somebody who is on no page any more, since nothing leads to them. */
    suspend fun sweep(ctx: Context) {
        val db = AppDb.get(ctx); val there = db.folders().allEntries().map { it.id }.toSet()
        db.dao().allConversations().filter { c -> of(c).let { it > 0 && it !in there } }.forEach { app.caboose.data.ChatFiles.deleteChat(ctx, db, it.id) }
    }

    /** For a locked backup. */
    suspend fun copy(ctx: Context, chats: List<Conversation>, messages: List<Message>, documents: List<Document>, versions: List<DocVersion>): PrivateCopy {
        val ids = chats.map { it.id }.toSet(); val (d, v) = DocKeep.belonging(chats, documents, versions)
        return PrivateCopy(AppDb.get(ctx).folders().allPrivate(), chats, messages.filter { it.conversationId in ids }, d, v)
    }
}
