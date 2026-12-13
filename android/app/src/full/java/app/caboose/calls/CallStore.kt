package app.caboose.calls

import android.content.Context
import android.content.SharedPreferences
import app.caboose.messages.MsgStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class CallEvent(val word: String) {
    Missed("Missed call"), ToMessages("Text opened in Messages"), ToWhatsApp("Text opened in WhatsApp"), DialPad("Dial pad opened"),
    ReminderSet("Reminder set"), Folded("No card, they wrote to you"),
}

/** One line of the calls log: time, person and event. No number and no draft text. */
@Serializable
data class CallLog(val at: Long, val name: String, val event: CallEvent)

/** A phone app notice that was not recognised. Shown under details, so it holds no name or text. */
@Serializable
data class OddNotice(val pkg: String, val category: String, val channelId: String)

@Serializable
data class CallsState(
    val on: Boolean = false,
    val consented: Boolean = false,
    val people: List<CallPerson> = emptyList(),
    val pausedUntil: Long = 0,
    /** Package to the last time one of its notices was recognised as a missed call. */
    val recognised: Map<String, Long> = emptyMap(),
    val matchedAt: Long = 0,
    /** Missed calls today whose caller Android hid. */
    val hiddenDay: String = "",
    val hidden: Int = 0,
    val odd: List<OddNotice> = emptyList(),
    /** Person id to the time the reminder is due. */
    val reminders: Map<String, Long> = emptyMap(),
) {
    fun hiddenToday(day: String) = if (hiddenDay == day) hidden else 0
    fun hide(day: String) = copy(hiddenDay = day, hidden = hiddenToday(day) + 1)
    val watched get() = people.count { it.followUp }
    /** The phone app is judged by the one in use now: another default app starts unconfirmed. */
    fun phoneSeen(dialer: String?): Long? = listOfNotNull(recognised[dialer.orEmpty()], recognised[MissedCalls.TELECOM]).maxOrNull()
    fun oddOf(dialer: String?) = odd.filter { it.pkg == dialer }
    fun label(granted: Boolean, dialer: String?, now: Long) =
        CallsLabel.of(on, granted, watched, pausedUntil > now, phoneSeen(dialer) != null, oddOf(dialer).size)
}

/** Switches, people, reminders and the log. In `messages.xml` next to the allowlist, so it is left out of every backup. */
class CallStore(ctx: Context) {
    private val msg = MsgStore.get(ctx)
    private val sp: SharedPreferences = ctx.applicationContext.getSharedPreferences("messages", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    fun state(): CallsState = synchronized(lock) { sp.getString("calls", null)?.let { runCatching { json.decodeFromString<CallsState>(it) }.getOrNull() } ?: CallsState() }
    fun update(f: (CallsState) -> CallsState) = synchronized(lock) { sp.edit().putString("calls", json.encodeToString(f(state()))).apply() }
    fun person(id: String?) = state().people.firstOrNull { it.id == id }

    fun log(): List<CallLog> = synchronized(lock) { sp.getString("callsLog", null)?.let { runCatching { json.decodeFromString<List<CallLog>>(it) }.getOrNull() } ?: emptyList() }
    fun add(e: CallLog) = save(bound(log() + e, e.at, msg.state().retentionDays))
    fun prune(now: Long) = save(bound(log(), now, msg.state().retentionDays))
    fun clearLog() = save(emptyList())
    private fun save(l: List<CallLog>) = synchronized(lock) { sp.edit().putString("callsLog", json.encodeToString(l)).apply() }

    companion object {
        @Volatile private var inst: CallStore? = null
        fun get(ctx: Context): CallStore = inst ?: synchronized(this) { inst ?: CallStore(ctx).also { inst = it } }

        /** The limits of the message log. */
        fun bound(l: List<CallLog>, now: Long, days: Int) =
            l.filter { now - it.at <= days.coerceIn(1, 365) * 86_400_000L }.takeLast(app.caboose.messages.Log.MAX_ENTRIES)
    }
}
