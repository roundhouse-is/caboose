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
    /** Blank until discovery was tried, else found, none, ask, refused, offline or error. */
    val calendarState: String = "",
    /** Plain words for a calendar discovery fault. */
    val calendarNote: String = "",
    /** When calendars were last looked for. */
    val calendarAt: Long = 0,
    /** A calendar server that wants the login and is not of the mail provider, see [app.caboose.calendar.LoginHosts]. Blank for none. */
    val calendarAsk: String = "",
    /** The person's answers: where the login may go, and where not. */
    val calendarYes: Set<String> = emptySet(),
    val calendarNo: Set<String> = emptySet(),
    /** The places of calendars that refused the login, see [app.caboose.calendar.CalendarHub.asked]. */
    val calendarRefused: Map<String, app.caboose.calendar.CalendarRefusal> = emptyMap(),
    /** How often in a row the server refused the stored sign-in, at times that lie apart, and when it did first. Two mark the mailbox, see [MailDoor]. */
    val refusals: Int = 0,
    val refusedAt: Long = 0,
    /** Since when this phone could not open the sealed record, 0 when it could. */
    val shutSince: Long = 0,
    /** Since when the server hung up at the sign-in or did not say whether the password is right, 0 when it did. */
    val silentSince: Long = 0,
    /** A certificate that waits for the person, with the fault that it made. */
    val cert: OwnCert? = null,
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
class MailCore(val auth: MailAuthStore, val store: MailStore, private val secrets: MailSecrets = MailSecrets.shared, val id: String = MailKeys.FIRST, clock: () -> Long = System::currentTimeMillis, connect: (MailAccount) -> ImapClient = { ImapClient.open(it) }, private val tell: (MailCore, MailException) -> Unit = { _, _ -> }) {
    private val clock = clock
    val door = MailDoor(this, clock, connect)
    /** One pass at a time, so the poller and the open connection do not both read past the same watermark. */
    val turn = Mutex()
    /** Another number after each new sign-in, so that a try which began before it writes nothing. */
    @Volatile var epoch = 0; private set

    /** Writes what came of a try that began in epoch [began]. False when nothing was written: the mailbox is off or gone, or was signed in to again meanwhile. */
    fun result(began: Int = epoch, f: (MailPrefs) -> MailPrefs): Boolean {
        var kept = false
        store.update { if (began != epoch || MailState.parse(it.state) == MailState.Disabled) it else { kept = true; f(it) } }
        return kept
    }

    /** [result] for a failed try. Whoever made it, what only the person can repair is told, once for each cause: from now on no job tries. */
    fun fault(f: MailException, began: Int = epoch, more: (MailPrefs) -> MailPrefs = { it }): Boolean {
        var new = false
        val kept = result(began) { p ->
            new = (f.fault.refused || f.fault == Fault.Cert) && Sync.shouldNotifyFault(p.faultNotified, f.fault.name)
            more(p).copy(state = MailState.write(MailState.of(f.fault)), checkedAt = now(), faultNotified = if (new) f.fault.name else p.faultNotified, cert = f.cert)
        }
        if (new) tell(this, f)
        return kept
    }

    /** Null when the account is not there any more. A record this phone can never open again reads as NeedsSignIn, also one that did not open for a day. */
    fun state(): MailState? {
        if (!auth.present()) return null
        val since = store.value.shutSince
        val lost = if (since > 0 && clock() - since >= SHUT_MS) auth.get() == null else auth.who() == null && auth.gone
        return if (lost) MailState.NeedsSignIn else MailState.parse(store.value.state)
    }

    /** What is saved for this account does not open any more, and only the person can bring it back. */
    fun lost(): Boolean = state() == MailState.NeedsSignIn && auth.who().let { it == null || store.value.shutSince > 0 }

    /** Marked by a version that took any no for a refused password. The stored sign-in was not tried a second time. */
    fun doubtful(): Boolean = store.value.let { p ->
        val s = MailState.parse(p.state)
        p.refusals < 2 && (s is MailState.Failed && s.fault.refused || s == MailState.NeedsSignIn && p.signInNote.isBlank()) && auth.who() != null
    }

    /** Not connected, and Caboose may try what is stored by itself. */
    fun waits(): Boolean = when (val s = state()) {
        null, MailState.Connected, MailState.Added, MailState.Disabled, MailState.NeedsSignIn -> false
        else -> !(s is MailState.Failed && s.fault.refused)
    }

    /** Worth a try when the person opens the page: [waits], or refused and not tried for [gapMs]. */
    fun away(gapMs: Long): Boolean = waits() || state().let { it == MailState.NeedsSignIn || it is MailState.Failed && it.fault.refused } && now() - store.value.checkedAt !in 0 until gapMs

    /** Since when there was no word about the password, once that lasts for hours. */
    fun silent(): Long? = store.value.run { silentSince.takeIf { it > 0 && checkedAt - it >= MailDoor.SILENT_MS && MailState.parse(state) == MailState.Failed(Fault.Other) } }

    internal fun now() = clock()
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
        val same = auth.who()?.imapHost?.trim().equals(a.imapHost.trim(), ignoreCase = true)
        // The answers were about the login of the old mail server. They end before the new one is there, so it never goes where they allowed.
        if (!same) store.update { it.copy(calendarYes = emptySet(), calendarNo = emptySet(), calendarAsk = "", calendarState = "", calendarNote = "") }
        auth.put(a)
        store.update { epoch++; it.copy(state = MailState.write(MailState.Connected), checkedAt = now, backoffMin = 0, nextAt = 0, faultNotified = "", signInNote = "", cert = null, refusals = 0, refusedAt = 0, shutSince = 0, silentSince = 0, calendarRefused = emptyMap()) }
        door.forget()
    }

    /** The person looked at [c]. The next try goes by it. */
    fun trust(c: OwnCert) { auth.get()?.let { auth.replace(it.copy(certs = it.certs + (c.place to c.print))) } }

    fun setState(s: MailState, now: Long) = store.update { it.copy(state = MailState.write(s), checkedAt = now) }

    /** Use [MailAccounts.remove], which also takes the account off the list. */
    internal fun remove() {
        auth.remove(); store.clear(); secrets.clear(id); CodeCards.shared.clearOf(id)
    }

    private companion object { const val SHUT_MS = 86_400_000L }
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
