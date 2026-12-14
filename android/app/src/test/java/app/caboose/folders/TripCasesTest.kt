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
            val got = entries(m); val want = m.l("expect")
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
}
