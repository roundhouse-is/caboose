package app.caboose.folders

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.MockWebServer
import app.caboose.calendar.MomentCard
import app.caboose.data.Prefs
import app.caboose.net.Http
import app.caboose.place.Booking
import app.caboose.place.Located
import app.caboose.place.Target
import app.caboose.place.Transitous
import app.caboose.place.Trip
import app.caboose.place.TripFollow
import app.caboose.work.Notif
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone
import app.caboose.place.Spot as Point

/** From the folder in the store to "Leave by" on the phone, with a travel service of the test. Theirs is never asked. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LeaveNoticeTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = FolderDesk.dao(ctx)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val berlin = ZoneId.of("Europe/Berlin")
    private val saved = TimeZone.getDefault()
    private val server = MockWebServer()
    private val was = LeaveDesk.service; private val looked = LeaveDesk.lookup
    private val ms = LocalDateTime.parse("2026-03-07T00:00").atZone(berlin).toInstant().toEpochMilli()

    @Before fun up() {
        TimeZone.setDefault(TimeZone.getTimeZone(berlin)); shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        Notif.channels(ctx); clean(); server.start(); val base = server.url("/").toString(); LeaveDesk.service = { Transitous(base) }; LeaveDesk.lookup = { _, _ -> null }
    }
    @After fun down() { clean(); server.close(); LeaveDesk.service = was; LeaveDesk.lookup = looked; TimeZone.setDefault(saved) }
    private fun clean() {
        nm.cancelAll(); ShadowAlarmManager.setCanScheduleExactAlarms(true); for (f in listOf(AheadWatch.TAG, "leave", "leave_asked")) ctx.getSharedPreferences(f, Context.MODE_PRIVATE).edit().clear().commit()
        LeaveDesk.here = null; shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(false); Prefs.get(ctx).update { it.copy(lockOn = false) }; runBlocking { dao.clear() }
    }

    private fun at(t: String): ZonedDateTime = LocalDateTime.parse("2026-03-17T$t").atZone(berlin)
    private val desk = Spot("Kestrel Cars", address = "4 Harbour Road, Selvhaven", zone = "Europe/Berlin", lat = 54.32, lon = 10.14)
    private val car = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", from = desk, end = "2026-03-21T17:00")
    private val hotel = Leg(type = Leg.STAY, name = "Hotel Brygga", from = Spot("Hotel Brygga", address = "1 Quay Lane, Selvhaven", zone = "Europe/Berlin", lat = 54.336, lon = 10.14), end = "2026-03-19T11:00")
    private suspend fun folder(name: String = "Selvhaven in March", kind: String = Folder.TRIP) = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = kind))
    private suspend fun booked(f: Long, uid: Long, value: String, leg: Leg, words: String = "Booking"): Long {
        val m = dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = uid, messageId = "<m$uid@trip.example>", sender = "bookings@kestrel.example", senderName = "Kestrel", subject = "Booking", at = ms, text = "Booking KC-7719.", place = FolderMail.IN, readAt = ms))
        return dao.insertEntries(listOf(FolderEntry(folderId = f, kind = Leg.KIND, words = words, value = value, quote = words, source = FolderEntry.MAIL, sourceId = m, at = ms, plan = leg.text))).first()
    }
    private suspend fun trip(stay: Boolean = true): Long { val f = folder(); if (stay) booked(f, 2, "2026-03-16T15:00", hotel); booked(f, 1, "2026-03-17T11:30", car); return f }
    private suspend fun card(f: Long, t: String): MomentCard.Card = FolderState(dao.mailsOnce(f), dao.entriesOnce(f), berlin).let { s -> MomentCard.of(FolderTrip.of(s, berlin, 1)!!, AgreementTerms.of(s.given, s.mails, berlin), at(t).toInstant(), at(t).toLocalDate())!! }

    private fun here(lat: Double, lon: Double, read: ZonedDateTime) = Leave.Here(Point(lat, lon), 15.0, read.toInstant())

    private fun words(n: Notification?) = n?.extras?.let { listOf(it.getCharSequence(Notification.EXTRA_TITLE).toString(), it.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()) }
    private fun go(): Notification? = nm.activeNotifications.firstOrNull { it.tag == AheadWatch.TAG && it.id == AheadWatch.GO }?.notification
    private fun planned(): String = shadowOf(ctx.getSystemService(AlarmManager::class.java)).scheduledAlarms.filter { shadowOf(it.operation).savedIntent.action == AheadWatch.ACTION_DUE }.minOf { it.triggerAtTime }.let { Instant.ofEpochMilli(it).atZone(berlin).toLocalTime().toString() }
    private suspend fun run(t: String, again: Boolean = false) = AheadWatch.run(ctx, again, at(t))
    /** An answer as their published interface has it: a bus that is there at [end]. */
    private fun bus(start: String, end: String, seconds: Int) = MockResponse().setBody("""{"requestParameters":{},"debugOutput":{},"from":{},"to":{},"direct":[{"duration":5400,"startTime":"2026-03-17T08:50:00Z","endTime":"2026-03-17T10:20:00Z","transfers":0,"id":"w","legs":[]}],
        "itineraries":[{"duration":600,"startTime":"2026-03-17T06:00:00Z","endTime":"2026-03-17T06:10:00Z","transfers":0,"id":"a","legs":[]},{"duration":$seconds,"startTime":"2026-03-17T$start:00Z","endTime":"2026-03-17T$end:00Z","transfers":1,"id":"b","legs":[]}],"previousPageCursor":"","nextPageCursor":""}""")
    private val same = "by public transport from Hotel Brygga"

    @Test fun aStoredTripAsksOnceAndThenSaysWhenToLeave() = runBlocking {
        trip(); server.enqueue(bus("09:53", "10:17", 1440))
        run("07:30"); val asks = planned(); assertTrue("about three hours before, not on the hour: $asks", asks >= "08:30" && asks < "08:34"); assertEquals(0, server.requestCount)
        run("08:34"); assertEquals(1, server.requestCount); val r = server.takeRequest(); val u = r.requestUrl!!
        assertEquals(Transitous.PATH, u.encodedPath); assertEquals(Http.agent, r.getHeader("User-Agent")); assertTrue(Http.agent, "https://caboose.roundhouse.is/" in Http.agent && Http.agent.startsWith("Caboose/"))
        assertEquals(mapOf("fromPlace" to "54.336,10.140", "toPlace" to "54.320,10.140", "time" to "2026-03-17T10:20:00Z", "arriveBy" to "true", "directModes" to "WALK", "maxDirectTime" to "14400", "detailedLegs" to "false"), u.queryParameterNames.associateWith { u.queryParameter(it) })
        assertEquals("only what every client sends", setOf("user-agent", "accept", "accept-encoding", "connection", "host"), r.headers.names().map { it.lowercase() }.toSet())
        assertEquals("10:30", planned()); run("10:30")
        assertEquals(listOf("Leave by 10:53: pick up the car, 11:30", "24 min $same. Kestrel Cars, 4 Harbour Road, Selvhaven. Booking KC-7719."), words(go()))
        assertEquals(listOf("Pick-up at 11:30", "Unlock to see where"), words(go()!!.publicVersion)); assertEquals(1, server.requestCount)
        shadowOf(ctx.packageManager).run { val c = android.content.ComponentName(ctx, "maps.example"); addActivityIfNotPresent(c); addIntentFilterForActivity(c, android.content.IntentFilter(android.content.Intent.ACTION_VIEW).apply { addCategory(android.content.Intent.CATEGORY_DEFAULT); addDataScheme("https") }) }
        run("10:31", again = true); nm.cancelAll(); run("10:32", again = true)
        assertTrue("the maps app opens the same way", "travelmode=transit" in shadowOf(go()!!.actions.single { it.title == "Directions" }.actionIntent).savedIntent.dataString!!)
        val i = shadowOf(go()!!.actions.single { it.title == "Directions" }.actionIntent).savedIntent; assertEquals("Caboose follows the way on the way there", app.caboose.place.WayActivity::class.java.name, i.component!!.className)
        assertEquals("the booking of the notice", "Kestrel Cars", LeaveDesk.card(ctx, i.getLongExtra("folder", 0), i.getLongExtra("entry", 0), i.getStringExtra("key")!!, at("10:32"))?.company)
    }

    @Test fun aLongWayAnsweredByTheServiceBringsTheNoticeSooner() = runBlocking {
        trip(); server.enqueue(bus("07:50", "09:40", 6600)); run("08:34"); assertEquals("08:40", planned())
        run("08:40"); assertEquals("Leave by 08:50: pick up the car, 11:30", words(go())!![0]); assertTrue(words(go())!![1].startsWith("1 h 50 min $same."))
    }

    @Test fun oneRequestForABookingAlsoAfterAStartInTwoFoldersAndInTwoLooks() = runBlocking {
        trip(); trip(); server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(404) }
        listOf(async { run("08:40") }, async { run("08:40") }).forEach { it.await() }
        run("08:41", again = true); run("09:30"); run("10:30"); assertEquals("an error is no reason to repeat", 1, server.requestCount)
        assertEquals(listOf("Leave by 11:00: pick up the car, 11:30", "About 20 min $same. Kestrel Cars, 4 Harbour Road, Selvhaven. Booking KC-7719."), words(go()))
    }

    @Test fun onlyOneRequestIsUnderWayAtATime() = runBlocking {
        val f = trip(); booked(f, 9, "2026-03-17T14:00", Leg(type = Leg.TABLE, name = "Gasthof Lind", from = Spot("Gasthof Lind", address = "2 Mill Lane", zone = "Europe/Berlin", lat = 54.40, lon = 10.14)))
        val second = java.util.concurrent.CountDownLatch(2); val open = java.util.concurrent.atomic.AtomicInteger(); val most = java.util.concurrent.atomic.AtomicInteger()
        // The first answer is held back for a moment, in which a second request would come.
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { most.accumulateAndGet(open.incrementAndGet(), ::maxOf); second.countDown(); second.await(400, java.util.concurrent.TimeUnit.MILLISECONDS); open.decrementAndGet(); return MockResponse().setResponseCode(404) } }
        val c = card(f, "08:00"); val later = AheadWatch.planned(ctx, at("08:00")).single { it.card.legType == Leg.TABLE }.card
        listOf(c, later, c).map { async(kotlinx.coroutines.Dispatchers.IO) { LeaveDesk.ask(ctx, it, at("08:00"), tap = true) } }.forEach { it.await() }
        assertEquals("one for each booking", 2, server.requestCount); assertEquals(1, most.get())
    }

    @Test fun aNoticeDoesNotWaitForTheService() = runBlocking {
        trip(); var standing: Notification? = null; var book = ""
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest): MockResponse { standing = go(); book = ctx.getSharedPreferences("leave_asked", Context.MODE_PRIVATE).getString("book", "")!!; return MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_START) } }
        run("10:35"); assertEquals(1, server.requestCount); assertNotNull("it was there before the request", standing); assertTrue("written down before it is sent, also when the app dies now", "car:start" in book); assertEquals("Leave by 11:00: pick up the car, 11:30", words(go())!![0])
    }

    /** An answer is for the place it was asked from: after it, from another one, there is an estimate and one more request. */
    @Test fun whoMovedIsNotToldTheTravelTimeOfBefore() = runBlocking {
        val f = trip(stay = false); server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = bus("09:53", "10:17", 1440) }
        fun from(n: Int) = generateSequence { server.takeRequest(100, java.util.concurrent.TimeUnit.MILLISECONDS) }.map { it.requestUrl!!.queryParameter("fromPlace") }.toList().also { assertEquals(n, server.requestCount) }
        suspend fun way(t: String) = Leave.way(LeaveDesk.of(ctx, card(f, t), at(t))!!, berlin, at(t).toInstant())
        LeaveDesk.here = here(54.35, 10.14, at("08:38")); LeaveDesk.started(ctx, card(f, "08:38"), at("08:38")); run("08:40"); assertEquals(listOf("54.350,10.140"), from(1)); assertEquals("24 min by public transport from where you are", way("08:41"))
        // As far away as before, and on the other side of it.
        LeaveDesk.here = here(54.29, 10.14, at("08:55")); LeaveDesk.started(ctx, card(f, "08:55"), at("08:55")); assertEquals("About 30 min by public transport from where you are", way("08:55"))
        run("08:56"); assertEquals(listOf("54.290,10.140"), from(2)); assertEquals("24 min by public transport from where you are", way("08:56"))
        LeaveDesk.here = here(54.2901, 10.14, at("09:07")); LeaveDesk.started(ctx, card(f, "09:07"), at("09:07")); assertEquals("a new look at the same place", "24 min by public transport from where you are", way("09:07"))
        LeaveDesk.here = here(54.40, 10.14, at("09:20")); LeaveDesk.started(ctx, card(f, "09:20"), at("09:20")); assertTrue(way("09:20").startsWith("About ")); run("09:21"); run("09:40"); assertEquals("one more, and not at every step", 2, server.requestCount)
    }
    /** At the hotel a look finds nothing new, so the page does not begin again. */
    @Test fun aLookAtTheHotelIsNoNews() = runBlocking {
        val f = trip(); LeaveDesk.service = { null }; val n = LeaveDesk.news.value; LeaveDesk.here = here(54.336, 10.14, at("09:00")); repeat(3) { LeaveDesk.started(ctx, card(f, "09:00"), at("09:00")) }; assertEquals(n, LeaveDesk.news.value)
    }

    /** A file that cannot be read stops the requests for a day and not for good. */
    @Test fun aBrokenBookIsFullForADay() = runBlocking {
        val kv = ctx.getSharedPreferences("leave_asked", Context.MODE_PRIVATE); kv.edit().putString("book", "{broken").commit(); server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(404) }
        val f = trip(); booked(f, 9, "2026-03-18T14:00", Leg(type = Leg.TABLE, name = "Gasthof Lind", from = Spot("Gasthof Lind", address = "2 Mill Lane", zone = "Europe/Berlin", lat = 54.40, lon = 10.14)))
        run("08:40"); run("10:30"); assertEquals(0, server.requestCount); AheadWatch.run(ctx, now = at("11:10").plusDays(1)); assertEquals("a day later", 1, server.requestCount)
    }
    /** The follow after Directions ends with its booking, and the health lock takes the name out of what stands already. */
    @Test fun whoIsOnTheWayIsFollowedOnlyWhileTheBookingStands() = runBlocking {
        val f = folder("Your health", Folder.HEALTH); val e = dao.insertEntries(listOf(FolderEntry(folderId = f, kind = "appointment", words = "Blood test with Dr. Linde", value = "2026-03-17T11:20", quote = "x", source = FolderEntry.MAIL, sourceId = 0, at = ms, place = """{"at":"Praxis Linde","address":"7 Elm Street","lat":54.60,"lon":10.14}"""))).first()
        val c = AheadWatch.planned(ctx, at("10:00")).single().card; fun on() { TripFollow.trip.value = Trip(Target(Point(54.60, 10.14), "Praxis Linde"), 300.0, Long.MAX_VALUE, Booking(f, Ahead.One(c).key)) }
        on(); LeaveDesk.followed(ctx, at("10:00")); assertEquals("Praxis Linde", TripFollow.trip.value?.to?.name)
        val said = Notification.Builder(ctx, Notif.CH_REMIND).setSmallIcon(1).setContentTitle("You are close to Praxis Linde").addExtras(android.os.Bundle().apply { putLong(TripFollow.FOLDER, f); putString("app.caboose.trip.key", Ahead.One(c).key) }).build()
        nm.notify(7811, said); LeaveDesk.followed(ctx, at("10:00")); assertEquals(1, nm.activeNotifications.size)
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true); Prefs.get(ctx).update { it.copy(lockOn = true) }; LeaveDesk.followed(ctx, at("10:01"))
        assertEquals("your appointment", TripFollow.trip.value?.to?.name); assertTrue("it named the practice", nm.activeNotifications.isEmpty())
        // One that names nothing stays while its booking does.
        nm.notify(7811, Notification.Builder(ctx, Notif.CH_REMIND).setSmallIcon(1).setContentTitle("You are close to your appointment").addExtras(android.os.Bundle().apply { putLong("app.caboose.trip.folder", f); putString("app.caboose.trip.key", Ahead.One(c).key) }).build())
        for (t in listOf("10:01", "11:21", "18:00")) { LeaveDesk.followed(ctx, at(t)); assertEquals(t, 1, nm.activeNotifications.size) }
        dao.dropEntries(listOf(e)); LeaveDesk.followed(ctx, at("10:02")); assertNull("cancelled", TripFollow.trip.value); assertTrue("cancelled", nm.activeNotifications.isEmpty())
        val t = trip(); val car = card(t, "10:00"); TripFollow.trip.value = Trip(Target(Point(54.32, 10.14), "Kestrel Cars"), 300.0, Long.MAX_VALUE, Booking(t, Ahead.One(car).key))
        LeaveDesk.followed(ctx, at("10:00")); assertNotNull(TripFollow.trip.value); FolderCare(FolderDesk.work(ctx)).close(t, car); LeaveDesk.followed(ctx, at("10:01")); assertNull("picked up", TripFollow.trip.value)
        TripFollow.booked(ctx, Target(Point(54.32, 10.14), "x"), Booking(t, "k"), 0); assertNull("over half an hour ago", TripFollow.trip.value)
    }

    @Test fun aPauseHoldsForEveryBookingAndOverAStart() = runBlocking {
        trip(); val f = folder("Another"); booked(f, 9, "2026-03-17T14:00", Leg(type = Leg.TABLE, name = "Gasthof Lind", from = Spot("Gasthof Lind", address = "2 Mill Lane", zone = "Europe/Berlin", lat = 54.40, lon = 10.14)))
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "7200")); server.enqueue(bus("12:00", "12:30", 1800))
        run("08:40"); assertEquals(1, server.requestCount); run("10:38", again = true); assertEquals("they said two hours", 1, server.requestCount); run("11:10"); assertEquals("the next booking may ask after it", 2, server.requestCount)
    }

    @Test fun aTapAsksAgainButNotTwiceInTenMinutes() = runBlocking {
        val f = trip(); server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = bus("09:53", "10:17", 1440) }
        run("08:40"); assertEquals(1, server.requestCount); val c = card(f, "08:40")
        LeaveDesk.choose(ctx, c, Leave.By.FOOT, at("08:45")); assertEquals(false, LeaveDesk.ask(ctx, c, at("08:45"), tap = true)); assertEquals(1, server.requestCount)
        assertEquals("About 45 min on foot from Hotel Brygga", Leave.way(LeaveDesk.of(ctx, c, at("08:45"))!!, berlin)); run("08:52"); assertEquals("not by itself", 1, server.requestCount)
        LeaveDesk.ask(ctx, c, at("08:51"), tap = true); assertEquals(2, server.requestCount); server.takeRequest(); assertEquals("", server.takeRequest().requestUrl!!.queryParameter("transitModes"))
    }

    @Test fun aNewTravelTimeAfterTheNoticeChangesItWithoutASecondRing() = runBlocking {
        val f = trip(); LeaveDesk.service = { null }; val far = here(54.60, 10.14, at("09:25"))
        LeaveDesk.here = far; LeaveDesk.started(ctx, card(f, "09:25"), at("09:25")); run("09:50"); val n = go()!!; assertEquals("Leave by 09:55: pick up the car, 11:30", words(n)!![0])
        LeaveDesk.here = here(54.336, 10.14, at("10:00")); run("10:00")
        assertEquals("Leave by 11:00: pick up the car, 11:30", words(go())!![0]); assertEquals("it stands and makes no sound", Notification.GROUP_ALERT_SUMMARY, go()!!.groupAlertBehavior)
        nm.cancelAll(); run("10:30"); assertNull("it does not come once more in its new time", go())
    }

    @Test fun withoutAStartOrANetworkItIsTheNoticeOfBefore() = runBlocking {
        val f = trip(stay = false); run("08:40"); run("10:29"); assertNull(go()); run("10:30"); assertEquals("Pick up the car, 11:30", words(go())!![0]); assertEquals(0, server.requestCount)
        assertTrue("the first card that needs it may ask", LeaveDesk.wants(ctx, card(f, "10:30"), at("10:30"))); LeaveDesk.answered(ctx); assertEquals("Not now is final", false, LeaveDesk.wants(ctx, card(f, "10:30"), at("10:30")))
        clean(); val g = trip(); assertEquals("refused, and the stay is known: no question", false, LeaveDesk.wants(ctx, card(g, "09:00"), at("09:00")))
        shadowOf(ctx.getSystemService(android.net.ConnectivityManager::class.java)).setDefaultNetworkActive(false); shadowOf(ctx.getSystemService(android.net.ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        run("08:40"); assertEquals(0, server.requestCount); run("10:30"); assertEquals("Leave by 11:00: pick up the car, 11:30", words(go())!![0])
    }

    @Test fun whoIsThereAlreadyIsNotSentOff() = runBlocking {
        val f = trip(); LeaveDesk.here = here(54.3203, 10.1402, at("10:20")); LeaveDesk.started(ctx, card(f, "10:20"), at("10:20")); run("10:30")
        assertEquals(listOf("Pick up the car, 11:30", "You are there. Kestrel Cars, 4 Harbour Road, Selvhaven. Booking KC-7719."), words(go())); assertEquals(0, server.requestCount)
    }

    /** A trip with more places than the phone keeps: the page ends its work, asks for none twice while it is open, and knows them all. */
    @Test fun eachAddressIsLookedUpOnceForAVisit() = runBlocking {
        val asked = java.util.Collections.synchronizedList(ArrayList<String>()); val all = (1..75).map { "$it Harbour Road, Selvhaven" }; val tried = HashSet<String>(); val spots = HashSet<String>()
        LeaveDesk.lookup = { _, a -> asked += a; if (asked.size > 200) throw AssertionError("it goes on and on"); if (a.startsWith("7 ")) null else Located(Point(54.3, 10.1), "Europe/Berlin") }
        repeat(2) { LeaveDesk.locate(ctx, all, tried) { spots += it.spots.keys } }
        assertEquals(all, asked); assertEquals(all.toSet() - "7 Harbour Road, Selvhaven", spots)
    }

    /** A place that an older version looked up has no zone. The page asks for it, and keeps the place while there is no answer. */
    @Test fun aPlaceOfBeforeGetsItsZone() = runBlocking {
        val a = "4 Harbour Road, Selvhaven"; ctx.getSharedPreferences("leave", Context.MODE_PRIVATE).edit().putString("spots", "{\"$a\":{\"at\":1,\"lat\":54.32,\"lon\":10.14}}").commit()
        LeaveDesk.lookup = { _, _ -> null }; LeaveDesk.locate(ctx, listOf(a), HashSet()) {}
        assertEquals(Point(54.32, 10.14), LeaveDesk.known(ctx).spots[a]); assertEquals("", LeaveDesk.known(ctx).zones[a])
        LeaveDesk.lookup = { _, _ -> Located(Point(54.32, 10.14), "Europe/Berlin") }; LeaveDesk.locate(ctx, listOf(a), HashSet()) {}
        assertEquals("Europe/Berlin", LeaveDesk.known(ctx).zones[a])
    }

    /** The position 47.123456, 8.654321 goes to the travel service to 100 m, and is in no log, no file, no notice and no prompt. */
    @Test fun aPositionIsFoundNowhereElse() = runBlocking {
        ShadowLog.clear(); val f = trip(stay = false); val lat = 47.123456; val lon = 8.654321
        dao.updateEntries(dao.entriesOnce(f).map { it.copy(plan = car.copy(from = desk.copy(lat = 47.2, lon = 8.7)).text) })
        LeaveDesk.here = here(lat, lon, at("08:38")); LeaveDesk.started(ctx, card(f, "08:38"), at("08:38")); server.enqueue(bus("09:53", "10:17", 1440)); run("08:40"); run("10:30")
        val r = server.takeRequest(); assertEquals("47.123,8.654", r.requestUrl!!.queryParameter("fromPlace")); assertTrue("no name, no booking: ${r.path}", listOf("Kestrel", "KC-7719", "Harbour", "47.1234").none { it in r.path!! })
        assertEquals("About 24 min by public transport from where you were at 08:38.", words(go())!![1].substringBefore(". ") + ".")
        val files = File(ctx.applicationInfo.dataDir).walk().filter { it.isFile }.toList(); assertTrue("the files were looked at", files.any { it.name == "leave.xml" })
        val w = FolderWhole(dao.one(f)!!, dao.mailsOnce(f), dao.entriesOnce(f), berlin)
        val all = files.associate { it.path to it.readText(Charsets.ISO_8859_1) } + ("log" to ShadowLog.getLogs().joinToString("\n") { "${it.tag} ${it.msg} ${it.throwable}" }) + ("notices" to nm.activeNotifications.joinToString("\n") { "${it.notification.extras} ${words(it.notification)}" }) + ("prompt" to FolderAsk.card(w, 8_000) + FolderAsk.page(w, 8_000))
        for ((where, text) in all) for (p in listOf("47.12", "8.654", "8.65")) assertTrue("$p in $where", p !in text)
    }

    @Test fun anAppointmentOfALockedFolderKeepsItsPlaceToItself() = runBlocking {
        val t = folder(); booked(t, 2, "2026-03-16T15:00", hotel); val f = folder("Your health", Folder.HEALTH)
        dao.insertEntries(listOf(FolderEntry(folderId = f, kind = "appointment", words = "Blood test with Dr. Linde", value = "2026-03-17T11:20", quote = "x", source = FolderEntry.MAIL, sourceId = 0, at = ms, place = """{"at":"Praxis Linde","address":"7 Elm Street","lat":54.60,"lon":10.14}""")))
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true); Prefs.get(ctx).update { it.copy(lockOn = true) }; LeaveDesk.service = { null }
        run("09:34"); assertNull(go()); run("09:35"); val n = go()!!; assertEquals("the way moves the time and says nothing", listOf("Appointment, 11:20", "Open it to read more."), words(n)); assertTrue(n.actions.isNullOrEmpty())
        assertTrue("${words(n)}${words(n.publicVersion)}".let { s -> listOf("Leave", "Linde", "Elm", "Brygga", "min").none { it in s } })
        val c = AheadWatch.planned(ctx, at("09:35")).single { it.card.folderId == f }.card; assertEquals("nor does the notice on the way there", "your appointment", LeaveDesk.called(ctx, c))
        Prefs.get(ctx).update { it.copy(lockOn = false) }; assertEquals("Praxis Linde", LeaveDesk.called(ctx, c))
    }
}
