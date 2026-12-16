package app.caboose.net

import app.caboose.agent.*
import app.caboose.data.*
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * One folder per server under `servers/`: what it sends, and in `expect.json` what Caboose must conclude. A new quirk is one new folder.
 * Each file says where it came from: `from documentation`, or `recorded` from a list that needs no key.
 */
class KnownServersTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) } }
    private val folders = File(javaClass.getResource("/servers")!!.toURI()).listFiles()!!.sorted()
    private fun json(f: File) = Json.parseToJsonElement(f.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private fun list(name: String) = parseList(folders.first { it.name == name }.resolve("models.json").readText())!!.copy(url = "http://x")

    @Test fun everyListIsReadAsItsServerMeansIt() {
        assertTrue(folders.size >= 15)
        folders.forEach { d ->
            val want = json(d.resolve("expect.json")); val got = parseList(d.resolve("models.json").readText())!!
            assertTrue(d.name, want.s("origin") in setOf("from documentation", "recorded")); assertTrue(d.name, want.s("source").startsWith("https://"))
            assertEquals(d.name, want.s("state"), got.state.name); assertFalse(d.name, got.roundhouse)
            val rows = want.getValue("models").jsonArray.map { it.jsonObject }.map { o -> listOf(o.s("id"), o.s("kind"), o["photos"]!!.jsonPrimitive.booleanOrNull, o["tools"]!!.jsonPrimitive.booleanOrNull, o["ctx"]!!.jsonPrimitive.int, o["loaded"]!!.jsonPrimitive.booleanOrNull, o["strict"]?.jsonPrimitive?.booleanOrNull) }
            assertEquals(d.name, rows.joinToString("\n"), got.models.joinToString("\n") { m -> listOf(m.id, m.modality, m.vision, m.tools, m.ctx, m.loaded, m.strict).toString() })
        }
    }

    // ---- what the app offers ----
    private fun caps(l: SavedList, chat: String) = Caps.of(one("http://x", chatModel = chat), mapOf("first" to l))
    @Test fun photosAreOfferedWhenNotKnownAndNotClaimed() {
        val l = list("ollama"); val c = caps(l, "qwen3:0.6b")
        assertTrue(c.vision); assertFalse(c.visionKnown); assertTrue(app.caboose.ui.capsReport(l.models, c).lines().first().contains("try one"))
        val o = list("openrouter"); assertTrue(caps(o, o.models[0].id).let { it.vision && it.visionKnown }); assertFalse(caps(o, o.models[1].id).vision)
    }
    @Test fun onlyChatModelsAreOfferedForChat() {
        assertEquals(listOf("google/gemini-nano-banana-3", "openai/gpt-6.3-astra", "ricursiveai/ripple-65b-preview"), list("openrouter").forJob(ModelJob.Chat).map { it.id })
        assertEquals(listOf("K2-Horizon-0.9B-GGUF", "Qwen3-0.6B-GGUF", "Qwen3.5-4B-GGUF"), list("lemonade").forJob(ModelJob.Chat).map { it.id })
        assertEquals(listOf("example-chat", "open-mistral-7b"), list("mistral").forJob(ModelJob.Chat).map { it.id })
    }
    /** Mammouth's list gives names and prices only, and its first name draws. */
    @Test fun aNameDecidesOnlyWhereTheListSaysNothing() {
        val l = list("mammouth"); val all = l.models.map { it.id }; val no = setOf("gpt-image-2", "gpt-image-2.5-flare", "gpt-image-2.5-sunburst", "gpt-image-2.6-flare", "gpt-image-2.6-sunburst", "text-embedding-3-large", "text-embedding-3-small")
        val plan = ModelServer("m", Service.of("mammouth")!!.api, key = "k"); val other = ModelServer("o", "http://o")
        fun offers(sv: ModelServer, job: ModelJob) = app.caboose.ui.ServerLogic.options(sv, l, job)
        assertEquals(118, all.size); assertEquals("no chat model is lost, and the order stays", all.filter { it !in no }, offers(plan, ModelJob.Chat)); assertEquals(all - no, offers(other, ModelJob.Chat))
        assertEquals("it documents no path for pictures", emptyList<String>(), offers(plan, ModelJob.Images))
        offers(other, ModelJob.Images).let { i -> assertEquals(all.toSet(), i.toSet()); assertEquals(all.filter { it.startsWith("gpt-image") }, i.take(5)) }
        assertEquals("a name chosen before stays chosen", "gpt-image-2", Jobs.use(one("http://x", chatModel = "gpt-image-2"), ModelJob.Chat, mapOf("first" to l))!!.let { it.model + it.gone })
        fun kind(row: String) = parseList("""{"data":[$row]}""")!!.models.single().modality
        assertEquals("text", kind("""{"id":"gpt-image-9","type":"chat"}""")); assertEquals("image_generation", kind("""{"id":"gpt-image-9"}"""))
        mapOf("nomic-embed-text:latest" to "embedding", "openai/whisper-1" to "audio", "parakeet-tdt-0.6b-v3" to "audio", "gpt-4o-mini-tts" to "speech", "gpt-4o-transcribe" to "audio", "qwen3-reranker-8b" to "rerank",
            "gemini-3-pro-image-preview" to "text", "gemini-nano-banana-2.1" to "text", "embedded-coder" to "text", "ttsm-7b" to "text", "nasr-7b" to "text").forEach { (id, want) -> assertEquals(id, want, kind("""{"id":"$id"}""")) }
    }
    @Test fun aListOnlyOffersAJobWhosePathItHas() {
        val l = list("openrouter"); assertEquals("its own path for pictures counts", listOf("recraft/recraft-v2"), l.forJob(ModelJob.Images).map { it.id }); assertEquals(1, l.forJob(ModelJob.Stt).size); assertEquals(1, l.forJob(ModelJob.Tts).size)
        assertEquals("SD-Turbo-GGUF", Jobs.use(one("http://x"), ModelJob.Images, mapOf("first" to list("lemonade")))!!.model)
        assertEquals("Julia-1-GGUF", Jobs.usual(ModelJob.Decisions, list("lemonade")))
    }
    /** OpenRouter leaves out what draws and speaks, so its list is no proof that there is none. */
    @Test fun aModelTheListLeavesOutCanStillBeTyped() {
        val l = list("openrouter").let { it.copy(models = it.models.filter { m -> m.modality != ModelJob.Images.kind }) }; assertTrue(l.open(ModelJob.Images)); assertFalse(l.open(ModelJob.Chat)); assertFalse(l.open(ModelJob.Stt))
        assertNull(Jobs.use(one("http://x"), ModelJob.Images, mapOf("first" to l)))
        assertEquals("picked from the list when it was names only", l.models[3].id, Jobs.use(one("http://x").choose(ModelJob.Images, l.models[3].id), ModelJob.Images, mapOf("first" to l))!!.model)
        assertFalse("a Roundhouse lists everything it has", SavedList(Fixtures.models().filter { it.modality == "text" }).open(ModelJob.Images))
    }

    /** Written by the version before this one: `vision` was a plain yes or no, and there was no `noPhotos`. */
    @Test fun aListSavedByAnOlderVersionStillLoads() {
        val old = """{"models":[{"id":"auto","modality":"text","name":"auto","alias":true,"ctx":60000,"vision":true,"pool":true},{"id":"plain","modality":"text","name":"Plain","alias":false,"tools":false}],"at":5,"url":"http://x"}"""
        val sp = FakePrefs(mapOf("first" to old)); Catalog.attach(sp, listOf(ModelServer("first", "http://x")))
        assertEquals(60_000, Catalog.find("auto")!!.ctx); assertEquals(true, Catalog.find("auto")!!.vision); assertEquals(false, Catalog.find("plain")!!.tools)
    }
}
