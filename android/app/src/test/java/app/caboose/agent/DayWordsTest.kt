package app.caboose.agent

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** The words of a day against the day of a reminder. Shared with the iPhone app. */
class DayWordsTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/day-words.json")!!.readText()).jsonObject
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()

    @Test fun aDayInWordsIsHeldAgainstTheCall() {
        for (c in v["cases"]!!.jsonArray.map { it.jsonObject }) {
            val today = LocalDate.parse(c.text("today")); val at = LocalDateTime.parse(c.text("call"))
            val got = DayWords.doubt(c.text("say"), at, today)?.let { DayWords.told(it, at.toLocalDate(), today) }
            if (c.text("words").isEmpty()) assertNull("$c", got) else assertTrue("$c: $got", got.orEmpty().contains("the user wrote \"${c.text("words")}\".") && got.orEmpty().contains("so that is ${c.text("days")}, and"))
        }
        val today = LocalDate.parse("2026-12-27"); val said = DayWords.of("Remind me tomorrow", today)!!
        assertEquals(v.text("told"), DayWords.told(said, LocalDate.parse("2026-12-29"), today)); assertEquals(v.text("card"), DayWords.card(said))
    }

    /** The first look at the calendar goes back when it leaves out the one day that the words name. */
    @Test fun aLookAtAnotherDayThanTheWordsGoesBack() {
        val today = LocalDate.parse("2026-12-27"); val told = ArrayList<String>()
        for (c in v["reads"]!!.jsonArray.map { it.jsonObject }) {
            val from = LocalDateTime.parse(c.text("from")); val to = LocalDateTime.parse(c.text("to")); val said = DayWords.missed(c.text("say"), from, to, today)
            assertEquals("$c", c.text("back") == "true", said != null); if (said != null) told += DayWords.toldRead(said, from, to, today)
        }
        assertEquals(v.text("read"), told.first()); assertTrue(told[2], "this call reads Fri 1 Jan 2027 to Thu 7 Jan 2027." in told[2])
    }
}
