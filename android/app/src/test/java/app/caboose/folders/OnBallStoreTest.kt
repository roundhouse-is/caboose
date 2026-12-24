package app.caboose.folders

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.Modifier
import app.caboose.calendar.DayLookup
import app.caboose.calendar.MomentCard
import app.caboose.ui.PageSpot
import app.caboose.ui.resolveNoticeAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** From stored folder rows to the card and shelf the person sees. Invented data. */
class OnBallStoreTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.parse("2026-03-17")
    private val now = ZonedDateTime.of(today, java.time.LocalTime.of(11, 26), zone)

    private fun mail(id: Long, day: Long) = FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id,
        messageId = "<m$id@trip.example>", sender = "bookings@kestrel.example", senderName = "Kestrel Cars", subject = "Booking $id",
        at = day, text = "Your booking KC-7719.", place = FolderMail.IN, readAt = day, termsAt = day)

    private val car = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719",
        from = Spot("Brightwater", address = "4 Harbour Road", phone = "+49 30 5550 7788"), end = "2026-03-21T17:00")

    private fun term(id: Long, topic: String, label: String, summary: String, at: Long, item: String = "") = FolderEntry(id = id, folderId = 1,
        kind = TermFact.KIND, label = label, words = label, value = summary, quote = "Bring $summary.", source = FolderEntry.MAIL,
        sourceId = 1, at = at, plan = TermFact(agreement_kind = "car", agreement_id = "KC-7719", parties = "Kestrel Cars",
            topic = topic, scope = if (item.isEmpty()) TermFact.AGREEMENT else TermFact.ITEM, item = item,
            label = label, summary = summary, quote = "Bring $summary.").text())

    @Test fun storedPickUpTwiceIsOneCardWithTimePlaceDepositBringAndCall() {
        val mails = listOf(mail(1, 1000))
        val entries = listOf(
            FolderEntry(id = 1, folderId = 1, kind = Leg.KIND, words = "Rental car", value = "2026-03-17", quote = "Pick up 17 Mar",
                source = FolderEntry.MAIL, sourceId = 1, at = 1000, plan = car.copy(from = Spot("Brightwater")).text),
            FolderEntry(id = 2, folderId = 1, kind = Leg.KIND, words = "Rental car", value = "2026-03-17T10:00", quote = "Pick up 17 Mar at 10:00",
                source = FolderEntry.MAIL, sourceId = 1, at = 1100, plan = car.text),
            term(3, "price.deposit", "Deposit", "300.00 EUR, held on your card", 1200),
            term(4, "bring", "What to bring", "Driving licence and credit card", 1300),
            term(5, "bring", "What to bring", "Photo ID and a card", 1400),
        )
        val state = FolderState(mails, entries, zone)
        val trip = FolderTrip.of(state, zone, least = 1, doubts = true)!!
        val terms = AgreementTerms.of(state.given, mails, zone)
        val same = { a: String, b: String -> if (setOf(a, b) == setOf("Driving licence and credit card", "Photo ID and a card")) true else null }
        val card = MomentCard.of(trip, terms, now.toInstant(), today, same)
        assertNotNull(card)
        assertEquals("10:00", card!!.time)
        assertEquals("KC-7719", card.booking)
        assertEquals("4 Harbour Road", card.address)
        assertEquals("+49 30 5550 7788", card.phone)
        assertEquals("300.00 EUR, held on your card", card.deposit)
        assertEquals(listOf("Photo ID and a card"), card.bring)
        assertEquals("4 Harbour Road", card.directions)
        assertTrue(card.title.contains("Pick up the car"))
    }

    @Test fun withoutAModelAnswerTheNewestBringLineShowsAndTheRestWaitUnderAllTerms() {
        val entries = listOf(term(4, "bring", "What to bring", "Driving licence and credit card", 1300),
            term(5, "bring", "What to bring", "Photo ID and a card", 1400))
        val a = AgreementTerms.of(entries, listOf(mail(1, 1000)), zone).agreements.single()
        assertEquals(1, a.conflicts.count { it.topic == "bring" })
        val card = TermsView.card(a, "car", today)
        assertEquals(listOf("Photo ID and a card"), card.rows.filter { it.line.fact.topic == "bring" }.map { it.value })
        val asked = TermsView.card(a, "car", today) { _, _ -> true }
        assertEquals(listOf("Photo ID and a card"), asked.rows.filter { it.line.fact.topic == "bring" }.map { it.value })
    }

    @Test fun aLineToBringShowsItsConflictUntilTheModelComparedTheTwo() {
        val entries = listOf(term(4, "bring", "What to bring", "Driving licence and credit card", 1300),
            term(5, "bring", "What to bring", "Photo ID and a card", 1400))
        val a = AgreementTerms.of(entries, listOf(mail(1, 1000)), zone).agreements.single()
        fun marked(same: Boolean?) = TermsView.card(a, "car", today) { _, _ -> same }.rows.filter { it.line.fact.topic == "bring" }.map { it.conflict != null }
        assertEquals("open between the two", listOf(true), marked(null))
        assertEquals("joined", listOf(false), marked(true)); assertEquals("both stand", listOf(false, false), marked(false))
    }

    @Test fun closingOneOfTwoVisitsOfAMailLeavesTheOther() {
        fun visit(id: Long, words: String, booking: String) = FolderEntry(id = id, folderId = 1, kind = Leg.KIND, words = words, value = "2026-03-17T14:00", quote = words,
            source = FolderEntry.MAIL, sourceId = 1, at = 1000, plan = Leg(type = Leg.OTHER, name = "Selvhaven Visits", booking = booking, from = Spot("Castle Square")).text)
        val museum = visit(1, "Harbour museum", "T-55"); val tour = visit(2, "Fortress tour", "T-56")
        val done = FolderEntry(id = 3, folderId = 1, kind = Closing.KIND, words = museum.words, value = museum.value, quote = "", source = FolderEntry.SAID, at = 2000,
            plan = Closing("start", Leg.of(museum)!!, listOf(1)).text)
        val trip = FolderTrip.of(FolderState(listOf(mail(1, 1000)), listOf(museum, tour, done), zone), zone, least = 1, doubts = true)!!
        assertEquals(listOf(2L), trip.lines(now.toInstant()).map { it.stop.entry.id })

        // Without a time, and with one order number or none, only their words tell them apart.
        for (booking in listOf("", "T-55")) {
            val two = listOf(visit(1, "Harbour museum", booking), visit(2, "Fortress tour", "")).map { it.copy(value = "2026-03-17") }
            val said = done.copy(value = "2026-03-17", plan = Closing("start", Leg.of(two[0])!!, listOf(1)).text)
            val day = FolderTrip.of(FolderState(listOf(mail(1, 1000)), two + said, zone), zone, least = 1, doubts = true)!!
            assertEquals("order \"$booking\"", listOf(1L), day.timeless().filter(day::closed).map { it.stop.entry.id })
        }
    }

    @Test fun yesterdayTrainIsNotOnTheTopCardNorTermsOnThePage() {
        val mails = listOf(mail(1, 1000))
        val train = Leg(type = Leg.TRAIN, number = "R 41", booking = "RT-0912", from = Spot("Selvhaven"), to = Spot("Kornmark"),
            end = "2026-03-16T09:20")
        val entries = listOf(
            FolderEntry(id = 1, folderId = 1, kind = Leg.KIND, words = "Train to Kornmark", value = "2026-03-16T08:00",
                quote = "Train R 41 16 Mar 08:00.", source = FolderEntry.MAIL, sourceId = 1, at = 1000, plan = train.text),
            FolderEntry(id = 2, folderId = 1, kind = TermFact.KIND, label = "Valid", words = "Valid", value = "until 16 Mar 2026",
                quote = "Valid until 16 Mar 2026.", source = FolderEntry.MAIL, sourceId = 1, at = 1100,
                plan = TermFact(agreement_kind = "train", agreement_id = "RT-0912", parties = "Norland Rail", topic = "dates_term",
                    label = "Valid", summary = "until 16 Mar 2026", detail = mapOf("end" to "2026-03-16"),
                    quote = "Valid until 16 Mar 2026.").text()),
        )
        val state = FolderState(mails, entries, zone)
        val trip = FolderTrip.of(state, zone, least = 1, doubts = true)
        val terms = AgreementTerms.of(state.given, mails, zone)
        assertNull(trip?.let { MomentCard.of(it, terms, now.toInstant(), today) })
        val a = AgreementTerms.of(state.given, mails, zone).agreements.single()
        assertTrue(TermsView.card(a, "train", today, trip).ended)
    }

    @Test fun aNoticeOpensAtTheBookingItNames() {
        val e = FolderEntry(id = 7, folderId = 1, kind = Leg.KIND, value = "2026-03-17T11:30", quote = "x", at = 1)
        val at = ZonedDateTime.of(today, java.time.LocalTime.of(18, 0), zone)
        val n = Nudge(Nudge.Kind.Moved, "moved:7", "moved:7:", at, null, e, false)
        assertEquals(FolderSpot.entry(7), FolderSpot.of(n))
    }

    @Test fun aNoticeForAFoldedBookingOpensItsCurrentEntry() {
        val old = FolderEntry(id = 7, folderId = 1, kind = Leg.KIND, value = "2026-03-17T11:30", quote = "x", at = 1, replacedBy = 8)
        val now = FolderEntry(id = 8, folderId = 1, kind = Leg.KIND, value = "2026-03-17T11:30", quote = "x", at = 2)
        assertEquals(FolderSpot.entry(8), resolveNoticeAt(FolderSpot.entry(7), listOf(old, now)))
        assertEquals(FolderSpot.entry(8), resolveNoticeAt(FolderSpot.entry(8), listOf(old, now)))
    }

    @Test fun aNoticeForAMergedBookingLeadsToTheCardAndNotToItsDayRow() {
        val spot = PageSpot(FolderSpot.entry(7), ScrollState(0))
        assertNotSame("the card that folds 7 into 8 takes the mark", Modifier, spot.markCard(listOf(8L, 7L)))
        assertSame("the day row of a booking on the card has no mark", Modifier, spot.mark(FolderSpot.entry(7)))
        val other = PageSpot(FolderSpot.entry(9), ScrollState(0))
        assertSame("the card does not answer for another booking", Modifier, other.markCard(listOf(8L, 7L)))
        assertNotSame("the day row of that booking does", Modifier, other.mark(FolderSpot.entry(9)))
    }

    @Test fun aFolderWithSomethingTodayComesFirstBeforeAMissedStepFolder() {
        val folders = listOf(
            FolderItem(id = "steps", name = "Bike service", activity = 100, next = FolderNext(yours = true, due = "2026-03-15")),
            FolderItem(id = "today", name = "Selvhaven in March", activity = 1, todayCount = 2),
        )
        val home = FolderShelfRules.home(folders, "2026-03-17", big = false)
        assertEquals(listOf("today", "steps"), home.rows.map { it.id })
        assertEquals("2 things today", FolderShelfRules.stands(folders[1], "2026-03-17", short = false))
        assertEquals("Your turn, was due Sunday 15 March", FolderShelfRules.stands(folders[0], "2026-03-17", short = false))
        val locked = FolderItem(id = "health", name = "Your health", locked = true, activity = 1, todayCount = 3)
        assertEquals("1 thing today", FolderShelfRules.stands(locked, "2026-03-17", short = false))
        assertEquals(listOf("health"), FolderShelfRules.home(listOf(locked), "2026-03-17", big = false).rows.map { it.id })
    }
}
