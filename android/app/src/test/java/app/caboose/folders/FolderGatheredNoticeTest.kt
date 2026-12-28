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
        assertTrue("the gathered notice names both turn rows: $text", text.any { it.startsWith("Stromwerk Beispiel, 189.90 EUR, due today\nYour bills, and 1 more for today\nYour bills") && "• Send the form today · Garden" in it })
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
                val lines = if (locked) setOf("- Your health: 1 thing today") else setOf("- Bring the X-ray today · Heart clinic", "- Knee clinic, 84.00 EUR, due today")
                assertEquals("lock $locked", "Send the form today", g.title); assertEquals("lock $locked", lines + "Garden", g.body.lines().toSet())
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
            "Send the form today" in it && "Book the repair today" in it
        })
        val told = FolderTold.of(dao.one(garden)!!)
        assertTrue("the plain change is marked with its turn: ${told.said.keys}", told.said.keys.any { it.startsWith("turn:") } && told.said.keys.any { it.startsWith("change:") })
    }

    /** Two promised days of one folder are one wait. */
    @Test fun aWaitIsCountedOnceInTheNoticeThatRings() = runBlocking {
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

        assertEquals("the wait does not ring, and stands in the last line", listOf("Send the form today\nGarden\nGarden\n1 more can wait"), shownText())
        val told = FolderTold.of(dao.one(laptop)!!).said.keys
        assertEquals("both days are marked: $told", 2, told.count { it.startsWith("silence:") })

        // Nobody owes anything: there is no turn of the others, so nothing waits for them either.
        nm.cancelAll(); ctx.getSharedPreferences("morning_said", Context.MODE_PRIVATE).edit().clear().commit()
        dao.setTold(garden, ""); dao.setTold(laptop, FolderTold.write(FolderTold(owed = Owed(mail, yes = false))))
        FolderWatch.say(ctx, dao.keptOnce(), setOf(laptop, garden))
        assertEquals(listOf("Send the form today\nGarden\nGarden"), shownText())
    }

    /** One bill has its own words and buttons, a locked phone sees neither, and **Later** on its day means this evening. */
    @Test fun aBillThatEndsTodayComesBackInTheEvening() = runBlocking {
        val now = ZonedDateTime.now(); val today = now.toLocalDate(); val ms = now.toInstant().toEpochMilli()
        val bill = app.caboose.bills.BillNote(app.caboose.bills.Bill(payee = "Water works", amount = "84.20", currency = "EUR", due = "$today"))
        try {
            db.dao().upsert(app.caboose.data.Conversation("bills", "Bills", ms, ms))
            val id = "bill:${db.dao().insert(bill.row("bills", ms, null))}"
            FolderWatch.say(ctx, emptyList(), emptySet())
            val n = nm.activeNotifications.map { it.notification }.single { it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            assertEquals("Water works, 84.20 EUR, due today", shownText().single().lines().first())
            assertEquals(listOf("I paid it", "Later"), n.actions.map { "${it.title}" })
            assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
            val shut = n.publicVersion.extras
            assertEquals("Reminder, Unlock to read it", "${shut.getCharSequence(Notification.EXTRA_TITLE)}, ${shut.getCharSequence(Notification.EXTRA_TEXT)}")
            app.caboose.actions.MorningAlarm.answer(ctx, app.caboose.actions.MorningAlarm.ACTION_LATER)
            assertEquals("${today}T18:00", app.caboose.actions.LaterStore.raw(ctx, id)); assertEquals(emptyList<String>(), shownText())
            assertEquals("the alarm", today.atTime(18, 0), app.caboose.actions.MorningAlarm.next(ctx)?.toLocalDateTime())
            suspend fun at(hour: Int) = app.caboose.actions.MorningNotice.plan(app.caboose.actions.ActionsStore.morningCandidates(ctx, db, today.atTime(hour, 0).atZone(now.zone), emptyList()), today, evening = true).gathered?.title
            assertEquals(listOf(null, "Water works, 84.20 EUR, due today"), listOf(at(17), at(18)))
        } finally { app.caboose.actions.LaterStore.clear(ctx); db.dao().clearMessages(); db.dao().clearConversations() }
    }

    /** One notice as a line: its title, then the text under it. */
    private fun posted(): List<String> = nm.activeNotifications.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }.map { s ->
        s.notification.extras.let { e -> "${e.getCharSequence(Notification.EXTRA_TITLE)}\n${e.getCharSequence(Notification.EXTRA_BIG_TEXT)}".replace("\n", " | ") }
    }

    /**
     * Fifteen things over a week, looked at every hour as with each mail check: each rings on its days and once, nothing is lost, and a wait,
     * an appointment and what is long over call nobody.
     */
    @Test fun aWeekOfTheMorningNotice() = runBlocking {
        val start = LocalDate.now(); var clock = start.atTime(6, 0).atZone(ZoneId.systemDefault()); val zone0 = clock.zone; val ms = clock.toInstant().toEpochMilli()
        fun day(n: Long) = start.plusDays(n)
        suspend fun step(folder: String, words: String, by: Long): Long { val id = turnFolder(folder, words, clock); dao.entriesOnce(id).forEach { dao.updateEntries(listOf(it.copy(due = "${day(by)}"))) }; return id }
        suspend fun bill(folder: Long, who: String, by: Long): Long { val i = FolderBill.Info(who, "49.90", "EUR", "${day(by)}", paper = BillPaper.PAY)
            return dao.insertEntries(listOf(FolderEntry(folderId = folder, kind = "step", label = FolderBill.PAY, words = FolderBill.pay(i), who = "person", due = "${day(by)}", quote = "Pay it.", source = FolderEntry.SAID, sourceId = -by, at = ms, fix = FolderEntry.MINE, fixedAt = ms, plan = FolderBill.write(i)))).single() }
        suspend fun card(b: app.caboose.bills.Bill, medical: Boolean? = null) = db.dao().insert(app.caboose.bills.BillNote(b).copy(medical = medical).row("chat", ms, null))
        fun item(words: String, by: Long, kind: String = app.caboose.letters.LetterItem.DO) = app.caboose.letters.LetterItem(kind, words, value = "${day(by)}", quote = "Do it.")
        FolderDesk.workFor = { FolderWork(FolderDesk.dao(it), { emptyList() }, { FolderModel(8_000) { _, _ -> throw java.io.IOException("away") } }, clock = { clock.toInstant().toEpochMilli() }) }
        try {
            db.dao().upsert(app.caboose.data.Conversation("chat", "Papers", ms, ms))
            step("Garden", "Send the form", 1); step("Kitchen", "Book the repair", 3); val club = step("Club", "Return the key", 2)
            val bills = dao.insert(Folder(name = "Your bills", state = Folder.KEPT, kind = Folder.BILLS, createdAt = ms - 60_000, checkedAt = ms, seenAt = ms + 1)); bill(bills, "Water works", 2); val phone = bill(bills, "Phone works", 5)
            card(app.caboose.bills.Bill(payee = "Tree nursery", amount = "20.00", currency = "EUR", due = "${day(4)}"))
            card(app.caboose.bills.Bill(payee = "Knee clinic", amount = "84.00", currency = "EUR", due = "${day(4)}"), medical = true)
            card(app.caboose.bills.Bill(amount = "12.00", currency = "EUR", due = "${day(6)}")); card(app.caboose.bills.Bill(payee = "Chimney sweep", due = "${day(6)}")); card(app.caboose.bills.Bill(payee = "Book club", amount = "9.00", currency = "EUR"))
            db.dao().insert(app.caboose.letters.LetterNote(app.caboose.letters.Letter("Town hall", items = listOf(item("Bring the photo", 5), item("Come to the office", 5, app.caboose.letters.LetterItem.APPOINTMENT), item("Answer the survey", -9)))).row("chat", ms, null))
            val then = clock.minusDays(9).toInstant().toEpochMilli(); val laptop = dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = then, checkedAt = ms, seenAt = then))
            val mail = dao.insertMail(FolderMail(folderId = laptop, account = "1", box = "all", uid = 3, sender = "help@kestrel.example", senderName = "Kestrel Laptops", subject = "Your repair", at = then, text = "We send the quote.", place = FolderMail.IN, readAt = then, foundAt = then, filesAt = then))
            dao.insertEntries(listOf(FolderEntry(folderId = laptop, kind = "deadline", words = "The quote", value = "${day(-3)}", quote = "We send the quote.", source = FolderEntry.MAIL, sourceId = mail, at = then)))
            ShopBuild.giftSeed(listOf(GiftCalendarInfo(1L, "Family", ticked = true)), listOf(GiftDays.Event("1", "mia", "Mia's birthday", "${day(6)}"))); Prefs.get(ctx).update { it.copy(shopGifts = true, giftCalendars = setOf(1L)) }; stopEndOfYear()

            val said = ArrayList<String>()
            for (n in 0L..6L) for (hour in 6..23) {
                clock = day(n).atTime(hour, 0).atZone(zone0); nm.cancelAll()
                FolderWatch.say(ctx, dao.keptOnce(), emptySet(), clock)
                posted().forEach { said += "$n $hour $it" }
                // The key is put off on its last day, and the bill of the telephone is paid on its day.
                if (n == 2L && hour == 10) FolderCare(FolderDesk.work(ctx)).later(club, listOf("turn:${dao.entriesOnce(club).single().id}:${day(2)}"))
                if (n == 5L && hour == 10) FolderCare(FolderDesk.work(ctx)).done(bills, phone)
            }
            val gift = app.caboose.shop.GiftDesk.rows(ctx).single().label
            assertEquals(listOf("0 9 Send the form by tomorrow", "1 9 Send the form today", "2 9 Return the key today", "2 18 Return the key today", "3 9 Water works, 49.90 EUR, was due yesterday",
                "4 9 Tree nursery, 20.00 EUR, due today", "5 9 Tree nursery, 20.00 EUR, was due yesterday", "6 9 $gift"), said.map { it.substringBefore(" | ") })
            fun days(words: String) = said.filter { words in it }.map { it.substringBefore(' ').toInt() }
            assertEquals("a bill", listOf(2), days("Water works, 49.90 EUR, due today")); assertEquals("a step", listOf(3), days("Book the repair today")); assertEquals("a bill of a treatment", listOf(4), days("A bill is due today"))
            assertEquals("a letter", listOf(5), days("Bring the photo today")); assertEquals("no payee", listOf(6), days("A bill, 12.00 EUR, due today")); assertEquals("no sum", listOf(6), days("Chimney sweep, due today"))
            assertEquals("a gift", listOf(3, 4, 5, 6), days(gift)); assertEquals("paid on its day", listOf(4, 5), days("Phone works"))
            for (never in listOf("Knee clinic", "Come to the office", "Book club", "Laptop", "Kestrel")) assertEquals(never, emptyList<Int>(), days(never))
        } finally { FolderDesk.workFor = null; app.caboose.actions.LaterStore.clear(ctx); db.dao().clearMessages(); db.dao().clearConversations() }
    }

    /** Starting the phone anew takes every notice away. The one of the morning comes back as it was, and not as one for each folder. */
    @Test fun aRestartBringsTheMorningBack() = runBlocking {
        val now = LocalDate.now().atTime(9, 0).atZone(ZoneId.systemDefault())
        try {
            for (words in listOf("Send the form", "Return the key")) dao.entriesOnce(turnFolder(words, words, now)).forEach { dao.updateEntries(listOf(it.copy(due = "${LocalDate.now()}"))) }
            db.dao().upsert(app.caboose.data.Conversation("chat", "Papers", 1, 1))
            db.dao().insert(app.caboose.bills.BillNote(app.caboose.bills.Bill(payee = "Tree nursery", amount = "20.00", currency = "EUR", due = "${LocalDate.now()}")).row("chat", 1, null))
            // The phone was off at nine, and says it once it is on.
            FolderWatch.restore(ctx, now.plusHours(2)); val was = posted(); assertEquals("$was", 1, was.size); assertTrue("$was", "Tree nursery, 20.00 EUR, due today" in was.single())
            nm.cancelAll(); FolderWatch.restore(ctx, now.plusHours(3)); assertEquals(was, posted())
            // What was wiped away does not come back.
            app.caboose.actions.MorningAlarm.answer(ctx, app.caboose.actions.MorningAlarm.ACTION_GONE); nm.cancelAll(); FolderWatch.restore(ctx, now.plusHours(4)); assertEquals(emptyList<String>(), posted())
        } finally { db.dao().clearMessages(); db.dao().clearConversations() }
    }

    /** What the version before said today is not said again, and all that is new comes as one notice. */
    @Test fun anUpdateBringsOneNoticeAtMost() = runBlocking {
        val now = ZonedDateTime.now(); val today = now.toLocalDate(); val before = turnFolder("Garden", "Send the form", now)
        val keys = FolderRemind(FolderState(dao.mailsOnce(before), dao.entriesOnce(before), now.zone), FolderTold(), now.toInstant().toEpochMilli(), now).all.map { it.key }
        dao.setTold(before, FolderTold.write(FolderTold(day = "$today", said = keys.associateWith { "$today" })))
        FolderWatch.say(ctx, dao.keptOnce(), setOf(before)); assertEquals("said before the update", emptyList<String>(), shownText())
        val more = (1..5).map { turnFolder("Matter $it", "Send form $it", now) }
        FolderWatch.say(ctx, dao.keptOnce(), more.toSet() + before); assertEquals("${shownText()}", 1, shownText().size)
        nm.cancelAll(); FolderWatch.say(ctx, dao.keptOnce(), more.toSet() + before); assertEquals(emptyList<String>(), shownText())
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
        assertTrue("the gathered notice names both turns: $text", text.any { "Send the form" in it && "Book the repair" in it })
        assertEquals("the appointment still comes in the folder's own notice: $text", 1, text.count { "Dentist appointment" in it })
    }

    @Test fun aLoneGiftSpeaksThreeDaysBefore() = runBlocking {
        val today = LocalDate.now()
        ShopBuild.giftSeed(listOf(GiftCalendarInfo(1L, "Family", ticked = true)), listOf(GiftDays.Event("1", "mia", "Mia's birthday", today.plusDays(3).toString())))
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
            ShopBuild.giftSeed(listOf(GiftCalendarInfo(1L, "Family", ticked = true)), listOf(GiftDays.Event("1", "mia", "Mia's birthday", today.plusDays(3).toString())))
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
        val due = today.plusDays(2)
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
