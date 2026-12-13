package app.caboose.mem

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * How far one chat has been sent: the last message id, how many messages Mem holds, and when. [at] is 0 when nothing was sent.
 * [space] is where the chat lives in Mem, blank for the default space. It is null while nothing has gone out, and in state from
 * before spaces, when everything went to the default one.
 */
@Serializable
data class SyncCursor(val upTo: Long, val count: Long, val at: Long, val space: String? = null) {
    val home get() = space ?: if (at > 0) "" else null
}

/** Ids and times only, never a title or message text. */
@Serializable
data class MemSyncState(
    /** When sync was turned on. A chat with no message since then is left alone. */
    val since: Long = 0,
    /** The address the cursors belong to. */
    val server: String = "",
    val cursors: Map<String, SyncCursor> = emptyMap(),
    /** Chats the user set to "do not sync". */
    val skip: Set<String> = emptySet(),
    /** Chats that started while Mem did not answer. They use local memory for good. */
    val offline: Set<String> = emptySet(),
    /** Chats Mem refused, and when to try them again. */
    val retryAt: Map<String, Long> = emptyMap(),
    val lastAt: Long = 0,
    val lastChats: Int = 0,
    val error: String = "",
) {
    /** A different address may be a different Mem, so every chat is sent in full again. Import skips what is already there. */
    fun forServer(url: String) = if (url == server) this else copy(server = url, cursors = emptyMap(), retryAt = emptyMap())

    fun only(ids: Set<String>) = copy(cursors = cursors.filterKeys { it in ids }, retryAt = retryAt.filterKeys { it in ids }, offline = offline.filterTo(mutableSetOf()) { it in ids })
}

open class MemSyncStore(initial: MemSyncState = MemSyncState(), private val save: (MemSyncState) -> Unit = {}) {
    private val _flow = MutableStateFlow(initial)
    val flow: StateFlow<MemSyncState> = _flow
    val value get() = _flow.value

    @Synchronized fun update(f: (MemSyncState) -> MemSyncState) {
        val next = f(_flow.value)
        if (next == _flow.value) return
        _flow.update { next }
        save(next)
    }

    companion object {
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "mem_sync"
        private val json = Json { ignoreUnknownKeys = true }
        @Volatile private var inst: MemSyncStore? = null

        fun get(ctx: Context): MemSyncStore = inst ?: synchronized(this) {
            inst ?: run {
                val sp = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                val old = sp.getString("state", null)?.let { runCatching { json.decodeFromString<MemSyncState>(it) }.getOrNull() } ?: MemSyncState()
                MemSyncStore(old) { sp.edit().putString("state", json.encodeToString(it)).apply() }.also { inst = it }
            }
        }
    }
}
