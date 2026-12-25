package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.*
import app.caboose.mail.PlainBox
import app.caboose.ui.GatewayLink
import app.caboose.ui.Link
import app.caboose.ui.ServerWatch
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ServerCheckTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) }; GatewayLink.all.value = emptyMap() }

    private val full = """{"data":[{"id":"draw","modality":"image_generation"},{"id":"chat","modality":"text"}]}"""
    private fun look(r: MockResponse, key: String = "") = MockWebServer().use { s -> s.enqueue(r); runBlocking { Rh(ModelServer("x", s.url("/").toString(), key = key)).look() } }

    @Test fun everyAnswerHasItsOwnResult() {
        assertEquals(ListState.Full, (look(MockResponse().setBody(full)) as Checked.Listed).list.state)
        assertEquals(ListState.Names, (look(MockResponse().setBody("""{"object":"list","data":[{"id":"a"},{"id":"b"}]}""")) as Checked.Listed).list.state)
        assertEquals(Checked.Empty, look(MockResponse().setBody("""{"data":[]}""")))
        assertEquals(Checked.NoList, look(MockResponse().setResponseCode(404))); assertEquals(Checked.NoList, look(MockResponse().setResponseCode(405)))
        assertEquals(Checked.NeedsKey, look(MockResponse().setResponseCode(401))); assertEquals(Checked.Refused, look(MockResponse().setResponseCode(401), key = "k"))
        assertEquals(Checked.NotAServer, look(MockResponse().setBody("<html>hello</html>"))); assertEquals(Checked.NotAServer, look(MockResponse().setBody("""{"data":["a"]}""")))
        assertEquals(Checked.Trouble(502), look(MockResponse().setResponseCode(502)))
    }
    @Test fun anAddressThatIsNotThereHasItsOwnResult() = runBlocking {
        val s = MockWebServer().apply { start() }; val url = s.url("/").toString(); s.shutdown()
        assertEquals(Checked.Shut, Rh(ModelServer("x", url)).look())
        assertEquals(Checked.NoName, Rh(ModelServer("x", "http://studio.invalid")).look())
        assertEquals(Checked.BadAddress, Rh(ModelServer("x", "not an address")).look())
    }

    @Test fun withoutAKeyNoLoginIsSent() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setBody(full)); s.enqueue(MockResponse().setBody("data: [DONE]\n\n")); s.enqueue(MockResponse().setBody(full))
        val sv = ModelServer("x", s.url("/").toString())
        runBlocking { Rh(sv, quietMs = NO_LOOK).look(); Rh(sv, quietMs = NO_LOOK).chat("m", JsonArray(emptyList()), null, "s") { }; Rh(sv.copy(key = "k"), quietMs = NO_LOOK).look() }
        assertNull(s.takeRequest().getHeader("Authorization")); assertNull(s.takeRequest().getHeader("Authorization")); assertEquals("Bearer k", s.takeRequest().getHeader("Authorization"))
    }
    @Test fun aServerThatIsNoRoundhouseGetsNoRoundhouseHeaders() = MockWebServer().use { s ->
        repeat(2) { s.enqueue(MockResponse().setBody("data: [DONE]\n\n")) }
        val rh = Rh(ModelServer("x", s.url("/").toString()), quietMs = NO_LOOK)
        runBlocking { rh.chat("m", JsonArray(emptyList()), null, "s") { }; Catalog.put("x", parseList(full)!!, keep = false); rh.chat("m", JsonArray(emptyList()), null, "s") { } }
        assertEquals("s", s.takeRequest().getHeader("x-roundhouse-session"))
        assertTrue(s.takeRequest().headers.names().none { it.startsWith("x-roundhouse") })
    }
    @Test fun aServerThatLostItsKeyIsNotAsked() = MockWebServer().use { s ->
        val e = runBlocking { runCatching { Rh(ModelServer("x", s.url("/").toString(), needsKey = true), "Studio").speech("hi", "m", "v") }.exceptionOrNull() }
        assertEquals("Studio needs its key. Enter it in Settings.", e?.message); assertEquals(0, s.requestCount)
    }
    @Test fun anErrorNamesTheServerOnlyWhenThereAreSeveral() {
        fun why(label: String) = MockWebServer().use { s -> s.enqueue(MockResponse().setResponseCode(401)); runBlocking { runCatching { Rh(ModelServer("x", s.url("/").toString(), key = "k"), label).speech("hi", "m", "v") }.exceptionOrNull()?.message } }
        assertEquals("The server refused this key. Check it in Settings.", why("")); assertEquals("Studio refused this key. Check it in Settings.", why("Studio"))
        val e = runBlocking { runCatching { Rh(ModelServer("x", "http://studio.invalid"), "Studio").image("m", "p") }.exceptionOrNull() }
        assertEquals("Cannot reach Studio.", e?.message); assertEquals("x", (e as Unreachable).server)
    }
    @Test fun aTestMessageNeedsARealAnswer() {
        fun t(body: String) = MockWebServer().use { s -> repeat(2) { s.enqueue(MockResponse().setBody(body)) }; runBlocking { Rh(ModelServer("", s.url("/").toString())).test("m") } }
        assertNull(t("data: {\"choices\":[{\"delta\":{\"content\":\"OK\"}}]}\n\ndata: [DONE]\n\n")); assertEquals("Its answer was not a chat reply.", t("<html></html>"))
    }

    // ---- one path per job ----
    private fun hits(sv: ModelServer, job: ModelJob, answer: MockResponse) = MockWebServer().use { s ->
        s.enqueue(answer); val why = runBlocking { Rh(sv.copy(url = s.url("/").toString().trimEnd('/'))).test(job, "m", "v") }; s.takeRequest().path to why
    }
    private val good = mapOf(ModelJob.Chat to "data: {\"choices\":[{\"delta\":{\"content\":\"OK\"}}]}\n\ndata: [DONE]\n\n", ModelJob.Stt to """{"text":""}""", ModelJob.Tts to "pcm", ModelJob.Decisions to """{"answers":{"answer":{"noul":0.2}}}""")
    @Test fun eachJobIsTestedAtItsOwnPath() = good.forEach { (job, body) ->
        val sv = ModelServer("x", "", key = "k")
        assertEquals(job.path to null, hits(sv, job, MockResponse().setBody(body)))
        val moved = (ModelJob.entries - ModelJob.Second - ModelJob.Research - ModelJob.Live).fold(sv) { a, j -> a.at(j, "/own/${j.key}") }
        assertEquals("/own/${job.key}" to null, hits(moved, job, MockResponse().setBody(body)))
        assertNotNull("${job.key} is not there", hits(sv, job, MockResponse().setResponseCode(404)).second)
    }
    @Test fun anImageGoesToItsOwnPathAndAnAnswerWithoutOneIsAFault() {
        val (path, why) = hits(ModelServer("x", "").at(ModelJob.Images, "/draw"), ModelJob.Images, MockResponse().setBody("{}")); assertEquals("/draw", path); assertEquals("Its answer was not what this job needs.", why)
    }

    // ---- lists ----
    @Test fun aSavedListIsReadBackForItsAddressOnly() {
        val sp = FakePrefs(); val sv = ModelServer("x", "http://x")
        Catalog.attach(sp, emptyList()); Catalog.put("x", parseList(full)!!.copy(url = "http://x"))
        val disk = sp.disk; Catalog.forget("x"); assertTrue(sp.disk.isEmpty()); sp.disk = disk
        Catalog.attach(sp, listOf(sv.copy(url = "http://moved"))); assertNull(Catalog.lists.value["x"])
        Catalog.attach(sp, listOf(sv)); assertEquals(2, Catalog.lists.value["x"]!!.models.size); assertFalse(Catalog.lists.value["x"]!!.roundhouse)
    }
    @Test fun anEmptyAnswerDoesNotReplaceAGoodList() {
        Catalog.put("x", parseList(full)!!.copy(url = "http://x"), keep = false); Catalog.put("x", SavedList(url = "http://x"), keep = false)
        assertEquals(2, Catalog.lists.value["x"]!!.models.size)
    }

    // ---- each server on its own ----
    private val home = ModelServer("first", "http://home", "Home", "k")
    private val studio = ModelServer("b", "http://studio", "Studio")
    private fun two() = Prefs(FakePrefs(), PlainBox()).apply { update { it.put(home).put(studio).put(ModelServer("idle", "http://idle")).choose(ModelJob.Images, "draw", "b").choose(ModelJob.Chat, "auto", "first") } }
    private suspend fun until(what: String, test: () -> Boolean) = withTimeoutOrNull(5_000) { GatewayLink.all.first { test() } } ?: fail(what)

    @Test fun oneSilentServerHoldsNobodyUp() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default); val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val w = ServerWatch(scope, two()) { asked += it.id; if (it.id == "b") awaitCancellation() else Checked.Listed(parseList(full)!!) }
        // Studio is marked as checked only after the check of Home has started, so Home can answer before that.
        w.start(); until("home answers while studio is still checked") { GatewayLink.of("first") == Link.Ok && GatewayLink.of("b") == Link.Checking }
        assertFalse("a server with no job is not contacted", "idle" in asked)
        scope.cancel()
    }
    @Test fun aLostServerIsMarkedAloneAndLookedForAgain() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default); var up = false; val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val w = ServerWatch(scope, two()) { asked += it.id; if (it.id == "b" && !up) Checked.NoAnswer else Checked.NoList }
        w.all(quiet = false); until("both settle") { GatewayLink.of("first") == Link.Ok && GatewayLink.of("b") == Link.Down }
        // Studio is marked as lost just before its check ends, and until then down() would join that check.
        assertEquals(Link.Down, w.await("b", quiet = true))
        assertEquals("Cannot reach Studio.", GatewayLink.noteOf("b"))
        asked.clear(); up = true; w.down(); until("it is back") { GatewayLink.of("b") == Link.Ok }
        assertEquals(listOf("b"), asked.toList())
        w.lost(); assertEquals(listOf(Link.Down, Link.Down), listOf(GatewayLink.of("first"), GatewayLink.of("b")))
        scope.cancel()
    }
    @Test fun anAnswerFromAnOldAddressIsDropped() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default); val p = two(); val gate = CompletableDeferred<Unit>()
        val w = ServerWatch(scope, p) { gate.await(); Checked.Listed(parseList(full)!!) }
        w.check("b"); p.update { it.put(studio.copy(url = "http://elsewhere")) }; gate.complete(Unit); scope.coroutineContext.job.children.toList().joinAll()
        assertNull(Catalog.lists.value["b"]); scope.cancel()
    }
    @Test(timeout = 20_000) fun aStreamOnOneServerOutlivesTheLossOfAnother() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\n\ndata: [DONE]\n\n").setBodyDelay(1_500, java.util.concurrent.TimeUnit.MILLISECONDS))
        s.enqueue(MockResponse().setBody(full)); s.enqueue(MockResponse().setBody(full)); s.enqueue(MockResponse().setBody(full)); s.enqueue(MockResponse().setBody(full)); s.enqueue(MockResponse().setBody(full)); s.enqueue(MockResponse().setBody(full))
        val st = Settings().put(home.copy(url = s.url("/").toString())).put(studio.copy(url = "http://studio.invalid")).choose(ModelJob.Images, "draw", "b")
        val got = StringBuilder()
        runBlocking {
            val away = async { runCatching { Rh(st, ModelJob.Images).image("draw", "x") }.exceptionOrNull() }
            Rh(st, quietMs = 200).chat("m", JsonArray(emptyList()), null, "s") { if (it is ChatEvent.Delta) got.append(it.text) }
            assertEquals("b", (away.await() as Unreachable).server)
        }
        assertEquals("hi", got.toString())
    }
}

class DecisionsJobTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) }; Decide.memory = Decide.InMemory() }
    private val d = app.caboose.net.RhModel("d", "decision", "d", false, decision = true)
    private val st = one("http://home", "k").put(ModelServer("b", "http://studio"))

    @Test fun decisionsGoToTheServerThatHasTheJob() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setBody("""{"answers":{"answer":{"noul":0.9}}}"""))
        val two = st.put(ModelServer("b", s.url("/").toString(), "Studio", "k2")).choose(ModelJob.Decisions, "d", "b")
        Catalog.put("b", SavedList(listOf(d)), keep = false)
        val r = runBlocking { Decide.of(two).score("q", kotlinx.serialization.json.JsonObject(emptyMap()), 4_000, "background") }
        assertEquals(0.9, (r as Scored.Of).p()!!, 0.0); val rq = s.takeRequest(); assertEquals("/v1/systemone", rq.path!!.replace("//", "/")); assertEquals("Bearer k2", rq.getHeader("Authorization"))
    }
    @Test fun withoutAChoiceOrAListNothingIsAsked() {
        assertNull(Decide.model(st)); Catalog.put("first", SavedList(listOf(d)), keep = false); assertEquals("d", Decide.model(st))
    }
    @Test fun aModelIsKeptOnlyWhenItAnswersLikeADecisionModel() = MockWebServer().use { s ->
        s.enqueue(MockResponse().setResponseCode(404)); s.enqueue(MockResponse().setBody("""{"choices":[]}""")); s.enqueue(MockResponse().setBody("""{"answers":{"answer":{"noul":0.2}}}"""))
        val c = Decide(s.url("/").toString(), "", "m")
        assertTrue("another path is another API", !c.failed()); Decide.memory.write("decide:${s.url("/").toString().trimEnd('/')}:m", app.caboose.agent.LearnedRule.write(false, System.currentTimeMillis())); assertTrue(c.failed())
        runBlocking { assertFalse(c.works()); assertFalse(c.works()); assertTrue(c.works()) }
        assertFalse("a success clears what was learned", c.failed())
    }
}
