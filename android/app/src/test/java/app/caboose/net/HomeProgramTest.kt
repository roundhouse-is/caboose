package app.caboose.net

import app.caboose.agent.*
import app.caboose.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/**
 * Programs on one's own computer, from the files under `servers/`, which are recorded from real ones.
 */
class HomeProgramTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) } }
    private fun file(name: String) = javaClass.getResource("/servers/$name")!!.readText()
    private class Home(val pages: MutableMap<String, String>) : Dispatcher() {
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        var onLoad: () -> MockResponse = { MockResponse().setBody("{}") }
        var none: () -> MockResponse = { MockResponse().setResponseCode(404) }
        override fun dispatch(request: RecordedRequest): MockResponse {
            val at = request.path!!.replace("//", "/"); asked += "${request.method} $at"
            return if (request.method == "POST") onLoad() else pages[at]?.let { MockResponse().setBody(it) } ?: none()
        }
    }
    private val lemonade get() = mutableMapOf("/v1/models" to file("lemonade/models.json"), "/v1/health" to file("lemonade/health.json"), "/" to "<html></html>", "/api/tags" to """{"models":[]}""")
    private val ollama get() = mutableMapOf("/v1/models" to file("ollama/models.json"), "/" to "Ollama is running", "/api/tags" to file("ollama-tags/models.json"), "/api/ps" to file("ollama/ps.json"))
    private fun <T> on(home: Home, f: suspend (ModelServer) -> T): T = MockWebServer().use { s -> s.dispatcher = home; runBlocking { f(ModelServer("first", s.url("/").toString().trimEnd('/'))) } }
    private fun look(home: Home) = (on(home) { Rh(it).look() } as Checked.Listed).list
    private fun SavedList.m(id: String) = models.first { it.id == id }

    @Test fun lemonadeIsKnownByItsListAndSaysWhatIsLoaded() {
        look(Home(lemonade)).let { l -> assertEquals(HomeProgram.Lemonade, l.program); assertEquals(false, l.m("Qwen3.5-4B-GGUF").loaded); assertEquals("the largest is no promise", 0, l.m("Qwen3.5-4B-GGUF").ctx) }
        val l = look(Home(lemonade.also { it["/v1/health"] = file("lemonade/health-loaded.json") }))
        assertEquals(40_960, l.m("Qwen3-0.6B-GGUF").ctx); assertEquals(true, l.m("Qwen3-0.6B-GGUF").loaded); assertEquals(false, l.m("Qwen3.5-4B-GGUF").loaded)
        assertEquals(ListState.Full, l.state); ModelJob.entries.forEach { assertTrue(it.key, l.forJob(it).isNotEmpty()) }
    }
    @Test fun ollamaSaysMoreOnItsOwnPages() {
        val l = look(Home(ollama)); assertEquals(HomeProgram.Ollama, l.program); assertEquals(ListState.Full, l.state)
        l.m("qwen3.5:4b").let { assertEquals(true, it.tools); assertEquals(true, it.vision); assertEquals(4_096, it.ctx); assertEquals(true, it.loaded) }
        l.m("qwen3:0.6b").let { assertEquals(true, it.tools); assertEquals(false, it.vision); assertEquals("the largest is no promise", 0, it.ctx); assertEquals(false, it.loaded) }
    }
    @Test fun anOldOllamaKeepsItsNames() = look(Home(ollama.also { it.remove("/api/tags"); it.remove("/api/ps") })).let { assertEquals(ListState.Names, it.state); assertEquals(HomeProgram.Ollama, it.program); assertNull(it.models[0].vision) }
    @Test fun anOlderOllamaIsAskedAboutEachModel() {
        val h = Home(ollama.also { it["/api/tags"] = """{"models":[{"name":"qwen3.5:4b"},{"name":"qwen3:0.6b"}]}""" }); h.onLoad = { MockResponse().setBody("""{"capabilities":["completion","vision"]}""") }
        val l = look(h); assertEquals(ListState.Full, l.state); assertTrue(l.models.all { it.vision == true && it.tools == false }); assertEquals(listOf("POST /api/show"), h.asked.filter { it.startsWith("POST") }.distinct())
    }
    /** LM Studio has an answer with status 200 for every path it does not know. */
    private fun lmStudio(vararg pages: Pair<String, String>) = Home(mutableMapOf("/v1/models" to file("lmstudio/models.json"), *pages)).also { it.none = { MockResponse().setBody(NONE) } }
    private val unloaded = file("lmstudio-v1/models.json").let { Json.parseToJsonElement(it).jsonObject }.let { o ->
        buildJsonObject { put("models", JsonArray(o.getValue("models").jsonArray.map { JsonObject(it.jsonObject + ("loaded_instances" to JsonArray(emptyList()))) })) }.toString() }
    @Test fun lmStudioSaysMoreOnItsOwnPage() {
        val l = look(lmStudio("/api/v1/models" to file("lmstudio-v1/models.json"))); assertEquals(HomeProgram.LmStudio, l.program)
        l.m("qwen3.5-4b").let { assertEquals(8_192, it.ctx); assertEquals(true, it.loaded); assertEquals(true, it.vision); assertEquals(true, it.tools) }
        l.m("qwen3-0.6b").let { assertEquals(0, it.ctx); assertEquals(false, it.loaded); assertEquals(false, it.vision) }
        assertEquals("the embedding model cannot chat", listOf("qwen3-0.6b", "qwen3.5-4b"), l.forJob(ModelJob.Chat).map { it.id })
        val old = look(lmStudio("/api/v0/models" to file("lmstudio-v0/models.json"))); assertEquals(HomeProgram.LmStudio, old.program); old.m("qwen3.5-4b").let { assertEquals(8_192, it.ctx); assertEquals(true, it.tools) }
        assertNull("a path it does not know is no answer", look(lmStudio()).program)
    }
    /** Loading a model twice there makes a second one with a name of its own. */
    @Test fun aSecondCopyInLmStudioHasItsOwnWindow() {
        val two = """{"models":[{"type":"llm","key":"a","capabilities":{"vision":true,"trained_for_tool_use":true},"loaded_instances":[{"id":"a","config":{"context_length":8192}},{"id":"a:2","config":{"context_length":32768}}],"max_context_length":262144}]}"""
        val l = look(Home(mutableMapOf("/v1/models" to """{"data":[{"id":"a"},{"id":"a:2"}]}""", "/api/v1/models" to two)))
        assertEquals(listOf(8_192, 32_768), l.models.map { it.ctx }); assertTrue(l.models.all { it.vision == true && it.loaded == true })
    }
    @Test fun aLookNeverLoadsAModel() = listOf(Home(lemonade), Home(ollama), lmStudio("/api/v1/models" to unloaded)).forEach { h -> look(h); assertTrue(h.asked.toString(), h.asked.all { it.startsWith("GET ") }) }
    @Test fun anyOtherServerIsAskedForNothingMore() {
        val h = Home(mutableMapOf("/v1/models" to """{"data":[{"id":"a","modality":"text"}]}""")); assertNull(look(h).program); assertEquals(1, h.asked.count { it == "GET /v1/models" }); assertTrue(h.asked.none { "/api/" in it || "health" in it })
        assertNull("names only, and no page of these programs", look(Home(mutableMapOf("/v1/models" to file("koboldcpp/models.json"), "/api/tags" to file("ollama-tags/models.json")))).program)
    }
    @Test fun aProgramWithoutModelsHasAName() {
        val none = """{"object":"list","data":[]}"""
        assertEquals(HomeProgram.Lemonade, on(Home(lemonade.also { it["/v1/models"] = none })) { assertEquals(Checked.Empty, Rh(it).look()); Rh(it).program() })
        assertEquals(HomeProgram.Ollama, on(Home(ollama.also { it["/v1/models"] = none })) { Rh(it).program() }); assertNull(on(Home(mutableMapOf("/v1/models" to none))) { Rh(it).program() })
    }

    // ---- before a message ----
    private fun before(h: Home, model: String, said: MutableList<String> = mutableListOf(), then: () -> Unit = {}) = on(h) { sv ->
        Catalog.put("first", (Rh(sv).look() as Checked.Listed).list.copy(url = sv.url)); h.asked.clear(); then()
        HomeStart.before(sv, Rh(sv), model) { said += it }; Catalog.lists.value["first"]!!.m(model)
    }
    @Test fun aModelThatIsNotLoadedIsStartedAndTheTurnKnowsItsWindow() {
        val h = Home(lemonade); val said = mutableListOf<String>()
        h.onLoad = { h.pages["/v1/health"] = """{"all_models_loaded":[{"model_name":"Qwen3.5-4B-GGUF","recipe_options":{"ctx_size":4096}}]}"""; MockResponse().setBody(file("lemonade/load.json")) }
        val m = before(h, "Qwen3.5-4B-GGUF", said); assertEquals(4_096, m.ctx); assertEquals(true, m.loaded); assertEquals(listOf(HomeStart.STARTING, "Thinking"), said); assertEquals(1, h.asked.count { it == "POST /v1/load" })
        val o = Home(ollama.also { it["/api/ps"] = """{"models":[]}""" }); o.onLoad = { o.pages["/api/ps"] = file("ollama/ps.json"); MockResponse().setBody("{}") }
        assertEquals(4_096, before(o, "qwen3.5:4b").ctx); assertEquals(1, o.asked.count { it == "POST /api/generate" })
    }
    /** A model that its load request started stays in memory for good. One that a request needed leaves after an hour. */
    @Test fun lmStudioLoadsAModelThatItWillUnloadByItself() {
        val h = lmStudio("/api/v1/models" to unloaded); val said = mutableListOf<String>(); h.onLoad = { h.pages["/api/v1/models"] = file("lmstudio-v1/models.json"); MockResponse().setBody("{}") }
        val m = before(h, "qwen3.5-4b", said); assertEquals(8_192, m.ctx); assertEquals(listOf(HomeStart.STARTING, "Thinking"), said); assertEquals(listOf("POST /v1/completions"), h.asked.filter { it.startsWith("POST") })
    }
    @Test fun aLoadedModelIsNotStartedAgain() {
        val h = Home(lemonade.also { it["/v1/health"] = file("lemonade/health-loaded.json") }); val said = mutableListOf<String>()
        before(h, "Qwen3-0.6B-GGUF", said); assertTrue(said.isEmpty()); assertTrue(h.asked.none { it.startsWith("POST") })
    }
    @Test fun aModelThatCannotStartSaysWhy() {
        val h = Home(lemonade); h.onLoad = { MockResponse().setResponseCode(500).setBody("""{"error":{"message":"Not enough memory"}}""") }
        assertEquals("Lemonade could not start Qwen3.5-4B-GGUF. It said: Not enough memory", runCatching { before(h, "Qwen3.5-4B-GGUF") }.exceptionOrNull()?.message)
    }
    @Test fun aServerThatDoesNotSayWhatIsLoadedIsLeftAlone() { val h = Home(lemonade); before(h, "Qwen3.5-4B-GGUF") { h.pages.remove("/v1/health") }; assertTrue(h.asked.none { it.startsWith("POST") }) }

    /** Ollama cuts the start off without a word, so it is asked first, and only when the text may be too long. */
    @Test fun aChatThatMayNotFitInOllamaIsAskedAboutFirst() {
        fun messages(n: Int) = buildJsonArray { addJsonObject { put("role", "user"); putJsonArray("content") { addJsonObject { put("type", "text"); put("text", "word ".repeat(n)) } } }
            addJsonObject { put("role", "assistant"); put("content", JsonNull); putJsonArray("tool_calls") { addJsonObject { put("id", "a") } } } }
        fun ask(h: Home, model: String, n: Int) = on(h) { sv -> Catalog.put("first", (Rh(sv).look() as Checked.Listed).list.running(mapOf(model to 4_096)).copy(url = sv.url)); h.asked.clear(); runCatching { HomeStart.fits(sv, Rh(sv), model, messages(n), null) }.exceptionOrNull() }
        val refuses = Json.parseToJsonElement(file("ollama/error-too-long-asked.json")).jsonObject.getValue("body").toString()
        fun home() = Home(ollama).also { it.onLoad = { MockResponse().setResponseCode(400).setBody(refuses) } }
        val h = home(); val e = ask(h, "qwen3:0.6b", 6_000) as RhException; assertEquals(Overflow(4_096), Overflow.parse(e.code, e.message)); assertEquals(listOf("POST /api/chat"), h.asked)
        home().let { assertNull(ask(it, "qwen3:0.6b", 500)); assertTrue("short enough", it.asked.isEmpty()) }
        home().let { assertNull(ask(it, "qwen3.5:4b", 6_000)); assertTrue("one that reads photos refuses by itself", it.asked.isEmpty()) }
        val old = Home(ollama).also { it.onLoad = { MockResponse().setResponseCode(404) } }; assertNull("no answer is no refusal", ask(old, "qwen3:0.6b", 6_000))
        val (path, body) = HomeReader.fits("m", messages(1), null); assertEquals("/api/chat", path); assertEquals(JsonPrimitive(false), body["truncate"]); assertTrue(body.getValue("messages").jsonArray.all { it.jsonObject["content"] is JsonPrimitive })
    }

    // ---- recorded answers ----
    private fun stream(name: String) = MockWebServer().use { s -> val got = mutableListOf<ChatEvent>(); s.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(file(name)))
        runBlocking { Rh(one(url = s.url("/").toString())).chat("m", JsonArray(emptyList()), null, "s") { got += it } }; got }
    @Test fun aRecordedToolCallIsPutTogether() = listOf("lemonade" to "get_weather", "ollama" to "battery", "lmstudio" to "battery").forEach { (at, name) ->
        stream("$at/chat-tools.sse").filterIsInstance<ChatEvent.Calls>().single().calls.single().let { assertEquals(at, name, it.name); assertEquals(at, if (at == "lemonade") """{"place":"Bern"}""" else "{}", it.args); assertTrue(at, it.id.isNotBlank()) } }
    @Test fun aRecordedAnswerAboutAPhotoIsRead() = listOf("lemonade", "ollama", "lmstudio").forEach { at -> assertTrue(at, "red circle" in stream("$at/chat-photo.sse").filterIsInstance<ChatEvent.Delta>().joinToString("") { it.text }) }
    @Test fun silenceIsNotAWord() = MockWebServer().use { s -> s.enqueue(MockResponse().setBody(file("lemonade/transcribe-silence.json"))); assertEquals("", runBlocking { Rh(one(url = s.url("/").toString())).transcribe(ByteArray(2), "m") }) }

    /** Ollama behind a proxy turns away every name but its own, without a word. */
    @Test fun anOllamaThatAnswersOnlyItself() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(403)); s.enqueue(MockResponse().setResponseCode(403).setBody("{\"error\":\"key\"}")); val rh = Rh(ModelServer("x", s.url("/").toString()))
        assertEquals(Checked.Shut, runBlocking { rh.look() }); assertEquals(Checked.NeedsKey, runBlocking { rh.look() })
    }
    private companion object { const val NONE = """{"error":"Unexpected endpoint or method. (GET /api/v1/models)"}""" }
}
