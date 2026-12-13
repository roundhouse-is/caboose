package app.caboose.data

import androidx.room.*

/** What a [MeaningRow] is about. [key] is the one of the entry in Library for a document and a file. The row goes with the message, the document or the memory. */
data class Subject(val key: String, val messageId: Long? = null, val documentId: Long? = null, val memoryId: Long? = null) {
    companion object {
        /** A question with its answers, by its first message. */
        fun talk(message: Long) = Subject("t$message", messageId = message)
        fun document(id: Long) = Subject("p$id", documentId = id)
        fun memory(id: Long) = Subject("r$id", memoryId = id)
        fun file(m: MediaItem) = Subject(m.key, messageId = m.message)
    }
}

/** What a text of the user is about, as numbers that [model] made, see docs/architecture/past-chats.md. [hash] tells whether the text is still the same. The text itself is not here. */
@Entity(
    tableName = "meanings", primaryKeys = ["key"],
    foreignKeys = [ForeignKey(entity = Message::class, parentColumns = ["id"], childColumns = ["messageId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Document::class, parentColumns = ["id"], childColumns = ["documentId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Memory::class, parentColumns = ["id"], childColumns = ["memoryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("messageId"), Index("documentId"), Index("memoryId")],
)
class MeaningRow(@Embedded val subject: Subject, val model: String, val hash: String, @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vector: ByteArray)

/** A row without its numbers. */
data class MeaningMark(val key: String, val model: String, val hash: String)
/** A row with the chat of its message. */
class MeaningIn(@Embedded val row: MeaningRow, val chat: String?)

@Dao
interface MeaningDao {
    @Query("SELECT `key`, model, hash FROM meanings") suspend fun marks(): List<MeaningMark>
    @Query("SELECT model FROM meanings LIMIT 1") suspend fun model(): String?
    @Query("SELECT r.* FROM meanings r JOIN messages m ON m.id = r.messageId WHERE m.conversationId = :chat") suspend fun of(chat: String): List<MeaningRow>
    @Query("SELECT r.*, m.conversationId AS chat FROM meanings r LEFT JOIN messages m ON m.id = r.messageId WHERE r.model = :model") suspend fun all(model: String): List<MeaningIn>
    /** Nothing is written for something that was deleted while the server worked. */
    @Query("""INSERT OR REPLACE INTO meanings (`key`, messageId, documentId, memoryId, model, hash, vector) SELECT :key, :messageId, :documentId, :memoryId, :model, :hash, :vector
        WHERE EXISTS (SELECT 1 FROM messages WHERE id = :messageId) OR EXISTS (SELECT 1 FROM documents WHERE id = :documentId) OR EXISTS (SELECT 1 FROM memories WHERE id = :memoryId)""")
    suspend fun put(key: String, messageId: Long?, documentId: Long?, memoryId: Long?, model: String, hash: String, vector: ByteArray)
    @Query("DELETE FROM meanings WHERE `key` = :key") suspend fun drop(key: String)
    @Query("DELETE FROM meanings WHERE messageId IN (SELECT id FROM messages WHERE conversationId = :chat)") suspend fun dropOf(chat: String)
}

/** The 10 to 11 migration, with the table that [MIGRATION_11_12] replaces. No row of before is changed. */
internal val MIGRATION_10_11 = listOf(
    "CREATE TABLE IF NOT EXISTS `talk_meanings` (`messageId` INTEGER NOT NULL, `model` TEXT NOT NULL, `hash` TEXT NOT NULL, `vector` BLOB NOT NULL, PRIMARY KEY(`messageId`), FOREIGN KEY(`messageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
)

/** The 11 to 12 migration. Matches what Room generates for [MeaningRow]. The rows of the chats move to the new table. */
internal val MIGRATION_11_12 = listOf(
    "CREATE TABLE IF NOT EXISTS `meanings` (`model` TEXT NOT NULL, `hash` TEXT NOT NULL, `vector` BLOB NOT NULL, `key` TEXT NOT NULL, `messageId` INTEGER, `documentId` INTEGER, `memoryId` INTEGER, PRIMARY KEY(`key`), FOREIGN KEY(`messageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`documentId`) REFERENCES `documents`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`memoryId`) REFERENCES `memories`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_meanings_messageId` ON `meanings` (`messageId`)",
    "CREATE INDEX IF NOT EXISTS `index_meanings_documentId` ON `meanings` (`documentId`)",
    "CREATE INDEX IF NOT EXISTS `index_meanings_memoryId` ON `meanings` (`memoryId`)",
    "INSERT INTO `meanings` (`key`, `messageId`, `model`, `hash`, `vector`) SELECT 't' || `messageId`, `messageId`, `model`, `hash`, `vector` FROM `talk_meanings`",
    "DROP TABLE `talk_meanings`",
)
