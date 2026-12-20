package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** The search cases in trips.json, which the iPhone app reads too: the mail window, the words, the receipts and a booking of another trip. */
class TripSearchTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/trips.json")!!.readText()).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun day(s: String) = s.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)

    private val cases = doc["search"]!!.jsonArray.map { it.jsonObject }

    private fun frame(c: JsonObject): TripFrame? {
        val data = json.decodeFromJsonElement<TripData>(c["stated"]!!)
        val bookings = bookings(c)
        return TripFrame.of(data, bookings, c.s("line"), emptyList(), day(c.s("today"))!!).takeIf { !it.empty }
    }
    private fun bookings(c: JsonObject) = c.l("bookings").map { b -> TripBooking(b.s("id").toLong(), json.decodeFromJsonElement(b["leg"]!!), b.s("start"), day(b.s("mail"))) }

    @Test fun theWindowIsTwelveMonthsBeforeAndThirtyDaysAfter() {
        assertTrue(cases.size >= 12)
        for (c in cases.filter { "booked" !in it }) {
            val w = TripSearch.window(frame(c), day(c.s("today"))!!)
            val e = c["expect"]!!.jsonObject
            assertEquals("${c.s("id")} from", e.s("from"), w?.from?.toString().orEmpty())
            assertEquals("${c.s("id")} until", e.s("until"), w?.until?.toString().orEmpty())
        }
    }

    @Test fun theWordsAreTheStopsAndWhatTheBookingsName() {
        for (c in cases.filter { "booked" !in it }) {
            val f = frame(c)
            val words = f?.let { TripSearch.words(it, bookings(c)) }.orEmpty()
            assertEquals(c.s("id"), c["expect"]!!.jsonObject["words"]!!.jsonArray.map { it.jsonPrimitive.content }, words)
        }
    }

    @Test fun receiptsFollowTheFramesDays() {
        for (c in cases.filter { "booked" !in it }) {
            val e = c["expect"]!!.jsonObject
            val r = TripSearch.receipts(frame(c), day(e.s("receiptsOn"))!!)
            val want = (e["receipts"] as? JsonArray)?.map { it.jsonPrimitive.content }
            assertEquals(c.s("id"), want, r?.let { listOf(it.first.toString(), it.second.toString()) })
        }
    }

    @Test fun aBookingOfTheSamePlaceFarFromTheFrameIsAnotherTrip() {
        val asked = cases.filter { "booked" in it }
        assertTrue(asked.size >= 6)
        for (c in asked) {
            val b = c["booked"]!!.jsonObject
            val q = TripSearch.outside(frame(c), b.s("place"), day(b.s("from"))!!, day(b.s("to"))!!, day(c.s("today"))!!)
            assertEquals(c.s("id"), c["expect"]!!.jsonObject.s("outside"), q.orEmpty())
            if (q != null) assertEquals(c.s("id"), c["expect"]!!.jsonObject.s("start"), TripSearch.startLine(q))
        }
    }

    @Test fun aFrameWithoutDaysAsksNothingOfOtherTrips() {
        val f = frame(cases.first { it.s("id") == "not-sure-yet" })
        assertNull(TripSearch.outside(f, "Selvhaven", LocalDate.parse("2027-05-04"), LocalDate.parse("2027-05-08"), LocalDate.parse("2026-12-19")))
    }
}
