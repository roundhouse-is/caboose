package app.caboose.agent

import app.caboose.net.Scored
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Whether an answer says that something was done. Shared with the iPhone app. */
class DoneCheckTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/done-check.json")!!.readText()).jsonObject
    private fun options(k: String) = v[k]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }

    @Test fun theWordsAreTheSameOnBothPhones() {
        assertEquals(listOf("wants", "says", "again", "denied").map { v[it]!!.jsonPrimitive.content }, listOf(DoneCheck.WANTS, DoneCheck.SAYS, DoneCheck.AGAIN, DoneCheck.DENIED))
        assertEquals(listOf("refused", "refusedWord", "stands").map { v[it]!!.jsonPrimitive.content }, listOf(DoneCheck.REFUSED, DoneCheck.REFUSED_WORD, DoneCheck.STANDS)); assertEquals(options("refusedOptions"), DoneCheck.REFUSED_OPTIONS)
        assertEquals(options("wantsOptions"), DoneCheck.WANTS_OPTIONS); assertEquals(options("saysOptions"), DoneCheck.SAYS_OPTIONS)
        assertTrue(DoneCheck.fits("Set.")); assertFalse(DoneCheck.fits("x".repeat(601)))
    }

    @Test fun bothHaveToBeLikelier() {
        for (c in v["scores"]!!.jsonArray.map { it.jsonObject }) {
            fun odds(yes: String, no: String) = c[yes]!!.jsonPrimitive.doubleOrNull?.let { p -> buildJsonObject { putJsonObject("probabilities") { put(yes, p); put(no, 1 - p) } } } ?: JsonNull
            assertEquals("$c", c["claims"]!!.jsonPrimitive.boolean, DoneCheck.claims(Scored.Of(buildJsonObject { put("wants", odds("act", "words")); put("says", odds("done", "open")) })))
        }
        assertFalse(DoneCheck.claims(Scored.Missing)); assertFalse(DoneCheck.claims(Scored.Silent))
    }

    @Test fun aNoCountsUntilTheSameToolRan() {
        fun step(n: String, s: String, a: String = "{}", risk: String = "write") = ToolStep("i", n, args = a, status = s, risk = risk)
        val no = step("calendar.add", "denied").copy(result = Answer.No.line)
        assertTrue("nobody said no", DoneCheck.refused(listOf(no.copy(result = Answer.Late.line))).isEmpty())
        assertEquals(listOf(no), DoneCheck.refused(listOf(step("email.search", "done"), no, step("reminder.add", "done"))))
        assertTrue(DoneCheck.refused(listOf(no, step("calendar.add", "done"))).isEmpty())
        // To read a folder does nothing, so a promise after it is looked at.
        assertFalse(DoneCheck.changed(listOf(step("folder", "done", """{"action":"read"}""")))); assertTrue(DoneCheck.changed(listOf(step("folder", "done", """{"action":"add"}"""))))
        assertTrue(RunCheck.reads("folder", "read", marked = false, billed = false)); assertFalse(RunCheck.reads("folder", "note", marked = false, billed = false))
    }
}
