package app.caboose.calendar

import androidx.test.core.app.ApplicationProvider
import app.caboose.mail.MailAccount
import app.caboose.mail.MailAuthStore
import app.caboose.mail.MailCore
import app.caboose.mail.MailPrefs
import app.caboose.mail.MailSecrets
import app.caboose.mail.MailState
import app.caboose.mail.MailStore
import app.caboose.mail.MapKv
import app.caboose.mail.PlainBox
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** Where the login of a mailbox goes. Every host is invented and records what reaches it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class CalendarLoginTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val web = CalendarWeb("alex@studio.example", "app-pass")
    private val day = 24 * 3_600_000L
    private fun box(imap: String = "imap.post.example", provider: String = "Other") =
        MailAccount(address = "alex@studio.example", imapHost = imap, smtpHost = "smtp.post.example", secret = "app-pass", provider = provider)
    private fun core(a: MailAccount, p: MailPrefs = MailPrefs()) = MailCore(MailAuthStore(MapKv(), PlainBox()), MailStore(MapKv()), MailSecrets()).also { c ->
        c.auth.put(a); c.store.update { p.copy(state = MailState.write(MailState.Connected)) }
    }
    private suspend fun look(c: MailCore, now: Long = day, named: String = "") = CalendarHub.syncAccount(ctx, c, web.client, now) { named }
    private suspend fun say(c: MailCore, yes: Boolean) = CalendarHub.answer(ctx, c, CalendarHub.ask(c.auth.who()!!, c.store.value)!!.place, yes, web.client, day) { "" }

    /** The app does this when it starts. Without it OkHttp has no public suffix list. */
    @Before fun list() { app.caboose.TestKeyStore.install(); okhttp3.OkHttp.initialize(ctx) }

    @Test fun everySharedCaseMatches() {
        val all = Json.parseToJsonElement(javaClass.getResource("/calendar-login.json")!!.readText()).jsonObject
        for (v in all["may"]!!.jsonArray.map { it.jsonObject }) {
            val hosts = LoginHosts(v["mail"]!!.jsonPrimitive.content, v["agreed"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet().orEmpty())
            assertEquals(v["name"]!!.jsonPrimitive.content, v["may"]!!.jsonPrimitive.boolean, hosts.may(v["url"]!!.jsonPrimitive.content.toHttpUrl()))
        }
        for ((host, google) in all["google"]!!.jsonObject) assertEquals(host, google.jsonPrimitive.boolean, LoginHosts.google(host))
    }

    @Test fun theWebsiteOfAnOwnDomainNeverGetsTheLogin() = runBlocking {
        web.site("studio.example")
        val c = core(box()); look(c)
        assertTrue("the website was asked", web.asked("studio.example") > 0)
        assertEquals("got the login", emptySet<String>(), web.told)
        assertEquals("a website is no fault and no question", listOf("none", "", ""), c.store.value.run { listOf(calendarState, calendarNote, calendarAsk) })
    }

    @Test fun aWebsiteThatAnswersEverythingOrHasALoginOfItsOwnIsNoCalendarServer() = runBlocking {
        web.site("studio.example", code = 200)
        val c = core(box()); look(c)
        assertEquals("none", c.store.value.calendarState)
        web.answers("studio.example") { CalendarWeb.Reply(401, "<html>Members only</html>", mapOf("WWW-Authenticate" to "Basic realm=\"members\"")) }
        look(c)
        assertEquals("none" to "", c.store.value.run { calendarState to calendarAsk })
        assertEquals("got the login", emptySet<String>(), web.told)
    }

    @Test fun aRedirectToAnotherHostDoesNotCarryTheLogin() = runBlocking {
        for (code in listOf(301, 302, 307, 308)) for (to in listOf("https://elsewhere.example/dav/", "https://caldav.fastmail.com:8443/dav/")) {
            val web = CalendarWeb("alex@studio.example", "app-pass")
            web.moves("caldav.fastmail.com", to, code)
            web.site("elsewhere.example"); web.site("caldav.fastmail.com:8443")
            CalendarHub.syncAccount(ctx, core(box("imap.fastmail.com", "Fastmail")), web.client) { "" }
            assertEquals("the redirect was followed", 2, web.seen.size)
            assertEquals("got the login", setOf("caldav.fastmail.com"), web.told)
        }
    }

    @Test fun aRedirectInsideTheProviderCarriesTheLogin() = runBlocking {
        web.moves("caldav.icloud.com", "https://p42-caldav.icloud.com/.well-known/caldav")
        web.calendars("p42-caldav.icloud.com")
        val c = core(box("imap.mail.me.com", "iCloud")); look(c)
        assertEquals(listOf("Work"), c.store.value.caldavCalendars.map { it.name })
        assertNull(CalendarHub.ask(box("imap.mail.me.com", "iCloud"), c.store.value))
    }

    @Test fun plainHttpNeverGetsTheLogin() = runBlocking {
        web.moves("caldav.fastmail.com", "http://caldav.fastmail.com/dav/")
        web.calendars("caldav.fastmail.com:80")
        val c = core(box("imap.fastmail.com", "Fastmail")); look(c)
        assertEquals("error", c.store.value.calendarState)
        assertEquals("got the login", setOf("caldav.fastmail.com"), web.told)
    }

    @Test fun theProvidersOfTheTableWorkAsBefore() = runBlocking {
        for ((name, imap, host) in listOf(Triple("iCloud", "imap.mail.me.com", "caldav.icloud.com"), Triple("Fastmail", "imap.fastmail.com", "caldav.fastmail.com"), Triple("Kagi Mail", "mail.kagimail.com", "mail.kagimail.com"))) {
            web.calendars(host)
            val c = core(box(imap, name)); look(c)
            assertEquals(name, "found" to listOf("https://$host/home/work/"), c.store.value.run { calendarState to caldavCalendars.map { it.href } })
        }
    }

    @Test fun anAddressThatTheServerNamesAtAnotherHostIsAskedAboutFirst() = runBlocking {
        web.calendars("caldav.fastmail.com", home = "https://cal.other.example/home/")
        web.calendars("cal.other.example")
        val a = box("imap.fastmail.com", "Fastmail"); val c = core(a); look(c)
        assertEquals("ask" to "cal.other.example", c.store.value.run { calendarState to calendarAsk })
        assertEquals("got the login", setOf("caldav.fastmail.com"), web.told)
        say(c, true)
        assertEquals("found", c.store.value.calendarState)
        assertEquals(setOf("caldav.fastmail.com", "cal.other.example"), web.told)
    }

    @Test fun aCalendarServerElsewhereIsAskedAboutOnceWithItsName() = runBlocking {
        web.calendars("studio.example")
        val c = core(box()); look(c)
        assertEquals(emptySet<String>(), web.told)
        val ask = CalendarHub.ask(box(), c.store.value)!!
        assertEquals("Send your mail password to studio.example?", ask.title)
        assertEquals("A calendar server answered there. Your mail is at imap.post.example, so this may be another company. To read calendars there, Caboose has to send it the password of alex@studio.example.", ask.line)
        assertFalse("not looked for again while the question is open", CalendarHub.due(c.store.value, 9 * day))
        say(c, true)
        assertEquals("found" to listOf("Work"), c.store.value.run { calendarState to caldavCalendars.map { it.name } })
        assertNull("asked once", CalendarHub.ask(box(), c.store.value))
    }

    @Test fun aServerMaySayThatItServesCalendarsInItsRefusalOrToOptions() = runBlocking {
        web.calendars("studio.example", says = emptyMap(), refusal = """<?xml version="1.0"?><d:error xmlns:d="DAV:"/>""")
        val c = core(box()); look(c)
        assertEquals("studio.example", c.store.value.calendarAsk)
        web.answers("studio.example") { r -> if (r.method == "OPTIONS") CalendarWeb.Reply(200, headers = mapOf("DAV" to "1, calendar-access")) else CalendarWeb.Reply(401, headers = mapOf("WWW-Authenticate" to "Basic realm=\"x\"")) }
        val d = core(box()); look(d)
        assertEquals("studio.example", d.store.value.calendarAsk)
        assertEquals(emptySet<String>(), web.told)
    }

    @Test fun aNoIsKept() = runBlocking {
        web.calendars("studio.example")
        val c = core(box()); look(c); say(c, false)
        assertNull(CalendarHub.ask(box(), c.store.value))
        look(c, 3 * day)
        assertNull("not asked again", CalendarHub.ask(box(), c.store.value))
        assertEquals("none", c.store.value.calendarState)
        assertEquals("got the login", emptySet<String>(), web.told)
    }

    @Test fun aYesWithoutCalendarsThereSaysSo() = runBlocking {
        web.calendars("studio.example")
        val c = core(box()); look(c)
        web.site("studio.example")
        web.answers("studio.example") { CalendarWeb.Reply(207, "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:c=\"urn:ietf:params:xml:ns:caldav\"><d:response><d:href>/</d:href><d:propstat><d:prop><c:calendar-home-set><d:href>/home/</d:href></c:calendar-home-set></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>") }
        say(c, true)
        assertEquals("No calendars were found at studio.example.", c.store.value.calendarNote)
    }

    /** Stored by the last release, which sent the login to whatever host it found. */
    private fun stored(host: String) = Json { ignoreUnknownKeys = true }.decodeFromString<MailPrefs>(
        """{"caldavCalendars":[{"id":"work","name":"Work","href":"https://$host/home/work/","account":"alex@studio.example"}],"calendarState":"found"}""")

    @Test fun aStoredCalendarAtTheProviderIsReadWithoutAQuestion() = runBlocking {
        web.calendars("dav.post.example")
        val c = core(box(), stored("dav.post.example"))
        assertNull(CalendarHub.ask(box(), c.store.value))
        web.client.items(c.store.value.caldavCalendars[0], Instant.EPOCH, Instant.now(), "alex@studio.example", "app-pass", LoginHosts(box().imapHost))
        assertEquals(setOf("dav.post.example"), web.told)
    }

    @Test fun aStoredCalendarElsewhereWaitsForTheAnswer() = runBlocking {
        web.calendars("studio.example")
        val c = core(box(), stored("studio.example")); val cal = c.store.value.caldavCalendars[0]
        fun hosts() = LoginHosts(box().imapHost, c.store.value.calendarYes)
        suspend fun fault(what: suspend () -> Unit) = runCatching { what() }.exceptionOrNull()?.message
        val line = "Your mail password goes to studio.example only when you say so. Open this mailbox in Connections to answer."
        assertEquals(line, fault { web.client.items(cal, Instant.EPOCH, Instant.now(), "alex@studio.example", "app-pass", hosts()) })
        assertEquals(line, fault { web.client.find(cal, "a", "alex@studio.example", "app-pass", hosts()) })
        assertEquals(line, fault { web.client.put(cal, "a", "BEGIN:VCALENDAR", "alex@studio.example", "app-pass", hosts = hosts()) })
        assertEquals(line, fault { web.client.delete(cal.href + "a.ics", null, "alex@studio.example", "app-pass", hosts()) })
        assertEquals("nothing went there, not even without the login", 0, web.seen.size)
        val ask = CalendarHub.ask(box(), c.store.value)!!
        assertTrue(ask.line, ask.line.startsWith("Your calendars are there: Work.") && ask.line.endsWith("If you say no, they leave this list. Nothing is deleted there."))
        say(c, true)
        web.client.items(cal, Instant.EPOCH, Instant.now(), "alex@studio.example", "app-pass", hosts())
        assertEquals(setOf("studio.example"), web.told)
        assertEquals("the list stays", listOf("Work"), c.store.value.caldavCalendars.map { it.name })
    }

    @Test fun readingTheCalendarsSaysWhereToAnswer() = runBlocking {
        web.calendars("studio.example")
        val accounts = app.caboose.mail.MailHub.accounts(ctx)
        val c = accounts.save(box(), "", day)
        try {
            c.store.update { it.copy(caldavCalendars = stored("studio.example").caldavCalendars) }
            suspend fun read() = CalendarHub.occurrences(ctx, Instant.EPOCH, Instant.now(), emptySet(), java.time.ZoneId.of("UTC"), web.client).second
            assertEquals(listOf("Work was not read: Your mail password goes to studio.example only when you say so. Open this mailbox in Connections to answer."), read())
            assertEquals(0, web.seen.size)
            say(c, true)
            assertEquals(emptyList<String>(), read())
            assertEquals(setOf("studio.example"), web.told)
        } finally { accounts.remove(c.id) }
    }

    @Test fun aNoTakesTheStoredCalendarsOffTheList() = runBlocking {
        val c = core(box(), stored("studio.example")); say(c, false)
        assertEquals(emptyList<String>(), c.store.value.caldavCalendars.map { it.name })
        assertNull(CalendarHub.ask(box(), c.store.value))
    }

    @Test fun aWriteThatIsSentElsewhereStopsBeforeTheOtherHost() = runBlocking {
        web.moves("caldav.fastmail.com", "https://elsewhere.example/dav/", 307); web.calendars("elsewhere.example")
        val cal = RemoteCalendar("work", "Work", "https://caldav.fastmail.com/home/work/")
        val fault = runCatching { web.client.put(cal, "a", "BEGIN:VCALENDAR", "alex@studio.example", "app-pass", hosts = LoginHosts("imap.fastmail.com")) }.exceptionOrNull() as CalDavFault
        assertEquals("elsewhere.example", fault.ask)
        assertEquals(0, web.asked("elsewhere.example"))
    }

    @Test fun googleIsNotAskedForCalendars() = runBlocking {
        web.calendars("studio.example")
        val c = core(box("imap.gmail.com", "Gmail")); look(c)
        assertEquals(0, web.seen.size)
        assertEquals("none", c.store.value.calendarState)
    }

    @Test fun theDomainsOwnRecordSaysWhereToLook() = runBlocking {
        web.calendars("dav.post.example")
        val c = core(box()); look(c, named = "https://dav.post.example")
        assertEquals("found", c.store.value.calendarState)
        assertEquals("the website is not asked", 0, web.asked("studio.example"))
        web.calendars("cal.other.example")
        val d = core(box()); look(d, named = "https://cal.other.example")
        assertEquals("a record alone does not get the login", "cal.other.example", d.store.value.calendarAsk)
        assertEquals(setOf("dav.post.example"), web.told)
    }

    @Test fun nothingFoundIsNotLookedForAtEveryOpening() = runBlocking {
        web.site("studio.example")
        val c = core(box())
        assertTrue("the first time", CalendarHub.due(c.store.value, day))
        look(c)
        assertFalse(CalendarHub.due(c.store.value, day + 60_000))
        assertTrue("a day later", CalendarHub.due(c.store.value, 2 * day))
        assertTrue("without a connection nothing was looked at", CalendarHub.due(c.store.value.copy(calendarState = "offline"), day + 60_000))
        assertTrue("what the last release stored", CalendarHub.due(MailPrefs(calendarState = "refused"), 400 * day))
    }
}
