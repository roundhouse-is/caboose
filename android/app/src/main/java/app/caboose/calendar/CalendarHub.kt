package app.caboose.calendar

import android.content.Context
import app.caboose.data.Prefs
import app.caboose.mail.AccountKind
import app.caboose.mail.Fault
import app.caboose.mail.MailAccount
import app.caboose.mail.MailBuilder
import app.caboose.mail.MailCore
import app.caboose.mail.MailDoor
import app.caboose.mail.MailHub
import app.caboose.mail.MailLookup
import app.caboose.mail.MailName
import app.caboose.mail.MailPrefs
import app.caboose.mail.MailState
import app.caboose.mail.Providers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.Instant
import java.time.ZoneId

/** One calendar that comes from a mail account, with the account it belongs to. */
data class RemoteEntry(
    val accountId: String,
    val accountLabel: String,
    val calendar: RemoteCalendar,
    val key: String,
)

/** One Proton share link calendar. Read only. */
data class ProtonEntry(val link: ProtonLink, val url: String, val key: String)

/** The login of a mailbox and where it may go. [epoch] is the sign-in it belongs to, see [MailCore.epoch]. */
class CalendarCredential(val user: String, val password: String, val hosts: LoginHosts, val epoch: Int = 0)

/**
 * How often in a row a place refused the login, at times that lie apart, when it did last and when first. [tried] is a later try that ended
 * in another fault, 0 when there was none.
 */
@kotlinx.serialization.Serializable
data class CalendarRefusal(val times: Int = 0, val at: Long = 0, val since: Long = 0, val tried: Long = 0) {
    /** The last try, however it ended. */
    val last get() = maxOf(at, tried)

    /**
     * What a person asks for rests for a minute. What Caboose does [alone] rests half an hour after the first no, as at the mail server, then a
     * day: a server that is asked often locks the account.
     */
    fun rests(now: Long, alone: Boolean) = now - at in 0 until if (!alone) MINUTE_MS else if (times < 2) MailDoor.SECOND_MS else 24 * 3_600_000L

    companion object {
        const val MINUTE_MS = 60_000L
        fun again(was: CalendarRefusal?, now: Long) = CalendarRefusal((was?.times ?: 0) + 1, now, was?.since ?: now)
    }
}

/** Display labels for calendar sources. Never returns an email address. */
object CalendarLabels {
    /** The name of a calendar as its server gives it, on one short line, so it cannot pass for words of Caboose. */
    fun name(raw: String): String = CalendarRead.flat(raw, 40)

    fun remote(box: MailName.Box, all: List<MailName.Box>): String =
        MailName.of(box, all).takeIf { it.isNotBlank() && '@' !in it }.orEmpty().ifBlank { "Mail account" }

    fun phone(calendar: PhoneCalendar, all: List<PhoneCalendar>, mailBoxes: List<MailName.Box>): String {
        val raw = calendar.account.trim()
        if (raw.isEmpty() || raw == calendar.name) return ""
        if ('@' !in raw) return raw
        val key = Providers.key(raw)
        mailBoxes.firstOrNull { Providers.key(it.address) == key }?.let { return remote(it, mailBoxes) }
        val pool = if (all.any { Providers.key(it.account) == key }) all else all + calendar
        val boxes = pool.asSequence()
            .filter { '@' in it.account && mailBoxes.none { m -> Providers.key(m.address) == Providers.key(it.account) } }
            .distinctBy { Providers.key(it.account) }
            .map { MailName.Box(it.account, providerOf(it.account, it.accountType)) }
            .toList()
        val box = MailName.Box(raw, providerOf(raw, calendar.accountType))
        return MailName.of(box, boxes).takeIf { it.isNotBlank() && '@' !in it }.orEmpty().ifBlank { "Mail account" }
    }

    private fun providerOf(address: String, accountType: String): String {
        val t = accountType.lowercase()
        val known = Providers.match(address)?.name
        return when {
            known == "Gmail" || t == "com.google" -> "Google account"
            Providers.microsoft(address) || "microsoft" in t || "outlook" in t || "office365" in t -> "Microsoft account"
            "exchange" in t -> "Exchange account"
            known != null -> known
            else -> "Other"
        }
    }
}

/** Finds and reads calendars that come from a mail account over CalDAV, and calendars shared by a Proton link. */
object CalendarHub {
    private val http = CalDav()
    const val KEY_PREFIX = "caldav:"
    const val PROTON_PREFIX = "proton:"

    fun calendarKey(accountId: String, calendarId: String) = "$KEY_PREFIX$accountId:$calendarId"
    fun protonKey(id: String) = "$PROTON_PREFIX$id"

    /** The address where an account's CalDAV service is found: known providers first, else the domain's well-known path. */
    fun discoveryBase(account: MailAccount, providerCalDav: String = ""): String {
        if (providerCalDav.isNotBlank()) return providerCalDav
        val domain = Providers.domain(account.address)
        return if (domain.isBlank()) "" else "https://$domain"
    }

    /** The CalDAV base for a known provider name, or blank. */
    fun providerBase(providerName: String): String = when (providerName) {
        "iCloud" -> "https://caldav.icloud.com"
        "Fastmail" -> "https://caldav.fastmail.com"
        "Kagi Mail" -> "https://mail.kagimail.com"
        else -> ""
    }

    /** Uses the account's app password, with the same user name as mail. iCloud also accepts the short name when the full one is refused. */
    suspend fun discover(account: MailAccount, base: String = providerBase(account.provider), client: CalDav = http, hosts: LoginHosts = LoginHosts(account.imapHost)): List<RemoteCalendar> {
        val where = base.ifBlank { discoveryBase(account) }
        if (where.isBlank()) return emptyList()
        val user = account.username.ifBlank { account.address }
        return try {
            client.discover(where, user, account.secret, hosts, guessed = base.isBlank())
        } catch (e: CalDavFault) {
            if (e.refused && '@' in user && account.provider == "iCloud") {
                client.discover(where, user.substringBefore('@'), account.secret, hosts)
            } else throw e
        }.map { it.copy(account = account.address) }
    }

    /**
     * Looks for calendars with the account's saved password and records what it found. Never throws: a calendar fault does not stop mail.
     * [named] gives the address that a domain names for its calendars.
     */
    suspend fun syncAccount(ctx: Context, core: MailCore, client: CalDav = http, now: Long = System.currentTimeMillis(), named: suspend (String) -> String = MailLookup::calendarServer) {
        // A search that began before a new sign-in, or before the mailbox was switched off or removed, writes nothing. The number comes
        // before the login, which could be the old one otherwise.
        val began = core.epoch
        val account = runCatching { core.account() }.getOrNull() ?: return
        if (account.kind != AccountKind.imap_password) return
        // The mail server did not take this login just now. Until it is clear whether it is still good, no other server is tried with it.
        if (core.state() == MailState.Failed(Fault.RefusedOnce)) return
        if (LoginHosts.google(account.imapHost)) {
            core.result(began) { it.copy(calendarState = "none", calendarNote = "", calendarAsk = "", calendarAt = now) }
            return
        }
        try {
            val base = providerBase(account.provider).ifBlank { named(MailBuilder.host(Providers.domain(account.address))) }
            val hosts = LoginHosts(account.imapHost, core.store.value.calendarYes)
            val found = discover(account, base, client, hosts)
            val looked = LoginHosts.place(base.ifBlank { discoveryBase(account) }); val own = LoginHosts.place("https://${account.imapHost.trim()}")
            core.result(began) { p ->
                // Stored calendars that wait for an answer stay until it comes, and those at the mail server itself or an agreed place that this
                // search did not look at.
                val seen = found.map { LoginHosts.place(it.href) }.toSet()
                val open = p.caldavCalendars.filter { c -> (waits(c.href, hosts) || LoginHosts.place(c.href).let { it !in seen && (it in p.calendarYes || it == own && it != looked) }) && found.none { it.id == c.id } }
                val kept = (found + open).filter { LoginHosts.place(it.href) !in p.calendarNo }
                p.copy(caldavCalendars = kept, calendarState = if (kept.isEmpty()) "none" else "found", calendarNote = "", calendarAsk = "", calendarAt = now, calendarRefused = p.calendarRefused - seen - SEARCH)
            }
        } catch (e: CalDavFault) {
            val state = when { e.ask.isNotEmpty() -> "ask"; e.refused -> "refused"; e.offline -> "offline"; else -> "error" }
            core.result(began) { p ->
                if (e.none || e.ask in p.calendarNo) p.copy(calendarState = if (p.caldavCalendars.isEmpty()) "none" else p.calendarState.ifEmpty { "found" }, calendarNote = "", calendarAsk = "", calendarAt = now, calendarRefused = p.calendarRefused - SEARCH)
                else if (e.ask.isEmpty()) p.copy(calendarState = state, calendarNote = e.message.orEmpty(), calendarAt = now,
                    calendarRefused = if (e.refused) p.calendarRefused + (SEARCH to CalendarRefusal.again(p.calendarRefused[SEARCH], now)) else p.calendarRefused)
                else p.copy(calendarState = state, calendarNote = "", calendarAsk = e.ask, calendarAt = now)
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            core.result(began) { it.copy(calendarState = "error", calendarNote = e.message.orEmpty(), calendarAt = now) }
        }
    }

    private const val AGAIN_MS = 24 * 3_600_000L
    /** Where a refusal of the search is kept in [MailPrefs.calendarRefused], which has places otherwise. */
    private const val SEARCH = ""

    /** The refusal that the page of the mailbox tells: of the stored calendars, or of the search while there are none. */
    fun refused(p: MailPrefs): CalendarRefusal? {
        if (p.caldavCalendars.isEmpty()) return when (p.calendarState) {
            "refused" -> p.calendarRefused[SEARCH] ?: CalendarRefusal(1, p.calendarAt, p.calendarAt)
            // The try after it did not get an answer to the login.
            "offline", "error" -> p.calendarRefused[SEARCH]?.copy(tried = p.calendarAt)
            else -> null
        }
        val all = p.caldavCalendars.map { LoginHosts.place(it.href) }.distinct().mapNotNull { p.calendarRefused[it] }
        return all.minByOrNull { it.since }?.copy(at = all.maxOf { it.at }, tried = all.maxOf { it.tried })
    }

    /** The person wants what [refused] tells to be tried again. At most once a minute, the page says when the last try was. */
    suspend fun tryAgain(ctx: Context, core: MailCore, client: CalDav = http, now: Long = System.currentTimeMillis(), named: suspend (String) -> String = MailLookup::calendarServer) {
        val p = core.store.value
        if (p.caldavCalendars.isEmpty()) {
            if (refused(p)?.rests(now, alone = false) != true) syncAccount(ctx, core, client, now, named)
            return
        }
        val cred = credential(ctx, core.id) ?: return
        val from = Instant.ofEpochMilli(now)
        for (c in p.caldavCalendars.filter { LoginHosts.place(it.href) in p.calendarRefused }.distinctBy { LoginHosts.place(it.href) }) {
            // What went wrong is kept by [asked], and the page shows it.
            try { asked(core, cred, c.href, now) { client.events(c, from, from.plusSeconds(86_400), cred.user, cred.password, ZoneId.systemDefault(), cred.hosts) } } catch (_: CalDavFault) {}
        }
    }

    /** Whether opening the mailbox looks for calendars: the first time, after a search that was cut off or had no connection, and once a day while there are none. */
    fun due(p: MailPrefs, now: Long): Boolean = p.calendarAsk.isEmpty() &&
        (p.calendarState.isEmpty() || p.caldavCalendars.isEmpty() && (p.calendarState == "offline" || now - p.calendarAt !in 0 until AGAIN_MS))

    private fun waits(href: String, hosts: LoginHosts) = href.toHttpUrlOrNull()?.let { it.isHttps && !hosts.may(it) } == true

    /** What the person has to be asked for this account: first about calendars that were found the old way, with the login, at a place that is not the provider's. */
    fun ask(account: MailAccount, p: MailPrefs): CalendarAsk? {
        if (account.kind != AccountKind.imap_password) return null
        val hosts = LoginHosts(account.imapHost, p.calendarYes)
        val place = p.caldavCalendars.firstOrNull { waits(it.href, hosts) }?.let { LoginHosts.place(it.href) } ?: p.calendarAsk.ifEmpty { return null }
        return CalendarAsk(place, account.address, account.imapHost, p.caldavCalendars.filter { LoginHosts.place(it.href) == place }.map { CalendarLabels.name(it.name) })
    }

    /** Keeps the person's answer about [place]. A yes looks for calendars there at once, a no takes the ones there off the list. */
    suspend fun answer(ctx: Context, core: MailCore, place: String, yes: Boolean, client: CalDav = http, now: Long = System.currentTimeMillis(), named: suspend (String) -> String = MailLookup::calendarServer) {
        var look = false
        core.store.update { p ->
            // A server at another place goes on waiting for its own answer.
            val ask = if (p.calendarAsk == place) "" else p.calendarAsk
            look = yes && (p.calendarAsk == place || p.caldavCalendars.isEmpty())
            // The blank state makes the next opening look again when this search is cut off.
            if (yes) p.copy(calendarYes = p.calendarYes + place, calendarNo = p.calendarNo - place, calendarAsk = ask, calendarState = if (look) "" else p.calendarState)
            else p.caldavCalendars.filter { LoginHosts.place(it.href) != place }.let { left ->
                p.copy(calendarNo = p.calendarNo + place, calendarAsk = ask, caldavCalendars = left, calendarState = if (left.isEmpty() && ask.isEmpty()) "none" else p.calendarState, calendarAt = now)
            }
        }
        if (!look) return
        syncAccount(ctx, core, client, now, named)
        core.store.update { if (it.calendarState == "none") it.copy(calendarNote = "No calendars were found at $place.") else it }
    }

    /** Every CalDAV calendar of the mail accounts, including those of accounts that are switched off. */
    fun all(ctx: Context): List<RemoteEntry> {
        val cores = MailHub.accounts(ctx).all
        val boxes = cores.map { MailName.Box(it.address, it.auth.who()?.provider ?: "Other") }
        return cores.zip(boxes).flatMap { (core, box) ->
            val prefs = core.store.value
            val label = CalendarLabels.remote(box, boxes)
            prefs.caldavCalendars.map { c -> RemoteEntry(core.id, label, c, calendarKey(core.id, c.id)) }
        }
    }

    fun enabled(ctx: Context): List<RemoteEntry> {
        val off = Prefs.get(ctx).value.remoteCalendarsOff
        return all(ctx).filter { it.key !in off }
    }

    fun writable(ctx: Context): List<RemoteEntry> {
        val off = Prefs.get(ctx).value.remoteCalendarsOff
        return all(ctx).filter { it.key !in off && it.calendar.writable && credential(ctx, it.accountId) != null }
    }

    fun credential(ctx: Context, accountId: String): CalendarCredential? {
        val core = MailHub.accounts(ctx).get(accountId) ?: return null
        if (!core.ready()) return null
        val began = core.epoch
        val a = core.account() ?: return null
        if (a.kind != AccountKind.imap_password || a.secret.isBlank()) return null
        return CalendarCredential(a.imapUser.ifBlank { a.username.ifBlank { a.address } }, a.secret, LoginHosts(a.imapHost, core.store.value.calendarYes), began)
    }

    /**
     * Every request that takes the login to a stored calendar at [href] goes through here. It waits for half an hour after the mail server
     * refused the login once, and after a no of the calendar server, see [CalendarRefusal]. That no says nothing about the mailbox: calendars
     * can be closed while mail works. [alone] is for what nobody asked for just now.
     */
    suspend fun <T> asked(core: MailCore, cred: CalendarCredential, href: String, now: Long = System.currentTimeMillis(), alone: Boolean = false, what: suspend () -> T): T {
        val place = LoginHosts.place(href)
        // Nobody may be left who tries the mailbox again, so only the time counts.
        if (core.state() == MailState.Failed(Fault.RefusedOnce) && now - core.store.value.refusedAt in 0 until MailDoor.SECOND_MS)
            throw CalDavFault("The mail server of this account did not let Caboose in just now. Ask again in half an hour, or tap Try again on the page of this mailbox in Connections.")
        if (core.store.value.calendarRefused[place]?.rests(now, alone) == true)
            throw CalDavFault(if (alone) "The calendar server refused the app password. Caboose tries it again later." else "The calendar server refused the app password just now. Ask again in a minute.", refused = true)
        // A new sign-in meanwhile: what the old login met says nothing about it.
        fun note(f: (Map<String, CalendarRefusal>) -> Map<String, CalendarRefusal>) = core.store.update { if (cred.epoch == core.epoch) it.copy(calendarRefused = f(it.calendarRefused)) else it }
        try {
            return what().also { if (place in core.store.value.calendarRefused) note { it - place } }
        } catch (e: CalDavFault) {
            if (e.refused) note { it + (place to CalendarRefusal.again(it[place], now)) }
            else if (place in core.store.value.calendarRefused) note { m -> m[place]?.let { m + (place to it.copy(tried = now)) } ?: m }
            throw e
        }
    }

    /** Why there is no login for the calendars of this mail account. */
    internal fun away(core: MailCore?): String = if (core != null && core.ready() && core.account() == null) "the saved password of its mail account does not open on this phone now."
        else "its mail account is not connected or needs a sign in."

    fun protonLinks(ctx: Context): List<ProtonEntry> = protonLinks(ProtonLinks.of(ctx), Prefs.get(ctx).value.remoteCalendarsOff)
    /** One whose link does not open has a blank address. It stays in the list, so that a look can say that it was not read. */
    internal fun protonLinks(store: ProtonLinks, off: Set<String>): List<ProtonEntry> =
        store.all().map { l -> ProtonEntry(l, store.secret(l.id), protonKey(l.id)) }.filter { it.key !in off }
    internal const val LINK_SHUT = "its saved link does not open on this phone now."

    fun allProton(ctx: Context): List<ProtonEntry> {
        val store = ProtonLinks.of(ctx)
        return store.all().map { l -> ProtonEntry(l, store.secret(l.id), protonKey(l.id)) }
    }

    /** True when there is at least one calendar to read: on this phone, through a mail account, or by a Proton link. */
    fun hasReadable(ctx: Context): Boolean = runCatching {
        val asked = android.Manifest.permission.READ_CALENDAR in Prefs.get(ctx).value.askedPerms
        (CalendarAccess.has(ctx) && CalendarRead.calendars(ctx).isNotEmpty()) ||
            !asked ||
            all(ctx).any { it.key !in Prefs.get(ctx).value.remoteCalendarsOff } ||
            protonLinks(ctx).isNotEmpty()
    }.getOrDefault(false)

    /** True when at least one calendar takes new events. Read-only Proton links and calendars do not count. */
    fun hasWritable(ctx: Context): Boolean = runCatching {
        val asked = android.Manifest.permission.WRITE_CALENDAR in Prefs.get(ctx).value.askedPerms
        (CalendarAccess.has(ctx, write = true) && phoneWritable(ctx)) ||
            !asked ||
            writable(ctx).isNotEmpty()
    }.getOrDefault(false)

    private fun phoneWritable(ctx: Context): Boolean = runCatching {
        val off = Prefs.get(ctx).value.calendarsOff
        val cols = arrayOf(android.provider.CalendarContract.Calendars._ID)
        ctx.contentResolver.query(android.provider.CalendarContract.Calendars.CONTENT_URI, cols,
            "${android.provider.CalendarContract.Calendars.VISIBLE} = 1 AND ${android.provider.CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${android.provider.CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}", null, null)?.use { c ->
            var any = false
            while (c.moveToNext()) if (c.getLong(0) !in off) any = true
            any
        } ?: false
    }.getOrDefault(false)

    /** Reads all enabled calendars from accounts and Proton links, and says which could not be read. [alone]: nobody asked just now. */
    suspend fun occurrences(ctx: Context, from: Instant, to: Instant, off: Set<String>, zone: ZoneId, client: CalDav = http, now: Long = System.currentTimeMillis(), alone: Boolean = false): Pair<List<Occurrence>, List<String>> = withContext(Dispatchers.IO) {
        val out = ArrayList<Occurrence>()
        val missed = ArrayList<String>()
        val accounts = MailHub.accounts(ctx)
        for (entry in all(ctx)) {
            if (entry.key in off) continue
            val label = CalendarLabels.name(entry.calendar.name).ifBlank { "Calendar" }
            val core = accounts.get(entry.accountId)
            val cred = credential(ctx, entry.accountId)
            if (core == null || cred == null) {
                missed += "$label was not read: ${away(core)}"
                continue
            }
            try {
                out += asked(core, cred, entry.calendar.href, now, alone) { client.events(entry.calendar, from, to, cred.user, cred.password, zone, cred.hosts) }.onEach { it.entry = entry.key }
            } catch (e: CalDavFault) {
                missed += "$label was not read: ${e.message}"
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                missed += "$label was not read: the calendar server did not answer."
            }
        }
        val store = ProtonLinks.of(ctx)
        for (entry in protonLinks(ctx)) {
            val label = entry.link.name
            if (entry.url.isBlank()) { missed += "$label was not read: $LINK_SHUT"; continue }
            try {
                val ics = client.fetchIcs(entry.url)
                out += Ical.occurrences(ics, from, to, label, zone)
                if (entry.link.fault.isNotEmpty()) store.update(entry.link.id) { it.copy(fault = "", checkedAt = System.currentTimeMillis()) }
            } catch (e: CalDavFault) {
                val line = if (e.refused) "Proton no longer shares this calendar." else e.message.orEmpty().ifBlank { "The calendar link did not answer." }
                store.update(entry.link.id) { it.copy(fault = line, checkedAt = System.currentTimeMillis()) }
                missed += "$label was not read: $line"
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                missed += "$label was not read: the calendar link did not answer."
            }
        }
        out to missed
    }
}
