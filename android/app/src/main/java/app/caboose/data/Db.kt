package app.caboose.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Entity(tableName = "conversations")
@Serializable
data class Conversation(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pinned: Boolean = false,
    /** Frozen system prompt: written once when the chat starts so every later turn sends the same prefix bytes. */
    val sys: String = "",
    /** Rolling summary of everything before [summaryUpTo]. Rewritten only when the chat is compacted. */
    val summary: String = "",
    val summaryUpTo: Long = 0,
    /** The model this chat is pinned to. Switched only on purpose, because a switch is a cold prefill. */
    val model: String = "",
    /** Bumped on a deliberate switch so the gateway starts a fresh affinity session. */
    val epoch: Int = 0,
    /** The folder whose page this question was asked from, see docs/design/folder-work.md. Such a chat is a row of the folder's Work, not of Chats. Below 0 it was begun from the private notes about a person, see [app.caboose.folders.PrivateNotes]. */
    @androidx.room.ColumnInfo(defaultValue = "0") val folder: Long = 0,
    /** When the question of a folder ended: Close, leaving the page or quiet. 0 while it goes on. */
    @androidx.room.ColumnInfo(defaultValue = "0") val closedAt: Long = 0,
    /** Something that came from this chat was deleted from About me. It keeps nothing more by itself, see [app.caboose.agent.AboutMe.verdict]. */
    @androidx.room.ColumnInfo(defaultValue = "0") val forgot: Boolean = false,
)

/** kind: text | image | audio ; toolJson: serialized [ToolStep] list for assistant turns. */
@Entity(tableName = "messages", indices = [Index("conversationId")])
@Serializable
data class Message(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val role: String,            // user | assistant | tool | system
    val content: String,
    val createdAt: Long,
    val kind: String = "text",
    val mediaPath: String? = null,
    val toolJson: String? = null,
    val model: String? = null,
    /** An image message with several takes: serialized [app.caboose.agent.Tile] list. Such a message has no mediaPath. */
    val tiles: String? = null,
    /** An image the assistant drew: serialized [app.caboose.agent.Made]. */
    val made: String? = null,
    /** What the server said the answer cost, in dollars. */
    val cost: Double? = null,
)

@Entity(tableName = "memories")
@Serializable
data class Memory(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val source: String = "learned",  // learned | you | found
    /** Counts always. The name is from when a memory could be pinned, and an older version reads it in a backup. */
    val pinned: Boolean = false,
    val createdAt: Long,
    /** Turned down: it is kept so that it does not come back, and goes nowhere. */
    @ColumnInfo(defaultValue = "0") val never: Boolean = false,
    @ColumnInfo(defaultValue = "0") val neverAt: Long = 0,
    /** One of [app.caboose.agent.AboutMe.topics]. Empty when nobody sorted it yet. */
    @ColumnInfo(defaultValue = "") val topic: String = "",
    /** The chat that it comes from. Empty when nobody knows, as in every row from before there was About me. */
    @ColumnInfo(defaultValue = "") val chat: String = "",
    /** It goes back to words of the person in that chat, and not to a mail or a page that was read there. */
    @ColumnInfo(defaultValue = "0") val said: Boolean = false,
    /** What was counted, as [app.caboose.agent.Insights.Finding.key]. It stays when the person writes other words, so that it is not found again. */
    @ColumnInfo(defaultValue = "") val key: String = "",
    /** What it was counted from, as [app.caboose.agent.Insights.Counted] text. */
    @ColumnInfo(defaultValue = "") val counted: String = "",
    /** It was found and the person has not answered it yet. */
    @ColumnInfo(defaultValue = "0") val fresh: Boolean = false,
)

/** kind: daily | weekdays | once ; time is local hour/minute. */
@Entity(tableName = "automations")
@Serializable
data class Automation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val prompt: String,
    val kind: String,
    val hour: Int,
    val minute: Int,
    val onceAt: Long = 0,
    val enabled: Boolean = true,
    val lastRun: Long = 0,
    val lastStatus: String = "",     // ok | fault | ""
    val lastResult: String = "",
)

@Entity(tableName = "mcp_servers")
@Serializable
data class McpServer(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val token: String = "",
    val enabled: Boolean = true,
    val permission: String = "ask",   // auto | ask | off
    /** The MCP version it last spoke, so the app need not ask again after a restart. Blank when not yet known. */
    val speaks: String = "",
)

/**
 * A file kept on this phone that is not a chat image: something a tool saved, later. [source] says who made it
 * (generated | saved), or in words where it came from, such as "From Home computer". Images made in chat stay in messages and are listed beside these in the Files tab.
 */
@Entity(tableName = "files")
@Serializable
data class StoredFile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val path: String,
    val name: String,
    val mime: String,
    val size: Long,
    val source: String = "saved",
    val createdAt: Long,
)

/** The few columns of a message that the History subtitle needs, so a list does not load every chat body. */
data class MsgFacts(val conversationId: String, val kind: String, val toolJson: String?, val tiles: String? = null)

/** The newest message of one chat. */
data class ChatHead(val id: String, val lastId: Long, val lastAt: Long)

/** The newest assistant answer of one chat, for the dot on a chat not yet seen and the line under its title. */
data class ChatAnswer(val conversationId: String, val answerId: Long, val content: String = "")

/** One message that a search matched: its chat and its text. */
data class MessageHit(val conversationId: String, val content: String, /** The steps of an answer with cards, whose rows are found too. */ val cards: String? = null)
/** One message to read for a search. */
data class MessageText(val id: Long, val conversationId: String, val content: String, val cards: String? = null)

@Dao
interface ChatDao {
    /** The chats of Chats. The questions of a folder are on its page, and come here when the folder is deleted, as its chats stay. Those of private notes never do, see [app.caboose.folders.PrivateNotes]. */
    @Query("SELECT * FROM conversations WHERE folder = 0 OR folder > 0 AND folder NOT IN (SELECT id FROM folders WHERE state != 'removed') ORDER BY pinned DESC, updatedAt DESC")
    fun conversations(): Flow<List<Conversation>>
    /** The questions asked from the page of [folder], or with a minus from the private notes about a person, newest first. */
    @Query("SELECT * FROM conversations WHERE folder = :folder ORDER BY updatedAt DESC")
    fun exchanges(folder: Long): Flow<List<Conversation>>
    @Query("SELECT * FROM conversations WHERE folder = :folder") suspend fun exchangesOnce(folder: Long): List<Conversation>
    /** Ends the question [id], once. */
    @Query("UPDATE conversations SET closedAt = :at WHERE id = :id AND closedAt = 0") suspend fun close(id: String, at: Long)
    @Query("UPDATE conversations SET closedAt = 0 WHERE id = :id") suspend fun reopen(id: String)
    /** The answers, faults and folder cards of the questions of [folder], for the rows of its Work. */
    @Query("SELECT m.* FROM messages m JOIN conversations c ON c.id = m.conversationId WHERE c.folder = :folder AND (m.role = 'assistant' OR m.kind = 'folder') ORDER BY m.id")
    fun exchangeMessages(folder: Long): Flow<List<Message>>
    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun conversation(id: String): Conversation?
    @Query("SELECT * FROM conversations WHERE id = :id")
    fun conversationFlow(id: String): Flow<Conversation?>
    @Upsert suspend fun upsert(c: Conversation)
    @Query("UPDATE conversations SET pinned = :pinned WHERE id = :id") suspend fun setPinned(id: String, pinned: Boolean)
    /** The request that message [before] answers. */
    @Query("SELECT SUBSTR(content, 1, 1000) FROM messages WHERE conversationId = :id AND role = 'user' AND id < :before ORDER BY id DESC LIMIT 1") suspend fun askedBefore(id: String, before: Long): String?
    /** The newest requests of the other chats. */
    @Query("SELECT SUBSTR(content, 1, 1000) FROM messages WHERE conversationId != :id AND role = 'user' ORDER BY id DESC LIMIT :max") suspend fun askedElsewhere(id: String, max: Int): List<String>
    @Query("SELECT id, toolJson FROM messages WHERE toolJson IS NOT NULL") suspend fun stepRows(): List<StepRow>
    /** Only when the row still says [was]. */
    @Query("UPDATE messages SET toolJson = :now WHERE id = :id AND toolJson = :was") suspend fun setSteps(id: Long, was: String, now: String)
    @Query("SELECT messageId FROM turn_log") suspend fun turnIds(): List<Long>
    @Query("SELECT rounds FROM turn_log WHERE messageId = :id") suspend fun turnRounds(id: Long): String?
    /** Only when the row still says [was]. */
    @Query("UPDATE turn_log SET rounds = :now WHERE messageId = :id AND rounds = :was") suspend fun setTurnRounds(id: Long, was: String, now: String)
    @Query("SELECT conversationId, kind, toolJson, tiles FROM messages WHERE toolJson IS NOT NULL OR kind = 'image'")
    fun facts(): Flow<List<MsgFacts>>
    /** Nothing when the chat has another title by now. */
    @Query("UPDATE conversations SET title = :to WHERE id = :id AND title = :from") suspend fun retitle(id: String, from: String, to: String)
    @Query("DELETE FROM conversations WHERE id = :id") suspend fun deleteConversation(id: String)
    @Query("DELETE FROM messages WHERE conversationId = :id") suspend fun deleteMessages(id: String)

    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY id")
    fun messages(id: String): Flow<List<Message>>
    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY id")
    suspend fun messagesOnce(id: String): List<Message>
    /** The model that gave the last answer of a chat, as the server named it. */
    @Query("SELECT model FROM messages WHERE conversationId = :id AND role = 'assistant' AND model IS NOT NULL AND model != '' ORDER BY id DESC LIMIT 1")
    suspend fun lastModel(id: String): String?
    @Insert suspend fun insert(m: Message): Long
    @Update suspend fun update(m: Message)
    @Query("UPDATE messages SET tiles = :tiles WHERE id = :id") suspend fun setTiles(id: Long, tiles: String)
    @Query("SELECT DISTINCT conversationId FROM messages WHERE kind = :kind") suspend fun chatsWith(kind: String): List<String>
    @Query("SELECT * FROM messages WHERE kind = :kind ORDER BY id") suspend fun ofKind(kind: String): List<Message>
    @Query("SELECT * FROM messages WHERE kind = :kind ORDER BY id") fun ofKindFlow(kind: String): Flow<List<Message>>
    @Query("DELETE FROM messages WHERE id = :id") suspend fun deleteMessage(id: Long)
    /** What one Undo of calendar events did to the rows of a chat, in one go, so that a restart in between leaves none of it: [delete] rows go, [write] rows are written, and [swap] takes the place of the row with its id. */
    @Transaction suspend fun settle(delete: List<Long>, write: List<Message>, swap: Message?) {
        delete.forEach { deleteMessage(it) }
        write.forEach { update(it) }
        swap?.let { deleteMessage(it.id); insert(it) }
    }

    @Query("SELECT m.conversationId AS id, MAX(m.id) AS lastId, MAX(m.createdAt) AS lastAt FROM messages m JOIN conversations c ON c.id = m.conversationId GROUP BY m.conversationId")
    suspend fun chatHeads(): List<ChatHead>
    @Query("SELECT m.conversationId AS conversationId, m.id AS answerId, SUBSTR(m.content, 1, 600) AS content FROM messages m JOIN (SELECT conversationId, MAX(id) AS id FROM messages WHERE role = 'assistant' AND kind != 'error' GROUP BY conversationId) x ON m.id = x.id")
    fun lastAnswers(): Flow<List<ChatAnswer>>
    @Query("SELECT MAX(id) FROM messages") fun lastMessageId(): Flow<Long?>

    /** [q] must already be escaped with [likeEscape]. */
    @Query("SELECT DISTINCT conversationId FROM messages WHERE content LIKE '%' || :q || '%' ESCAPE '\\'")
    suspend fun searchConversationIds(q: String): List<String>
    /** The newest message with the words of each chat that has one. [q] is what was typed and [plain] the same folded, both already escaped with [likeEscape]. */
    @Query("SELECT conversationId, content, NULL AS cards FROM messages WHERE id IN (SELECT MAX(id) FROM messages WHERE content LIKE '%' || :q || '%' ESCAPE '\\' OR (:plain <> :q AND content LIKE '%' || :plain || '%' ESCAPE '\\') GROUP BY conversationId)")
    suspend fun searchMessageHits(q: String, plain: String): List<MessageHit>
    /** The next messages before [before], newest first. */
    @Query("SELECT id, conversationId, content, CASE WHEN toolJson LIKE '%\"card\":{%' THEN toolJson END AS cards FROM messages WHERE id < :before ORDER BY id DESC LIMIT 50")
    suspend fun messageTexts(before: Long): List<MessageText>
    @Query("SELECT conversationId, content, CASE WHEN toolJson LIKE '%\"card\":{%' THEN toolJson END AS cards FROM messages WHERE id IN (:ids)") suspend fun messageHits(ids: List<Long>): List<MessageHit>
    @Query("SELECT id, title, summaryUpTo FROM conversations ORDER BY updatedAt DESC") suspend fun pastChats(): List<app.caboose.agent.PastChat>
    /** What was said in one chat from [from] up to [to]. A message can hold a whole file, and its start is enough. */
    @Query("""SELECT id, role, SUBSTR(content, 1, 20000) AS content, createdAt, IFNULL(toolJson LIKE '%"name":"chats.search"%', 0) AS again FROM messages WHERE conversationId = :id AND createdAt >= :from AND createdAt < :to AND ((kind = 'text' AND role IN ('user', 'assistant')) OR (kind = 'image' AND role = 'user')) ORDER BY id""")
    suspend fun pastLines(id: String, from: Long, to: Long): List<app.caboose.agent.PastLine>
    /** [start] is checked by [app.caboose.surfaces.Links]: it has no wildcard. */
    @Query("SELECT id FROM conversations WHERE id LIKE :start || '%' LIMIT 2") suspend fun chatsByStart(start: String): List<String>
    @Query("SELECT * FROM messages WHERE kind IN ('image', 'audio') OR (role = 'user' AND content LIKE '%[attached: %') ORDER BY id DESC")
    fun withFiles(): Flow<List<Message>>
    @Query("SELECT * FROM messages WHERE id = :id") suspend fun message(id: Long): Message?
    /** Every message that may name a file, see [ChatFiles]. */
    @Query("SELECT * FROM messages WHERE kind IN ('image', 'audio', 'bill', 'letter', 'form') OR tiles IS NOT NULL OR (role = 'user' AND content LIKE '%[attached: %')") suspend fun mediaMessages(): List<Message>
    /** Messages a turn wrote after its chat was deleted. */
    @Query("DELETE FROM messages WHERE conversationId NOT IN (SELECT id FROM conversations)") suspend fun deleteStrayMessages()

    @Query("SELECT * FROM memories ORDER BY pinned DESC, createdAt DESC")
    fun memories(): Flow<List<Memory>>
    @Query("SELECT * FROM memories ORDER BY pinned DESC, createdAt DESC")
    suspend fun memoriesOnce(): List<Memory>
    @Insert suspend fun insert(m: Memory): Long
    @Update suspend fun update(m: Memory)
    @Query("DELETE FROM memories WHERE id = :id") suspend fun deleteMemory(id: Long)
    /** What was counted again. What the person set in the meantime stays. */
    @Query("UPDATE memories SET text = :text, counted = :counted WHERE id = :id AND source = 'found' AND never = 0") suspend fun recount(id: Long, text: String, counted: String)
    @Query("DELETE FROM memories WHERE id = :id AND source = 'found' AND never = 0 AND pinned = 0") suspend fun dropCounted(id: Long)
    @Query("UPDATE memories SET topic = :topic WHERE id = :id AND topic = ''") suspend fun sortMemory(id: Long, topic: String)
    @Query("UPDATE conversations SET forgot = :on WHERE id = :id") suspend fun setForgot(id: String, on: Boolean)

    @Query("SELECT * FROM automations ORDER BY hour, minute")
    fun automations(): Flow<List<Automation>>
    @Query("SELECT * FROM automations") suspend fun automationsOnce(): List<Automation>
    @Query("SELECT * FROM automations WHERE id = :id") suspend fun automation(id: Long): Automation?
    @Insert suspend fun insert(a: Automation): Long
    @Update suspend fun update(a: Automation)
    @Query("DELETE FROM automations WHERE id = :id") suspend fun deleteAutomation(id: Long)

    @Query("SELECT * FROM mcp_servers ORDER BY id")
    fun servers(): Flow<List<McpServer>>
    @Query("SELECT * FROM mcp_servers") suspend fun serversOnce(): List<McpServer>
    @Insert suspend fun insert(s: McpServer): Long
    @Update suspend fun update(s: McpServer)
    @Query("DELETE FROM mcp_servers WHERE id = :id") suspend fun deleteServer(id: Long)
    @Query("UPDATE mcp_servers SET speaks = :version WHERE id = :id") suspend fun speaks(id: Long, version: String)

    @Query("SELECT * FROM files ORDER BY createdAt DESC")
    fun files(): Flow<List<StoredFile>>
    @Query("SELECT * FROM files") suspend fun filesOnce(): List<StoredFile>
    @Insert suspend fun insert(f: StoredFile): Long
    @Query("DELETE FROM files WHERE id = :id") suspend fun deleteFile(id: Long)
    @Query("DELETE FROM files") suspend fun clearFiles()

    @Query("DELETE FROM conversations") suspend fun clearConversations()
    @Query("DELETE FROM messages") suspend fun clearMessages()
    @Query("DELETE FROM memories") suspend fun clearMemories()
    @Query("DELETE FROM automations") suspend fun clearAutomations()
    @Query("DELETE FROM mcp_servers") suspend fun clearServers()
    @Query("SELECT * FROM conversations") suspend fun allConversations(): List<Conversation>
    @Query("SELECT * FROM messages") suspend fun allMessages(): List<Message>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(m: List<Message>)
}

/** Memory becomes About me: a pinned memory counts always and every other one when it fits, so no row changes. */
internal val MIGRATION_ABOUT_ME = listOf("ALTER TABLE `memories` ADD COLUMN `never` INTEGER NOT NULL DEFAULT 0", "ALTER TABLE `memories` ADD COLUMN `neverAt` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `memories` ADD COLUMN `topic` TEXT NOT NULL DEFAULT ''", "ALTER TABLE `memories` ADD COLUMN `chat` TEXT NOT NULL DEFAULT ''", "ALTER TABLE `memories` ADD COLUMN `said` INTEGER NOT NULL DEFAULT 0",
    "ALTER TABLE `conversations` ADD COLUMN `forgot` INTEGER NOT NULL DEFAULT 0")
/** What was counted from trips and bills, see [app.caboose.agent.Insights]. */
internal val MIGRATION_INSIGHTS = listOf("ALTER TABLE `memories` ADD COLUMN `key` TEXT NOT NULL DEFAULT ''", "ALTER TABLE `memories` ADD COLUMN `counted` TEXT NOT NULL DEFAULT ''", "ALTER TABLE `memories` ADD COLUMN `fresh` INTEGER NOT NULL DEFAULT 0")
/** The questions of a folder, see [Conversation.folder]. */
internal val MIGRATION_SPEAKS = listOf("ALTER TABLE `mcp_servers` ADD COLUMN `speaks` TEXT NOT NULL DEFAULT ''")
internal val MIGRATION_EXCHANGES = listOf("ALTER TABLE `conversations` ADD COLUMN `folder` INTEGER NOT NULL DEFAULT 0", "ALTER TABLE `conversations` ADD COLUMN `closedAt` INTEGER NOT NULL DEFAULT 0")
internal val MIGRATION_7_8 = listOf("ALTER TABLE `messages` ADD COLUMN `cost` REAL")

@Database(
    entities = [Conversation::class, Message::class, Memory::class, Automation::class, McpServer::class, StoredFile::class, QueuedMessage::class, AutomationRun::class, TurnLog::class, Document::class, DocVersion::class, MeaningRow::class, app.caboose.remind.PlainReminder::class,
        app.caboose.skills.SkillRow::class, app.caboose.skills.SkillVersionRow::class, app.caboose.skills.SkillFileRow::class,
        app.caboose.skills.SkillUseRow::class, app.caboose.skills.SkillSuggestionRow::class, app.caboose.skills.SkillMemRow::class,
        app.caboose.folders.Folder::class, app.caboose.folders.FolderMail::class, app.caboose.folders.FolderEntry::class, app.caboose.folders.PrivateNote::class, app.caboose.folders.FolderFile::class, app.caboose.folders.Filed::class, app.caboose.folders.MailCursor::class,
        app.caboose.folders.MailBoxSpan::class, app.caboose.folders.MailHead::class, app.caboose.folders.MailSenderSaid::class, app.caboose.bills.BillRow::class,
        app.caboose.shop.ShopPage::class, app.caboose.shop.PriceWatch::class, app.caboose.shop.ShopWatch::class, app.caboose.shop.ShopPrice::class, app.caboose.shop.ShopDeal::class, app.caboose.shop.ShopRobots::class, app.caboose.shop.ShopAlert::class, app.caboose.shop.ShopGift::class, app.caboose.shop.WaitingItem::class, app.caboose.notforme.NotSuggested::class, app.caboose.folders.PrivatePaper::class, WorkStep::class,
        app.caboose.watch.WatchRow::class, app.caboose.watch.WatchSourceRow::class, app.caboose.watch.WatchEventRow::class],
    version = 56, exportSchema = false,
)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): ChatDao
    abstract fun queue(): QueueDao
    abstract fun runs(): RunDao
    abstract fun workSteps(): WorkStepDao
    abstract fun turns(): TurnLogDao
    abstract fun documents(): DocumentDao
    abstract fun meanings(): MeaningDao
    abstract fun reminders(): app.caboose.remind.ReminderDao
    abstract fun folders(): app.caboose.folders.FolderDao
    abstract fun mailReads(): app.caboose.folders.MailReadDao
    abstract fun mailHeads(): app.caboose.folders.MailHeadDao
    abstract fun bills(): app.caboose.bills.BillDao
    abstract fun shop(): app.caboose.shop.ShopDao
    abstract fun skills(): app.caboose.skills.SkillDao
    abstract fun notSuggested(): app.caboose.notforme.NotSuggestedDao
    abstract fun privatePapers(): app.caboose.folders.PrivatePaperDao
    abstract fun watches(): app.caboose.watch.WatchDao
    companion object {
        @Volatile private var inst: AppDb? = null
        fun get(ctx: Context): AppDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "caboose.db")
                .addMigrations(object : androidx.room.migration.Migration(1, 2) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE conversations ADD COLUMN sys TEXT NOT NULL DEFAULT ''")
                        db.execSQL("ALTER TABLE conversations ADD COLUMN summary TEXT NOT NULL DEFAULT ''")
                        db.execSQL("ALTER TABLE conversations ADD COLUMN summaryUpTo INTEGER NOT NULL DEFAULT 0")
                        db.execSQL("ALTER TABLE conversations ADD COLUMN model TEXT NOT NULL DEFAULT ''")
                        db.execSQL("ALTER TABLE conversations ADD COLUMN epoch INTEGER NOT NULL DEFAULT 0")
                    }
                }, object : androidx.room.migration.Migration(2, 3) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `files` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `path` TEXT NOT NULL, `name` TEXT NOT NULL, `mime` TEXT NOT NULL, `size` INTEGER NOT NULL, `source` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
                    }
                }, object : androidx.room.migration.Migration(3, 4) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.skills.SKILL_MIGRATION_3_4.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(4, 5) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_4_5.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(5, 6) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_5_6.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(6, 7) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.agent.MIGRATION_6_7.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(7, 8) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_7_8.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(8, 9) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_8_9.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(9, 10) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_9_10.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(10, 11) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_10_11.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(11, 12) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_11_12.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(12, 13) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.remind.MIGRATION_12_13.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(13, 14) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_13_14.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(14, 15) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.bills.MIGRATION_BILLS.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(15, 16) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_15_16.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(16, 17) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_16_17.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(17, 18) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_17_18.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(18, 19) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_18_19.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(19, 20) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_19_20.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(20, 21) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_20_21.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(21, 22) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_21_22.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(22, 23) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_22_23.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(23, 24) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_23_24.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(24, 25) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_SHOP_1A.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(25, 26) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_25_26.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(26, 27) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_PAPER_READER.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(27, 28) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_27_28.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(28, 29) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_28_29.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(29, 30) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_SHOP_1B.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(30, 31) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_30_31.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(31, 32) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_RECIPE.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(32, 33) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_32_33.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(33, 34) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_33_34.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(34, 35) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_34_35.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(35, 36) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_SHOP_GIFTS.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(36, 37) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_EXCHANGES.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(37, 38) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_SPEAKS.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(38, 39) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.notforme.MIGRATION_NOT_SUGGESTED.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(39, 40) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_SHOP_SPEND.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(40, 41) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_WAITING.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(41, 42) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_41_42.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(42, 43) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_42_43.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(43, 44) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_43_44.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(44, 45) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_44_45.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(45, 46) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_SHOP_GIFT_LOOK.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(46, 47) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.folders.MIGRATION_PRIVATE_PAPERS.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(47, 48) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_ABOUT_ME.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(48, 49) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { app.caboose.shop.MIGRATION_PRICE_WATCHES.forEach { db.execSQL(it) } }
                }, object : androidx.room.migration.Migration(49, 50) {
                    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) { MIGRATION_INSIGHTS.forEach { db.execSQL(it) } }
                }, app.caboose.folders.ENTRY_ABOUT_MOVE, app.caboose.folders.PRIVATE_NOTES_MOVE, WORK_STEPS_MOVE, app.caboose.watch.WATCH_MOVE, app.caboose.watch.WATCH_FOLLOW_UP_MOVE, app.caboose.watch.WATCH_ENTITY_FACTS_MOVE)
                // No destructive fallback: the skill tables hold what the user wrote. A missing migration must fail loudly.
                .build().also { inst = it }
        }
    }
}
