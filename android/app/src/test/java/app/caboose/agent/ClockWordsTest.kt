package app.caboose.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The words of a half hour against the time of a call. Shared with the iPhone app. */
class ClockWordsTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/clock-words.json")!!.readText()).jsonObject
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun minutes(s: String) = s.split(':').let { it[0].toInt() * 60 + it[1].toInt() }

    @Test fun aHalfHourInWordsIsHeldAgainstTheCall() {
        for (c in v["cases"]!!.jsonArray.map { it.jsonObject }) {
            val got = ClockWords.doubt(c.text("say"), minutes(c.text("at")), c.text("language").ifEmpty { null })
            if (c.text("words").isEmpty()) assertNull("$c", got) else assertTrue("$c: $got", got!!.startsWith("Not set yet: the user wrote \"${c.text("words")}\". On a clock that is ${c.text("time")}, and this call says ${c.text("at")}."))
        }
        assertEquals(v.text("told"), ClockWords.doubt("Um halb acht abends", minutes("20:30")))
    }

    @Test fun halfSixAndTenToSevenAreHeldWhenWrittenWithDigits() {
        assertTrue(ClockWords.doubt("Wake me at half 6", minutes("05:30"))!!.contains("06:30"))
        assertTrue(ClockWords.doubt("Wake me at 10 to 7", minutes("10:00"))!!.contains("06:50"))
        assertTrue(ClockWords.doubt("Wake me ten to seven", minutes("10:00"))!!.contains("06:50"))
        assertNull(ClockWords.doubt("Herinner me om half 6", minutes("05:30"), "nl"))
    }

    @Test fun theTimeOfACallIsFoundInItsArguments() {
        for (c in v["calls"]!!.jsonArray.map { it.jsonObject }) assertEquals("$c", c.text("at").ifEmpty { null }?.let(::minutes), ClockWords.at(c["args"]!!.jsonObject))
    }
}
