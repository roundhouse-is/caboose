package app.caboose.net

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class McpSessionTest {
    private val srv = MockWebServer()
    private val methods = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var live = "s1"
    private var lost = { MockResponse().setResponseCode(404) }
    private var answer: (String, JsonObject) -> MockResponse? = { _, _ -> null }

    @Before fun up() {
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method != "POST") return MockResponse().setResponseCode(405)
                val o = Json.parseToJsonElement(request.body.readUtf8()).jsonObject; val m = o["method"]!!.jsonPrimitive.content
                methods += m
                if (m == "initialize") return ok(o, "{}").setHeader("Mcp-Session-Id", live)
                if (request.getHeader("Mcp-Session-Id") != live) return lost()
                if (m.startsWith("notifications/")) return MockResponse().setResponseCode(202)
                return answer(m, o) ?: ok(o, """{"content":[{"type":"text","text":"done"}]}""")
            }
        }
        srv.start()
    }
    @After fun down() = srv.shutdown()
    private fun ok(o: JsonObject, result: String) = MockResponse().setHeader("Content-Type", "application/json").setBody("""{"jsonrpc":"2.0","id":${o["id"]},"result":$result}""")
    private val c by lazy { McpClient(srv.url("/mcp").toString(), "") }
    private fun call() = runBlocking { c.call("t", buildJsonObject { }) }

    @Test fun aServerThatLostTheSessionGetsANewOne() {
        assertEquals("done", call()); live = "s2"; assertEquals("done", call())
        assertEquals(2, methods.count { it == "initialize" }); assertEquals(3, methods.count { it == "tools/call" })
    }
    @Test fun someServersSayItWithA400() {
        call(); live = "s2"; lost = { MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Bad Request: No valid session ID provided"}}""") }
        assertEquals("done", call())
    }
    @Test fun aServerThatKeepsForgettingIsNotAskedForGood() {
        call(); answer = { _, _ -> MockResponse().setResponseCode(404) }
        val e = runCatching { call() }.exceptionOrNull()
        assertEquals(404, (e as RhException).code); assertEquals(3, methods.count { it == "tools/call" })
    }
    @Test fun everyPageOfALongListIsRead() = runBlocking {
        answer = { m, o -> if (m != "tools/list") null else when (o["params"]!!.jsonObject["cursor"]?.jsonPrimitive?.content) {
            null -> ok(o, """{"tools":[{"name":"one"}],"nextCursor":"p2"}"""); "p2" -> ok(o, """{"tools":[{"name":"two"}],"nextCursor":"p3"}"""); else -> ok(o, """{"tools":[{"name":"three"}]}""") } }
        assertEquals(listOf("one", "two", "three"), c.tools().map { it.name })
    }
    @Test fun aPictureInAToolAnswerIsKept() = runBlocking {
        answer = { m, o -> if (m == "tools/call") ok(o, """{"content":[{"type":"text","text":"snap"},{"type":"image","data":"AQID","mimeType":"image/jpeg"}]}""") else null }
        val r = c.callWithPictures("t", buildJsonObject { })
        assertEquals("snap", r.text)
        assertArrayEquals(byteArrayOf(1, 2, 3), r.pictures.single())
    }
    @Test fun aBadOrTooLargePictureIsNotKept() = runBlocking {
        val big = "A".repeat((app.caboose.documents.WebPicture.MAX_BYTES * 4 / 3 + 16).toInt())
        answer = { m, o -> if (m == "tools/call") ok(o, """{"content":[{"type":"text","text":"snap"},{"type":"image","data":"%%%","mimeType":"image/jpeg"},{"type":"image","data":"AQID","mimeType":"application/pdf"},{"type":"image","data":"$big","mimeType":"image/jpeg"}]}""") else null }
        val r = c.callWithPictures("t", buildJsonObject { })
        assertTrue(r.pictures.isEmpty())
        assertEquals("one line for each, whatever is wrong with it", 3, r.text.lines().count { it.startsWith("[A picture came from the service but") })
        assertTrue(r.text, r.text.startsWith("snap\n"))
    }
    @Test fun anAnswerThatNeverEndsIsNotReadWhole() = runBlocking {
        answer = { m, o -> if (m == "tools/call") ok(o, """{"content":[{"type":"text","text":"${"a".repeat(25_000_000)}"}]}""") else null }
        val e = runCatching { c.callWithPictures("t", buildJsonObject { }) }.exceptionOrNull()
        assertTrue("$e", e?.message.orEmpty().contains("more than Caboose can read at once"))
    }
    @Test fun aToolsTitleIsReadFromEitherPlace() = runBlocking {
        answer = { m, o -> if (m == "tools/list") ok(o, """{"tools":[{"name":"a","title":"Top"},{"name":"b","title":"","annotations":{"title":"Inner"}},{"name":"c"}]}""") else null }
        assertEquals(listOf("Top", "Inner", ""), c.tools().map { it.title })
    }
    @Test(timeout = 10_000) fun aServerThatRepeatsACursorEnds() = runBlocking {
        answer = { m, o -> if (m == "tools/list") ok(o, """{"tools":[{"name":"one"}],"nextCursor":"same"}""") else null }
        assertTrue(c.tools().size in 1..2)
    }
    @Test fun callsThatStartTogetherOpenOneSession() = runBlocking {
        List(4) { async(Dispatchers.Default) { c.call("t", buildJsonObject { }) } }.awaitAll()
        assertEquals(1, methods.count { it == "initialize" })
    }
    /** The body trickles in, so the stop comes while it is being read and not before the first byte. */
    @Test(timeout = 10_000) fun stopEndsACallWhoseAnswerIsStillComing() = runBlocking {
        answer = { _, o -> ok(o, """{"content":[]}""").throttleBody(1, 1, java.util.concurrent.TimeUnit.SECONDS) }
        val reading = CompletableDeferred<Unit>()
        val http = Http.client.newBuilder().eventListener(object : okhttp3.EventListener() { override fun responseBodyStart(call: okhttp3.Call) { if ("tools/call" in methods) reading.complete(Unit) } }).build()
        val c = McpClient(srv.url("/mcp").toString(), "", http = http)
        val j = launch(Dispatchers.Default) { c.call("t", buildJsonObject { }) }
        reading.await(); val t0 = System.nanoTime(); j.cancelAndJoin()
        assertTrue("took ${(System.nanoTime() - t0) / 1_000_000} ms", (System.nanoTime() - t0) / 1_000_000 < 1_500)
    }
}
