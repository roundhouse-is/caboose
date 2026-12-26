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
}
