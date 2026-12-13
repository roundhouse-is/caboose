package app.caboose.messages

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.ZoneId

enum class Event { Read, Drafted, SentByYou, SentByCaboose, Cancelled, Dismissed, Expired, NeedsYou, Dropped, Fault }

/** One line of the activity log. It carries no message text, and no draft text: those die with the notification. */
@Serializable
data class LogEntry(val at: Long, val contact: String, val app: MsgApp, val event: Event, val note: String = "", val layer: String = "", val undoSecs: Int = 0)

@Serializable
data class MsgState(
    val on: Boolean = false,
    val consented: Boolean = false,
    val contacts: List<Contact> = emptyList(),
    val rules: List<Rule> = emptyList(),
    val pausedUntil: Long = 0,
    val retentionDays: Int = 30,
    /** Until then a message from someone new brings up a notification that offers to add them. */
    val askUntil: Long = 0,
    val ignoredDay: String = "",
    val ignored: Int = 0,
    /** Messages today whose sender Android hid, and nothing else about them. */
    val hiddenDay: String = "",
    val hidden: Int = 0,
    val counterDay: String = "",
    val perContact: Map<String, Int> = emptyMap(),
    val lastAuto: Map<String, Long> = emptyMap(),
    val undoStreak: Map<String, Int> = emptyMap(),
)

/**
 * Rules, allowlist, counters and the log. Own file `messages.xml`, left out of every backup, so auto-send is off after a restore.
 * The log is bounded and the whole store holds no message text.
 */
class MsgStore(ctx: Context) {
    private val sp: SharedPreferences = ctx.applicationContext.getSharedPreferences("messages", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    fun state(): MsgState = synchronized(lock) { sp.getString("state", null)?.let { runCatching { json.decodeFromString<MsgState>(it) }.getOrNull() } ?: MsgState() }
    fun update(f: (MsgState) -> MsgState) = synchronized(lock) { sp.edit().putString("state", json.encodeToString(f(state()))).apply() }

    fun log(): List<LogEntry> = synchronized(lock) { sp.getString("log", null)?.let { runCatching { json.decodeFromString<List<LogEntry>>(it) }.getOrNull() } ?: emptyList() }
    fun add(e: LogEntry) = synchronized(lock) { sp.edit().putString("log", json.encodeToString(Log.bound(log() + e, e.at, state().retentionDays))).apply() }
    fun clearLog(contact: String? = null) = synchronized(lock) {
        sp.edit().putString("log", json.encodeToString(if (contact == null) emptyList() else log().filter { it.contact != contact })).apply()
    }
    fun prune(now: Long) = synchronized(lock) { sp.edit().putString("log", json.encodeToString(Log.bound(log(), now, state().retentionDays))).apply() }

    fun today(now: Long = System.currentTimeMillis()): String = day(now)

    fun countHidden(now: Long) = update { s -> val d = today(now); if (s.hiddenDay == d) s.copy(hidden = s.hidden + 1) else s.copy(hiddenDay = d, hidden = 1) }
    fun countIgnored(now: Long) = update { s -> val d = today(now); if (s.ignoredDay == d) s.copy(ignored = s.ignored + 1) else s.copy(ignoredDay = d, ignored = 1) }
    fun counters(contactId: String, now: Long, recent: List<Long>, replied: Boolean): Counters {
        val s = state(); val d = today(now)
        val day = s.counterDay == d
        return Counters(
            contactToday = if (day) s.perContact[contactId] ?: 0 else 0,
            globalToday = if (day) s.perContact.values.sum() else 0,
            lastAutoAt = s.lastAuto[contactId] ?: 0, recentArrivals = recent, repliedToThis = replied,
        )
    }
    fun countAuto(contactId: String, now: Long) = update { s ->
        val d = today(now); val base = if (s.counterDay == d) s.perContact else emptyMap()
        s.copy(counterDay = d, perContact = base + (contactId to (base[contactId] ?: 0) + 1), lastAuto = s.lastAuto + (contactId to now))
    }

    companion object {
        @Volatile private var inst: MsgStore? = null
        fun day(now: Long): String = java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        fun get(ctx: Context): MsgStore = inst ?: synchronized(this) { inst ?: MsgStore(ctx).also { inst = it } }
    }
}

object Log {
    const val MAX_ENTRIES = 300
    /** Drops entries past retention, then keeps the newest [MAX_ENTRIES]. */
    fun bound(l: List<LogEntry>, now: Long, retentionDays: Int): List<LogEntry> =
        l.filter { now - it.at <= retentionDays.coerceIn(1, 365) * 86_400_000L }.takeLast(MAX_ENTRIES)
}
