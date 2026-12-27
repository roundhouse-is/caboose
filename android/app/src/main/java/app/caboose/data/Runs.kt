package app.caboose.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** One run of a schedule that came to an end. It goes with its schedule: deleting the schedule deletes its runs. */
@Entity(
    tableName = "automation_runs",
    foreignKeys = [ForeignKey(entity = Automation::class, parentColumns = ["id"], childColumns = ["automationId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("automationId")],
)
@Serializable
data class AutomationRun(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val automationId: Long,
    val at: Long,
    /** ok | fault | open, an OK that nobody gave | [RunHistory.ASKS] | [RunHistory.UNSURE] */
    val status: String,
    val text: String,
    /** The chat the run wrote, when it got far enough to start one. */
    val conversationId: String? = null,
)

/** The run waits for the person: for an OK, for an answer or for a look at what may have been done. */
val AutomationRun.needsYou get() = status == "open" || status == RunHistory.ASKS || status == RunHistory.UNSURE

@Dao
interface RunDao {
    /** Newest first. A run whose chat was deleted comes back without a link to it. */
    @Query("SELECT r.id, r.automationId, r.at, r.status, r.text, (SELECT c.id FROM conversations c WHERE c.id = r.conversationId) AS conversationId FROM automation_runs r WHERE r.automationId = :automation ORDER BY r.at DESC, r.id DESC")
    fun of(automation: Long): Flow<List<AutomationRun>>
    @Query("SELECT * FROM automation_runs ORDER BY id") suspend fun allOnce(): List<AutomationRun>
    @Query("SELECT * FROM automation_runs WHERE id IN (SELECT MAX(id) FROM automation_runs GROUP BY automationId)")
    fun latestPerAutomation(): Flow<List<AutomationRun>>
    @Query("SELECT * FROM automation_runs WHERE id IN (SELECT MAX(id) FROM automation_runs GROUP BY automationId)")
    suspend fun latestPerAutomationOnce(): List<AutomationRun>
    @Query("UPDATE automation_runs SET status = :status WHERE id = :id") suspend fun setStatus(id: Long, status: String)
    /** The chats of the runs that have [status]. */
    @Query("SELECT conversationId FROM automation_runs WHERE conversationId IS NOT NULL AND status = :status")
    fun chatsThat(status: String): Flow<List<String>>
    /** Settles the runs that wrote [chat] and have [was]. Returns how many. */
    @Query("UPDATE automation_runs SET status = 'ok' WHERE conversationId = :chat AND status = :was") suspend fun answered(chat: String, was: String): Int
    @Query("UPDATE automations SET lastStatus = :status WHERE id = :id") suspend fun setAutomationStatus(id: Long, status: String)
    @Insert suspend fun insert(r: AutomationRun): Long
    @Insert suspend fun insertAll(r: List<AutomationRun>)
    @Query("SELECT COUNT(*) FROM automations WHERE id = :id") suspend fun scheduled(id: Long): Int
    @Query("DELETE FROM automation_runs WHERE automationId = :automation AND id NOT IN (SELECT id FROM automation_runs WHERE automationId = :automation ORDER BY at DESC, id DESC LIMIT :keep)")
    suspend fun prune(automation: Long, keep: Int)

    /** Records a run and drops the oldest past the limit. A schedule deleted while it ran keeps nothing. */
    @Transaction suspend fun record(r: AutomationRun) {
        if (scheduled(r.automationId) == 0) return
        insert(r); prune(r.automationId, RunHistory.KEEP)
    }
}

object RunHistory {
    const val KEEP = 20
    const val MAX_TEXT = 600
    /** The answer of the run only asks. */
    const val ASKS = "asks"
    /** The run was stopped during a step, and nobody can tell whether it was done. */
    const val UNSURE = "unsure"

    /** The runs a backup brings back. A backup made before runs were kept has only each schedule's last one. */
    fun restored(d: BackupDoc): List<AutomationRun> {
        val known = d.automations.map { it.id }.toSet()
        if (d.runs.isNotEmpty()) return d.runs.filter { it.automationId in known }.groupBy { it.automationId }
            .flatMap { (_, l) -> l.sortedWith(compareByDescending<AutomationRun> { it.at }.thenByDescending { it.id }).take(KEEP) }.sortedBy { it.id }
        val chats = d.conversations.map { it.id }.toSet()
        return d.automations.filter { it.lastRun > 0 }.map { a ->
            AutomationRun(automationId = a.id, at = a.lastRun, status = a.lastStatus, text = a.lastResult, conversationId = chatId(a.id, a.lastRun).takeIf { it in chats })
        }
    }

    /** The id of the chat a run writes. */
    fun chatId(automation: Long, at: Long) = "auto-$automation-$at"
    /** The entry of the timetable that [chat] belongs to. */
    fun automation(chat: String): Long? = chat.split('-').takeIf { it.size == 3 && it[0] == "auto" }?.get(1)?.toLongOrNull()
}

/** The 5 to 6 migration. Matches what Room generates for [AutomationRun], and keeps the one run each schedule had. */
val MIGRATION_5_6 = listOf(
    "CREATE TABLE IF NOT EXISTS `automation_runs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `automationId` INTEGER NOT NULL, `at` INTEGER NOT NULL, `status` TEXT NOT NULL, `text` TEXT NOT NULL, `conversationId` TEXT, FOREIGN KEY(`automationId`) REFERENCES `automations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE INDEX IF NOT EXISTS `index_automation_runs_automationId` ON `automation_runs` (`automationId`)",
    "INSERT INTO `automation_runs` (`automationId`, `at`, `status`, `text`, `conversationId`) SELECT a.id, a.lastRun, a.lastStatus, a.lastResult, (SELECT c.id FROM conversations c WHERE c.id = 'auto-' || a.id || '-' || a.lastRun) FROM automations a WHERE a.lastRun > 0",
)
