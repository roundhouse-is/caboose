package app.caboose.calendar

import app.caboose.net.Http
import app.caboose.net.SameHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** One calendar found on a CalDAV server. [href] is its full collection URL. [writable] is false for read-only calendars. */
@kotlinx.serialization.Serializable
data class RemoteCalendar(
    val id: String,
    val name: String,
    val href: String,
    val writable: Boolean = true,
    val color: String = "",
    val account: String = "",
    /** The reminders that this calendar gives new events. Null when the server does not say. */
    val usual: UsualReminder? = null,
)

/** One calendar object as the server holds it. */
data class CalDavItem(val href: String, val etag: String = "", val ics: String)

/** What became of a write: the object's address and its new ETag, when the server gives one. */
data class CalDavWritten(val href: String, val etag: String = "", val id: String = "")

/**
 * A CalDAV failure in words the screen can show, with whether the password was refused and whether the phone was offline. [ask] is the
 * place that may get the login only when the person says so. [none]: no calendar server is there, seen without a login.
 */
class CalDavFault(message: String, val refused: Boolean = false, val offline: Boolean = false, val ask: String = "", val none: Boolean = false) : Exception(message)

/**
 * A small CalDAV (WebDAV) client: RFC 6764 discovery through /.well-known/caldav, the principal and the calendar home,
 * a calendar-query REPORT for events in a range, PUT for adding or changing one, and DELETE for Undo. Each request with a login asks
 * [LoginHosts.may] first, also after a redirect and for an address that the server named.
 */
class CalDav(private val http: OkHttpClient = Http.client) {
    private val client: OkHttpClient by lazy {
        http.newBuilder().callTimeout(25, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).writeTimeout(25, TimeUnit.SECONDS).build()
    }

    /** OkHttp would follow a redirect without asking [LoginHosts.may]. */
    private val still: OkHttpClient by lazy { client.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    private val mediaCal = "text/calendar; charset=utf-8".toMediaType()
    private val mediaXml = "application/xml; charset=utf-8".toMediaType()

    private fun auth(user: String, password: String) = Credentials.basic(user, password, Charsets.UTF_8)

    private fun request(url: HttpUrl, login: String?, method: String, body: String? = null, depth: String? = null, headers: Map<String, String> = emptyMap()): Request =
        Request.Builder().url(url).header("User-Agent", Http.agent)
            .header("Accept", "application/xml, text/calendar;q=0.9, */*;q=0.1")
            .apply {
                if (login != null) header("Authorization", login)
                if (depth != null) header("Depth", depth)
                headers.forEach { (k, v) -> header(k, v) }
            }
            .method(method, body?.toRequestBody(if (method == "PUT") mediaCal else mediaXml) ?: if (method == "PROPFIND" || method == "REPORT") "".toRequestBody(mediaXml) else null)
            .build()

    /** Refuse a redirect that leaves https, except when the stand-in runs on loopback in a test. */
    private fun nextUrl(current: String, location: String): String {
        val resolved = java.net.URI(current).resolve(location).toString()
        val here = java.net.URI(current); val there = java.net.URI(resolved)
        if (here.scheme == "https" && there.scheme == "http" && there.host !in setOf("127.0.0.1", "localhost")) {
            throw CalDavFault("The calendar server sent a plain http address. Caboose will not use it.")
        }
        return resolved
    }

    private fun fail(code: Int, body: String, what: String): Nothing = throw when (code) {
        401 -> CalDavFault("The calendar server refused the app password.", refused = true)
        403 -> CalDavFault("This calendar does not allow that.")
        else -> CalDavFault("$what did not answer as a calendar server (${if (code > 0) code else "no code"}).")
    }

    /** [login]: whether the request carried one. */
    private data class Answer(val code: Int, val body: String, val url: String, val etag: String, val location: String?, val dav: String, val challenge: String, val login: Boolean) {
        val ok get() = code in 200..299
        val calendars get() = dav.contains("calendar-access", true)
    }

    private suspend fun send(req: Request, by: OkHttpClient = still): Answer = withContext(Dispatchers.IO) {
        try {
            by.newCall(req).execute().use { r ->
                Answer(r.code, r.body.string(), req.url.toString(), r.header("ETag").orEmpty(), r.header(SameHost.ELSEWHERE) ?: r.header("Location"),
                    r.headers("DAV").joinToString(","), r.headers("WWW-Authenticate").joinToString(","), req.header("Authorization") != null)
            }
        } catch (e: IOException) {
            throw CalDavFault("Cannot reach the calendar server. Check the connection.", offline = true)
        }
    }

    /**
     * Discovery in three steps: well-known, principal, calendar home. A place that may not get the login is asked without it: a website there
     * ends in a fault with [CalDavFault.none], and a calendar server in one with [CalDavFault.ask]. What such a place says is never a result.
     * [guessed]: nobody named [base], so a website there is no fault either when it got the login.
     */
    suspend fun discover(base: String, user: String, password: String, hosts: LoginHosts = LoginHosts(), guessed: Boolean = false): List<RemoteCalendar> {
        fun nothing(a: Answer, what: String): Nothing = if (a.fault(guessed)) fail(a.code, a.body, what) else throw CalDavFault("No calendar server answered there.", none = true)
        val first = if (base.contains("/.well-known/caldav")) base else base.trimEnd('/') + "/.well-known/caldav"
        val principalXml = propfindBody("current-user-principal")
        suspend fun look(url: String, body: String, depth: String, what: String) = following(url, user, password, hosts, "PROPFIND", body, depth, what, search = true)
        val found = look(first, principalXml, "0", "Calendar discovery")
        if (!found.ok) nothing(found, "Calendar discovery")
        val principalBody = found.body; val principalAt = found.url
        val principalHref = parseHref(principalBody, "current-user-principal") ?: parseResponseHrefs(principalBody).firstOrNull()
        var principal = principalHref?.let { resolve(principalAt, it) } ?: principalAt
        // Some servers give the home directly at the well-known address.
        val homeFromWellKnown = parseHref(principalBody, "calendar-home-set")
        val home: String = if (homeFromWellKnown != null) resolve(principalAt, homeFromWellKnown) else {
            val a = look(principal, propfindBody("calendar-home-set"), "0", "Calendar home")
            if (!a.ok) nothing(a, "Calendar discovery")
            val href = parseHref(a.body, "calendar-home-set") ?: if (a.login && !guessed) throw CalDavFault("This server has no calendar home for this account.") else nothing(a, "Calendar discovery")
            resolve(a.url, href)
        }
        val list = look(home, homeXml, "1", "Calendar list")
        if (!list.ok) nothing(list, "Calendar list")
        val homePath = java.net.URI(home).path?.trimEnd('/').orEmpty()
        val all = parseCalendars(list.body, home, homePath)
        if (list.login) return all
        if (all.isEmpty()) nothing(list, "Calendar list")
        throw unasked(LoginHosts.place(list.url))
    }

    /**
     * Without a login the answer of a website is no fault of a calendar: there is none at that place. A site that is down is one, and so is
     * a refused login or a "no" of a calendar server.
     */
    private fun Answer.fault(guessed: Boolean) = code >= 500 || code == 408 || code == 429 || login && (!guessed || code == 401 || calendars && !ok)

    private fun unasked(place: String) = CalDavFault("Your mail password goes to $place only when you say so. Open this mailbox in Connections to answer.", ask = place)

    /** A 401 is a calendar server's when it says so itself, there or to OPTIONS. Any website can have a login. */
    private suspend fun wantsLogin(a: Answer, url: HttpUrl): Boolean = a.code == 401 && a.challenge.contains("Basic", true) &&
        (a.calendars || parseDocument(a.body)?.namespaceURI == "DAV:" || send(request(url, null, "OPTIONS")).calendars)

    /** [search]: a place that may not get the login is asked without one. Else nothing goes there, because an event would go with it. */
    private suspend fun following(urlIn: String, user: String, password: String, hosts: LoginHosts, method: String, body: String?, depth: String?, what: String, headers: Map<String, String> = emptyMap(), search: Boolean = false): Answer {
        var url = urlIn
        repeat(6) {
            val at = url.toHttpUrlOrNull() ?: throw CalDavFault("The calendar address is not valid.")
            val may = hosts.may(at)
            if (!may && !at.isHttps) throw CalDavFault("The calendar server sent a plain http address. Caboose will not use it.")
            if (!may && !search) throw unasked(LoginHosts.place(at))
            val a = send(request(at, if (may) auth(user, password) else null, method, body, depth, headers))
            if (a.code in listOf(301, 302, 303, 307, 308)) {
                val loc = a.location ?: throw CalDavFault("$what redirected without an address.")
                url = nextUrl(url, loc)
            } else if (!may && wantsLogin(a, at)) throw unasked(LoginHosts.place(at))
            else return a
        }
        throw CalDavFault("$what redirected too often.")
    }

    private fun resolve(base: String, href: String): String = java.net.URI(base).resolve(href.trim()).toString()

    /** The events in [from, to) from one calendar, expanded by the iCalendar reader. */
    suspend fun events(calendar: RemoteCalendar, from: Instant, to: Instant, user: String, password: String, zone: ZoneId = ZoneId.systemDefault(), hosts: LoginHosts = LoginHosts()): List<Occurrence> =
        items(calendar, from, to, user, password, hosts).flatMap { i ->
            val all = Ical.occurrences(i.ics, from, to, calendar.name, zone)
            if (all.isEmpty()) all else runCatching { IcalEdit.facts(i.ics, setOf(calendar.account)) }.getOrNull().let { f -> all.onEach { it.facts = f } }
        }

    suspend fun items(calendar: RemoteCalendar, from: Instant, to: Instant, user: String, password: String, hosts: LoginHosts = LoginHosts()): List<CalDavItem> {
        val body = reportXml(from, to)
        val a = following(calendar.href, user, password, hosts, "REPORT", body, "1", "Calendar events")
        if (!a.ok) fail(a.code, a.body, "Calendar events")
        return parseItems(a.body, a.url)
    }

    /** Finds the calendar object with this UID, for a change or a delete. */
    suspend fun find(calendar: RemoteCalendar, uid: String, user: String, password: String, hosts: LoginHosts = LoginHosts()): CalDavItem? {
        val body = """<?xml version="1.0" encoding="utf-8" ?>
<c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
  <d:prop><d:getetag/><c:calendar-data/></d:prop>
  <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT">
    <c:prop-filter name="UID"><c:text-match collation="i;octet">${xmlEscape(uid)}</c:text-match></c:prop-filter>
  </c:comp-filter></c:comp-filter></c:filter>
</c:calendar-query>"""
        val a = following(calendar.href, user, password, hosts, "REPORT", body, "1", "Calendar event")
        if (!a.ok) fail(a.code, a.body, "Calendar event")
        return parseItems(a.body, a.url).firstOrNull { Ical.uidOf(it.ics) == uid } ?: parseItems(a.body, a.url).firstOrNull()
    }

    /** Adds an event, or changes one when [href] is given. [fresh]: only where none stands by now. */
    suspend fun put(calendar: RemoteCalendar, uid: String, ics: String, user: String, password: String, href: String? = null, etag: String? = null, hosts: LoginHosts = LoginHosts(), fresh: Boolean = href == null): CalDavWritten {
        val target = href ?: (calendar.href.trimEnd('/') + "/" + uid.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".ics")
        val headers = HashMap<String, String>()
        if (etag != null) headers["If-Match"] = etag else if (fresh) headers["If-None-Match"] = "*"
        // An event that was read has lost the ends of its lines in the XML around it.
        val a = following(target, user, password, hosts, "PUT", ics.replace(Regex("\r?\n"), "\r\n"), null, "Calendar write", headers)
        if (!a.ok) {
            if (a.code == 412) throw CalDavFault("This event changed in the calendar. Ask again.")
            fail(a.code, a.body, "Calendar write")
        }
        return CalDavWritten(target, a.etag, uid)
    }

    suspend fun delete(href: String, etag: String?, user: String, password: String, hosts: LoginHosts = LoginHosts()) {
        val headers = if (etag != null) mapOf("If-Match" to etag) else emptyMap()
        val a = following(href, user, password, hosts, "DELETE", null, null, "Calendar delete", headers)
        if (!a.ok && a.code != 404) fail(a.code, a.body, "Calendar delete")
    }

    /** The raw bytes of a Proton share link, or any plain iCalendar address. */
    suspend fun fetchIcs(url: String): String {
        val a = send(Request.Builder().url(url).header("User-Agent", Http.agent).header("Accept", "text/calendar, */*;q=0.8").get().build(), client)
        if (a.code == 404 || a.code == 410) throw CalDavFault("Proton no longer shares this calendar.", refused = true)
        if (a.code == 401 || a.code == 403) throw CalDavFault("This calendar link does not let Caboose in.")
        if (!a.ok) throw CalDavFault("The calendar link did not answer.")
        return a.body
    }

    private fun propfindBody(vararg props: String): String {
        val body = props.joinToString("") { when (it) {
            "current-user-principal" -> "<d:current-user-principal/>"
            "calendar-home-set" -> "<c:calendar-home-set/>"
            else -> "<d:$it/>"
        } }
        return """<?xml version="1.0" encoding="utf-8" ?><d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:prop>$body</d:prop></d:propfind>"""
    }

    private val homeXml = """<?xml version="1.0" encoding="utf-8" ?>
<d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:cs="http://calendarserver.org/ns/">
  <d:prop>
    <d:resourcetype/><d:displayname/><c:supported-calendar-component-set/><d:current-user-privilege-set/>
    <cs:calendar-color/><d:getetag/><c:default-alarm-vevent-datetime/><c:default-alarm-vevent-date/>
  </d:prop>
</d:propfind>"""

    private fun reportXml(from: Instant, to: Instant): String {
        val fmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
        val s = fmt.format(from); val e = fmt.format(to)
        return """<?xml version="1.0" encoding="utf-8" ?>
<c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
  <d:prop><d:getetag/><c:calendar-data/></d:prop>
  <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT">
    <c:time-range start="$s" end="$e"/>
  </c:comp-filter></c:comp-filter></c:filter>
</c:calendar-query>"""
    }

    private fun xmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun parseDocument(xml: String): Element? {
        if (!xml.contains("<")) return null
        return runCatching {
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = true
            runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { f.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { f.isExpandEntityReferences = false }
            val d = f.newDocumentBuilder().parse(xml.byteInputStream())
            d.documentElement
        }.getOrNull()
    }

    private fun local(e: Element?): String = e?.localName ?: e?.nodeName?.substringAfter(':').orEmpty()
    private fun children(e: Element): List<Element> = (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }
    private fun descendants(e: Element, name: String): List<Element> {
        val out = ArrayList<Element>()
        fun walk(n: Node) {
            val kids = n.childNodes
            for (i in 0 until kids.length) {
                val c = kids.item(i)
                if (c is Element) { if (local(c).equals(name, true)) out += c; walk(c) }
            }
        }
        walk(e); return out
    }

    private fun parseHref(xml: String, propName: String): String? {
        val root = parseDocument(xml) ?: return null
        val holder = descendants(root, propName).firstOrNull { it.parentNode is Element && local(it.parentNode as Element) == "prop" || descendants(it, "href").isNotEmpty() }
            ?: descendants(root, propName).firstOrNull() ?: return null
        val href = descendants(holder, "href").firstOrNull()?.textContent?.trim()
            ?: if (local(holder) == "href") holder.textContent.trim() else null
        return href?.takeIf { it.isNotEmpty() }
    }

    private fun parseResponseHrefs(xml: String): List<String> {
        val root = parseDocument(xml) ?: return emptyList()
        return descendants(root, "response").mapNotNull { r -> children(r).firstOrNull { local(it) == "href" }?.textContent?.trim()?.takeIf { it.isNotEmpty() } }
    }

    private fun parseItems(xml: String, base: String): List<CalDavItem> {
        val root = parseDocument(xml) ?: return emptyList()
        if (xml.contains("BEGIN:VCALENDAR") && !xml.contains("<")) return listOf(CalDavItem(base, "", xml))
        return descendants(root, "response").mapNotNull { r ->
            val href = children(r).firstOrNull { local(it) == "href" }?.textContent?.trim()?.takeIf { it.isNotEmpty() }?.let { resolve(base, it) } ?: return@mapNotNull null
            val props = descendants(r, "prop").flatMap { children(it) }
            val ics = props.firstOrNull { local(it) == "calendar-data" }?.textContent ?: return@mapNotNull null
            val etag = props.firstOrNull { local(it) == "getetag" }?.textContent?.trim().orEmpty()
            if (!ics.contains("BEGIN:VCALENDAR")) return@mapNotNull null
            CalDavItem(href, etag, ics)
        }
    }

    private fun parseCalendars(xml: String, base: String, homePath: String): List<RemoteCalendar> {
        val root = parseDocument(xml) ?: return emptyList()
        val out = ArrayList<RemoteCalendar>()
        for (r in descendants(root, "response")) {
            val href = children(r).firstOrNull { local(it) == "href" }?.textContent?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val abs = resolve(base, href)
            val path = java.net.URI(abs).path?.trimEnd('/').orEmpty()
            if (homePath.isNotEmpty() && path == homePath) continue
            val props = descendants(r, "propstat").filter { ps -> children(ps).firstOrNull { local(it) == "status" }?.textContent?.contains(" 200 ") == true }.flatMap { ps -> children(ps).firstOrNull { local(it) == "prop" }?.let(::children).orEmpty() }
                .ifEmpty { descendants(r, "prop").flatMap(::children) }
            val types = props.firstOrNull { local(it) == "resourcetype" }?.let { rt -> descendants(rt, "calendar").isNotEmpty() } ?: false
            if (!types) continue
            val comps = props.firstOrNull { local(it) == "supported-calendar-component-set" }
            val supportsEvents = comps == null || descendants(comps, "comp").any { it.getAttribute("name").equals("VEVENT", true) }
            if (!supportsEvents) continue
            val privilege = props.firstOrNull { local(it) == "current-user-privilege-set" }
            val writable = if (privilege == null) true else descendants(privilege, "privilege").any { p ->
                descendants(p, "write").isNotEmpty() || descendants(p, "write-content").isNotEmpty() || descendants(p, "all").isNotEmpty() || descendants(p, "bind").isNotEmpty()
            }
            val name = props.firstOrNull { local(it) == "displayname" }?.textContent?.let(CalendarLabels::name)?.takeIf { it.isNotEmpty() }
                ?: path.substringAfterLast('/').let(CalendarLabels::name).ifEmpty { "Calendar" }
            val color = props.firstOrNull { local(it) == "calendar-color" }?.textContent?.trim().orEmpty()
            fun alarm(n: String) = props.firstOrNull { local(it) == n }?.textContent?.let(IcalWrite::usual)
            val usual = UsualReminder(alarm("default-alarm-vevent-datetime"), alarm("default-alarm-vevent-date")).takeIf { it != UsualReminder() }
            out += RemoteCalendar(id = abs, name = name, href = abs, writable = writable, color = color, usual = usual)
        }
        return out
    }
}

/** Serializes one event as an RFC 5545 VCALENDAR for a CalDAV PUT. */
object IcalWrite {
    fun trigger(minutes: Int) = "TRIGGER:${if (minutes < 0) "" else "-"}PT${kotlin.math.abs(minutes)}M"
    fun event(uid: String, title: String, begin: Long, end: Long, allDay: Boolean, place: String, notes: String, zone: ZoneId = ZoneId.systemDefault(), remind: Int? = null): String {
        fun escape(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;")
        val fmtDate = DateTimeFormatter.ofPattern("yyyyMMdd")
        val fmtStamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
        val start: String; val stop: String
        if (allDay) {
            val d0 = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
            val d1 = Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate().let { if (it <= d0) d0.plusDays(1) else it }
            start = "DTSTART;VALUE=DATE:${d0.format(fmtDate)}"
            stop = "DTEND;VALUE=DATE:${d1.format(fmtDate)}"
        } else {
            val b = Instant.ofEpochMilli(begin); val e = Instant.ofEpochMilli(maxOf(end, begin + 1000))
            start = "DTSTART:$fmtStamp".let { "DTSTART;TZID=${zone.id}:${b.atZone(zone).format(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))}" }
            stop = "DTEND;TZID=${zone.id}:${e.atZone(zone).format(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"))}".let { if (b.atZone(zone).offset == ZoneOffset.UTC) "DTEND:${fmtStamp.format(e)}" else it }
        }
        val head = if (allDay) start to stop else start to stop
        return buildString {
            append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Caboose//EN\r\nBEGIN:VEVENT\r\n")
            append("UID:").append(uid).append("\r\n")
            append("DTSTAMP:").append(fmtStamp.format(Instant.now())).append("\r\n")
            append(head.first).append("\r\n").append(head.second).append("\r\n")
            append("SUMMARY:").append(escape(title)).append("\r\n")
            if (place.isNotBlank()) append("LOCATION:").append(escape(place)).append("\r\n")
            if (notes.isNotBlank()) append("DESCRIPTION:").append(escape(notes)).append("\r\n")
            if (remind != null) append("BEGIN:VALARM\r\nACTION:DISPLAY\r\nDESCRIPTION:${escape(title)}\r\n${trigger(remind)}\r\nEND:VALARM\r\n")
            append("END:VEVENT\r\nEND:VCALENDAR\r\n")
        }
    }

    private val trigger = Regex("^TRIGGER((?:;[^:\\r\\n]*)?):([+-]?)P(?:(\\d+)W)?(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?)?\\s*$", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val noAlarm = Regex("^ACTION:NONE", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    /** The same with [EventCard.NONE] for a calendar that says it gives none. */
    fun usual(alarm: String): Int? = minutes(alarm) ?: EventCard.NONE.takeIf { noAlarm.containsMatchIn(alarm) }
    /** How many minutes before the start the first reminder of [alarm] comes, a VALARM as a server states its default. Null when it has none. */
    fun minutes(alarm: String): Int? = alarm.split("BEGIN:VALARM").drop(1).filterNot { noAlarm.containsMatchIn(it) }.firstNotNullOfOrNull { a ->
        val m = trigger.find(a)?.groupValues?.takeUnless { "RELATED=END" in it[1].uppercase() } ?: return@firstNotNullOfOrNull null
        fun n(i: Int) = m[i].toIntOrNull() ?: 0
        val all = n(3) * 10_080 + n(4) * 1_440 + n(5) * 60 + n(6)
        if (m[2] == "-") all else -all
    }
}
