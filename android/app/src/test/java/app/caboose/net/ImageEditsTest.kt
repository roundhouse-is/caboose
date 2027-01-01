package app.caboose.net

import app.caboose.data.ModelServer
import kotlinx.coroutines.runBlocking
import app.caboose.MockWebServer
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class ImageEditsTest {
    private val srv = MockWebServer()
    private val calls = AtomicInteger()
    private var answer: () -> MockResponse = { MockResponse().setResponseCode(404) }
    private var body = ""
    private var type = ""
    private var lastHeaders: Map<String, String?> = emptyMap()
    private var t = 1_000_000L
    private val listed = RhModel("edit", "image_generation", "edit", false, vision = true)
    private val unlisted = RhModel("flux", "image_generation", "flux", false)
    private val png = byteArrayOf(0x89.toByte(), 0x50, 1, 2, 3)

    @Before fun start() {
        Decide.memory = Decide.InMemory()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if ("${request.method} ${request.path}" != "POST /v1/images/edits") return MockResponse().setResponseCode(404)
                calls.incrementAndGet(); body = request.body.readString(Charsets.ISO_8859_1); type = request.getHeader("Content-Type").orEmpty()
                lastHeaders = mapOf(
                    "Cache-Control" to request.getHeader("Cache-Control"),
                    "Pragma" to request.getHeader("Pragma"),
                    "DNT" to request.getHeader("DNT"),
                    "Sec-GPC" to request.getHeader("Sec-GPC"),
                    PrivacyHeaders.ROUNDHOUSE_EPHEMERAL to request.getHeader(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL),
                )
                return answer()
            }
        }
        srv.start()
    }
    @After fun stop() { srv.shutdown(); Decide.memory = Decide.InMemory() }

    private fun code(c: Int) = MockResponse().setResponseCode(c)
    private fun client() = ImageEdits(server()) { t }
    private fun server() = ModelServer("draw", srv.url("/").toString(), key = "k")
    private fun can(m: RhModel = unlisted) = runBlocking { client().can(m) }
    private fun edit(m: RhModel = listed, seed: Long? = 7) = runBlocking { client().edit(m, listOf(png), "make the hat red", seed) }

    @Test fun aModelThatTakesPicturesIsBelievedWithoutACall() { assertTrue(can(listed)); assertEquals(0, calls.get()) }
    @Test fun theQuestionHoldsNoPicture() {
        answer = { code(400) }; assertTrue(can()); assertFalse(body.contains("filename")); assertFalse(body.contains("prompt")); assertTrue(body.contains("flux"))
        assertTrue(can()); assertEquals("a yes is kept", 1, calls.get())
    }
    @Test fun aMissingPathIsRememberedForADayAndThenTriedAgain() {
        for (c in listOf(404, 405, 501)) {
            Decide.memory = Decide.InMemory(); calls.set(0); answer = { code(c) }
            assertFalse(can()); assertFalse(can()); assertEquals("$c", 1, calls.get())
            t += 24 * 3_600_000L + 1; answer = { code(422) }
            assertTrue(can()); assertEquals(2, calls.get())
        }
    }
    @Test fun aBusyServerOrAPageThatSaysYesToAnythingTeachesNothing() {
        for (c in listOf(200, 401, 403, 429, 500, 503)) { answer = { code(c) }; assertFalse("$c", can()) }
        answer = { code(400) }; assertTrue(can())
    }
    /** Roundhouse complains about the form before it looks at the model. */
    @Test fun aListThatSaysWhoTakesPicturesIsBelievedAndNotThePath() {
        answer = { code(400) }; assertTrue(can())
        val c = ImageEdits(server(), listed = true) { t }
        assertFalse(runBlocking { c.can(unlisted) }); assertFalse(runBlocking { c.can(unlisted.copy(vision = false)) }); assertTrue(runBlocking { c.can(listed) }); assertEquals(1, calls.get())
    }
    @Test fun aModelThatLearnsToEditIsUsedAtOnce() { assertFalse(can()); assertTrue(can(unlisted.copy(vision = true))); assertEquals(1, calls.get()) }
    @Test fun whatIsKnownIsKnownPerModel() { assertFalse(can()); answer = { code(400) }; assertTrue(can(unlisted.copy(id = "other"))) }

    @Test fun aServerWithoutEditsSaysNothingAboutAnotherPathOrServer() {
        assertFalse(can()); answer = { code(422) }; assertFalse(can())
        MockWebServer().use { o ->
            val sv = ModelServer("own", o.url("/").toString()); o.enqueue(code(404)); o.enqueue(code(422))
            assertFalse(runBlocking { ImageEdits(sv) { t }.can(unlisted) }); assertTrue("another path is asked again", runBlocking { ImageEdits(sv.editsAt("/own")) { t }.can(unlisted) })
        }
        MockWebServer().use { o -> o.enqueue(code(422)); assertTrue(runBlocking { ImageEdits(ModelServer("other", o.url("/").toString())) { t }.can(unlisted) }) }
    }
    @Test fun aTypedPathIsTriedWithoutAPicture() {
        fun test() = runBlocking { ImageEdits(server()) { t }.test("flux") }
        assertEquals("Nothing answers at this path.", test()); answer = { code(401) }; assertEquals("It refused this key.", test()); answer = { code(200) }; assertNotNull(test())
        answer = { code(422) }; assertNull(test()); assertFalse(body.contains("filename")); assertTrue("known from now on", can()); assertEquals(4, calls.get())
    }

    @Test fun anEditSendsThePictureAndTheWords() {
        answer = { MockResponse().setBody("""{"data":[{"b64_json":"${Base64.getEncoder().encodeToString(byteArrayOf(9, 8, 7))}"}]}""") }
        assertArrayEquals(byteArrayOf(9, 8, 7), edit())
        assertTrue(type.startsWith("multipart/form-data"))
        fun part(name: String) = body.substringAfter("name=\"$name\"", "").substringAfter("\r\n\r\n").substringBefore("\r\n--")
        assertEquals("edit", part("model")); assertEquals("make the hat red", part("prompt")); assertEquals("7", part("seed")); assertEquals("b64_json", part("response_format"))
        assertArrayEquals(png, part("image").toByteArray(Charsets.ISO_8859_1)); assertTrue(body.contains("image/png"))
        assertFalse("the shape is the picture's own", body.contains("name=\"size\""))
    }
    @Test fun noSeedIsSentWhereNoneIsKnown() { answer = { MockResponse().setBody("""{"data":[{"b64_json":"AA=="}]}""") }; edit(seed = null); assertFalse(body.contains("name=\"seed\"")) }
    @Test fun aListedModelWithoutThePathIsLearnedFromTheFirstEdit() {
        assertThrows(NoEdits::class.java) { edit() }; assertFalse(can(listed)); assertEquals(1, calls.get())
    }
    @Test fun aRefusalIsAFaultOnlyFromAModelThatTakesPictures() {
        answer = { MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Too large"}}""") }
        assertThrows(NoEdits::class.java) { edit(unlisted) }
        assertEquals("Too large", assertThrows(RhException::class.java) { edit(listed) }.message)
        answer = { code(429) }; assertThrows(RhException::class.java) { edit(unlisted) }
    }

    @Test fun ephemeralEditAndProbeSendPrivacyHeadersAndRejectInvalidProxy() {
        val expected = mapOf(
            "Cache-Control" to "no-store",
            "Pragma" to "no-cache",
            "DNT" to "1",
            "Sec-GPC" to "1",
            PrivacyHeaders.ROUNDHOUSE_EPHEMERAL to "1",
        )
        val c = ImageEdits(server(), ephemeral = true) { t }
        answer = { code(400) }
        assertTrue(runBlocking { c.can(unlisted) })
        assertEquals(expected, lastHeaders)

        lastHeaders = emptyMap()
        answer = { MockResponse().setBody("""{"data":[{"b64_json":"AA=="}]}""") }
        runBlocking { c.edit(listed, listOf(png), "make the hat red", 7) }
        assertEquals(expected, lastHeaders)

        val before = calls.get()
        val bad = ImageEdits(server(), ephemeral = true, proxyUrl = "ftp://bad") { t }
        assertThrows(RhException::class.java) { runBlocking { bad.edit(listed, listOf(png), "make the hat red", 7) } }
        assertEquals(before, calls.get())
    }
}
