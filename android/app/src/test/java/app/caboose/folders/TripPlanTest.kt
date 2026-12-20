package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** The day plan, the phases and the close of a trip, from trips.json, which the iPhone app reads too. */
class TripPlanTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/trips.json")!!.readText()).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun day(s: String) = s.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)

    private fun bookings(c: JsonObject) = c.l("bookings").map { b -> TripBooking(b.s("id").toLong(), json.decodeFromJsonElement(b["leg"]!!), b.s("start"), day(b.s("mail"))) }
    private fun frame(c: JsonObject) = TripFrame.of(json.decodeFromJsonElement<TripData>(c["stated"]!!), bookings(c), c.s("line"), emptyList(), day(c.s("today"))!!)

    @Test fun theDaysGoUnderTheirStopWithTheGapsThatAreOpen() {
        val cases = doc.l("gaps"); assertTrue(cases.size >= 5)
        for (c in cases) {
            val id = c.s("id"); val e = c["expect"]!!.jsonObject; val plan = TripPlan.of(frame(c), bookings(c), c.all("hidden"))
            assertEquals("$id gaps", e.all("gaps"), plan.gaps.map { it.words })
            if (e.l("sections").isEmpty()) continue
            assertEquals("$id sections", e.l("sections").map { s -> s.s("title") to s.l("days").map { d -> listOf(d.s("day"), d["bookings"]!!.jsonArray.joinToString(","), d["hop"]?.jsonPrimitive?.contentOrNull.orEmpty(), d.all("gaps").joinToString("|")) } },
                plan.sections.map { s -> s.title to s.days.map { d -> listOf(d.day.toString(), d.bookings.joinToString(","), d.hop?.toString().orEmpty(), d.gaps.joinToString("|") { it.words }) } })
        }
    }

    @Test fun aDayWithNothingBookedIsFree() {
        val c = doc.l("gaps").first { it.s("id") == "three-stops" }; val plan = TripPlan.of(frame(c), bookings(c), emptyList())
        assertEquals(listOf("2026-12-24", "2026-12-25", "2026-12-27", "2026-12-29"), plan.sections.flatMap { it.days }.filter { it.free }.map { it.day.toString() })
        assertEquals("only a night can be hidden", listOf(false), plan.gaps.map { it.canHide })
    }

    @Test fun theFirstNightIsNotOpenWhenAStayCoversIt() {
        val c = doc.l("gaps").first { it.s("id") == "a-rental-has-no-stay" }; val plan = TripPlan.of(frame(c), bookings(c), emptyList())
        assertTrue(plan.gaps.all { it.canHide }); assertEquals("night:Selvhaven|2026-12-23", plan.gaps.first().key)
    }

    @Test fun eachDayHasItsPhase() {
        for (c in doc.l("phases")) {
            val f = frame(c); val plan = TripPlan.of(f, bookings(c), emptyList())
            for (a in c.l("at")) { val p = TripPlan.phase(f, plan, day(a.s("today"))!!); val at = "${c.s("id")} ${a.s("today")}"
                assertEquals(at, a.s("phase"), p.name); assertEquals(at, a.s("line"), p.line); assertEquals(at, a.s("where"), p.where) }
        }
    }

    @Test fun aFolderClosesFourteenDaysAfterWhenNothingIsOpen() {
        val cases = doc.l("closes"); assertTrue(cases.size >= 9)
        for (c in cases) assertEquals(c.s("about"), c["closes"]!!.jsonPrimitive.boolean, TripClose.due(day(c.s("last")), day(c.s("today"))!!, c["open"]!!.jsonArray.map { day(it.jsonPrimitive.content) }, c["receipts"]!!.jsonPrimitive.boolean))
    }
}
