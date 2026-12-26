package app.caboose.agent

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.data.*
import app.caboose.folders.*
import app.caboose.net.Scored
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/** From the folders on the phone to a thing in About me and to the words that go along. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class InsightDeskTest {
    private lateinit var db: AppDb
    private var settings = Settings()
    private val zone = ZoneOffset.UTC
    private var now = ms("2026-12-24")
    private val dao get() = db.dao()
    private val folders get() = db.folders()
    private fun ms(day: String) = LocalDate.parse(day).atTime(12, 0).toInstant(zone).toEpochMilli()
    private var mine = emptyList<String>()
    private fun desk() = InsightDesk(db, { settings }, { settings = it(settings) }, zone, { mine }) { now }
    private fun about() = AboutDesk(db, { settings }, { _, _, _ -> Scored.Missing }, { _, _ -> null }) { settings = it(settings) }
    private suspend fun found() = dao.memoriesOnce().filter { it.source == Insights.FOUND }

    @Before fun open() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build()
        dao.upsert(Conversation("c1", "c1", 1, 1))
    }
    @After fun close() = db.close()

    private suspend fun mail(f: Long, day: String, text: String = "Your booking") = folders.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = ms(day), messageId = "<$f-$day@rail.example>", sender = "tickets@rail.example", senderName = "Nordbahn", subject = "Ticket", at = ms(day), text = text, place = FolderMail.IN, readAt = ms(day)))
    /** A trip folder with one train out of a mail that says what was paid. */
    private suspend fun trip(start: String, booked: String, paid: String, state: String = Folder.KEPT, cancelled: Boolean = false, hotel: Boolean = false, who: String = ""): Long {
        val f = folders.insert(Folder(name = "Kornmark ${start.take(10)}", state = state, createdAt = ms(booked), kind = Folder.TRIP)); val m = mail(f, booked)
        fun e(kind: String, value: String, label: String = "", plan: String = "") = FolderEntry(folderId = f, kind = kind, label = label, words = kind, value = value, quote = "x", source = FolderEntry.MAIL, sourceId = m, at = ms(booked), plan = plan)
        folders.insertEntries(listOfNotNull(
            e(Leg.KIND, start, plan = Leg(Leg.TRAIN, "ICE 1", from = Spot("Nordheim Süd"), to = Spot("Kornmark"), cancelled = cancelled, people = listOfNotNull(Rider(who).takeIf { who.isNotEmpty() })).text), e("money", paid, "paid"),
            e(Leg.KIND, start.take(10) + "T18:00", plan = Leg(Leg.STAY, name = "Hotel Ahorn", from = Spot("Hotel Ahorn")).text).takeIf { hotel }))
        return f
    }
    private suspend fun seven(hotel: Boolean = false) = listOf(Triple("2026-12-04T09:12", "2026-12-03", "69.00 EUR"), Triple("2026-11-13T09:12", "2026-10-28", "29.00 EUR"), Triple("2026-10-17T09:42", "2026-10-15", "64.00 EUR"), Triple("2026-10-02T10:12", "2026-09-12", "31.00 EUR"),
        Triple("2026-08-21T09:12", "2026-08-20", "59.00 EUR"), Triple("2026-07-10T10:02", "2026-06-19", "33.00 EUR"), Triple("2026-06-05T11:02", "2026-05-20", "31.00 EUR")).mapIndexed { i, (a, b, c) -> trip(a, b, c, if (i > 3) Folder.CLOSED else Folder.KEPT, hotel = hotel) }
    private suspend fun bills(section: String = BillSections.SUBSCRIPTIONS, kind: String = "music"): Long {
        val f = folders.insert(Folder(name = "Your bills", state = Folder.KEPT, createdAt = 1, kind = Folder.BILLS))
        for (m in 5..12) { val day = "2026-%02d-03".format(m)
            val i = FolderBill.Info("Tonwelle", if (m < 9) "9.99" else "12.99", "EUR", section = section, how = "model", paper = BillPaper.DEBIT, paid = day, sub = BillSubs.Data("Tonwelle", "music", "month", kind = kind))
            folders.insertEntries(listOf(FolderEntry(folderId = f, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), quote = "x", source = FolderEntry.MAIL, sourceId = mail(f, day), at = ms(day), plan = FolderBill.write(i)))) }
        return f
    }

    @Test fun ticketsInFoldersBecomeOneThingAtATime() = runBlocking {
        val ids = seven(); desk().look()
        val m = found().single(); val c = Insights.counted(m)!!
        assertEquals("Trains to Kornmark cost less when you book early", m.text); assertEquals("31.00 EUR on average two weeks ahead or more, 64.00 EUR in the last three days.", c.line)
        assertEquals(listOf("travel", true, AboutMe.FITS, "7 tickets in your trips"), listOf(m.topic, m.fresh, AboutMe.lever(m), AboutMe.proof(m)))
        assertEquals("each ticket leads to its folder", ids, c.from.map { it.folder }); assertTrue(c.from.all { f -> folders.entriesOnce(f.folder).any { it.id == f.entry && it.kind == Leg.KIND } })
        desk().look(); assertEquals("nothing more while it waits", 1, found().size)
        about().keep(m); desk().look(); assertEquals(setOf("Trains after 9:00", m.text), found().map { it.text }.toSet())
        folders.drop(ids[0]); desk().look()
        assertEquals("a ticket went, so it holds no more", listOf("Trains after 9:00"), found().map { it.text }); assertEquals("Your last 6 trips", AboutMe.proof(found().single()))
    }
    @Test fun aHotelInTheSameMailMakesNoPriceOfATicket() = runBlocking { seven(hotel = true); desk().look(); assertEquals(listOf("Trains after 9:00"), found().map { it.text }) }
    @Test fun aCancelledTrainIsNotCounted() = runBlocking { for (m in 1..5) trip("2026-0$m-05T09:12", "2026-0$m-01", "20.00 EUR", cancelled = true); desk().look(); assertTrue(found().isEmpty()) }
    @Test fun billsBecomeAThingAndOtherOnesDoNot() = runBlocking {
        val f = bills(); desk().look(); val m = found().single()
        assertEquals("You pay Tonwelle 3.00 EUR more a month since September", m.text); assertEquals("8 bills in Your bills", AboutMe.proof(m)); assertEquals(setOf(f), Insights.counted(m)!!.from.map { it.folder }.toSet())
        folders.drop(f); desk().look(); assertTrue(found().isEmpty())
        bills(BillSections.ONE_OFF); desk().look(); assertTrue("only subscriptions", found().isEmpty())
        for (k in listOf("", BillSubs.OTHER)) { folders.allOnce().forEach { folders.drop(it.id) }; bills(kind = k); desk().look(); assertTrue("kind <$k>", found().isEmpty()) }
    }
    /** An older version kept neither a kind nor a provider. The newest two were read again, see FolderWork. */
    @Test fun billsThatWereReadBeforeCountWithTheKindOfTheNewestTwo() = runBlocking {
        val f = bills(kind = ""); folders.entriesOnce(f).sortedBy { it.at }.forEachIndexed { n, e -> val i = FolderBill.of(e)!!; folders.updateEntries(listOf(e.copy(plan = FolderBill.write(i.copy(sub = if (n < 6) BillSubs.Data() else i.sub.copy(provider = "Tonwelle GmbH", kind = "music")))))) }
        desk().look(); assertEquals("You pay Tonwelle GmbH 3.00 EUR more a month since September", found().single().text); assertEquals("8 bills in Your bills", AboutMe.proof(found().single()))
    }
    @Test fun ticketsForSomebodyElseAreNotThePersons() = runBlocking {
        for (m in 5..11) trip("2026-%02d-05T09:12".format(m), "2026-%02d-01".format(m), "20.00 EUR", who = "Jon Berger"); mine = listOf("mara.lind@post.example"); desk().look(); assertTrue(found().isEmpty())
        mine = listOf("jon.berger@post.example"); desk().look(); assertEquals(listOf("Trains after 9:00"), found().map { it.text })
    }
    @Test fun aFolderThatIsNotKeptIsNotRead() = runBlocking { for (m in 1..5) trip("2026-0$m-05T09:12", "2026-0$m-01", "20.00 EUR", state = Folder.OFFER); desk().look(); assertTrue(found().isEmpty()) }
    @Test fun turnedDownAndDeletedStayAwayAndUndoBringsBack() = runBlocking {
        bills(); desk().look(); val m = found().single(); about().set(m, AboutMe.NEVER); desk().look()
        assertEquals(listOf(true), found().map { it.never }); about().back(listOf(m)); assertEquals(listOf(m), found())
        about().delete(listOf(m)); assertEquals(setOf(m.key), settings.aboutGone.keys); desk().look(); assertTrue(found().isEmpty())
        about().back(listOf(m)); assertTrue(settings.aboutGone.isEmpty()); desk().look(); assertEquals(listOf(m), found())
    }
    @Test fun otherWordsOfThePersonCountAndAreNotCountedAgain() = runBlocking {
        bills(); desk().look(); about().change(found().single(), "Tonwelle is worth it", "other"); desk().look()
        val m = dao.memoriesOnce().single(); assertEquals(listOf("Tonwelle is worth it", "you", "", false), listOf(m.text, m.source, m.counted, m.fresh))
    }
    @Test fun theCountingStopsAndBeginsAgain() = runBlocking {
        bills(); desk().look(); desk().count(false); assertTrue(found().isEmpty()); desk().look(); assertTrue(found().isEmpty())
        desk().count(true); assertEquals(1, found().size)
        settings = settings.copy(aboutOff = true); dao.clearMemories(); desk().look(); assertTrue("off counts nothing", found().isEmpty())
    }
    @Test fun whatCountsAlwaysStaysWhenTheCountingStopsOrItHoldsNoMore() = runBlocking {
        val f = bills(); desk().look(); about().set(found().single(), AboutMe.ALWAYS); desk().count(false)
        assertEquals("Counted until 3 Dec 2026", AboutMe.proof(found().single())); assertTrue(found().single().pinned)
        desk().count(true); assertEquals("8 bills in Your bills", AboutMe.proof(found().single()))
        folders.drop(f); desk().look(); val m = found().single(); assertEquals("Counted until 3 Dec 2026", AboutMe.proof(m)); assertTrue(AboutMe.words(m).startsWith("Until 3 Dec 2026: You pay Tonwelle"))
        desk().look(); assertEquals(m, found().single())
    }
    @Test fun theNumbersGoAlongAndTheAnswerSaysSo() = runBlocking {
        seven(); desk().look(); about().add("Eats no meat")
        val q = dao.insert(Message(conversationId = "c1", role = "user", content = "Which train to Kornmark?", createdAt = 1)); val a = dao.insert(Message(conversationId = "c1", role = "assistant", content = "The 9:12.", createdAt = 2))
        settings = settings.copy(servers = emptyList())
        val m = found().single(); val known = AboutMe.along(listOf(m), "Which train to Kornmark?", emptyMap(), 8).map { AboutMe.atEnd(AboutMe.words(it)) }
        assertEquals(listOf("${m.text}. 31.00 EUR on average two weeks ahead or more, 64.00 EUR in the last three days"), known)
        db.turns().put(TurnLog(q, "c1", app.caboose.agent.buildTail("Which train to Kornmark?", "", known, java.time.ZonedDateTime.now(), ranked = true, most = 1)))
        val end = db.turns().end("c1", a).first()
        assertEquals(listOf(m), AboutMe.sent(dao.memoriesOnce(), end.orEmpty())); assertNull(db.turns().end("c1", q).first())
        about().change(m, "Book early", "travel"); assertTrue("the chat hears that the old words count no more", "Trains to Kornmark" in about().tail("c1", "And back?", "", 8).note)
    }
}
