package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The round two faults of trip tickets: coverage, split and merge of ticket papers, doubts, hints and pickups. */
class TripFaultsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val doc = Json.parseToJsonElement(javaClass.getResource("/tickets.json")!!.readText()).jsonObject
    private val base = Instant.parse("2026-12-22T09:00:00Z").toEpochMilli()
    private val pairs = doc.getValue("pairs").jsonArray.map { it.jsonObject }

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.obj(k: String) = this[k]!!.jsonObject
    private fun JsonObject.arr(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.objOrNull(k: String) = this[k] as? JsonObject

    private fun paper(id: Long, text: String, at: Long) = FolderMail(
        id = id, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "$id.pdf", at = at,
        text = text, place = FolderMail.IN, paper = FolderMail.SHARED, byPerson = true, readAt = at, filesAt = at,
    )

    private fun plans(m: FolderMail, raw: String): List<FolderEntry> =
        FolderRead.parsed(raw, listOf(FolderRead.Piece(m, m.text)), zone)!!

    private fun terms(m: FolderMail, raw: String): List<FolderEntry> =
        TermsRead.parsed(raw, m.text, 1, m.id, m.at, zone)!!

    private fun numbered(entries: List<FolderEntry>): List<FolderEntry> =
        entries.mapIndexed { i, e -> e.copy(id = i + 1L) }

    private fun state(mails: List<FolderMail>, raw: List<FolderEntry>): FolderState =
        FolderState(mails, FolderState.settle(numbered(raw), mails, zone), zone)

    private fun pairEntries(pair: JsonObject, out: FolderMail, back: FolderMail): List<FolderEntry> =
        plans(out, pair.obj("outRead").toString()) + plans(back, pair.obj("backRead").toString()) +
            terms(out, pair.obj("outTerms").toString()) + terms(back, pair.obj("backTerms").toString())

    private fun term(
        id: Long, source: Long, at: Long, kind: String, agreement: String, topic: String, summary: String,
        effect: String = TermFact.BASE, detail: Map<String, String> = emptyMap(), parties: String = "Beispiel",
        quote: String = summary, fix: String = "", scope: String = TermFact.AGREEMENT, leg: String = "",
    ) = FolderEntry(
        id = id, folderId = 1, kind = TermFact.KIND, label = topic, words = topic, value = summary, quote = quote,
        sourceId = source, at = at, fix = fix,
        plan = TermFact(
            agreement_kind = kind, agreement_id = agreement, parties = parties, topic = topic, effect = effect,
            scope = scope, leg = leg, item = "", label = topic, summary = summary, detail = detail,
            quote = quote,
        ).text(),
    )

    private fun legEntry(id: Long, source: Long, at: Long, start: String, leg: Leg, doubt: String = "") = FolderEntry(
        id = id, folderId = 1, kind = Leg.KIND, words = leg.title(), value = start, quote = leg.title(), sourceId = source,
        at = at, doubt = doubt, plan = leg.text,
    )

    @Test fun hotelOrTypedEventOnTheTravelDayDoesNotCloseTheUncoveredTrainStep() {
        val pair = pairs.first { it.s("id") == "late" }
        val out = paper(1, pair.s("outText"), base)
        val mails = listOf(out)
        val raw = plans(out, pair.obj("outRead").toString()) + terms(out, pair.obj("outTerms").toString())
        val initial = state(mails, raw)
        assertTrue("uncovered train is an open step: ${initial.openSteps.map { it.words }}",
            initial.openSteps.any { "18:09" in it.words && "Tindvik" in it.words })

        val hotel = legEntry(500, 9, base + 1_000, "2027-02-22T15:00",
            Leg(type = Leg.STAY, name = "Hotel Fjord", end = "2027-02-23T10:00"))
        val event = legEntry(501, 9, base + 2_000, "2027-02-22T16:00",
            Leg(type = Leg.OTHER, name = "Pick up keys", end = ""))
        for ((label, cover) in listOf("hotel" to hotel, "typed event" to event)) {
            val after = state(mails, raw + cover)
            assertTrue("$label is no ticket for the 18:09 train: ${after.openSteps.map { it.words }}",
                after.openSteps.any { "18:09" in it.words && "Tindvik" in it.words })
        }
        // A transport booking at another station is no ticket for this part either.
        val elsewhere = legEntry(502, 9, base + 3_000, "2027-02-22T18:09",
            Leg(type = Leg.TRAIN, number = "RE1", from = Spot("Elsewhere"), to = Spot("Othertown"), end = "2027-02-22T19:00"))
        val wrong = state(mails, raw + elsewhere)
        assertTrue("another route is no cover", wrong.openSteps.any { "18:09" in it.words && "Tindvik" in it.words })
    }

    @Test fun uncoveredLineGoesAwayWhenAnotherTicketCoversItMergedOrNot() {
        val pair = pairs.first { it.s("id") == "late" }
        val out = paper(1, pair.s("outText"), base)
        val mails = listOf(out)
        val raw = plans(out, pair.obj("outRead").toString()) + terms(out, pair.obj("outTerms").toString())
        val now = ZonedDateTime.of(2027, 2, 22, 17, 55, 0, 0, zone).toInstant()
        fun check(label: String, booking: String, source: Long, clears: Boolean) {
            val cover = legEntry(600 + source, source, base + 10_000 + source, "2027-02-22T18:09",
                Leg(type = Leg.TRAIN, number = "RE96", booking = booking, from = Spot("Nordhafen Hbf", gate = "3"), to = Spot("Tindvik"), end = "2027-02-22T20:47"))
            val otherMail = FolderMail(id = source, folderId = 1, account = "", box = "all", uid = 1, sender = "rail@example",
                subject = "Another ticket", at = base + 10_000 + source, text = "Another ticket", place = FolderMail.IN, readAt = 1)
            val after = state(mails + otherMail, raw + cover)
            val trip = FolderTrip.of(after, zone, least = 1)!!
            val next = trip.next(now).map { it.words }
            val day = trip.days.filter { it.day == LocalDate.of(2027, 2, 22) }
                .flatMap { it.rows }.map { it.stop.coverLine }.filter { it.isNotEmpty() }
            if (clears) {
                assertTrue("$label closes the open step: ${after.openSteps.map { it.words }}",
                    after.openSteps.none { "18:09" in it.words })
                assertTrue("$label Next has no uncovered line: $next", next.none { "does not cover" in it })
                assertTrue("$label day rows keep no uncovered line: $day", day.isEmpty())
                assertTrue("$label stops keep no uncovered quote: ${trip.stops.map { it.coverLine }}", trip.stops.none { it.coverLine.isNotEmpty() })
            } else {
                assertTrue("$label keeps the open step: ${after.openSteps.map { it.words }}",
                    after.openSteps.any { "18:09" in it.words })
                assertTrue("$label keeps the uncovered line in Next: $next", next.any { "does not cover the 18:09" in it })
                assertTrue("$label keeps the uncovered line on the day: $day", day.any { "18:09" in it })
            }
        }
        check("different booking number", "OTHER-9001", 2, true)
        check("same booking number does not clear", "700100200400", 3, false)
    }

    @Test fun aNonTicketRenewalKeepsOneAgreementAndABeforeLine() {
        val entries = listOf(
            term(1, 1, 1_000, "gym", "GYM-1", "price", "39.90 EUR/month"),
            term(2, 1, 1_100, "gym", "GYM-1", "dates_term", "Jan 2027 to Jan 2028",
                detail = mapOf("start" to "2027-01-01", "end" to "2028-01-01")),
            term(3, 2, 2_000, "gym", "GYM-1", "price", "44.90 EUR/month", effect = TermFact.REPLACES),
            term(4, 2, 2_100, "gym", "GYM-1", "dates_term", "Feb 2027 to Feb 2028", effect = TermFact.REPLACES,
                detail = mapOf("start" to "2027-02-01", "end" to "2028-02-01")),
        )
        val result = AgreementTerms.of(entries, emptyList(), zone)
        val gym = result.agreements.filter { it.kind == "gym" }
        assertEquals("a renewal is one agreement: ${gym.map { it.key }}", 1, gym.size)
        val price = gym.single().effective.single { it.fact.topic == "price" }
        assertEquals("44.90 EUR/month", price.fact.summary)
        assertEquals("before", listOf("39.90 EUR/month"), price.before.map { it.fact.summary })
        val valid = gym.single().effective.single { it.fact.topic == "dates_term" }
        assertEquals("2027-02-01", valid.fact.detail["start"])
    }

    @Test fun aTicketReplacementPaperReachesTheTicketItReplaces() {
        val entries = listOf(
            term(1, 1, 1_000, "train", "T-1", "dates_term", "9 to 10 Feb",
                detail = mapOf("start" to "2027-02-09", "end" to "2027-02-10T10:00")),
            term(2, 1, 1_100, "train", "T-1", "plan_tier", "Sparpreis"),
            term(3, 2, 2_000, "train", "T-1", "dates_term", "1 to 2 Mar", effect = TermFact.REPLACES,
                detail = mapOf("start" to "2027-03-01", "end" to "2027-03-02T10:00")),
            term(4, 2, 2_100, "train", "T-1", "plan_tier", "Flex", effect = TermFact.REPLACES),
        )
        val result = AgreementTerms.of(entries, emptyList(), zone)
        val train = result.agreements.filter { it.kind == "train" }
        assertEquals("the replacement is the same ticket agreement: ${train.map { it.key }}", 1, train.size)
        assertEquals("2027-03-01", train.single().effective.single { it.fact.topic == "dates_term" }.fact.detail["start"])
        val tier = train.single().effective.single { it.fact.topic == "plan_tier" }
        assertEquals("Flex", tier.fact.summary)
        assertEquals(listOf("Sparpreis"), tier.before.map { it.fact.summary })
    }

    @Test fun aPartOfAJourneyAndADateWithOrWithoutTimeStillMerge() {
        val entries = listOf(
            term(1, 1, 1_000, "train", "T-2", "dates_term", "9 Feb",
                detail = mapOf("start" to "2027-02-09", "end" to "2027-02-10T10:00")),
            term(2, 1, 1_100, "train", "T-2", "plan_tier", "Sparpreis"),
            legEntry(3, 1, 1_200, "2027-02-09T13:14",
                Leg(type = Leg.TRAIN, number = "ICE 9903", booking = "T-2", from = Spot("Ammerfeld Hbf"), to = Spot("Nordhafen Hbf"), end = "2027-02-09T17:52")),
            term(4, 2, 2_000, "train", "T-2", "dates_term", "9 Feb",
                detail = mapOf("start" to "2027-02-09T00:00", "end" to "2027-02-10T10:00")),
            term(5, 2, 2_100, "train", "T-2", "allowance.bag_cabin", "1 bag"),
            legEntry(6, 2, 2_200, "2027-02-09T13:14",
                Leg(type = Leg.TRAIN, number = "ICE 9903", booking = "T-2", from = Spot("Ammerfeld Hbf"), to = Spot("Nordhafen Hbf"), end = "2027-02-09T17:52")),
            legEntry(7, 2, 2_300, "2027-02-09T18:09",
                Leg(type = Leg.TRAIN, number = "RE96", booking = "T-2", from = Spot("Nordhafen Hbf"), to = Spot("Tindvik"), end = "2027-02-09T20:47")),
        )
        val result = AgreementTerms.of(entries, emptyList(), zone)
        val train = result.agreements.filter { it.kind == "train" }
        assertEquals("a reservation for one leg is the same train agreement: ${train.map { it.key }}", 1, train.size)
        val topics = train.single().effective.map { it.fact.topic }.toSet()
        assertTrue("both papers' facts stay: $topics", topics.containsAll(listOf("plan_tier", "allowance.bag_cabin", "dates_term")))
    }

    @Test fun aTicketCardIsNamedFromItsValidityNotAMuchEarlierCancellationDeadline() {
        val entries = listOf(
            term(1, 1, 1_000, "train", "T-3", "plan_tier", "Sparpreis", detail = mapOf("direction" to "out")),
            term(2, 1, 1_100, "train", "T-3", "dates_term", "9 to 10 Feb",
                detail = mapOf("start" to "2027-02-09T00:00", "end" to "2027-02-10T10:00", "direction" to "out")),
            term(3, 1, 1_200, "train", "T-3", "rights.cancel_free", "Free cancellation until 1 Feb",
                detail = mapOf("until" to "2027-02-01T18:00", "direction" to "out")),
            legEntry(4, 1, 1_300, "2027-02-09T13:14",
                Leg(type = Leg.TRAIN, number = "ICE 9903", from = Spot("Ammerfeld Hbf"), to = Spot("Nordhafen Hbf"), end = "2027-02-09T17:52")),
        )
        val result = AgreementTerms.of(entries, emptyList(), zone)
        val card = result.agreements.single { it.kind == "train" }
        assertEquals("Way out, Tue 9 Feb", card.name)
    }

    @Test fun aCardIsNotCalledWayBackWithoutADirectionOnItsPaper() {
        val entries = listOf(
            term(1, 1, 1_000, "train", "T-4", "dates_term", "9 Feb", detail = mapOf("start" to "2027-02-09")),
            legEntry(2, 1, 1_100, "2027-02-09T09:00",
                Leg(type = Leg.TRAIN, number = "RE1", booking = "T-4", from = Spot("A"), to = Spot("B"), end = "2027-02-09T10:00")),
            term(3, 2, 2_000, "train", "T-4", "dates_term", "10 Feb", detail = mapOf("start" to "2027-02-10")),
            legEntry(4, 2, 2_100, "2027-02-10T09:00",
                Leg(type = Leg.TRAIN, number = "RE2", booking = "T-4", from = Spot("B"), to = Spot("C"), end = "2027-02-10T10:00")),
        )
        val result = AgreementTerms.of(entries, emptyList(), zone)
        val trains = result.agreements.filter { it.kind == "train" }
        assertEquals(2, trains.size)
        assertTrue("no direction means no Way back: ${trains.map { it.name }}", trains.none { "Way back" in it.name })
        assertTrue("no direction means no guessed way word: ${trains.map { it.name }}", trains.none { "Way out" in it.name })
    }

    @Test fun replacedAndDoubtfulBookingsCountAsReadWhenDecidingAMissingDeparture() {
        val terms = listOf(
            term(1, 1, 1_000, "train", "T-5", "rights.changes", "Fixed to ICE 9903",
                detail = mapOf("departs" to "2027-02-09T13:14")),
        )
        val result = AgreementTerms.of(terms, emptyList(), zone)
        val old = legEntry(10, 1, base, "2027-02-09T13:14",
            Leg(type = Leg.TRAIN, number = "ICE 9903", booking = "T-5", from = Spot("A"), to = Spot("B"), end = "2027-02-09T17:52"))
        val moved = legEntry(11, 1, base + 1_000, "2027-02-09T13:29",
            Leg(type = Leg.TRAIN, number = "ICE 9903", booking = "T-5", from = Spot("A"), to = Spot("B"), end = "2027-02-09T17:52"))
        val mail = FolderMail(id = 1, folderId = 1, account = "", box = "all", uid = 1, sender = "rail@example", subject = "Change",
            at = base + 1_000, text = "Change", place = FolderMail.IN, readAt = 1)
        val replaced = FolderState(listOf(mail), FolderState.settle(listOf(old, moved), listOf(mail), zone), zone)
        assertTrue("a replaced 13:14 was read: ${TripTickets.missing(result, replaced).map { it.day.toString() + " " + it.time }}",
            TripTickets.missing(result, replaced).isEmpty())
        val doubtful = legEntry(12, 1, base, "2027-02-09T13:14",
            Leg(type = Leg.TRAIN, number = "ICE 9903", booking = "T-5", from = Spot("A"), to = Spot("B"), end = "2027-02-09T17:52"), doubt = FolderEntry.COMPARE)
        val doubting = FolderState(listOf(mail), FolderState.settle(listOf(doubtful), listOf(mail), zone), zone)
        assertTrue("a doubtful 13:14 was read: ${TripTickets.missing(result, doubting).map { it.day.toString() + " " + it.time }}",
            TripTickets.missing(result, doubting).isEmpty())
    }

    @Test fun notBookedLineNamesTheKindOfTicket() {
        val cases = listOf("flight" to "flight", "bus" to "bus", "boat" to "boat", "train" to "train")
        for ((kind, noun) in cases) {
            val entries = listOf(term(1, 1, 1_000, kind, "K-1", "rights.changes", "Fixed departure",
                detail = mapOf("departs" to "2027-02-09T13:14")))
            val result = AgreementTerms.of(entries, emptyList(), zone)
            val mail = FolderMail(id = 1, folderId = 1, account = "", box = "all", uid = 1, sender = "rail@example", subject = "Ticket",
                at = base, text = "Ticket", place = FolderMail.IN, readAt = 1)
            val empty = FolderState(listOf(mail), emptyList(), zone)
            val missing = TripTickets.missing(result, empty)
            assertEquals("one missing $kind", 1, missing.size)
            assertEquals("Your ticket names 13:14 on Tue 9 Feb, but the $noun could not be read", TripTickets.line(missing.single()))
        }
    }

    private fun hintWork(answer: suspend (String, String) -> String, reads: MutableList<String>): Pair<FakeFolders, Pair<Long, FolderWork>> {
        val dao = FakeFolders()
        val folder = runBlocking { dao.insert(Folder(name = "Trip", kind = Folder.TRIP, state = Folder.KEPT, createdAt = 1, checkedAt = 1)) }
        val pair = pairs.first { it.s("id") == "early" }
        val text = pair.s("outText") + "\nTaxi at 09:00."
        val paper = FolderPapers.added(folder, FolderMail.SHARED, "way-out.pdf", base, text)
        val pid = runBlocking { dao.insertMail(paper) }
        val outTerms = pair.obj("outTerms").toString()
        val work = FolderWork(dao, { emptyList() }, {
            FolderModel(8_000) { system, user ->
                if (user.contains("09.02.") && !system.startsWith("You read an agreement")) reads += user
                when {
                    system.startsWith("You read an agreement") -> outTerms
                    system == FolderRead.entries("English") -> answer(system, user)
                    else -> """{"entries":[]}"""
                }
            }
        }, { base + 1_000 }, zone, "English")
        return dao to (folder to work)
    }

    @Test fun hintedReadKeepsOnlyBookingsAtTheHintedDayAndTimeAndTheirCoverStep() = runBlocking {
        val hinted = """{"entries":[
            {"mail":"1","kind":"plan","type":"train","start":"2027-02-09T13:14","until":"2027-02-09T17:52","from":"Ammerfeld Hbf","to":"Nordhafen Hbf","number":"ICE 9903","booking":"700100200300","words":"Train to Nordhafen Hbf","quote":"Ammerfeld Hbf 09.02. ab 13:14 4 ICE 9903","not_covered":true,"not_covered_quote":"Die Fahrkarte ist für diesen Abschnitt nicht gültig."},
            {"mail":"1","kind":"plan","type":"train","start":"2027-02-09T18:09","until":"2027-02-09T20:47","from":"Nordhafen Hbf","to":"Tindvik","number":"RE96","booking":"700100200300","words":"Train to Tindvik","quote":"Nordhafen Hbf 09.02. ab 18:09 3 RE96 (9263)"},
            {"mail":"1","kind":"step","who":"owner","words":"Bring photo ID","quote":"Ihre Fahrkarte ist nur gültig mit einem amtlichen Lichtbildausweis."}
        ]}"""
        val reads = ArrayList<String>()
        val (dao, fw) = hintWork({ _, user -> if ("Hint:" in user) hinted else """{"entries":[]}""" }, reads)
        val (folder, work) = fw
        work.read(folder)
        assertEquals("one more reading with the hint", 2, reads.size)
        val entries = dao.entriesOnce(folder)
        val bookings = entries.filter { it.kind == Leg.KIND }
        assertEquals("only the booking at the hinted day and time: ${bookings.map { it.value to Leg.of(it)?.number }}", 1, bookings.size)
        assertEquals("2027-02-09T13:14", bookings.single().value)
        val covers = entries.filter { it.kind == "step" && it.label == "cover" }
        assertEquals("its cover step stays: ${covers.map { it.words }}", 1, covers.size)
        val extra = entries.filter { it.kind == Leg.KIND || it.kind == "step" }
        assertTrue("no other steps or bookings are added: ${extra.map { it.kind to it.words }}",
            extra.all { it.kind == Leg.KIND || (it.kind == "step" && it.label == "cover") })
    }

    @Test fun aFailedHintedReadIsTriedAgainOnALaterRead() = runBlocking {
        val hinted = """{"entries":[
            {"mail":"1","kind":"plan","type":"train","start":"2027-02-09T13:14","until":"2027-02-09T17:52","from":"Ammerfeld Hbf","to":"Nordhafen Hbf","number":"ICE 9903","booking":"700100200300","words":"Train to Nordhafen Hbf","quote":"Ammerfeld Hbf 09.02. ab 13:14 4 ICE 9903"}
        ]}"""
        val reads = ArrayList<String>()
        var tries = 0
        val (dao, fw) = hintWork({ _, user ->
            if ("Hint:" in user) {
                tries++
                if (tries == 1) throw Exception("server down")
                return@hintWork hinted
            }
            """{"entries":[]}"""
        }, reads)
        val (folder, work) = fw
        work.read(folder)
        assertEquals("the first hinted read was tried", 1, tries)
        assertEquals("a failed hinted read leaves hintAt unset", 0L, dao.mailsOnce(folder).single().hintAt)
        work.read(folder)
        assertEquals("a later read tries the hint again", 2, tries)
        val bookings = dao.entriesOnce(folder).filter { it.kind == Leg.KIND }
        assertEquals("the retried read keeps the booking", 1, bookings.size)
        assertEquals("2027-02-09T13:14", bookings.single().value)
        assertTrue("a finished hinted read is marked", dao.mailsOnce(folder).single().hintAt > 0)
    }

    @Test fun aBookingAndAnOtherAppointmentForOnePickupCountOnceInNext() {
        val mails = listOf(
            FolderMail(id = 1, folderId = 1, account = "", box = "all", uid = 1, sender = "a@cars.example", subject = "Rental", at = base, text = "Pick up at Kestrel Cars, 4 Harbour Road at 10:00.", place = FolderMail.IN, readAt = 1),
            FolderMail(id = 2, folderId = 1, account = "", box = "all", uid = 2, sender = "b@cars.example", subject = "Pick up", at = base + 1_000, text = "Pick up at Kestrel Cars at 10:00.", place = FolderMail.IN, readAt = 1),
        )
        val car = legEntry(1, 1, base, "2027-01-02T10:00",
            Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-1", from = Spot("Kestrel Cars", address = "4 Harbour Road"), end = "2027-01-02T18:00"))
        // The appointment read as a plan of kind other names the company in leg.name and leaves from blank.
        val other = FolderEntry(id = 2, folderId = 1, kind = Leg.KIND, words = "Pick up the car", value = "2027-01-02T10:00",
            quote = "Pick up at Kestrel Cars at 10:00.", sourceId = 2, at = base + 1_000,
            plan = Leg(type = Leg.OTHER, name = "Kestrel Cars").text)
        val state = state(mails, listOf(car, other))
        val trip = FolderTrip.of(state, zone, least = 1)!!
        val next = trip.next(ZonedDateTime.of(2027, 1, 2, 8, 0, 0, 0, zone).toInstant())
        val pickupLines = next.count { it.words.contains("Pick up") }
        assertEquals("one pickup is one line in Next: ${next.map { it.words }}", 1, pickupLines)
        assertTrue(next.any { it.words.contains("Pick up") })
    }

    @Test fun twoOrderNumbersStayTwoTicketsAndACoveringTicketClearsTheUncoveredLine() {
        val pair = pairs.first { it.s("id") == "late" }
        val out = paper(1, pair.s("outText"), base)
        val back = paper(2, pair.s("backText"), base)
        val outRead = plans(out, pair.obj("outRead").toString())
        val backRead = plans(back, pair.obj("backRead").toString().replace("700100200400", "700100200499"))
        val outTerms = terms(out, pair.obj("outTerms").toString())
        val backTerms = terms(back, pair.obj("backTerms").toString().replace("700100200400", "700100200499"))
        val mails = listOf(out, back)
        val initialRaw = outRead + backRead + outTerms + backTerms
        val settled = FolderState.settle(numbered(initialRaw), mails, zone)
        val initial = FolderState(mails, settled, zone)
        assertEquals("four trains under two order numbers", 4, initial.plans.count { Leg.of(it)?.moves == true })
        val agreements = AgreementTerms.of(settled, mails, zone).agreements.filter { it.kind == "train" }
        assertEquals("two tickets under two order numbers: ${agreements.map { it.key }}", 2, agreements.size)
        assertEquals(listOf("Way back, Sat 27 Feb", "Way out, Mon 22 Feb"), agreements.map { it.name }.sorted())
        val cover = legEntry(900, 9, base + 10_000, "2027-02-22T18:09",
            Leg(type = Leg.TRAIN, number = "RE96", booking = "OTHER-9002", from = Spot("Nordhafen Hbf", gate = "3"), to = Spot("Tindvik"), end = "2027-02-22T20:47"))
        val coverMail = FolderMail(id = 9, folderId = 1, account = "", box = "all", uid = 9, sender = "rail@example", subject = "Another ticket",
            at = base + 10_000, text = "Another ticket", place = FolderMail.IN, readAt = 1)
        val after = state(mails + coverMail, initialRaw + cover)
        val trip = FolderTrip.of(after, zone, least = 1)!!
        val now = ZonedDateTime.of(2027, 2, 22, 17, 55, 0, 0, zone).toInstant()
        val next = trip.next(now).map { it.words }
        assertTrue("the covering ticket clears the old ticket's line: $next", next.none { "does not cover the 18:09" in it })
        val lines = trip.stops.map { it.coverLine }.filter { "18:09" in it } +
            trip.days.flatMap { it.rows }.map { it.stop.coverLine }.filter { "18:09" in it }
        assertTrue("no old 18:09 uncovered line stands on stops or days: $lines", lines.isEmpty())
        assertTrue("no old 18:09 stop keeps the uncovered quote: ${trip.stops.map { it.coverLine }}",
            trip.stops.filter { it.leg.number == "RE96" }.all { it.coverLine.isEmpty() })
    }

    @Test fun doubtfulBookingsStayOutOfTheTripRuleFrameAndReminders() = runBlocking {
        val mail = FolderMail(id = 1, folderId = 1, account = "", box = "all", uid = 1, sender = "rail@example", subject = "Ticket",
            at = base, text = "Ticket", place = FolderMail.IN, readAt = 1)
        val a = legEntry(1, 1, base, "2027-02-09T13:14",
            Leg(type = Leg.TRAIN, number = "ICE 9903", from = Spot("Ammerfeld Hbf"), to = Spot("Nordhafen Hbf"), end = "2027-02-09T17:52"), doubt = FolderEntry.COMPARE)
        val b = legEntry(2, 1, base + 1, "2027-02-09T18:09",
            Leg(type = Leg.TRAIN, number = "RE96", from = Spot("Nordhafen Hbf"), to = Spot("Tindvik"), end = "2027-02-09T20:47"), doubt = FolderEntry.COMPARE)
        val settled = FolderState.settle(listOf(a, b), listOf(mail), zone)
        val state = FolderState(listOf(mail), settled, zone)

        // The rule that makes a folder with two bookings a trip.
        val dao = FakeFolders()
        val folderId = dao.insert(Folder(name = "Two doubts", state = Folder.KEPT, createdAt = 1, checkedAt = 1))
        dao.insertMail(mail.copy(folderId = folderId))
        dao.insertEntries(listOf(a.copy(folderId = folderId), b.copy(folderId = folderId)))
        FolderWork(dao, { emptyList() }, { error("no model is asked") }, { base }, zone).trips(dao.keptOnce())
        assertEquals("two doubtful bookings do not make a trip folder", "", dao.one(folderId)?.kind)

        // The trip frame.
        assertNull("doubtful bookings make no frame", state.frame(TripData(), "", LocalDate.of(2027, 2, 9)))

        // The reminder the evening before.
        val remind = FolderRemind(state, FolderTold(), 1, ZonedDateTime.of(2027, 2, 8, 19, 0, 0, 0, zone))
        assertTrue("doubtful bookings make no reminder: ${remind.all.map { it.kind to it.about }}", remind.all.isEmpty() && remind.ahead.isEmpty())
    }

    @Test fun aReplacementWithSeveralMatchingJourneysStaysItsOwnCard() {
        val journey = mapOf("journey" to "Ammerfeld Hbf to Nordhafen Hbf")
        val entries = listOf(
            term(1, 1, 1_000, "train", "T-10", "dates_term", "9 Feb", detail = mapOf("start" to "2027-02-09", "end" to "2027-02-10T10:00") + journey),
            term(2, 1, 1_100, "train", "T-10", "plan_tier", "Sparpreis", detail = journey),
            term(3, 2, 2_000, "train", "T-10", "dates_term", "20 Feb", detail = mapOf("start" to "2027-02-20", "end" to "2027-02-21T10:00") + journey),
            term(4, 2, 2_100, "train", "T-10", "plan_tier", "Sparpreis", detail = journey),
            term(5, 3, 3_000, "train", "T-10", "dates_term", "1 Mar", effect = TermFact.REPLACES, detail = mapOf("start" to "2027-03-01", "end" to "2027-03-02T10:00") + journey),
            term(6, 3, 3_100, "train", "T-10", "plan_tier", "Flex", effect = TermFact.REPLACES, detail = journey),
        )
        val trains = AgreementTerms.of(entries, emptyList(), zone).agreements.filter { it.kind == "train" }
        assertEquals("a replacement that matches several cards joins none: ${trains.map { it.key }}", 3, trains.size)
    }

    @Test fun aReplacementTakesItsNewDayAndValidityAndALaterPaperJoinsIt() {
        val entries = listOf(
            term(1, 1, 1_000, "train", "T-11", "dates_term", "9 Feb", detail = mapOf("start" to "2027-02-09", "end" to "2027-02-10T10:00", "direction" to "out")),
            term(2, 1, 1_100, "train", "T-11", "plan_tier", "Sparpreis", detail = mapOf("direction" to "out")),
            term(3, 2, 2_000, "train", "T-11", "dates_term", "1 Mar", effect = TermFact.REPLACES, detail = mapOf("start" to "2027-03-01", "end" to "2027-03-02T10:00")),
            term(4, 2, 2_100, "train", "T-11", "plan_tier", "Flex", effect = TermFact.REPLACES),
            term(5, 3, 3_000, "train", "T-11", "dates_term", "1 Mar", detail = mapOf("start" to "2027-03-01", "end" to "2027-03-02T10:00")),
            term(6, 3, 3_100, "train", "T-11", "allowance.bag_cabin", "1 bag"),
        )
        val trains = AgreementTerms.of(entries, emptyList(), zone).agreements.filter { it.kind == "train" }
        assertEquals("a later paper for the new day joins the replaced card: ${trains.map { it.key }}", 1, trains.size)
        val card = trains.single()
        assertEquals("Way out, Mon 1 Mar", card.name)
        val valid = card.effective.single { it.fact.topic == "dates_term" }
        assertEquals("2027-03-01", valid.fact.detail["start"])
        assertEquals("2027-03-02T10:00", valid.fact.detail["end"])
        assertTrue("the later paper's fact is on the card", card.effective.any { it.fact.topic == "allowance.bag_cabin" })
    }

    @Test fun aStartAloneAgreesWithAStartAndEnd() {
        val journey = mapOf("journey" to "Ammerfeld Hbf to Nordhafen Hbf")
        val entries = listOf(
            term(1, 1, 1_000, "train", "J-1", "dates_term", "9 Feb", detail = mapOf("start" to "2027-02-09", "end" to "2027-02-10T10:00") + journey),
            term(2, 1, 1_100, "train", "J-1", "plan_tier", "Sparpreis"),
            term(3, 2, 2_000, "train", "J-1", "dates_term", "9 Feb", detail = mapOf("start" to "2027-02-09") + journey),
            term(4, 2, 2_100, "train", "J-1", "allowance.bag_cabin", "1 bag"),
        )
        val trains = AgreementTerms.of(entries, emptyList(), zone).agreements.filter { it.kind == "train" }
        assertEquals("a start alone agrees with start and end: ${trains.map { it.key }}", 1, trains.size)
    }

    @Test fun summariesAreNotComparedWhenNoDetailDatesAreGiven() {
        val journey = mapOf("journey" to "Ammerfeld Hbf to Nordhafen Hbf")
        val entries = listOf(
            term(1, 1, 1_000, "train", "J-2", "dates_term", "Valid 9 Feb", detail = journey),
            term(2, 1, 1_100, "train", "J-2", "plan_tier", "Sparpreis"),
            term(3, 2, 2_000, "train", "J-2", "dates_term", "9 Feb 2027", detail = journey),
            term(4, 2, 2_100, "train", "J-2", "allowance.bag_cabin", "1 bag"),
        )
        val trains = AgreementTerms.of(entries, emptyList(), zone).agreements.filter { it.kind == "train" }
        assertEquals("summary wording does not split one journey: ${trains.map { it.key }}", 1, trains.size)
    }

    @Test fun aJourneyGivenAsTextMatchesTheSameJourneyAsLegs() {
        val entries = listOf(
            term(1, 1, 1_000, "train", "J-3", "dates_term", "9 Feb",
                detail = mapOf("start" to "2027-02-09", "end" to "2027-02-10T10:00", "journey" to "Ammerfeld Hbf to Nordhafen Hbf")),
            term(2, 1, 1_100, "train", "J-3", "plan_tier", "Sparpreis"),
            legEntry(3, 2, 2_000, "2027-02-09T13:14",
                Leg(type = Leg.TRAIN, number = "ICE 9903", booking = "J-3", from = Spot("Ammerfeld Hbf"), to = Spot("Nordhafen Hbf"), end = "2027-02-09T17:52")),
            term(4, 2, 2_100, "train", "J-3", "dates_term", "9 Feb", detail = mapOf("start" to "2027-02-09", "end" to "2027-02-10T10:00")),
            term(5, 2, 2_200, "train", "J-3", "allowance.bag_cabin", "1 bag"),
        )
        val trains = AgreementTerms.of(entries, emptyList(), zone).agreements.filter { it.kind == "train" }
        assertEquals("a journey as text matches the same journey as legs: ${trains.map { it.key }}", 1, trains.size)
    }

    @Test fun sharedJourneyAndValidityCasesKeepTicketCardsRight() {
        val bad = ArrayList<String>()
        fun orders(xs: List<Int>): List<List<Int>> =
            if (xs.size <= 1) listOf(xs) else xs.flatMap { x -> orders(xs.filter { it != x }).map { listOf(x) + it } }
        for (c in doc.arr("joins")) {
            val raw = c.arr("entries")
            val sources = raw.map { it.s("source").toInt() }.distinct()
            val minAt = sources.associateWith { s -> raw.filter { it.s("source").toInt() == s }.minOf { it.s("at").toLong() } }
            val slots = minAt.values.sorted()
            val hasReplaces = raw.any { it.s("effect") == TermFact.REPLACES }
            val fixed = c["orders"]?.jsonArray?.map { o ->
                val obj = o.jsonObject
                val cancelledKeys = obj["cancelledKeys"]?.jsonArray?.map { it.jsonPrimitive.content }
                Triple(obj["papers"]!!.jsonArray.map { it.jsonPrimitive.int }, obj.s("cards").toInt(), cancelledKeys)
            }
            val runs = fixed ?: (if (sources.size <= 3 && !hasReplaces) orders(sources).map { Triple(it, c.s("cards").toInt(), null) }
                else listOf(Triple(sources, c.s("cards").toInt(), null)))
            for ((order, want, wantCancelledKeys) in runs) {
                val slotFor = HashMap<Int, Long>()
                order.forEachIndexed { slot, idx -> slotFor[idx] = slots[slot] }
                val entries = raw.map { e ->
                    val source = e.s("source").toInt()
                    val at = slotFor.getValue(source) + (e.s("at").toLong() - minAt.getValue(source))
                    val mapped = JsonObject(e + mapOf("at" to JsonPrimitive(at)))
                    if (mapped.s("kind") == "plan") {
                        legEntry(mapped.s("id").toLong(), source.toLong(), at, mapped.s("start"),
                            Leg(type = mapped.s("type").ifEmpty { Leg.TRAIN }, number = mapped.s("number"), booking = mapped.s("booking"),
                                from = Spot(mapped.s("from")), to = Spot(mapped.s("to")), end = mapped.s("end"),
                                cancelled = mapped["cancelled"]?.jsonPrimitive?.booleanOrNull == true))
                    } else {
                        val detail = mapped["detail"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
                        term(mapped.s("id").toLong(), source.toLong(), at, mapped.s("kind"), mapped.s("agreement"),
                            mapped.s("topic"), mapped.s("summary"), effect = mapped.s("effect").ifEmpty { TermFact.BASE },
                            detail = detail, fix = mapped.s("fix"), scope = mapped.s("scope").ifEmpty { TermFact.AGREEMENT },
                            leg = mapped.s("leg"))
                    }
                }
                val kinds = c["kinds"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet() ?: setOf("train")
                val cards = AgreementTerms.of(entries, emptyList(), zone).agreements.filter { it.kind in kinds }
                val label = if (runs.size > 1) "${c.s("id")} [${order.joinToString("")}]" else c.s("id")
                if (cards.size != want) bad += "$label: ${c.s("why")}: expected $want cards, got ${cards.size} ${cards.map { it.key }}"
                c["cancelled"]?.jsonPrimitive?.intOrNull?.let { wantCancelled ->
                    val cancelled = cards.count { it.cancelled }
                    if (cancelled != wantCancelled) bad += "$label: ${c.s("why")}: expected $wantCancelled cancelled, got $cancelled"
                }
                c["cancelledKeys"]?.jsonArray?.map { it.jsonPrimitive.content }?.let { wantKeys ->
                    val got = cards.filter { it.cancelled }.map { it.key }
                    if (got != wantKeys) bad += "$label: ${c.s("why")}: expected cancelled $wantKeys, got $got"
                }
                wantCancelledKeys?.let { wantKeys ->
                    val got = cards.filter { it.cancelled }.map { it.key }
                    if (got != wantKeys) bad += "$label: ${c.s("why")}: expected cancelled $wantKeys, got $got"
                }
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun aSameOrderMailDoesNotClearTheUncoveredStepOrLine() {
        val pair = pairs.first { it.s("id") == "late" }
        val out = paper(1, pair.s("outText"), base)
        val raw = plans(out, pair.obj("outRead").toString()) + terms(out, pair.obj("outTerms").toString())
        val mail = FolderMail(id = 2, folderId = 1, account = "", box = "all", uid = 2, sender = "rail@example", subject = "Your trip tomorrow",
            at = base + 5_000, text = "RE96 leaves at 18:09.", place = FolderMail.IN, readAt = 1)
        val same = legEntry(50, 2, base + 5_000, "2027-02-22T18:09",
            Leg(type = Leg.TRAIN, number = "RE96", booking = "700100200400", from = Spot("Nordhafen Hbf", gate = "3"), to = Spot("Tindvik"), end = "2027-02-22T20:47"))
        val after = state(listOf(out, mail), raw + same)
        assertTrue("a same-order mail keeps the uncovered step: ${after.openSteps.map { it.words }}",
            after.openSteps.any { "18:09" in it.words })
        val trip = FolderTrip.of(after, zone, least = 1)!!
        assertTrue("a same-order mail keeps the uncovered line", trip.stops.any { "18:09" in it.coverLine })
    }

    @Test fun aTicketAddedBeforeTheUncoveredLegStillCoversIt() {
        val pair = pairs.first { it.s("id") == "late" }
        val out = paper(1, pair.s("outText"), base)
        val raw = plans(out, pair.obj("outRead").toString()) + terms(out, pair.obj("outTerms").toString())
        val coverMail = FolderMail(id = 9, folderId = 1, account = "", box = "all", uid = 9, sender = "rail@example", subject = "RE96 ticket",
            at = base - 10_000, text = "RE96 ticket", place = FolderMail.IN, readAt = 1)
        val cover = legEntry(900, 9, base - 10_000, "2027-02-22T18:09",
            Leg(type = Leg.TRAIN, number = "RE96", from = Spot("Nordhafen Hbf", gate = "3"), to = Spot("Tindvik"), end = "2027-02-22T20:47"))
        val after = state(listOf(coverMail, out), raw + cover)
        assertTrue("a ticket added before covers the open step: ${after.openSteps.map { it.words }}",
            after.openSteps.none { "18:09" in it.words })
        val trip = FolderTrip.of(after, zone, least = 1)!!
        assertTrue("a ticket added before clears the uncovered line", trip.stops.none { "18:09" in it.coverLine })
    }

    @Test fun aCancelledTicketCoversNothing() {
        val pair = pairs.first { it.s("id") == "late" }
        val out = paper(1, pair.s("outText"), base)
        val raw = plans(out, pair.obj("outRead").toString()) + terms(out, pair.obj("outTerms").toString())
        val coverMail = FolderMail(id = 9, folderId = 1, account = "", box = "all", uid = 9, sender = "rail@example", subject = "Cancelled ticket",
            at = base + 10_000, text = "Cancelled ticket", place = FolderMail.IN, readAt = 1)
        val cover = legEntry(900, 9, base + 10_000, "2027-02-22T18:09",
            Leg(type = Leg.TRAIN, number = "RE96", booking = "OTHER-9001", from = Spot("Nordhafen Hbf", gate = "3"), to = Spot("Tindvik"), end = "2027-02-22T20:47", cancelled = true))
        val after = state(listOf(out, coverMail), raw + cover)
        assertTrue("a cancelled ticket does not close the uncovered step: ${after.openSteps.map { it.words }}",
            after.openSteps.any { "18:09" in it.words })
        val trip = FolderTrip.of(after, zone, least = 1)!!
        assertTrue("a cancelled ticket does not clear the uncovered line", trip.stops.any { "18:09" in it.coverLine })
    }

    @Test fun aDoubtfulTrainWithoutATimeIsReadAndKeptByTheHint() {
        val terms = listOf(term(1, 1, 1_000, "train", "T-20", "rights.changes", "Fixed departure", detail = mapOf("departs" to "2027-02-09T13:14")))
        val result = AgreementTerms.of(terms, emptyList(), zone)
        val mail = FolderMail(id = 1, folderId = 1, account = "", box = "all", uid = 1, sender = "rail@example", subject = "Ticket",
            at = base, text = "Ticket", place = FolderMail.IN, readAt = 1)
        val doubtful = legEntry(2, 1, base, "2027-02-09",
            Leg(type = Leg.TRAIN, number = "ICE 9903", booking = "T-20", from = Spot("A"), to = Spot("B"), end = "2027-02-09T17:52"), doubt = FolderEntry.COMPARE)
        val state = FolderState(listOf(mail), FolderState.settle(listOf(doubtful), listOf(mail), zone), zone)
        assertTrue("a doubtful day-only booking counts as read: ${TripTickets.missing(result, state).map { it.day.toString() + " " + it.time }}",
            TripTickets.missing(result, state).isEmpty())
        val hint = listOf(TripTickets.Missing(LocalDate.of(2027, 2, 9), LocalTime.of(13, 14), 1, "train"))
        assertEquals("the hinted read keeps a day-only doubtful booking", 1, TripTickets.onlyHint(listOf(doubtful), hint).size)
    }

    @Test fun aRemovedTrainIsNotReportedAsCouldNotBeRead() {
        val terms = listOf(term(1, 1, 1_000, "train", "T-21", "rights.changes", "Fixed departure", detail = mapOf("departs" to "2027-02-09T13:14")))
        val result = AgreementTerms.of(terms, emptyList(), zone)
        val mail = FolderMail(id = 1, folderId = 1, account = "", box = "all", uid = 1, sender = "rail@example", subject = "Ticket",
            at = base, text = "Ticket", place = FolderMail.IN, readAt = 1)
        val removed = legEntry(2, 1, base, "2027-02-09T13:14",
            Leg(type = Leg.TRAIN, number = "ICE 9903", booking = "T-21", from = Spot("A"), to = Spot("B"), end = "2027-02-09T17:52"))
            .copy(fix = FolderEntry.GONE, fixedAt = base + 1_000)
        val state = FolderState(listOf(mail), FolderState.settle(listOf(removed), listOf(mail), zone), zone)
        assertTrue("a train the person took out is not missing: ${TripTickets.missing(result, state).map { it.day.toString() + " " + it.time }}",
            TripTickets.missing(result, state).isEmpty())
    }

    @Test fun aColumnTableTimeWithoutARoleStaysDoubtful() {
        val text = "Harrowmere Hbf\nBerlin Hbf\n17.12.\n18.12.\n23:17\n00:31\n14\n5\nICE 592"
        val m = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Rail reservation.pdf",
            at = base, text = text, place = FolderMail.IN, readAt = 1, paper = FolderMail.SHARED, byPerson = true, filesAt = 1)
        val raw = """{"entries":[{"mail":"1","kind":"plan","type":"train","start":"2026-12-18T00:31","until":"2026-12-18T00:31","from":"Harrowmere Hbf","to":"Berlin Hbf","number":"ICE 592","words":"Train to Berlin Hbf","quote":"Harrowmere Hbf\nBerlin Hbf\n17.12.\n18.12.\n23:17\n00:31\n14\n5\nICE 592"}]}"""
        val e = FolderRead.parsed(raw, listOf(FolderRead.Piece(m, m.text)), zone)!!.single()
        assertEquals("a column time with no role beside it stays doubtful", FolderEntry.COMPARE, e.doubt)
    }

    @Test fun aHintedReadWhoseAnswerCannotBeParsedIsNotAskedAgain() = runBlocking {
        val reads = ArrayList<String>(); var hinted = 0
        val (dao, fw) = hintWork({ _, user ->
            if ("Hint:" in user) { hinted++; return@hintWork "not json" }
            """{"entries":[]}"""
        }, reads)
        val (folder, work) = fw
        work.read(folder)
        assertEquals("the ladder asks twice at most", 2, hinted)
        assertTrue("the paper is marked after an unparseable answer", dao.mailsOnce(folder).single().hintAt > 0)
        work.read(folder)
        assertEquals("a later read does not ask again", 2, hinted)
    }

    private class RecordingWeb : RentalBranch.Web {
        val asked = ArrayList<String>()
        override suspend fun search(q: String): List<RentalBranch.Hit> { asked += q; return emptyList() }
        override suspend fun page(url: String): String? = null
        override suspend fun ask(system: String, user: String): String? = null
        override suspend fun country(town: String): String? = null
        override suspend fun listings(q: String): List<RentalBranch.Listing> = emptyList()
        override suspend fun coords(address: String): Pair<Double, Double>? = null
    }

    @Test fun theDeskOfARentalToldInPartsIsLookedUpOnce() = runBlocking {
        val now = base; val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Car trip", state = Folder.KEPT, kind = Folder.TRIP, createdAt = now, checkedAt = now, said = Folder.NONE))
        fun mail(n: Long, at: Long) = FolderMail(folderId = fid, account = "1", box = "all", uid = n, sender = "desk@cars.example", senderName = "Kestrel Cars", subject = "Rental", at = at, text = "Your rental.", place = FolderMail.IN, readAt = at)
        val a = dao.insertMail(mail(1, now)); val b = dao.insertMail(mail(2, now + 1))
        // The reading of the newer part took the town for the company, so its plan is not shown as it is stored.
        dao.insertEntries(listOf(legEntry(1, a, now, "2027-03-18T10:00", Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Brightwater"), end = "2027-03-20T10:00")),
            legEntry(2, b, now + 1, "2027-03-18", Leg(type = Leg.CAR, name = "Brightwater", booking = "KC-88214", from = Spot("Brightwater")))).map { it.copy(folderId = fid) })
        val web = RecordingWeb(); val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { now }, zone, "English")
        w.branches(fid, web); w.branches(fid, web)
        assertEquals(1, web.asked.size)
    }

    @Test fun doubtfulBookingsStayOutOfBranchLookupAndCalendarExport() = runBlocking {
        val now = base
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Doubtful car trip", state = Folder.KEPT, kind = Folder.TRIP, createdAt = now, checkedAt = now, said = Folder.NONE))
        val mail = FolderMail(folderId = fid, account = "1", box = "all", uid = 1, sender = "desk@cars.example", senderName = "Kestrel Cars",
            subject = "Rental", at = now, text = "Pick up at Kestrel Cars, Brightwater.", place = FolderMail.IN, readAt = now)
        val mid = dao.insertMail(mail)
        val car = legEntry(1, mid, now, "2027-03-18T10:00",
            Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-1", from = Spot("Brightwater"), end = "2027-03-20T10:00"), doubt = FolderEntry.COMPARE).copy(folderId = fid)
        dao.insertEntries(listOf(car))
        val web = RecordingWeb()
        FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { now }, zone, "English").branches(fid, web)
        assertTrue("a doubtful rental is not looked up: ${web.asked}", web.asked.isEmpty())

        val sure = legEntry(2, mid, now, "2027-03-18T09:00",
            Leg(type = Leg.TRAIN, number = "ICE 100", booking = "B-1", from = Spot("A"), to = Spot("B"), end = "2027-03-18T12:00")).copy(folderId = fid)
        val doubtful = legEntry(3, mid, now + 1, "2027-03-18T13:00",
            Leg(type = Leg.TRAIN, number = "RE97", booking = "B-2", from = Spot("B"), to = Spot("C"), end = "2027-03-18T15:00"), doubt = FolderEntry.COMPARE).copy(folderId = fid)
        val stops = listOf(Stop(sure, Leg.of(sure)!!, sure.value), Stop(doubtful, Leg.of(doubtful)!!, doubtful.value))
        val events = TripEvents.call(stops)["events"]!!.jsonArray.map { it.jsonObject["title"]!!.jsonPrimitive.content }
        assertTrue("a doubtful booking is not in the calendar export: $events", events.size == 1 && events.none { "RE97" in it })
    }

    @Test fun confirmingADoubtfulUncoveredTrainAddsItsOpenStep() = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Doubtful uncovered", state = Folder.KEPT, createdAt = base, checkedAt = base, said = Folder.NONE))
        val mail = FolderMail(folderId = fid, account = "1", box = "all", uid = 1, sender = "rail@example", subject = "Ticket",
            at = base, text = "Ticket", place = FolderMail.IN, readAt = base)
        val mid = dao.insertMail(mail)
        val quote = "Die Fahrkarte ist für diesen Abschnitt nicht gültig."
        val leg = Leg(type = Leg.TRAIN, number = "RE96", booking = "T-30", from = Spot("Nordhafen Hbf", gate = "3"), to = Spot("Tindvik"), end = "2027-02-09T20:47", notCovered = true, coverQuote = quote)
        val id = dao.insertEntries(listOf(legEntry(1, mid, base, "2027-02-09T18:09", leg, doubt = FolderEntry.COMPARE).copy(folderId = fid))).single()
        val work = FolderWork(dao, { emptyList() }, { error("no model is asked") }, { base + 1_000 }, zone, "English")
        val kept = work.confirm(fid, id)
        val state = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone)
        assertTrue("confirming the doubtful uncovered train adds its open step: ${state.openSteps.map { it.words }}",
            state.openSteps.any { "18:09" in it.words && "Tindvik" in it.words })
        work.undoWas(fid, kept)
        assertEquals("Undo takes the step back as well", listOf(FolderEntry.COMPARE to false), dao.entriesOnce(fid).map { it.doubt to it.confirmed })
    }

    @Test fun twoOrderNumbersReadThroughFolderWorkGiveTwoCards() = runBlocking {
        val pair = pairs.first { it.s("id") == "late" }
        val dao = FakeFolders()
        val folder = dao.insert(Folder(name = "Trip two orders", kind = Folder.TRIP, state = Folder.KEPT, createdAt = base, checkedAt = base, said = Folder.NONE))
        val out = FolderPapers.added(folder, FolderMail.SHARED, "way-out-late.pdf", base, pair.s("outText"))
        val back = FolderPapers.added(folder, FolderMail.SHARED, "way-back-late.pdf", base + 1_000, pair.s("backText"))
        dao.insertMail(out); dao.insertMail(back)
        val backRead = pair.obj("backRead").toString().replace("700100200400", "700100200499")
        val backTerms = pair.obj("backTerms").toString().replace("700100200400", "700100200499")
        val outRead = pair.obj("outRead").toString(); val outTerms = pair.obj("outTerms").toString()
        val work = FolderWork(dao, { emptyList() }, {
            FolderModel(8_000) { system, user ->
                val isBack = "Rückfahrt" in user
                when {
                    system.startsWith("You read an agreement") -> if (isBack) backTerms else outTerms
                    system == FolderRead.entries("English") -> if (isBack) backRead else outRead
                    else -> """{"entries":[]}"""
                }
            }
        }, { base + 2_000 }, zone, "English")
        work.read(folder)
        val state = FolderState(dao.mailsOnce(folder), dao.entriesOnce(folder), zone)
        assertEquals("four trains under two order numbers read through FolderWork: ${state.plans.map { Leg.of(it)?.number }}",
            4, state.plans.count { Leg.of(it)?.moves == true })
        val agreements = AgreementTerms.of(dao.entriesOnce(folder), dao.mailsOnce(folder), zone).agreements.filter { it.kind == "train" }
        assertEquals("two tickets under two order numbers: ${agreements.map { it.key }}", 2, agreements.size)
        assertEquals(listOf("Way back, Sat 27 Feb", "Way out, Mon 22 Feb"), agreements.map { it.name }.sorted())
        val trip = FolderTrip.of(state, zone, least = 1)!!
        val next = trip.next(ZonedDateTime.of(2027, 2, 22, 17, 55, 0, 0, zone).toInstant()).map { it.words }
        assertTrue("the uncovered line has a full stop before the sentence: $next", next.any { "18:09. This ticket does not cover" in it })
    }

    private fun pairModel(pair: JsonObject, order: String = "700100200400"): (String, String) -> String {
        val backRead = pair.obj("backRead").toString().replace("700100200400", order)
        val backTerms = pair.obj("backTerms").toString().replace("700100200400", order)
        val outRead = pair.obj("outRead").toString(); val outTerms = pair.obj("outTerms").toString()
        return { system, user ->
            val isBack = "Rückfahrt" in user
            when {
                system.startsWith("You read an agreement") -> if (isBack) backTerms else outTerms
                system == FolderRead.entries("English") -> if (isBack) backRead else outRead
                else -> """{"entries":[]}"""
            }
        }
    }

    @Test fun oneTicketReadThenTheOtherAddedAndReadInBothOrders() = runBlocking {
        val pair = pairs.first { it.s("id") == "late" }
        for (outFirst in listOf(true, false)) {
            val dao = FakeFolders()
            val folder = dao.insert(Folder(name = "Trip order", kind = Folder.TRIP, state = Folder.KEPT, createdAt = base, checkedAt = base, said = Folder.NONE))
            val out = FolderPapers.added(folder, FolderMail.SHARED, "way-out-late.pdf", base, pair.s("outText"))
            val back = FolderPapers.added(folder, FolderMail.SHARED, "way-back-late.pdf", base + 1_000, pair.s("backText"))
            val answer = pairModel(pair)
            val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { system, user -> answer(system, user) } }, { base + 2_000 }, zone, "English")
            if (outFirst) { dao.insertMail(out); work.read(folder); dao.insertMail(back); work.read(folder) }
            else { dao.insertMail(back); work.read(folder); dao.insertMail(out); work.read(folder) }
            val state = FolderState(dao.mailsOnce(folder), dao.entriesOnce(folder), zone)
            assertEquals("outFirst=$outFirst: four trains: ${state.plans.map { Leg.of(it)?.number }}",
                4, state.plans.count { Leg.of(it)?.moves == true })
            val agreements = AgreementTerms.of(dao.entriesOnce(folder), dao.mailsOnce(folder), zone).agreements.filter { it.kind == "train" }
            assertEquals("outFirst=$outFirst: two cards: ${agreements.map { it.key }}", 2, agreements.size)
            assertEquals(listOf("Way back, Sat 27 Feb", "Way out, Mon 22 Feb"), agreements.map { it.name }.sorted())
            val trip = FolderTrip.of(state, zone, least = 1)!!
            val next = trip.next(ZonedDateTime.of(2027, 2, 22, 17, 55, 0, 0, zone).toInstant()).map { it.words }
            assertTrue("outFirst=$outFirst: uncovered line has a full stop: $next", next.any { "18:09. This ticket does not cover" in it })
        }
    }
}
