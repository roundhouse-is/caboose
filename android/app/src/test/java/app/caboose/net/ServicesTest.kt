package app.caboose.net

import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.ui.Pasted
import app.caboose.ui.ServerLogic
import app.caboose.ui.looksLikeKey
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ServicesTest {
    @After fun reset() { ServiceBuild.base = ""; Catalog.lists.value.keys.forEach { Catalog.forget(it) } }
    private val router = Service.OpenRouter
    private fun plan(id: String) = Service.of(id)!!

    @Test fun aServiceIsKnownByItsAddressHoweverItWasTyped() {
        assertEquals(router, ModelServer("x", "https://openrouter.ai/api").service)
        assertEquals(plan("mammouth"), Service.at("https://api.mammouth.ai/v1"))
        assertNull(ModelServer("x", "https://studio.example.net").service); assertNull(ModelServer.None.service); assertNull(Service.at("https://openrouter.ai.example.net/api"))
    }
    @Test fun aServiceHasItsOwnPathsAndOtherServersKeepTheirs() {
        val r = ModelServer("x", router.api)
        assertEquals("/v1/images", r.path(ModelJob.Images)); assertEquals("/v1/images", r.edits); assertEquals("/v1/chat/completions", r.path(ModelJob.Chat)); assertEquals("/v1/models?output_modalities=all", r.listPath)
        assertTrue("the service's own path is nothing to keep", r.at(ModelJob.Images, "/v1/images").paths.isEmpty())
        val g = ModelServer("g", plan("gemini").api); assertEquals("/v1beta/openai/chat/completions", g.path(ModelJob.Chat)); assertEquals("/v1beta/openai/models", g.listPath)
        val o = ModelServer("o", "https://studio.example.net"); assertEquals("/v1/images/generations", o.path(ModelJob.Images)); assertEquals("/v1/images/edits", o.edits); assertEquals("/v1/models", o.listPath)
    }
    @Test fun aMammouthServerOffersItsImageModelsAndHidesWhatItAnswers404To() {
        val m = ModelServer("m", plan("mammouth").api, key = "k")
        val names = SavedList(listOf("mammouth-recommended", "some-image-model").map { RhModel(it, "text", it, false) }, ListState.Names)
        assertEquals(listOf(ModelJob.Chat, ModelJob.Images, ModelJob.Second, ModelJob.Research), ModelJob.entries.filter { ServerLogic.can(m, names, it) })
        val s = Settings(servers = listOf(m))
        assertNotNull("an image model is offered before the list has loaded", Jobs.use(s, ModelJob.Images, emptyMap()))
        listOf(ModelJob.Stt, ModelJob.Tts, ModelJob.Decisions).forEach { assertNull("$it answers 404", Jobs.use(s, it, emptyMap())) }
        assertNotNull("other servers hide nothing then", Jobs.use(one("https://studio.example.net"), ModelJob.Images, emptyMap()))
        assertEquals("mammouth-recommended", ServerLogic.modelOn(Settings(), m, names, ModelJob.Chat))

        val list = parseList("""{"data":[{"id":"mammouth-recommended","mode":"chat"},{"id":"gpt-image-2","mode":"image_generation"}]}""")!!
            .copy(url = m.url)
        val lists = mapOf(m.id to list)
        assertTrue(ServerLogic.can(m, list, ModelJob.Images))
        assertEquals(listOf("gpt-image-2"), ServerLogic.options(m, list, ModelJob.Images))
        assertEquals("gpt-image-2", Jobs.use(s, ModelJob.Images, lists)?.model)
        assertNull("speech is not listed", Jobs.use(s, ModelJob.Stt, lists))
    }

    @Test fun theFirstSignInIsForEverything() {
        val s = Settings().signedIn(router.api, "k", "OpenRouter", "new")
        assertEquals(ModelServer.FIRST, s.main.id); assertEquals("openrouter/auto", s.chatModel); assertEquals("k", s.key)
    }
    @Test fun aLaterSignInChangesNothingElse() {
        val was = one("https://studio.example.net", "a").choose(ModelJob.Images, "draw").copy(onboarded = true)
        val s = was.signedIn(router.api, "k", "OpenRouter", "new")
        assertEquals(was.jobs, s.jobs); assertEquals(was.main, s.main); assertEquals("k", s.server("new")?.key); assertEquals(listOf(ModelServer.FIRST), s.inUse.map { it.id })
    }
    @Test fun signingInAgainKeepsTheServerAndItsJobs() {
        val was = one("https://studio.example.net", "a").copy(onboarded = true).signedIn(router.api, "k", "OpenRouter", "new").choose(ModelJob.Images, "flux", "new")
        val s = was.signedIn(router.api, "k2", "OpenRouter", "other")
        assertEquals(2, s.servers.size); assertEquals("k2", s.server("new")?.key); assertEquals(JobPick("new", "flux"), s.pick(ModelJob.Images))
    }
    @Test fun afterASignOutAnotherServiceTakesOver() {
        val s = one("https://studio.example.net", "a", "big").copy(onboarded = true).signedOut().signedIn(router.api, "k", "OpenRouter", "new")
        assertEquals("new", s.main.id); assertEquals("openrouter/auto", s.chatModel); assertEquals("the old one stays, without a job", listOf("new"), s.inUse.map { it.id })
    }
    @Test fun signingBackInKeepsTheChosenModel() {
        val first = Settings().signedIn(router.api, "k", "OpenRouter", "new").choose(ModelJob.Images, "flux").copy(onboarded = true)
        assertEquals("flux", first.signedOut().signedIn(router.api, "k2", "OpenRouter", "n2").pick(ModelJob.Images).model)
    }

    private val list = """{"data":[{"id":"openrouter/auto","architecture":{"output_modalities":["text"]}}]}"""
    private fun look(id: String, vararg r: MockResponse, key: String = "k") = MockWebServer().use { s -> r.forEach(s::enqueue); ServiceBuild.base = s.url("/").toString().trimEnd('/'); runBlocking { Rh(ModelServer("x", plan(id).api, key = key)).look() } to List(s.requestCount) { s.takeRequest().path } }
    @Test fun anOpenListDoesNotHideABadKey() {
        val ok = look("openrouter", MockResponse().setBody(list), MockResponse().setBody("""{"data":{"limit":10}}"""))
        assertTrue(ok.first is Checked.Listed); assertEquals(listOf("/openrouter/v1/models?output_modalities=all", "/openrouter/v1/key"), ok.second)
        assertEquals(Checked.Refused, look("openrouter", MockResponse().setBody(list), MockResponse().setResponseCode(401)).first)
        assertTrue("a fault there is no refusal", look("openrouter", MockResponse().setBody(list), MockResponse().setResponseCode(500)).first is Checked.Listed)
        assertEquals(Checked.Refused, look("ollama", MockResponse().setBody(list), MockResponse().setResponseCode(401)).first)
        assertTrue(look("ollama", MockResponse().setBody(list), MockResponse().setResponseCode(400)).first is Checked.Listed)
        assertEquals(Checked.NeedsKey, look("ollama", MockResponse().setBody(list), key = "").first)
    }
    @Test fun googlesWayToRefuseAKeyIsUnderstood() {
        assertEquals(Checked.Refused, look("gemini", MockResponse().setResponseCode(400).setBody("""[{"error":{"code":400,"message":"API key not valid. Please pass a valid API key."}}]""")).first)
        assertEquals(Checked.Trouble(400), look("gemini", MockResponse().setResponseCode(400).setBody("{}")).first)
    }

    @Test fun anAddressAndAKeyAreFoundInWhatWasCopied() {
        assertEquals(Pasted("https://roundhouse.example.net", "rh_0123456789abcdef"), Pasted.of("Address: https://roundhouse.example.net\nKey: rh_0123456789abcdef"))
        assertEquals(Pasted("", "rh_0123456789abcdef"), Pasted.of("rh_0123456789abcdef\n")); assertEquals(Pasted("studio.example.net:7700", ""), Pasted.of("studio.example.net:7700"))
        assertEquals(Pasted("", ""), Pasted.of("see you at 8")); assertEquals(Pasted("", ""), Pasted.of(""))
    }
    @Test fun aSentenceIsNoKey() { assertTrue(looksLikeKey("0123456789abcdef0123")); listOf("", "short", "this is a whole sentence", "https://example.net/0123456789").forEach { assertFalse(it, looksLikeKey(it)) } }

    /** OpenRouter lists models that only judge whether a text is safe as plain text models. Without its own pick, the person picks. */
    @Test fun noModelIsSuggestedThatOnlyLooksLikeAChatModel() {
        fun list(vararg ids: String) = parseList("""{"data":[${ids.joinToString { "{\"id\":\"$it\",\"architecture\":{\"output_modalities\":[\"text\"]}}" }}]}""")!!
        val sv = app.caboose.data.ModelServer("or", Service.OpenRouter.api, key = "k"); val s = app.caboose.data.Settings().put(sv)
        val chat = app.caboose.data.ModelJob.Chat
        assertEquals("openrouter/auto", app.caboose.ui.ServerLogic.modelOn(s, sv, list("a/guard", "openrouter/auto", "b/chat"), chat))
        assertNull(app.caboose.ui.ServerLogic.modelOn(s, sv, list("a/guard", "b/chat"), chat))
    }
}
