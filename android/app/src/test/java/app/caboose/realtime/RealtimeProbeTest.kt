package app.caboose.realtime

import app.caboose.MockWebServer
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.agent.RealtimeProbe
import app.caboose.agent.RtRoutes
import app.caboose.agent.SavedList
import app.caboose.data.FakePrefs
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.mail.PlainBox
import app.caboose.net.Voices
import app.caboose.net.parseList
import app.caboose.ui.GatewayLink
import app.caboose.ui.ServerForm
import app.caboose.ui.ServerLogic
import app.caboose.ui.ServerWatch
import app.caboose.ui.VoiceWords
import app.caboose.ui.offer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.URLDecoder
import java.util.Collections

/** The realtime probe on both levels, against fake servers that only answer localhost. */
class RealtimeProbeTest {
    private enum class Endpoint { UPGRADE, NOT_FOUND, REFUSED, BUSY, SILENT, NAMED }

    private class Fake(models: String, var endpoint: Endpoint = Endpoint.UPGRADE, var realtime: String? = null) : AutoCloseable {
        val server = MockWebServer()
        private val rawPaths: MutableList<String> = Collections.synchronizedList(mutableListOf())
        private val models = models
        /** What it says of a model beyond its list, as llama.cpp does. */
        var voices: String? = null
        private val rawSaid: MutableList<String> = Collections.synchronizedList(mutableListOf())
        init {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    rawPaths += path
                    return when {
                        path == "/v1/models" -> MockResponse().setBody(models)
                        path.startsWith("/v1/realtime") -> when (endpoint) {
                            Endpoint.NOT_FOUND -> MockResponse().setResponseCode(404)
                            Endpoint.REFUSED -> MockResponse().setResponseCode(401)
                            Endpoint.BUSY -> MockResponse().setResponseCode(503)
                            Endpoint.SILENT -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                            Endpoint.NAMED -> MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Missing required parameter: model"}}""")
                            Endpoint.UPGRADE -> {
                                val id = path.substringAfter("model=", "").takeIf { "model=" in path }?.let { URLDecoder.decode(it, "UTF-8") }
                                MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                                    override fun onOpen(webSocket: WebSocket, response: Response) {
                                        when {
                                            id == null -> {}
                                            id == realtime -> webSocket.send("""{"type":"session.created","session":{"id":"s1"}}""")
                                            else -> webSocket.send("""{"type":"error","error":{"code":"unsupported_model","message":"no model $id"}}""")
                                        }
                                    }
                                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                                })
                            }
                        }
                        path.startsWith("/props?model=") && voices != null -> MockResponse().setBody(voices!!)
                        path == "/v1/audio/speech" -> { rawSaid += request.body.readUtf8(); MockResponse().setHeader("Content-Type", "audio/pcm;rate=24000;encoding=signed-int;bits=16").setBody(okio.Buffer().write(ByteArray(480))) }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
                override fun peek() = MockResponse().setResponseCode(500)
            }
            server.start()
        }
        val url get() = server.url("/").toString().trimEnd('/')
        val paths get() = synchronized(rawPaths) { rawPaths.toList() }
        val said get() = synchronized(rawSaid) { rawSaid.toList() }
        val probes get() = synchronized(rawPaths) { rawPaths.filter { it.startsWith("/v1/realtime") } }
        val modelProbes get() = synchronized(rawPaths) { rawPaths.filter { it.startsWith("/v1/realtime?model=") } }
        val propsProbes get() = synchronized(rawPaths) { rawPaths.filter { it.startsWith("/props?model=") } }
        override fun close() = server.shutdown()
    }

    private val chat = """{"data":[{"id":"ordinary-a","type":"chat","modalities":{"input":["text"],"output":["text"]}},{"id":"talk-2b","type":"chat","modalities":{"input":["text"],"output":["text"]}},{"id":"ordinary-b","type":"chat","modalities":{"input":["text"],"output":["text"]}}]}"""
    private val stated = """{"data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","roundhouse":{"kind":"alias"}},{"id":"talk-2b","owned_by":"roundhouse","modality":"text","roundhouse":{"caps":{"realtime":true}}}]}"""

    @Before fun reset() {
        Catalog.lists.value.keys.forEach { Catalog.forget(it) }
        RtRoutes.forget(); RealtimeProbe.forget()
        RealtimeProbe.timeoutMs = RtProbe.TIMEOUT_MS; RealtimeProbe.spreadMs = 0
    }
    @After fun clear() {
        Catalog.lists.value.keys.forEach { Catalog.forget(it) }
        GatewayLink.all.value = emptyMap()
        RealtimeProbe.forget(); RealtimeProbe.timeoutMs = RtProbe.TIMEOUT_MS
    }

    private fun list(body: String, url: String) = parseList(body)!!.copy(url = url)
    private fun sv(fake: Fake, key: String = "k") = ModelServer("first", fake.url, "Local", key)
    private fun run(server: ModelServer, list: SavedList): List<String> {
        val found = mutableListOf<String>()
        runBlocking { RealtimeProbe.run(server, list) { all, _ -> found += all.keys } }
        return found
    }
    private fun runWithVoices(server: ModelServer, list: SavedList): Pair<List<String>, Map<String, List<String>>> {
        val found = mutableListOf<String>()
        val voiced = linkedMapOf<String, List<String>>()
        runBlocking { RealtimeProbe.run(server, list, onVoices = { all, _ -> voiced += all }) { all, _ -> found += all.keys } }
        return found to voiced
    }

    @Test fun aServerThatAnswers404HasNoRealtimeEndpoint() = Fake(chat, Endpoint.NOT_FOUND).use { fake ->
        val sv = sv(fake); val l = list(chat, fake.url)
        assertTrue(run(sv, l).isEmpty())
        assertEquals(listOf("/v1/realtime"), fake.probes)
        assertFalse(l.models.any { it.realtime })
        val s = one(fake.url, "k")
        assertFalse(Caps.of(s, mapOf(sv.id to l)).live)
    }

    @Test fun anErrorThatNamesTheModelMeansTheEndpointIsThere() = Fake(chat, Endpoint.NAMED).use { fake ->
        val sv = sv(fake); val l = list(chat, fake.url)
        assertTrue(run(sv, l).isEmpty())
        assertEquals(1, fake.probes.count { !it.contains("?model=") })
        assertEquals(3, fake.modelProbes.size)
    }

    @Test fun oneRealtimeModelAmongChatModelsIsFoundAndMarked() = Fake(chat, realtime = "talk-2b").use { fake ->
        val sv = sv(fake); val l = list(chat, fake.url)
        val found = run(sv, l)
        assertEquals(listOf("talk-2b"), found)
        assertEquals(listOf("/v1/realtime"), fake.probes.filter { !it.contains("?model=") })
        assertEquals(listOf("talk-2b", "ordinary-a", "ordinary-b"), fake.modelProbes.map { URLDecoder.decode(it.substringAfter("model="), "UTF-8") })
        val marked = l.marking(found.toSet())
        assertTrue(marked.models.first { it.id == "talk-2b" }.let { it.realtime && it.probed })
        assertFalse(marked.models.first { it.id == "ordinary-a" }.realtime)
        val s = one(fake.url, "k")
        assertNotNull(RtRoutes.pick(s, mapOf(sv.id to marked)))
        assertTrue(Caps.of(s, mapOf(sv.id to marked)).live)
        assertEquals(listOf("talk-2b"), marked.probed)
    }

    @Test fun aRefusedKeyIsRememberedUntilTheKeyChanges() = Fake(chat, Endpoint.REFUSED).use { fake ->
        val sv = sv(fake); val l = list(chat, fake.url)
        assertTrue(run(sv, l).isEmpty())
        assertEquals(1, fake.probes.size)
        assertTrue("no model is probed when the key is refused", fake.modelProbes.isEmpty())
        assertTrue(run(sv, l).isEmpty())
        assertEquals("the same key is not asked again", 1, fake.probes.size)
        assertTrue(run(sv(fake, "another"), l).isEmpty())
        assertEquals("a new key asks once more", 2, fake.probes.size)
    }

    /** The clock is moved by hand, and only once the server was asked, however long that takes here. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test(timeout = 60_000) fun aTimeoutIsUnknownAndTheNextListAsksAgain() = Fake(chat, Endpoint.SILENT).use { fake ->
        RealtimeProbe.timeoutMs = 250
        val sv = sv(fake); val l = list(chat, fake.url)
        val time = TestCoroutineScheduler()
        fun late(asked: Int): List<String> {
            val found = mutableListOf<String>()
            val run = CoroutineScope(StandardTestDispatcher(time)).launch { RealtimeProbe.run(sv, l) { all, _ -> found += all.keys } }
            time.runCurrent(); while (fake.probes.size < asked) Thread.yield()
            time.advanceTimeBy(250); assertTrue("it waits as long as it may", run.isActive)
            time.runCurrent(); assertTrue("and no longer", run.isCompleted)
            return found
        }
        assertTrue(late(1).isEmpty())
        assertEquals(1, fake.probes.size)
        assertTrue(fake.modelProbes.isEmpty())
        assertTrue(late(2).isEmpty())
        assertEquals("unknown is not remembered", 2, fake.probes.size)
    }

    @Test fun aBusyServerIsAskedAgainWithTheNextList() = Fake(chat, Endpoint.BUSY).use { fake ->
        val sv = sv(fake); val l = list(chat, fake.url)
        assertTrue(run(sv, l).isEmpty())
        assertEquals(1, fake.probes.size)
        assertTrue(run(sv, l).isEmpty())
        assertEquals("a busy server says nothing about realtime", 2, fake.probes.size)
    }

    @Test fun whatTheListStatesNeedsNoProbe() = Fake(stated).use { fake ->
        val sv = sv(fake); val l = list(stated, fake.url)
        assertTrue(l.models.any { it.realtime && !it.probed })
        assertTrue(run(sv, l).isEmpty())
        assertTrue(fake.paths.isEmpty())
    }

    @Test fun anUnchangedListIsNeverProbedTwice() = Fake(chat, realtime = "talk-2b").use { fake ->
        val sv = sv(fake); val l = list(chat, fake.url)
        assertEquals(listOf("talk-2b"), run(sv, l))
        val once = fake.probes.toList()
        assertEquals(4, once.size)
        assertEquals(listOf("talk-2b"), run(sv, l))
        assertEquals("the same list", once, fake.probes.toList())
        // A fresh parse of the same rows gets the result from the kept answer without another probe.
        assertEquals(listOf("talk-2b"), run(sv, list(chat, fake.url)))
        assertEquals("also when parsed again", once, fake.probes.toList())
        // A list that already carries the probed model asks nothing at all.
        val marked = l.marking(setOf("talk-2b"))
        assertTrue(run(sv, marked).isEmpty())
        assertEquals(once, fake.probes.toList())
        val preserved = marked.after(marked)
        assertTrue(preserved.models.first { it.id == "talk-2b" }.realtime)
    }

    @Test fun aNegativeProbeIsKeptForADayAndThenAskedAgain() = Fake(chat).use { fake ->
        var now = 1_000L
        RealtimeProbe.clock = { now }
        val sv = sv(fake); val l = list(chat, fake.url)
        assertTrue(run(sv, l).isEmpty())
        assertEquals(4, fake.probes.size)
        assertTrue(run(sv, l).isEmpty())
        assertEquals(4, fake.probes.size)
        now += RtProbe.DAY_MS
        assertTrue(run(sv, l).isEmpty())
        assertEquals("after a day the same list is asked again", 8, fake.probes.size)
    }

    @Test fun aListTheWatchLoadsIsProbedInTheBackground() = Fake(chat, realtime = "talk-2b").use { fake ->
        val prefs = Prefs(FakePrefs(), PlainBox()).apply { update { Settings(servers = listOf(sv(fake)), onboarded = true) } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val watch = ServerWatch(scope, prefs); watch.start()
            val marked = runBlocking {
                withTimeout(8_000) { Catalog.lists.map { it[ModelServer.FIRST] }.first { l -> l?.models?.any { it.id == "talk-2b" && it.realtime && it.probed } == true } }
            }
            assertTrue(marked!!.models.first { it.id == "talk-2b" }.probed)
            assertEquals(listOf("talk-2b"), marked.probed)
            assertTrue(fake.probes.any { it == "/v1/realtime" })
            assertTrue(fake.modelProbes.any { it == "/v1/realtime?model=talk-2b" })
        } finally { scope.cancel() }
    }

    /** As when Add a server is tapped: the list is kept before the server is saved, so that the screens know it. */
    @Test fun aServerThatWasJustAddedIsProbedWithoutAnyJob() = Fake(chat, realtime = "talk-2b").use { fake ->
        val prefs = Prefs(FakePrefs(), PlainBox()).apply { update { Settings(servers = listOf(ModelServer("first", "http://chats.example", "Chats")), onboarded = true) } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val watch = ServerWatch(scope, prefs)
            watch.settled("home", fake.url, list(chat, fake.url))
            prefs.update { it.put(sv(fake).copy(id = "home")) }
            watch.search("home")
            val seen = runBlocking { withTimeout(8_000) { Catalog.lists.map { it["home"] }.first { l -> l?.probed == listOf("talk-2b") } } }
            assertTrue(seen!!.models.first { it.id == "talk-2b" }.realtime)
        } finally { scope.cancel() }
    }

    /** A look at the list of a spare server, or of one without a job, asks it for nothing else until it has a job. */
    @Test fun aServerWithoutAJobIsNotAskedForLiveVoice() = Fake(chat, realtime = "talk-2b").use { fake ->
        val prefs = Prefs(FakePrefs(), PlainBox()).apply { update { Settings(servers = listOf(ModelServer("first", "http://chats.example", "Chats"), sv(fake).copy(id = "home", name = "Home")), onboarded = true) } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val watch = ServerWatch(scope, prefs)
            runBlocking {
                watch.await("home")
                val l = Catalog.lists.value["home"]!!
                assertFalse("a look runs", RealtimeProbe.busy(l, prefs.value.server("home")!!))
                assertEquals(emptyList<String>(), fake.probes)
                prefs.update { it.choose(ModelJob.Images, "talk-2b", "home") }
                watch.await("home")
                withTimeout(8_000) { Catalog.lists.map { it["home"] }.first { it?.probed == listOf("talk-2b") } }
            }
            assertTrue(fake.modelProbes.isNotEmpty())
        } finally { scope.cancel() }
    }

    /** While a server is added its check looks for live voice too, so the job can be given with the others. */
    @Test fun theCheckOfANewServerOffersLiveVoice() = Fake(chat, realtime = "talk-2b").use { fake ->
        val chats = ModelServer("first", "http://chats.example", "Chats")
        val s = Settings(servers = listOf(chats), onboarded = true)
        val lists = mapOf("first" to list(chat, chats.url))
        val f = ServerForm(null).apply { url = fake.url }
        runBlocking { f.check(s, null); f.offer(s, lists); f.live(s, lists) }
        assertEquals("talk-2b", f.picks[ModelJob.Live])
        assertTrue(ServerLogic.can(sv(fake), f.list, ModelJob.Live))

        // Somebody does it already: offered, and not taken over.
        val busy = s.put(chats).choose(ModelJob.Live, "talk-2b", "first")
        val g = ServerForm(null).apply { url = fake.url }
        runBlocking { val mine = mapOf("first" to list(chat, chats.url).marking(setOf("talk-2b"))); g.check(busy, null); g.offer(busy, mine); g.live(busy, mine) }
        assertNull(g.picks[ModelJob.Live])
        assertTrue(ServerLogic.can(sv(fake), g.list, ModelJob.Live))
    }

    /** llama.cpp says nowhere in its list that a model reads aloud, and names its voices in `/props`. */
    @Test fun aTalkingModelWithVoicesReadsAloudToo() = Fake(chat, realtime = "talk-2b").use { fake ->
        fake.voices = """{"model_path":"talk.gguf","voices":["female","male"]}"""
        val prefs = Prefs(FakePrefs(), PlainBox()).apply { update { Settings(servers = listOf(ModelServer("first", "http://chats.example", "Chats"), sv(fake).copy(id = "home", name = "Home")), onboarded = true, ttsVoice = "alloy") } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val watch = ServerWatch(scope, prefs)
            watch.settled("home", fake.url, list(chat, fake.url))
            val l = runBlocking { withTimeout(8_000) { Catalog.lists.map { it["home"] }.first { l -> l?.probed == listOf("talk-2b") } } }!!
            assertTrue("only when a person picks it", l.forJob(ModelJob.Tts).isEmpty()); assertEquals(listOf("talk-2b"), l.offered(ModelJob.Tts).map { it.id })
            assertEquals("the chat model stays one", "text", l.models.first { it.id == "talk-2b" }.modality)
            assertEquals("the same list keeps it", listOf("talk-2b"), list(chat, fake.url).after(l).offered(ModelJob.Tts).map { it.id })
            assertEquals(listOf("home" to "talk-2b"), VoiceWords.others(prefs.value, mapOf("first" to list(chat, "http://chats.example"), "home" to l)).map { (o, m) -> o.id to m })
            runBlocking {
                prefs.update { it.choose(ModelJob.Tts, "talk-2b", "home") }
                assertTrue(Voices.settle(prefs)); assertEquals("female", prefs.value.ttsVoice)
                val (pcm, rate) = Voices.speech(prefs, "Hello.", "talk-2b")
                assertEquals(480, pcm.size); assertEquals(24_000, rate)
            }
            assertEquals("""{"model":"talk-2b","input":"Hello.","voice":"female","response_format":"pcm","stream":true,"stream_format":"audio"}""", fake.said.single())
        } finally { scope.cancel() }
    }

    /** A model that an earlier version found is asked for its voices once, and one without any speaks nowhere. */
    @Test fun aModelThatWasFoundBeforeIsAskedForItsVoices() = Fake(chat, realtime = "talk-2b").use { fake ->
        val l = list(chat, fake.url).marking(setOf("talk-2b"))
        assertTrue(run(sv(fake), l).isEmpty()); assertTrue(l.offered(ModelJob.Tts).isEmpty())
        fake.voices = """{"voices":["female"]}"""
        assertTrue("once while the app runs", run(sv(fake), l).isEmpty())
        RealtimeProbe.forget()
        assertEquals(listOf("talk-2b"), run(sv(fake), l))
        assertTrue("no session is opened for it", fake.probes.isEmpty())
    }

    @Test fun onlyABoundedNumberOfModelsIsProbed() = Fake("""{"data":[${(0 until 12).joinToString(",") { """{"id":"chat-$it","type":"chat"}""" }}]}""").use { fake ->
        val sv = sv(fake); val l = list("""{"data":[${(0 until 12).joinToString(",") { """{"id":"chat-$it","type":"chat"}""" }}]}""", fake.url)
        assertTrue(run(sv, l).isEmpty())
        assertEquals(RtProbe.MAX_PROBES, fake.modelProbes.size)
    }

    /** A TTS-only llama.cpp model with no realtime endpoint is still discovered through `/props`, offered without takeover, and streamed. */
    @Test fun aLlamaCppTtsOnlyModelIsOfferedWhenRealtimeIs404() {
        val llama = """{"data":[{"id":"kokoro","owned_by":"llamacpp"}]}"""
        Fake(llama, Endpoint.NOT_FOUND).use { fake ->
            fake.voices = """{"voices":["af_heart","am_adam"]}"""
            val prefs = Prefs(FakePrefs(), PlainBox()).apply {
                update { Settings(servers = listOf(ModelServer("first", "http://chats.example", "Chats"), sv(fake).copy(id = "home", name = "Home")), onboarded = true, ttsVoice = "alloy") }
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val watch = ServerWatch(scope, prefs)
                watch.settled("home", fake.url, list(llama, fake.url))
                val l = runBlocking { withTimeout(8_000) { Catalog.lists.map { it["home"] }.first { it?.models?.any { m -> m.id == "kokoro" && m.ttsProbed } == true } } }!!
                val m = l.models.single { it.id == "kokoro" }
                assertTrue(m.llamaCpp); assertTrue(m.ttsProbed); assertTrue(m.speaks)
                assertFalse(m.realtime); assertFalse(m.probed)
                assertEquals("text", m.modality)
                assertEquals(listOf("af_heart", "am_adam"), m.voices)
                assertTrue(l.probed.isEmpty())
                assertTrue("only when a person picks it", l.forJob(ModelJob.Tts).isEmpty())
                assertEquals(listOf("kokoro"), l.offered(ModelJob.Tts).map { it.id })
                assertTrue(l.has(ModelJob.Tts, "kokoro"))
                assertEquals(listOf("home" to "kokoro"), VoiceWords.others(prefs.value, mapOf("first" to list(chat, "http://chats.example"), "home" to l)).map { (o, id) -> o.id to id })
                assertEquals("alloy", prefs.value.ttsVoice)
                assertTrue(prefs.value.pick(ModelJob.Tts).model.isEmpty())
                runBlocking {
                    prefs.update { it.choose(ModelJob.Tts, "kokoro", "home") }
                    assertTrue(Voices.settle(prefs)); assertEquals("af_heart", prefs.value.ttsVoice)
                    val (pcm, rate) = Voices.speech(prefs, "Hello.", "kokoro")
                    assertEquals(480, pcm.size); assertEquals(24_000, rate)
                }
                assertEquals("""{"model":"kokoro","input":"Hello.","voice":"af_heart","response_format":"pcm","stream":true,"stream_format":"audio"}""", fake.said.single())
                assertFalse("/v1/audio/voices" in fake.paths)
            } finally { scope.cancel() }
        }
    }

    /** Model refusal or endpoint refusal on `/v1/realtime` does not stop llama.cpp `/props` voice discovery. */
    @Test fun aLlamaCppTtsOnlyModelIsOfferedWhenRealtimeRefuses() {
        val llama = """{"data":[{"id":"kokoro","owned_by":"llamacpp"}]}"""
        for (ep in listOf(Endpoint.UPGRADE, Endpoint.REFUSED)) {
            RealtimeProbe.forget()
            Fake(llama, ep, realtime = null).use { fake ->
                fake.voices = """{"voices":["af_heart","am_adam"]}"""
                val (rt, voiced) = runWithVoices(sv(fake), list(llama, fake.url))
                assertTrue(rt.isEmpty())
                assertEquals(mapOf("kokoro" to listOf("af_heart", "am_adam")), voiced)
                assertEquals(listOf("/props?model=kokoro"), fake.propsProbes)
            }
        }
    }

    /** Empty `/props` leaves the model unoffered, caps probes at 6 in hint order, skips repeats in a run, and re-runs after restart or list change. */
    @Test fun emptyPropsLeavesModelUnofferedAndRespectsBounds() {
        val llama = """{"data":[{"id":"kokoro","owned_by":"llamacpp"}]}"""
        Fake(llama, Endpoint.NOT_FOUND).use { fake ->
            fake.voices = """{"voices":[]}"""
            val sv = sv(fake); val l = list(llama, fake.url)
            val (rt, voiced) = runWithVoices(sv, l)
            assertTrue(rt.isEmpty()); assertTrue(voiced.isEmpty())
            assertTrue(l.offered(ModelJob.Tts).isEmpty())
            assertFalse(l.models.single().ttsProbed)
            assertEquals(listOf("/props?model=kokoro"), fake.propsProbes)
            assertTrue(runWithVoices(sv, l).second.isEmpty())
            assertEquals("unchanged list is not probed twice in one run", listOf("/props?model=kokoro"), fake.propsProbes)
            RealtimeProbe.forget()
            fake.voices = """{"voices":["af_heart"]}"""
            assertEquals(mapOf("kokoro" to listOf("af_heart")), runWithVoices(sv, l).second)
            assertEquals(2, fake.propsProbes.size)
        }
        RealtimeProbe.forget()
        val many = """{"data":[${(0 until 12).joinToString(",") { """{"id":"${if (it == 10) "audio-10" else "chat-$it"}","owned_by":"llamacpp"}""" }}]}"""
        val changed = """{"data":[${(0 until 13).joinToString(",") { """{"id":"${if (it == 10) "audio-10" else "chat-$it"}","owned_by":"llamacpp"}""" }}]}"""
        Fake(many, Endpoint.NOT_FOUND).use { fake ->
            fake.voices = """{}"""
            val sv = sv(fake); val l = list(many, fake.url)
            assertTrue(runWithVoices(sv, l).second.isEmpty())
            assertEquals(RtProbe.MAX_PROBES, fake.propsProbes.size)
            assertEquals("/props?model=audio-10", fake.propsProbes.first())
            assertTrue(runWithVoices(sv, l).second.isEmpty())
            assertEquals(RtProbe.MAX_PROBES, fake.propsProbes.size)
            assertTrue(runWithVoices(sv, list(changed, fake.url)).second.isEmpty())
            assertEquals(RtProbe.MAX_PROBES * 2, fake.propsProbes.size)
        }
    }

    /** A llama.cpp model found realtime gets `ttsProbed` with its voices and is not queried for `/props` twice. */
    @Test fun aLlamaCppRealtimeModelIsNotQueriedTwiceForProps() {
        val llama = """{"data":[{"id":"talk-2b","owned_by":"llamacpp"}]}"""
        Fake(llama, Endpoint.UPGRADE, realtime = "talk-2b").use { fake ->
            fake.voices = """{"voices":["female","male"]}"""
            val sv = sv(fake); val l = list(llama, fake.url)
            val (rt, voiced) = runWithVoices(sv, l)
            assertEquals(listOf("talk-2b"), rt)
            assertTrue(voiced.isEmpty())
            assertEquals(listOf("/props?model=talk-2b"), fake.propsProbes)
            val marked = l.marking(mapOf("talk-2b" to listOf("female", "male")))
            assertTrue(marked.models.single().let { it.realtime && it.probed && it.ttsProbed && it.speaks && it.voices == listOf("female", "male") })
            RealtimeProbe.forget()
            assertTrue(runWithVoices(sv, marked).second.isEmpty())
            assertEquals(listOf("/props?model=talk-2b"), fake.propsProbes)
        }
    }

    /** Same source preserves `voices` and `ttsProbed`; empty `marking` does not erase them; old JSON without new fields decodes. */
    @Test fun listRefreshPreservesVoicesAndOldJsonDecodes() {
        val llama = """{"data":[{"id":"kokoro","owned_by":"llamacpp"}]}"""
        val l = list(llama, "http://x")
        val voiced = l.markingVoices(mapOf("kokoro" to listOf("af_heart", "am_adam")))
        assertTrue(voiced.models.single().let { it.llamaCpp && it.ttsProbed && !it.realtime && !it.probed && it.speaks })
        val refreshed = list(llama, "http://x").after(voiced)
        assertTrue(refreshed.models.single().let { it.ttsProbed && !it.realtime && !it.probed && it.voices == listOf("af_heart", "am_adam") })
        val alsoRt = voiced.marking(mapOf("kokoro" to emptyList()))
        assertTrue(alsoRt.models.single().let { it.ttsProbed && it.voices == listOf("af_heart", "am_adam") })
        val changed = list("""{"data":[{"id":"kokoro","owned_by":"llamacpp"},{"id":"other","owned_by":"llamacpp"}]}""", "http://x").after(voiced)
        assertFalse(changed.models.first { it.id == "kokoro" }.let { it.ttsProbed || it.speaks })

        val old = """{"models":[{"id":"plain","modality":"text","name":"Plain","alias":false}],"at":5,"url":"http://x"}"""
        Catalog.attach(FakePrefs(mapOf("first" to old)), listOf(ModelServer("first", "http://x")))
        val loaded = Catalog.lists.value["first"]!!.models.single()
        assertFalse(loaded.llamaCpp); assertFalse(loaded.ttsProbed); assertFalse(loaded.speaks)
    }

    /** A cancelled llama.cpp voice pass does not spend its budget and completes on the next run. */
    @Test(timeout = 60_000) fun aCancelledLlamaCppVoicePassCompletesOnRetry() {
        RealtimeProbe.timeoutMs = 10_000
        val llama = """{"data":[{"id":"kokoro","owned_by":"llamacpp"}]}"""
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val entered = java.util.concurrent.CountDownLatch(1)
        val web = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when {
                    request.path == "/v1/models" -> MockResponse().setBody(llama)
                    request.path.orEmpty().startsWith("/v1/realtime") -> MockResponse().setResponseCode(404)
                    request.path == "/props?model=kokoro" -> {
                        if (calls.incrementAndGet() == 1) {
                            entered.countDown()
                            MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                        } else {
                            MockResponse().setBody("""{"voices":["af_heart","am_adam"]}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            start()
        }
        try {
            val url = web.url("/").toString().trimEnd('/')
            val sv = ModelServer("first", url, "Local", "k")
            val l = list(llama, url)
            val firstVoices = linkedMapOf<String, List<String>>()
            runBlocking {
                val job = launch(Dispatchers.IO) {
                    RealtimeProbe.run(sv, l, onVoices = { all, _ -> firstVoices += all }) { _, _ -> }
                }
                assertTrue("first /props probe should start", entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                job.cancel()
                job.join()
            }
            assertTrue(firstVoices.isEmpty())
            val (rt, voiced) = runWithVoices(sv, l)
            assertTrue(rt.isEmpty())
            assertEquals(mapOf("kokoro" to listOf("af_heart", "am_adam")), voiced)
            assertEquals(2, calls.get())
            assertTrue("completed retry is not repeated in the same run", runWithVoices(sv, l).second.isEmpty())
            assertEquals(2, calls.get())
        } finally { web.shutdown() }
    }
}
