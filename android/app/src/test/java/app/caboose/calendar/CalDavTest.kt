package app.caboose.calendar

import app.caboose.MockWebServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

/** A stand-in CalDAV server built from the shared fixture; no real account is ever used. */
class CalDavTest {
    private val vectors = Json.parseToJsonElement(javaClass.getResource("/caldav.json")!!.readText()).jsonObject
    private val discovery = vectors["discovery"]!!.jsonObject
    private val user = discovery["user"]!!.jsonPrimitive.content
    private val password = discovery["password"]!!.jsonPrimitive.content

    private fun ics(file: String) = javaClass.getResource("/$file")!!.readText()

    private class FakeServer(private val user: String, private val password: String, private val ics: String) {
        val server = MockWebServer()
        val lastPut = AtomicReference<Pair<String, String>>()
        val lastDelete = AtomicReference<String>()
        val requests = java.util.Collections.synchronizedList(ArrayList<String>())
        val base: String get() = server.url("/").toString().trimEnd('/')
        var passwordOk = true
        var findHref = ""

        private fun xml(body: String): MockResponse = MockResponse().setResponseCode(207).setHeader("Content-Type", "application/xml; charset=utf-8").setBody(body)

        fun start() {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    val method = request.method.orEmpty()
                    requests += "$method $path"
                    val auth = request.getHeader("Authorization").orEmpty()
                    val expected = "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray())
                    val publicShare = method == "GET" && path.startsWith("/share/")
                    if (!publicShare && (!passwordOk || auth != expected)) return MockResponse().setResponseCode(401).setHeader("WWW-Authenticate", "Basic realm=\"stand-in\"")
                    if (method == "PROPFIND" && path == "/.well-known/caldav") {
                        return xml("""<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/.well-known/caldav</d:href><d:propstat><d:prop><d:current-user-principal><d:href>/principals/alex/</d:href></d:current-user-principal></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""")
                    }
                    if (method == "PROPFIND" && path == "/principals/alex/") {
                        return xml("""<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav"><d:response><d:href>/principals/alex/</d:href><d:propstat><d:prop><c:calendar-home-set><d:href>/calendars/alex/</d:href></c:calendar-home-set></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""")
                    }
                    if (method == "PROPFIND" && path == "/calendars/alex/") {
                        return xml("""<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:cs="http://calendarserver.org/ns/">
 <d:response><d:href>/calendars/alex/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/calendars/alex/work/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>Work</d:displayname><c:supported-calendar-component-set><c:comp name="VEVENT"/></c:supported-calendar-component-set><d:current-user-privilege-set><d:privilege><d:write/></d:privilege><d:privilege><d:read/></d:privilege></d:current-user-privilege-set><cs:calendar-color>#336699FF</cs:calendar-color><c:default-alarm-vevent-datetime>BEGIN:VALARM
ACTION:DISPLAY
TRIGGER:-PT30M
END:VALARM</c:default-alarm-vevent-datetime></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/calendars/alex/family/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>Family</d:displayname><c:supported-calendar-component-set><c:comp name="VEVENT"/></c:supported-calendar-component-set><d:current-user-privilege-set><d:privilege><d:read/></d:privilege></d:current-user-privilege-set></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/calendars/alex/notes/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:displayname>Notes</d:displayname></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
</d:multistatus>""")
                    }
                    if (method == "REPORT") {
                        val href = findHref.ifEmpty { "/calendars/alex/work/event.ics" }
                        val item = """<d:response><d:href>$href</d:href><d:propstat><d:prop><d:getetag>"etag-1"</d:getetag><c:calendar-data>${ics.replace("&", "&amp;").replace("<", "&lt;")}</c:calendar-data></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"""
                        return xml("""<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">$item</d:multistatus>""")
                    }
                    if (method == "PUT") {
                        lastPut.set(path to request.body.readUtf8())
                        return MockResponse().setResponseCode(201).setHeader("ETag", "\"new-1\"")
                    }
                    if (method == "DELETE") {
                        lastDelete.set(path)
                        return MockResponse().setResponseCode(204)
                    }
                    if (method == "GET" && path == "/share/family.ics") {
                        return MockResponse().setResponseCode(200).setHeader("Content-Type", "text/calendar; charset=utf-8").setBody(ics)
                    }
                    if (method == "GET" && path == "/share/gone.ics") {
                        return MockResponse().setResponseCode(404)
                    }
                    return MockResponse().setResponseCode(404)
                }
            }
            server.start()
        }

        fun stop() = server.close()
    }

    private fun withServer(icsFile: String = "caldav-recurring.ics", block: suspend (FakeServer, CalDav) -> Unit) = runBlocking {
        val fake = FakeServer(user, password, ics(icsFile)); fake.start()
        try { block(fake, CalDav()) } finally { fake.stop() }
    }

    @Test fun discoveryFindsThePrincipalHomeAndCalendarsWithWriteFlags() = withServer { fake, caldav ->
        val list = caldav.discover(fake.base, user, password)
        // The account's own saved app password is what the calendar sees; no second sign-in.
        val account = app.caboose.mail.MailAccount(address = user, imapHost = "imap.example.test", smtpHost = "smtp.example.test", username = user, secret = password)
        assertEquals(listOf("Work", "Family"), CalendarHub.discover(account, base = fake.base, client = caldav).map { it.name })
        assertEquals(listOf("Work", "Family"), list.map { it.name })
        assertEquals(listOf(true, false), list.map { it.writable })
        assertEquals("the reminder of each calendar", listOf(UsualReminder(30, null), null), list.map { it.usual })
        assertEquals("/calendars/alex/work/", java.net.URI(list[0].href).path)
        assertTrue(fake.requests.contains("PROPFIND /.well-known/caldav"))
        assertTrue(fake.requests.contains("PROPFIND /principals/alex/"))
        assertTrue(fake.requests.contains("PROPFIND /calendars/alex/"))
    }

    @Test fun readingEventsInARangeExpandsRecurrenceAndTimeZones() = withServer("caldav-recurring.ics") { fake, caldav ->
        val cal = RemoteCalendar("work", "Work", fake.base + "/calendars/alex/work/")
        val got = caldav.events(cal, Instant.parse("2026-10-18T00:00:00Z"), Instant.parse("2026-10-27T00:00:00Z"), user, password, ZoneId.of("Europe/Berlin"))
        assertEquals(listOf("2026-10-19T07:00:00Z", "2026-10-26T08:00:00Z"), got.map { Instant.ofEpochMilli(it.begin).toString() })
        assertEquals("Work", got.first().calendar)
        assertTrue(fake.requests.any { it.startsWith("REPORT /calendars/alex/work/") })
    }

    @Test fun anAllDayEventComesBackAsWholeDays() = withServer("caldav-all-day.ics") { fake, caldav ->
        val cal = RemoteCalendar("work", "Work", fake.base + "/calendars/alex/work/")
        val got = caldav.events(cal, Instant.parse("2026-12-13T00:00:00Z"), Instant.parse("2026-12-17T00:00:00Z"), user, password, ZoneId.of("Europe/Berlin"))
        assertEquals(1, got.size)
        assertTrue(got.single().allDay)
        assertEquals("2026-12-14T00:00:00Z", Instant.ofEpochMilli(got.single().begin).toString())
        assertEquals("2026-12-16T00:00:00Z", Instant.ofEpochMilli(got.single().end).toString())
    }

    @Test fun anAddedEventGoesOutAsICalendarAndCanBeChanged() = withServer { fake, caldav ->
        val cal = RemoteCalendar("work", "Work", fake.base + "/calendars/alex/work/")
        val begin = Instant.parse("2027-01-12T18:00:00Z").toEpochMilli()
        val end = Instant.parse("2027-01-12T19:30:00Z").toEpochMilli()
        val ics = IcalWrite.event("new-1@example.test", "Parents evening", begin, end, false, "Elm School", "Bring the form", ZoneId.of("Europe/London"))
        val made = caldav.put(cal, "new-1@example.test", ics, user, password)
        assertEquals("/calendars/alex/work/new-1_example.test.ics", java.net.URI(made.href).path)
        val (path, body) = fake.lastPut.get()
        assertEquals("/calendars/alex/work/new-1_example.test.ics", path)
        assertTrue(body.contains("BEGIN:VEVENT") && body.contains("UID:new-1@example.test") && body.contains("SUMMARY:Parents evening"))
        assertTrue(fake.requests.any { it == "PUT $path" })
        // Change the same event: the server's existing address and ETag are used.
        val found = caldav.find(cal, "new-1@example.test", user, password)
        assertNotNull(found)
        val changed = IcalWrite.event("new-1@example.test", "Parents evening, later", begin + 3_600_000, end + 3_600_000, false, "Elm School", "", ZoneId.of("Europe/London"))
        caldav.put(cal, "new-1@example.test", changed, user, password, href = found!!.href, etag = found.etag)
        assertTrue(fake.lastPut.get().second.contains("Parents evening\\, later"))
        caldav.delete(found.href, found.etag, user, password)
        assertEquals(java.net.URI(found.href).path, fake.lastDelete.get())
    }

    @Test fun aShareLinkReturnsItsCalendarAndAGoneOneSaysSo() = withServer("caldav-all-day.ics") { fake, caldav ->
        val ics = caldav.fetchIcs(fake.base + "/share/family.ics")
        val got = Ical.occurrences(ics, Instant.parse("2026-12-13T00:00:00Z"), Instant.parse("2026-12-17T00:00:00Z"), "Family", ZoneId.of("Europe/Berlin"))
        assertEquals("School holiday", got.single().title)
        val fault = runCatching { caldav.fetchIcs(fake.base + "/share/gone.ics") }.exceptionOrNull() as CalDavFault
        assertEquals("Proton no longer shares this calendar.", fault.message)
    }

    @Test fun aRefusedPasswordIsNamedAndNothingElseIsTried() = withServer { fake, caldav ->
        fake.passwordOk = false
        val fault = runCatching { caldav.discover(fake.base, user, "wrong-password") }.exceptionOrNull() as CalDavFault
        assertTrue(fault.refused)
        assertEquals("The calendar server refused the app password.", fault.message)
        assertEquals(listOf("PROPFIND /.well-known/caldav"), fake.requests.toList())
    }
}
