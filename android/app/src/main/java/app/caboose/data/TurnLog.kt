package app.caboose.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

/**
 * What the model saw of one finished turn besides the words in the thread, so that the next turn can send it again as it was:
 * [tail] is what rode at the end of the user message, [rounds] the tool calls and their results ([app.caboose.agent.KeptTurn]).
 *
 * It belongs to the user message that began the turn and goes with it, so deleting a message or a chat deletes it too. It has a
 * table of its own because the thread, a backup and a shared chat must not carry it. A chat without rows replays its words only.
 */
@kotlinx.serialization.Serializable
@Entity(
    tableName = "turn_log",
    foreignKeys = [ForeignKey(entity = Message::class, parentColumns = ["id"], childColumns = ["messageId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("conversationId")],
)
data class TurnLog(@PrimaryKey val messageId: Long, val conversationId: String, val tail: String = "", val rounds: String = "")

@Dao
interface TurnLogDao {
    @Query("SELECT * FROM turn_log WHERE conversationId = :id ORDER BY messageId") suspend fun of(id: String): List<TurnLog>
    /** The end of the message that the answer [before] is to, or null when it was not kept. */
    @Query("SELECT tail FROM turn_log WHERE messageId = (SELECT MAX(id) FROM messages WHERE conversationId = :id AND role = 'user' AND id < :before)") fun end(id: String, before: Long): Flow<String?>
    @Upsert suspend fun put(l: TurnLog)
    @Query("DELETE FROM turn_log WHERE messageId IN (:ids)") suspend fun drop(ids: List<Long>)
    @Query("DELETE FROM turn_log WHERE conversationId = :id AND messageId <= :upTo") suspend fun dropUpTo(id: String, upTo: Long)
    /** Characters that the turns after [upTo] add to a request, for the usage meter. */
    @Query("SELECT COALESCE(SUM(LENGTH(tail) + LENGTH(rounds)), 0) FROM turn_log WHERE conversationId = :id AND messageId > :upTo") fun size(id: String, upTo: Long): Flow<Int>
}

/** The 8 to 9 migration. Matches what Room generates for [TurnLog]. Older chats get no rows and replay as they did. */
internal val MIGRATION_8_9 = listOf(
    "CREATE TABLE IF NOT EXISTS `turn_log` (`messageId` INTEGER NOT NULL, `conversationId` TEXT NOT NULL, `tail` TEXT NOT NULL, `rounds` TEXT NOT NULL, PRIMARY KEY(`messageId`), FOREIGN KEY(`messageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_turn_log_conversationId` ON `turn_log` (`conversationId`)",
)
