package app.caboose.mail

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** action: `notify` is the only one a rule carries; a reminder has its own record. */
@Serializable
data class WatchRule(
    val id: String, val label: String,
    val from: String = "", val domain: String = "", val subjectWords: List<String> = emptyList(),
    val hasAttachment: Boolean = false, val textCondition: String = "", val action: String = "notify",
)

/** Only the thread reference, the due time and the person's address: never the text. */
@Serializable
data class Reminder(val id: String, val threadRef: String, val person: String, val due: Long, val label: String = "")

@Serializable data class Retry(val uid: Long, val ruleId: String, val since: Long)
@Serializable data class Activity(val at: Long, val label: String, val event: String)

/** Everything that is not a secret and not mail text. Kept in its own file so the backup rules can exclude it by name. */
@Serializable
data class MailPrefs(
    val read: Boolean = true,
    val watch: Boolean = true,
    val send: Boolean = false,
    val state: String = "Added",
    val checkedAt: Long = 0,
    val inbox: Int = 0,
    val rules: List<WatchRule> = emptyList(),
    val reminders: List<Reminder> = emptyList(),
    val uidValidity: Long = 0,
    val lastUid: Long = 0,
    val lastOk: Long = 0,
    val backoffMin: Int = 0,
    val nextAt: Long = 0,
    val retries: List<Retry> = emptyList(),
    val activity: List<Activity> = emptyList(),
    val retentionDays: Int = 30,
    /** In auto mode, still ask before a send to an address that appeared only in mail text. */
    val askMailRecipients: Boolean = true,
    /** The cause of the last fault notification, so one cause raises one notification. */
    val faultNotified: String = "",
    /** The OAuth client this account signed in with, an id and no secret. Blank means the one built into the app. A token is renewed only by the client that got it. */
    val googleClientId: String = "",
    val microsoftClientId: String = "",
    /** Blank means `common`. */
    val microsoftTenant: String = "",
    /** Hold an IMAP IDLE connection in a foreground service. Off by default; polling stays the default. */
    val watchContinuously: Boolean = false,
    /** Plain words for why the last OAuth sign-in ended, shown with the SIGN IN lamp. */
    val signInNote: String = "",
    /** The CalDAV calendars found with this account's app password. */
    val caldavCalendars: List<app.caboose.calendar.RemoteCalendar> = emptyList(),
    /** Blank until discovery was tried, else found, none, refused, offline or error. */
    val calendarState: String = "",
    /** Plain words for a calendar discovery fault. */
    val calendarNote: String = "",
)

class MailStore(private val kv: Kv, id: String = MailKeys.FIRST) {
    private val key = MailKeys.state(id)
    private var gone = false
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<MailPrefs> get() = _flow
    val value: MailPrefs get() = _flow.value

    private fun load() = kv.get(key)?.let { runCatching { json.decodeFromString<MailPrefs>(it) }.getOrNull() } ?: MailPrefs()

    @Synchronized fun update(f: (MailPrefs) -> MailPrefs) {
        // A pass that was running when the account was removed still reports here.
        if (gone) return
        val n = f(_flow.value)
        kv.put(key, json.encodeToString(n)); _flow.value = n
    }

    /** Logs an event. The label is the rule's name or an account label, never sender text or a subject. */
    fun log(now: Long, label: String, event: String) = update { p ->
        val keep = now - p.retentionDays * 86_400_000L
        p.copy(activity = (p.activity + Activity(now, label.take(60), event.take(60))).filter { it.at >= keep }.takeLast(200))
    }

    /** For good: the account this belongs to is removed. */
    @Synchronized fun clear() { gone = true; kv.remove(key); _flow.value = MailPrefs() }

    companion object {
        /** Named in res/xml/backup_rules.xml and data_extraction_rules.xml. */
        const val FILE = "mail_state"
    }
}

/** One account and its state, as the rest of the app sees them. */
class MailCore(val auth: MailAuthStore, val store: MailStore, private val secrets: MailSecrets = MailSecrets.shared, val id: String = MailKeys.FIRST) {
    /** One pass at a time, so the poller and the open connection do not both read past the same watermark. */
    val turn = Mutex()

    /** Null when the account is not there any more. A record this phone cannot open reads as NeedsSignIn. */
    fun state(): MailState? {
        if (!auth.present()) return null
        if (auth.who() == null) return MailState.NeedsSignIn
        return MailState.parse(store.value.state)
    }

    fun ready(): Boolean = state()?.hasCredentials == true
    fun account(): MailAccount? = if (ready()) auth.get() else null
    /** Blank when the record cannot be opened. */
    val address: String get() = auth.who()?.address.orEmpty()

    fun connect(a: MailAccount, clients: MailClients = MailClients()) {
        auth.put(a)
        store.update { MailPrefs(state = MailState.write(MailState.Connected), googleClientId = clients.google, microsoftClientId = clients.microsoft, microsoftTenant = clients.tenant) }
    }

    /** A new password or token for the same account: rules and reminders stay. */
    fun reauth(a: MailAccount, now: Long) {
        auth.put(a)
        store.update { it.copy(state = MailState.write(MailState.Connected), checkedAt = now, backoffMin = 0, nextAt = 0, faultNotified = "", signInNote = "") }
    }

    fun setState(s: MailState, now: Long) = store.update { it.copy(state = MailState.write(s), checkedAt = now) }

    /** Use [MailAccounts.remove], which also takes the account off the list. */
    internal fun remove() {
        auth.remove(); store.clear(); secrets.clear(id); CodeCards.shared.clearOf(id)
    }
}

/** Addresses that showed up in mail text read during this process. A send to one is a send nobody typed. */
object MailTaint {
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val TTL_MS = 3_600_000L

    fun note(text: String, now: Long = System.currentTimeMillis()) { MailText.addresses(text).forEach { seen[it] = now } }
    fun clear() = seen.clear()
    fun tainted(address: String, now: Long = System.currentTimeMillis()): Boolean = seen[address.trim().lowercase()]?.let { now - it < TTL_MS } == true

    /** True when an approval must be asked even in auto mode. [headerAddresses] (the sender of the message being answered) are not tainted. */
    fun forcesGate(recipients: List<String>, enabled: Boolean, headerAddresses: Set<String> = emptySet(), now: Long = System.currentTimeMillis()): Boolean =
        enabled && recipients.any { it.lowercase() !in headerAddresses && tainted(it, now) }
}
