package app.caboose.mem

import app.caboose.agent.IMAGE_PLACEHOLDER
import app.caboose.agent.replayable
import app.caboose.data.ChatHead
import app.caboose.data.Message
import app.caboose.ui.splitDocs
import java.security.MessageDigest
import java.time.Instant

/** One message as Mem stores it. [externalId] is what makes a repeated import add nothing. */
data class ThreadLine(val role: String, val content: String, val at: Long, val externalId: String)

/** Part of a thread. With [expected] set it is a suffix for a thread that holds that many messages; without, Mem compares and adds what is missing. */
data class ThreadPush(val threadId: String, val title: String, val lines: List<ThreadLine>, val expected: Long? = null, val space: String = "") {
    /** The same for a retry of the same suffix, so a lost answer does not add it twice. */
    val retryKey get() = MemSyncPlan.sha("$threadId|$expected|" + lines.joinToString("|") { it.externalId })
}

/** The rules of thread sync, with no network, clock or storage. */
object MemSyncPlan {
    const val QUIET_MS = 10 * 60_000L
    const val RETRY_MS = 60 * 60_000L
    private const val MAX_LINES = 128
    private const val MAX_CHARS = 400_000

    fun threadId(chat: String) = "caboose-$chat"

    /** Scheduled runs are stored as chats too, and are not the user's conversations. */
    private fun normal(chat: String) = !chat.startsWith("auto-")

    /** When this chat may be sent, or null if it has nothing to send. */
    private fun dueAt(h: ChatHead, st: MemSyncState): Long? =
        if (st.since == 0L || !normal(h.id) || h.id in st.skip || h.lastAt < st.since || h.lastId <= (st.cursors[h.id]?.upTo ?: 0)) null
        else maxOf(h.lastAt + QUIET_MS, st.retryAt[h.id] ?: 0)

    fun due(heads: List<ChatHead>, st: MemSyncState, now: Long): List<ChatHead> = heads.filter { h -> dueAt(h, st)?.let { it <= now } == true }

    /** How long until the next chat is due, or null when none is waiting. */
    fun nextDelay(heads: List<ChatHead>, st: MemSyncState, now: Long): Long? =
        heads.mapNotNull { dueAt(it, st) }.minOrNull()?.let { (it - now).coerceIn(0, RETRY_MS) }

    /** What was said, as text. Tool steps, cards, errors, file bodies and images stay on the phone. */
    fun lines(msgs: List<Message>): List<ThreadLine> = msgs.filter(::replayable).mapNotNull { m ->
        val (typed, files) = splitDocs(m.content)
        val words = typed.trim() + files.joinToString("") { "\n[attached: ${it.first}]" }
        val text = when {
            m.kind != "image" -> words
            m.role == "assistant" -> "[image] $words"
            else -> words.ifBlank { IMAGE_PLACEHOLDER }
        }.trim()
        if (text.isEmpty()) null else ThreadLine(m.role, text, m.createdAt, "caboose-${m.id}-${sha(m.role + text).take(12)}")
    }

    fun chunks(lines: List<ThreadLine>): List<List<ThreadLine>> {
        val out = mutableListOf<List<ThreadLine>>()
        var cur = mutableListOf<ThreadLine>(); var size = 0
        lines.forEach { l ->
            if (cur.isNotEmpty() && (cur.size == MAX_LINES || size + l.content.length > MAX_CHARS)) { out += cur; cur = mutableListOf(); size = 0 }
            cur += l; size += l.content.length
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()
    fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** The saved chats. A temporary chat lives in another database, so it cannot appear here. */
interface ChatSource {
    suspend fun heads(): List<ChatHead>
    suspend fun title(chat: String): String?
    suspend fun messages(chat: String): List<Message>
}

/** One run over the chats that are due. [allowed] is read again before every request, so switching off stops a run. */
class MemSyncPass(
    private val chats: ChatSource, private val store: MemSyncStore, private val server: String,
    private val send: suspend (ThreadPush) -> Long, private val allowed: () -> Boolean, private val now: () -> Long = System::currentTimeMillis,
    /** The space for a chat that is not in Mem yet. */
    private val space: () -> String = { "" },
    /** Whether Mem says that a space is no longer there. */
    private val gone: suspend (String) -> Boolean = { false },
) {
    /** Returns false when Mem could not be used at all, so nothing more can be sent for now. */
    suspend fun run(): Boolean {
        val heads = chats.heads()
        store.update { st -> st.forServer(server).let { if (heads.isEmpty()) it else it.only(heads.mapTo(mutableSetOf()) { h -> h.id }) } }
        var sent = 0; var error = ""; var usable = true
        for (h in MemSyncPlan.due(heads, store.value, now())) {
            try { if (one(h.id)) sent++ } catch (e: MemException) {
                error = e.message.orEmpty()
                if (e.kind != MemException.Kind.Failed) { usable = false; break }
                store.update { it.copy(retryAt = it.retryAt + (h.id to now() + MemSyncPlan.RETRY_MS)) }
            }
        }
        store.update { it.copy(error = error, lastAt = if (sent > 0) now() else it.lastAt, lastChats = if (sent > 0) sent else it.lastChats) }
        return usable
    }

    private fun may(chat: String) = allowed() && chat !in store.value.skip

    private fun mark(chat: String, c: SyncCursor) = store.update { it.copy(cursors = it.cursors + (chat to c), retryAt = it.retryAt - chat) }

    private suspend fun one(chat: String): Boolean {
        val title = chats.title(chat) ?: return false
        val msgs = chats.messages(chat)
        val last = msgs.lastOrNull()?.id ?: return false
        // A chat stays in the space it first went to, whatever is chosen later, so that no thread is spread over two. Only if that space is gone does it start again.
        val had = store.value.cursors[chat]?.takeUnless { c -> c.home.orEmpty().let { it.isNotEmpty() && gone(it) } }
        val fresh = msgs.filter { it.id > (had?.upTo ?: 0) }
        if (MemSyncPlan.lines(fresh).isEmpty()) { mark(chat, SyncCursor(last, had?.count ?: 0, had?.at ?: 0, had?.space)); return false }
        val id = MemSyncPlan.threadId(chat)
        val home = had?.home ?: space()
        if (had != null && had.at > 0) {
            try {
                var count = had.count
                val parts = MemSyncPlan.chunks(MemSyncPlan.lines(fresh))
                for (p in parts) { if (!may(chat)) return false; count = send(ThreadPush(id, title, p, expected = count, space = home)) }
                mark(chat, SyncCursor(last, count, now(), home))
                return true
            } catch (e: MemException) {
                // The thread was deleted or changed in Mem. The full import below repairs it and adds nothing twice.
                if (e.kind != MemException.Kind.Failed) throw e
            }
        }
        var count = 0L; var taken = false
        for (p in MemSyncPlan.chunks(MemSyncPlan.lines(msgs))) {
            if (!may(chat)) return false
            // Noted before the first part goes out: a run that stops half way, or whose answer is lost, goes on in the same space.
            if (had?.home == null && !taken) store.update { it.copy(cursors = it.cursors + (chat to SyncCursor(had?.upTo ?: 0, 0, 0, home))) }
            try { count = send(ThreadPush(id, title, p, space = home)) } catch (e: MemException) {
                // Nothing of this chat is there, so it may still go to another space.
                if (!taken && had?.home == null && !e.lost) store.update { it.copy(cursors = if (had == null) it.cursors - chat else it.cursors + (chat to had)) }
                throw e
            }
            taken = true
        }
        mark(chat, SyncCursor(last, count, now(), home))
        return true
    }
}
