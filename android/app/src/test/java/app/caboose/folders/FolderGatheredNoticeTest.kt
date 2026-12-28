package app.caboose.folders

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.actions.MorningSaid
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.shop.GiftCalendarInfo
import app.caboose.shop.GiftDays
import app.caboose.shop.ShopBuild
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopGift
import app.caboose.work.Notif
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import java.util.TimeZone

/** The gathered notice does not swallow a folder's other notice, and nothing is marked said before it is shown. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FolderGatheredNoticeTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDb.get(ctx)
    private val dao = FolderDesk.dao(ctx)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private var zone = TimeZone.getDefault()
    private var locale = Locale.getDefault()

    /** Tells the app that notices may be posted for a few checks, then not, so a post fails after its guards passed. */
    private class FlakyPostContext(base: Context, private val allowed: Int) : ContextWrapper(base) {
        private var checked = 0
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
            if (permission == Manifest.permission.POST_NOTIFICATIONS) {
                if (checked++ < allowed) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
            } else super.checkPermission(permission, pid, uid)
        override fun checkSelfPermission(permission: String): Int =
            if (permission == Manifest.permission.POST_NOTIFICATIONS) checkPermission(permission, android.os.Process.myPid(), android.os.Process.myUid())
            else super.checkSelfPermission(permission)
    }

    @Before fun up() {
        // Midday in a zone that covers any hour of the UTC day, so the quiet hours never decide the test.
        val offset = 12 - ZonedDateTime.now(ZoneOffset.UTC).hour
        zone = TimeZone.getDefault()
        locale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.ofOffset("UTC", ZoneOffset.ofHours(offset))))
        Locale.setDefault(Locale.ENGLISH)
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        nm.cancelAll()
        Notif.channels(ctx)
        ctx.getSharedPreferences("morning_said", Context.MODE_PRIVATE).edit().clear().commit()
        ShopBuild.giftSeed(emptyList(), emptyList())
        Prefs.get(ctx).update { it.copy(shopGifts = false, giftCalendars = emptySet()) }
        runBlocking { ShopDesk.dao(ctx).clearGifts(); dao.clear() }
    }

    @After fun down() {
        nm.cancelAll()
        ShopBuild.giftSeed(emptyList(), emptyList())
        Prefs.get(ctx).update { it.copy(shopGifts = false, giftCalendars = emptySet()) }
        TimeZone.setDefault(zone)
        Locale.setDefault(locale)
        runBlocking { ShopDesk.dao(ctx).clearGifts(); dao.clear() }
    }

    private fun shownText(): List<String> = nm.activeNotifications.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }.map { s ->
        val e = s.notification.extras
        listOf(
            e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            e.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty(),
            e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty(),
        ).joinToString("\n")
    }

    private suspend fun stopEndOfYear() {
        val folder = dao.insert(Folder(name = "Gifts", state = Folder.CLOSED, createdAt = 1))
        ShopDesk.dao(ctx).insertGift(ShopGift(folderId = folder, occasion = ShopGift.CHRISTMAS, title = GiftDays.END_TITLE, day = "", eventKey = GiftDays.END_KEY,
            person = "", idea = "", price = "", link = "", state = ShopGift.STOP, createdAt = System.currentTimeMillis()))
    }

    private suspend fun turnFolder(name: String, words: String, now: ZonedDateTime): Long {
        val ms = now.toInstant().toEpochMilli()
        val id = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = ms - 60_000, checkedAt = ms, seenAt = ms - 60_000))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", words = words, who = "person", due = now.toLocalDate().toString(),
            quote = "Please do it.", source = FolderEntry.SAID, sourceId = -1L, at = ms, fix = FolderEntry.MINE, fixedAt = ms)))
        return id
    }

    @Test fun aFoldersOtherNoticeIsShownOnceAndOnlyMarkedWhenShown() = runBlocking {
        val now = ZonedDateTime.now()
        val today = now.toLocalDate()
        val ms = now.toInstant().toEpochMilli()
        val seed = "invented@stromwerk.example"
        val bills = dao.insert(Folder(name = "Your bills", state = Folder.KEPT, createdAt = ms - 60_000, checkedAt = ms, seenAt = ms - 60_000))
        val mail = dao.insertMail(FolderMail(folderId = bills, account = "1", box = "all", uid = 1, sender = seed, senderName = "Stromwerk Beispiel",
            subject = "Zahlungserinnerung", at = ms - 5_000, text = "A reminder with a fee.", place = FolderMail.IN, paper = FolderMail.CAMERA,
            readAt = ms - 5_000, foundAt = ms - 5_000, filesAt = ms - 5_000))
        val info = FolderBill.Info("Stromwerk Beispiel", "189.90", "EUR", today.toString(), kind = BillJoin.REMINDER,
            lines = listOf(BillJoin.Line("claim", "187.40 EUR"), BillJoin.Line("fee", "2.50 EUR")), paper = BillPaper.PAY)
        dao.insertEntries(listOf(FolderEntry(folderId = bills, kind = "step", label = FolderBill.PAY, words = FolderBill.pay(info), who = "person",
            due = today.toString(), quote = "Zahlungserinnerung", source = FolderEntry.MAIL, sourceId = mail, at = ms - 5_000, plan = FolderBill.write(info))))
        val garden = turnFolder("Garden", "Send the form", now)

        FolderWatch.say(ctx, dao.keptOnce(), setOf(bills, garden))

        val text = shownText()
        assertEquals("the fee reminder reaches the person once: $text", 1, text.count { "A reminder came with a fee of 2.50 EUR" in it })
        assertTrue("the gathered notice names both turn rows: $text", text.any { "2 things for you" in it && "A bill is due today" in it && "Send the form, last day today" in it })
        val told = FolderTold.of(dao.one(bills)!!)
        assertEquals("the fee reminder is marked said after it was shown", 1, told.said.keys.count { it.startsWith("change:") })
        assertTrue("the folder's turn was said in the gathered notice", told.said.keys.any { it.startsWith("turn:") })
    }

    /** With the lock on a notice names no medicine, doctor or paper, alone or with others: it stays when the lock shuts. */
    @Test fun aNoticeOfYourHealthNamesNothingWhileTheLockIsOn() = runBlocking {
        val now = ZonedDateTime.now(); val keys = shadowOf(ctx.getSystemService(android.app.KeyguardManager::class.java)); val had = Prefs.get(ctx).value.lockOn
        try {
            for (locked in listOf(false, true)) for (more in listOf(false, true)) {
                keys.setIsDeviceSecure(locked); Prefs.get(ctx).update { it.copy(lockOn = locked) }
                ctx.getSharedPreferences("morning_said", Context.MODE_PRIVATE).edit().clear().commit(); nm.cancelAll(); dao.clear()
                val health = turnFolder("Your health", "Call the heart clinic", now); dao.setKind(health, Folder.HEALTH)
                val all = setOf(health) + if (more) setOf(turnFolder("Garden", "Send the form", now)) else emptySet()
                FolderWatch.say(ctx, dao.keptOnce(), all)
                val text = shownText().joinToString("\n")
                assertEquals("lock $locked, more $more: $text", !locked, "heart clinic" in text)
                if (locked) assertTrue("more $more: $text", (if (more) "Your health: 1 thing today" else "1 thing today. Unlock to see more.") in text && "Your health" in text)
                val buttons = nm.activeNotifications.flatMap { it.notification.actions.orEmpty().map { a -> "${a.title}" } }
                if (locked) assertTrue("$buttons", "Done" !in buttons || more)
            }
        } finally { keys.setIsDeviceSecure(false); Prefs.get(ctx).update { it.copy(lockOn = had) } }
    }

    /** The card of a letter in Your health, and that of a bill in a chat about it, say no more than the folder does. */
    @Test fun aPaperOfYourHealthNamesNothingWhileTheLockIsOn() = runBlocking {
        val now = ZonedDateTime.now(); val today = now.toLocalDate(); val ms = now.toInstant().toEpochMilli()
        val keys = shadowOf(ctx.getSystemService(android.app.KeyguardManager::class.java)); val had = Prefs.get(ctx).value.lockOn
        try {
            val health = dao.insert(Folder(name = "Your health", state = Folder.KEPT, kind = Folder.HEALTH, createdAt = ms, checkedAt = ms, seenAt = ms))
            turnFolder("Garden", "Send the form", now)
            db.dao().upsert(app.caboose.data.Conversation("knee", "A question", ms, ms))
            FolderChats.mark(ctx, "knee", "$health")
            val item = app.caboose.letters.LetterItem(app.caboose.letters.LetterItem.DO, "Bring the X-ray", value = "$today", quote = "Bring it.")
            db.dao().insert(app.caboose.letters.LetterNote(app.caboose.letters.Letter("Heart clinic", items = listOf(item)), folder = health, kept = true).row("gone", ms, null))
            db.dao().insert(app.caboose.bills.BillNote(app.caboose.bills.Bill(payee = "Knee clinic", amount = "84.00", currency = "EUR", due = "$today")).row("knee", ms, null))
            for (locked in listOf(false, true)) {
                keys.setIsDeviceSecure(locked); Prefs.get(ctx).update { it.copy(lockOn = locked) }
                val g = app.caboose.actions.MorningNotice.plan(app.caboose.actions.ActionsStore.morningCandidates(ctx, db, now, emptyList()), today).gathered!!
                val lines = if (locked) setOf("- Your health: 1 thing today") else setOf("- Bring the X-ray · Heart clinic", "- Pay Knee clinic")
                assertEquals("lock $locked", lines + "- Send the form, last day today · Garden", g.body.lines().toSet())
            }
        } finally { keys.setIsDeviceSecure(false); Prefs.get(ctx).update { it.copy(lockOn = had) }; FolderChats.forget(ctx, "knee"); db.dao().clearMessages(); db.dao().clearConversations() }
    }

    @Test fun aPlainNewStepBesideASecondTurnRowIsShownOnce() = runBlocking {
        val now = ZonedDateTime.now()
        val today = now.toLocalDate()
        val ms = now.toInstant().toEpochMilli()
        val garden = dao.insert(Folder(name = "Garden", state = Folder.KEPT, createdAt = ms - 60_000, checkedAt = ms, seenAt = ms - 60_000))
        val mail = dao.insertMail(FolderMail(folderId = garden, account = "1", box = "all", uid = 2, sender = "invented@verein.example", senderName = "The club",
            subject = "The form", at = ms - 5_000, text = "Please send the form.", place = FolderMail.IN, readAt = ms - 5_000, foundAt = ms - 5_000, filesAt = ms - 5_000))
        dao.insertEntries(listOf(FolderEntry(folderId = garden, kind = "step", words = "Send the form", who = "person", due = today.toString(),
            quote = "Please send the form.", source = FolderEntry.MAIL, sourceId = mail, at = ms - 5_000)))
        val kitchen = turnFolder("Kitchen", "Book the repair", now)

        FolderWatch.say(ctx, dao.keptOnce(), setOf(garden, kitchen))

        val text = shownText()
        assertEquals("one gathered notice, no second notice for the same step: $text", 1, text.size)
        assertTrue("the gathered notice names both steps: $text", text.any {
            "2 things for you" in it && "Send the form, last day today" in it && "Book the repair, last day today" in it
        })
        val told = FolderTold.of(dao.one(garden)!!)
        assertTrue("the plain change is marked with its turn: ${told.said.keys}", told.said.keys.any { it.startsWith("turn:") } && told.said.keys.any { it.startsWith("change:") })
    }

    /** A folder that waited for two promised days said "No news since 21 December" twice, and nobody knew from whom. */
    @Test fun aWaitSaysWhoIsAskedAndOnlyOnce() = runBlocking {
        val now = ZonedDateTime.now()
        val today = now.toLocalDate()
        val then = now.minusDays(9).toInstant().toEpochMilli()
        val laptop = dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = then, checkedAt = now.toInstant().toEpochMilli(), seenAt = then))
        val mail = dao.insertMail(FolderMail(folderId = laptop, account = "1", box = "all", uid = 3, sender = "help@kestrel.example", senderName = "Kestrel Laptops",
            subject = "Your repair", at = then, text = "We send the quote.", place = FolderMail.IN, readAt = then, foundAt = then, filesAt = then))
        dao.insertEntries(listOf(5L, 3L).map { ago -> FolderEntry(folderId = laptop, kind = "deadline", words = "Quote $ago", value = today.minusDays(ago).toString(),
            quote = "We send the quote.", source = FolderEntry.MAIL, sourceId = mail, at = then) })
        val garden = turnFolder("Garden", "Send the form", now)

        FolderWatch.say(ctx, dao.keptOnce(), setOf(laptop, garden))

        val since = now.minusDays(9).format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH))
        assertEquals(listOf("2 things for you\nSend the form, last day today · Garden\n" +
            "• Send the form, last day today · Garden\n• Ask Kestrel Laptops for news (nothing since $since)"), shownText())
        val told = FolderTold.of(dao.one(laptop)!!).said.keys
        assertEquals("both days are marked: $told", 2, told.count { it.startsWith("silence:") })
    }

    @Test fun aFailedPostMarksNothingInTheWholePass() = runBlocking {
        val now = ZonedDateTime.now()
        val garden = turnFolder("Garden", "Send the form", now)
        val kitchen = turnFolder("Kitchen", "Book the repair", now)

        // The first two permission checks pass the guards; the gathered notice and the folder notices then fail to post.
        FolderWatch.say(FlakyPostContext(ctx, allowed = 2), dao.keptOnce(), setOf(garden, kitchen))

        assertTrue("no notice was posted: ${shownText()}", shownText().isEmpty())
        for (id in listOf(garden, kitchen)) {
            val told = FolderTold.of(dao.one(id)!!)
            assertTrue("a notice from a failed post is marked said: ${told.said.keys}", told.said.isEmpty())
            assertEquals("a failed post sets no notice day", "", told.day)
        }
    }

    @Test fun aFoldersAppointmentIsNotSwallowedWhenTheGatheredTurnHidesAnEarlierChange() = runBlocking {
        val now = ZonedDateTime.now()
        val today = now.toLocalDate()
        val ms = now.toInstant().toEpochMilli()
        val yesterday = today.minusDays(1).toString()
        val seen = ms - 86_400_000
        val clinic = dao.insert(Folder(name = "Clinic", state = Folder.KEPT, createdAt = ms - 60_000, checkedAt = ms, seenAt = seen))
        val mail = dao.insertMail(FolderMail(folderId = clinic, account = "1", box = "all", uid = 3, sender = "invented@clinic.example", senderName = "Clinic",
            subject = "The form", at = ms - 5_000, text = "Please send the form today.", place = FolderMail.IN, readAt = ms - 2_000, foundAt = ms - 2_000, filesAt = ms - 2_000))
        dao.insertEntries(listOf(FolderEntry(folderId = clinic, kind = "step", words = "Send the form", who = "person", due = today.toString(),
            quote = "Please send the form today.", source = FolderEntry.MAIL, sourceId = mail, at = ms - 5_000)))
        dao.insertEntries(listOf(FolderEntry(folderId = clinic, kind = "appointment", words = "Dentist appointment", value = now.plusMinutes(30).toLocalDateTime().toString().take(16),
            quote = "Dentist appointment today.", source = FolderEntry.MAIL, sourceId = mail, at = ms - 5_000)))
        val state = FolderState(dao.mailsOnce(clinic), dao.entriesOnce(clinic), now.zone)
        val changes = FolderRemind(state, FolderTold(), seen, now).all.filter { it.kind == Nudge.Kind.Change }.map { it.key }
        assertTrue("the fixture has an earlier change: $changes", changes.isNotEmpty())
        dao.setTold(clinic, FolderTold.write(FolderTold(said = changes.associateWith { yesterday })))
        val kitchen = turnFolder("Kitchen", "Book the repair", now)

        FolderWatch.say(ctx, dao.keptOnce(), setOf(clinic, kitchen))
        AheadWatch.run(ctx, now = now)

        val text = shownText()
        assertTrue("the gathered notice names both turns: $text", text.any { "2 things for you" in it && "Send the form" in it && "Book the repair" in it })
        assertEquals("the appointment still comes in the folder's own notice: $text", 1, text.count { "Dentist appointment" in it })
    }

    @Test fun aLoneGiftSpeaksOnItsOwnMorning() = runBlocking {
        val today = LocalDate.now()
        ShopBuild.giftSeed(listOf(GiftCalendarInfo(1L, "Family", ticked = true)), listOf(GiftDays.Event("1", "mia", "Mia's birthday", today.plusDays(10).toString())))
        Prefs.get(ctx).update { it.copy(shopGifts = true, giftCalendars = setOf(1L)) }
        stopEndOfYear()
        try {
            FolderWatch.pass(ctx, last = true)
            val text = shownText()
            assertEquals("one notice for the gift: $text", 1, text.size)
            assertTrue("the gift alone is named: $text", text.any { "Mia's birthday" in it })

            FolderWatch.pass(ctx, last = true)
            assertEquals("the gift is said once a day: ${shownText()}", 1, shownText().size)
        } finally {
            ShopBuild.giftSeed(emptyList(), emptyList())
            Prefs.get(ctx).update { it.copy(shopGifts = false, giftCalendars = emptySet()) }
        }
    }

    @Test fun aLoneGiftDoesNotSpeakBeforeNine() = runBlocking {
        val saved = TimeZone.getDefault()
        try {
            val utc = ZonedDateTime.now(ZoneOffset.UTC)
            TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.ofOffset("UTC", ZoneOffset.ofHours(8 - utc.hour))))
            val now = ZonedDateTime.now()
            val today = now.toLocalDate()
            turnFolder("Kitchen", "Book the repair", now)
            ShopBuild.giftSeed(listOf(GiftCalendarInfo(1L, "Family", ticked = true)), listOf(GiftDays.Event("1", "mia", "Mia's birthday", today.plusDays(10).toString())))
            Prefs.get(ctx).update { it.copy(shopGifts = true, giftCalendars = setOf(1L)) }
            stopEndOfYear()

            FolderWatch.pass(ctx, last = true)

            assertEquals("the gift waits for 09:00: ${shownText()}", 0, shownText().size)
        } finally {
            TimeZone.setDefault(saved)
            ShopBuild.giftSeed(emptyList(), emptyList())
            Prefs.get(ctx).update { it.copy(shopGifts = false, giftCalendars = emptySet()) }
        }
    }

    @Test fun aLoneGiftRingsOnItsMorningButNotOnTheNextDay() = runBlocking {
        val today = LocalDate.now()
        val due = today.plusDays(10)
        ShopBuild.giftSeed(listOf(GiftCalendarInfo(1L, "Family", ticked = true)), listOf(GiftDays.Event("1", "mia", "Mia's birthday", due.toString())))
        Prefs.get(ctx).update { it.copy(shopGifts = true, giftCalendars = setOf(1L)) }
        stopEndOfYear()
        try {
            FolderWatch.pass(ctx, last = true)
            val text = shownText()
            assertEquals("one notice on the first morning: $text", 1, text.size)
            assertTrue("the gift alone is named: $text", text.any { "Mia's birthday" in it })

            nm.cancelAll()
            val yesterday = today.minusDays(1).toString()
            val said = MorningSaid(yesterday, mapOf("shop:gift:1:mia:$due" to yesterday))
            ctx.getSharedPreferences("morning_said", Context.MODE_PRIVATE).edit().putString("said", Json.encodeToString(said)).commit()
            FolderWatch.pass(ctx, last = true)
            assertEquals("the gift does not ring again on the next day: ${shownText()}", 0, shownText().size)
        } finally {
            ShopBuild.giftSeed(emptyList(), emptyList())
            Prefs.get(ctx).update { it.copy(shopGifts = false, giftCalendars = emptySet()) }
        }
    }
}
