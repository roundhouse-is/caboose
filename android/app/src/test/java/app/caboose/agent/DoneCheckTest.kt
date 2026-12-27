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
        assertEquals(listOf("wants", "says", "again", "denied", "plain", "word", "kept", "notKept").map { v[it]!!.jsonPrimitive.content }, listOf(DoneCheck.WANTS, DoneCheck.SAYS, DoneCheck.AGAIN, DoneCheck.DENIED, DoneCheck.PLAIN, DoneCheck.WORD, DoneCheck.KEPT, DoneCheck.NOT_KEPT))
        assertEquals(listOf("refused", "refusedWord", "stands").map { v[it]!!.jsonPrimitive.content }, listOf(DoneCheck.REFUSED, DoneCheck.REFUSED_WORD, DoneCheck.STANDS)); assertEquals(options("refusedOptions"), DoneCheck.REFUSED_OPTIONS); assertEquals(options("keptOptions"), DoneCheck.KEPT_OPTIONS)
        assertEquals(options("wantsOptions"), DoneCheck.WANTS_OPTIONS); assertEquals(options("saysOptions"), DoneCheck.SAYS_OPTIONS)
        assertEquals(v["wish"]!!.jsonPrimitive.content, DoneCheck.WISH)
        assertEquals(v["saysAfter"]!!.jsonPrimitive.content, DoneCheck.SAYS_AFTER); assertEquals(options("saysAfterOptions"), DoneCheck.SAYS_AFTER_OPTIONS)
        assertTrue(DoneCheck.begun("It is set. An")); assertFalse(DoneCheck.begun("It is set.")); assertFalse(DoneCheck.begun("At 6.30"))
        assertTrue(DoneCheck.fits("Set.")); assertFalse(DoneCheck.fits("x".repeat(601)))
    }

    @Test fun bothHaveToBeLikelier() {
        for (c in v["scores"]!!.jsonArray.map { it.jsonObject }) {
            fun odds(yes: String, no: String) = c[yes]!!.jsonPrimitive.doubleOrNull?.let { p -> buildJsonObject { putJsonObject("probabilities") { put(yes, p); put(no, 1 - p) } } } ?: JsonNull
            val says = c["earlier"]?.jsonPrimitive?.doubleOrNull?.let { e -> val d = c["done"]!!.jsonPrimitive.double; buildJsonObject { putJsonObject("probabilities") { put("done", d); put("earlier", e); put("open", 1 - d - e) } } } ?: odds("done", "open")
            assertEquals("$c", c["claims"]!!.jsonPrimitive.boolean, DoneCheck.claims(Scored.Of(buildJsonObject { put("wants", odds("act", "words")); put("says", says) })))
        }
        assertFalse(DoneCheck.claims(Scored.Missing)); assertFalse(DoneCheck.claims(Scored.Silent))
        // A late answer holds no voice up. Without an answer the voice waits, and the chat model is asked.
        for (none in listOf(Scored.Silent, Scored.Missing)) assertFalse("nobody said that nothing is to be done", DoneCheck.onlyWords(none))
    }

    @Test fun whatWasSetIsSaidByItsResult() {
        assertEquals(v["besides"]!!.jsonPrimitive.content, DoneCheck.BESIDES); assertEquals(v["besidesAt"]!!.jsonPrimitive.double, DoneCheck.BESIDES_AT, 0.0)
        for (c in v["aloud"]!!.jsonArray.map { it.jsonObject }) {
            val steps = c["steps"]!!.jsonArray.map { it.jsonObject }.map { s -> ToolStep("i", s["tool"]!!.jsonPrimitive.content.replace('_', '.'), status = s["state"]?.jsonPrimitive?.content ?: "done", result = s["result"]!!.jsonPrimitive.content) }
            assertEquals("${c["name"]}", c["said"]!!.jsonPrimitive.contentOrNull, DoneCheck.aloud(steps))
        }
        assertEquals(v["kind"]!!.jsonPrimitive.content, DoneCheck.KIND); assertEquals(v["kindOptions"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }, DoneCheck.KIND_OPTIONS)
        for (c in v["nothingElse"]!!.jsonArray.map { it.jsonObject }) assertEquals("$c", c["done"]!!.jsonPrimitive.boolean, DoneCheck.nothingElse(Scored.Of(buildJsonObject {
            c["besides"]?.let { putJsonObject("besides") { put("noul", it) } }; c["nothing"]?.let { putJsonObject("kind") { putJsonObject("probabilities") { put("nothing", it) } } }
        })))
        for (none in listOf(Scored.Silent, Scored.Missing)) assertFalse("nobody said that nothing else is wanted", DoneCheck.nothingElse(none))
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
