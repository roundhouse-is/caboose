package app.caboose.folders

import app.caboose.calendar.DayLookup
import app.caboose.calendar.MomentCard
import app.caboose.mail.MailData
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The cases in trip-numbers.json, which the iPhone app reads too. */
class TripNumbersTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/trip-numbers.json")!!.readText()).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private val zone = ZoneId.of("Europe/Berlin")
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun ms(day: String) = LocalDate.parse(day).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

    private fun mails(o: JsonObject) = o.l("mails").map { m ->
        FolderMail(id = m.s("id").toLong(), folderId = 1, account = "a", box = "INBOX", uid = m.s("id").toLong(), sender = m.s("sender"), senderName = m.s("name"), subject = "Booking", at = ms(m.s("at")), text = m.s("text"), messageId = m.s("mid"), refs = m.s("refs"), place = FolderMail.IN)
    }
    private fun at(mails: List<FolderMail>, o: JsonObject) = mails.first { it.id == o.s("mail").toLong() }.at
    private fun numbers(o: JsonObject, mails: List<FolderMail>) = o.l("numbers").map { n ->
        val day = n["day"]?.jsonPrimitive?.booleanOrNull
        FolderEntry(id = n.s("id").toLong(), folderId = 1, kind = n.s("kind"), label = n.s("label"), words = n.s("words"), value = n.s("value"), quote = n.s("value"), sourceId = n.s("mail").toLong(),
            at = at(mails, n), doubt = n.s("doubt"), plan = NumberFor(n.s("for"), day).text)
    }
    private fun rows(l: List<NumberLine>) = l.map { listOf(it.label, it.value, it.look.name.lowercase()) }
    private fun want(a: JsonArray?) = a.orEmpty().map { r -> r.jsonArray.map { it.jsonPrimitive.content } }

    private fun plans(t: JsonObject, mails: List<FolderMail>) = t.l("plans").map { p -> FolderEntry(id = p.s("id").toLong(), folderId = 1, kind = Leg.KIND, value = p.s("start"), quote = p.s("start"), sourceId = p.s("mail").toLong(), at = at(mails, p),
        plan = json.decodeFromJsonElement<Leg>(p["leg"]!!).text, fix = if (p["mine"] != null) FolderEntry.MINE else "", was = p.s("was"), place = p["place"]?.toString().orEmpty()) }

    private fun check(c: JsonObject, settled: Boolean): List<String> {
        val t = c["trip"]!!.jsonObject; val mails = mails(t); val wrong = ArrayList<String>()
        val read = plans(t, mails) + numbers(t, mails)
        val state = FolderState(mails, if (settled) FolderState.settle(read, mails, zone) else read, zone)
        val trip = FolderTrip.of(state, zone, least = 1)!!
        fun same(what: String, want: Any?, got: Any?) { if (want != got) wrong += "${c.s("id")} $what: want $want, got $got" }
        for (d in c.l("days")) {
            val today = d.s("today"); val n = TripNumbers.of(state, trip, LocalDate.parse(today))
            same("$today titles", d.l("groups").map { it.s("title") }, n.groups.map { it.title })
            d.l("groups").zip(n.groups).forEach { (w, g) ->
                same("$today ${g.title} line", w.s("line"), g.line)
                same("$today ${g.title} shown", want(w["shown"]?.jsonArray), rows(g.shown))
                same("$today ${g.title} rest", want(w["rest"]?.jsonArray), rows(g.rest))
                same("$today ${g.title} more", w.s("more"), g.more)
            }
            same("$today over", d["over"]!!.jsonArray.map { it.jsonPrimitive.content }, n.over.map { it.title })
            d["overRows"]?.jsonArray?.let { same("$today over rows", want(it), rows(n.over.flatMap { g -> g.shown + g.rest })) }
            val loose = d["loose"] as? JsonObject
            same("$today loose", want(loose?.get("rows")?.jsonArray), rows(n.loose?.let { it.shown + it.rest }.orEmpty()))
            same("$today loose title", if (loose == null) null else TripNumbers.LOOSE, n.loose?.title)
            same("$today loose line", loose?.s("line"), n.loose?.line)
            same("$today loose sources", loose?.get("sources")?.jsonArray.orEmpty().map { it.jsonPrimitive.content }, n.loose?.shown.orEmpty().map { it.names }.filter { it.isNotEmpty() })
        }
        return wrong
    }

    @Test fun eachDayShowsWhatTheCaseSays() { val wrong = check(doc, settled = false); assertTrue(wrong.joinToString("\n"), wrong.isEmpty()) }

    /** Stored entries as they are, so a folder that was read before comes out right without a new reading. */
    @Test fun aNumberStandsUnderTheCompanyThatSentIt() { val wrong = doc.l("cases").flatMap { check(it, settled = true) }; assertTrue(wrong.joinToString("\n"), wrong.isEmpty()) }

    /** What each part of a rental knows is on its card, whichever part came last. */
    @Test fun aJoinedRentalKeepsWhatEachPartKnows() {
        val wrong = ArrayList<String>(); assertTrue(doc.l("cards").isNotEmpty())
        for (c in doc.l("cards")) {
            val t = c["trip"]!!.jsonObject; val mails = mails(t); val stored = FolderState.settle(plans(t, mails), mails, zone); val state = FolderState(mails, stored, zone)
            val trip = FolderTrip.of(state, zone, least = 1)!!; val terms = AgreementTerms.of(state.given, mails, zone)
            c["day"]?.jsonObject?.let { w ->
                val f = Folder(id = 1, name = "Selvhaven", kind = Folder.TRIP, state = Folder.KEPT, createdAt = 1); val got = state.timeline.mapNotNull { DayLookup.entry(state, f, it) }
                fun seen(e: DayLookup.Entry) = listOf(e.words, e.value, e.end, e.booking, "${e.cancelled}")
                if (got.map(::seen) != listOf(listOf("words", "value", "end", "booking").map { w.s(it) } + "${"cancelled" in w}")) wrong += "${c.s("id")} day: ${got.map(::seen)}"
                val whole = FolderWhole(f, mails, stored, zone)
                for ((what, text) in listOf("card" to FolderAsk.card(whole, 4_000), "page" to FolderAsk.page(whole, 8_000))) if (got.none { it.shown in text } || "changed" !in w && ("No longer so" in text || "Last change" in text)) wrong += "${c.s("id")} chat $what: $text"
            }
            for (w in c.l("at")) {
                val now = LocalDateTime.parse(w.s("now")).atZone(zone); val card = MomentCard.of(trip, terms, now.toInstant(), now.toLocalDate())
                fun same(k: String, got: Any?) { if (w.s(k) != "$got") wrong += "${c.s("id")} ${w.s("now")} $k: want ${w.s(k)}, got $got" }
                if (card == null) { wrong += "${c.s("id")}: no card"; continue }
                same("title", card.title); same("time", card.time.orEmpty()); same("company", card.company); same("address", card.address); same("phone", card.phone)
                same("hours", card.hours); same("booking", card.booking); same("found", card.found); same("count", FolderShelfRules.todayCount(state, now.toLocalDate()))
                if (w["times"]!!.jsonArray.map { it.jsonPrimitive.content } != card.times) wrong += "${c.s("id")} times: ${card.times}"
                if (w["sources"]!!.jsonArray.map { it.jsonPrimitive.long }.toSet() != card.sources.toSet()) wrong += "${c.s("id")} sources: ${card.sources}"
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** A moved train whose mail has only the day of its arrival does not arrive at the old time. */
    @Test fun aMovedStartTakesTheOldArrivalAway() {
        val old = Leg(type = Leg.TRAIN, number = "RC 418", from = Spot("Selvhaven"), to = Spot("Velmora"), end = "2027-03-10T11:20"); val new = old.copy(end = "2027-03-10")
        assertEquals("2027-03-10", old.with(new, sameStart = false).end)
        assertEquals("2027-03-10T11:20", old.with(new, sameStart = true).end)
    }

    /** Cancellation sticks through RentalSame and FolderState for unedited entries, while Bookings.join and mine entries win. */
    @Test fun aCancelledRentalStaysCancelledExceptBookingsJoinAndMine() {
        val html = """<script type="application/ld+json">{"@context":"http://schema.org","@type":"RentalCarReservation","reservationStatus":"http://schema.org/ReservationConfirmed","reservationNumber":"KC-88214","pickupTime":"2027-03-10T09:30:00+01:00","dropoffTime":"2027-03-13T18:00:00+01:00","pickupLocation":{"@type":"Place","name":"Selvhaven"},"reservationFor":{"@type":"RentalCar","rentalCompany":{"@type":"Organization","name":"Kestrel Cars"}}}</script>"""
        val data = MailData.of(html)
        val m1 = FolderMail(id = 1, folderId = 1, account = "a", box = "INBOX", uid = 1, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "Booking", at = ms("2027-03-01"), text = "Pick-up 10 Mar 09:30, return 13 Mar 18:00", place = FolderMail.IN, data = data)
        val m2 = FolderMail(id = 2, folderId = 1, account = "a", box = "INBOX", uid = 2, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Cancelled", at = ms("2027-03-05"), text = "", place = FolderMail.IN)
        val m3 = FolderMail(id = 3, folderId = 1, account = "a", box = "INBOX", uid = 3, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Reminder", at = ms("2027-03-09"), text = "", place = FolderMail.IN)
        val wrong = FolderEntry(id = 10, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "wrong", sourceId = 1, at = m1.at,
            plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-88214", from = Spot("Selvhaven"), end = "2027-03-13T18:00", cancelled = true).text)
        assertFalse(Leg.of(Bookings.join(m1, listOf(wrong)).single())!!.cancelled)
        val e10 = FolderEntry(id = 10, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "book", sourceId = 1, at = m1.at, replacedBy = 12,
            plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-88214", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text)
        val e11 = FolderEntry(id = 11, folderId = 1, kind = Leg.KIND, value = "2027-03-10", quote = "cancel", sourceId = 2, at = m2.at, replacedBy = 12,
            plan = Leg(type = Leg.CAR, booking = "KC-88214", cancelled = true).text)
        val e12 = FolderEntry(id = 12, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "reminder", sourceId = 3, at = m3.at,
            plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-88214", from = Spot("Selvhaven")).text)
        val mails = listOf(m1, m2, m3)
        val autoState = FolderState(mails, listOf(e10, e11, e12), zone)
        val autoStop = FolderTrip.of(autoState, zone, least = 1)!!.stops.single()
        assertTrue(autoStop.leg.cancelled)
        assertTrue(Leg.of(autoState.whole(autoStop.entry))!!.cancelled)
        val mineState = FolderState(mails, listOf(e10, e11, e12.copy(fix = FolderEntry.MINE)), zone)
        val mineStop = FolderTrip.of(mineState, zone, least = 1)!!.stops.single()
        assertFalse(mineStop.leg.cancelled)
        assertFalse(Leg.of(mineState.whole(mineStop.entry))!!.cancelled)
        val trainOld = Leg(type = Leg.TRAIN, number = "RE 12", booking = "T-1", from = Spot("Selvhaven"), to = Spot("Velmora"), cancelled = true)
        assertFalse(trainOld.with(trainOld.copy(cancelled = false), sameStart = false).cancelled)
    }

    /** An extension keeps the original pick-up, records only the return change, and keeps both evidence quotes and sources. */
    @Test fun aRentalExtensionKeepsBothQuotesAndOriginalStart() {
        val mails = listOf(
            FolderMail(id = 1, folderId = 1, account = "a", box = "INBOX", uid = 1, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "Booking", at = ms("2027-03-01"), text = "", place = FolderMail.IN),
            FolderMail(id = 2, folderId = 1, account = "a", box = "INBOX", uid = 2, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Extension", at = ms("2027-03-12"), text = "", place = FolderMail.IN),
            FolderMail(id = 3, folderId = 1, account = "a", box = "INBOX", uid = 3, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Second extension", at = ms("2027-03-14"), text = "", place = FolderMail.IN),
        )
        val plans = listOf(
            FolderEntry(id = 10, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "Pick-up 10 Mar 09:30", sourceId = 1, at = mails[0].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-88214", from = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven"), end = "2027-03-13T18:00").text),
            FolderEntry(id = 11, folderId = 1, kind = Leg.KIND, value = "2027-03-13T18:00", quote = "Extended to 16 Mar 18:00", sourceId = 2, at = mails[1].at,
                plan = Leg(type = Leg.CAR, booking = "KC-88214", from = Spot("Selvhaven"), end = "2027-03-16T18:00").text),
            FolderEntry(id = 12, folderId = 1, kind = Leg.KIND, value = "2027-03-16T18:00", quote = "Extended to 19 Mar 10:00", sourceId = 3, at = mails[2].at,
                plan = Leg(type = Leg.CAR, booking = "KC-88214", from = Spot("Selvhaven"), end = "2027-03-19T10:00").text),
        )
        val state = FolderState(mails, FolderState.settle(plans.reversed(), mails, zone), zone)
        val stop = FolderTrip.of(state, zone, least = 1)!!.stops.single()
        assertEquals("2027-03-10T09:30", stop.start)
        assertEquals("", stop.before)
        assertEquals("2027-03-19T10:00", stop.leg.end)
        assertEquals("2027-03-16T18:00", stop.endBefore)
        assertEquals(listOf("Pick-up 10 Mar 09:30", "Extended to 16 Mar 18:00", "Extended to 19 Mar 10:00"), state.chain(stop.entry).map { it.quote })
        assertEquals(setOf(1L, 2L, 3L), state.chain(stop.entry).map { it.sourceId }.toSet())
    }

    /** An unnumbered reminder goes to the active replacement booking instead of being cancelled by an earlier booking. */
    @Test fun anUnnumberedReminderStaysLiveWithAnActiveReplacementRental() {
        val mails = listOf(
            FolderMail(id = 1, folderId = 1, account = "a", box = "INBOX", uid = 1, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "Booking", at = ms("2027-03-01"), text = "", place = FolderMail.IN),
            FolderMail(id = 2, folderId = 1, account = "a", box = "INBOX", uid = 2, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Cancelled", at = ms("2027-03-05"), text = "", place = FolderMail.IN),
            FolderMail(id = 3, folderId = 1, account = "a", box = "INBOX", uid = 3, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "New booking", at = ms("2027-03-06"), text = "", place = FolderMail.IN),
            FolderMail(id = 4, folderId = 1, account = "a", box = "INBOX", uid = 4, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Reminder", at = ms("2027-03-09"), text = "", place = FolderMail.IN),
        )
        val plans = listOf(
            FolderEntry(id = 10, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "old", sourceId = 1, at = mails[0].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-88214", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text),
            FolderEntry(id = 11, folderId = 1, kind = Leg.KIND, value = "2027-03-10", quote = "cancel", sourceId = 2, at = mails[1].at,
                plan = Leg(type = Leg.CAR, booking = "KC-88214", cancelled = true).text),
            FolderEntry(id = 12, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "new", sourceId = 3, at = mails[2].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-99001", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text),
            FolderEntry(id = 13, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "reminder", sourceId = 4, at = mails[3].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Selvhaven")).text),
        )
        val state = FolderState(mails, FolderState.settle(plans, mails, zone), zone)
        val stops = FolderTrip.of(state, zone, least = 1)!!.stops
        assertEquals(2, stops.size)
        assertTrue(stops.first { it.leg.booking == "KC-88214" }.leg.cancelled)
        assertFalse(stops.first { it.leg.booking == "KC-99001" }.leg.cancelled)
    }

    /** An extended active replacement keeps its unnumbered pick-up reminder live instead of cancelling it into an earlier booking. */
    @Test fun anExtendedReplacementRentalKeepsItsPickupReminderLive() {
        val mails = listOf(
            FolderMail(id = 1, folderId = 1, account = "a", box = "INBOX", uid = 1, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "Booking", at = ms("2027-03-01"), text = "", place = FolderMail.IN),
            FolderMail(id = 2, folderId = 1, account = "a", box = "INBOX", uid = 2, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Cancelled", at = ms("2027-03-05"), text = "", place = FolderMail.IN),
            FolderMail(id = 3, folderId = 1, account = "a", box = "INBOX", uid = 3, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "New booking", at = ms("2027-03-06"), text = "", place = FolderMail.IN),
            FolderMail(id = 4, folderId = 1, account = "a", box = "INBOX", uid = 4, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Extension", at = ms("2027-03-08"), text = "", place = FolderMail.IN),
            FolderMail(id = 5, folderId = 1, account = "a", box = "INBOX", uid = 5, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Reminder", at = ms("2027-03-09"), text = "", place = FolderMail.IN),
        )
        val plans = listOf(
            FolderEntry(id = 10, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "old", sourceId = 1, at = mails[0].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-88214", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text),
            FolderEntry(id = 11, folderId = 1, kind = Leg.KIND, value = "2027-03-10", quote = "cancel", sourceId = 2, at = mails[1].at,
                plan = Leg(type = Leg.CAR, booking = "KC-88214", cancelled = true).text),
            FolderEntry(id = 12, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "new", sourceId = 3, at = mails[2].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-99001", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text),
            FolderEntry(id = 13, folderId = 1, kind = Leg.KIND, value = "2027-03-13T18:00", quote = "ext", sourceId = 4, at = mails[3].at,
                plan = Leg(type = Leg.CAR, booking = "KC-99001", from = Spot("Selvhaven"), end = "2027-03-16T18:00").text),
            FolderEntry(id = 14, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "reminder", sourceId = 5, at = mails[4].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Selvhaven")).text),
        )
        val state = FolderState(mails, FolderState.settle(plans, mails, zone), zone)
        val stops = FolderTrip.of(state, zone, least = 1)!!.stops
        assertEquals(2, stops.size)
        assertTrue(stops.first { it.leg.booking == "KC-88214" }.leg.cancelled)
        val live = stops.first { it.leg.booking == "KC-99001" }
        assertFalse(live.leg.cancelled)
        assertEquals("2027-03-10T09:30", live.start)
        assertEquals("2027-03-16T18:00", live.leg.end)
    }

    /** An unnumbered return reminder stays live for a folded active replacement, while another company does not block it. */
    @Test fun aReturnReminderStaysLiveWithAnActiveReplacementRental() {
        val mails = listOf(
            FolderMail(id = 1, folderId = 1, account = "a", box = "INBOX", uid = 1, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "Booking", at = ms("2027-03-01"), text = "", place = FolderMail.IN),
            FolderMail(id = 2, folderId = 1, account = "a", box = "INBOX", uid = 2, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Cancelled", at = ms("2027-03-05"), text = "", place = FolderMail.IN),
            FolderMail(id = 3, folderId = 1, account = "a", box = "INBOX", uid = 3, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "New booking", at = ms("2027-03-06"), text = "", place = FolderMail.IN),
            FolderMail(id = 4, folderId = 1, account = "a", box = "INBOX", uid = 4, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Contract", at = ms("2027-03-07"), text = "", place = FolderMail.IN),
            FolderMail(id = 5, folderId = 1, account = "a", box = "INBOX", uid = 5, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Return reminder", at = ms("2027-03-09"), text = "", place = FolderMail.IN),
        )
        val plans = listOf(
            FolderEntry(id = 10, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "old", sourceId = 1, at = mails[0].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-88214", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text),
            FolderEntry(id = 11, folderId = 1, kind = Leg.KIND, value = "2027-03-10", quote = "cancel", sourceId = 2, at = mails[1].at,
                plan = Leg(type = Leg.CAR, booking = "KC-88214", cancelled = true).text),
            FolderEntry(id = 12, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "new", sourceId = 3, at = mails[2].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-99001", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text),
            FolderEntry(id = 13, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "head", sourceId = 4, at = mails[3].at,
                plan = Leg(type = Leg.CAR, booking = "KC-99001", from = Spot("Selvhaven")).text),
            FolderEntry(id = 14, folderId = 1, kind = Leg.KIND, value = "2027-03-13", quote = "return", sourceId = 5, at = mails[4].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Selvhaven")).text),
        )
        val state = FolderState(mails, FolderState.settle(plans, mails, zone), zone)
        val stops = FolderTrip.of(state, zone, least = 1)!!.stops
        assertEquals(2, stops.size)
        assertTrue(stops.first { it.leg.booking == "KC-88214" }.leg.cancelled)
        assertFalse(stops.first { it.leg.booking == "KC-99001" }.leg.cancelled)
        val otherMails = listOf(
            mails[0], mails[1],
            FolderMail(id = 3, folderId = 1, account = "a", box = "INBOX", uid = 3, sender = "bookings@lindauto.example", senderName = "Lindauto", subject = "New booking", at = ms("2027-03-06"), text = "", place = FolderMail.IN),
            mails[4],
        )
        val otherPlans = listOf(
            plans[0], plans[1],
            FolderEntry(id = 12, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "other", sourceId = 3, at = otherMails[2].at,
                plan = Leg(type = Leg.CAR, name = "Lindauto", booking = "LA-55102", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text),
            plans[4],
        )
        val otherState = FolderState(otherMails, FolderState.settle(otherPlans, otherMails, zone), zone)
        val otherStops = FolderTrip.of(otherState, zone, least = 1)!!.stops
        assertEquals(2, otherStops.size)
        val cancelled = otherStops.first { it.leg.booking == "KC-88214" }
        assertTrue(cancelled.leg.cancelled)
        assertEquals("2027-03-10T09:30", cancelled.start)
        assertEquals("2027-03-13T18:00", cancelled.leg.end)
        assertFalse(otherStops.first { it.leg.booking == "LA-55102" }.leg.cancelled)
    }

    /** An earlier bare reminder still attaches after a later numbered reminder closes a company-cancelled two-part rental. */
    @Test fun anEarlierBareReminderAttachesAfterNumberedReminder() {
        val mails = listOf(
            FolderMail(id = 1, folderId = 1, account = "a", box = "INBOX", uid = 1, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "Booking", at = ms("2027-03-01"), text = "", place = FolderMail.IN),
            FolderMail(id = 2, folderId = 1, account = "a", box = "INBOX", uid = 2, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Contract", at = ms("2027-03-02"), text = "", place = FolderMail.IN),
            FolderMail(id = 3, folderId = 1, account = "a", box = "INBOX", uid = 3, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Cancelled", at = ms("2027-03-08"), text = "", place = FolderMail.IN),
            FolderMail(id = 4, folderId = 1, account = "a", box = "INBOX", uid = 4, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Reminder", at = ms("2027-03-08") + 6 * 3_600_000L, text = "", place = FolderMail.IN),
            FolderMail(id = 5, folderId = 1, account = "a", box = "INBOX", uid = 5, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Numbered reminder", at = ms("2027-03-09"), text = "", place = FolderMail.IN),
        )
        val plans = listOf(
            FolderEntry(id = 10, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "booking", sourceId = 1, at = mails[0].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text),
            FolderEntry(id = 11, folderId = 1, kind = Leg.KIND, value = "2027-03-10", quote = "contract", sourceId = 2, at = mails[1].at,
                plan = Leg(type = Leg.CAR, booking = "KC-88214", from = Spot("Selvhaven")).text),
            FolderEntry(id = 12, folderId = 1, kind = Leg.KIND, value = "2027-03-10", quote = "cancel", sourceId = 3, at = mails[2].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", cancelled = true).text),
            FolderEntry(id = 13, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "bare", sourceId = 4, at = mails[3].at,
                plan = Leg(type = Leg.CAR, from = Spot("Selvhaven")).text),
            FolderEntry(id = 14, folderId = 1, kind = Leg.KIND, value = "2027-03-10", quote = "numbered", sourceId = 5, at = mails[4].at,
                plan = Leg(type = Leg.CAR, booking = "KC-88214", from = Spot("Selvhaven")).text),
        )
        val state = FolderState(mails, FolderState.settle(plans, mails, zone), zone)
        val stop = FolderTrip.of(state, zone, least = 1)!!.stops.single()
        assertTrue(stop.leg.cancelled)
        assertEquals("KC-88214", stop.leg.booking)
        assertEquals("2027-03-10T09:30", stop.start)
        assertEquals("2027-03-13T18:00", stop.leg.end)
    }

    /** A post-return invoice dated on the day it was sent does not extend the rental return date. */
    @Test fun aPostReturnInvoiceDoesNotExtendTheReturn() {
        val mails = listOf(
            FolderMail(id = 1, folderId = 1, account = "a", box = "INBOX", uid = 1, sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "Booking", at = ms("2027-03-01"), text = "", place = FolderMail.IN),
            FolderMail(id = 2, folderId = 1, account = "a", box = "INBOX", uid = 2, sender = "service@kestrel-cars.example", senderName = "Rental team", subject = "Invoice", at = ms("2027-03-15"), text = "", place = FolderMail.IN),
        )
        val plans = listOf(
            FolderEntry(id = 10, folderId = 1, kind = Leg.KIND, value = "2027-03-10T09:30", quote = "booking", sourceId = 1, at = mails[0].at,
                plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-88214", from = Spot("Selvhaven"), end = "2027-03-13T18:00").text),
            FolderEntry(id = 11, folderId = 1, kind = Leg.KIND, value = "2027-03-15", quote = "invoice", sourceId = 2, at = mails[1].at,
                plan = Leg(type = Leg.CAR, booking = "KC-88214", from = Spot("Selvhaven")).text),
        )
        val state = FolderState(mails, FolderState.settle(plans, mails, zone), zone)
        val stop = FolderTrip.of(state, zone, least = 1)!!.stops.single()
        assertEquals("", stop.leg.end)
    }

    /** One rental told by two mails is one row, so Take it out takes both parts and Undo brings both back. */
    @Test fun aJoinedRentalIsTakenOutWhole() = kotlinx.coroutines.runBlocking {
        val t = doc.l("cases").first { it.s("id") == "the-rental-is-over" }["trip"]!!.jsonObject; val mails = mails(t)
        for (id in listOf(10L, 11L)) {
            val dao = FakeFolders(); dao.insert(Folder(id = 1, name = "Selvhaven", state = Folder.KEPT, createdAt = 1, checkedAt = 1, said = Folder.NONE)); dao.insertMails(mails)
            dao.insertEntries(t.l("plans").map { p -> FolderEntry(id = p.s("id").toLong(), folderId = 1, kind = Leg.KIND, value = p.s("start"), quote = p.s("start"), sourceId = p.s("mail").toLong(), at = at(mails, p), plan = json.decodeFromJsonElement<Leg>(p["leg"]!!).text) })
            val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { ms("2027-03-12") }, zone)
            suspend fun shown() = FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone).planEntries.map { it.id }.sorted()
            assertEquals(listOf(11L, 12L), shown())
            val old = w.takeOut(1, id)
            assertEquals(id, old.first().id); assertEquals(setOf(10L, 11L), old.map { it.id }.toSet())
            assertEquals("the other part does not come back", listOf(12L), shown())
            w.undo(1, entries = old)
            assertEquals(listOf(11L, 12L), shown())
            assertEquals(listOf(12L), w.takeOut(1, 12).map { it.id })
        }
    }

    @Test fun aNumberJoinsTheBookingItNames() {
        val f = doc["for"]!!.jsonObject
        val legs = f.l("bookings").map { Leg(Leg.TRAIN, number = it.s("number"), booking = it.s("booking")) }
        for (c in f.l("cases")) assertEquals(c.s("for"), c["joins"]?.jsonPrimitive?.intOrNull, TripNumbers.joins(c.s("for"), legs))
    }

    @Test fun anOrderNumberHasToLookLikeOne() {
        val got = doc.l("shapes").map { it.s("value") to NumberShape.of(it.s("value")).name.lowercase() }
        assertEquals(doc.l("shapes").map { it.s("value") to it.s("is") }, got)
        assertEquals("four letters and two digits are no order for sure", NumberShape.DOUBT, NumberShape.of("FLEX25", booking = false))
        assertEquals("six capitals are a booking of an airline, and no order", NumberShape.DOUBT, NumberShape.of("QKZRTM", booking = false))
    }

    @Test fun theDecisionModelSaysWhatIsNeededOnTheDay() {
        val n = doc["need"]!!.jsonObject
        assertEquals(n.s("question"), TripNumbers.NEED)
        assertEquals(n["enough"]!!.jsonPrimitive.double, TripNumbers.NEED_ENOUGH, 0.0)
        for (a in n.l("answers")) assertEquals(a.toString(), a["day"]?.jsonPrimitive?.booleanOrNull, TripNumbers.needed(a["p"]?.jsonPrimitive?.doubleOrNull))
    }

    @Test fun anotherFolderHasOneGroupWithMoreAfterThree() {
        val p = doc["plain"]!!.jsonObject; val mails = mails(p)
        val numbers = numbers(p, mails)
        val g = TripNumbers.plain(FolderState(mails, numbers, zone), numbers)
        assertEquals(want(p["shown"]?.jsonArray), rows(g.shown))
        assertEquals(want(p["rest"]?.jsonArray), rows(g.rest))
        assertEquals(p.s("more"), g.more)
    }

    @Test fun theQuestionIsAskedAtReadingForAnOtherNumberOfABooking() = kotlinx.coroutines.runBlocking {
        val plan = FolderEntry(id = 1, kind = Leg.KIND, value = "2027-01-08T12:30", quote = "q", sourceId = 7, plan = Leg(Leg.CAR, name = "Kestrel Cars", booking = "1210 5583").text)
        val code = FolderEntry(id = 2, kind = "number", label = "other", words = "Key box code", value = "4471", quote = "The key box code is 4471.", sourceId = 7)
        val booking = FolderEntry(id = 3, kind = "number", label = "booking", value = "1210 5583", quote = "q", sourceId = 7)
        val asked = ArrayList<JsonObject>()
        val out = TripNumbers.asked(listOf(plan, code, booking)) { asked += it; 0.8 }
        assertEquals(listOf("4471"), asked.map { it["number"]?.jsonPrimitive?.content })
        assertEquals(true, NumberFor.of(out[1]).day)
        assertEquals(NumberFor(), NumberFor.of(out[2]))
        assertNull("no answer", NumberFor.of(TripNumbers.asked(listOf(plan, code)) { null }[1]).day)
        val loose = code.copy(sourceId = 8)
        assertEquals("no booking in its mail", listOf(plan, loose), TripNumbers.asked(listOf(plan, loose)) { error("not asked") })
    }

    @Test fun whatTheReadingSaidOfANumberIsKeptAsText() {
        val n = NumberFor("IC 2417", true)
        assertEquals("""{"for":"IC 2417","day":true}""", n.text)
        assertEquals(n, NumberFor.of(FolderEntry(kind = "number", quote = "q", plan = n.text)))
        assertEquals("", NumberFor().text)
        assertEquals(NumberFor(), NumberFor.of(FolderEntry(kind = "number", quote = "q", plan = "not json")))
    }
}
