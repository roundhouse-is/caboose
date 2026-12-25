package app.caboose.agent

import app.caboose.NO_LOOK
import app.caboose.data.ModelServer
import app.caboose.net.Rh
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

class WarmUpTest {
    private val running = MutableStateFlow(emptyList<Any>())
    private var begun = 0; private var ended = 0
    /** Reads for as long as nobody stops it, unless [quick]. */
    private fun run(quick: Boolean = false, f: suspend (WarmUp, suspend (Any) -> Unit) -> Unit) = runBlocking {
        val w = WarmUp(this, running)
        f(w) { key -> w.start(key) { begun++; if (!quick) try { awaitCancellation() } finally { ended++ } }; repeat(5) { yield() } }
        w.stop()
    }

    @Test fun theSameChatIsReadOnce() = run(quick = true) { _, type -> type("a"); type("a"); assertEquals(1, begun); type("b"); assertEquals(2, begun) }
    @Test fun afterABreakItIsReadAgain() = runBlocking {
        var at = 0L; val w = WarmUp(this, running) { at }
        suspend fun type(minute: Int) { at = minute * 60_000L; w.start("a") { begun++ }; repeat(5) { yield() } }
        type(0); type(3); assertEquals(1, begun); type(4); assertEquals("the model may be gone", 2, begun); type(6); assertEquals(2, begun)
    }
    @Test fun aLongLoadIsNotBegunTwice() = runBlocking { var at = 0L; val w = WarmUp(this, running) { at }; repeat(3) { at += 5 * 60_000L; w.start("a") { begun++; awaitCancellation() }; repeat(5) { yield() } }; w.stop(); assertEquals(1, begun) }
    @Test fun typingOnDoesNotStartItAgain() = run { _, type -> type("a"); type("a"); assertEquals(1, begun); assertEquals(0, ended) }
    @Test fun sendingOrLeavingEndsIt() = run { w, type -> type("a"); w.stop(); yield(); yield(); assertEquals(1, ended); type("a"); assertEquals("and coming back may start it again", 2, begun) }
    @Test fun itWaitsForNoAnswerAndDelaysNone() = run { _, type ->
        running.value = listOf("another chat"); type("a"); assertEquals(0, begun)
        running.value = emptyList(); type("a"); assertEquals(1, begun)
        running.value = listOf("another chat"); repeat(5) { yield() }; assertEquals(1, ended)
        running.value = emptyList(); type("a"); assertEquals(2, begun)
    }
    @Test fun aFaultIsLeftToTheMessage() = runBlocking { val w = WarmUp(this, running); var n = 0; repeat(2) { w.start("a") { n++; error("no") }; repeat(5) { yield() } }; assertEquals(1, n) }

    private val sys = buildJsonObject { put("role", "system"); put("content", "S") }
    private fun sent(front: List<JsonObject>, vararg answers: MockResponse): List<JsonObject> = app.caboose.MockWebServer().use { s ->
        answers.forEach { s.enqueue(it) }; val rh = Rh(ModelServer("x", s.url("/").toString()), quietMs = NO_LOOK)
        runBlocking { runCatching { WarmUp.read(rh, "m", front, null, "s") } }; List(s.requestCount) { Json.parseToJsonElement(s.takeRequest().body.readUtf8()).jsonObject }
    }
    private val ok get() = MockResponse().setBody("data: [DONE]\n")
    @Test fun aNewChatEndsWithTheTools() = sent(listOf(sys), ok).single().let { assertEquals(JsonArray(listOf(sys)), it["messages"]); assertEquals(1, it["max_tokens"]!!.jsonPrimitive.int) }
    @Test fun aProgramThatWantsAMessageGetsOne() = assertEquals(2, sent(listOf(sys), MockResponse().setResponseCode(400).setBody("{}"), ok).last()["messages"]!!.jsonArray.size)
    @Test fun aWrongKeyIsNotTriedTwice() = assertEquals(1, sent(listOf(sys), MockResponse().setResponseCode(401).setBody("{}"), ok).size)
    @Test fun aRunningChatIsReadToItsEnd() = assertEquals(3, sent(listOf(sys, sys), ok).single()["messages"]!!.jsonArray.size)
}
