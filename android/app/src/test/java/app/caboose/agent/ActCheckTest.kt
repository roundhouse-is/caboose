package app.caboose.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** `act-check.json`: what is about to be set, with the words it comes from. The iPhone app reads the same. */
class ActCheckTest {
    private val all = app.caboose.net.Json.parseToJsonElement(javaClass.getResource("/act-check.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(all["today"]!!.jsonPrimitive.content)
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()

    @Test fun eachActIsHeldAgainstItsWords() {
        val wrong = ArrayList<String>(); val cases = all["cases"]!!.jsonArray.map { it.jsonObject }; assertEquals(351, cases.size)
        for (c in cases) {
            val acts = ActCheck.acts(c.s("tool"), c["call"]!!.jsonObject).orEmpty(); val reminder = c.s("tool") == "reminder_add"
            val from = c["texts"]!!.jsonArray.map { ActCheck.Source("The mail", it.jsonPrimitive.content) }
            val v = if (acts.isEmpty()) ActCheck.Verdict.Fits else ActCheck.of(acts, c.s("message"), from, today, reminder); val name = "${c.s("message")} ${c["call"]}"
            fun same(k: String, got: String) { if (c.s(k) != got) wrong += "$name, $k: $got" }
            same("is", (v as? ActCheck.Verdict.Wrong)?.kind?.name?.lowercase() ?: v.toString().lowercase())
            // What is right never goes back for what code alone finds.
            if (v is ActCheck.Verdict.Wrong && c["right"]!!.jsonPrimitive.boolean) wrong += "$name: is right"
            if (v is ActCheck.Verdict.Wrong) { same("at", "${v.at}"); same("start", v.start?.toString().orEmpty()); same("end", v.end?.toString().orEmpty()); same("told", ActCheck.told(v, acts, reminder)); same("step", ActCheck.step(v, acts)); same("card", ActCheck.card(v)) }
            c["state"]?.let { if (it != ActCheck.state(acts, c.s("message"), from, today, reminder)) wrong += "$name: ${ActCheck.state(acts, c.s("message"), from, today, reminder)}" }
        }
        assertTrue("${wrong.size} wrong:\n" + wrong.joinToString("\n"), wrong.isEmpty())
        assertEquals(all.s("doubt"), ActCheck.told()); assertEquals(all["question"], ActCheck.question())
    }

    @Test fun aYesToWhatTheAnswerSaidIsNoMistake() {
        val lunch = listOf(ActCheck.Act("Lunch", today.plusDays(2), LocalTime.of(13, 0)))
        assertFalse(ActCheck.names("Yes, put it in")); assertTrue(ActCheck.names("Yes, but at 14:00")); assertTrue(ActCheck.names("Yes, on Friday"))
        assertTrue(ActCheck.agreed(lunch, "The café opens at 13:00. Shall I take 13:00?")); assertFalse(ActCheck.agreed(lunch, "Shall I put it in?"))
    }

    /** The person's own days are where a wrong time comes from, so they are no source. */
    @Test fun theCalendarIsNoSource() {
        assertNull(ActCheck.source(KeptCall("1", "calendar_read", "{}", "Lesson, Thursday 7 January, 15:30"))); assertNull(ActCheck.source(KeptCall("1", "email_read", "{}", "Error: no mail")))
        assertEquals("The mail", ActCheck.source(KeptCall("1", "email_read", "{}", "On 7 January at 16:15"))!!.name)
    }
}
