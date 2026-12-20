package app.caboose.mail

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases of `mail-view.json` that the iPhone app runs too, and the rules a fallback mail must keep. */
class MailTidyTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/mail-view.json")!!.readText()).jsonObject["tidy"]!!.jsonArray.map { it.jsonObject }

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    private fun expected(o: JsonObject): MailTidy.Tidy {
        val body = o["body"]!!.jsonArray.map { p ->
            val obj = p.jsonObject
            obj["para"]?.let { MailTidy.Part.Para(it.jsonPrimitive.content) as MailTidy.Part }
                ?: obj["row"]!!.jsonArray.let { MailTidy.Part.Row(it[0].jsonPrimitive.content, it[1].jsonPrimitive.content) }
        }
        return MailTidy.Tidy(body, o["smallPrint"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun theSharedCasesHold() {
        for (c in cases) assertEquals(c.s("name"), expected(c), MailTidy.of(c.s("text")))
    }

    @Test fun rowsComeFromLabelLines() {
        val t = MailTidy.of("Booking number: 4400112233\nPick-up: Sunday, 27 December 2026, 10:00")
        assertEquals(listOf(MailTidy.Part.Row("Booking number", "4400112233"), MailTidy.Part.Row("Pick-up", "Sunday, 27 December 2026, 10:00")), t.body)
        assertTrue(t.smallPrint.isEmpty())
    }

    @Test fun aLineWithNoColonIsNotARow() {
        val t = MailTidy.of("Hello Alex Example,")
        assertEquals(listOf(MailTidy.Part.Para("Hello Alex Example,")), t.body)
    }

    @Test fun aLabelLongerThanThirtySignsIsNotARow() {
        val t = MailTidy.of("This label is definitely longer than thirty signs: value")
        assertEquals(listOf(MailTidy.Part.Para("This label is definitely longer than thirty signs: value")), t.body)
    }

    @Test fun aCopyrightSignFoldsTheTail() {
        val t = MailTidy.of("Your car is booked.\n\n\u00a9 2026 Rentacar Example GmbH")
        assertEquals(listOf(MailTidy.Part.Para("Your car is booked.")), t.body)
        assertEquals(listOf("\u00a9 2026 Rentacar Example GmbH"), t.smallPrint)
    }

    @Test fun neverFoldsADeadline() {
        val t = MailTidy.of("Unsubscribe\n\nFree cancellation until 6 January 2027, 18:00.\n\n(c) 2026 Rentacar Example GmbH")
        assertEquals(listOf(MailTidy.Part.Para("Free cancellation until 6 January 2027, 18:00.")), t.body)
        assertEquals(listOf("Unsubscribe", "(c) 2026 Rentacar Example GmbH"), t.smallPrint)
    }

    @Test fun aBlockWithACopyrightAndADeadlineStaysInView() {
        val t = MailTidy.of("Hello.\n\n(c) 2026 Rentacar Example GmbH. Free cancellation until 6 January 2027, 18:00.")
        assertEquals(listOf(MailTidy.Part.Para("Hello."), MailTidy.Part.Para("(c) 2026 Rentacar Example GmbH. Free cancellation until 6 January 2027, 18:00.")), t.body)
        assertTrue(t.smallPrint.isEmpty())
    }
}
