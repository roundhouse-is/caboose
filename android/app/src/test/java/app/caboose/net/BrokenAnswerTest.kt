package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.MockWebServer
import app.caboose.agent.Overflow
import app.caboose.data.one
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

/** A server that fails after it has begun to answer. It can only say so in the stream. */
class BrokenAnswerTest {
    private fun sse(vararg l: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(l.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n")
    private val thought = """{"choices":[{"delta":{"reasoning_content":"The user wants"}}]}"""
    private fun said(t: String) = """{"choices":[{"delta":{"content":"$t"},"finish_reason":null}]}"""
    private fun fault(code: String, msg: String = "missing array ]") = """{"error":{"message":"$msg","type":"loom_output_error","code":$code}}"""

    private class Out(val text: String, val fault: RhException?, val asked: Int)
    private fun ask(vararg r: MockResponse): Out = MockWebServer().use { s ->
        r.forEach(s::enqueue)
        val b = StringBuilder()
        val e = runBlocking { runCatching { Rh(one(url = s.url("/").toString(), key = "k"), quietMs = NO_LOOK).chat("m", JsonArray(emptyList()), null, "s") { if (it is ChatEvent.Delta) b.append(it.text) } }.exceptionOrNull() }
        Out(b.toString(), e as RhException?, s.requestCount)
    }

    @Test fun aFaultBeforeTheFirstWordIsTriedOnceMore() {
        val o = ask(sse(thought, fault("\"INVALID_ARGUMENT\"")), sse(thought, said("Hello")))
        assertNull(o.fault); assertEquals("Hello", o.text); assertEquals(2, o.asked)
    }

    @Test fun aSecondFaultIsSaidInPlainWords() {
        val o = ask(sse(fault("\"INVALID_ARGUMENT\"")), sse(fault("500")), sse(said("never asked for")))
        assertEquals(2, o.asked)
        assertEquals("The server failed twice before it had an answer. Try again, or pick another model. It said: missing array ]", o.fault!!.message)
        assertEquals("what it said is kept as it was", "missing array ]", o.fault.said); assertEquals(500, o.fault.code)
    }

    @Test fun afterTheFirstWordNothingIsSentAgain() {
        val o = ask(sse(said("It is "), fault("500")), sse(said("never")))
        assertEquals("It is ", o.text); assertEquals(1, o.asked)
        assertEquals("The server failed in the middle of the answer. Try again, or pick another model. It said: missing array ]", o.fault!!.message)
    }

    @Test fun aRefusalIsNotAFault() {
        for ((c, m) in listOf("401" to "no", "429" to "slow down", "400" to "bad tools", "\"x\"" to "This model's maximum context length is 8192 tokens. However, you requested 9000 tokens")) {
            val o = ask(sse(fault(c, m)), sse(said("never")))
            assertEquals("$c $m", 1, o.asked); assertFalse(o.fault!!.message!!, "twice" in o.fault.message!!)
            if (c == "\"x\"") assertNotNull(Overflow.parse(o.fault.code, o.fault.said))
        }
    }
}
