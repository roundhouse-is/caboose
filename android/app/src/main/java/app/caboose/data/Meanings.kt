package app.caboose.data

import androidx.room.*

/** What a question with its answer is about, as numbers that [model] made, see docs/architecture/past-chats.md. [hash] tells whether the text is still the same. The text itself is not here. */
@Entity(
    tableName = "talk_meanings",
    foreignKeys = [ForeignKey(entity = Message::class, parentColumns = ["id"], childColumns = ["messageId"], onDelete = ForeignKey.CASCADE)],
)
class TalkMeaning(@PrimaryKey val messageId: Long, val model: String, val hash: String, @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vector: ByteArray)

/** A row without its numbers. */
data class MeaningMark(val messageId: Long, val model: String, val hash: String)

@Dao
interface MeaningDao {
    @Query("SELECT messageId, model, hash FROM talk_meanings") suspend fun marks(): List<MeaningMark>
    @Query("SELECT model FROM talk_meanings LIMIT 1") suspend fun model(): String?
    @Query("SELECT t.* FROM talk_meanings t JOIN messages m ON m.id = t.messageId WHERE m.conversationId = :chat") suspend fun of(chat: String): List<TalkMeaning>
    /** Nothing is written for a message that was deleted while the server worked. */
    @Query("INSERT OR REPLACE INTO talk_meanings (messageId, model, hash, vector) SELECT :id, :model, :hash, :vector WHERE EXISTS (SELECT 1 FROM messages WHERE id = :id)")
    suspend fun put(id: Long, model: String, hash: String, vector: ByteArray)
    @Query("DELETE FROM talk_meanings WHERE messageId = :id") suspend fun drop(id: Long)
    @Query("DELETE FROM talk_meanings WHERE messageId IN (SELECT id FROM messages WHERE conversationId = :chat)") suspend fun dropOf(chat: String)
}

/** The 10 to 11 migration. Matches what Room generates for [TalkMeaning]. No row of before is changed. */
internal val MIGRATION_10_11 = listOf(
    "CREATE TABLE IF NOT EXISTS `talk_meanings` (`messageId` INTEGER NOT NULL, `model` TEXT NOT NULL, `hash` TEXT NOT NULL, `vector` BLOB NOT NULL, PRIMARY KEY(`messageId`), FOREIGN KEY(`messageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
)
