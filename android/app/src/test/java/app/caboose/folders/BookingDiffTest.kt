package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** The note under a booking whose details changed its time, from the shared cases in `mail-view.json`. */
class BookingDiffTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/mail-view.json")!!.readText()).jsonObject
    private val cases = doc.getValue("bookingDiff").jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    @Test fun saysWhatTheTextSaysAndWhatTheTripUses() {
        for (c in cases) {
            val want = (c["line"] as? JsonPrimitive)?.contentOrNull
            assertEquals(c.s("name"), want, BookingDiff.line(c.s("value"), c.s("quote")))
        }
    }

    @Test fun saysNothingWhenTheyAgree() {
        assertEquals(null, BookingDiff.line("2026-12-27T10:00", "at 10:00"))
    }
}
