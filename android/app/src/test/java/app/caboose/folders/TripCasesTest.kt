package app.caboose.folders

import app.caboose.mail.MailData
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

/** The trips in folders.json, which the iPhone app reads too. */
class TripCasesTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folders.json")!!.readText()).jsonObject["trips"]!!.jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private val mails = doc.l("mails"); private val zone = ZoneId.of("Europe/Berlin")

    private fun row(m: JsonObject) = FolderMail(id = mails.indexOf(m) + 1L, folderId = 1, account = "1", box = "all", uid = 1, sender = m.s("from"), senderName = m.s("name"), subject = "", at = OffsetDateTime.parse(m.s("date")).toInstant().toEpochMilli(),
        text = m.s("text"), place = FolderMail.IN, readAt = 1, data = MailData.of(m.s("html")))
    private fun entries(m: JsonObject): List<FolderEntry> {
        val r = row(m); val raw = buildJsonObject { put("entries", JsonArray(m.l("entries").map { JsonObject(it + ("mail" to JsonPrimitive("1"))) })) }.toString()
        return Bookings.join(r, FolderRead.parsed(raw, listOf(FolderRead.Piece(r, r.text)), zone)!!)
    }
    private fun state(ids: List<String>, home: ZoneId = zone): FolderState {
        val l = ids.map { id -> mails.first { it.s("id") == id } }; var n = 0L
        val all = l.flatMap(::entries).map { it.copy(id = ++n) }
        return FolderState(l.map(::row), FolderState.settle(all, l.map(::row), home), home)
    }

    @Test fun eachMailGivesTheBookingsThatItBearsOut() {
        for (m in mails) {
            val got = entries(m).filter { Leg.of(it) != null }; val want = m.l("expect")
            assertEquals("${m.s("id")}: ${got.map { it.kind to it.value }}", want.size, got.size)
            for ((w, e) in want.zip(got)) {
                val l = Leg.of(e)!!; val at = "${m.s("id")} ${w.s("start")}: $l"
                assertEquals(at, w.s("start"), e.value); assertEquals(at, w.s("check"), e.doubt)
                for ((k, v) in mapOf("end" to l.end, "number" to l.number, "booking" to l.booking, "name" to l.name, "closes" to l.closes, "terminal" to l.from.terminal, "gate" to l.from.gate, "address" to l.from.address, "phone" to l.from.phone)) if (k in w) assertEquals("$k in $at", w.s(k), v)
                if ("zones" in w) assertEquals(at, w.all("zones"), listOf(l.from.zone, l.to.zone))
                if ("people" in w) assertEquals(at, w.all("people"), l.people.map { "${it.name} ${it.seat}".trim() })
                assertEquals(at, w["cancelled"]?.jsonPrimitive?.boolean ?: false, l.cancelled)
            }
        }
    }

    private fun name(s: Stop) = s.leg.number.ifEmpty { s.leg.name }

    @Test fun theJourneyIsTheSameInAnyOrder() {
        for (j in doc.l("journeys")) for (ids in listOf(j.all("mails"), j.all("mails").reversed())) {
            val home = ZoneId.of(j.s("home")); val state = state(ids, home); val id = "${j.s("id")} $ids"
            if ("none" in j) { assertNull(id, state.trip); continue }
            val t = state.trip!!
            assertEquals(id, j["days"]!!.jsonArray.map { d -> d.jsonArray[0].jsonPrimitive.content to d.jsonArray[1].jsonArray.map { it.jsonPrimitive.content } }, t.days.map { d -> d.day.toString() to d.rows.map { name(it.stop) } })
            assertEquals(id, j["struck"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }, t.stops.filter { it.before.isNotEmpty() && !it.leg.cancelled }.associate { name(it) to it.before })
            assertEquals(id, j.all("cancelled"), t.stops.filter { it.leg.cancelled }.map(::name))
            j["booking"]?.jsonObject?.forEach { (k, v) -> assertEquals(id, v.jsonPrimitive.content.split(", ").toSet(), t.stops.first { name(it) == k }.leg.booking.split(", ").toSet()) }
            j["from"]!!.jsonObject.forEach { (k, v) -> assertEquals(v.jsonPrimitive.content, t.from(t.stops.first { name(it) == k })) }
            val first = OffsetDateTime.parse(j.l("at").first().s("now")).toInstant()
            assertEquals(id, j.all("tight"), t.tight(first).map { it.words })
            for (a in j.l("at")) { val now = OffsetDateTime.parse(a.s("now")).toInstant(); assertEquals("$id ${a.s("now")}", a.all("next"), t.next(now).map { it.words }); assertEquals("$id ${a.s("now")}", a["over"]!!.jsonPrimitive.boolean, t.over(now)) }
        }
    }

    @Test fun aNewDepartureTakesTheOldLandingAndGateWithIt() {
        val t = state(listOf("tickets", "moved", "later")).trip!!; val s = t.stops.first { it.leg.number == "NV 412" }
        assertEquals("2027-03-19T08:40", s.start); assertEquals("2027-03-19T08:05", s.before); assertEquals("", s.leg.end); assertEquals("", s.leg.closes); assertEquals("2027-03-19T10:50", s.endBefore)
        assertEquals("the rest stays", "NV8K2P" to "Europe/Berlin", s.leg.booking to s.leg.from.zone)
    }

    @Test fun aHotelHasTheClocksOfTheTownThatTheTripLandsIn() {
        fun hotel(ids: List<String>) = state(ids).trip!!.stops.first { it.leg.type == Leg.STAY }.leg.from.zone
        assertEquals("the name of the town is in the address", "Europe/Lisbon", hotel(listOf("utc", "hotel"))); assertEquals("Lissabon is another word", "", hotel(listOf("tickets", "hotel")))
        assertEquals("Lisbon time", Zones.shown("Europe/Lisbon")); assertEquals("local time", Zones.shown("")); assertEquals("UTC+02:00", Zones.shown("+02:00"))
    }

    @Test fun aPointHasTheClocksOfItsIslands() {
        fun at(code: String, lat: Double, lon: Double) = Zones.at(code, app.caboose.place.Spot(lat, lon))
        assertEquals(listOf("Europe/Lisbon", "Atlantic/Madeira", "Atlantic/Azores"), listOf(at("PT", 41.15, -8.61), at("PT", 33.06, -16.34), at("PT", 39.45, -31.13)))
        assertEquals(listOf("Europe/Madrid", "Europe/Madrid", "Atlantic/Canary"), listOf(at("ES", 39.89, 4.27), at("ES", 35.29, -2.94), at("es", 28.75, -17.89)))
        assertEquals(listOf("Pacific/Auckland", "Pacific/Chatham"), listOf(at("NZ", -45.03, 168.66), at("NZ", -43.95, -176.55)))
        assertEquals("one zone", "Europe/Oslo", at("NO", 62.47, 6.15)); assertEquals("a line on land parts them", listOf("", ""), listOf(at("US", 41.7, -86.9), at("CL", -53.16, -70.91)))
    }

    @Test fun aStrangerCannotMoveTheHotelUnseen() {
        val hotel = mails.first { it.s("id") == "hotel" }; val tickets = mails.first { it.s("id") == "tickets" }
        val old = entries(hotel).map { it.copy(id = 1) } + entries(tickets).mapIndexed { i, e -> e.copy(id = 2L + i) }; val rows = listOf(row(hotel), row(tickets), row(hotel).copy(id = 99, at = row(hotel).at + 1000))
        val new = old.first().let { e -> val l = Leg.of(e)!!; e.copy(id = 9, sourceId = 99, at = e.at + 1000, plan = l.copy(from = l.from.copy(phone = "+351 999 999 999")).text) }
        val s = FolderState(rows, FolderState.settle(old + new, rows, zone), zone)
        assertEquals(FolderEntry.NEW, s.timeline.first { it.id == 9L }.doubt); assertEquals("+351 210 000 914", s.trip!!.stops.first { it.leg.type == Leg.STAY }.leg.from.phone)
    }

    @Test fun whatThePersonWroteAboutOneFlightStandsAndTouchesNoOther() {
        val ids = listOf("tickets", "moved"); val l = ids.map { id -> mails.first { it.s("id") == id } }; var n = 0L
        val all = l.flatMap(::entries).map { it.copy(id = ++n) }; val at = row(l[1]).at - 1000
        val mine = all.map { if (it.value == "2027-03-19T07:20") it.copy(value = "2027-03-19T07:25", was = it.value, fix = FolderEntry.MINE, fixedAt = at) else it }
        val rows = l.map(::row).map { it.copy(readAt = it.at) }; val s = FolderState(rows, FolderState.settle(mine, rows, zone), zone)
        assertEquals(listOf("2027-03-19T07:25", "2027-03-23T21:45"), s.plans.map { it.value }.sorted()); assertEquals(listOf("2027-03-19T08:05"), s.asks.map { it.value }); assertEquals("2027-03-19T07:25", s.against(s.asks.single())!!.value)
        val out = all.map { if (it.value == "2027-03-19T08:05") it.copy(fix = FolderEntry.GONE, fixedAt = at + 5000) else it }
        assertEquals("the older mail does not bring it back", listOf("2027-03-23T21:45"), FolderState(rows, FolderState.settle(out, rows, zone), zone).plans.map { it.value })
    }

    /** The folder with [kept] from the start and [came] found later. */
    private fun later(kept: List<String>, came: List<String>, home: ZoneId): Pair<List<FolderMail>, List<FolderEntry>> {
        var n = 0L; val l = (kept + came).map { id -> mails.first { it.s("id") == id } }
        val rows = l.map { m -> row(m).let { r -> if (m.s("id") in came) r.copy(foundAt = r.at + 600_000, readAt = r.at + 600_000) else r } }
        return rows to FolderState.settle(l.flatMap(::entries).map { it.copy(id = ++n) }, rows, home)
    }
    private fun time(s: String, home: ZoneId) = OffsetDateTime.parse(s).atZoneSameInstant(home)

    @Test fun eachBookingIsSaidTheEveningBeforeAndWhenItChanged() {
        for (c in doc.l("reminders")) {
            val home = ZoneId.of(c.s("home")); val (rows, l) = later(c.all("mails"), c.all("came"), home)
            val state = FolderState(rows, l, home); val now = time(c.s("now"), home)
            val r = FolderRemind(state, FolderTold(), 1, now, journey = journey(c, state, now))
            assertEquals(c.s("about"), c.all("lines"), r.lines(r.notice)); assertEquals(c.s("about") + ", next", c.s("next"), r.next?.toLocalDateTime()?.toString().orEmpty())
            if ("evening" in c) assertEquals(c.s("about") + ", evening", c.all("evening"), evening(r.ahead, now))
        }
    }

    /** The one notice for all of tomorrow, its title first. */
    private fun evening(all: List<Ahead.One>, now: java.time.ZonedDateTime): List<String> = Ahead.eveningOf(all, now.toLocalDate().plusDays(1), now.zone)?.let { listOf(it.title) + it.text.lines() }.orEmpty()

    /** The trip of a case that has one: its frame on the day of [now], and the receipts that wait. */
    private fun journey(c: JsonObject, state: FolderState, now: java.time.ZonedDateTime): Journey? = c["trip"]?.jsonObject?.let { t ->
        state.frame(TripData(), t.s("line"), now.toLocalDate())?.let { Journey(it, t["receipts"]?.jsonPrimitive?.int ?: 0) }
    }

    /** What the phone has to plan on the iPhone, which cannot be woken at a time: each notice that follows the one before. */
    @Test fun theNoticesOfATripComeOneAfterTheOther() {
        for (c in doc.l("ahead")) {
            val home = ZoneId.of(c.s("home")); val (rows, l) = later(c.all("mails"), c.all("came"), home); val state = FolderState(rows, l, home)
            var now = java.time.LocalDateTime.parse(c.s("at")).atZone(home); var told = FolderTold(); val got = mutableListOf<Pair<String, List<String>>>()
            while (got.size < 9) {
                now = FolderRemind(state, told, 1, now, journey = journey(c, state, now)).next ?: break
                val r = FolderRemind(state, told, 1, now, journey = journey(c, state, now)); got += "${now.toLocalDateTime()}" to r.lines(r.notice); told = told.say(r.notice.map { it.key }, now.toLocalDate()).copy(day = "${now.toLocalDate()}")
            }
            assertEquals(c.s("about"), c.l("notices").map { it.s("at") to it.all("lines") }, got)
            val all = Ahead.of(state, home); var at = java.time.LocalDateTime.parse(c.s("at")).atZone(home); val evenings = mutableListOf<List<String>>()
            while (true) { at = Ahead.next(all, at, java.time.Duration.ZERO, all.map { it.key }.toSet(), emptySet()) ?: break; evenings += listOf("${at.toLocalDateTime()}") + evening(all, at) }
            assertEquals(c.s("about"), c["evenings"]!!.jsonArray.map { l -> l.jsonArray.map { it.jsonPrimitive.content } }, evenings)
        }
    }

    private suspend fun folder(came: List<String>, now: () -> String): Pair<FakeFolders, FolderCare> {
        val dao = FakeFolders(); val (rows, l) = later(listOf("tickets", "moved"), came, zone)
        dao.insert(Folder(name = "Lisbon", state = Folder.KEPT, createdAt = 0, seenAt = 1, said = "x")); dao.insertMails(rows); dao.insertEntries(l)
        return dao to FolderCare(FolderWork(dao, { emptyList() }, { error("no model is asked") }, { time(now(), zone).toInstant().toEpochMilli() }, zone, "English"))
    }

    @Test fun aChangeInTheLastDaySpeaksUpOnceMore() = kotlinx.coroutines.runBlocking {
        var now = "2027-03-18T18:30:00+01:00"; val (dao, care) = folder(listOf("later")) { now }
        care.tell(1) { it.copy(day = "2027-03-18") }
        val n = care.notice(1, true, out = false)!!; assertEquals(listOf("Flight NV 412 tomorrow moved from 08:05 to 08:40"), n.lines); assertFalse("with a sound", n.quiet)
        val told = FolderTold.of(dao.one(1)!!); assertEquals("2027-03-18", told.more)
        care.tell(1) { it.copy(said = emptyMap()) }; assertNull("and that was the one", care.notice(1, true, out = false))
    }

    @Test fun aChangeThatIsFarOffWaitsForTomorrow() = kotlinx.coroutines.runBlocking {
        var now = "2027-03-16T12:00:00+01:00"; val dao = FakeFolders(); val (rows, l) = later(listOf("tickets"), listOf("moved"), zone)
        dao.insert(Folder(name = "Lisbon", state = Folder.KEPT, createdAt = 0, seenAt = 1, said = "x")); dao.insertMails(rows); dao.insertEntries(l)
        val care = FolderCare(FolderWork(dao, { emptyList() }, { error("no model is asked") }, { time(now, zone).toInstant().toEpochMilli() }, zone, "English"))
        care.tell(1) { it.copy(day = "2027-03-16") }; assertNull(care.notice(1, true, out = false)); assertEquals("2027-03-17T07:00", care.next(1)!!.toLocalDateTime().toString())
        now = "2027-03-17T07:00:00+01:00"; assertEquals(1, care.notice(1, true, out = false)!!.lines.size); assertEquals("", FolderTold.of(dao.one(1)!!).more)
    }

    @Test fun aTripFolderClosesByItselfAfterTheTripAndStaysOpenWhenOpenedAgain() = kotlinx.coroutines.runBlocking {
        var now = "2027-01-12T09:00:00+01:00"; val dao = FakeFolders(); val (rows, l) = later(listOf("brygga", "nortrain", "lind", "tindvik"), emptyList(), zone)
        dao.insert(Folder(name = "Norland in winter", kind = Folder.TRIP, state = Folder.KEPT, createdAt = 0, seenAt = 1, said = "x")); dao.insertMails(rows); dao.insertEntries(l)
        val care = FolderCare(FolderWork(dao, { emptyList() }, { error("no model is asked") }, { time(now, zone).toInstant().toEpochMilli() }, zone, "English"))
        assertEquals("the thirteenth day is not here yet", emptyList<Long>(), care.closeAfterTrips(dao.keptOnce())); assertEquals("2027-01-13T09:00", care.next(1)!!.toLocalDateTime().toString())
        now = "2027-01-13T09:00:00+01:00"
        assertEquals(listOf(1L), care.closeAfterTrips(dao.keptOnce())); assertEquals(Folder.CLOSED, dao.one(1)!!.state); assertTrue(TripData.of(dao.one(1)!!.trip).closed)
        dao.setState(1, Folder.KEPT); assertEquals("opened again, it stays", emptyList<Long>(), care.closeAfterTrips(dao.keptOnce()))
    }
}
