package app.caboose.agent

import app.caboose.MockWebServer
import app.caboose.data.FakePrefs
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.Rh
import app.caboose.net.RhModel
import app.caboose.net.ToolCheck
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Inflater

/** `tool-probe.json` and `tool-probe.png` are shared with the iPhone app. A stand-in server checks the model behaviours. */
class ModelCheckTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val compactJson = Json { encodeDefaults = false }
    private val all = Json.parseToJsonElement(javaClass.getResource("/tool-probe.json")!!.readText()).jsonObject
    private val cases = all.getValue("cases").jsonArray.map { it.jsonObject }
    private val sharedPng = javaClass.getResourceAsStream("/tool-probe.png")!!.use { it.readBytes() }

    @After fun resetCatalog() {
        Catalog.lists.value.keys.toList().forEach { Catalog.forget(it) }
        Catalog.chat.value = ModelServer.FIRST
    }

    private fun ModelCheck.Companion.of(o: JsonObject): ModelCheck {
        val base = ModelCheck(
            tools = o.getValue("tools").jsonPrimitive.content,
            json = o.getValue("json").jsonPrimitive.boolean,
            photo = o.getValue("photo").jsonPrimitive.content,
        )
        val encoded = Json.encodeToString(ModelCheck.serializer(), base)
        val patched = JsonObject(
            Json.parseToJsonElement(encoded).jsonObject +
                ("version" to JsonPrimitive(ModelCheck.CURRENT_VERSION)) +
                ("restraint" to JsonPrimitive(o["restraint"]?.jsonPrimitive?.content ?: ModelCheck.UNKNOWN)) +
                ("jsonUnknown" to JsonPrimitive(o["jsonUnknown"]?.jsonPrimitive?.boolean == true)),
        )
        return json.decodeFromString(ModelCheck.serializer(), patched.toString())
    }

    private fun decodeFromJson(raw: String): SavedList =
        json.decodeFromString(SavedList.serializer(), raw)

    private fun checkJson(check: ModelCheck): JsonObject =
        Json.parseToJsonElement(compactJson.encodeToString(ModelCheck.serializer(), check)).jsonObject

    @Test fun plainLinesAndSelfHelpSummaryMatchTheSharedCases() {
        assertTrue(cases.isNotEmpty())
        cases.forEach { c ->
            val check = ModelCheck.of(c.getValue("check").jsonObject)
            val name = c.getValue("name").jsonPrimitive.content
            assertEquals(name, c.getValue("lines").jsonArray.map { it.jsonPrimitive.content }, check.lines())
            assertEquals(name, c.getValue("summary").jsonPrimitive.content, check.summary())
            assertEquals(name, c["unrestrained"]?.jsonPrimitive?.boolean == true, check.unrestrained)
        }
    }

    @Test fun aMeasuredCheckBeatsTheListAndHidesOrOffersFeatures() {
        val srv = ModelServer("first", "http://127.0.0.1:1")
        cases.forEach { c ->
            val name = c.getValue("name").jsonPrimitive.content
            val model = c.getValue("model").jsonPrimitive.content
            val check = ModelCheck.of(c.getValue("check").jsonObject)
            val listed = c.getValue("listed").jsonObject
            val modelRow = RhModel(model, "text", model, alias = false,
                tools = listed.getValue("tools").jsonPrimitive.boolean,
                vision = listed.getValue("vision").jsonPrimitive.boolean)
            val list = SavedList(models = listOf(modelRow), state = ListState.Full, url = srv.url, checks = mapOf(model to check))
            val s = Settings(servers = listOf(srv), jobs = mapOf(ModelJob.Chat to app.caboose.data.JobPick(srv.id, model)))
            val caps = Caps.of(s, mapOf(srv.id to list), phone = false)
            val want = c.getValue("caps").jsonObject
            assertEquals("$name tools", want.getValue("tools").jsonPrimitive.boolean, caps.tools)
            assertEquals("$name research", want.getValue("research").jsonPrimitive.boolean, caps.research)
            assertEquals("$name vision", want.getValue("vision").jsonPrimitive.boolean, caps.vision)
            assertEquals("$name visionKnown", want.getValue("visionKnown").jsonPrimitive.boolean, caps.visionKnown)
            val wantWords = if (check.tools == "unknown") true else c.getValue("words").jsonPrimitive.boolean
            assertEquals("$name words", wantWords, Router.wordsAllowed(list, model))
            val measured = when (check.tools) {
                ModelCheck.YES -> Tri.Yes
                "unknown" -> null
                else -> Tri.No
            }
            val wantSupport = measured ?: Tri.Yes
            assertEquals("$name measured support", wantSupport, Router.toolSupport(Tri.Unknown, model, list.models, measured))
        }
    }

    @Test fun aModelThatCallsToolsIsMeasuredYes() = MockWebServer().use { s ->
        val bodies = java.util.Collections.synchronizedList(mutableListOf<JsonObject>())
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                bodies += body
                val tools = body["tools"] as? JsonArray
                return when {
                    !tools.isNullOrEmpty() && body.toString().contains(""""content":"Hi"""") -> sse("""{"choices":[{"delta":{"content":"Hello!"}}]}""", """{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
                    !tools.isNullOrEmpty() -> sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"probe_value","arguments":"{\"value\":\"ok\"}"}}]}}]}""", """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""")
                    body.toString().contains("image_url") -> sse("""{"choices":[{"delta":{"content":"red"}}]}""")
                    else -> sse("""{"choices":[{"delta":{"content":"{\"ok\": true}"}}]}""")
                }
            }
        }
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "lantern-call", null) }
        val want = case("calls_tools")
        assertEquals(ModelCheck.of(want.getValue("check").jsonObject), check.copy(at = 0))
        assertEquals(3, checkJson(check)["version"]?.jsonPrimitive?.intOrNull)
        assertEquals(4, bodies.size)
        assertTrue("tool probe sends one tool", (bodies[0]["tools"] as JsonArray).size == 1)
        assertTrue("restraint probe sends Hi with tool", bodies[1].toString().contains(""""content":"Hi"""") && (bodies[1]["tools"] as JsonArray).size == 1)
        assertTrue("photo probe sends a photo", bodies[3].toString().contains("image_url"))
        assertEquals("tool probe max_tokens", 1024, bodies[0]["max_tokens"]?.jsonPrimitive?.intOrNull)
        assertEquals("restraint probe max_tokens", 1024, bodies[1]["max_tokens"]?.jsonPrimitive?.intOrNull)
        assertEquals("json probe max_tokens", 1024, bodies[2]["max_tokens"]?.jsonPrimitive?.intOrNull)
        assertEquals("photo probe max_tokens", 1024, bodies[3]["max_tokens"]?.jsonPrimitive?.intOrNull)
    }

    @Test fun aModelThatCallsAToolOnHiFailsRestraint() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                return when {
                    body["tools"] != null -> sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"probe_value","arguments":"{\"value\":\"ok\"}"}}]}}]}""", """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""")
                    body.toString().contains("image_url") -> sse("""{"choices":[{"delta":{"content":"red"}}]}""")
                    else -> sse("""{"choices":[{"delta":{"content":"{\"ok\": true}"}}]}""")
                }
            }
        }
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "spark-eager", null) }
        val want = case("calls_unasked")
        assertEquals(ModelCheck.of(want.getValue("check").jsonObject), check.copy(at = 0))
        assertTrue(check.unrestrained)
        assertEquals("Uses tools: yes, but calls them when not asked", check.toolLine())
    }

    @Test fun oldV2StoredCheckWithoutRestraintIsDropped() {
        val srv = ModelServer("first", "http://127.0.0.1:1")
        val oldRaw = """{"models":[{"id":"spark-eager","modality":"text","name":"spark-eager","alias":false}],"state":"Full","url":"${srv.url}","checks":{"spark-eager":{"version":2,"at":1,"tools":"yes","json":true,"photo":"yes"}}}"""
        val decoded = decodeFromJson(oldRaw)
        assertNull("stale v2 check must not be returned", decoded.check("spark-eager"))
    }

    @Test fun sentPhotoMatchesSharedValidPngAndDecodesStrictly() = MockWebServer().use { s ->
        val bodies = java.util.Collections.synchronizedList(mutableListOf<JsonObject>())
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                bodies += body
                return when {
                    body["tools"] != null -> sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"probe_value","arguments":"{\"value\":\"ok\"}"}}]}}]}""", """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""")
                    body.toString().contains("image_url") -> sse("""{"choices":[{"delta":{"content":"red"}}]}""", """{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
                    else -> sse("""{"choices":[{"delta":{"content":"{\"ok\": true}"}}]}""", """{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
                }
            }
        }
        runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "lantern-call", null) }
        val photoBody = bodies.single { it.toString().contains("image_url") }
        val parts = photoBody.getValue("messages").jsonArray[0].jsonObject.getValue("content").jsonArray
        val dataUrl = parts.first { it.jsonObject["type"]?.jsonPrimitive?.content == "image_url" }
            .jsonObject.getValue("image_url").jsonObject.getValue("url").jsonPrimitive.content
        assertTrue(dataUrl.startsWith("data:image/png;base64,"))
        val sentBytes = Base64.getDecoder().decode(dataUrl.removePrefix("data:image/png;base64,"))
        val (w, h) = decodePngStrictly(sentBytes)
        assertEquals(16, w)
        assertEquals(16, h)
        assertArrayEquals("sent PNG matches shared tool-probe.png", sharedPng, sentBytes)
    }

    @Test fun lengthWithoutOutputIsUnknownForEachProbeAndNeverRoutesPhotosAway() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                sse(
                    """{"choices":[{"delta":{"reasoning_content":"let me think about this first"}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"length"}]}""",
                )
        }
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "amber-think", null) }
        assertEquals("unknown", check.tools)
        assertEquals("unknown", check.photo)
        assertFalse(check.json)
        assertEquals(
            listOf(
                "Uses tools: could not tell, it ran out of room",
                "Reads photos: could not tell, it ran out of room",
                "Answers in JSON: could not tell, it ran out of room",
            ),
            check.lines(),
        )
        val srv = ModelServer("first", "http://127.0.0.1:1")
        val list = SavedList(
            models = listOf(
                RhModel("amber-think", "text", "amber-think", alias = false, tools = null, vision = null),
                RhModel("vision", "text", "vision", alias = true, vision = true, pool = true),
            ),
            state = ListState.Full,
            url = srv.url,
            checks = mapOf("amber-think" to check),
        )
        Catalog.chat.value = srv.id
        Catalog.put(srv.id, list)
        val settings = Settings(servers = listOf(srv), jobs = mapOf(ModelJob.Chat to app.caboose.data.JobPick(srv.id, "amber-think")))
        assertEquals(Tri.Unknown, Router.vision("amber-think", list))
        assertEquals("amber-think", Router.pick(Action.Vision, settings).model)
        assertNull(Router.photos(settings))
        assertTrue(Caps.of(settings, mapOf(srv.id to list), phone = false).vision)
        assertTrue(app.caboose.ui.Spare.reads(app.caboose.data.JobPick(srv.id, "amber-think"), photo = true, mapOf(srv.id to list)))
    }

    @Test fun inlineThinkEndingByLengthIsUnknown() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                sse(
                    """{"choices":[{"delta":{"content":"considering the prompt.</think>"}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"length"}]}""",
                )
        }
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "amber-think", null) }
        assertEquals("unknown", check.tools)
        assertEquals("unknown", check.photo)
        assertEquals("Answers in JSON: could not tell, it ran out of room", check.jsonLine())
    }

    @Test fun photo400AboutImageBytesIsNotRefusedWhile413To422AndCapabilityErrorsAre() {
        fun photoFor(code: Int, message: String): String = MockWebServer().use { s ->
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    return when {
                        body.toString().contains("image_url") -> MockResponse().setResponseCode(code)
                            .setBody(buildJsonObject { putJsonObject("error") { put("message", message) } }.toString())
                        body["tools"] != null -> sse("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"probe_value","arguments":"{\"value\":\"ok\"}"}}]}}]}""", """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""")
                        else -> sse("""{"choices":[{"delta":{"content":"{\"ok\": true}"}}]}""", """{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
                    }
                }
            }
            runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "m", null).photo }
        }
        assertEquals(ModelCheck.NO, photoFor(400, "invalid PNG pixel stream: IDAT: incorrect data check"))
        assertEquals(ModelCheck.NO, photoFor(400, "Unsupported image format: webp is not supported"))
        assertEquals(ModelCheck.REFUSED, photoFor(400, "image input is not supported"))
        assertEquals(ModelCheck.REFUSED, photoFor(413, "request entity too large"))
        assertEquals(ModelCheck.REFUSED, photoFor(415, "unsupported media type"))
        assertEquals(ModelCheck.REFUSED, photoFor(422, "unprocessable entity"))
    }

    @Test fun oldStoredCheckWithoutVersionIsDroppedAndDoesNotRoutePhotosAway() {
        val srv = ModelServer("first", "http://127.0.0.1:1")
        val oldRaw = """{"models":[{"id":"amber-think","modality":"text","name":"amber-think","alias":false},{"id":"vision","modality":"text","name":"vision","alias":true,"vision":true,"pool":true}],"state":"Full","url":"${srv.url}","checks":{"amber-think":{"at":1,"tools":"refused","json":false,"photo":"refused"}}}"""
        val decoded = decodeFromJson(oldRaw)
        assertNull("stale check must not be returned", decoded.check("amber-think"))
        val sp = FakePrefs(mapOf("first" to oldRaw))
        Catalog.attach(sp, listOf(srv))
        val attached = Catalog.lists.value.getValue("first")
        assertTrue("stale check must be dropped on attach", attached.checks.isEmpty())
        Catalog.chat.value = srv.id
        val settings = Settings(servers = listOf(srv), jobs = mapOf(ModelJob.Chat to app.caboose.data.JobPick(srv.id, "amber-think")))
        assertEquals(Tri.Unknown, Router.vision("amber-think", attached))
        assertNull(Router.photos(settings))
        assertTrue(Caps.of(settings, mapOf(srv.id to attached), phone = false).vision)
        val after = SavedList(models = attached.models, state = ListState.Full, url = srv.url).after(decoded)
        assertTrue("stale check must not carry over on refresh", after.checks.isEmpty())
    }

    @Test fun aModelThatWritesTheCallAsTextIsMeasuredText() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val text = when {
                    body["tools"] != null && body.toString().contains(""""content":"Hi"""") -> "Hello!"
                    body["tools"] != null -> """probe_value(value="ok")"""
                    body.toString().contains("image_url") -> "red"
                    else -> """{"ok": true}"""
                }
                val quoted = Json.encodeToString(JsonPrimitive(text))
                return sse("""{"choices":[{"delta":{"content":$quoted}}]}""")
            }
        }
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "harbor-text", null) }
        val want = case("writes_call_as_text")
        assertEquals(ModelCheck.of(want.getValue("check").jsonObject), check.copy(at = 0))
        assertFalse("words are allowed for a text-call model", !Router.wordsAllowed(SavedList(checks = mapOf("harbor-text" to check)), "harbor-text"))
    }

    @Test fun aModelThatRefusesIsMeasuredNoAndHidesTools() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                return when {
                    body["tools"] != null -> MockResponse().setResponseCode(400).setBody("""{"error":{"message":"tools are not supported"}}""")
                    body.toString().contains("image_url") -> MockResponse().setResponseCode(400).setBody("""{"error":{"message":"image input is not supported"}}""")
                    else -> sse("""{"choices":[{"delta":{"content":"I can answer only in words."}}]}""")
                }
            }
        }
        val list = SavedList(models = listOf(RhModel("copper-refuse", "text", "copper-refuse", alias = false, tools = true, vision = true)), state = ListState.Full, url = "http://127.0.0.1:1")
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "copper-refuse", list) }
        val want = case("refuses")
        assertEquals(ModelCheck.of(want.getValue("check").jsonObject), check.copy(at = 0))
        assertFalse(Router.wordsAllowed(SavedList(checks = mapOf("copper-refuse" to check)), "copper-refuse"))
    }

    @Test fun aListThatSaysNoPhotoSkipsThePhotoRequest() = MockWebServer().use { s ->
        val bodies = java.util.Collections.synchronizedList(mutableListOf<JsonObject>())
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                bodies += body
                val text = when {
                    body["tools"] != null && body.toString().contains(""""content":"Hi"""") -> """{"choices":[{"delta":{"content":"Hello!"}}]}"""
                    body["tools"] != null -> """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"probe_value","arguments":"{\"value\":\"ok\"}"}}]}}]}"""
                    else -> """{"choices":[{"delta":{"content":"{\"ok\": true}"}}]}"""
                }
                return sse(text, """{"choices":[{"delta":{},"finish_reason":"stop"}]}""")
            }
        }
        val list = SavedList(models = listOf(RhModel("delta-unknown", "text", "delta-unknown", alias = false, vision = false)), state = ListState.Full)
        val check = runBlocking { ToolCheck.check(Rh(ModelServer("x", s.url("/").toString(), key = "k")), "delta-unknown", list) }
        val want = case("server_says_no_photo")
        assertEquals(ModelCheck.of(want.getValue("check").jsonObject), check.copy(at = 0))
        assertEquals(3, bodies.size)
        assertFalse(bodies.any { it.toString().contains("image_url") })
    }

    private fun decodePngStrictly(bytes: ByteArray): Pair<Int, Int> {
        val sig = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)
        assertTrue("PNG signature", bytes.size > 8 && bytes.copyOfRange(0, 8).contentEquals(sig))
        var pos = 8
        var width = 0
        var height = 0
        var bpp = 0
        val idat = ByteArrayOutputStream()
        var sawEnd = false
        while (pos < bytes.size) {
            assertTrue("chunk header fits", pos + 12 <= bytes.size)
            val len = ByteBuffer.wrap(bytes, pos, 4).int
            assertTrue("chunk length non-negative", len >= 0 && pos + 12 + len <= bytes.size)
            val typeBytes = bytes.copyOfRange(pos + 4, pos + 8)
            val type = String(typeBytes, Charsets.US_ASCII)
            val data = bytes.copyOfRange(pos + 8, pos + 8 + len)
            val storedCrc = ByteBuffer.wrap(bytes, pos + 8 + len, 4).int.toLong() and 0xffffffffL
            val crc = CRC32().apply { update(typeBytes); update(data) }.value
            assertEquals("CRC32 for $type", crc, storedCrc)
            when (type) {
                "IHDR" -> {
                    val buf = ByteBuffer.wrap(data)
                    width = buf.int
                    height = buf.int
                    val depth = buf.get().toInt() and 0xff
                    val color = buf.get().toInt() and 0xff
                    assertEquals("bit depth", 8, depth)
                    bpp = when (color) { 2 -> 3; 6 -> 4; else -> fail("unsupported color type $color").let { 0 } }
                    assertEquals("compression", 0, buf.get().toInt())
                    assertEquals("filter", 0, buf.get().toInt())
                    assertEquals("interlace", 0, buf.get().toInt())
                }
                "IDAT" -> idat.write(data)
                "IEND" -> { sawEnd = true; pos += 12 + len; break }
            }
            pos += 12 + len
        }
        assertTrue("saw IEND", sawEnd)
        assertEquals("no trailing bytes", bytes.size, pos)
        assertTrue("valid dimensions", width > 0 && height > 0)
        val inflater = Inflater(false)
        try {
            inflater.setInput(idat.toByteArray())
            val out = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                assertTrue("zlib stream makes progress", n > 0 || !inflater.needsInput())
                if (n == 0 && inflater.needsInput()) fail("truncated zlib stream")
                out.write(buf, 0, n)
            }
            assertEquals("no trailing zlib bytes", 0, inflater.remaining)
            val pixels = out.toByteArray()
            val stride = 1 + width * bpp
            assertEquals("decompressed size", height * stride, pixels.size)
            for (y in 0 until height) {
                val filter = pixels[y * stride].toInt() and 0xff
                assertTrue("valid filter byte", filter in 0..4)
            }
        } finally {
            inflater.end()
        }
        return width to height
    }

    private fun case(name: String) = cases.single { it.getValue("name").jsonPrimitive.content == name }

    private fun sse(vararg chunks: String): MockResponse = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        chunks.joinToString("\n\n") { "data: $it" } + "\n\ndata: [DONE]\n\n")
}
