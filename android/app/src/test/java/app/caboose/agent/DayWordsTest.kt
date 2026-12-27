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
}
