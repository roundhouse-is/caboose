package app.caboose.folders

import org.junit.Assert.assertFalse
import android.os.Bundle
import android.app.RemoteInput
import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.calendar.MomentCard
import app.caboose.data.AppLock
import app.caboose.data.BackupCodec
import app.caboose.data.BackupDoc
import app.caboose.data.BackupFiles
import app.caboose.data.Prefs
import app.caboose.surfaces.BootReceiver
import app.caboose.work.Notif
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone

/** From the folder in the store to the notice on the phone, locked and unlocked. No mailbox and no server is set up, and none is needed. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AheadNoticeTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = FolderDesk.dao(ctx)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val am = ctx.getSystemService(AlarmManager::class.java)
    private val berlin = ZoneId.of("Europe/Berlin")
    private val saved = TimeZone.getDefault()
    private val day = LocalDate.parse("2026-03-17")
    private val ms = day.minusDays(10).atStartOfDay(berlin).toInstant().toEpochMilli()

    @Before fun up() {
        TimeZone.setDefault(TimeZone.getTimeZone(berlin))
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        Notif.channels(ctx); clean()
    }
    @After fun down() { clean(); TimeZone.setDefault(saved) }
    private fun clean() {
        nm.cancelAll(); ShadowAlarmManager.setCanScheduleExactAlarms(true); ctx.getSharedPreferences(AheadWatch.TAG, Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(false); Prefs.get(ctx).update { it.copy(lockOn = false) }
        runBlocking { dao.clear() }
    }

    private fun at(t: String, zone: ZoneId = berlin): ZonedDateTime = LocalDateTime.parse(t).atZone(zone)
    private val car = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", from = Spot("Kestrel Cars", address = "4 Harbour Road, Selvhaven", zone = "Europe/Berlin"), end = "2026-03-21T17:00")

    private suspend fun folder(name: String = "Selvhaven in March", kind: String = Folder.TRIP, told: FolderTold = FolderTold()): Long =
        dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = kind, told = FolderTold.write(told)))
    private suspend fun mail(f: Long, uid: Long, at: Long = ms): Long = dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = uid, messageId = "<m$uid@trip.example>", sender = "bookings@kestrel.example",
        senderName = "Kestrel Cars", subject = "Booking", at = at, text = "Your booking KC-7719. The door code is 4471#.", place = FolderMail.IN, readAt = at))
    private suspend fun booked(f: Long, mail: Long, value: String, leg: Leg, words: String = "Rental car", at: Long = ms): Long =
        dao.insertEntries(listOf(FolderEntry(folderId = f, kind = Leg.KIND, words = words, value = value, quote = words, source = FolderEntry.MAIL, sourceId = mail, at = at, plan = leg.text))).first()
    /** The trip of the tests: a car from Tuesday 11:30 to Saturday 17:00. */
    private suspend fun trip(told: FolderTold = FolderTold()): Triple<Long, Long, Long> { val f = folder(told = told); val m = mail(f, 1); return Triple(f, m, booked(f, m, "2026-03-17T11:30", car)) }

    private fun standing(id: Int): Notification? = nm.activeNotifications.firstOrNull { it.tag == AheadWatch.TAG && it.id == id }?.notification
    private fun words(n: Notification?): List<String>? = n?.extras?.let { listOf(it.getCharSequence(Notification.EXTRA_TITLE).toString(), it.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()) }
    private fun locked(n: Notification?) = words(n?.publicVersion)
    private fun planned(): LocalDateTime? = shadowOf(am).scheduledAlarms.filter { shadowOf(it.operation).savedIntent.action == AheadWatch.ACTION_DUE }.minOfOrNull { it.triggerAtTime }?.let { Instant.ofEpochMilli(it).atZone(berlin).toLocalDateTime() }
    private fun intent(p: PendingIntent): Intent = shadowOf(p).savedIntent
    private fun tap(n: Notification, label: String): Intent = intent(n.actions.single { it.title == label }.actionIntent)
    private suspend fun card(f: Long, t: String): MomentCard.Card? = FolderState(dao.mailsOnce(f), dao.entriesOnce(f), berlin).let { s -> val now = at(t); MomentCard.of(FolderTrip.of(s, berlin, 1)!!, AgreementTerms.of(s.given, s.mails, berlin), now.toInstant(), now.toLocalDate()) }
    /** The pick-up is off the card at [t], and the return comes up the day before it. */
    private suspend fun returnWaits(f: Long, t: String) { assertNull("the return waits", card(f, t)); assertEquals("Return the car", card(f, "2026-03-20T09:00")!!.title) }
    private suspend fun earlier(f: Long, t: String): List<String> = FolderState(dao.mailsOnce(f), dao.entriesOnce(f), berlin).let { s -> val now = at(t); MomentCard.earlier(FolderTrip.of(s, berlin, 1)!!, AgreementTerms.of(s.given, s.mails, berlin), now.toInstant(), now.toLocalDate()).map { it.title } }

    // ---- the list by day ----

    @Test fun aFolderIsWorkedOutOnceUntilItChanges() = runBlocking {
        val (f, m, _) = trip(); val now = at("2026-03-16T12:00"); val first = AheadWatch.read(ctx, now) { true }.single()
        assertSame("nothing changed", first, AheadWatch.read(ctx, now) { true }.single())
        booked(f, m, "2026-03-18T19:00", Leg(type = Leg.TABLE, name = "Gasthof Lind"), "Table")
        assertEquals(3, AheadWatch.read(ctx, now) { true }.single().booked.size)
    }

    /** Red while what was cancelled in Your health was named on the display of a locked phone. */
    @Test fun aCancelledBookingOfYourHealthIsHiddenByTheLock() = runBlocking {
        val f = folder("Your health", Folder.HEALTH); val m = mail(f, 1); booked(f, m, "2026-03-17T11:30", Leg(type = Leg.TABLE, name = "Praxis Linde", cancelled = true), "Blood test")
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true); Prefs.get(ctx).update { it.copy(lockOn = true) }
        val lost = AheadWatch.day(ctx, at("2026-02-01T12:00")).second
        assertEquals(listOf("A cancelled appointment"), lost.map { app.caboose.actions.DayList.title(it) })
    }

    /** 60 folders with 2,000 entries. */
    @Test fun manyFoldersAreWorkedOutOnce() = runBlocking {
        repeat(60) { n -> val f = folder("Trip $n"); val m = mail(f, n + 1L); booked(f, m, "2026-03-17T11:30", car)
            dao.insertEntries(List(if (n < 20) 33 else 32) { FolderEntry(folderId = f, kind = "event", words = "Note $it of the trip", value = "$it", quote = "Note", source = FolderEntry.MAIL, sourceId = m, at = ms, plan = "") }) }
        val now = at("2026-03-16T12:00"); fun took(t: Long) = (System.nanoTime() - t) / 1_000_000
        val a = System.nanoTime(); val first = AheadWatch.read(ctx, now) { true }; val whole = took(a); val b = System.nanoTime(); val second = AheadWatch.read(ctx, now) { true }; val again = took(b)
        println("DAYS worked out $whole ms, asked again $again ms"); assertEquals(120, second.sumOf { it.booked.size }); assertTrue(first.zip(second).all { (x, y) -> x === y })
    }

    // ---- when it comes ----

    @Test fun theEveningBeforeAndTheTimeToGoComeAlsoWhenTheFolderSpokeAndThePageWasOpened() = runBlocking {
        val (f, _, _) = trip(FolderTold(day = "2026-03-16"))
        dao.setSeen(f,at("2026-03-16T15:00").toInstant().toEpochMilli()); AheadWatch.seen(ctx, card(f, "2026-03-16T15:00"), at("2026-03-16T15:00"))
        AheadWatch.run(ctx, now = at("2026-03-16T17:59")); assertNull(standing(AheadWatch.EVENING)); assertEquals("2026-03-16T18:00", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-16T18:00"))
        assertEquals(listOf("Tomorrow 11:30: pick up the car", "Kestrel Cars, 4 Harbour Road, Selvhaven.\nStill to pack: 1 thing"), words(standing(AheadWatch.EVENING)))
        val list = tap(standing(AheadWatch.EVENING)!!, "Open the list"); assertTrue("${list.data}", FolderSpot.PACK in "${list.data} ${list.extras?.keySet()?.map { list.extras?.get(it) }}")
        assertTrue("a locked phone says nothing of it", locked(standing(AheadWatch.EVENING))!!.none { "pack" in it })
        assertEquals(listOf("Tomorrow 11:30: pick up the car", "Unlock to see where"), locked(standing(AheadWatch.EVENING)))
        assertEquals(Notification.VISIBILITY_PRIVATE, standing(AheadWatch.EVENING)!!.visibility)
        assertEquals("the next look is at midnight, for the word Tomorrow", "2026-03-17T00:00", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-17T00:00"))
        assertEquals("Today 11:30: pick up the car", words(standing(AheadWatch.EVENING))!![0])
        AheadWatch.run(ctx, now = at("2026-03-17T07:00")); assertNull("it ends in the morning", standing(AheadWatch.EVENING)); assertEquals("2026-03-17T10:30", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-17T10:30")); val go = standing(AheadWatch.GO)!!
        assertEquals(listOf("Pick up the car, 11:30", "Kestrel Cars, 4 Harbour Road, Selvhaven. Booking KC-7719."), words(go))
        assertEquals(listOf("Pick-up at 11:30", "Unlock to see where"), locked(go))
        assertEquals("Picked up", go.actions.first().title.toString()); assertTrue("a locked phone asks for its unlocking first", go.actions.all { it.isAuthenticationRequired })
        assertEquals("it does not go with a tap, and it can be swiped away", 0, go.flags and (Notification.FLAG_AUTO_CANCEL or Notification.FLAG_ONGOING_EVENT))
        assertTrue("no code from a mail", nm.activeNotifications.none { "4471" in words(it.notification).toString() + locked(it.notification) })
        AheadWatch.run(ctx, now = at("2026-03-17T10:40")); assertSame("the same notice is not posted twice", go, standing(AheadWatch.GO))
        AheadWatch.run(ctx, now = at("2026-03-17T14:30")); assertNull("past", standing(AheadWatch.GO))
    }

    @Test fun whereNoExactAlarmIsAllowedItComesHalfAnHourSooner() = runBlocking {
        trip(); ShadowAlarmManager.setCanScheduleExactAlarms(false)
        AheadWatch.run(ctx, now = at("2026-03-17T09:59")); assertNull(standing(AheadWatch.GO)); assertEquals("2026-03-17T10:00", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-17T10:00")); val go = standing(AheadWatch.GO); assertNotNull(go)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        AheadWatch.run(ctx, now = at("2026-03-17T10:05")); assertSame("allowed later, it stays", go, standing(AheadWatch.GO))
        AheadWatch.run(ctx, now = at("2026-03-17T10:30")); assertSame(go, standing(AheadWatch.GO))
    }

    @Test fun aFolderWithoutRemindersAndAClosedOneSayNothing() = runBlocking {
        val (f, _, _) = trip(FolderTold(off = true))
        AheadWatch.run(ctx, now = at("2026-03-16T18:00")); assertTrue(nm.activeNotifications.isEmpty()); assertNull(planned())
        dao.setTold(f, ""); AheadWatch.run(ctx, now = at("2026-03-16T18:01")); assertNotNull(standing(AheadWatch.EVENING))
        dao.setState(f, Folder.CLOSED); AheadWatch.run(ctx, now = at("2026-03-16T18:02")); assertNull(standing(AheadWatch.EVENING)); assertNull(planned())
    }

    // ---- never wrong, never twice ----

    @Test fun aMailThatMovesTheTimeLeavesOneNoticeWithTheNewTime() = runBlocking {
        val (f, _, _) = trip()
        AheadWatch.run(ctx, now = at("2026-03-16T18:00"))
        suspend fun moves(uid: Long, value: String) { val m = mail(f, uid, ms + uid); val e = booked(f, m, value, car, at = ms + uid); dao.updateEntries(dao.entriesOnce(f).filter { it.id != e }.map { it.copy(replacedBy = e) }) }
        moves(2, "2026-03-17T12:00"); AheadWatch.run(ctx, now = at("2026-03-16T19:00"))
        assertEquals("Tomorrow 12:00: pick up the car", words(standing(AheadWatch.EVENING))!![0]); assertEquals(1, nm.activeNotifications.count { it.tag == AheadWatch.TAG })
        AheadWatch.run(ctx, now = at("2026-03-17T11:00")); assertEquals("Pick up the car, 12:00", words(standing(AheadWatch.GO))!![0])
        moves(3, "2026-03-17T15:00"); AheadWatch.run(ctx, now = at("2026-03-17T11:05"))
        assertNull("the old one goes", standing(AheadWatch.GO)); assertEquals("2026-03-17T14:00", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-17T14:00")); assertEquals("Pick up the car, 15:00", words(standing(AheadWatch.GO))!![0])
    }

    @Test fun aCancelledBookingAndAMailTakenOutTakeTheNoticeAway() = runBlocking {
        val (f, m, e) = trip()
        AheadWatch.run(ctx, now = at("2026-03-17T10:30")); assertNotNull(standing(AheadWatch.GO))
        val row = dao.entriesOnce(f).single { it.id == e }; dao.updateEntries(listOf(row.copy(plan = car.copy(cancelled = true).text)))
        AheadWatch.run(ctx, now = at("2026-03-17T10:31")); assertNull(standing(AheadWatch.GO)); assertNull(planned())
        dao.updateEntries(listOf(row)); AheadWatch.run(ctx, now = at("2026-03-16T18:00")); assertNotNull(standing(AheadWatch.EVENING))
        dao.updateMails(listOf(dao.mailsOnce(f).single { it.id == m }.copy(place = FolderMail.OUT))); AheadWatch.run(ctx, now = at("2026-03-16T18:05"))
        assertNull(standing(AheadWatch.EVENING)); assertNull(planned())
    }

    @Test fun thePhoneStartedAgainBringsBackWhatNobodyAnswered() = runBlocking {
        trip(); AheadWatch.run(ctx, now = at("2026-03-17T10:30")); nm.cancelAll()
        AheadWatch.run(ctx, now = at("2026-03-17T10:35")); assertNull("a look alone does not say it twice", standing(AheadWatch.GO))
        AheadWatch.run(ctx, again = true, now = at("2026-03-17T10:40")); assertNotNull(standing(AheadWatch.GO))
        val gone = intent(standing(AheadWatch.GO)!!.deleteIntent); nm.cancelAll(); AheadWatch.answer(ctx, gone, at("2026-03-17T10:41"))
        AheadWatch.run(ctx, again = true, now = at("2026-03-17T10:45")); assertNull("swiped away, it stays away", standing(AheadWatch.GO))
    }

    @Test fun theEveningThatWasSwipedAwayStaysAwayAfterAStart() = runBlocking {
        trip(); AheadWatch.run(ctx, now = at("2026-03-16T18:00")); nm.cancelAll()
        AheadWatch.run(ctx, again = true, now = at("2026-03-16T18:10")); val n = standing(AheadWatch.EVENING); assertNotNull(n)
        nm.cancelAll(); AheadWatch.answer(ctx, intent(n!!.deleteIntent), at("2026-03-16T18:20"))
        AheadWatch.run(ctx, again = true, now = at("2026-03-16T19:00")); assertNull(standing(AheadWatch.EVENING))
    }

    @Test fun theClockPutBackOrForwardLeavesOneRightNotice() = runBlocking {
        trip(); AheadWatch.run(ctx, now = at("2026-03-17T10:30")); assertNotNull(standing(AheadWatch.GO))
        AheadWatch.run(ctx, now = at("2026-03-16T12:00")); assertNull("it is still to come", standing(AheadWatch.GO)); assertEquals("2026-03-16T18:00", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-16T18:00")); assertNotNull(standing(AheadWatch.EVENING))
        AheadWatch.run(ctx, now = at("2026-03-17T10:45")); assertNull(standing(AheadWatch.EVENING)); assertNotNull("said again in its time", standing(AheadWatch.GO))
    }

    @Test fun inAnotherZoneItRingsAtTheInstantAndShowsBothClocks() = runBlocking {
        val f = folder(); booked(f, mail(f, 1), "2026-03-17T21:45", Leg(type = Leg.FLIGHT, number = "NV 415", from = Spot("Lisbon", zone = "Europe/Lisbon"), to = Spot("Berlin", zone = "Europe/Berlin"), end = "2026-03-18T01:30"), "Flight")
        AheadWatch.run(ctx, now = at("2026-03-17T12:00")); assertEquals("2026-03-17T19:45", "${planned()}")
        val there = ZoneId.of("Europe/Lisbon"); AheadWatch.run(ctx, now = at("2026-03-17T12:00", there)); assertEquals("the same instant on the other clock", "2026-03-17T19:45", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-17T19:45")); assertEquals(listOf("Flight at 21:45, 22:45 on your phone", "Unlock to see where"), locked(standing(AheadWatch.GO)))
        assertTrue(words(standing(AheadWatch.GO)).toString(), "21:45 is Lisbon time, 22:45 on your phone." in words(standing(AheadWatch.GO))!![1])
        AheadWatch.run(ctx, now = at("2026-03-17T18:50", there)); assertEquals("Flight at 21:45", locked(standing(AheadWatch.GO))!![0])
    }

    @Test fun whatTheLastVersionSaidThisEveningIsNotSaidOnceMore() = runBlocking {
        trip(FolderTold(day = "2026-03-16", said = mapOf("booking:1:2026-03-17T11:30:before" to "2026-03-16")))
        AheadWatch.run(ctx, again = true, now = at("2026-03-16T19:00")); assertNull(standing(AheadWatch.EVENING)); assertEquals("2026-03-17T10:30", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-17T10:30")); assertNotNull("the time to go is new", standing(AheadWatch.GO))
    }

    @Test fun theAppIsWokenByAStartAnUpdateAndEveryChangeOfTheClock() {
        for (a in listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))
            assertTrue(a, ctx.packageManager.queryBroadcastReceivers(Intent(a), 0).any { it.activityInfo.name == BootReceiver::class.java.name })
    }

    // ---- read late ----

    private val flight = Leg(type = Leg.FLIGHT, number = "NV 415", from = Spot("Berlin", code = "BER", zone = "Europe/Berlin"), to = Spot("Lisbon", zone = "Europe/Lisbon"), end = "2026-03-17T08:35")
    private fun rings(n: Notification?) = n!!.groupAlertBehavior == Notification.GROUP_ALERT_ALL
    /** The titles of all that stands, without the row that Android holds them with. */
    private fun says() = nm.activeNotifications.filter { it.tag == AheadWatch.TAG }.map { words(it.notification)!![0] }

    @Test fun aBookingReadLateIsSaidAloudThatEveningAndOnce() = runBlocking {
        val (f, _, _) = trip(); AheadWatch.run(ctx, now = at("2026-03-16T18:00")); assertTrue(rings(standing(AheadWatch.EVENING)))
        val gone = intent(standing(AheadWatch.EVENING)!!.deleteIntent); nm.cancelAll(); AheadWatch.answer(ctx, gone, at("2026-03-16T18:20")); assertEquals(emptyList<String>(), says())
        booked(f, mail(f, 2), "2026-03-17T06:10", flight, "Flight"); AheadWatch.run(ctx, now = at("2026-03-16T19:30")); val n = standing(AheadWatch.EVENING)
        assertEquals(listOf("Tomorrow 06:10: Flight NV 415 to Lisbon", "Berlin (BER).\nThen 11:30: Pick up the car, Kestrel Cars.\nStill to pack: 2 things"), words(n)); assertTrue("it is new, so it rings", rings(n))
        AheadWatch.run(ctx, now = at("2026-03-16T19:31")); assertSame("once", n, standing(AheadWatch.EVENING))
        AheadWatch.run(ctx, now = at("2026-03-17T03:10")); assertEquals("Flight NV 415 to Lisbon, 06:10", words(standing(AheadWatch.GO))!![0]); assertTrue("it was said aloud, so the night stays quiet", !rings(standing(AheadWatch.GO)))
    }

    @Test fun aBookingReadAloudWhileTheNoticeStandsRingsToo() = runBlocking {
        val (f, _, _) = trip(); AheadWatch.run(ctx, now = at("2026-03-16T18:00"))
        booked(f, mail(f, 2), "2026-03-17T06:10", flight, "Flight"); AheadWatch.run(ctx, now = at("2026-03-16T19:30"))
        assertEquals("Tomorrow 06:10: Flight NV 415 to Lisbon", words(standing(AheadWatch.EVENING))!![0]); assertTrue(rings(standing(AheadWatch.EVENING))); assertEquals(1, says().size)
    }

    @Test fun aFlightReadInTheNightRingsWhenItIsTimeToGo() = runBlocking {
        val (f, _, _) = trip(); AheadWatch.run(ctx, now = at("2026-03-16T18:00"))
        booked(f, mail(f, 2), "2026-03-17T06:10", flight, "Flight"); AheadWatch.run(ctx, now = at("2026-03-16T22:30"))
        assertEquals("Tomorrow 06:10: Flight NV 415 to Lisbon", words(standing(AheadWatch.EVENING))!![0]); assertTrue("worded anew without a sound", !rings(standing(AheadWatch.EVENING)))
        AheadWatch.run(ctx, now = at("2026-03-17T03:10")); assertTrue("nobody heard of it", rings(standing(AheadWatch.GO)))
    }

    @Test fun whatNoEveningNamedIsSaidOnceInTheMorning() = runBlocking {
        val f = folder(); booked(f, mail(f, 1), "2026-03-17", Leg(type = Leg.TABLE, name = "Gasthof Lind", from = Spot("Gasthof Lind", address = "2 Mill Lane", zone = "Europe/Berlin")), "Table for two")
        AheadWatch.run(ctx, now = at("2026-03-16T23:00")); assertEquals(emptyList<String>(), says()); assertEquals("2026-03-17T07:00", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-17T07:00")); assertEquals(listOf("Today: Table at Gasthof Lind"), says())
        val n = nm.activeNotifications.single { it.tag == AheadWatch.TAG }.notification; assertTrue(rings(n)); assertEquals(listOf("Today: a table", "Unlock to see where"), locked(n)); assertNull(planned())
        AheadWatch.run(ctx, now = at("2026-03-17T07:05")); assertSame(n, nm.activeNotifications.single { it.tag == AheadWatch.TAG }.notification)
        nm.cancelAll(); AheadWatch.run(ctx, now = at("2026-03-17T07:10")); assertEquals("a look alone does not say it twice", emptyList<String>(), says())
        AheadWatch.run(ctx, again = true, now = at("2026-03-17T07:20")); val back = nm.activeNotifications.single { it.tag == AheadWatch.TAG }.notification; assertTrue("after a start it comes back without a sound", !rings(back))
        nm.cancelAll(); AheadWatch.answer(ctx, intent(back.deleteIntent), at("2026-03-17T07:30")); AheadWatch.run(ctx, again = true, now = at("2026-03-17T07:40")); assertEquals("swiped away, it stays away", emptyList<String>(), says())
    }

    @Test fun aDayThatTheEveningNamedIsNotSaidInTheMorning() = runBlocking {
        val f = folder(); booked(f, mail(f, 1), "2026-03-17", Leg(type = Leg.TABLE, name = "Gasthof Lind", from = Spot("Gasthof Lind", zone = "Europe/Berlin")), "Table for two")
        AheadWatch.run(ctx, now = at("2026-03-16T18:00")); assertEquals(listOf("Tomorrow: Table at Gasthof Lind"), says())
        AheadWatch.run(ctx, now = at("2026-03-17T07:00")); assertEquals(emptyList<String>(), says()); assertNull(planned())
        booked(f, mail(f, 2), "2026-03-17", Leg(name = "Harbour fair", from = Spot("Pier 2", zone = "Europe/Berlin")), "Harbour fair"); AheadWatch.run(ctx, now = at("2026-03-17T15:00")); assertEquals("read on its own day", listOf("Today: Harbour fair"), says())
    }

    @Test fun aFolderMadeWhenTheMomentIsOverDoesNotRing() = runBlocking {
        val f = folder(); booked(f, mail(f, 1), "2026-03-17T09:00", Leg(type = Leg.TRAIN, number = "R 41", from = Spot("Kornmark", zone = "Europe/Berlin"), to = Spot("Selvhaven", zone = "Europe/Berlin")), "Train")
        AheadWatch.run(ctx, now = at("2026-03-17T15:00")); assertEquals(emptyList<String>(), says()); AheadWatch.run(ctx, again = true, now = at("2026-03-17T15:05")); assertEquals(emptyList<String>(), says())
    }

    @Test fun aNoticeThatStandsStaysWhileItsMomentIsNotPast() = runBlocking {
        val f = folder(); booked(f, mail(f, 1), "2026-03-17T09:00", Leg(type = Leg.TRAIN, number = "R 41", from = Spot("Kornmark", zone = "Europe/Berlin"), to = Spot("Selvhaven", zone = "Europe/Berlin")), "Train")
        AheadWatch.run(ctx, now = at("2026-03-17T08:00")); val go = standing(AheadWatch.GO)!!; AheadWatch.run(ctx, now = at("2026-03-17T09:30")); assertSame(go, standing(AheadWatch.GO))
    }

    // ---- several in one notice ----

    /** Out of the hotel by 11:00, and a train at 11:20. */
    private suspend fun outAndAway() {
        val f = folder(); val m = mail(f, 1)
        booked(f, m, "2026-03-15T15:00", Leg(type = Leg.STAY, name = "Casa Azulina", from = Spot("Casa Azulina", address = "1 Quay Lane, Selvhaven", zone = "Europe/Berlin"), end = "2026-03-17T11:00"), "Hotel"); train(f, m, "11:20")
    }
    private suspend fun train(f: Long, m: Long, t: String) = booked(f, m, "2026-03-17T$t", Leg(type = Leg.TRAIN, number = "R ${t.take(2)}${t.takeLast(2)}", from = Spot("Kornmark", zone = "Europe/Berlin"), to = Spot("Selvhaven", zone = "Europe/Berlin")), "Train")

    @Test fun aLookASwipeAndAClosingLeaveAJointNoticeInPeace() = runBlocking {
        for ((exact, comes, later) in listOf(Triple(false, "09:30", "09:35"), Triple(true, "10:00", "10:05"))) {
            suspend fun joint(): Notification {
                clean(); ShadowAlarmManager.setCanScheduleExactAlarms(exact); outAndAway(); AheadWatch.run(ctx, now = at("2026-03-17T$comes"))
                return standing(AheadWatch.GO)!!.also { assertTrue(rings(it)); assertEquals(listOf("Check-out by 11:00", "Train at 11:20\nUnlock to see where"), locked(it)) }
            }
            val n = joint(); AheadWatch.run(ctx, now = at("2026-03-17T$later")); assertSame("a look, exact $exact", n, standing(AheadWatch.GO))
            nm.cancelAll(); AheadWatch.answer(ctx, intent(n.deleteIntent), at("2026-03-17T$later")); assertEquals("a swipe ends both, exact $exact", emptyList<String>(), says())
            AheadWatch.run(ctx, now = at("2026-03-17T10:30")); assertEquals("and the second does not come in its own time", emptyList<String>(), says())
            AheadWatch.answer(ctx, tap(joint(), "Checked out"), at("2026-03-17T$later")); val rest = standing(AheadWatch.GO)
            assertEquals("Train at 11:20", locked(rest)!![0]); assertTrue("what is left has no sound, exact $exact", !rings(rest))
        }
    }

    @Test fun aThirdOneDoesNotComeEarlyInPlaceOfTheFirstTwo() = runBlocking {
        val f = folder(); val m = mail(f, 1); for (t in listOf("11:00", "11:20", "11:45")) train(f, m, t)
        AheadWatch.run(ctx, now = at("2026-03-17T10:00")); val n = standing(AheadWatch.GO)!!; assertEquals(listOf("Train at 11:00", "Train at 11:20\nUnlock to see where"), locked(n))
        AheadWatch.run(ctx, now = at("2026-03-17T10:16")); assertSame(n, standing(AheadWatch.GO)); assertEquals("2026-03-17T10:45", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-17T10:45")); assertEquals("Train at 11:45", locked(standing(AheadWatch.GO))!![0]); assertTrue(rings(standing(AheadWatch.GO)))
    }

    @Test fun aVisitIsNotNewsAfterALandingInAnotherZone() = runBlocking {
        val f = folder("Your health", Folder.HEALTH); dao.insertEntries(listOf(FolderEntry(folderId = f, kind = "appointment", words = "Blood test", value = "2026-03-17T09:20", quote = "x", source = FolderEntry.MAIL, sourceId = mail(f, 1), at = ms)))
        AheadWatch.run(ctx, now = at("2026-03-16T18:00")); val n = standing(AheadWatch.EVENING); assertNotNull(n)
        AheadWatch.run(ctx, now = at("2026-03-16T20:30", ZoneId.of("Europe/Lisbon"))); assertSame(n, standing(AheadWatch.EVENING))
    }

    // ---- the return in the chat ----

    @Test fun aQuestionAboutTheReturnFindsTimePlaceAndTelephone() = runBlocking {
        val f = folder(); val m = mail(f, 1)
        booked(f, m, "2026-03-17T11:30", car.copy(from = car.from.copy(phone = "+49 30 5550 7788"), to = Spot("Kestrel Cars Airport", address = "1 Terminal Road, Tindvik", phone = "+49 30 5550 9911", zone = "Europe/Berlin")))
        val w = FolderWhole(dao.one(f)!!, dao.mailsOnce(f), dao.entriesOnce(f), berlin)
        for ((what, text) in mapOf("the card at the tail" to FolderAsk.card(w, 2_000), "the page that the tool reads" to FolderAsk.page(w, 8_000)))
            for (part in listOf("Saturday 21 March 2026 at 17:00", "+49 30 5550 7788", "returned at Kestrel Cars Airport, 1 Terminal Road, Tindvik, +49 30 5550 9911")) assertTrue("$what has $part: $text", part in text)
    }

    @Test fun aQuestionAboutTheCheckOutFindsTimePlaceAndTelephone() = runBlocking {
        val f = folder(); val m = mail(f, 1)
        booked(f, m, "2026-03-17T15:00", Leg(type = Leg.STAY, name = "Casa Azulina", booking = "ST-4410", from = Spot("Casa Azulina", address = "1 Quay Lane, Selvhaven", phone = "+49 30 5550 2214", zone = "Europe/Berlin"), end = "2026-03-21T11:00"), "Hotel")
        val w = FolderWhole(dao.one(f)!!, dao.mailsOnce(f), dao.entriesOnce(f), berlin)
        for (text in listOf(FolderAsk.card(w, 2_000), FolderAsk.page(w, 8_000)))
            for (part in listOf("Saturday 21 March 2026 at 11:00", "1 Quay Lane, Selvhaven", "+49 30 5550 2214", "ST-4410")) assertTrue("$part: $text", part in text)
    }

    // ---- closing ----

    @Test fun doneOnOneOfTwoVisitsLeavesTheOther() = runBlocking {
        val f = folder(); val m = mail(f, 1)
        for (t in listOf("09:00", "17:00")) dao.insertEntries(listOf(FolderEntry(folderId = f, kind = "appointment", words = "Blood test", value = "2026-03-17T$t", quote = "At $t.", source = FolderEntry.MAIL, sourceId = m, at = ms)))
        AheadWatch.run(ctx, now = at("2026-03-17T08:00")); AheadWatch.answer(ctx, tap(standing(AheadWatch.GO)!!, "Done"), at("2026-03-17T08:50"))
        assertEquals("2026-03-17T16:00", "${planned()}"); AheadWatch.run(ctx, now = at("2026-03-17T16:00")); assertEquals("Blood test, 17:00", words(standing(AheadWatch.GO))!![0])
    }

    @Test fun oneOfTwoTimesIsTappedInTheNoticeAndUndoAsksAgain() = runBlocking {
        val f = folder(); val m = mail(f, 1); booked(f, m, "2026-03-17T10:00", car); booked(f, mail(f, 2), "2026-03-17T17:00", car)
        AheadWatch.run(ctx, now = at("2026-03-16T18:00"))
        val n = standing(AheadWatch.EVENING)!!
        assertEquals("the answers come before the packing list", listOf("10:00", "17:00", "Open the list"), n.actions.map { it.title.toString() }); assertTrue(n.actions.all { it.isAuthenticationRequired }); assertTrue(words(n)!![1].endsWith("Which time is right?\nStill to pack: 1 thing"))
        assertTrue("the locked phone shows no question", locked(n)!!.none { "?" in it })
        AheadWatch.answer(ctx, tap(n, "17:00"), at("2026-03-16T18:05"))
        val then = standing(AheadWatch.EVENING)!!
        assertEquals("Tomorrow 17:00: pick up the car", words(then)!![0]); assertEquals("the answered question goes and the list stays", listOf("Open the list"), then.actions.map { it.title.toString() }); assertFalse("no second ring", rings(then))
        val did = standing(AheadWatch.DID)!!; assertEquals("Set to 17:00", did.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        AheadWatch.answer(ctx, tap(did, "Undo"), at("2026-03-16T18:06"))
        assertEquals("Tomorrow 10:00 or 17:00: pick up the car", words(standing(AheadWatch.EVENING))!![0]); assertNull(standing(AheadWatch.DID))
    }

    @Test fun aMissingTimeIsTypedInTheNotice() = runBlocking {
        val f = folder(); booked(f, mail(f, 1), "2026-03-17", Leg(type = Leg.TABLE, name = "Gasthof Lind"), "Table for two")
        AheadWatch.run(ctx, now = at("2026-03-16T18:00"))
        val n = standing(AheadWatch.EVENING)!!; val a = n.actions.single(); assertEquals(AheadAsk.ENTER, a.title); assertEquals(1, a.remoteInputs.size)
        fun typed(s: String) = Intent(intent(a.actionIntent)).also { RemoteInput.addResultsToIntent(a.remoteInputs, it, Bundle().apply { putCharSequence(AheadWatch.TYPED, s) }) }
        AheadWatch.answer(ctx, typed("in the evening"), at("2026-03-16T18:05"))
        assertTrue(words(standing(AheadWatch.EVENING))!![1].endsWith(AheadAsk.AGAIN))
        AheadWatch.answer(ctx, typed("19:30"), at("2026-03-16T18:06"))
        val then = standing(AheadWatch.EVENING)!!; assertEquals("Tomorrow 19:30: Table at Gasthof Lind", words(then)!![0]); assertTrue(then.actions.isNullOrEmpty())
        AheadWatch.run(ctx, now = at("2026-03-17T18:30")); assertEquals("Table at Gasthof Lind, 19:30", words(standing(AheadWatch.GO))!![0])
    }

    @Test fun afterMidnightTheQuestionStandsAndItsAnswerCounts() = runBlocking {
        val f = folder(); booked(f, mail(f, 1), "2026-03-17", Leg(type = Leg.TABLE, name = "Gasthof Lind"), "Table for two"); booked(f, mail(f, 2), "2026-03-18", Leg(type = Leg.TABLE, name = "Copper Pan"), "Lunch")
        AheadWatch.run(ctx, now = at("2026-03-16T18:00")); AheadWatch.run(ctx, now = at("2026-03-17T00:00"))
        val n = standing(AheadWatch.EVENING)!!; assertEquals("Today: Table at Gasthof Lind", words(n)!![0]); assertTrue(words(n)!![1].endsWith(AheadAsk.WHEN))
        val a = n.actions.single(); fun typed(s: String) = Intent(intent(a.actionIntent)).also { RemoteInput.addResultsToIntent(a.remoteInputs, it, Bundle().apply { putCharSequence(AheadWatch.TYPED, s) }) }
        AheadWatch.answer(ctx, typed("late"), at("2026-03-17T00:10"))
        words(standing(AheadWatch.EVENING))!!.let { assertEquals("Today: Table at Gasthof Lind", it[0]); assertTrue(it[1].endsWith(AheadAsk.AGAIN)) }
        AheadWatch.answer(ctx, typed("19:30"), at("2026-03-17T00:12"))
        val then = standing(AheadWatch.EVENING)!!; assertEquals("Today 19:30: Table at Gasthof Lind", words(then)!![0]); assertTrue(then.actions.isNullOrEmpty())
        AheadWatch.run(ctx, now = at("2026-03-17T18:30")); assertEquals("Table at Gasthof Lind, 19:30", words(standing(AheadWatch.GO))!![0])
    }

    @Test fun pickedUpFromTheNoticeThenUndo() = runBlocking {
        val (f, _, _) = trip(); val before = dao.entriesOnce(f)
        AheadWatch.run(ctx, now = at("2026-03-17T10:30"))
        AheadWatch.answer(ctx, tap(standing(AheadWatch.GO)!!, "Picked up"), at("2026-03-17T11:20"))
        assertNull("closed, it goes", standing(AheadWatch.GO)); returnWaits(f, "2026-03-17T11:20"); assertEquals("2026-03-20T18:00", "${planned()}")
        val did = standing(AheadWatch.DID)!!; assertEquals("Picked up at 11:20", words(did)!![0]); assertEquals("Picked up at 11:20", locked(did)!![0])
        AheadWatch.answer(ctx, tap(did, "Undo"), at("2026-03-17T11:21"))
        assertEquals("exactly what was there", before, dao.entriesOnce(f)); assertNull(standing(AheadWatch.DID)); assertEquals("Pick up the car", card(f, "2026-03-17T11:21")!!.title)
        assertNull("the notice stays away", standing(AheadWatch.GO)); assertEquals("2026-03-20T18:00", "${planned()}")
    }

    /** Another mail told the same rental since, so its card rests on a newer entry than the button does. */
    @Test fun aButtonHoldsWhenTheRentalWasToldAnewSince() = runBlocking {
        val (f, _, e) = trip(); AheadWatch.run(ctx, now = at("2026-03-17T10:30")); val old = tap(standing(AheadWatch.GO)!!, "Picked up")
        val new = booked(f, mail(f, 2, ms + 60_000), "2026-03-17", Leg(type = Leg.CAR, booking = "KC-7719", from = Spot("Selvhaven")), at = ms + 60_000)
        dao.updateEntries(dao.entriesOnce(f).filter { it.id == e }.map { it.copy(replacedBy = new) })
        AheadWatch.answer(ctx, old, at("2026-03-17T11:20"))
        returnWaits(f, "2026-03-17T11:20"); assertEquals("Picked up at 11:20", words(standing(AheadWatch.DID))!![0])
    }

    @Test fun aWordFromThePageBeforeTheTimeTakesTheNoticeAwayAndUndoPlansItAgain() = runBlocking {
        val (f, _, _) = trip(); val care = FolderCare(FolderDesk.work(ctx))
        val id = care.close(f, card(f, "2026-03-17T10:00")!!)!!; AheadWatch.run(ctx, now = at("2026-03-17T10:00")); assertEquals("2026-03-20T18:00", "${planned()}")
        assertNull("twice is once", FolderState(dao.mailsOnce(f), dao.entriesOnce(f), berlin).let { s -> care.close(f, MomentCard.all(FolderTrip.of(s, berlin, 1)!!, AgreementTerms.of(s.given, s.mails, berlin)).first()) })
        AheadWatch.run(ctx, now = at("2026-03-17T10:30")); assertNull(standing(AheadWatch.GO))
        care.reopen(f, id); AheadWatch.run(ctx, now = at("2026-03-17T10:10")); assertEquals("2026-03-17T10:30", "${planned()}")
        AheadWatch.run(ctx, now = at("2026-03-17T10:30")); assertNotNull(standing(AheadWatch.GO))
    }

    @Test fun aNewReadingDoesNotUndoTheWordOfThePerson() = runBlocking {
        val (f, m, old) = trip(); val care = FolderCare(FolderDesk.work(ctx)); care.close(f, card(f, "2026-03-17T11:00")!!)!!
        // The mail is read again: its entries go, and the same booking comes with another number.
        dao.dropEntries(listOf(old)); booked(f, m, "2026-03-17T11:30", car.copy(name = "Kestrel Cars Ltd")); returnWaits(f, "2026-03-17T11:00")
        booked(f, mail(f, 2, ms + 5), "2026-03-17T11:30", car, at = ms + 5); returnWaits(f, "2026-03-17T11:00")
        AheadWatch.run(ctx, now = at("2026-03-17T10:30")); assertNull(standing(AheadWatch.GO))
    }

    @Test fun whenNobodyTapsThePickUpIsAQuietRowAndTheReturnIsPlanned() = runBlocking {
        val (f, _, _) = trip(); AheadWatch.run(ctx, now = at("2026-03-17T10:30")); AheadWatch.run(ctx, now = at("2026-03-17T18:10"))
        assertNull(standing(AheadWatch.GO)); assertEquals(listOf("Pick up the car"), earlier(f, "2026-03-17T18:10")); returnWaits(f, "2026-03-17T18:10"); assertEquals("2026-03-20T18:00", "${planned()}")
    }

    @Test fun theOpenPageInTheLastHalfHourSaysItAll() = runBlocking {
        val (f, _, _) = trip(); AheadWatch.run(ctx, now = at("2026-03-17T10:30"))
        AheadWatch.seen(ctx, card(f, "2026-03-17T10:45"), at("2026-03-17T10:45")); assertNotNull("too early", standing(AheadWatch.GO))
        AheadWatch.seen(ctx, card(f, "2026-03-17T11:05"), at("2026-03-17T11:05")); assertNull(standing(AheadWatch.GO))
        AheadWatch.run(ctx, now = at("2026-03-17T11:06")); assertNull(standing(AheadWatch.GO))
    }

    @Test fun aClosingIsInTheBackup() = runBlocking {
        val (f, _, _) = trip(); FolderCare(FolderDesk.work(ctx)).close(f, card(f, "2026-03-17T11:00")!!)!!; val copy = dao.copy()
        val d = BackupDoc(createdAt = 1, conversations = emptyList(), messages = emptyList(), memories = emptyList(), automations = emptyList(), servers = emptyList(), chatModel = "auto", imageModel = "i", sttModel = "t", ttsModel = "s", ttsVoice = "v",
            theme = "system", instructions = "", toolOn = emptyMap(), toolPerm = emptyMap(), folders = copy)
        val back = BackupFiles.open(BackupFiles.pack(d, BackupCodec.headerOf(d, 0, 0, false, true), emptyList(), "a good passphrase"), "a good passphrase").doc.folders!!
        dao.clear(); FolderDesk.replace(ctx, back); returnWaits(f, "2026-03-17T11:00")
    }

    @Test fun aClosingGoesWithItsBookingToAnotherFolder() = runBlocking {
        val (f, m, _) = trip(); FolderCare(FolderDesk.work(ctx)).close(f, card(f, "2026-03-17T11:00")!!)!!
        val other = folder("Selvhaven again"); assertNotNull(FolderDesk.work(ctx).move(from = f, mails = listOf(m), to = other))
        assertTrue(dao.entriesOnce(f).none { it.kind == Closing.KIND }); returnWaits(other, "2026-03-17T11:00")
        val third = folder("Selvhaven in spring"); assertNotNull(FolderDesk.work(ctx).join(third, other)); returnWaits(third, "2026-03-17T11:00")
        val rows = dao.entriesOnce(third); assertEquals("it names the booking by its new number", rows.filter { it.kind == Leg.KIND }.map { it.id }, Closing.of(rows.single { it.kind == Closing.KIND })!!.entries)
    }

    // ---- health ----

    @Test fun anAppointmentSaysLittleOnALockedPhoneAndNothingMoreWithTheHealthLock() = runBlocking {
        val f = folder("Your health", Folder.HEALTH); val m = mail(f, 1)
        dao.insertEntries(listOf(FolderEntry(folderId = f, kind = "appointment", words = "Blood test with Dr. Linde", value = "2026-03-17T09:20", quote = "x", source = FolderEntry.MAIL, sourceId = m, at = ms)))
        AheadWatch.run(ctx, now = at("2026-03-16T18:00")); assertEquals("Tomorrow 09:20: Blood test with Dr. Linde", words(standing(AheadWatch.EVENING))!![0])
        assertEquals(listOf("Tomorrow: appointment", "Unlock to see more"), locked(standing(AheadWatch.EVENING)))
        AheadWatch.run(ctx, now = at("2026-03-17T08:20")); assertEquals("Blood test with Dr. Linde, 09:20", words(standing(AheadWatch.GO))!![0]); assertEquals("Appointment, 09:20", locked(standing(AheadWatch.GO))!![0])
        assertEquals("Done", standing(AheadWatch.GO)!!.actions.first().title.toString())
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true); Prefs.get(ctx).update { it.copy(lockOn = true) }; assertTrue(AppLock.applies(ctx))
        AheadWatch.run(ctx, now = at("2026-03-17T08:25")); val n = standing(AheadWatch.GO)!!
        assertEquals("the lock went on, so the details go", "Appointment, 09:20", words(n)!![0]); assertTrue("Linde" !in "${words(n)}${locked(n)}"); assertTrue(n.actions.isNullOrEmpty())
    }
}
