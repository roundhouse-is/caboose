package app.caboose.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * One step of a piece of work that Android may stop in the middle and start again, such as a run of the timetable. It is written before
 * the step begins, so the next start knows what was done, what was not, and what nobody can tell. [work] is the piece of work, [step] its
 * step, and the row with an empty [step] is the work itself.
 *
 * The rows go when the work has ended, and after [KEEP_MS] at the latest. Until the system knows that it has ended, the row of the work
 * itself stays, as [DONE]. They are in no backup.
 */
@Entity(tableName = "work_steps", primaryKeys = ["work", "step"])
data class WorkStep(
    val work: String,
    val step: String,
    /** [BEGUN], [REPEATS] or [DONE]. */
    val state: String,
    /** How often it was begun. */
    val tries: Int = 0,
    /** When it is due again. 0: the system itself starts the work again. */
    val nextAt: Long = 0,
    /** For the work itself its chat, for a call its step as the chat keeps it. */
    val result: String = "",
    val at: Long,
) {
    companion object {
        const val BEGUN = "begun"
        /** Begun, and doing it a second time does no harm. */
        const val REPEATS = "repeats"
        const val DONE = "done"
        /** Work that was started this often and never came to its end is given up. */
        const val MAX_STARTS = 3
        const val KEEP_MS = 7 * 86_400_000L
    }
}

@Dao
interface WorkStepDao {
    @Query("SELECT * FROM work_steps WHERE work = :work ORDER BY at, step") suspend fun of(work: String): List<WorkStep>
    @Query("SELECT * FROM work_steps WHERE work = :work AND step = :step") suspend fun one(work: String, step: String): WorkStep?
    @Upsert suspend fun put(s: WorkStep)
    @Query("DELETE FROM work_steps WHERE work = :work AND step = :step") suspend fun drop(work: String, step: String)
    @Query("DELETE FROM work_steps WHERE work = :work") suspend fun end(work: String)
    /** Work that was begun and has not ended. */
    @Query("SELECT * FROM work_steps WHERE step = '' AND state != 'done'") suspend fun going(): List<WorkStep>
    /** What the work of [chat] had written down. That it was begun stays, so that its next start finds its chat gone. */
    @Query("DELETE FROM work_steps WHERE step != '' AND work IN (SELECT work FROM work_steps WHERE step = '' AND result = :chat)") suspend fun forget(chat: String)
    /** Work that has ended, or that has written nothing since [before]. */
    @Query("SELECT work FROM work_steps GROUP BY work HAVING MAX(at) < :before OR SUM(step = '' AND state = 'done') > 0") suspend fun over(before: Long): List<String>

    /** Counts a try and gives the row as it is now. */
    @Transaction suspend fun begin(work: String, step: String, state: String, result: String, now: Long): WorkStep =
        WorkStep(work, step, state, (one(work, step)?.tries ?: 0) + 1, result = result, at = now).also { put(it) }
}

/** The 52 to 53 migration. Matches what Room generates for [WorkStep]. */
internal val MIGRATION_WORK_STEPS = listOf(
    "CREATE TABLE IF NOT EXISTS `work_steps` (`work` TEXT NOT NULL, `step` TEXT NOT NULL, `state` TEXT NOT NULL, `tries` INTEGER NOT NULL, `nextAt` INTEGER NOT NULL, `result` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`work`, `step`))",
)
internal val WORK_STEPS_MOVE = object : Migration(52, 53) {
    override fun migrate(db: SupportSQLiteDatabase) { MIGRATION_WORK_STEPS.forEach { db.execSQL(it) } }
}
