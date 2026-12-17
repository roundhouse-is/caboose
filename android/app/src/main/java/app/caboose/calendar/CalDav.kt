package app.caboose.calendar

import app.caboose.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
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
)

/** One calendar object as the server holds it. */
data class CalDavItem(val href: String, val etag: String = "", val ics: String)

/** What became of a write: the object's address and its new ETag, when the server gives one. */
data class CalDavWritten(val href: String, val etag: String = "", val id: String = "")

/** A CalDAV failure in words the screen can show, with whether the password was refused and whether the phone was offline. */
class CalDavFault(message: String, val refused: Boolean = false, val offline: Boolean = false) : Exception(message)

/**
 * A small CalDAV (WebDAV) client: RFC 6764 discovery through /.well-known/caldav, the principal and the calendar home,
 * a calendar-query REPORT for events in a range, PUT for adding or changing one, and DELETE for Undo.
 */
class CalDav(private val http: OkHttpClient = Http.client) {
    private val client: OkHttpClient by lazy {
        http.newBuilder().callTimeout(25, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).writeTimeout(25, TimeUnit.SECONDS).build()
    }

    private val mediaCal = "text/calendar; charset=utf-8".toMediaType()
    private val mediaXml = "application/xml; charset=utf-8".toMediaType()

    private fun auth(user: String, password: String) = Credentials.basic(user, password, Charsets.UTF_8)

    private fun request(url: String, user: String, password: String, method: String, body: String? = null, depth: String? = null, headers: Map<String, String> = emptyMap()): Request =
        Request.Builder().url(url).header("Authorization", auth(user, password)).header("User-Agent", Http.agent)
            .header("Accept", "application/xml, text/calendar;q=0.9, */*;q=0.1")
            .apply {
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
        401, 403 -> CalDavFault("The calendar server refused the app password.", refused = true)
        else -> CalDavFault("$what did not answer as a calendar server (${if (code > 0) code else "no code"}).")
    }

    private var lastLocation: String? = null

    private suspend fun send(req: Request, what: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        try {
            client.newCall(req).execute().use { r ->
                lastLocation = r.header("Location")
                lastEtag = r.header("ETag").orEmpty()
                val body = r.body.string()
                r.code to body
            }
        } catch (e: IOException) {
            throw CalDavFault("Cannot reach the calendar server. Check the connection.", offline = true)
        }
    }

    /** Discovery in three steps: well-known, principal, calendar home. */
    suspend fun discover(base: String, user: String, password: String): List<RemoteCalendar> {
        val first = if (base.contains("/.well-known/caldav")) base else base.trimEnd('/') + "/.well-known/caldav"
        val principalXml = propfindBody("current-user-principal")
        val (principalStatus, principalBody, principalAt) = following(first, user, password, "PROPFIND", principalXml, "0", "Calendar discovery")
        if (principalStatus !in 200..299) fail(principalStatus, principalBody, "Calendar discovery")
        val principalHref = parseHref(principalBody, "current-user-principal") ?: parseResponseHrefs(principalBody).firstOrNull()
        var principal = principalHref?.let { resolve(principalAt, it) } ?: principalAt
        // Some servers give the home directly at the well-known address.
        val homeFromWellKnown = parseHref(principalBody, "calendar-home-set")
        val home: String = if (homeFromWellKnown != null) resolve(principalAt, homeFromWellKnown) else {
            val (status, body, at) = following(principal, user, password, "PROPFIND", propfindBody("calendar-home-set"), "0", "Calendar home")
            if (status !in 200..299) fail(status, body, "Calendar discovery")
            val href = parseHref(body, "calendar-home-set") ?: throw CalDavFault("This server has no calendar home for this account.")
            resolve(at, href)
        }
        val (status, body, at) = following(home, user, password, "PROPFIND", homeXml, "1", "Calendar list")
        if (status !in 200..299) fail(status, body, "Calendar list")
        val homePath = java.net.URI(home).path?.trimEnd('/').orEmpty()
        return parseCalendars(body, home, homePath)
    }

    private suspend fun following(urlIn: String, user: String, password: String, method: String, body: String?, depth: String?, what: String): Triple<Int, String, String> {
        var url = urlIn
        repeat(6) {
            val (status, text) = send(request(url, user, password, method, body, depth), what)
            if (status in listOf(301, 302, 303, 307, 308)) {
                val loc = lastLocation ?: throw CalDavFault("$what redirected without an address.")
                url = nextUrl(url, loc)
            } else return Triple(status, text, url)
        }
        throw CalDavFault("$what redirected too often.")
    }

    private fun resolve(base: String, href: String): String = java.net.URI(base).resolve(href.trim()).toString()

    /** The events in [from, to) from one calendar, expanded by the iCalendar reader. */
    suspend fun events(calendar: RemoteCalendar, from: Instant, to: Instant, user: String, password: String, zone: ZoneId = ZoneId.systemDefault()): List<Occurrence> =
        items(calendar, from, to, user, password).flatMap { Ical.occurrences(it.ics, from, to, calendar.name, zone) }

    suspend fun items(calendar: RemoteCalendar, from: Instant, to: Instant, user: String, password: String): List<CalDavItem> {
        val body = reportXml(from, to)
        val (status, text) = send(request(calendar.href, user, password, "REPORT", body, "1"), "Calendar events")
        if (status !in 200..299) fail(status, text, "Calendar events")
        return parseItems(text, calendar.href)
    }

    /** Finds the calendar object with this UID, for a change or a delete. */
    suspend fun find(calendar: RemoteCalendar, uid: String, user: String, password: String): CalDavItem? {
        val body = """<?xml version="1.0" encoding="utf-8" ?>
<c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
  <d:prop><d:getetag/><c:calendar-data/></d:prop>
  <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT">
    <c:prop-filter name="UID"><c:text-match collation="i;octet">${xmlEscape(uid)}</c:text-match></c:prop-filter>
  </c:comp-filter></c:comp-filter></c:filter>
</c:calendar-query>"""
        val (status, text) = send(request(calendar.href, user, password, "REPORT", body, "1"), "Calendar event")
        if (status !in 200..299) fail(status, text, "Calendar event")
        return parseItems(text, calendar.href).firstOrNull { Ical.uidOf(it.ics) == uid } ?: parseItems(text, calendar.href).firstOrNull()
    }

    /** Adds an event, or changes one when [href] is given. */
    suspend fun put(calendar: RemoteCalendar, uid: String, ics: String, user: String, password: String, href: String? = null, etag: String? = null): CalDavWritten {
        val target = href ?: (calendar.href.trimEnd('/') + "/" + uid.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".ics")
        val headers = HashMap<String, String>()
        if (etag != null) headers["If-Match"] = etag else if (href == null) headers["If-None-Match"] = "*"
        val (status, text) = send(request(target, user, password, "PUT", ics, headers = headers), "Calendar write")
        if (status !in 200..299) {
            if (status == 412) throw CalDavFault("This event changed in the calendar. Ask again.")
            fail(status, text, "Calendar write")
        }
        return CalDavWritten(target, lastEtag, uid)
    }

    suspend fun delete(href: String, etag: String?, user: String, password: String) {
        val headers = if (etag != null) mapOf("If-Match" to etag) else emptyMap()
        val (status, text) = send(request(href, user, password, "DELETE", headers = headers), "Calendar delete")
        if (status !in 200..299 && status != 404) fail(status, text, "Calendar delete")
    }

    private var lastEtag: String = ""

    /** The raw bytes of a Proton share link, or any plain iCalendar address. */
    suspend fun fetchIcs(url: String): String {
        val (status, text) = send(Request.Builder().url(url).header("User-Agent", Http.agent).header("Accept", "text/calendar, */*;q=0.8").get().build(), "Calendar link")
        if (status == 401 || status == 403 || status == 404 || status == 410) throw CalDavFault("Proton no longer shares this calendar.", refused = true)
        if (status !in 200..299) throw CalDavFault("The calendar link did not answer.")
        return text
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
    <cs:calendar-color/><d:getetag/>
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
            val name = props.firstOrNull { local(it) == "displayname" }?.textContent?.trim()?.takeIf { it.isNotEmpty() }
                ?: path.substringAfterLast('/').ifEmpty { "Calendar" }
            val color = props.firstOrNull { local(it) == "calendar-color" }?.textContent?.trim().orEmpty()
            out += RemoteCalendar(id = abs, name = name, href = abs, writable = writable, color = color)
        }
        return out
    }
}

/** Serializes one event as an RFC 5545 VCALENDAR for a CalDAV PUT. */
object IcalWrite {
    fun event(uid: String, title: String, begin: Long, end: Long, allDay: Boolean, place: String, notes: String, zone: ZoneId = ZoneId.systemDefault()): String {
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
            append("END:VEVENT\r\nEND:VCALENDAR\r\n")
        }
    }
}
