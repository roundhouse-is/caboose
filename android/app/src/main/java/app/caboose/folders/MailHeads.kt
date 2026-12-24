package app.caboose.folders

import androidx.room.*

/** How far the look over a mailbox came for Your bills. [doneAt] is the look that finished the span, 0 when none did yet, and [open] says that a look began since and did not get to its end. */
@Entity(tableName = "mail_spans", primaryKeys = ["folderId", "boxId"], foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class MailBoxSpan(val folderId: Long, val boxId: String, val uidValidity: Long = 0, val doneAt: Long = 0, val open: Boolean = true, /** Headers that a look still had to fetch when it stopped. */ val left: Int = 0, /** How often the mailbox numbered its mails anew since a span was finished. */ val moved: Int = 0) {
    val finished get() = doneAt > 0 && !open
}

/**
 * The head of one mail of the span. [listed] says it came with a list header, a fact for the model and no reason to leave it out. [asked] when
 * its subject was shown to the model as one of its sender. [done] when it was judged, or has nothing to judge: then it keeps no words.
 */
@Entity(tableName = "mail_heads", primaryKeys = ["folderId", "boxId", "uid"], foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class MailHead(val folderId: Long, val boxId: String, val uid: Long, val sender: String, val name: String, val subject: String, val at: Long, val listed: Boolean = false, val done: Boolean = false, val asked: Boolean = false) {
    /** True while the mail has to be judged by itself. A no about its sender holds for it only when its own subject was shown. */
    fun open(chance: Double?): Boolean = !done && !(asked && chance != null && chance < BillMail.SENDER_MAYBE)
    fun bare() = copy(done = true, sender = "", name = "", subject = "")
}

/** What the model said of a sender: the last [chance] that bills or payment notes come from there. Kept while a span is looked through. */
@Entity(tableName = "mail_senders", primaryKeys = ["folderId", "sender"], foreignKeys = [ForeignKey(entity = Folder::class, parentColumns = ["id"], childColumns = ["folderId"], onDelete = ForeignKey.CASCADE)])
data class MailSenderSaid(val folderId: Long, val sender: String, val chance: Double)

/** What the look of Your bills keeps between its steps. It goes with its folder, also when a backup takes the place of all folders, so the span is looked at again then. */
@Dao
interface MailHeadDao {
    @Query("SELECT * FROM mail_spans WHERE folderId = :folder") suspend fun spans(folder: Long): List<MailBoxSpan>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSpan(s: MailBoxSpan)
    @Query("SELECT * FROM mail_heads WHERE folderId = :folder") suspend fun heads(folder: Long): List<MailHead>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putHeads(l: List<MailHead>)
    @Query("UPDATE mail_heads SET done = 1, sender = '', name = '', subject = '' WHERE folderId = :folder AND boxId = :box AND uid IN (:uids)") suspend fun judged(folder: Long, box: String, uids: List<Long>)
    @Query("UPDATE mail_heads SET asked = 1, name = '', subject = '' WHERE folderId = :folder AND boxId = :box AND uid IN (:uids)") suspend fun asked(folder: Long, box: String, uids: List<Long>)
    /** The span of [box] is done: no words of its mails are needed any more. */
    @Query("UPDATE mail_heads SET done = 1, sender = '', name = '', subject = '' WHERE folderId = :folder AND boxId = :box AND done = 0") suspend fun close(folder: Long, box: String)
    @Query("DELETE FROM mail_heads WHERE folderId = :folder AND boxId = :box") suspend fun dropHeads(folder: Long, box: String)
    @Query("SELECT * FROM mail_senders WHERE folderId = :folder") suspend fun senders(folder: Long): List<MailSenderSaid>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSenders(l: List<MailSenderSaid>)
    @Query("DELETE FROM mail_senders WHERE folderId = :folder AND sender IN (:senders)") suspend fun dropSenders(folder: Long, senders: List<String>)
}

/** The same without a database: it lasts as long as its [FolderWork]. */
class HeadsInMemory : MailHeadDao {
    private val spans = LinkedHashMap<Pair<Long, String>, MailBoxSpan>(); private val heads = LinkedHashMap<Triple<Long, String, Long>, MailHead>(); private val said = LinkedHashMap<Pair<Long, String>, MailSenderSaid>()
    override suspend fun spans(folder: Long) = synchronized(this) { spans.values.filter { it.folderId == folder } }
    override suspend fun putSpan(s: MailBoxSpan) = synchronized(this) { spans[s.folderId to s.boxId] = s }
    override suspend fun heads(folder: Long) = synchronized(this) { heads.values.filter { it.folderId == folder } }
    override suspend fun putHeads(l: List<MailHead>) = synchronized(this) { l.forEach { heads[Triple(it.folderId, it.boxId, it.uid)] = it } }
    override suspend fun judged(folder: Long, box: String, uids: List<Long>) = synchronized(this) { uids.forEach { u -> heads.computeIfPresent(Triple(folder, box, u)) { _, h -> h.bare() } } }
    override suspend fun asked(folder: Long, box: String, uids: List<Long>) = synchronized(this) { uids.forEach { u -> heads.computeIfPresent(Triple(folder, box, u)) { _, h -> h.copy(asked = true, name = "", subject = "") } } }
    override suspend fun close(folder: Long, box: String) = synchronized(this) { heads.replaceAll { k, h -> if (k.first == folder && k.second == box) h.bare() else h } }
    override suspend fun dropHeads(folder: Long, box: String) = synchronized(this) { heads.keys.removeAll { it.first == folder && it.second == box }; Unit }
    override suspend fun senders(folder: Long) = synchronized(this) { said.values.filter { it.folderId == folder } }
    override suspend fun putSenders(l: List<MailSenderSaid>) = synchronized(this) { l.forEach { said[it.folderId to it.sender] = it } }
    override suspend fun dropSenders(folder: Long, senders: List<String>) = synchronized(this) { senders.forEach { said.remove(folder to it) } }
}

internal val MIGRATION_44_45 = listOf(
    "ALTER TABLE `folder_mails` ADD COLUMN `codes` TEXT NOT NULL DEFAULT ''",
    "CREATE TABLE IF NOT EXISTS `mail_spans` (`folderId` INTEGER NOT NULL, `boxId` TEXT NOT NULL, `uidValidity` INTEGER NOT NULL, `doneAt` INTEGER NOT NULL, `open` INTEGER NOT NULL, `left` INTEGER NOT NULL, `moved` INTEGER NOT NULL, PRIMARY KEY(`folderId`, `boxId`), FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE IF NOT EXISTS `mail_heads` (`folderId` INTEGER NOT NULL, `boxId` TEXT NOT NULL, `uid` INTEGER NOT NULL, `sender` TEXT NOT NULL, `name` TEXT NOT NULL, `subject` TEXT NOT NULL, `at` INTEGER NOT NULL, `listed` INTEGER NOT NULL, `done` INTEGER NOT NULL, `asked` INTEGER NOT NULL, PRIMARY KEY(`folderId`, `boxId`, `uid`), FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE TABLE IF NOT EXISTS `mail_senders` (`folderId` INTEGER NOT NULL, `sender` TEXT NOT NULL, `chance` REAL NOT NULL, PRIMARY KEY(`folderId`, `sender`), FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
)
