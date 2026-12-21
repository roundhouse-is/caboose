package app.caboose.notforme

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import app.caboose.data.AppDb
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

/** A place the person said was not for them. On this phone only, in backups, never sent to Mem. */
@Serializable @Entity(tableName = "not_suggested")
data class NotSuggested(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val address: String = "",
    val host: String = "",
    val phone: String = "",
    val reason: String = "",
    val at: Long,
) {
    fun place() = NotForMe.Place(name, address, host, phone, reason, at, id)
}

internal val MIGRATION_NOT_SUGGESTED = listOf(
    "CREATE TABLE IF NOT EXISTS `not_suggested` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `address` TEXT NOT NULL, `host` TEXT NOT NULL, `phone` TEXT NOT NULL, `reason` TEXT NOT NULL, `at` INTEGER NOT NULL)",
)

@Dao
interface NotSuggestedDao {
    @Query("SELECT * FROM not_suggested ORDER BY at DESC, id DESC") fun all(): Flow<List<NotSuggested>>
    @Query("SELECT * FROM not_suggested ORDER BY at DESC, id DESC") suspend fun once(): List<NotSuggested>
    @Insert suspend fun insert(row: NotSuggested): Long
    @Query("DELETE FROM not_suggested WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM not_suggested") suspend fun clear()
    @Insert suspend fun insertAll(rows: List<NotSuggested>)

    /** Adds [row]; a row that is the same place goes, so a place is listed once, newest. Gives what went, for Undo. */
    @Transaction suspend fun put(row: NotSuggested): Pair<Long, List<NotSuggested>> {
        val gone = once().filter { NotForMe.same(it.place(), row.place()) }
        gone.forEach { delete(it.id) }
        return insert(row.copy(id = 0)) to gone
    }

    /** Takes out every row that is [p]. Gives them, for Undo. */
    @Transaction suspend fun takeOut(p: NotForMe.Place): List<NotSuggested> {
        val gone = once().filter { it.id == p.id || NotForMe.same(it.place(), p) }
        gone.forEach { delete(it.id) }
        return gone
    }

    @Transaction suspend fun replace(rows: List<NotSuggested>) { clear(); insertAll(rows.map { it.copy(id = 0) }) }
}

/** The list as the rest of the app reads it. */
object NotSuggestedStore {
    fun dao(ctx: Context) = AppDb.get(ctx).notSuggested()

    @Volatile private var shared: StateFlow<List<NotForMe.Place>>? = null

    /** One list for every answer on the screen, kept while the app runs. */
    fun live(ctx: Context): StateFlow<List<NotForMe.Place>> = shared ?: synchronized(this) {
        shared ?: places(ctx.applicationContext).stateIn(app.caboose.agent.ContextEngine.scope, SharingStarted.Eagerly, emptyList()).also { shared = it }
    }

    /** A note with Undo for the chat's own snackbar, said where no folder page is there to show it. */
    val notes = MutableSharedFlow<Pair<String, suspend () -> Unit>>(extraBufferCapacity = 4)
    fun places(ctx: Context): Flow<List<NotForMe.Place>> = dao(ctx).all().map { l -> l.map { it.place() } }
    suspend fun list(ctx: Context): List<NotForMe.Place> = dao(ctx).once().map { it.place() }

    /** Adds the place now. Gives an undo that puts the list back as it was. */
    suspend fun add(ctx: Context, p: NotForMe.Place, now: Long = System.currentTimeMillis()): suspend () -> Unit {
        val d = dao(ctx)
        val (id, gone) = d.put(NotSuggested(name = p.name.trim(), address = p.address.trim(), host = NotForMe.host(p.host), phone = p.phone.trim(), reason = p.reason.trim(), at = now))
        return { d.delete(id); gone.forEach { d.insert(it) } }
    }

    /** Suggest again. Gives an undo that lists it again. */
    suspend fun remove(ctx: Context, p: NotForMe.Place): suspend () -> Unit {
        val d = dao(ctx)
        val gone = d.takeOut(p)
        return { gone.forEach { d.insert(it) } }
    }
}
