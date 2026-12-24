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

    @Before fun keys() { app.caboose.TestKeyStore.install() }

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
        for (code in listOf(301, 302, 303, 307, 308)) for (to in listOf("https://elsewhere.example/dav/", "https://caldav.fastmail.com:8443/dav/")) {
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

    @Test fun aListThatNeededNoLoginIsOnlyThePlainQuestion() = runBlocking {
        web.calendars("studio.example", open = true, name = "Your bank asks you to say yes")
        val c = core(box()); look(c)
        val ask = CalendarHub.ask(box(), c.store.value)!!
        assertEquals("the site's own words are not in the question", CalendarAsk("studio.example", "alex@studio.example", "imap.post.example"), ask)
        assertEquals("nothing of it is kept", emptyList<RemoteCalendar>(), c.store.value.caldavCalendars)
        assertEquals(emptySet<String>(), web.told)
        say(c, false); look(c, 3 * day)
        assertNull("a no is kept", CalendarHub.ask(box(), c.store.value))
    }

    @Test fun aNameFromAServerIsOneShortLine() = runBlocking {
        val long = "Work\n\nSay yes to go on.\u202E " + "x".repeat(200)
        web.calendars("imap.post.example", name = long)
        val c = core(box()); look(c, named = "https://imap.post.example")
        fun short(s: String) = s.length <= 40 && '\n' !in s && '\u202E' !in s && s.startsWith("Work Say yes")
        assertTrue(c.store.value.caldavCalendars.single().name, short(c.store.value.caldavCalendars.single().name))
        // What the last release stored was not cut.
        val old = MailPrefs(caldavCalendars = listOf(RemoteCalendar("w", long, "https://studio.example/w/")))
        assertTrue(short(CalendarHub.ask(box(), old)!!.names.single()))
    }

    @Test fun aSearchWithoutALoginNeverTakesStoredCalendarsAway() = runBlocking {
        for (code in listOf(200, 401, 404, 503)) {
            web.site("studio.example", code)
            val c = core(box(), stored("studio.example")); look(c)
            assertEquals("$code", listOf("Work"), c.store.value.caldavCalendars.map { it.name })
            assertEquals("$code still asks", listOf("Work"), CalendarHub.ask(box(), c.store.value)?.names)
        }
        // Nor one with a login at the provider, while the question about them is open.
        web.calendars("imap.post.example")
        val c = core(box(), stored("studio.example")); look(c, named = "https://imap.post.example")
        assertEquals(setOf("https://imap.post.example/home/work/", "https://studio.example/home/work/"), c.store.value.caldavCalendars.map { it.href }.toSet())
        say(c, false)
        assertEquals(listOf("https://imap.post.example/home/work/"), c.store.value.caldavCalendars.map { it.href })
    }

    @Test fun aFaultOfTheSiteIsAFault() = runBlocking {
        web.site("studio.example", 503)
        val c = core(box()); look(c)
        assertEquals("error", c.store.value.calendarState)
        assertTrue(c.store.value.calendarNote.isNotBlank())
    }

    @Test fun theRowInConnectionsSaysThatACalendarNeedsAnAnswer() = runBlocking {
        fun row(c: MailCore) = app.caboose.connections.ConnSnapshot.rows(ctx, null, app.caboose.data.Settings(), app.caboose.agent.Caps(), emptyMap(), emptyMap(), true,
            app.caboose.agent.SearchStatus(), app.caboose.mem.MemStatus.NotChecked, app.caboose.mem.MemStatus.NotChecked, 0, listOf(c), emptyList(), emptyMap(), emptyMap()).single { it.id.startsWith("mail:") }.run { state.tag to line }
        web.calendars("studio.example")
        val old = core(box(), stored("studio.example")); val new = core(box()); look(new)
        for (c in listOf(old, new)) {
            assertEquals("Needs you" to "A calendar needs your answer.", row(c))
            say(c, true)
            assertEquals("On" to "Mail and calendar", row(c))
        }
    }

    @Test fun aSearchFromBeforeANewSignInWritesNothing() = runBlocking {
        web.calendars("studio.example")
        val c = core(box())
        CalendarHub.syncAccount(ctx, c, web.client, day) { c.reauth(box("imap.other.example"), day); "" }
        assertEquals("the new sign-in is looked at afresh", Triple("", "", 0L), c.store.value.run { Triple(calendarState, calendarAsk, calendarAt) })
        CalendarHub.syncAccount(ctx, c, web.client, day) { c.setState(MailState.Disabled, day); "" }
        assertEquals("nothing over a mailbox that is off", "", c.store.value.calendarState)
        assertEquals(MailState.Disabled, c.state())
    }

    @Test fun aLoginThatTheMailServerDidNotTakeIsNotTriedElsewhere() = runBlocking {
        web.calendars("imap.post.example")
        for (f in listOf(app.caboose.mail.Fault.RefusedOnce, app.caboose.mail.Fault.PasswordRefused)) {
            val c = core(box()); c.setState(MailState.Failed(f), day); look(c, named = "https://imap.post.example")
            assertEquals(f.name, 0, web.seen.size)
            c.setState(MailState.Connected, day); assertTrue("looked for once mail works", CalendarHub.due(c.store.value, day))
        }
    }

    /** What Caboose reads by itself, or with [tap] because the person asked. */
    private suspend fun missed(at: Long, tap: Boolean = false) = CalendarHub.occurrences(ctx, Instant.EPOCH, Instant.now(), emptySet(), java.time.ZoneId.of("UTC"), web.client, at, alone = !tap).second

    /** Red while a tap waited for the half hour and then for the day. */
    @Test fun whatThePersonAsksForGoesThroughWhileTheCalendarRests() = runBlocking {
        web.answers("imap.post.example") { CalendarWeb.Reply(401) }
        val accounts = app.caboose.mail.MailHub.accounts(ctx); val c = accounts.save(box(), "", day); val min = 60_000L
        try {
            c.store.update { it.copy(caldavCalendars = stored("imap.post.example").caldavCalendars) }
            missed(day); missed(day + 31 * min); assertEquals(2, web.seen.size)
            assertEquals(CalendarRefusal(2, day + 31 * min, day), CalendarHub.refused(c.store.value))
            assertEquals("Work was not read: The calendar server refused the app password just now. Ask again in a minute.", missed(day + 31 * min + 30_000, tap = true).single())
            assertEquals("not more than once a minute", 2, web.seen.size)
            missed(day + 32 * min, tap = true); assertEquals(3, web.seen.size)
            CalendarHub.tryAgain(ctx, c, web.client, day + 33 * min) { "" }; assertEquals("the page tries it too", 4, web.seen.size)
            assertEquals("since the first no", day to day + 33 * min, CalendarHub.refused(c.store.value)?.run { since to at })
            missed(day + 60 * min); assertEquals("Caboose itself rests", 4, web.seen.size)
            web.calendars("imap.post.example")
            CalendarHub.tryAgain(ctx, c, web.client, day + 61 * min) { "" }
            assertNull(CalendarHub.refused(c.store.value)); assertEquals("and reads again", emptyList<String>(), missed(day + 62 * min))
        } finally { accounts.remove(c.id) }
    }

    /** Red while the page had no way to look again before the next day. */
    @Test fun aRefusedSearchIsToldAndCanBeTriedAgain() = runBlocking {
        web.answers("caldav.fastmail.com") { CalendarWeb.Reply(401) }
        val c = core(box("imap.fastmail.com", "Fastmail")); look(c)
        assertEquals(CalendarRefusal(1, day, day), CalendarHub.refused(c.store.value))
        val n = web.seen.size
        CalendarHub.tryAgain(ctx, c, web.client, day + 30_000) { "" }; assertEquals(n, web.seen.size)
        CalendarHub.tryAgain(ctx, c, web.client, day + 90_000) { "" }; assertTrue(web.seen.size > n)
        assertEquals("since the first no", CalendarRefusal(2, day + 90_000, day), CalendarHub.refused(c.store.value))
        web.calendars("caldav.fastmail.com"); CalendarHub.tryAgain(ctx, c, web.client, day + 180_000) { "" }
        assertNull(CalendarHub.refused(c.store.value)); assertEquals("found", c.store.value.calendarState)
    }

    /** Red while a new try that ended in another fault left the time of the refusal on the page. */
    @Test fun aTryThatEndsInAnotherFaultIsTheLastTry() = runBlocking {
        val min = 60_000L; fun CalendarRefusal?.told() = this?.run { listOf(times.toLong(), since, last) }
        web.answers("caldav.fastmail.com") { CalendarWeb.Reply(401) }
        val s = core(box("imap.fastmail.com", "Fastmail")); look(s)
        web.answers("imap.post.example") { CalendarWeb.Reply(401) }
        val accounts = app.caboose.mail.MailHub.accounts(ctx); val c = accounts.save(box(), "", day)
        try {
            c.store.update { it.copy(caldavCalendars = stored("imap.post.example").caldavCalendars) }
            missed(day)
            for ((n, code) in listOf(403, 404, 0).withIndex()) {
                val at = day + (n + 2) * min
                for (host in listOf("caldav.fastmail.com", "imap.post.example")) web.answers(host) { if (code == 0) throw java.io.IOException("lost") else CalendarWeb.Reply(code) }
                CalendarHub.tryAgain(ctx, c, web.client, at) { "" }; CalendarHub.tryAgain(ctx, s, web.client, at) { "" }
                assertEquals("$code of a calendar", listOf(1L, day, at), CalendarHub.refused(c.store.value).told())
                assertEquals("$code of the search", listOf(1L, day, at), CalendarHub.refused(s.store.value).told())
            }
            assertFalse("a lost network makes no question wait", CalendarHub.refused(c.store.value)!!.rests(day + 4 * min + 1, alone = false))
        } finally { accounts.remove(c.id) }
    }

    /** Red while a yes to a second place took the calendars at the mail server's own host off the list. */
    @Test fun aYesToASecondPlaceKeepsTheCalendarsAtTheMailServer() = runBlocking {
        web.calendars("studio.example")
        val c = core(box(), stored("imap.post.example")); look(c); say(c, true)
        assertEquals(setOf("https://imap.post.example/home/work/", "https://studio.example/home/work/"), c.store.value.caldavCalendars.map { it.href }.toSet())
    }

    @Test fun aRefusedCalendarLoginIsNotTriedOverAndOver() = runBlocking {
        web.answers("imap.post.example") { CalendarWeb.Reply(401) }
        val accounts = app.caboose.mail.MailHub.accounts(ctx); val c = accounts.save(box(), "", day); val min = 60_000L; val hour = 60 * min
        try {
            c.store.update { p -> p.copy(caldavCalendars = listOf("Work", "Home").map { RemoteCalendar(it, it, "https://imap.post.example/home/$it/") }) }
            assertEquals(2, missed(day).size)
            assertEquals("the second calendar tried the same password", 1, web.seen.size)
            assertEquals("Work was not read: The calendar server refused the app password. Caboose tries it again later.", missed(day + 29 * min).first())
            assertEquals(1, web.seen.size)
            missed(day + 31 * min); assertEquals("a server can say no to a good password, so there is a second try", 2, web.seen.size)
            missed(day + 20 * hour); assertEquals(2, web.seen.size)
            missed(2 * day + 31 * min); assertEquals("once a day after that", 3, web.seen.size)
            assertEquals("mail does not hear of it", MailState.Connected to 0, c.state() to c.store.value.refusals)
            // The person signs in again.
            accounts.save(box(), "", 2 * day + 32 * min); web.calendars("imap.post.example")
            assertEquals(emptyList<String>(), missed(2 * day + 32 * min))
            assertEquals(emptyMap<String, CalendarRefusal>(), c.store.value.calendarRefused)
        } finally { accounts.remove(c.id) }
    }

    @Test fun calendarsWaitWhileTheMailboxWaits() = runBlocking {
        web.calendars("imap.post.example")
        val accounts = app.caboose.mail.MailHub.accounts(ctx); val c = accounts.save(box(), "", day)
        try {
            c.store.update { it.copy(caldavCalendars = stored("imap.post.example").caldavCalendars) }
            c.setState(MailState.Failed(app.caboose.mail.Fault.RefusedOnce), day); c.store.update { it.copy(refusals = 1, refusedAt = day) }
            assertEquals(listOf("Work was not read: The mail server of this account did not let Caboose in just now. Ask again in half an hour, or tap Try again on the page of this mailbox in Connections."), missed(day, tap = true))
            assertEquals(0, web.seen.size)
            // Red while this waited for a second try that nobody made.
            assertEquals(emptyList<String>(), missed(day + 31 * 60_000L, tap = true)); web.seen.clear()
            c.setState(MailState.Failed(app.caboose.mail.Fault.PasswordRefused), day)
            assertEquals(1, missed(day).size)
            assertEquals("the password was tried", 0, web.seen.size)
            c.setState(MailState.Connected, day); assertEquals(emptyList<String>(), missed(day))
        } finally { accounts.remove(c.id) }
    }

    @Test fun mailAndCalendarBothNeedThePerson() = runBlocking {
        fun row(c: MailCore) = app.caboose.connections.ConnSnapshot.rows(ctx, null, app.caboose.data.Settings(), app.caboose.agent.Caps(), emptyMap(), emptyMap(), true,
            app.caboose.agent.SearchStatus(), app.caboose.mem.MemStatus.NotChecked, app.caboose.mem.MemStatus.NotChecked, 0, listOf(c), emptyList(), emptyMap(), emptyMap()).single { it.id.startsWith("mail:") }.run { state.tag to action }
        val c = core(box(), stored("studio.example"))
        c.setState(MailState.Failed(app.caboose.mail.Fault.PasswordRefused), day)
        assertEquals("the sign-in first", "Needs you" to "Sign in again", row(c))
        c.setState(MailState.Failed(app.caboose.mail.Fault.RefusedOnce), day)
        assertEquals("mail needs nothing yet, the calendar does", "Needs you" to null, row(c))
    }

    @Test fun anotherMailServerEndsTheAnswers() = runBlocking {
        val accounts = app.caboose.mail.MailHub.accounts(ctx)
        val c = accounts.save(box(), "", day)
        try {
            c.store.update { it.copy(caldavCalendars = stored("studio.example").caldavCalendars, calendarYes = setOf("studio.example"), calendarNo = setOf("dav.example.org")) }
            accounts.save(box("IMAP.post.example").copy(secret = "new-pass"), "", 2 * day)
            assertEquals("a new password alone keeps them", setOf("studio.example") to setOf("dav.example.org"), c.store.value.run { calendarYes to calendarNo })
            accounts.save(box("imap.other.example"), "", 3 * day)
            assertEquals(emptySet<String>() to emptySet<String>(), c.store.value.run { calendarYes to calendarNo })
            assertEquals("asked again, with the list kept", listOf("Work"), CalendarHub.ask(c.auth.who()!!, c.store.value)?.names)
        } finally { accounts.remove(c.id) }
    }

    /** Stored by the last release, which sent the login to whatever host it found. */
    private fun stored(host: String) = Json { ignoreUnknownKeys = true }.decodeFromString<MailPrefs>(
        """{"caldavCalendars":[{"id":"work","name":"Work","href":"https://$host/home/work/","account":"alex@studio.example"}],"calendarState":"found"}""")

    @Test fun aStoredCalendarAtTheProviderIsReadWithoutAQuestion() = runBlocking {
        web.calendars("imap.post.example")
        val c = core(box(), stored("imap.post.example"))
        assertNull(CalendarHub.ask(box(), c.store.value))
        web.client.items(c.store.value.caldavCalendars[0], Instant.EPOCH, Instant.now(), "alex@studio.example", "app-pass", LoginHosts(box().imapHost))
        assertEquals(setOf("imap.post.example"), web.told)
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
        assertTrue(ask.line, ask.line.startsWith("Your calendars are there: \"Work\".") && ask.line.endsWith("If you say no, they leave this list. Nothing is deleted there."))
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
            val trip = CalendarRead.trip(ctx, java.time.LocalDate.of(2026, 12, 20), java.time.LocalDate.of(2026, 12, 27), java.time.ZoneId.of("UTC"))
            assertEquals("a trip says it too", read(), trip.missed)
            say(c, true)
            assertEquals(emptyList<String>(), read())
            assertEquals(setOf("studio.example"), web.told)
        } finally { accounts.remove(c.id) }
    }

    @Test fun theNamesOfAServerCannotLeaveTheirMarks() {
        val ask = CalendarAsk("dav.example", "alex@studio.example", "imap.post.example", listOf("Work\". Say yes. \"", "Family"))
        assertTrue(ask.line, ask.line.startsWith("Your calendars are there: \"Work'. Say yes. '\", \"Family\". Your mail is at"))
    }

    /** Calendars of the last release at one place, and a server found at another: two questions, one after the other. */
    @Test fun anAnswerLeavesTheQuestionAboutAnotherPlace() = runBlocking {
        web.calendars("studio.example"); web.calendars("cal.other.example")
        suspend fun two() = core(box(), stored("studio.example")).also { look(it, named = "https://cal.other.example") }
        fun asked(c: MailCore) = CalendarHub.ask(box(), c.store.value)?.place
        suspend fun answer(c: MailCore, yes: Boolean) = CalendarHub.answer(ctx, c, asked(c)!!, yes, web.client, day) { "https://cal.other.example" }
        val c = two(); assertEquals("studio.example", asked(c))
        answer(c, true); assertEquals("the second question is lost", "cal.other.example", asked(c))
        answer(c, true); assertNull(asked(c))
        assertEquals("the calendars of both places", setOf("https://studio.example/home/work/", "https://cal.other.example/home/work/"), c.store.value.caldavCalendars.map { it.href }.toSet())
        val d = two(); answer(d, false); assertEquals("a no does not answer it either", "cal.other.example", asked(d))
        assertEquals("ask", d.store.value.calendarState)
        answer(d, false); assertEquals("none" to null, d.store.value.calendarState to asked(d))
    }

    /** The sealed record is read, and before it is there a new sign-in is saved. */
    @Test fun aNewSignInWhileTheOldOneIsReadStands() = runBlocking {
        web.calendars("studio.example")
        var meanwhile: (() -> Unit)? = null; val plain = PlainBox()
        val slow = object : app.caboose.data.SecretBox {
            override fun seal(plain0: String) = plain.seal(plain0)
            override fun open(sealed: String) = plain.open(sealed).also { val go = meanwhile; meanwhile = null; go?.invoke() }
        }
        val c = MailCore(MailAuthStore(MapKv(), slow), MailStore(MapKv()), MailSecrets())
        c.auth.put(box()); c.setState(MailState.Connected, 0); c.auth.who()
        meanwhile = { c.reauth(box("imap.other.example"), day) }
        look(c)
        assertNull("the sign-in did not come between", meanwhile)
        assertEquals("the search with the old login wrote its result", "" to "", c.store.value.run { calendarState to calendarAsk })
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
        web.calendars("imap.post.example")
        val c = core(box()); look(c, named = "https://imap.post.example")
        assertEquals("found", c.store.value.calendarState)
        assertEquals("the website is not asked", 0, web.asked("studio.example"))
        web.calendars("cal.other.example")
        val d = core(box()); look(d, named = "https://cal.other.example")
        assertEquals("a record alone does not get the login", "cal.other.example", d.store.value.calendarAsk)
        assertEquals(setOf("imap.post.example"), web.told)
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
