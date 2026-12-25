package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.agent.Overflow
import app.caboose.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** What servers answer besides a plain text, from the files under `servers/`. */
class ServerAnswersTest {
    private val folders = File(javaClass.getResource("/servers")!!.toURI()).listFiles()!!.sorted()
    private fun json(f: File) = Json.parseToJsonElement(f.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    private fun ask(status: Int, body: String, type: String = "application/json"): Pair<List<ChatEvent>, Throwable?> = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", type).setBody(body)); val got = mutableListOf<ChatEvent>()
        val e = runBlocking { runCatching { Rh(one(url = s.url("/").toString(), key = "k"), quietMs = NO_LOOK).chat("m", JsonArray(emptyList()), null, "s") { got += it } }.exceptionOrNull() }
        got to e
    }
    /** What [f] records. Some servers send the error as the only line of a stream that began well. */
    private fun refused(f: File) = json(f).let { o ->
        val body = o.getValue("body").toString()
        (if (o["in_stream"]?.jsonPrimitive?.boolean == true) ask(200, "data: $body\n\n", "text/event-stream") else ask(o.s("status").toInt(), body)).second as RhException
    }
    @Test fun everyRefusalIsToldInPlainWords() {
        val all = folders.flatMap { d -> d.listFiles()!!.filter { it.name.startsWith("error-") && it.name != "error-photo.json" } }; assertTrue(all.isNotEmpty())
        all.forEach { f ->
            val o = json(f); val name = f.parentFile!!.name + " " + f.name; val e = refused(f)
            if (o["in_stream"]?.jsonPrimitive?.boolean != true) assertEquals(name, o.s("status").toInt(), e.code)
            assertEquals(name, o.s("message"), e.message)
        }
    }
    @Test fun thoughtsInTheirOwnFieldAreNotTheAnswer() = folders.mapNotNull { d -> d.resolve("chat-thinking.sse").takeIf { it.exists() } }.let { l ->
        assertTrue(l.isNotEmpty())
        l.forEach { f ->
            val (got, e) = ask(200, f.readText(), "text/event-stream"); assertNull(e)
            assertEquals("Thinking Process:", got.filterIsInstance<ChatEvent.Reasoning>().joinToString("") { it.text }); assertEquals("four", got.filterIsInstance<ChatEvent.Delta>().joinToString("") { it.text })
        }
    }
    @Test fun onlyReasoningContentIsToBeSentBack() {
        fun echo(field: String) = ask(200, "data: {\"choices\":[{\"delta\":{\"$field\":\"Hm\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"ok\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n", "text/event-stream").first.filterIsInstance<ChatEvent.Reasoning>().single().echo
        assertTrue(echo("reasoning_content")); assertFalse(echo("reasoning"))
    }
    @Test fun aDetailThatIsAText() = assertEquals("Not this field", ask(400, """{"detail":"Not this field"}""").second?.message)
    @Test fun aPageOrAnObjectIsNotShown() = listOf("<html><h1>502 Bad Gateway</h1></html>", """{"error":{"type":"internal","trace":[1,2]}}""", """[{"loc":1}]""").forEach {
        val e = ask(502, it).second as RhException; assertEquals("Server error 502", e.message); assertTrue(e.said.isNotBlank())
    }
    /** Otherwise the 400 is taken for a model that cannot use tools. */
    @Test fun aChatThatIsTooLongIsKnownAlsoInAStream() = folders.flatMap { it.listFiles()!!.filter { f -> f.name.startsWith("error-too-long") } }.let { l ->
        assertEquals(6, l.size); l.forEach { f -> val e = refused(f); assertEquals(f.path, Overflow(json(f)["limit"]?.jsonPrimitive?.int), Overflow.parse(e.code, e.said)) }
    }
    @Test fun aFileOnTheServerIsNotTheNameOfTheModel() = listOf("/opt/models/some-4b.gguf" to "m", "C:\\\\models\\\\some.gguf" to "m", "org/some-4b" to "org/some-4b").forEach { (said, shown) ->
        val (got, e) = ask(200, """data: {"model":"$said","choices":[{"index":0,"delta":{"content":"Hi"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n", "text/event-stream"); assertNull(e)
        assertEquals(shown, got.filterIsInstance<ChatEvent.Done>().single().model)
    }
}
