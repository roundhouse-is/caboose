package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.calendar.MomentCard
import app.caboose.data.AppDb
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** From the real folder store through the day lookup to the card, terms and shelf. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class OnBallDaoTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDb.get(ctx)
    private val dao = FolderDesk.dao(ctx)
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.parse("2026-03-17")

    @Before fun clean() = runBlocking { dao.clear() }
    @After fun tidy() = runBlocking { dao.clear() }

    @Test fun fromStoredFolderToTheCardAndTheShelf() = runBlocking {
        val at = 1_700_000_000_000L
        val id = dao.insert(Folder(name = "Selvhaven in March", given = "Selvhaven in March", state = Folder.KEPT, kind = Folder.TRIP,
            trip = TripData(from = "2026-03-16", to = "2026-03-21", seen = listOf("Selvhaven")).text, createdAt = at, checkedAt = at, seenAt = at, said = Folder.NONE))
        val mailId = dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<car@hire.example>",
            sender = "bookings@kestrel.example", senderName = "Kestrel Cars", subject = "Your booking", at = at, text = "Booking KC-7719.", place = FolderMail.IN, readAt = at, termsAt = at))
        val car = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719",
            from = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven", phone = "+49 30 5550 7788"), end = "2026-03-21T17:00")
        fun term(kind: String, topic: String, label: String, summary: String, n: Long) = FolderEntry(folderId = id, kind = TermFact.KIND, label = label,
            words = label, value = summary, quote = "Bring $summary.", source = FolderEntry.MAIL, sourceId = mailId, at = at + n,
            plan = TermFact(agreement_kind = "car", agreement_id = "KC-7719", parties = "Kestrel Cars", topic = topic, label = label,
                summary = summary, quote = "Bring $summary.").text())
        dao.insertEntries(listOf(
            FolderEntry(folderId = id, kind = Leg.KIND, words = "Rental car", value = "2026-03-17T11:30", quote = "Pick up 17 Mar at 11:30",
                source = FolderEntry.MAIL, sourceId = mailId, at = at, plan = car.text),
            FolderEntry(folderId = id, kind = Leg.KIND, words = "Train to Kornmark", value = "2026-03-16T08:00", quote = "Train R 41 16 Mar 08:00",
                source = FolderEntry.MAIL, sourceId = mailId, at = at, plan = Leg(type = Leg.TRAIN, number = "R 41", booking = "RT-0912",
                    from = Spot("Selvhaven"), to = Spot("Kornmark"), end = "2026-03-16T09:20").text),
            term("car", "price.deposit", "Deposit", "250 EUR, held on the card", 2),
            term("car", "bring", "What to bring", "Driving licence, credit card in your name", 3),
        ))
        val f = dao.one(id)!!
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        val now = ZonedDateTime.of(today, LocalTime.of(10, 0), zone)
        val trip = FolderTrip.of(state, zone, least = 1, doubts = true)!!
        val terms = AgreementTerms.of(state.given, dao.mailsOnce(id), zone)
        val card = MomentCard.of(trip, terms, now.toInstant(), today)
        assertNotNull(card)
        assertEquals("11:30", card!!.time)
        assertEquals("KC-7719", card.booking)
        assertEquals("+49 30 5550 7788", card.phone)
        assertEquals("250 EUR, held on the card", card.deposit)
        assertEquals(listOf("Driving licence, credit card in your name"), card.bring)
        assertEquals("4 Harbour Road, 7410 Selvhaven", card.address)
        assertTrue(card.title.contains("Pick up the car"))

        val others = listOf("Bike service", "Boiler service", "Kitchen repair").mapIndexed { i, name ->
            val fid = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = at - (i + 1), checkedAt = at, seenAt = at, said = Folder.NONE))
            dao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "step", who = "person", words = "Reply to the quote",
                due = today.minusDays(1).toString(), quote = "Reply", source = FolderEntry.ADDED, sourceId = 0, at = at)))
            fid
        }
        val all = dao.allOnce()
        val items = all.map { f0 ->
            val s = FolderState(dao.mailsOnce(f0.id), dao.entriesOnce(f0.id), zone)
            FolderItem(id = f0.id.toString(), name = f0.shown, state = "kept", next = s.next?.let { FolderNext(it.yours, it.by?.toString()) },
                activity = f0.createdAt, todayCount = FolderShelfRules.todayCount(s, today))
        }
        val home = FolderShelfRules.home(items, today.toString(), big = false)
        assertEquals(id.toString(), home.rows.first().id)
        assertEquals("1 thing today", FolderShelfRules.stands(items.first { it.id == id.toString() }, today.toString(), short = false))
        assertTrue(others.isNotEmpty())
    }

    /** Two folders whose next step is the other side's: one has a mail that nobody saw. What stopped a look is kept with the folder, see [LookStopTest]. */
    @Test fun aFolderSaysWhyItStandsOnTopAndOpeningItClearsTheNewMail() = runBlocking {
        val at = 1_773_000_000_000L; val day = 86_400_000L
        suspend fun folder(name: String): Long {
            val id = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = at, checkedAt = at, seenAt = at, said = Folder.NONE))
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", who = "them", words = "Send the quote", quote = "We send the quote", source = FolderEntry.ADDED, sourceId = 0, at = at)))
            return id
        }
        val mailed = folder("Boiler repair"); val stopped = folder("Garden fence")
        dao.insertMail(FolderMail(folderId = mailed, account = "1", box = "all", uid = 1, messageId = "<q@kestrel.example>", sender = "service@kestrel.example",
            subject = "Your quote", at = at + day, text = "The quote comes soon.", place = FolderMail.IN, readAt = at + day))
        suspend fun item(id: Long, busy: FolderBusy? = null) = app.caboose.ui.folderItemOf(dao.one(id)!!, dao.mailsOnce(id), dao.entriesOnce(id), today, busy = busy)
        fun stands(i: FolderItem) = FolderShelfRules.stands(i, today.toString(), short = false)
        assertEquals("New mail, their turn", stands(item(mailed)))
        assertEquals("Their turn", stands(item(stopped, FolderBusy(fault = "Your mailbox could not be reached."))))
        assertEquals("Their turn", stands(item(stopped, FolderBusy(looking = true))))
        // The page of the folder sets this when it is opened.
        dao.setSeen(mailed, dao.mailsOnce(mailed).maxOf { it.news })
        assertEquals("Their turn", stands(item(mailed)))
        assertNull(FolderShelfRules.rank(item(mailed), today.toString()))
    }

    /** What the person gets of a stored folder at a time of the phone. */
    private class Shown(val state: FolderState, val trip: FolderTrip, val terms: AgreementTerms.Result, val now: java.time.Instant, val today: LocalDate, val card: MomentCard.Card?) {
        /** What Chats says of the folder. */
        val shelf get() = FolderShelfRules.stands(FolderItem(id = "1", name = "Trip", state = "kept", todayCount = FolderShelfRules.todayCount(state, today)), today.toString(), false)
        fun ended(kind: String) = terms.agreements.filter { it.kind == kind }.map { TermsView.card(it, kind, today, trip).ended }
    }

    private suspend fun stored(entries: (mail: Long) -> List<FolderEntry>): Long {
        dao.clear(); val at = 1_700_000_000_000L
        val id = dao.insert(Folder(name = "Trip", given = "Trip", state = Folder.KEPT, kind = Folder.TRIP, createdAt = at, checkedAt = at, seenAt = at, said = Folder.NONE))
        val m = dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, messageId = "<t@trip.example>", sender = "tickets@nordvind.example",
            senderName = "Nordvind", subject = "Your booking", at = at, text = "Booking.", place = FolderMail.IN, readAt = at, termsAt = at))
        dao.insertEntries(entries(m).map { it.copy(folderId = id, source = FolderEntry.MAIL, sourceId = m, at = at) })
        return id
    }

    private suspend fun shown(id: Long, now: String): Shown {
        val t = LocalDateTime.parse(now); val mails = dao.mailsOnce(id); val state = FolderState(mails, dao.entriesOnce(id), zone)
        val trip = FolderTrip.of(state, zone, least = 1, doubts = true)!!; val terms = AgreementTerms.of(state.given, mails, zone); val at = t.atZone(zone).toInstant()
        return Shown(state, trip, terms, at, t.toLocalDate(), MomentCard.of(trip, terms, at, t.toLocalDate())).also { sameAsMain(now, it) }
    }

    /** What the folded trip names as next is what the card shows, and the booking after it too. */
    private fun sameAsMain(at: String, s: Shown) {
        val next = s.trip.next(s.now); val first = next.firstOrNull()
        if (first == null) { assertNull(at, s.card); return }
        val card = s.card!!
        assertTrue("$at: the card is about another booking than \"${first.words}\"", first.stop.entry.id in card.sources)
        assertEquals("$at: ${first.words}", first.day, card.day)
        card.time?.let { assertTrue("$at: ${card.title} at $it is not \"${first.words}\"", it in first.words) }
        assertNamesThePlace(at, s.trip, first, card)
        val after = next.getOrNull(1)
        if (after == null) assertEquals(at, "", card.after)
        else assertTrue("$at: \"${card.after}\" is not \"${after.words}\"", after.time.orEmpty() in card.after && after.time.orEmpty() in after.words)
    }

    private fun plan(words: String, start: String, leg: Leg) = FolderEntry(kind = Leg.KIND, words = words, value = start, quote = words, plan = leg.text)
    private fun terms(kind: String, number: String, topic: String, says: String) = FolderEntry(kind = TermFact.KIND, label = topic, words = topic, value = says, quote = says,
        plan = TermFact(agreement_kind = kind, agreement_id = number, parties = "Nordvind", topic = topic, label = topic, summary = says, quote = says).text())

    @Test fun theHotelOfTheEveningDoesNotHideTheFlight() = runBlocking {
        val id = stored { listOf(
            plan("Hotel", "2026-03-17T15:00", Leg(type = Leg.STAY, name = "Hotel Brygga", booking = "ST-1", from = Spot("Hotel Brygga", address = "1 Quay Lane, Oslo", zone = "Europe/Oslo"), end = "2026-03-19T11:00")),
            plan("Flight", "2026-03-17T16:00", Leg(type = Leg.FLIGHT, number = "NV 210", booking = "FL-7", from = Spot("Selvhaven Airport", code = "SLV", address = "Airport Road 1", zone = "Europe/Berlin"),
                to = Spot("Oslo Airport", code = "OSL", zone = "Europe/Oslo"), end = "2026-03-17T18:05", boards = "15:20", closes = "15:45")),
        ) }
        assertEquals(listOf("Boarding", "Gate closes", "Flight NV 210 to Oslo Airport", "Lands", "Check in"),
            listOf("10:00", "15:30", "15:50", "17:00", "18:30").map { shown(id, "2026-03-17T$it").card?.title })
        val lands = shown(id, "2026-03-17T17:00").card!!
        assertEquals("Oslo Airport (OSL)", lands.place)
        assertEquals("the way back to the airport it left", "", lands.directions)
    }

    @Test fun aLandingStaysOnTheCardAfterMidnightOfThePhone() = runBlocking {
        val id = stored { listOf(plan("Flight", "2026-03-17T17:00", Leg(type = Leg.FLIGHT, number = "NV 60", booking = "FL-9", from = Spot("Berlin Airport", code = "BER", zone = "Europe/Berlin"),
            to = Spot("New York JFK", code = "JFK", zone = "America/New_York"), end = "2026-03-17T20:10"))) }
        val s = shown(id, "2026-03-18T00:30")
        assertEquals("Lands", s.card?.title); assertEquals("20:10", s.card?.time)
        assertNull(shown(id, "2026-03-18T01:15").card)
    }

    @Test fun twoVisitsUnderOneOrderNumberAreTwo() = runBlocking {
        val at = Spot("Castle Square", address = "1 Castle Square, Selvhaven", zone = "Europe/Berlin")
        val id = stored { listOf(plan("Harbour museum", "2026-03-17T10:00", Leg(type = Leg.OTHER, name = "Harbour museum", booking = "T-55", from = at)),
            plan("Fortress tour", "2026-03-17T14:00", Leg(type = Leg.OTHER, name = "Fortress tour", booking = "T-55", from = at))) }
        val s = shown(id, "2026-03-17T09:00")
        assertEquals("Harbour museum", s.card?.title); assertFalse(s.card!!.conflict); assertEquals("10:00", s.card.time)
        assertEquals(": Fortress tour at 14:00", s.card.after)
        assertEquals("2 things today", s.shelf)
    }

    /** The tickets of the first mail and its terms stay on the card when a reminder tells of the booking again. */
    @Test fun aReminderKeepsTheTicketsAndTheTermsOfTheFirstMail() = runBlocking {
        val car = Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Kestrel Cars", address = "4 Harbour Road"), end = "2026-03-21T17:00")
        val id = stored { listOf(plan("Rental car", "2026-03-17T11:30", car), terms("car", "KC-9", "price.deposit", "250 EUR, held on the card"),
            terms("stay", "ST-4", "check_in", "From 15:00")) }
        val first = dao.entriesOnce(id).first { it.kind == Leg.KIND }; val m1 = first.sourceId; val at = first.at + 1000
        val m2 = dao.insertMail(dao.mailsOnce(id).single().copy(id = 0, uid = 2, messageId = "<r@trip.example>", subject = "Reminder", at = at))
        dao.insertEntries(listOf(first.copy(id = 0, sourceId = m2, at = at, plan = car.copy(end = "").text)))
        val now = dao.entriesOnce(id).first { it.kind == Leg.KIND && it.sourceId == m2 }
        dao.updateEntries(listOf(first.copy(replacedBy = now.id)))
        val s = shown(id, "2026-03-17T09:00")
        assertEquals(setOf(m1, m2), s.card?.mails)
        assertEquals("250 EUR, held on the card", s.card?.deposit)
    }

    private fun rental(from: Spot) = rental(from, Spot())
    private fun rental(from: Spot, to: Spot) = plan("Rental car", "2026-03-17T11:30", Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", from = from, to = to, end = "2026-03-21T17:00"))

    @Test fun aBookingWithoutAnAddressNamesItsBranchOrTown() = runBlocking {
        fun said(c: MomentCard.Card?) = listOf(c?.title, c?.company, c?.placeShown, c?.directions, c?.map)
        val oneWay = stored { listOf(rental(Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven"), Spot("Oslo Airport"))) }
        assertEquals(listOf("Return the car", "Kestrel Cars", "Oslo Airport", "", "Kestrel Cars, Oslo Airport"), said(shown(oneWay, "2026-03-21T09:00").card))
        val pickUp = stored { listOf(rental(Spot("Selvhaven Station"))) }
        assertEquals(listOf("Pick up the car", "Kestrel Cars", "Selvhaven Station", "", "Kestrel Cars, Selvhaven Station"), said(shown(pickUp, "2026-03-17T09:00").card))
        val hotel = stored { listOf(plan("Hotel", "2026-03-17T15:00", Leg(type = Leg.STAY, name = "Casa Azulina", booking = "ST-1", from = Spot("Selvhaven"), end = "2026-03-19T11:00"))) }
        assertEquals(listOf("Check in", "Casa Azulina", "Selvhaven", "", "Casa Azulina, Selvhaven"), said(shown(hotel, "2026-03-17T09:00").card))
    }

    /** A mail that names no branch and its PDF, which has the address and the same time of arrival, in both orders of storage. */
    @Test fun aReturnTakesTheAddressOfThePaper() = runBlocking {
        val branch = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven", phone = "+49 30 5550 7788", hours = "Mon-Sat 08:00-18:00")
        for (legs in listOf(listOf(Spot(), branch), listOf(branch, Spot()))) {
            val card = shown(stored { legs.map(::rental) }, "2026-03-21T09:00").card!!
            assertEquals("Return the car", card.title)
            assertEquals(listOf(branch.address, branch.address, branch.phone, branch.hours), listOf(card.address, card.directions, card.phone, card.hours))
        }
    }

    /** The mail says that the car goes back at another branch of one name, and its PDF has only the pick-up. */
    @Test fun aReturnAtAnotherBranchOfOneNameKeepsItsAddress() = runBlocking {
        val back = Spot("Selvhaven", address = "9 Station Square, Selvhaven")
        val mail = rental(Spot("Selvhaven"), back); val paper = rental(Spot("Selvhaven", address = "4 Harbour Road, 7410 Selvhaven", phone = "+49 30 5550 7788", hours = "Mon-Sat 08:00-18:00"))
        for (both in listOf(listOf(mail, paper), listOf(paper, mail))) {
            val card = shown(stored { both }, "2026-03-21T09:00").card!!
            assertEquals(listOf("Return the car", back.address, back.address, "", ""), listOf(card.title, card.address, card.directions, card.phone, card.hours))
        }
    }

    /** A mail without an address, which was looked up, and its PDF with one, whichever came first. */
    @Test fun theAddressOfAPaperStandsBeforeOneLookedUp() = runBlocking {
        val looked = TripPlace.text(TripPlace(at = "Kestrel Cars", address = "9 Station Square, Selvhaven", lat = 47.3769, lon = 8.5417, hours = "Mon-Sat 08:00-18:00", site = "kestrelcars.example", on = "2026-03-16"))
        for (paperFirst in listOf(true, false)) {
            val mail = rental(Spot("Kestrel Cars")).copy(place = looked); val paper = rental(Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven"))
            val id = stored { listOf(if (paperFirst) paper else mail) }
            val m = dao.mailsOnce(id).single(); val at = m.at
            val m2 = dao.insertMail(m.copy(id = 0, uid = 2, messageId = "<p@trip.example>", subject = "voucher.pdf", at = at))
            dao.insertEntries(listOf((if (paperFirst) mail else paper).copy(folderId = id, source = FolderEntry.MAIL, sourceId = m2, at = at)))
            val card = shown(id, "2026-03-17T09:00").card!!
            assertEquals("$paperFirst: one booking", 2, card.sources.size)
            assertEquals("$paperFirst", listOf("4 Harbour Road, 7410 Selvhaven", "4 Harbour Road, 7410 Selvhaven", "", ""), listOf(card.address, card.directions, card.found, card.hours))
        }
    }

    @Test fun aReturnTodayLiftsTheFolder() = runBlocking {
        val id = stored { listOf(plan("Rental car", "2026-03-17T11:30", Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", from = Spot("Kestrel Cars", address = "4 Harbour Road"), end = "2026-03-21T17:00"))) }
        val s = shown(id, "2026-03-21T09:00")
        assertEquals("Return the car", s.card?.title)
        assertEquals("1 thing today", s.shelf)
        assertEquals("nothing between the two days", 0, FolderShelfRules.todayCount(s.state, LocalDate.parse("2026-03-19")))
    }

    @Test fun termsOfAnEndedJourneyGoAlsoWithoutADate() = runBlocking {
        val id = stored { listOf(plan("Train", "2026-03-16T08:00", Leg(type = Leg.TRAIN, number = "R 41", booking = "RT-1", from = Spot("Selvhaven Hbf"), to = Spot("Kornmark"), end = "2026-03-16T09:20")),
            terms("train", "RT-1", "allowance", "2 bags"), terms("train", "RT-1", "rights.refunds", "No refund")) }
        assertEquals("they stand on the day itself", listOf(false), shown(id, "2026-03-16T10:00").ended("train"))
        assertEquals("and are gone the day after", listOf(true), shown(id, "2026-03-17T09:00").ended("train"))
    }
}
