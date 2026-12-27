package app.caboose.work

import app.caboose.agent.CutStep
import app.caboose.agent.ToolDef
import app.caboose.data.WorkStep
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ReachTest {
    @Test fun aBlockedNetworkThatOpensIsWaitedFor() = runBlocking {
        var n = 0
        assertTrue(Reach.until(10, 5) { ++n == 4 }); assertEquals(4, n)
    }
    @Test fun aNetworkThatStaysShutIsGivenUpAfterTheLastTry() = runBlocking {
        var n = 0
        assertFalse(Reach.until(5, 1) { n++; false }); assertEquals(5, n)
    }
    @Test fun aScheduledRunIsTriedAgainBeforeItFails() {
        assertEquals(Reach.Start.GO, Reach.start(true, 0, false))
        assertEquals(Reach.Start.LATER, Reach.start(false, 0, false))
        assertEquals(Reach.Start.LATER, Reach.start(false, Reach.TRIES - 1, false))
        assertEquals(Reach.Start.GIVE_UP, Reach.start(false, Reach.TRIES, false))
    }
    @Test fun onlyWhatMayPassIsTriedAgain() {
        for (e in listOf(java.net.UnknownHostException(), app.caboose.net.Unreachable(null), app.caboose.net.CutOff("x"), app.caboose.net.RhException("x", 503), app.caboose.net.RhException("x", 429))) assertTrue("$e", Reach.passes(e))
        for (e in listOf(app.caboose.net.RhException("x", 401), app.caboose.net.RhException("x", 404), app.caboose.net.RhException("x"), IllegalStateException(),
            app.caboose.net.ServiceFault(app.caboose.net.ServiceFault.Why.Credit, "s", "x", 429, ""))) assertFalse("$e", Reach.passes(e))
    }
    @Test fun runNowAnswersAtOnce() = assertEquals(Reach.Start.GIVE_UP, Reach.start(false, 0, true))
    /** The same words and the same table as on the iPhone. */
    @Test fun aStepThatWasCutIsTheSameOnBothPhones() {
        val v = Json.parseToJsonElement(javaClass.getResource("/cut-step.json")!!.readText()).jsonObject
        fun word(k: String) = v[k]!!.jsonPrimitive.content
        assertEquals(listOf("line", "stopped", "told", "look", "waits").map(::word), listOf(CutStep.LINE, CutStep.STOPPED, CutStep.TOLD, CutStep.LOOK, CutStep.WAITS))
        assertEquals(word("title") to word("unfinished"), CutStep.title(word("name")) to RunSteps.gaveUp(word("name")))
        assertEquals(word("starts").toInt(), WorkStep.MAX_STARTS)
        for (c in v["calls"]!!.jsonArray.map { it.jsonObject }) {
            fun yes(k: String) = c[k]?.jsonPrimitive?.boolean == true
            val name = c["tool"]!!.jsonPrimitive.content
            val def = ToolDef(name, name, "", JsonObject(emptyMap()), "", "ask", "", reads = yes("marked")) { _, _ -> "" }
            assertEquals("$c", yes("repeats"), CutStep.repeats(def, c["op"]?.let { """{"op":$it}""" } ?: "{}", yes("presses")))
        }
        for (c in v["ends"]!!.jsonArray.map { it.jsonObject }) {
            val s = app.caboose.agent.ToolStep("1", c["tool"]!!.jsonPrimitive.content.let { if ("__" in it) it.replace("__", "/") else it.replaceFirst('_', '.') }, repeats = c["repeats"]?.jsonPrimitive?.boolean)
            fun end(closed: String?) = CutStep.stopped(s, closed).let { if (it.status == CutStep.UNSURE && it.result == CutStep.LINE) "unsure" else if (it.status == "failed" && it.result == (closed ?: "Stopped.")) "stopped" else "$it" }
            assertEquals("$c", c["person"]!!.jsonPrimitive.content to c["closed"]!!.jsonPrimitive.content, end(null) to end("Closed."))
        }
        val cut = app.caboose.agent.ToolStep("1", "email.send", status = CutStep.UNSURE)
        assertSame("no yes, so nobody knows more", cut, CutStep.again(cut, cut.copy(status = "denied"))); assertEquals("done", CutStep.again(cut, cut.copy(status = "done")).status)
    }
}
