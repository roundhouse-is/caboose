package app.caboose.mem

import app.caboose.MockWebServer
import app.caboose.data.Settings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class MemSpacesTest {
    private lateinit var srv: MockWebServer
    private var kept = Settings()
    /** What the server has. Null when it has no such call. */
    private var list: String? = spaces("default" to "Default", "sp-work" to "Harbour work", "sp-home" to "Home")
    private val seen = mutableListOf<Pair<String, String?>>()

    private fun spaces(vararg s: Pair<String, String>) = """{"enabled":true,"spaces":[${s.joinToString(",") { """{"id":"${it.first}","name":"${it.second}","aliases":[],"key":null,"observed":false}""" }}]}"""
    private fun cfg(space: String = "", name: String = "") = Settings(memOn = true, memUrl = srv.url("/").toString().trimEnd('/'), memKey = "k", memSpace = space, memSpaceName = name)

    @Before fun up() {
        srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                val body = runCatching { Json.parseToJsonElement(request.body.readUtf8()).jsonObject }.getOrNull()
                val space = request.requestUrl!!.queryParameter("space_id") ?: body?.get("space_id")?.jsonPrimitive?.content
                seen += "${request.method} $path" to space
                if (path == "/spaces") return list?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
                if (space != null && list != null && "\"id\":\"$space\"" !in list!!) return MockResponse().setResponseCode(404).setBody("""{"detail":"Space not found"}""")
                return MockResponse().setBody(when (path) {
                    "/agent/working-memory" -> """{"content":"- In ${space ?: "default"}"}"""
                    "/memories/search" -> """[{"memory":{"id":"m","title":"","content":"from ${space ?: "default"}"},"similarity_score":1}]"""
                    "/memories" -> """{"memory":{"id":"new"}}"""
                    "/threads/import" -> """{"success":true,"results":[{"success":true,"message_count":1}]}"""
                    else -> "{}"
                })
            }
        }
        srv.start()
        MemHub.keep = { f -> kept = f(kept) }
    }
    @After fun down() { srv.shutdown(); MemHub.keep = {} }

    private suspend fun everyCall(s: Settings) {
        MemHub.read(s); MemHub.matches(s, "crane")
        MemHub.client(s).save("x"); MemHub.client(s).saveDecision("t", "x")
        MemHub.client(s).importThread(ThreadPush("t", "T", listOf(ThreadLine("user", "hi", 0, "x1")), space = s.memSpace))
    }

    @Test fun theDefaultSpaceIsNeverNamed() = runBlocking {
        everyCall(cfg())
        assertEquals(5, seen.size); assertTrue("$seen", seen.all { it.second == null })
    }

    @Test fun aChosenSpaceIsNamedInEveryCallThatTakesOne() = runBlocking {
        val s = cfg("sp-work", "Harbour work")
        everyCall(s)
        assertEquals(listOf("GET /agent/working-memory", "POST /memories/search", "POST /memories", "POST /memories", "POST /threads/import"), seen.map { it.first })
        assertTrue("$seen", seen.all { it.second == "sp-work" })
        seen.clear()
        // An undo must find what was saved before the space was changed.
        MemHub.client(s).delete("new"); MemHub.memory(s, "new")
        assertEquals(listOf("DELETE /memories/new" to null, "GET /memories/new" to null), seen)
    }

    @Test fun aNameWithSpacesIsEncoded() = runBlocking {
        list = null
        MemHub.read(cfg("Harbour work & more"))
        assertEquals("Harbour work & more", seen.single().second)
    }

    @Test fun theRowShowsOnlyWhenThereIsAChoice() = runBlocking {
        assertEquals(MemSpaces.Choice.Hidden, MemSpaces.choice(SpaceList.Unknown, cfg()))
        MemHub.settled(cfg())
        assertEquals(listOf("Default", "Harbour work", "Home"), (MemSpaces.choice(MemHub.spaces.value, cfg()) as MemSpaces.Choice.Names).all.map { it.name })
        list = spaces("default" to "Default"); MemHub.settled(cfg())
        assertEquals(MemSpaces.Choice.Hidden, MemSpaces.choice(MemHub.spaces.value, cfg()))
        list = null; MemHub.settled(cfg())
        assertEquals(MemSpaces.Choice.Type, MemSpaces.choice(MemHub.spaces.value, cfg()))
        srv.shutdown(); MemHub.settled(cfg())
        assertEquals("no answer is no list to type for", MemSpaces.Choice.Hidden, MemSpaces.choice(MemHub.spaces.value, cfg()))
        assertEquals(listOf("Default", "Home"), (MemSpaces.choice(SpaceList.Unknown, cfg("sp-home", "Home")) as MemSpaces.Choice.Names).all.map { it.name })
    }

    @Test fun aSpaceThatIsGoneFallsBackToTheDefaultOne() = runBlocking {
        val s = cfg("sp-old", "Old pier"); kept = s
        assertEquals("- In default", MemHub.read(s).text)
        assertEquals("", kept.memSpace); assertEquals("Old pier", kept.memSpaceGone)
        assertEquals("Old pier is no longer in your Mem. Using the default space.", MemSpaces.goneLine(kept.memSpaceGone))
        kept = s; assertEquals(listOf("from default"), MemHub.matches(s, "crane")); assertEquals("", kept.memSpace)
        kept = s; assertEquals("new", MemHub.call(s) { it.save("x") }); assertEquals("", kept.memSpace)
        assertEquals("", MemSpaces.choose(kept, MemSpace("sp-home", "Home")).memSpaceGone)
    }

    /** A server in trouble is not a space that is gone: the choice stays, and nothing is saved elsewhere. */
    @Test fun anErrorDoesNotMoveAnybody() = runBlocking {
        val s = cfg("sp-work", "Harbour work"); kept = s
        srv.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(if (request.path == "/spaces") 503 else 422) }
        assertTrue(runCatching { MemHub.call(s) { it.save("x") } }.isFailure); assertTrue(MemHub.read(s).offline)
        assertEquals(s, kept)
    }

    @Test fun aRenamedSpaceKeepsItsPlace() {
        val known = SpaceList.Known(MemParse.spaces(spaces("default" to "Default", "sp-work" to "Pier"))!!)
        assertEquals("Pier", MemSpaces.settle(cfg("sp-work", "Harbour work"), known).memSpaceName)
        assertEquals("a name that was typed", "pier", MemSpaces.settle(cfg("pier", "pier"), known).memSpace)
        assertEquals("", MemSpaces.settle(cfg("sp-home", "Home"), known).memSpace)
        assertNull(MemParse.spaces("<html>")); assertNull(MemParse.spaces("""{"detail":"x"}"""))
    }

    @Test fun anotherMemStartsWithItsDefaultSpace() {
        val s = cfg("sp-work", "Harbour work")
        assertEquals("sp-work", MemSpaces.moved(s, s.memUrl + "/").memSpace)
        assertEquals("", MemSpaces.moved(s, "http://other.invalid").memSpace)
        assertEquals("", MemSpaces.typed(s, " default ").memSpace); assertEquals("Home", MemSpaces.typed(s, " Home ").memSpace)
    }
}
