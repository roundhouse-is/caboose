package app.caboose.folders

import android.content.Context
import app.caboose.data.Prefs
import java.io.File

/**
 * Which folders are locked and when they were last unlocked or left. A locked folder shows nothing until the person unlocks
 * it, and asks again after [AWAY_MS] away. Free of Android for the timer rule.
 */
object FolderLock {
    const val AWAY_MS = 5 * 60_000L
    private const val FILE = "folder_lock"

    /** True when a locked folder has to ask for the screen lock: never unlocked, or away for five minutes. */
    fun required(locked: Boolean, unlockedAt: Long, leftAt: Long, now: Long): Boolean =
        locked && (unlockedAt <= 0L || (leftAt > 0L && now - leftAt >= AWAY_MS))

    private data class State(val locked: Boolean, val unlockedAt: Long, val leftAt: Long)

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun state(ctx: Context, id: Long): State {
        val a = sp(ctx)
        return State(a.getBoolean("locked:$id", false), a.getLong("unlocked:$id", 0L), a.getLong("left:$id", 0L))
    }

    private fun put(ctx: Context, id: Long, s: State) {
        sp(ctx).edit()
            .putBoolean("locked:$id", s.locked)
            .putLong("unlocked:$id", s.unlockedAt)
            .putLong("left:$id", s.leftAt)
            .apply()
    }

    fun locked(ctx: Context, id: Long): Boolean = state(ctx, id).locked

    fun lock(ctx: Context, id: Long) {
        val s = state(ctx, id); put(ctx, id, State(locked = true, unlockedAt = 0L, leftAt = s.leftAt))
    }

    fun unlock(ctx: Context, id: Long, now: Long) {
        val s = state(ctx, id); put(ctx, id, State(locked = s.locked, unlockedAt = now, leftAt = 0L))
    }

    fun unlocked(ctx: Context, id: Long, now: Long): Boolean {
        val s = state(ctx, id)
        return !required(s.locked, s.unlockedAt, s.leftAt, now)
    }

    fun left(ctx: Context, id: Long, now: Long) {
        val s = state(ctx, id); if (!s.locked) return
        put(ctx, id, s.copy(leftAt = now))
    }

    fun closed(ctx: Context, id: Long, now: Long) {
        val s = state(ctx, id); if (!s.locked) return
        put(ctx, id, State(true, 0L, now))
    }

    /** Locks that came with a backup or vanish with the folder. */
    fun forget(ctx: Context, id: Long) = sp(ctx).edit().remove("locked:$id").remove("unlocked:$id").remove("left:$id").apply()

    /** True when this phone has a screen lock to ask for. */
    fun hasScreenLock(ctx: Context): Boolean = ctx.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true
}
