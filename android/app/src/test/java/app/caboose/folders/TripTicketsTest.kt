package app.caboose.folders

import app.caboose.ui.FolderWords
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** The four invented tickets in papers/ and the shared cases of tickets.json, which the iPhone reads too. */
class TripTicketsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/tickets.json")!!.readText()).jsonObject
    private val zone = ZoneId.of("Europe/Berlin")
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.obj(k: String) = this[k]!!.jsonObject
    private fun JsonObject.arr(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private val pairs = doc.arr("pairs")
    private val base = Instant.parse("2026-12-22T09:00:00Z").toEpochMilli()

    private fun paper(id: Long, text: String, at: Long) = FolderMail(
        id = id, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "$id.pdf", at = at,
        text = text, place = FolderMail.IN, paper = FolderMail.SHARED, byPerson = true, readAt = at, filesAt = at,
    )

    private fun plans(m: FolderMail, answer: JsonObject): List<FolderEntry> =
        FolderRead.parsed(answer.toString(), listOf(FolderRead.Piece(m, m.text)), zone)!!

    private fun terms(m: FolderMail, answer: JsonObject): List<FolderEntry> =
        TermsRead.parsed(answer.toString(), m.text, 1, m.id, m.at, zone)!!

    private data class PairState(
        val out: FolderMail, val back: FolderMail, val mails: List<FolderMail>,
        val entries: List<FolderEntry>, val state: FolderState, val terms: AgreementTerms.Result,
    )

    private fun pairState(pair: JsonObject, outAt: Long, backAt: Long, withEntries: Boolean = true, withTerms: Boolean = true): PairState {
        val out = paper(1, pair.s("outText"), outAt)
        val back = paper(2, pair.s("backText"), backAt)
        val mails = listOf(out, back)
        val all = ArrayList<FolderEntry>()
        if (withEntries) {
            all += plans(out, pair.obj("outRead"))
            all += plans(back, pair.obj("backRead"))
        }
        if (withTerms) {
            all += terms(out, pair.obj("outTerms"))
            all += terms(back, pair.obj("backTerms"))
        }
        val settled = FolderState.settle(all.mapIndexed { i, e -> e.copy(id = i + 1L) }, mails, zone)
        return PairState(out, back, mails, settled, FolderState(mails, settled, zone), AgreementTerms.of(settled, mails, zone))
    }

    private fun parsesAllWays(pair: JsonObject, build: (PairState) -> Unit) {
        val id = pair.s("id")
        for ((label, outAt, backAt) in listOf(Triple("together", base, base), Triple("out first", base, base + 1_000), Triple("back first", base + 1_000, base))) {
            val ps = pairState(pair, outAt, backAt)
            try { build(ps) } catch (e: AssertionError) { throw AssertionError("$id, $label: ${e.message}", e) }
        }
    }

    @Test fun eachPairInBothOrdersGivesEveryTrainAsItsOwnBookingAndTwoTicketCards() {
        for (pair in pairs) parsesAllWays(pair) { ps ->
            val id = pair.s("id")
            val trains = (pair.obj("outRead").arr("entries").map { it.s("number") } + pair.obj("backRead").arr("entries").map { it.s("number") }).sorted()
            assertEquals("$id: every train is a booking", trains, ps.state.plans.mapNotNull { Leg.of(it)?.number }.sorted())
            assertEquals("$id: the two ways out and back keep their own bookings", 4, ps.state.plans.size)

            val cards = pair.arr("cards")
            val tickets = ps.terms.agreements.filter { it.kind == "train" }
            assertEquals("$id: two ticket agreements", 2, tickets.size)
            val got = tickets.map { a -> TermsView.card(a, a.kind, LocalDate.parse("2026-12-22")) }.sortedBy { it.title }
            val want = cards.map { it.s("title") to it.s("id") }.sortedBy { it.first }
            assertEquals("$id: the cards are named from the paper", want, got.map { it.title to it.id })
            for ((w, card) in want.zip(got)) {
                val wantBinding = cards.first { it.s("title") == w.first }.s("binding")
                val binding = card.rows.firstOrNull { it.line.fact.topic == "rights.changes" }
                assertEquals("$id ${card.title}: time is the departure", wantBinding, binding?.value)
                val valid = card.rows.first { it.line.fact.topic == "dates_term" }
                val start = cards.first { it.s("title") == w.first }.s("valid")
                assertEquals("$id ${card.title}: validity from its own paper", start, valid.line.fact.detail["start"])
                assertEquals("$id ${card.title}: no conflict between the two tickets", emptyList<AgreementTerms.TermConflict>(), card.agreement.conflicts)
            }
            val open = ps.state.openSteps.map { it.words }
            assertTrue("$id: uncovered train is an open step: $open", open.any { "18:09" in it && "Tindvik" in it })
            assertTrue("$id: uncovered train back is an open step: $open", open.any { "09:33" in it && "Kornmark" in it })
        }
    }

    @Test fun wayOutTodayNextIsTheTrainNotTomorrowsCar() {
        val pair = pairs.first { it.s("id") == "early" }
        val out = paper(1, pair.s("outText"), base)
        val car = FolderMail(id = 2, folderId = 1, account = "", box = "all", uid = 1, sender = "desk@cars.example", subject = "Your rental",
            at = base + 5_000, text = "Pick up the rental car at Kestrel Cars, 4 Harbour Road on 10 February 2027 at 10:00.", place = FolderMail.IN, readAt = base)
        val all = plans(out, pair.obj("outRead")).mapIndexed { i, e -> e.copy(id = i + 1L) } + FolderEntry(
            id = 99, folderId = 1, kind = Leg.KIND, words = "Rental car", value = "2027-02-10T10:00",
            quote = "Pick up the rental car at Kestrel Cars, 4 Harbour Road on 10 February 2027 at 10:00.", sourceId = 2, at = base + 5_000,
            plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-1", from = Spot("Kestrel Cars", address = "4 Harbour Road"), end = "2027-02-10T18:00").text,
        )
        val mails = listOf(out, car)
        val state = FolderState(mails, FolderState.settle(all, mails, zone), zone)
        val trip = FolderTrip.of(state, zone, least = 1)
        assertNotNull(trip)
        val now = ZonedDateTime.of(2027, 2, 9, 8, 0, 0, 0, zone).toInstant()
        val next = trip!!.next(now)
        assertTrue("today's train is first: ${next.map { it.words }}", next.first().words.contains("Train ICE 9903"))
        assertEquals(LocalDate.of(2027, 2, 9), next.first().day)
        val day = trip.days.first { it.day == LocalDate.of(2027, 2, 9) }
        assertTrue("the train stands on its day", day.rows.any { it.stop.leg.number == "ICE 9903" })
    }

    @Test fun aFullDateElsewhereOnThePaperDecidesTheOrderOfDayAndMonth() {
        val found = FolderDates.find("09.02.2027 00:00 bis 10.02.2027 10:00, gilt am 09.02. ab 13:14")
        assertEquals(2, found.count { it.month == 2 && it.day == 9 })
        assertTrue("the full date settles 09.02.", found.filter { it.year == null }.none { it.unsure })
        val pair = pairs.first { it.s("id") == "early" }
        val out = paper(1, pair.s("outText"), base)
        val first = plans(out, pair.obj("outRead")).first()
        assertEquals("", first.doubt)
        assertEquals("2027-02-09T13:14", first.value)
    }

    @Test fun aColumnReadDirectTrainKeepsItsTime() {
        val c = doc.obj("column")
        val m = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Rail reservation.pdf",
            at = base, text = c.s("text"), place = FolderMail.IN, readAt = 1, paper = FolderMail.SHARED, byPerson = true, filesAt = 1)
        val e = FolderRead.parsed(c.obj("answer").toString(), listOf(FolderRead.Piece(m, m.text)), zone)!!.single()
        assertEquals(c.obj("expect").s("doubt"), e.doubt)
        assertEquals(c.obj("expect").s("start"), e.value)
        assertEquals(c.obj("expect").s("end"), Leg.of(e)!!.end)
    }

    @Test fun aDoubtfulTrainShowsAsDoubtfulInTheFolderAndInNext() {
        val table = "Harrowmere Hbf 17.12. ab 23:17 14 ICE 592\nBerlin Hbf 18.12. an 00:31 5"
        val m = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Rail reservation.pdf",
            at = base, text = table, place = FolderMail.IN, readAt = 1, paper = FolderMail.SHARED, byPerson = true, filesAt = 1)
        val raw = """{"entries":[{"mail":"1","kind":"plan","type":"train","start":"2026-12-18T00:31","until":"2026-12-18T00:31","from":"Harrowmere Hbf","to":"Berlin Hbf","number":"ICE 592","quote":"Harrowmere Hbf 17.12. ab 23:17 14 ICE 592","words":"Train"}]}"""
        val doubt = FolderRead.parsed(raw, listOf(FolderRead.Piece(m, m.text)), zone)!!.single()
        assertEquals(FolderEntry.COMPARE, doubt.doubt)
        val stay = FolderEntry(id = 10, folderId = 1, kind = Leg.KIND, words = "Hotel", value = "2026-12-17T15:00", quote = "Hotel",
            sourceId = 2, at = base, plan = Leg(type = Leg.STAY, name = "Hotel", from = Spot("Hotel", address = "1 Road, Berlin"), end = "2026-12-19T11:00").text)
        val mails = listOf(m, FolderMail(id = 2, folderId = 1, account = "", box = "all", uid = 1, sender = "h@hotel.example", subject = "Stay", at = base, text = "Hotel", place = FolderMail.IN, readAt = 1))
        val state = FolderState(mails, FolderState.settle(listOf(doubt.copy(id = 1), stay), mails, zone), zone)
        val trip = FolderTrip.of(state, zone, least = 1)!!
        assertTrue("the doubtful train is on the trip", trip.stops.any { it.leg.number == "ICE 592" && !it.entry.sure })
        val day = trip.days.first { it.day == LocalDate.of(2026, 12, 18) }
        assertTrue("the doubtful train stands on its day", day.rows.any { it.stop.leg.number == "ICE 592" })
        val next = trip.next(ZonedDateTime.of(2026, 12, 17, 20, 0, 0, 0, zone).toInstant())
        assertTrue("the doubtful train is in Next: ${next.map { it.words }}", next.any { it.words.contains("Train ICE 592") })
        val whole = FolderWhole(Folder(id = 1, name = "Trip", kind = Folder.TRIP, state = Folder.KEPT, createdAt = 1, checkedAt = 1), mails, state.plans + state.timeline.filter { !it.sure }, zone)
        val page = FolderAsk.page(whole, 8_000)
        assertTrue("the doubtful train is in the day lookup too", page.contains("ICE 592") && page.contains("NOT CONFIRMED"))
    }

    @Test fun unresolvedTrainWithDayAndTimeGetsOneHintedReadThenNotBookedYet() = runBlocking {
        val pair = pairs.first { it.s("id") == "early" }
        val dao = FakeFolders()
        val folder = dao.insert(Folder(name = "Trip", kind = Folder.TRIP, state = Folder.KEPT, createdAt = 1, checkedAt = 1))
        val now = base
        val paper = FolderPapers.added(folder, FolderMail.SHARED, "way-out.pdf", now, pair.s("outText"))
        val pid = dao.insertMail(paper)
        val reads = ArrayList<String>(); var termsAsked = 0
        val work = FolderWork(dao, { emptyList() }, {
            FolderModel(8_000) { system, user ->
                when {
                    system.startsWith("You read an agreement") -> { termsAsked++; pair.obj("outTerms").toString() }
                    system == FolderRead.entries("English") -> { reads += user; """{"entries":[]}""" }
                    else -> """{"entries":[]}"""
                }
            }
        }, { now }, zone, "English")
        work.read(folder)
        assertEquals("the terms reader ran", 1, termsAsked)
        assertEquals("one more reading with the day and time as hint", 2, reads.size)
        assertTrue("the hint names the day and time: ${reads.last()}", "13:14" in reads.last() && "2027-02-09" in reads.last())
        val state = FolderState(dao.mailsOnce(folder), dao.entriesOnce(folder), zone)
        val whole = FolderWhole(dao.one(folder)!!, dao.mailsOnce(folder), dao.entriesOnce(folder), zone)
        val page = FolderAsk.page(whole, 8_000)
        assertTrue("Not booked yet names the day and time: $page", page.contains(doc.obj("missing").s("line")))
        assertTrue("one reading only", reads.none { it == reads.last() && reads.count { r -> r == it } > 1 })
        work.read(folder)
        assertEquals("no second hinted reading", 2, reads.size)
        assertTrue(state.plans.isEmpty())
    }

    @Test fun uncoveredTrainKeepsItsLegAndIsAnOpenStepUntilCoveredOrDone() {
        val pair = pairs.first { it.s("id") == "late" }
        val out = paper(1, pair.s("outText"), base)
        val raw = plans(out, pair.obj("outRead")).mapIndexed { i, e -> e.copy(id = i + 1L) }
        val mails = listOf(out)
        val settled = FolderState.settle(raw, mails, zone)
        val state = FolderState(mails, settled, zone)
        val trip = FolderTrip.of(state, zone, least = 1)!!
        val now = ZonedDateTime.of(2027, 2, 22, 17, 55, 0, 0, zone).toInstant()
        val sentence = "This ticket does not cover the 18:09 train to Tindvik. You need another one."
        val next = trip.next(now)
        assertTrue("Next says it: ${next.map { it.words }}", next.first().words.contains(sentence))
        assertTrue("a full stop stands between the platform and the uncovered line: ${next.first().words}",
            next.first().words.contains("18:09. This ticket does not cover"))
        val step = state.openSteps.firstOrNull { "18:09" in it.words && "Tindvik" in it.words }
        assertNotNull("it is an open step before the trip: ${state.openSteps.map { it.words }}", step)
        assertEquals("the step is the person's", "person", step!!.who)

        val cover = FolderEntry(id = 100, folderId = 1, kind = Leg.KIND, words = "Train to Tindvik", value = "2027-02-22T18:09",
            quote = "Other ticket", sourceId = 9, at = base + 10_000,
            plan = Leg(type = Leg.TRAIN, number = "RE96", from = Spot("Nordhafen Hbf"), to = Spot("Tindvik"), end = "2027-02-22T20:47").text)
        val other = FolderMail(id = 9, folderId = 1, account = "", box = "all", uid = 1, sender = "rail@example", subject = "Another ticket", at = base + 10_000, text = "Other ticket", place = FolderMail.IN, readAt = 1)
        val covered = FolderState(mails + other, FolderState.settle(settled + cover, mails + other, zone), zone)
        assertTrue("a ticket for that part closes it", covered.openSteps.none { "18:09" in it.words })

        val done = FolderEntry(id = 101, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(step.words), quote = "Done",
            source = FolderEntry.SAID, sourceId = -99, at = base + 20_000, fix = FolderEntry.MINE, fixedAt = base + 20_000)
        val said = FolderState(mails, FolderState.settle(settled + done, mails, zone), zone)
        assertTrue("the person's word closes it too", said.openSteps.none { "18:09" in it.words })
        val saidTrip = FolderTrip.of(said, zone, least = 1)!!
        assertTrue("marking the cover step done clears the uncovered line on the day: ${saidTrip.stops.map { it.coverLine }}",
            saidTrip.stops.none { "18:09" in it.coverLine })
        val saidNext = saidTrip.next(now).map { it.words }
        assertTrue("marking the cover step done clears the uncovered line in Next: $saidNext",
            saidNext.none { "does not cover the 18:09" in it })
    }

    @Test fun onePickupCountsOnceInNext() {
        val mails = listOf(
            FolderMail(id = 1, folderId = 1, account = "", box = "all", uid = 1, sender = "a@cars.example", subject = "Rental", at = base, text = "Pick up at Kestrel Cars, 4 Harbour Road at 10:00.", place = FolderMail.IN, readAt = 1),
            FolderMail(id = 2, folderId = 1, account = "", box = "all", uid = 2, sender = "b@cars.example", subject = "Your car", at = base + 1_000, text = "Pick up at Kestrel Cars, 4 Harbour Road at 10:00.", place = FolderMail.IN, readAt = 1),
        )
        val leg = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-1", from = Spot("Kestrel Cars", address = "4 Harbour Road"), end = "2027-01-02T18:00").text
        val leg2 = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-2", from = Spot("Kestrel Cars", address = "4 Harbour Road"), end = "2027-01-02T18:00").text
        val entries = listOf(
            FolderEntry(id = 1, folderId = 1, kind = Leg.KIND, words = "Rental car", value = "2027-01-02T10:00", quote = "Pick up", sourceId = 1, at = base, plan = leg),
            FolderEntry(id = 2, folderId = 1, kind = Leg.KIND, words = "Rental car", value = "2027-01-02T10:00", quote = "Pick up", sourceId = 2, at = base + 1_000, plan = leg2),
        )
        val state = FolderState(mails, FolderState.settle(entries, mails, zone), zone)
        val trip = FolderTrip.of(state, zone, least = 1)!!
        val next = trip.next(ZonedDateTime.of(2027, 1, 2, 8, 0, 0, 0, zone).toInstant())
        assertEquals("the same pickup is one line in Next: ${next.map { it.words }}", 1, next.size)
        assertTrue(next.first().words.contains("Pick up"))
    }
}
