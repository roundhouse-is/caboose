package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.agent.AnswerTag
import app.caboose.agent.Catalog
import app.caboose.agent.Fault
import app.caboose.data.ModelServer
import app.caboose.net.ServiceFault.Why
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ServiceFaultTest {
    @After fun reset() { ServiceBuild.base = ""; Catalog.lists.value.keys.forEach { Catalog.forget(it) } }
    private fun ask(id: String, vararg r: MockResponse, then: (MockWebServer) -> Unit = {}, call: suspend (Rh) -> Unit = { it.chat("m", JsonArray(emptyList()), null, "s") { } }): Throwable? = MockWebServer().use { s ->
        r.forEach(s::enqueue); ServiceBuild.base = s.url("/").toString().trimEnd('/')
        runBlocking { runCatching { call(Rh(ModelServer("x1", Service.of(id)!!.api, key = "k"), quietMs = NO_LOOK)) }.exceptionOrNull() }.also { then(s) }
    }
    private fun error(code: Int, meta: String = "", message: String = "It said no") = MockResponse().setResponseCode(code).setBody("""{"error":{"code":$code,"message":"$message"${if (meta.isEmpty()) "" else ",\"metadata\":$meta"}}}""")
    private fun why(id: String, vararg r: MockResponse) = (ask(id, *r) as? ServiceFault)?.why
    private val account = { left: Double -> MockResponse().setBody("""{"data":{"limit":10,"limit_remaining":$left}}""") }

    @Test fun theLimitOfCabooseAndAnEmptyAccountAreToldApart() {
        assertEquals(Why.Limit, why("openrouter", error(402, """{"limit_source":"openrouter_key_limit"}"""), account(0.0)))
        val e = ask("openrouter", error(403, """{"limit_source":"openrouter_key_limit","limit_usd":25,"spend_usd":25}""")) as ServiceFault
        assertEquals(Why.Limit, e.why); assertTrue(e.message!!.startsWith("OpenRouter stops Caboose at $25.")); assertEquals("x1", e.server)
        assertEquals(Why.Credit, why("openrouter", error(402, """{"limit_source":"openrouter_credits"}""")))
        assertEquals("no name given, so the account is asked", Why.Limit, why("openrouter", error(402), account(0.0))); assertEquals(Why.Credit, why("openrouter", error(402), account(4.0)))
    }
    @Test fun aLostSignInIsNotMixedUpWithARefusedMessage() {
        assertEquals(Why.SignedOut, why("openrouter", error(401))); assertEquals(Why.Message, why("openrouter", error(403)))
        assertEquals(Why.Busy, why("openrouter", error(402, """{"limit_source":"openrouter_in_flight_budget"}"""))); assertEquals(Why.Limit, why("openrouter", error(403, """{"limit_source":"openrouter_guardrail_budget"}""")))
        assertNull("another fault is no service fault", why("openrouter", error(500)))
        assertEquals(Why.SignedOut, (runBlocking { runCatching { Rh(ModelServer("x", Service.OpenRouter.api, needsKey = true)).speech("a", "m", "v") }.exceptionOrNull() } as ServiceFault).why)
    }
    @Test fun aLimitInTheMiddleOfAnAnswerCountsToo() =
        assertEquals(Why.Credit, why("openrouter", MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\ndata: {\"error\":{\"code\":402,\"message\":\"x\",\"metadata\":{\"limit_source\":\"openrouter_credits\"}},\"choices\":[]}\n\n")))
    @Test fun aPlanSaysWhatItSaid() {
        val e = ask("mammouth", error(429, message = "Three hours are over")) as ServiceFault
        assertEquals(Why.Plan, e.why); assertEquals("Mammouth takes no more for now. Try again later. It said: Three hours are over. Your message is kept.", e.message)
        assertEquals(Why.Plan, why("mistral", error(402))); assertEquals(Why.SignedOut, why("mistral", error(401)))
    }
    @Test fun otherServersKeepTheirWords() = MockWebServer().use { s ->
        s.enqueue(error(401))
        val e = runBlocking { runCatching { Rh(ModelServer("x", s.url("/").toString(), key = "k")).speech("a", "m", "v") }.exceptionOrNull() }
        assertFalse(e is ServiceFault); assertEquals("The server refused this key. Check it in Settings.", e?.message)
    }
    @Test fun theRowRemembersWhyAndWho() {
        val m = Fault.row("c", ServiceFault(Why.Limit, "ab:c", "text", 402, ""), partial = true)
        assertEquals(Why.Limit to "ab:c", Fault.service(m)); assertEquals("Caboose reached its limit", Fault.title(m)); assertEquals("text", m.content)
        assertNull(Fault.service(Fault.row("c", RhException("x"), partial = true)))
    }

    @Test fun onlyAPriceThatWasSentIsCounted() = runBlocking {
        val m = CostMeter(); assertNull(m.total)
        fun usage(s: String) = Json.parseToJsonElement(s).jsonObject
        m.add(null); m.add(usage("""{"prompt_tokens":3}""")); m.add(usage("""{"cost":null}""")); assertNull(m.total)
        // Helpers run beside each other under the same turn.
        withContext(m) { List(10) { async(kotlinx.coroutines.Dispatchers.Default) { kotlin.coroutines.coroutineContext[CostMeter]!!.add(usage("""{"cost":0.001}""")) } }.awaitAll() }
        assertEquals(0.01, m.total!!, 1e-9)
        assertEquals(listOf("$0.0021", "$0.04", "$1.20", "less than $0.0001"), listOf(0.0021, 0.04, 1.2, 0.00001).map(CostMeter::line))
    }
    @Test fun theUsualModelIsNotNamedAsAnotherOne() { assertEquals("Written by a/b.", AnswerTag.about("by:openrouter/auto", "a/b")); assertTrue("big" in AnswerTag.about("by:big", "a/b")) }

    private val picture = java.util.Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
    @Test fun picturesGoToTheirOwnPath() {
        val m = CostMeter(); val bodies = mutableListOf<Pair<String?, JsonObject>>()
        val e = ask("openrouter", MockResponse().setBody("""{"data":[{"b64_json":"$picture"}],"usage":{"cost":0.03}}"""), MockResponse().setBody("""{"data":[{"b64_json":"$picture"}]}"""),
            then = { s -> repeat(2) { s.takeRequest().let { bodies += it.path to Json.parseToJsonElement(it.body.readUtf8()).jsonObject } } }) { rh -> withContext(m) { assertArrayEquals(byteArrayOf(1, 2, 3), rh.image("flux", "a train")); rh.edit("flux", listOf(byteArrayOf(9)), "red") } }
        assertNull(e); assertEquals(0.03, m.total!!, 1e-9)
        assertEquals(listOf("/openrouter/v1/images", "/openrouter/v1/images"), bodies.map { it.first })
        assertEquals("sizes differ by model", setOf("model", "prompt"), bodies[0].second.keys)
        assertEquals("data:image/png;base64,CQ==", bodies[1].second["input_references"]!!.jsonArray[0].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
    }
    @Test fun aSpeechModelSpeaksWithAVoiceItHas() {
        Catalog.put("x1", parseList("""{"data":[{"id":"t","architecture":{"output_modalities":["speech"]},"endpoints":["/api/v1/audio/speech"],"supported_voices":["ada","bo"]},{"id":"u","architecture":{"output_modalities":["speech"]},"endpoints":["/api/v1/audio/speech"],"supported_voices":null},{"id":"p","architecture":{"output_modalities":["image"]},"endpoints":["/api/v1/images"]}]}""")!!, keep = false)
        assertEquals(listOf("p"), Catalog.lists.value["x1"]!!.forJob(app.caboose.data.ModelJob.Images).map { it.id })
        fun voice(model: String, v: String): String? { var sent: JsonObject? = null; ask("openrouter", MockResponse().setBody("aa"), then = { sent = Json.parseToJsonElement(it.takeRequest().body.readUtf8()).jsonObject }) { it.speech("hi", model, v) }; return sent!!["voice"]?.jsonPrimitive?.content }
        assertEquals("ada", voice("t", "af_heart")); assertEquals("bo", voice("t", "bo")); assertNull(voice("u", "af_heart"))
    }
}
