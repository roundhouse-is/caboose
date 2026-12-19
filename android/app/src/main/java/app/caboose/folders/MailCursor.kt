package app.caboose.folders

import androidx.room.*
import app.caboose.mail.ReadPlan
import kotlinx.serialization.Serializable

/** What a mailbox has done for one folder: its window, UIDs still to fetch, the oldest UID done, the cause and the time of the next try. */
@Serializable @Entity(tableName = "mail_reads", primaryKeys = ["folderId", "boxId"])
data class MailCursor(
    val folderId: Long,
    val boxId: String,
    val since: String = "",
    val uidValidity: Long = 0,
    /** UIDs left to fetch, newest first, with a comma between them. */
    val pending: String = "",
    val oldestDone: Long = 0,
    val cause: String = "",
    val nextAt: Long = 0,
    val failures: Int = 0,
) {
    fun pendingUids(): List<Long> = pending.split(',').mapNotNull { it.trim().toLongOrNull() }
    fun planCursor() = ReadPlan.Cursor(since, uidValidity, pendingUids(), oldestDone)
    fun causeOrNull(): ReadCause? = cause.takeIf { it.isNotBlank() }?.let { runCatching { ReadCause.fromWire(it) }.getOrNull() }

    companion object {
        fun of(folderId: Long, boxId: String, cursor: ReadPlan.Cursor, cause: ReadCause? = null, nextAt: Long = 0, failures: Int = 0) = MailCursor(
            folderId = folderId, boxId = boxId, since = cursor.since, uidValidity = cursor.uidValidity,
            pending = cursor.pending.joinToString(","), oldestDone = cursor.oldestDone,
            cause = cause?.wire.orEmpty(), nextAt = nextAt, failures = failures,
        )
    }
}

@Dao
interface MailReadDao {
    @Query("SELECT * FROM mail_reads WHERE folderId = :folderId AND boxId = :boxId") suspend fun one(folderId: Long, boxId: String): MailCursor?
    @Query("SELECT * FROM mail_reads WHERE folderId = :folderId") suspend fun all(folderId: Long): List<MailCursor>
    @Query("SELECT * FROM mail_reads") suspend fun every(): List<MailCursor>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(c: MailCursor)
    @Query("DELETE FROM mail_reads WHERE folderId = :folderId") suspend fun dropFolder(folderId: Long)
    @Query("DELETE FROM mail_reads") suspend fun clear()
}

internal val MIGRATION_27_28 = listOf(
    "CREATE TABLE IF NOT EXISTS `mail_reads` (`folderId` INTEGER NOT NULL, `boxId` TEXT NOT NULL, `since` TEXT NOT NULL, `uidValidity` INTEGER NOT NULL, `pending` TEXT NOT NULL, `oldestDone` INTEGER NOT NULL, `cause` TEXT NOT NULL, `nextAt` INTEGER NOT NULL, `failures` INTEGER NOT NULL, PRIMARY KEY(`folderId`, `boxId`))",
)
