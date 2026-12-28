package app.caboose.ui

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.CalendarContract
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.MemoryOffer
import app.caboose.agent.ToolStep
import app.caboose.calendar.AskedTime
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.UndoChain
import app.caboose.calendar.Written
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.cards.FactRow
import app.caboose.cards.FactValue
import app.caboose.data.AppDb
import app.caboose.data.Backup
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.folders.Folder
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.Leg
import app.caboose.folders.Spot
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.weather.WeatherBuild
import app.caboose.weather.WeatherTool
import app.caboose.weather.WeatherWords
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The cards under an answer: what their taps do, and pictures of each with `-e shots 1`. Invented data. */
class AnswerCardsUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now().plusDays(4)
    private val now = System.currentTimeMillis()
    private var theme by mutableStateOf("light")
    private lateinit var vmChat: ChatVm
    private fun ms(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    @After fun tidy() = runBlocking {
        fontScale(1f)
        val db = AppDb.get(app)
        db.dao().let { d -> d.clearMessages(); d.clearConversations() }
        db.reminders().allOnce().forEach { Reminders.done(ctx, it.id) }
        db.folders().allOnce().filter { it.name in setOf(TRIP, HEALTH) }.forEach { db.folders().setState(it.id, Folder.REMOVED) }
        Links.wanted.value = null
    }

    private fun fontScale(value: Float) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $value")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - value) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "font_scale $value" }; SystemClock.sleep(40) }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
        // A new theme can come to the screen a frame after the page is idle.
        var b = inst.uiAutomation.takeScreenshot(); val end = SystemClock.uptimeMillis() + 5_000
        while ((android.graphics.Color.luminance(b.getPixel(b.width / 2, b.height / 9)) < 0.3f) != (theme == "dark") && SystemClock.uptimeMillis() < end) { SystemClock.sleep(40); b = inst.uiAutomation.takeScreenshot() }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun answer(asked: String, said: String, vararg steps: ToolStep, /** What a tool did, between the two. */ act: Message? = null) = runBlocking {
        val d = AppDb.get(app).dao(); d.clearMessages(); d.clearConversations()
        d.upsert(Conversation(CHAT, "Tuesday", now - 60_000, now))
        d.insert(Message(conversationId = CHAT, role = "user", content = asked, createdAt = now - 50_000))
        act?.let { d.insert(it) }
        d.insert(Message(conversationId = CHAT, role = "assistant", content = said, createdAt = now - 40_000, toolJson = SavedSteps.encode(steps.toList())))
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), onboarded = true, theme = "light", connectedLine = false) }
    }
    private fun step(tool: String, c: FactCard) = ToolStep("s1", tool, "{}", "done", "", 420, card = c)

    private var drawn = false
    private fun open(said: String) {
        if (!drawn) {
            lateinit var vmApp: AppVm
            page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
            page.setContent { CabooseTheme(theme) { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
            drawn = true
        }
        page.runOnIdle { vmChat.open(CHAT) }
        page.waitUntil(10_000) { page.onAllNodesWithText(said).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun waits(text: String) = page.waitUntil(10_000) { page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun reminder(text: String = CAKE, h: Int = 18): FactCard = runBlocking {
        val at = ms(LocalDate.now().plusDays(1), h)
        FactCard(FactCard.REMINDER, at = now, title = text, ref = "${Reminders.add(ctx, PlainReminder(text = text, at = at))}", due = at, state = FactCard.SET)
    }

    private fun trip(moved: Boolean = false, off: Boolean = false): FactCard = runBlocking {
        val dao = AppDb.get(app).folders()
        val id = dao.insert(Folder(name = TRIP, kind = Folder.TRIP, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        fun ferry(h: Int, mail: Long) = FolderEntry(folderId = id, kind = Leg.KIND, words = "Ferry", value = "${day}T%02d:15".format(h), quote = "Ferry on $day at %02d:15".format(h), source = FolderEntry.MAIL, sourceId = mail, at = now,
            plan = Leg(type = "boat", number = "TF 12", booking = "KQ7R2M", from = Spot("Kornmark harbour", address = "Pier 4, Harbour Road, Kornmark", zone = zone.id), to = Spot("Tarn Island"), end = "${day}T%02d:40".format(h + 1), cancelled = off).text)
        fun mail(uid: Long, h: Int) = FolderMail(folderId = id, account = "1", box = "INBOX", uid = uid, sender = "service@ferry.example", senderName = "Tarn Ferries", subject = "Your ferry", at = ms(LocalDate.now(), 0, 5),
            text = "Ferry on $day at %02d:15".format(h), place = FolderMail.IN)
        val first = dao.insertMail(mail(1, 8)); dao.insertEntries(listOf(ferry(8, first)))
        val e = dao.entriesOnce(id).single()
        if (moved) { val second = dao.insertMail(mail(2, 10)); dao.insertEntries(listOf(ferry(10, second))); val n = dao.entriesOnce(id).first { it.id != e.id }; dao.updateEntries(listOf(e.copy(replacedBy = n.id))) }
        FactCard(FactCard.BOOKING, at = now, title = "Ferry TF 12 to Tarn Island", first = "$day", last = "$day", ref = "${e.id}",
            rows = listOf(FactRow("Ferry TF 12 to Tarn Island", "Kornmark harbour", "${day}T08:15", "${day}T09:40", kind = "entry", ref = "${e.id}", folder = "$id")))
    }

    /** An event of a calendar that is only on this emulator, so a row leads somewhere. */
    private fun event(title: String, h: Int, m: Int): String {
        listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR).forEach { inst.uiAutomation.grantRuntimePermission(ctx.packageName, it) }
        val r = ctx.contentResolver; val name = "cards-test"
        val sync = { u: android.net.Uri -> u.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true").appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, name).appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build() }
        val cal = r.query(CalendarContract.Calendars.CONTENT_URI, arrayOf("_id"), "${CalendarContract.Calendars.ACCOUNT_NAME} = ?", arrayOf(name), null)!!.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
            ?: ContentUris.parseId(r.insert(sync(CalendarContract.Calendars.CONTENT_URI), ContentValues().apply {
                put(CalendarContract.Calendars.ACCOUNT_NAME, name); put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL); put(CalendarContract.Calendars.NAME, name)
                put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, name); put(CalendarContract.Calendars.OWNER_ACCOUNT, name); put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER); put(CalendarContract.Calendars.VISIBLE, 1)
            })!!)
        return "${ContentUris.parseId(r.insert(CalendarContract.Events.CONTENT_URI, ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, cal); put(CalendarContract.Events.TITLE, title); put(CalendarContract.Events.DTSTART, ms(day, h, m)); put(CalendarContract.Events.DTEND, ms(day, h + 1, m)); put(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
        })!!)}"
    }

    private fun dayCard(): FactCard = runBlocking {
        val health = AppDb.get(app).folders().insert(Folder(name = HEALTH, kind = Folder.HEALTH, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        FactCard(FactCard.DAY, at = now, first = "$day", last = "$day", whole = true, rows = listOf(
            FactRow("Dentist, Dr Marlow", "4 Harbour Road", "${day}T09:00", "${day}T10:30", ref = event("Dentist, Dr Marlow", 9, 0)),
            FactRow("Call with Nadia", "", "${day}T13:00", "${day}T13:30", ref = event("Call with Nadia", 13, 0)),
            FactRow("An appointment", "", "${day}T15:00", kind = "private", folder = "$health", ref = "1", health = true),
            FactRow("Choir", "Linden Hall", "${day}T17:00", "${day}T19:00")))
    }
    private fun forty() = FactCard(FactCard.DAY, at = now, first = "$day", last = "${day.plusDays(6)}", whole = true, rows = List(40) { i ->
        val d = day.plusDays(i / 6L); FactRow(if (i == 1) "Kindergartenelternbeiratssitzung with the Hollingsworth-Featherstonehaugh family about the summer party" else "Entry ${i + 1}", if (i % 3 == 0) "Linden Hall, 12 Mill Lane, Kornmark" else "", "${d}T%02d:00".format(8 + i % 6 * 2), "${d}T%02d:45".format(8 + i % 6 * 2)) })
    private fun nadia() = FactCard(FactCard.CONTACTS, at = now, rows = listOf(FactRow("Nadia Brandt", kind = "contact", values = listOf(
        FactValue("phone", "+41 79 555 01 20", "mobile"), FactValue("mail", "nadia.brandt-hollingsworth@longcompanyname.example", "work"), FactValue("address", "7 Lake Street, 8000 Zurich", "home")))))
    private fun marlows() = FactCard(FactCard.CONTACTS, at = now, rows = listOf("Ada Marlow", "Ben Marlow", "Dr Ivo Marlow").mapIndexed { i, n ->
        FactRow(n, kind = "contact", values = listOf(FactValue("phone", "+41 79 555 02 0$i", "mobile")) + if (i == 2) listOf(FactValue("address", "4 Harbour Road, Kornmark", "work")) else emptyList()) })
    private fun place() = FactCard(FactCard.PLACE, at = now, title = "Tarn Lighthouse", sub = "North Path 1, Tarn Island")

    // ---- what the taps do ----

    @Test fun aReminderIsTakenOutAndSetAgain() {
        val c = reminder(); answer("Remind me tomorrow at 6 to take the cake out", "Done.", step(Reminders.LABEL, c)); open("Done.")
        waits("Undo")
        page.onNodeWithTag("card-reminder").performScrollTo().assertIsDisplayed()
        page.onNodeWithText("Undo").performScrollTo().performClick(); waits("Set it again")
        assertTrue(runBlocking { AppDb.get(app).reminders().allOnce() }.isEmpty())
        page.onNodeWithText("Set it again").performScrollTo().performClick(); waits("Change the time")
        assertEquals(listOf(CAKE to c.due), runBlocking { AppDb.get(app).reminders().allOnce() }.map { it.text to it.at })
    }

    /** The card is saved a moment after the reminder is set. A tap in between must not set another one. */
    @Test fun aSecondTapBeforeTheCardIsSavedSetsNoSecondReminder() {
        val c = FactCard(FactCard.REMINDER, at = now, title = CAKE, ref = "0", due = ms(LocalDate.now().plusDays(1), 18), state = FactCard.OUT)
        val saved = java.util.concurrent.atomic.AtomicInteger()
        fun held() = runBlocking { AppDb.get(app).reminders().allOnce() }.size
        page.setContent { CabooseTheme("light") { ReminderCard(c, CardActs(say = {}, ask = {}, change = { saved.incrementAndGet() })) } }
        waits("Set it again")
        page.onNodeWithText("Set it again").performClick(); page.waitUntil(5_000) { saved.get() == 1 }
        page.onNodeWithText("Set it again").performClick(); page.waitForIdle()
        runCatching { page.waitUntil(1_500) { held() > 1 } }
        assertEquals(1, held()); assertEquals(1, saved.get())
    }

    @Test fun aDayOpensItsEntriesAndGivesItsFreeTime() {
        val c = dayCard(); answer("What do I have on Tuesday?", "Two things and a private one.", step("calendar.read", c)); open("Two things and a private one.")
        page.onNodeWithText("Free until 13:00").performScrollTo().performClick()
        waits("Free time ${FactCards.dayWords(day, LocalDate.now())}, 10:30 to 13:00")
        waits("Private, unlock to see it")
        page.onNodeWithText("An appointment").performScrollTo().performClick()
        page.waitUntil(5_000) { (Links.wanted.value as? Place.Folder)?.id == c.rows[2].folder.toLong() }
    }

    private fun tapOn(label: String) = page.onAllNodes(hasText("$label, $BANK") or hasContentDescription("$label, $BANK")).onFirst().performScrollTo().performClick()
    private fun asks() = page.onAllNodesWithTag("memory-offer").fetchSemanticsNodes().isNotEmpty()
    private fun offers(text: String, from: String) {
        answer("How much is the rent?", "The rent is 980 euros a month.")
        runBlocking { AppDb.get(app).dao().insert(Message(conversationId = CHAT, role = "system", kind = MemoryOffer.KIND, content = MemoryOffer(text, "home", from).encode(), createdAt = now - 30_000)) }
        open("The rent is 980 euros a month."); page.waitUntil(10_000) { asks() }
    }
    private fun known(text: String) = runBlocking { AppDb.get(app).dao().memoriesOnce().filter { it.text == text } }

    @Test fun aFactOfAPhotoIsKeptOnlyWithATap() {
        try {
            offers(BANK, "a photo"); waits("From a photo, not from you")
            tapOn(MemoryOffer.NOT)
            page.waitUntil(5_000) { !asks() }
            assertEquals(0, known(BANK).size)
            offers(BANK, "a photo")
            tapOn(MemoryOffer.YES); waits("Undo")
            assertEquals(1, known(BANK).size)
            page.onNodeWithText("Undo").performScrollTo().performClick()
            page.waitUntil(5_000) { known(BANK).isEmpty() }
        } finally { runBlocking { known(BANK).forEach { AppDb.get(app).dao().deleteMemory(it.id) } } }
    }

    // ---- pictures ----

    private fun offerPictures(scale: Float, size: String) {
        if (!shots) return
        fontScale(scale)
        for ((name, text, from) in listOf(Triple("offer", BANK, "a photo"), Triple("offer-long", "Goes to the Kindergartenelternbeiratssitzung with the Hollingsworth-Featherstonehaugh family every second Tuesday", "what was read in this chat"))) {
            theme = "light"; offers(text, from)
            page.onNodeWithTag("memory-offer").performScrollTo()
            for (t in listOf("light", "dark")) { page.runOnIdle { theme = t }; shot("android-$name-$t-$size") }
            if (page.onAllNodesWithContentDescription("To the newest message").fetchSemanticsNodes().isNotEmpty()) { page.onNodeWithContentDescription("To the newest message").performClick(); page.waitForIdle(); shot("android-$name-end-dark-$size") }
        }
    }
    /** What Undo left alone, and what the look at the calendar could not see. */
    private fun notePictures(scale: Float, size: String) {
        if (!shots) return
        fontScale(scale); theme = "light"
        fun event(title: String) = Written(id = 1, title = title, begin = ms(day, 9))
        val all = listOf(event("Ferry to Tarn Island"), event("Lunch at Café Müller"), event("Museum")); val said = CalendarAdd.undone(all, all.take(2))
        answer("Put the three in my calendar", "I added the ferry, the lunch and the museum.")
        runBlocking { AppDb.get(app).dao().insert(Message(conversationId = CHAT, role = "system", kind = CalendarAdd.OUT, content = said, createdAt = now - 30_000)) }
        open(said); page.onNodeWithText(said).performScrollTo()
        for (t in listOf("light", "dark")) { page.runOnIdle { theme = t }; shot("android-undone-$t-$size") }
        val free = "Yes, you are free from 3 to 4 pm.\n\n" + AskedTime.unseen("15:00 to 16:00 is free. Nothing comes after it that day.", listOf(AskedTime.PHONE))
        theme = "light"; answer("Am I free on Tuesday from 3 to 4 pm?", free)
        page.runOnIdle { vmChat.open(CHAT) }; waits("Am I free on Tuesday from 3 to 4 pm?")
        for (t in listOf("light", "dark")) { page.runOnIdle { theme = t }; shot("android-free-$t-$size") }
    }
    /** The page before a restore, with what it says of Always. */
    private fun restorePictures(scale: Float, size: String) {
        if (!shots) return
        fontScale(scale); theme = "light"; answer("Hello", "Hello.")
        Prefs.get(app).update { it.copy(backupEncrypt = false) }
        val file = File(ctx.cacheDir, "shots.cbk"); runBlocking { Backup.build(ctx, null, file) }
        page.setContent { CabooseTheme(theme) { Box(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState()).padding(16.dp)) { RestorePanel(file, "Done", "Cancel", {}, {}) } } }
        waits("Restore"); page.onNodeWithText("What you always allowed there", substring = true).performScrollTo()
        for (t in listOf("light", "dark")) { page.runOnIdle { theme = t }; shot("android-restore-$t-$size") }
        file.delete()
    }
    @Test fun restoreShotsNormal() = restorePictures(1f, "normal")
    @Test fun restoreShotsLargest() = restorePictures(2f, "largest")
    @Test fun noteShotsNormal() = notePictures(1f, "normal")
    @Test fun noteShotsLargest() = notePictures(2f, "largest")
    @Test fun offerShotsNormal() = offerPictures(1f, "normal")
    @Test fun offerShotsLargest() = offerPictures(2f, "largest")

    private fun pictures(scale: Float, size: String) {
        if (!shots) return
        fontScale(scale)
        val sky = WeatherBuild.card(now)
        val all = listOf<Triple<String, String, () -> Array<ToolStep>>>(
            Triple("reminder", "Done, tomorrow at 18:00.") { arrayOf(step(Reminders.LABEL, reminder())) },
            Triple("reminder-changed", "Changed to 17:00.") { val r = reminder(h = 17); arrayOf(step(Reminders.LABEL, r.copy(state = FactCard.CHANGED, was = r.due + 3_600_000, had = CAKE))) },
            Triple("reminder-long", "Set.") { arrayOf(step(Reminders.LABEL, reminder("Take the Kindergartenelternbeiratssitzung papers for Mrs Hollingsworth-Featherstonehaugh to the town hall"))) },
            Triple("reminder-out", "Set for tomorrow.") { val r = reminder(); runBlocking { Reminders.done(ctx, r.ref.toLong()) }; arrayOf(step(Reminders.LABEL, r.copy(state = FactCard.OUT))) },
            Triple("day", "The dentist in the morning, and Choir in the evening.") { arrayOf(step("calendar.read", dayCard())) },
            Triple("day-one", "Only the dentist.") { arrayOf(step("calendar.read", dayCard().let { it.copy(rows = it.rows.take(1)) })) },
            Triple("day-forty", "A full week.") { arrayOf(step("calendar.read", forty())) },
            Triple("day-old", "Two things then.") { arrayOf(step("calendar.read", dayCard().copy(at = now - 5 * 86_400_000L))) },
            Triple("booking", "Your ferry leaves at 08:15.") { arrayOf(step("calendar.read", trip())) },
            Triple("booking-moved", "It leaves at 08:15 from the harbour.") { arrayOf(step("calendar.read", trip(moved = true))) },
            Triple("booking-cancelled", "The ferry was cancelled.") { arrayOf(step("calendar.read", trip(off = true))) },
            Triple("contact", "Her mobile is the best way.") { arrayOf(step("contacts.read", nadia())) },
            Triple("contacts", "There are three of them.") { arrayOf(step("contacts.read", marlows())) },
            Triple("place", "About 12 km away.") { arrayOf(step("location.read", place())) },
            Triple("several", "Rain on Tuesday, and Nadia can take you.") { arrayOf(ToolStep("w", WeatherTool.LABEL, "{}", "done", WeatherWords.text(sky), 420, weather = sky), step("calendar.read", dayCard()), step("contacts.read", nadia())) },
        )
        for ((name, said, steps) in all) {
            theme = "light"
            answer("What about it?", said, *steps()); open(said)
            page.waitForIdle()
            val tag = listOf("card-reminder", "card-day", "card-booking", "card-contacts", "card-place").first { page.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }
            page.onAllNodesWithTag(tag).onFirst().performScrollTo()
            for (t in listOf("light", "dark")) { page.runOnIdle { theme = t }; shot("android-$name-$t-$size") }
            if (page.onAllNodesWithContentDescription("To the newest message").fetchSemanticsNodes().isNotEmpty()) { page.onNodeWithContentDescription("To the newest message").performClick(); page.waitForIdle(); shot("android-$name-end-dark-$size") }
        }
        theme = "light"
        answer("Remind me", "Set.", step(Reminders.LABEL, reminder())); open("Set."); waits("Change the time")
        page.onAllNodes(hasText("Change the time")).onFirst().performScrollTo().performClick(); waits("Change it")
        for (t in listOf("light", "dark")) { page.runOnIdle { theme = t }; shot("android-reminder-sheet-$t-$size") }
    }
    /** Lessons over New Year, more than the card has. Two of them were taken out since. */
    private fun lessons(scale: Float, size: String) {
        fontScale(scale); theme = "light"
        val from = LocalDate.of(2026, 12, 28)
        val c = FactCard(FactCard.DAY, at = now, first = "$from", last = "${from.plusDays(12)}", whole = true, more = 4, rows = List(13) { i ->
            val d = from.plusDays(i.toLong()); FactRow(if (i % 2 == 0) "Piano lesson" else "Choir practice", if (i % 2 == 0) "Music school, room 4" else "", "${d}T17:00", "${d}T17:45", kind = "event", ref = "${900_000 + i}") })
        val said = "Lessons until 9 January, and two are out."
        val out = UndoChain.encode(listOf(2, 3).map { i -> Written(id = 900_000L + i, title = c.rows[i].text, begin = ms(from.plusDays(i.toLong()), 17), how = Written.OUT) })
        answer("What about it?", said, step("calendar.read", c), ToolStep("s2", "calendar.change", "{}", "done", "", 300),
            act = Message(conversationId = CHAT, role = "system", kind = CalendarAdd.KIND, content = "Took 2 events out of the calendar.", made = out, createdAt = now - 45_000))
        open(said)
        waits("2 steps")
        page.onNodeWithText("28 Dec 2026 to 9 Jan 2027, 17 entries", useUnmergedTree = true).performScrollTo()
        for (t in listOf("light", "dark")) { page.runOnIdle { theme = t }; shot("android-lessons-$t-$size") }
        page.onNodeWithText("Show 8 more").performScrollTo()
        for (t in listOf("light", "dark")) { page.runOnIdle { theme = t }; shot("android-lessons-more-$t-$size") }
        assertEquals(2, page.onAllNodes(hasText("Taken out", substring = true) or hasContentDescription("Taken out", substring = true)).fetchSemanticsNodes().size)
        page.onNodeWithText("Show 8 more").performClick(); page.onNodeWithText("Open the calendar").performScrollTo()
        page.onNodeWithContentDescription("To the newest message").performClick(); page.onNodeWithText("Open the calendar").assertIsDisplayed(); shot("android-lessons-all-dark-$size")
    }
    @Test fun lessonsNormal() = lessons(1f, "normal")
    @Test fun lessonsLargest() = lessons(2f, "largest")
    @Test fun shotsNormal() = pictures(1f, "normal")
    @Test fun shotsLargest() = pictures(2f, "largest")

    private companion object { const val CHAT = "cards-test"; const val BANK = "Pays the rent to a new account at Kornmark Bank"; const val CAKE = "Take the cake out of the freezer"; const val TRIP = "Tarn Island, 29 to 31 Dec"; const val HEALTH = "Dr Marlow" }
}
