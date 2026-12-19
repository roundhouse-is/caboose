package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** The frames in trips.json, which the iPhone app reads too. */
class TripFrameTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/trips.json")!!.readText()).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun day(s: String) = s.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)

    private fun frame(c: JsonObject): TripFrame {
        val stated = json.decodeFromJsonElement<TripData>(c["stated"]!!)
        val bookings = c.l("bookings").map { b -> TripBooking(b.s("id").toLong(), json.decodeFromJsonElement(b["leg"]!!), b.s("start"), day(b.s("mail"))) }
        val calendar = c.l("calendar").map { e -> TripEvent(e.s("title"), day(e.s("from"))!!, day(e.s("to"))!!, e.s("place"), e["whole"]?.jsonPrimitive?.boolean ?: true) }
        return TripFrame.of(stated, bookings, c.s("line"), calendar, day(c.s("today"))!!, c.s("me"))
    }

    @Test fun eachFrameIsWhatTheCaseSays() {
        val cases = doc.l("frames")
        assertTrue(cases.size >= 10)
        for (c in cases) {
            val id = c.s("id"); val w = c["expect"]!!.jsonObject; val f = frame(c)
            assertEquals(id, w.l("stops").map { s -> listOf(s.s("place"), s.s("from"), s.s("to"), s.s("source"), s.all("bookings").joinToString(","), s.s("cancelled")) },
                f.stops.map { s -> listOf(s.place, s.from?.toString().orEmpty(), s.to?.toString().orEmpty(), s.source, s.bookings.joinToString(","), s.cancelled.toString()) })
            assertEquals("$id first", w.s("first"), f.first?.toString().orEmpty())
            assertEquals("$id last", w.s("last"), f.last?.toString().orEmpty())
            assertEquals("$id month", w["month"]!!.jsonPrimitive.boolean, f.month)
            assertEquals("$id days", w.s("days"), f.days)
            assertEquals("$id places", w.s("places"), f.places)
            assertEquals("$id when", w.s("when"), f.spoken)
            assertEquals("$id line", w.s("line"), f.line)
            assertEquals("$id who", w.all("who"), f.who)
            if ("whoLine" in w) assertEquals("$id whoLine", w.s("whoLine"), f.whoLine)
            assertEquals("$id compare", w.l("compare").map { it.s("day") to it.s("words") }, f.compare.map { it.day.toString() to it.words })
            assertEquals("$id asks", w.all("asks"), f.asks.map { it.words })
            assertEquals("$id added", w.all("added"), f.added(json.decodeFromJsonElement<TripData>(c["stated"]!!)).map { it.second })
        }
    }

    @Test fun aQuestionThePersonAnsweredComesNoMore() {
        val c = doc.l("frames").first { it.s("id") == "the-persons-days-and-a-later-booking" }
        val ask = frame(c).asks.single()
        assertEquals(java.time.LocalDate.of(2027, 1, 1) to true, ask.day to ask.end)
        val stated = json.decodeFromJsonElement<TripData>(c["stated"]!!)
        val again = TripFrame.of(stated.copy(hidden = listOf(ask.key)), c.l("bookings").map { b -> TripBooking(b.s("id").toLong(), json.decodeFromJsonElement(b["leg"]!!), b.s("start"), day(b.s("mail"))) }, c.s("line"), emptyList(), day(c.s("today"))!!)
        assertEquals(emptyList<String>(), again.asks.map { it.words })
    }

    @Test fun whatThePersonSetIsKeptAsText() {
        val d = TripData(listOf(TripStated("Selvhaven", "2026-12-23", "2026-12-26", TripStated.MINE)), from = "2026-12-23", to = "2026-12-30", who = listOf("Mia Berg"))
        assertEquals(d, TripData.of(d.text))
        assertEquals("", TripData().text)
        assertEquals(TripData(), TripData.of("not json"))
    }

    @Test fun aTownComesFromTheAddressOrTheName() {
        assertEquals("Selvhaven", TripFrame.town(Spot(name = "Hotel Brygga", address = "Strandgata 2, 8802 Selvhaven, Norland")))
        assertEquals("Kornmark", TripFrame.town(Spot(name = "Pension Lind", address = "Lindveien 4, Kornmark")))
        assertEquals("Selvhaven", TripFrame.town(Spot(name = "Selvhaven Airport", code = "SLV")))
        assertEquals("Tindvik", TripFrame.town(Spot(name = "Tindvik")))
        assertEquals("SLV", TripFrame.town(Spot(code = "SLV")))
    }
}
