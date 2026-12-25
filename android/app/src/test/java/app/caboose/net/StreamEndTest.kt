package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.data.one
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/** An answer that stops early is a fault, never a short answer. */
class StreamEndTest {
    private fun sse(body: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
    private val hel = "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n"

    private fun ask(vararg r: MockResponse): Pair<List<ChatEvent>, Throwable?> = MockWebServer().use { s ->
        r.forEach { s.enqueue(it) }
        val got = mutableListOf<ChatEvent>()
        val e = runBlocking { runCatching { Rh(one(url = s.url("/").toString(), key = "k"), quietMs = NO_LOOK).chat("m", JsonArray(emptyList()), null, "s") { got += it } }.exceptionOrNull() }
        got to e
    }

    @Test fun anErrorInsideTheStreamIsToldWithTheGatewaysWords() {
        val (got, e) = ask(sse(hel + "data: {\"error\":{\"message\":\"The engine ran out of memory.\",\"code\":500}}\n\ndata: [DONE]\n\n"))
        assertEquals(listOf<ChatEvent>(ChatEvent.Delta("Hel")), got)
        assertEquals("The engine ran out of memory.", (e as RhException).said); assertTrue(e.message, e.message!!.endsWith(" It said: The engine ran out of memory.")); assertEquals(500, e.code)
    }
    @Test fun anErrorThatIsOnlyATextIsToldToo() = sse("data: {\"error\":\"overloaded\"}\n\n").let { assertEquals("overloaded", (ask(it, it).second as RhException).said) }

    @Test fun aStreamWithNoEndIsCutOff() {
        val (got, e) = ask(sse(hel))
        assertTrue("$e", e is CutOff); assertEquals(listOf<ChatEvent>(ChatEvent.Delta("Hel")), got)
    }
    @Test fun aDroppedConnectionMidAnswerIsCutOffInPlainWords() {
        val (_, e) = ask(sse(hel + hel.repeat(2_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        assertTrue("$e", e is CutOff); assertFalse(e!!.message!!.contains("stream"))
    }
    /** Half a tool call must never run. */
    @Test fun aToolCallThatWasCutIsNotPassedOn() {
        val (got, e) = ask(sse(hel + "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c\",\"function\":{\"name\":\"alarm_set\",\"arguments\":\"{\\\"hour_n\\\":\"}}]}}]}\n\n"))
        assertTrue("$e", e is IOException); assertTrue(got.none { it is ChatEvent.Calls })
    }
    @Test fun aServerThatSkipsTheDoneLineIsFine() {
        val (got, e) = ask(sse(hel + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"))
        assertNull(e); assertEquals("stop", (got.last() as ChatEvent.Done).finish)
    }
    /** Nothing was shown yet, so one more try costs nothing the user can see. */
    @Test fun aStreamThatEndsBeforeItStartsIsTriedAgain() {
        val (got, e) = ask(sse(""), sse(hel + "data: [DONE]\n\n"))
        assertNull(e); assertEquals(ChatEvent.Delta("Hel"), got.first())
    }
}
