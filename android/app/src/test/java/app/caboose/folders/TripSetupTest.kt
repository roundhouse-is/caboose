package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** The setup cases in trips.json, which the iPhone app reads too: the steps of a new trip and the card after the first look. */
class TripSetupTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/trips.json")!!.readText()).jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun day(s: String) = s.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)

    @Test fun theLastButtonSaysWhatItDoes() {
        assertEquals("Find my bookings", TripSetup.go(true))
        assertEquals("Make the folder", TripSetup.go(false))
    }

    @Test fun eachCardIsWhatTheCaseSays() {
        val cases = doc["setup"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 8)
        for (c in cases) {
            val id = c.s("id")
            val data = json.decodeFromJsonElement<TripData>(c["stated"]!!)
            val bookings = c.l("bookings").map { b -> TripBooking(b.s("id").toLong(), json.decodeFromJsonElement(b["leg"]!!), b.s("start"), day(b.s("mail"))) }
            val frame = TripFrame.of(data, bookings, c.s("line"), emptyList(), day(c.s("today"))!!)
            val card = TripSetup.card(data, frame, c["looked"]!!.jsonPrimitive.boolean)
            val w = c["expect"]!!.jsonObject
            val kind = when (card) { null -> "none"; TripSetup.Card.When -> "when"; is TripSetup.Card.Known -> "known" }
            assertEquals("$id card", w.s("card"), kind)
            assertEquals("$id words", w.s("words"), (card as? TripSetup.Card.Known)?.words.orEmpty())
        }
    }

    @Test fun aPlaceInTheLineSavesAStep() {
        for (c in doc["steps"]!!.jsonArray.map { it.jsonObject }) assertEquals(c.s("id"), c["expect"]!!.jsonPrimitive.int, TripSetup.steps(c.s("place")))
    }

    @Test fun notSureYetAndItsOneReturnAreKept() {
        val d = TripData(unsure = true, returned = true, calendar = true)
        assertEquals(d, TripData.of(d.text))
    }
}
