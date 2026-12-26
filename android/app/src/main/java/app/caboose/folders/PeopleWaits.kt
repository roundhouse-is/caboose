package app.caboose.folders

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import app.caboose.net.Json
import kotlinx.serialization.decodeFromString

/** The messages that [PeopleDesk] still has to read, so that one is not lost when the app is killed or no server answers. Only their numbers are kept, never their words. */
object PeopleWaits {
    /** [again] when it is read for the second time, which is the last. */
    @Serializable data class One(val chat: String, val message: Long, val asked: Boolean = false, val again: Boolean = false)
    private const val KEY = "waits"
    private fun store(ctx: Context) = ctx.getSharedPreferences("people_waits", Context.MODE_PRIVATE)

    @Synchronized fun all(ctx: Context): List<One> = store(ctx).getString(KEY, null)?.let { runCatching { Json.decodeFromString<List<One>>(it) }.getOrNull() }.orEmpty()
    @Synchronized fun put(ctx: Context, one: One) = save(ctx, all(ctx).filterNot { it.chat == one.chat && it.message == one.message } + one)
    @Synchronized fun drop(ctx: Context, chat: String, message: Long) = all(ctx).let { l -> l.filterNot { it.chat == chat && it.message == message }.let { if (it.size < l.size) save(ctx, it) } }
    private fun save(ctx: Context, l: List<One>) { store(ctx).edit().putString(KEY, Json.encodeToString(l)).commit() }
}
