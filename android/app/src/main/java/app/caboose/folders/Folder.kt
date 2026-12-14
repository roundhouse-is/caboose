package app.caboose.folders

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/** One page for one matter, such as a repair. The text of its mails is copied, so it can be read without a connection and after a mail is gone. */
@Entity(tableName = "folders")
data class Folder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val state: String = OFFER,
    val createdAt: Long,
    /** When the mailbox was last looked at for it. */
    val checkedAt: Long = 0,
    /** The sentences on top as the model wrote them from the entries. Blank when the app has to write them, see [FolderState.own]. */
    val said: String = "",
) {
    companion object {
        /** On a card in a chat, and nobody has said yes yet. */
        const val OFFER = "offer"
        const val KEPT = "kept"
        /** Deleted on its page, where it can still be undone. */
        const val REMOVED = "removed"
    }
}

/** A copy of one mail. [place] says whether it belongs: [IN], [WAITS] for the person with [why], or [OUT]. */
@Entity(tableName = "folder_mails", indices = [Index("folderId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class FolderMail(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long = 0,
    val account: String, val box: String, val uid: Long,
    val messageId: String = "",
    /** The Message-IDs that it answers, with a space between them. */
    val refs: String = "",
    val sender: String, val senderName: String = "", val subject: String, val at: Long, val text: String,
    /** The hosts of its links, with a space between them. No link is ever followed. */
    val hosts: String = "",
    /** The person wrote it. */
    val own: Boolean = false,
    val newsletter: Boolean = false,
    /** The provider says that the sender is not who the mail names. */
    val failed: Boolean = false,
    /** What the model said: yes, no or unsure. Blank when it was not asked. */
    val fits: String = "",
    /** The case or order number it is about. It stands in the mail. */
    val number: String = "",
    val place: String = WAITS,
    val why: String = "",
    /** The person decided [place], so no rule changes it. */
    val byPerson: Boolean = false,
    /** When its entries were made, 0 for not yet. */
    val readAt: Long = 0,
) {
    companion object { const val IN = "in"; const val WAITS = "waits"; const val OUT = "out" }
}

/**
 * One thing that is known, with the sentence it comes from. Everything on the page is drawn from these. [source] says what kind of thing
 * [sourceId] is, and [at] is the time of that source, which alone decides what is newer.
 */
@Entity(tableName = "folder_entries", indices = [Index("folderId")],
    foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class FolderEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long = 0,
    /** event, deadline, appointment, step, number, person or money. */
    val kind: String,
    val label: String = "",
    val words: String = "",
    /** A day or time as 2027-01-11 or 2027-01-11T10:30, an amount as 89.00 EUR, or the number or name itself. */
    val value: String = "",
    /** person or them: whose step it is. */
    val who: String = "",
    /** The last day of a step. */
    val due: String = "",
    val quote: String,
    val source: String = MAIL,
    val sourceId: Long,
    val at: Long,
    /** Blank, [COMPARE] when it does not agree with its sentence, or [NEW] when a stranger could have asked for it. */
    val doubt: String = "",
    /** The person looked at a doubtful one and said that it is right. */
    val confirmed: Boolean = false,
    /** The entry that holds in place of this one. */
    val replacedBy: Long? = null,
) {
    /** True when the page and the sentences may rest on it. */
    val sure get() = doubt.isEmpty() || confirmed
    val current get() = sure && replacedBy == null

    companion object { const val MAIL = "mail"; const val COMPARE = "compare"; const val NEW = "new" }
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders WHERE state = 'kept' ORDER BY createdAt DESC") fun kept(): Flow<List<Folder>>
    @Query("SELECT * FROM folders WHERE state = 'kept'") suspend fun keptOnce(): List<Folder>
    @Query("SELECT * FROM folders WHERE id = :id") fun flow(id: Long): Flow<Folder?>
    @Query("SELECT * FROM folders WHERE id = :id") suspend fun one(id: Long): Folder?
    @Query("SELECT * FROM folder_mails WHERE folderId = :id ORDER BY at DESC, id DESC") fun mails(id: Long): Flow<List<FolderMail>>
    @Query("SELECT * FROM folder_mails WHERE folderId = :id ORDER BY at DESC, id DESC") suspend fun mailsOnce(id: Long): List<FolderMail>
    @Query("SELECT * FROM folder_entries WHERE folderId = :id ORDER BY at DESC, id DESC") fun entries(id: Long): Flow<List<FolderEntry>>
    @Query("SELECT * FROM folder_entries WHERE folderId = :id ORDER BY at DESC, id DESC") suspend fun entriesOnce(id: Long): List<FolderEntry>
    @Insert suspend fun insert(f: Folder): Long
    @Insert suspend fun insertMails(l: List<FolderMail>)
    @Insert suspend fun insertEntries(l: List<FolderEntry>)
    @Update suspend fun updateMails(l: List<FolderMail>)
    @Update suspend fun updateEntries(l: List<FolderEntry>)
    @Query("UPDATE folders SET state = :state WHERE id = :id") suspend fun setState(id: Long, state: String)
    @Query("UPDATE folders SET said = :said WHERE id = :id") suspend fun setSaid(id: Long, said: String)
    @Query("UPDATE folder_entries SET confirmed = 1 WHERE id = :entry") suspend fun confirm(entry: Long)
    @Query("DELETE FROM folders WHERE id = :id AND state = 'removed'") suspend fun purge(id: Long)
    /** What was deleted before the app ended, and cards that nobody said yes to since [before]. */
    @Query("DELETE FROM folders WHERE state = 'removed' OR (state = 'offer' AND createdAt < :before)") suspend fun sweep(before: Long)
}

internal val MIGRATION_13_14 = listOf(
    "CREATE TABLE IF NOT EXISTS `folders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `state` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `checkedAt` INTEGER NOT NULL, `said` TEXT NOT NULL)",
    "CREATE TABLE IF NOT EXISTS `folder_mails` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `account` TEXT NOT NULL, `box` TEXT NOT NULL, `uid` INTEGER NOT NULL, `messageId` TEXT NOT NULL, `refs` TEXT NOT NULL, `sender` TEXT NOT NULL, `senderName` TEXT NOT NULL, `subject` TEXT NOT NULL, `at` INTEGER NOT NULL, `text` TEXT NOT NULL, `hosts` TEXT NOT NULL, `own` INTEGER NOT NULL, `newsletter` INTEGER NOT NULL, `failed` INTEGER NOT NULL, `fits` TEXT NOT NULL, `number` TEXT NOT NULL, `place` TEXT NOT NULL, `why` TEXT NOT NULL, `byPerson` INTEGER NOT NULL, `readAt` INTEGER NOT NULL, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_folder_mails_folderId` ON `folder_mails` (`folderId`)",
    "CREATE TABLE IF NOT EXISTS `folder_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `label` TEXT NOT NULL, `words` TEXT NOT NULL, `value` TEXT NOT NULL, `who` TEXT NOT NULL, `due` TEXT NOT NULL, `quote` TEXT NOT NULL, `source` TEXT NOT NULL, `sourceId` INTEGER NOT NULL, `at` INTEGER NOT NULL, `doubt` TEXT NOT NULL, `confirmed` INTEGER NOT NULL, `replacedBy` INTEGER, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_folder_entries_folderId` ON `folder_entries` (`folderId`)",
)
