package app.caboose.net

import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.mail.MapKv
import app.caboose.mail.PlainBox
import app.caboose.net.ServiceFault.Why
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/** Sign-in, tokens and requests against a stand-in that behaves as OpenAI's pages say. */
class ChatGptTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/chatgpt.json")!!.readText()).jsonObject
    private val b64 = Base64.getUrlEncoder().withoutPadding()
    private val pair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private var now = System.currentTimeMillis()
    private val kv = MapKv()
    private val lost = mutableListOf<String>()

    private lateinit var srv: MockWebServer
    private lateinit var issuer: String
    private lateinit var accounts: ChatGptAccounts
    /** What the stand-in gives out and takes. */
    private var refresh = "r0"; private var access = "a0"; private var scope = ChatGpt.SCOPES
    private var token: (Map<String, String>) -> MockResponse? = { null }
    private var chat: (RecordedRequest) -> MockResponse = { stream("text") }
    private var revoke = { MockResponse() }
    private val forms = java.util.Collections.synchronizedList(mutableListOf<Map<String, String>>())
    private val renewals = AtomicInteger()
    private var claims: (MutableMap<String, JsonElement>) -> Unit = {}

    @Before fun start() {
        srv = MockWebServer().apply { start() }
        ServiceBuild.base = srv.url("/x").toString().removeSuffix("/x"); issuer = ChatGpt.issuer
        accounts = open(); ChatGptAccounts.here = accounts
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!.substringBefore('?')
                fun form() = "http://h/?${request.body.clone().readUtf8()}".toHttpUrl().let { u -> u.queryParameterNames.associateWith { u.queryParameter(it).orEmpty() } }.also { forms += it }
                return when {
                    path.endsWith("/oauth/token") -> form().let { f -> token(f) ?: grant(f) }
                    path.endsWith("/oauth/revoke") -> { form(); revoke() }
                    path.endsWith("/jwks.json") -> MockResponse().setBody(keys())
                    path.endsWith("/openid-configuration") -> MockResponse().setBody("""{"issuer":"$issuer","revocation_endpoint":"$issuer/api/accounts/oauth/revoke"}""")
                    request.getHeader("Authorization") != "Bearer $access" -> error(401, "invalid_token")
                    path.endsWith("/v1/models") -> MockResponse().setBody(cases.getValue("models").jsonObject.getValue("body").toString())
                    path.endsWith("/v1/responses") -> chat(request)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
    }
    @After fun end() { srv.close(); ServiceBuild.base = ""; Catalog.forget("s") }

    private fun open(box: PlainBox = PlainBox()) = ChatGptAccounts(kv, box, now = { now }, pauses = listOf(1, 1)) { lost += it }
    private fun error(status: Int, code: String) = MockResponse().setResponseCode(status).setBody("""{"error":{"code":"$code","message":"No."}}""")
    private fun stream(name: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(cases.getValue("streams").jsonArray.map { it.jsonObject }.first { it["name"] == JsonPrimitive(name) }.getValue("lines").jsonArray.joinToString("\n", postfix = "\n") { it.jsonPrimitive.content })

    private fun num(i: java.math.BigInteger) = b64.encodeToString(i.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
    private fun keys(k: KeyPair = pair) = (k.public as RSAPublicKey).let { """{"keys":[{"kty":"RSA","kid":"k1","alg":"RS256","use":"sig","n":"${num(it.modulus)}","e":"${num(it.publicExponent)}"}]}""" }
    private fun id(head: String = """{"alg":"RS256","kid":"k1"}""", key: KeyPair = pair, nonce: String = "n", client: String = "app_1", change: (MutableMap<String, JsonElement>) -> Unit = {}): String {
        val c = mutableMapOf<String, JsonElement>("iss" to JsonPrimitive(issuer), "aud" to JsonPrimitive(client), "sub" to JsonPrimitive("user-1"), "email" to JsonPrimitive("sam@example.net"), "nonce" to JsonPrimitive(nonce), "iat" to JsonPrimitive(now / 1000), "exp" to JsonPrimitive(now / 1000 + 3600)).also(change)
        val body = b64.encodeToString(head.toByteArray()) + "." + b64.encodeToString(JsonObject(c).toString().toByteArray())
        return body + "." + b64.encodeToString(Signature.getInstance("SHA256withRSA").run { initSign(key.private); update(body.toByteArray()); sign() })
    }
    /** Rotates the refresh token, and takes each of them once. */
    private fun grant(f: Map<String, String>): MockResponse {
        if (f["grant_type"] == "refresh_token") { if (f["refresh_token"] != refresh) return MockResponse().setResponseCode(400).setBody("""{"error":"refresh_token_reused"}"""); renewals.incrementAndGet() }
        refresh += "+"; access += "+"
        val fields = mutableMapOf<String, JsonElement>("access_token" to JsonPrimitive(access), "refresh_token" to JsonPrimitive(refresh), "token_type" to JsonPrimitive("Bearer"), "expires_in" to JsonPrimitive(3600), "scope" to JsonPrimitive(scope))
        if (f["grant_type"] != "refresh_token") fields["id_token"] = JsonPrimitive(id(client = f.getValue("client_id"), change = claims))
        return MockResponse().setBody(JsonObject(fields).toString())
    }
    private fun pending(client: String = "", server: String = "") = PendingChatGpt("s", "n", "v", 51423, client, server, now)
    private suspend fun signIn(): ChatGptAccount = accounts.take(pending(), "code", "app_1").also { accounts.bind("app_1", "s") }
    private fun why(f: suspend () -> Unit): Why? = try { runBlocking { f() }; null } catch (e: ServiceFault) { e.why }
    private fun said(f: suspend () -> Unit): String = try { runBlocking { f() }; "" } catch (e: OAuthException) { e.message!! }

    private val sv get() = ModelServer("s", Service.ChatGpt.api, "ChatGPT plan", login = ChatGpt.LOGIN)
    private fun rh() = Rh(sv, waits = listOf(1, 1))
    private val hello = JsonArray(listOf(buildJsonObject { put("role", "user"); put("content", "Hello") }))
    private suspend fun ask(rh: Rh = rh(), intent: String = "interactive") = buildString { rh.chat("gpt-6.2-sol", hello, null, "c", intent) { if (it is ChatEvent.Delta) append(it.text) } }

    @Test fun thePageAsksForExactlyWhatIsDocumented() {
        ServiceBuild.base = ""
        val u = ChatGpt.page("http://127.0.0.1:51423/auth/callback", "urn:uuid:h", "s", "n", "c").toHttpUrl()
        assertEquals("https://auth.openai.com/api/accounts/authorize", "${u.scheme}://${u.host}${u.encodedPath}")
        assertEquals(mapOf("client_id" to "dynamic_agent_client", "agent_name_hint" to "Caboose", "ext_agent_host_id" to "urn:uuid:h", "response_type" to "code", "redirect_uri" to "http://127.0.0.1:51423/auth/callback", "scope" to "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct", "resource" to "https://api.openai.com/v1", "state" to "s", "nonce" to "n", "code_challenge_method" to "S256", "code_challenge" to "c"), u.queryParameterNames.associateWith { u.queryParameter(it) })
        val again = ChatGpt.page("http://127.0.0.1:1/auth/callback", "h", "s", "n", "c", "app_1", "idt", "sam@example.net", consent = true).toHttpUrl()
        assertEquals(listOf("app_1", null, "idt", "sam@example.net", "consent"), listOf("client_id", "agent_name_hint", "id_token_hint", "login_hint", "prompt").map { again.queryParameter(it) })
    }
    @Test fun everyWayBackIsChecked() {
        val c = cases.getValue("callbacks").jsonObject; val state = c.getValue("state").jsonPrimitive.content
        c.getValue("cases").jsonArray.map { it.jsonObject }.forEach { k ->
            val want = k.getValue("reply"); val got = ChatGpt.reply(k.getValue("target").jsonPrimitive.content, state, k.getValue("client").jsonPrimitive.contentOrNull)
            val name = k.getValue("name").toString()
            if (want is JsonArray) assertEquals(name, want.map { it.jsonPrimitive.content }, (got as ChatGpt.Reply.Code).let { listOf(it.code, it.client) })
            else assertEquals(name, want.jsonPrimitive.content, when (got) { ChatGpt.Reply.Denied -> "denied"; ChatGpt.Reply.Stranger -> "stranger"; is ChatGpt.Reply.Broken -> "broken"; is ChatGpt.Reply.Code -> "code" })
        }
        assertEquals(ChatGpt.Reply.Stranger, ChatGpt.reply("/auth/callback?code=c&state=&client_id=a", "", null))
    }

    @Test fun onlyAnAnswerThatIsSignedForThisSignInIsBelieved() {
        fun check(t: String, keys: String = keys()) = IdToken.check(t, keys, issuer, "app_1", "n", now)
        assertEquals(IdToken("user-1", "sam@example.net"), check(id()))
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        fun claim(k: String, v: JsonElement?) = id { if (v == null) it.remove(k) else it[k] = v }
        val s = now / 1000
        mapOf("another key" to id(key = other), "no signature" to id().substringBeforeLast('.') + ".", "alg none" to id(head = """{"alg":"none","kid":"k1"}"""), "alg HS256" to id(head = """{"alg":"HS256","kid":"k1"}"""),
            "no kid" to id(head = """{"alg":"RS256"}"""), "unknown kid" to id(head = """{"alg":"RS256","kid":"k2"}"""), "issuer" to claim("iss", JsonPrimitive("https://evil.example")), "audience" to claim("aud", JsonPrimitive("app_2")),
            "two audiences" to claim("aud", JsonArray(listOf(JsonPrimitive("app_1"), JsonPrimitive("app_2")))), "nonce" to claim("nonce", JsonPrimitive("m")), "no nonce" to claim("nonce", null), "over" to claim("exp", JsonPrimitive(s - 60)), "no end" to claim("exp", null), "no date" to claim("iat", null),
            "from the future" to claim("iat", JsonPrimitive(s + 3000)), "nobody" to claim("sub", JsonPrimitive(" ")), "not a token" to "abc").forEach { (name, t) -> assertThrows(name, OAuthException::class.java) { check(t) } }
        // What the claims say cannot be changed after they were signed.
        val parts = id().split('.'); assertThrows(OAuthException::class.java) { check(parts[0] + "." + b64.encodeToString("""{"sub":"x"}""".toByteArray()) + "." + parts[2]) }
        assertThrows(OAuthException::class.java) { check(id(), """{"keys":[]}""") }
    }

    @Test fun aSignInIsKeptSealedAndSurvivesTheProcess() = runBlocking {
        val host = accounts.host(); assertTrue(host.startsWith("urn:uuid:"))
        val a = signIn()
        assertEquals("sam@example.net", a.email); assertTrue(a.mayChat)
        assertEquals(mapOf("grant_type" to "authorization_code", "client_id" to "app_1", "code" to "code", "code_verifier" to "v", "redirect_uri" to "http://127.0.0.1:51423/auth/callback", "resource" to "https://api.openai.com/v1"), forms.single())
        assertTrue("nothing readable is written", kv.m.values.none { "a0+" in it || "r0+" in it || "sam@" in it })
        assertFalse("a0" in a.toString() || "sam" in a.toString())
        val later = open()
        assertEquals(access, later.token("s")); assertEquals(host, later.host())
        assertTrue(accounts.firstTime()); assertFalse(later.firstTime())
        assertTrue("a key that is gone reads as signed out", ChatGptAccounts(kv, app.caboose.mail.LostBox()).all.value.isEmpty())
    }
    /** OpenAI takes each refresh token once, so one that is lost is a sign-in that is lost. */
    @Test fun aRenewedTokenThatCannotBeWrittenStillCounts() = runBlocking {
        var broken = false; val plain = PlainBox()
        val a = ChatGptAccounts(kv, object : app.caboose.data.SecretBox by plain { override fun seal(text: String) = if (broken) error("the Keystore does not answer") else plain.seal(text) }, now = { now })
        a.take(pending(), "code", "app_1"); a.bind("app_1", "s")
        broken = true; now += 3_600_000
        val new = a.token("s"); assertEquals(access, new); assertEquals(1, renewals.get())
        broken = false; a.reopen()
        assertEquals("after a restart too", access, open().token("s")); assertEquals(1, renewals.get())
    }
    @Test fun aWaitingSignInIsSealedAndEnds() {
        accounts.pending = pending("app_1", "s"); assertEquals(pending("app_1", "s"), open().pending)
        assertTrue(kv.m.values.none { "verifier" in it && "51423" in it })
        now += PendingStore.TTL_MS + 1; assertNull(open().pending)
    }
    @Test fun aBadAnswerSavesNothing() {
        claims = { it["nonce"] = JsonPrimitive("other") }
        assertTrue("Nothing was saved." in said { accounts.take(pending(), "code", "app_1") }); assertTrue(accounts.all.value.isEmpty())
    }
    @Test fun anotherPersonCannotTakeOverARegistration() = runBlocking {
        signIn(); claims = { it["sub"] = JsonPrimitive("user-2") }
        assertTrue("another ChatGPT account" in said { accounts.take(pending("app_1", "s"), "code", "app_1") })
        assertEquals("user-1", accounts.of("s")!!.subject)
    }
    @Test fun aCodeThatWasNotTakenKeepsTheIssuedIdForTheNextTry() {
        token = { MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}""") }
        assertTrue("start again" in said { accounts.take(pending(), "code", "app_9") }); assertEquals("app_9", open().issued)
        token = { null }; runBlocking { accounts.take(pending("app_9"), "code", "app_9") }; assertEquals("", accounts.issued)
    }
    @Test fun anIdThatWasRefusedTwiceIsLetGo() {
        token = { MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}""") }
        said { accounts.take(pending(), "code", "app_9") }; said { accounts.take(pending("app_9"), "code", "app_9") }
        assertEquals("another account needs a new registration", "", open().issued)
    }
    @Test fun aRefusedSignInNamesThePlanAndTheCode() {
        fun no(status: Int, body: String): OAuthException { token = { MockResponse().setResponseCode(status).setBody(body) }; return try { runBlocking { accounts.take(pending(), "code", "app_1") }; throw AssertionError("taken") } catch (e: OAuthException) { e } }
        no(400, """{"error":"invalid_grant","error_description":"code abc123 of sam@example.net"}""").let { assertTrue("Plus or Pro" in it.message!!); assertEquals("OpenAI's code: invalid_grant (400)", it.fine) }
        assertEquals("OpenAI's code: plan_not_allowed (403)", no(403, """{"error":{"code":"plan_not_allowed"}}""").fine)
        assertEquals("OpenAI gave no code (403)", no(403, "<html>").fine)
        assertEquals("never anything that is no such word", "OpenAI gave no code (400)", no(400, """{"error":"ac_9fKq sam@example.net"}""").fine)
        no(503, "").let { assertFalse("a fault is not the plan", "Plus" in it.message!!); assertEquals("OpenAI gave no code (503)", it.fine) }
    }
    @Test fun anIdentityWithoutATokenIsASignInWithoutThePlan() = runBlocking {
        token = { f -> MockResponse().setBody(JsonObject(mapOf("id_token" to JsonPrimitive(id(client = f.getValue("client_id"))), "scope" to JsonPrimitive("openid email ${ChatGpt.PLAN_SCOPE}"))).toString()) }
        val a = accounts.take(pending(), "code", "app_1")
        assertFalse(a.mayChat); assertEquals("sam@example.net", a.email); assertEquals("app_1", open().by("app_1")!!.client)
    }

    @Test fun oneRenewalForAllWhoAskAtOnce() = runBlocking {
        signIn(); now += 58 * 60_000
        val got = (1..12).map { async(Dispatchers.IO) { accounts.token("s") } }.awaitAll()
        assertEquals(setOf(access), got.toSet()); assertEquals(1, renewals.get())
        assertEquals(mapOf("grant_type" to "refresh_token", "client_id" to "app_1", "refresh_token" to "r0+", "resource" to "https://api.openai.com/v1"), forms.last())
        assertEquals("the new one is on the disk", refresh, open().of("s")!!.refresh)
    }
    @Test fun stopDoesNotLoseATokenThatWasJustReplaced() = runBlocking {
        signIn(); now += 58 * 60_000
        val renewed = CompletableDeferred<Unit>()
        token = { grant(it).setBodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS).also { renewed.complete(Unit) } }
        val asking = launch(Dispatchers.IO) { accounts.token("s") }
        renewed.await()
        asking.cancelAndJoin(); token = { null }
        assertEquals(access, accounts.token("s")); assertEquals(1, renewals.get()); assertEquals(refresh, open().of("s")!!.refresh)
    }
    @Test fun onlyAClearNoEndsTheSignIn() {
        cases.getValue("refresh").jsonArray.map { it.jsonObject }.forEach { c ->
            kv.m.clear(); accounts = open(); lost.clear(); token = { null }
            runBlocking { signIn() }
            val code = c.getValue("code").jsonPrimitive.content
            token = { error(c.getValue("status").jsonPrimitive.int, code) }
            now += 58 * 60_000
            if (c.getValue("then").jsonPrimitive.content == "wait") {
                assertEquals("$code: the old one is good for two minutes more", access, runBlocking { accounts.token("s") })
                now += 5 * 60_000; assertEquals(code, Why.Later, why { accounts.token("s") }); assertTrue(accounts.of("s")!!.signedIn); assertTrue(lost.isEmpty())
            } else {
                assertEquals(code, Why.SignedOut, why { accounts.token("s") }); assertEquals(listOf("s"), lost)
                accounts.of("s")!!.let { assertEquals("app_1", it.client); assertTrue(it.refresh.isEmpty() && it.access.isEmpty()); assertEquals(code == "invalid_client", it.gone) }
            }
        }
    }
    @Test fun withoutThePlanNothingIsAsked() = runBlocking {
        scope = "openid profile email offline_access"
        val a = signIn(); assertTrue(a.signedIn); assertFalse(a.mayChat)
        val before = srv.requestCount
        assertEquals(Why.PlanOff, why { ask() }); assertEquals(before, srv.requestCount)
    }

    @Test fun signingOutEndsItThereAndKeepsTheRegistration() = runBlocking {
        signIn(); val host = accounts.host(); val token = refresh
        assertTrue(accounts.leave("app_1", forget = false))
        assertEquals(mapOf("token" to token, "token_type_hint" to "refresh_token", "client_id" to "app_1"), forms.last())
        accounts.of("s")!!.let { assertFalse(it.signedIn); assertEquals("", it.idToken); assertEquals("app_1", it.client) }
        assertEquals(host, accounts.host()); assertEquals(Why.SignedOut, why { accounts.token("s") })
    }
    @Test fun anUnconfirmedSignOutIsSaidAndStillClearsThePhone() = runBlocking {
        signIn(); revoke = { MockResponse().setResponseCode(503) }
        assertFalse(accounts.leave("app_1", forget = true)); assertTrue(accounts.all.value.isEmpty())
        assertEquals("three tries", 3, forms.count { "token_type_hint" in it })
    }
    @Test fun aSignOutThatWasCutShortGoesOnAtTheNextStart() = runBlocking {
        val a = signIn()
        kv.put("a:app_1", PlainBox().seal(Json.encodeToString(ChatGptAccount.serializer(), a.copy(leaving = true, server = "s"))))
        val next = open(); assertEquals(Why.SignedOut, why { next.token("s") })
        val told = CompletableDeferred<Boolean>(); next.sweep { told.complete(it) }
        assertTrue(withTimeout(10_000) { told.await() }); assertEquals("", next.of("s")!!.refresh)
    }

    @Test fun anAnswerComesThroughTheChatClient() = runBlocking {
        signIn()
        var rq: RecordedRequest? = null; chat = { rq = it; stream("text") }
        assertEquals("Hello.", ask())
        assertEquals("/chatgpt/v1/responses", rq!!.path); assertEquals("text/event-stream", rq!!.getHeader("Accept"))
        assertTrue("no header of ours", rq!!.headers.names().none { it.startsWith("x-", true) })
        val l = (rh().look() as Checked.Listed).list; assertEquals("gpt-6.2-sol", l.models.first().id)
    }
    @Test fun aTokenThatEndedInTheMiddleOfAChatIsRenewedOnce() = runBlocking {
        signIn(); access = "other"
        assertEquals("Hello.", ask()); assertEquals(1, renewals.get())
        // A second no is not the token any more, and nobody is signed out for it.
        chat = { error(401, "subscription_sharing_invalid_user").setHeader("x-request-id", "req_5") }
        val e = runCatching { ask() }.exceptionOrNull() as ServiceFault
        assertEquals(Why.Refused, e.why); assertTrue("req_5" in e.message!!); assertEquals(2, renewals.get()); assertTrue(accounts.of("s")!!.signedIn)
    }
    @Test fun noRoomIsTriedAgainAFewTimes() = runBlocking {
        signIn(); val n = AtomicInteger()
        chat = { if (n.incrementAndGet() < 3) error(503, "subscription_sharing_usage_unavailable") else stream("text") }
        assertEquals("Hello.", ask()); assertEquals(3, n.get())
        n.set(-100); assertEquals(Why.Later, why { ask() }); assertEquals(-97, n.get())
    }
    @Test fun aUsedUpPlanIsAskedOnlyWhenAPersonWantsIt() = runBlocking {
        signIn(); val n = AtomicInteger()
        chat = { n.incrementAndGet(); error(429, "subscription_sharing_usage_limit_exceeded") }
        assertEquals(Why.Usage, why { ask() }); assertEquals(1, n.get())
        assertEquals(Why.Usage, why { ask(intent = "background") }); assertEquals("work nobody waits for leaves it alone", 1, n.get())
        chat = { n.incrementAndGet(); stream("text") }
        assertEquals("Hello.", ask()); assertEquals("Hello.", ask(intent = "background")); assertEquals(3, n.get())
        chat = { stream("the plan is used up in the middle") }
        assertEquals(Why.Usage, why { ask() }); chat = { stream("text") }; assertEquals("Hello.", ask())
    }
    @Test fun anAnswerThatStopsHalfwayIsNoAnswer() = runBlocking {
        signIn(); chat = { stream("the stream ends without saying so") }
        assertTrue(runCatching { ask() }.exceptionOrNull() is CutOff)
        val n = AtomicInteger(); chat = { if (n.incrementAndGet() == 1) stream("an error of the server") else stream("text") }
        assertEquals("a fault before the first word is tried once more", "Hello.", ask())
    }
    @Test fun stopEndsTheRequest() = runBlocking {
        signIn(); val got = CompletableDeferred<Unit>()
        chat = { got.complete(Unit); MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }
        val j = launch(Dispatchers.IO) { ask() }
        got.await(); withTimeout(5_000) { j.cancelAndJoin() }
    }

    @Test fun theServerIsNeverMistakenForOneWithAKey() {
        val keyed = Settings(onboarded = true).signedIn("https://api.openai.com", "sk-own", "OpenAI", "k")
        ServiceBuild.base = ""
        val both = keyed.signedIn(Service.ChatGpt.api, "", Service.ChatGpt.name, "plan", login = ChatGpt.LOGIN)
        assertEquals(2, both.servers.size); val (k, p) = both.servers
        assertNull(k.service); assertEquals("sk-own", k.key); assertEquals("/v1/chat/completions", k.path(ModelJob.Chat))
        assertEquals(Service.ChatGpt, p.service); assertEquals("/v1/responses", p.path(ModelJob.Chat)); assertFalse(p.does(ModelJob.Images)); assertFalse(p.isAt("https://api.openai.com"))
        assertEquals("a second account has a row of its own", "ChatGPT plan 2", both.signedIn(Service.ChatGpt.api, "", Service.ChatGpt.name, "plan2", login = ChatGpt.LOGIN).servers.last().name)
        assertTrue(both.signedOut("plan").server("plan")!!.needsKey)
        assertFalse(both.signedOut("plan").signedIn(Service.ChatGpt.api, "", Service.ChatGpt.name, "plan", login = ChatGpt.LOGIN).server("plan")!!.needsKey)
    }
    @Test fun theFirstModelOfTheListIsUsedUntilSomebodyChooses() {
        val l = ChatGpt.list(cases.getValue("models").jsonObject.getValue("body").toString())!!
        val s = Settings(servers = listOf(sv)); val lists = mapOf("s" to l)
        assertEquals("gpt-6.2-sol", Jobs.use(s, ModelJob.Chat, lists)!!.model)
        assertEquals("a-small-one", Jobs.use(s.copy(jobs = mapOf(ModelJob.Chat to JobPick("", "a-small-one"))), ModelJob.Chat, lists)!!.model)
        assertNull(Jobs.use(s, ModelJob.Images, lists)); assertNull(Jobs.use(s, ModelJob.Tts, lists))
    }
}
