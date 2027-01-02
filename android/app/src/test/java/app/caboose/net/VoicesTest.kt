package app.caboose.net

import app.caboose.agent.Catalog
import app.caboose.data.*
import app.caboose.mail.PlainBox
import app.caboose.ui.GatewayLink
import app.caboose.ui.ServerWatch
import app.caboose.ui.SpeechSpeed
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class VoicesTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) }; GatewayLink.all.value = emptyMap() }

    /** Has the voices in [names], or no list while they are null, and speaks only in those it [has]. */
    private class Server(@Volatile var names: List<String>?, val has: List<String> = names.orEmpty()) : Dispatcher() {
        val web = MockWebServer().also { it.dispatcher = this; it.start() }
        val url get() = web.url("/").toString().trimEnd('/')
        override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
            "/v1/models" -> MockResponse().setBody("""{"data":[{"id":"tts","modality":"tts"}]}""")
            "/v1/audio/voices" -> names?.let { n -> MockResponse().setBody(n.joinToString(",", """{"data":[""", "]}") { """{"id":"$it"}""" }) } ?: MockResponse().setResponseCode(500)
            "/v1/audio/speech" -> Regex("\"voice\":\"([^\"]*)\"").find(request.body.readUtf8())!!.groupValues[1].let { v -> if (v in has) MockResponse().setBody(v) else MockResponse().setResponseCode(400).setBody("""{"error":{"message":"voice $v is not registered"}}""") }
            else -> MockResponse().setResponseCode(404)
        }
    }
    private fun prefs(vararg s: Server) = Prefs(FakePrefs(), PlainBox()).apply { update { it.copy(servers = s.mapIndexed { i, x -> ModelServer("s$i", x.url) }) } }
    private suspend fun Prefs.until(voice: String) { withTimeout(10_000) { flow.first { it.ttsVoice == voice } } }

    @Test fun theServersOwnWordsAreShownAndNothingElse() {
        assertEquals(listOf(Voice("alba")), Voices.parse("""{"object":"list","data":[{"id":"alba","name":"alba","model":"m","languages":[],"kind":"builtin"}]}"""))
        assertEquals(listOf(Voice("a"), Voice("b")), Voices.parse("""{"voices":["a","b","a",""]}"""))
        assertEquals(listOf(Voice("eva", "de, en, female", listOf("de", "en"))), Voices.parse("""[{"name":"eva","languages":["de","en"],"gender":"female"}]"""))
        assertEquals(listOf(Voice("eva", "de", listOf("de"))), Voices.parse("""[{"name":"eva","language":"de"}]""")); assertEquals(emptyList<Voice>(), Voices.parse("""{"ok":true}"""))
    }
    @Test fun theVoiceSpeaksTheLanguageOfTheWords() {
        val all = listOf(Voice("emma", "en-GB", listOf("en-GB")), Voice("lena", "de", listOf("de")), Voice("max"))
        val of = listOf("emma" to "en", "emma" to "de", "emma" to "fr", "emma" to "", "max" to "de", "gone" to "de").map { (now, l) -> Voices.speaking(now, all, l) }
        assertEquals(listOf("emma", "lena", "emma", "emma", "max", "gone"), of)
    }
    @Test fun theServerIsAskedForItsVoicesBeforeItSpeaksTheFirstTime() = runBlocking {
        val s = Server(listOf("alba")); val p = prefs(s)
        assertEquals("alba", String(Voices.speech(p, "Hi.", "tts").first))
        assertEquals(listOf("/v1/audio/voices", "/v1/audio/speech"), generateSequence { s.web.takeRequest(0, java.util.concurrent.TimeUnit.SECONDS) }.map { it.path }.toList())
        s.web.shutdown()
    }
    @Test fun aVoiceThatIsNotListedGivesWayOnlyToAList() {
        assertEquals("alba", Voices.fit("af_heart", listOf(Voice("alba"), Voice("anna")))); assertEquals("anna", Voices.fit("anna", listOf(Voice("alba"), Voice("anna")))); assertEquals("mine", Voices.fit("mine", emptyList()))
    }
    @Test fun theFirstStartAnotherServerAndABackupAllEndWithAVoiceThatIsThere() = runBlocking {
        val one = Server(listOf("alba", "anna")); val two = Server(listOf("nova")); val p = prefs(one, two)
        // One thread for the watch: a task queued on it after a change runs once the watch has taken that change in.
        val watch = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(watch + SupervisorJob())
        try {
            val w = ServerWatch(scope, p); w.start()
            p.until("alba")
            p.update { it.copy(ttsVoice = "anna") }; withContext(watch) { yield() }; assertEquals("anna", p.value.ttsVoice)
            p.update { it.copy(ttsVoice = "from_a_backup") }; p.until("alba")
            p.update { it.choose(ModelJob.Tts, "tts", "s1") }; p.until("nova")
        } finally { scope.cancel(); watch.close(); one.web.shutdown(); two.web.shutdown() }
    }
    @Test fun aListThatFailedIsReadAgainWhenTheVoiceIsRefused() = runBlocking {
        val s = Server(null, has = listOf("alba")); val p = prefs(s)
        Voices.settle(p); assertEquals("af_heart", p.value.ttsVoice)
        val e = runCatching { Voices.speech(p, "Hi.", "tts") }.exceptionOrNull()
        assertEquals("The server does not have the voice af_heart. Pick another one in Settings.", app.caboose.audio.ReadAloud.why(e!!, p.value.ttsVoice))
        s.names = listOf("alba")
        assertEquals("alba", String(Voices.speech(p, "Hi.", "tts").first)); assertEquals("alba", p.value.ttsVoice)
        s.web.shutdown()
    }
    @Test fun aServiceHasVoicesForEachModel() = runBlocking {
        fun model(id: String, voices: String) = """{"id":"$id","architecture":{"output_modalities":["speech"]},"endpoints":["/api/v1/audio/speech"],"supported_voices":[$voices]}"""
        val sv = ModelServer("or", Service.OpenRouter.api, key = "k")
        val p = Prefs(FakePrefs(), PlainBox()).apply { update { it.copy(servers = listOf(sv)).choose(ModelJob.Tts, "t", "or") } }
        Catalog.put("or", parseList("""{"data":[${model("t", "\"ada\",\"bo\"")},${model("u", "\"cy\"")}]}""")!!, keep = false)
        assertEquals(listOf(Voice("ada"), Voice("bo")), Voices.load(sv, "t")); assertEquals(listOf(Voice("cy")), Voices.load(sv, "u")); assertEquals(listOf(Voice("ada"), Voice("bo")), Voices.known(sv, "t"))
        Voices.settle(p); assertEquals("ada", p.value.ttsVoice)
        p.update { it.choose(ModelJob.Tts, "u", "or") }; Voices.settle(p); assertEquals("cy", p.value.ttsVoice)
    }
    @Test fun aLlamaCppModelWithNoVoicesOmitsVoiceField() = runBlocking {
        val bodies = mutableListOf<String>()
        val web = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/v1/audio/speech" -> {
                        bodies += request.body.readUtf8()
                        MockResponse().setHeader("Content-Type", "audio/pcm;rate=24000").setBody(okio.Buffer().write(ByteArray(480)))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            start()
        }
        try {
            val url = web.url("/").toString().trimEnd('/')
            val sv = ModelServer("ll", url)
            val p = Prefs(FakePrefs(), PlainBox()).apply { update { it.copy(servers = listOf(sv), ttsVoice = "alloy").choose(ModelJob.Tts, "kokoro", "ll") } }
            Catalog.put("ll", parseList("""{"data":[{"id":"kokoro","owned_by":"llamacpp"}]}""")!!.copy(url = url), keep = false)
            assertEquals(480, Voices.speech(p, "Hello.", "kokoro").first.size)
            assertEquals("""{"model":"kokoro","input":"Hello.","response_format":"pcm"}""", bodies.single())
        } finally { web.shutdown() }
    }
    @Test fun aLlamaCppModelWithVoicesUsesPropsVoicesAndStreams() = runBlocking {
        val bodies = mutableListOf<String>()
        val paths = mutableListOf<String>()
        val web = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    paths += request.path.orEmpty()
                    return when (request.path) {
                        "/v1/audio/speech" -> {
                            bodies += request.body.readUtf8()
                            MockResponse().setHeader("Content-Type", "audio/pcm;rate=24000").setBody(okio.Buffer().write(ByteArray(480)))
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            start()
        }
        try {
            val url = web.url("/").toString().trimEnd('/')
            val sv = ModelServer("ll", url)
            val p = Prefs(FakePrefs(), PlainBox()).apply { update { it.copy(servers = listOf(sv), ttsVoice = "alloy").choose(ModelJob.Tts, "kokoro", "ll") } }
            val list = parseList("""{"data":[{"id":"kokoro","owned_by":"llamacpp"}]}""")!!.copy(url = url).markingVoices(mapOf("kokoro" to listOf("af_heart", "am_adam")))
            Catalog.put("ll", list, keep = false)
            assertEquals(listOf(Voice("af_heart"), Voice("am_adam")), Voices.load(sv, "kokoro"))
            assertTrue(Voices.settle(p)); assertEquals("af_heart", p.value.ttsVoice)
            assertEquals(480, Voices.speech(p, "Hello.", "kokoro").first.size)
            assertEquals("""{"model":"kokoro","input":"Hello.","voice":"af_heart","response_format":"pcm","stream":true,"stream_format":"audio"}""", bodies.single())
            assertFalse("/v1/audio/voices" in paths)
        } finally { web.shutdown() }
    }
    @Test fun aSpeedHasOneName() = SpeechSpeed.all.forEach { (n, v) -> assertEquals(n, SpeechSpeed.name(v)); assertEquals(v, SpeechSpeed.of(n)) }
}
