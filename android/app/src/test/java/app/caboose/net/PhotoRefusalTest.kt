package app.caboose.net

import app.caboose.agent.*
import app.caboose.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** A photo that a server refuses is told in plain words and remembered, see `SavedList.noPhotos`. */
class PhotoRefusalTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) } }
    private val folders = File(javaClass.getResource("/servers")!!.toURI()).listFiles()!!.sorted()
    private fun json(f: File) = Json.parseToJsonElement(f.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private fun list(name: String) = parseList(folders.first { it.name == name }.resolve("models.json").readText())!!.copy(url = "http://x")


    @Test fun everyKnownRefusalIsRecognized() {
        val all = folders.map { it.resolve("error-photo.json") }.filter { it.exists() }; assertTrue(all.size >= 4)
        all.forEach { f ->
            val o = json(f); val name = f.parentFile!!.name
            val e = MockWebServer().use { s ->
                val body = o.getValue("body").toString(); val inStream = o["in_stream"]?.jsonPrimitive?.boolean == true
                s.enqueue(MockResponse().setResponseCode(o.s("status").toInt()).setBody(if (inStream) "data: $body\n\n" else body))
                runBlocking { runCatching { Rh(one(url = s.url("/").toString(), key = "k")).chat("m", JsonArray(emptyList()), null, "s") { } }.exceptionOrNull() } as RhException
            }
            assertTrue(name, PhotoRefusal.told(e.code, e.said)); assertEquals(name, o.s("message"), PhotoRefused("m", e.code).message)
        }
    }
    @Test fun aPictureTheServerCannotDecodeSaysNothingAboutTheModel() {
        listOf("Unsupported image format: webp is not supported", "The image is too large and not supported", "invalid image input", "tools are not supported by this model", "Server error 500").forEach { assertFalse(it, PhotoRefusal.told(400, it)) }
        assertFalse("a limit is not about the model", PhotoRefusal.told(429, "image input is not supported"))
    }

    // ---- a refused photo ----
    @Test fun aRefusalIsRememberedForThatServerAndModel() {
        Catalog.put("first", list("ollama")); Catalog.put("b", list("ollama").copy(url = "http://b")); val m = "llama3.2:latest"; val s = one("http://x", chatModel = m)
        Catalog.photo("first", m, refused = true)
        assertEquals(Tri.No, Router.vision(m)); assertFalse(Caps.of(s).vision); assertEquals(Tri.Unknown, Router.vision("deepseek-r1:latest")); assertEquals(Tri.Unknown, Router.vision(m, Catalog.lists.value["b"]))
        Catalog.put("first", list("ollama")); assertEquals("a new look at the same list changes nothing", Tri.No, Router.vision(m))
        assertEquals("it ends after a day", Tri.Unknown, Catalog.lists.value["first"]!!.photos(m, System.currentTimeMillis() + LearnedRule.NO_TTL_MS + 1_000))
        Catalog.photo("first", m, refused = false); assertEquals(Tri.Unknown, Router.vision(m))
        Catalog.photo("first", m, refused = true); Catalog.put("first", list("ollama").let { l -> l.copy(models = l.models.map { it.copy(vision = true) }) }); assertEquals("the server says something new", Tri.Yes, Router.vision(m))
    }
    @Test fun aRefusalBeatsTheListAndAServerWithNoListToo() {
        val l = list("openrouter"); Catalog.put("first", l); Catalog.photo("first", l.models[0].id, refused = true); assertEquals(Tri.No, Router.vision(l.models[0].id))
        Catalog.put("first", SavedList(state = ListState.None, url = "http://y")); Catalog.photo("first", "typed", refused = true); assertFalse(Caps.of(one("http://y", chatModel = "typed")).vision)
    }

    @Test fun aRefusalIsKeptOverARestart() {
        val sp = FakePrefs(); val sv = listOf(ModelServer("first", "http://x")); Catalog.attach(sp, sv); Catalog.put("first", list("ollama"))
        Catalog.photo("first", "llama3.2:latest", refused = true); Catalog.forget("first")
        val disk = FakePrefs(sp.states.last { "first" in it }); Catalog.attach(disk, sv); assertEquals(Tri.No, Router.vision("llama3.2:latest"))
    }
    @Test fun theCardKnowsWhichModelItWas() {
        assertEquals("m", Fault.blind(Fault.row("c", PhotoRefused("m", 400), partial = false))); assertNull(Fault.blind(Fault.row("c", RhException("No."), partial = true)))
    }
}
