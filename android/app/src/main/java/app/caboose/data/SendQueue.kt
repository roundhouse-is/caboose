package app.caboose.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * A message typed while the gateway could not be reached. It is not part of the thread until it is sent, so it never
 * reaches a replay or a summary. It goes with its chat: deleting the chat, or a restore that replaces every chat, deletes it.
 */
@Entity(
    tableName = "send_queue",
    foreignKeys = [ForeignKey(entity = Conversation::class, parentColumns = ["id"], childColumns = ["conversationId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("conversationId")],
)
data class QueuedMessage(
    /** Also the order. A message that goes back to the queue keeps its id, and so its place. */
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val content: String,
    /** Paths of the attached photos, one per line. They are copied into app storage when queued, because a picked address stops working after a restart. */
    val photos: String = "",
    /** The same tag the sent message carries: a mode, or the card it answers. */
    val ref: String? = null,
    val typedAt: Long,
    /** The user said to send it although it is old. */
    val agreed: Boolean = false,
) {
    val photoPaths: List<String> get() = photos.lines().filter { it.isNotBlank() }
}

@Dao
interface QueueDao {
    @Query("SELECT * FROM send_queue ORDER BY id") fun all(): Flow<List<QueuedMessage>>
    @Query("SELECT * FROM send_queue ORDER BY id") suspend fun allOnce(): List<QueuedMessage>
    @Query("SELECT * FROM send_queue ORDER BY id LIMIT 1") suspend fun first(): QueuedMessage?
    @Query("SELECT * FROM send_queue WHERE id = :id") suspend fun byId(id: Long): QueuedMessage?
    @Query("SELECT COUNT(*) FROM send_queue WHERE conversationId = :id") suspend fun countIn(id: String): Int
    @Insert suspend fun insert(q: QueuedMessage): Long
    /** 0 when the message was already sent or cancelled. */
    @Query("DELETE FROM send_queue WHERE id = :id") suspend fun delete(id: Long): Int
    @Query("UPDATE send_queue SET content = :content WHERE id = :id") suspend fun edit(id: Long, content: String)
    @Query("UPDATE send_queue SET agreed = 1 WHERE id = :id") suspend fun agree(id: Long)
}

/** The 4 to 5 migration. Matches what Room generates for [QueuedMessage] and [Message.tiles]. */
val MIGRATION_4_5 = listOf(
    "CREATE TABLE IF NOT EXISTS `send_queue` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `conversationId` TEXT NOT NULL, `content` TEXT NOT NULL, `photos` TEXT NOT NULL, `ref` TEXT, `typedAt` INTEGER NOT NULL, `agreed` INTEGER NOT NULL, FOREIGN KEY(`conversationId`) REFERENCES `conversations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_send_queue_conversationId` ON `send_queue` (`conversationId`)",
    "ALTER TABLE `messages` ADD COLUMN `tiles` TEXT",
)
