package app.caboose.ui

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test

/** Each day button of Change the trip says its day, from the day_words cases in trips.json, which the iPhone reads too. */
class TripDayWordsTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/trips.json")!!.readText()).jsonObject["day_words"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test fun eachDayButtonSaysItsDay() {
        for (c in cases) assertEquals(c.toString(), c.s("expect"), dayWords(c.s("word"), c.s("unset"), c.s("day")))
    }
}
