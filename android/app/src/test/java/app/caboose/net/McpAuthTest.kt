package app.caboose.net

import app.caboose.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.URLDecoder

class MemStore : TokenStore {
    val recs = linkedMapOf<String, OAuthRecord>()
    val pending = linkedMapOf<String, PendingAuth>()
    override fun get(key: String) = recs[key]
    override fun put(key: String, rec: OAuthRecord) { recs[key] = rec }
    override fun remove(key: String) { recs.remove(key) }
    override fun keys() = recs.keys.toSet()
    override fun putPending(p: PendingAuth) { pending[p.state] = p }
    override fun takePending(state: String) = pending.remove(state)
}

class McpAuthTest {
    private lateinit var srv: MockWebServer
    private lateinit var base: String
    private val seen = mutableListOf<RecordedRequest>()
    private val bodies = mutableListOf<String>()
    private val tokenReplies = ArrayDeque<MockResponse>()
    private var mcpOk = { auth: String? -> auth == "Bearer access-2" }
    private var withS256 = true
    private var withRegistration = true
    private var prmResource: String? = null
    private var clock = 1_000_000L

    @Before fun up() {
        srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request; bodies += request.body.readUtf8()
                return when (request.path) {
                    "/mcp" -> if (mcpOk(request.getHeader("Authorization"))) MockResponse().setBody("""{"jsonrpc":"2.0","id":1,"result":{"tools":[]}}""")
                        else MockResponse().setResponseCode(401).setHeader("WWW-Authenticate", """Bearer realm="mcp", resource_metadata="$base/.well-known/oauth-protected-resource/mcp", scope="read write"""")
                    "/.well-known/oauth-protected-resource/mcp" -> json("""{"resource":"${prmResource ?: "$base/mcp"}","authorization_servers":["$base/as"],"scopes_supported":["read"]}""")
                    "/.well-known/oauth-authorization-server/as" -> json(
                        """{"issuer":"$base/as","authorization_endpoint":"$base/as/authorize","token_endpoint":"$base/as/token",
                        |${if (withRegistration) """"registration_endpoint":"$base/as/register",""" else ""}
                        |"scopes_supported":["read","offline_access"],
                        |${if (withS256) """"code_challenge_methods_supported":["S256"]""" else """"code_challenge_methods_supported":["plain"]"""}}""".trimMargin())
                    "/as/register" -> MockResponse().setResponseCode(201).setBody("""{"client_id":"client-1"}""")
                    "/as/token" -> tokenReplies.removeFirstOrNull() ?: MockResponse().setResponseCode(500)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        srv.start(); base = srv.url("/").toString().trimEnd('/')
    }
    @After fun down() { srv.shutdown() }

    private fun json(s: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(s)
    private fun tokens(access: String, refresh: String?, exp: Int = 3600) =
        json("""{"access_token":"$access","token_type":"Bearer","expires_in":$exp${refresh?.let { ""","refresh_token":"$it"""" } ?: ""}}""")

    private val http = OkHttpClient()
    private val store = MemStore()
    private var launched: String? = null
    private fun auth() = McpAuth(store, OAuthEngine(http), { launched = it }, { clock })
    private fun query(url: String) = url.substringAfter('?').split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    private fun requestsTo(path: String) = seen.indices.filter { seen[it].path == path }

    // RFC 7636 appendix B
    @Test fun pkceMatchesRfcVector() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val v = Pkce.verifier()
        assertTrue(v.length in 43..128); assertTrue(v.matches(Regex("[A-Za-z0-9_-]+")))
        assertNotEquals(v, Pkce.verifier())
    }

    @Test fun parsesChallenge() {
        val c = WwwAuthenticate.parse(listOf("""Bearer realm="mcp", resource_metadata="https://h/.well-known/x", scope="email profile""""))
        assertEquals("https://h/.well-known/x", c.resourceMetadata); assertEquals("email profile", c.scope)
        assertNull(WwwAuthenticate.parse(listOf("Basic realm=x")).resourceMetadata)
    }

    @Test fun discoversFromChallengeAndRegisters() = runBlocking {
        val a = auth()
        assertEquals(BeginResult.Launched, a.begin("$base/mcp"))
        val url = launched!!; val q = query(url)
        assertTrue(url.startsWith("$base/as/authorize?"))
        assertEquals("code", q["response_type"]); assertEquals("client-1", q["client_id"]); assertEquals("is.roundhouse.caboose:/oauth", q["redirect_uri"])
        assertEquals("S256", q["code_challenge_method"]); assertEquals("$base/mcp", q["resource"])
        assertEquals("read write offline_access", q["scope"])
        val reg = Json.parseToJsonElement(bodies[requestsTo("/as/register").single()]).jsonObject
        assertEquals("none", reg["token_endpoint_auth_method"]!!.jsonPrimitive.content)
        assertEquals("is.roundhouse.caboose:/oauth", reg["redirect_uris"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals(McpState.NeedsSignIn, a.states.value[a.key("$base/mcp")]!!.state)
    }

    @Test fun refusesAuthServerWithoutS256() = runBlocking {
        withS256 = false
        val r = auth().begin("$base/mcp")
        assertTrue(r is BeginResult.Failed); assertNull(launched)
    }

    @Test fun refusesResourceMismatch() = runBlocking {
        prmResource = "https://elsewhere.example/mcp"
        assertTrue(auth().begin("$base/mcp") is BeginResult.Failed); assertNull(launched)
    }

    @Test fun fallsBackToPresetClientId() = runBlocking {
        withRegistration = false
        val a = auth()
        assertTrue(a.begin("$base/mcp") is BeginResult.NeedsClientId); assertNull(launched)
        assertEquals(BeginResult.Launched, a.begin("$base/mcp", clientId = "mine"))
        assertEquals("mine", query(launched!!)["client_id"])
    }

    private suspend fun signIn(a: McpAuth, access: String = "access-1", refresh: String? = "refresh-1", exp: Int = 3600) {
        a.begin("$base/mcp")
        val q = query(launched!!)
        tokenReplies += tokens(access, refresh, exp)
        val r = a.complete("is.roundhouse.caboose:/oauth?code=abc&state=${q["state"]}")
        assertTrue(r.toString(), r is CompleteResult.SignedIn)
    }

    @Test fun exchangeSendsVerifierMatchingChallengeAndResource() = runBlocking {
        val a = auth(); signIn(a)
        val form = bodies[requestsTo("/as/token").single()].split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        assertEquals("authorization_code", form["grant_type"]); assertEquals("abc", form["code"])
        assertEquals(query(launched!!)["code_challenge"], Pkce.challenge(form["code_verifier"]!!))
        assertEquals("$base/mcp", form["resource"])
        assertEquals("access-1", store.recs.values.single().accessToken)
        assertEquals(McpState.Connected, a.states.value[a.key("$base/mcp")]!!.state)
    }

    @Test fun rejectsStateMismatchWithoutExchangingCode() = runBlocking {
        val a = auth(); a.begin("$base/mcp")
        tokenReplies += tokens("evil", "evil")
        val r = a.complete("is.roundhouse.caboose:/oauth?code=abc&state=forged")
        assertTrue(r is CompleteResult.Rejected)
        assertTrue(requestsTo("/as/token").isEmpty()); assertTrue(store.recs.isEmpty())
        // the real state still works once, and only once
        val real = query(launched!!)["state"]
        assertTrue(a.complete("is.roundhouse.caboose:/oauth?code=abc&state=$real") is CompleteResult.SignedIn)
        assertTrue(a.complete("is.roundhouse.caboose:/oauth?code=abc&state=$real") is CompleteResult.Rejected)
    }

    @Test fun rejectsReplyFromAnotherIssuer() = runBlocking {
        val a = auth(); a.begin("$base/mcp")
        tokenReplies += tokens("x", "y")
        val r = a.complete("is.roundhouse.caboose:/oauth?code=abc&state=${query(launched!!)["state"]}&iss=https%3A%2F%2Fother.example")
        assertTrue(r is CompleteResult.Rejected); assertTrue(requestsTo("/as/token").isEmpty())
    }

    @Test fun refreshesBeforeExpiryAndRotates() = runBlocking {
        val a = auth(); signIn(a, "access-1", "refresh-1", exp = 120)
        assertEquals("access-1", a.bearer("$base/mcp").token())
        clock += 100_000   // inside the 60 s early window
        tokenReplies += tokens("access-2", "refresh-2")
        assertEquals("access-2", a.bearer("$base/mcp").token())
        assertEquals("refresh-2", store.recs.values.single().refreshToken)
        clock += 4_000_000
        tokenReplies += tokens("access-3", "refresh-3")
        a.bearer("$base/mcp").token()
        val sent = requestsTo("/as/token").map { bodies[it] }
        assertTrue(sent[1].contains("refresh_token=refresh-1")); assertTrue(sent[2].contains("refresh_token=refresh-2"))
    }

    /** The service has dropped refresh-1 by then, so the next renewal has to send the one that the Keystore did not take. */
    @Test fun aRenewedTokenThatCannotBeWrittenStillCounts() = runBlocking {
        var broken = false; val file = FakePrefs(); val plain = app.caboose.mail.PlainBox()
        val sealed = SealedTokenStore(file, object : SecretBox by plain { override fun seal(plain0: String) = if (broken) error("the Keystore does not answer") else plain.seal(plain0) })
        val a = McpAuth(sealed, OAuthEngine(http), { launched = it }, { clock }); signIn(a, exp = 10)
        broken = true; clock += 100_000; tokenReplies += tokens("access-2", "refresh-2", exp = 10)
        assertEquals("access-2", a.bearer("$base/mcp").token())
        clock += 100_000; tokenReplies += tokens("access-3", "refresh-3")
        assertEquals("access-3", a.bearer("$base/mcp").token())
        assertTrue(bodies[requestsTo("/as/token").last()].contains("refresh_token=refresh-2"))
        broken = false; a.reopen()
        assertEquals("refresh-3", SealedTokenStore(file, plain).get(a.key("$base/mcp"))?.refreshToken)
    }

    @Test fun keepsOldRefreshTokenWhenServerDoesNotRotate() = runBlocking {
        val a = auth(); signIn(a, exp = 10)
        clock += 100_000; tokenReplies += tokens("access-2", null)
        a.bearer("$base/mcp").token()
        assertEquals("refresh-1", store.recs.values.single().refreshToken)
    }

    @Test fun deadRefreshTokenMeansNeedsSignInAndNoTools() = runBlocking {
        val a = auth(); signIn(a, exp = 10)
        clock += 100_000
        tokenReplies += json("""{"error":"invalid_grant"}""").setResponseCode(400)
        try { a.bearer("$base/mcp").token(); fail() } catch (e: RhException) { assertEquals(401, e.code) }
        assertTrue(a.needsSignIn("$base/mcp"))
        assertEquals("", store.recs.values.single().refreshToken); assertEquals("", store.recs.values.single().accessToken)
        assertEquals(McpState.NeedsSignIn, a.status(McpServer(1, "s", "$base/mcp")).state)
        assertEquals(McpState.Disabled, a.status(McpServer(1, "s", "$base/mcp", enabled = false)).state)
    }

    @Test fun aLostSignInIsSaidUntilItIsBackOrDismissed() = runBlocking {
        val u = "$base/mcp"; val a = auth(); val k = a.key(u)
        suspend fun lose(by: McpAuth) {
            clock += 100_000
            tokenReplies += json("""{"error":"invalid_grant"}""").setResponseCode(400)
            try { by.bearer(u).token(); fail() } catch (e: RhException) { by.report(u, e) }
        }
        signIn(a, exp = 10); assertTrue(a.lost.value.isEmpty())
        lose(a)
        assertEquals(setOf(k), a.lost.value)
        assertEquals("the 401 that follows keeps the reason", "The sign-in expired.", a.states.value[k]!!.detail)
        assertEquals("still said after a restart", setOf(k), auth().lost.value)
        signIn(a, exp = 10); assertTrue(a.lost.value.isEmpty())
        lose(a); a.dismiss(u)
        assertTrue(a.lost.value.isEmpty()); assertTrue(a.needsSignIn(u)); assertTrue("dismissed for good", auth().lost.value.isEmpty())
        signIn(a, exp = 10); lose(a); assertEquals("a new loss is said again", setOf(k), a.lost.value)
        a.signOut(u); a.report(u, NeedsSignInException())
        assertTrue("signing out is the user's own doing", a.lost.value.isEmpty())
    }

    @Test fun onlyServersInUseAreSaid() {
        val on = McpServer(1, "on", "u1"); val off = McpServer(2, "off", "u2", enabled = false); val muted = McpServer(3, "muted", "u3", permission = "off"); val fine = McpServer(4, "fine", "u4")
        assertEquals(listOf(on), app.caboose.ui.signedOut(listOf(on, off, muted, fine), setOf("u1", "u2", "u3")) { it })
    }

    @Test fun transientRefreshFailureWithValidTokenIsDegraded() = runBlocking {
        val a = auth(); signIn(a, exp = 90); clock += 40_000   // 50 s left: inside the early window
        tokenReplies += MockResponse().setResponseCode(503)
        assertEquals("access-1", a.bearer("$base/mcp").token())
        assertEquals(McpState.Degraded, a.states.value[a.key("$base/mcp")]!!.state)
        assertTrue(store.recs.values.single().refreshToken.isNotEmpty())
    }

    @Test fun retriesOnceOn401AfterRefresh() = runBlocking {
        val a = auth(); signIn(a)   // access-1 is rejected by the server, access-2 is accepted
        tokenReplies += tokens("access-2", "refresh-2")
        val before = requestsTo("/mcp").size
        val tools = McpClient("$base/mcp", "", a.bearer("$base/mcp"), http).tools()
        assertTrue(tools.isEmpty())
        val mcp = requestsTo("/mcp").drop(before).map { seen[it].getHeader("Authorization") }.filter { it != null }
        assertEquals("Bearer access-1", mcp.first()); assertTrue(mcp.contains("Bearer access-2"))
        assertEquals(1, requestsTo("/as/token").size - 1)
    }

    @Test fun givesUpAfterOneRetry() = runBlocking {
        mcpOk = { false }
        val a = auth(); signIn(a)
        tokenReplies += tokens("access-2", "refresh-2")
        val before = requestsTo("/mcp").size
        try { McpClient("$base/mcp", "", a.bearer("$base/mcp"), http).tools(); fail() } catch (e: RhException) { assertEquals(401, e.code) }
        assertEquals(2, requestsTo("/mcp").size - before)
        assertTrue(a.needsSignIn("$base/mcp"))
    }

    @Test fun aBadHourOfTheServiceKeepsWhatRenewsTheSignIn() = runBlocking {
        mcpOk = { false }
        val u = "$base/mcp"; val a = auth(); signIn(a)
        tokenReplies += tokens("access-2", "refresh-2")
        runCatching { McpClient(u, "", a.bearer(u), http).tools() }.exceptionOrNull().let { a.report(u, it) }
        assertEquals("refresh-2", store.recs.values.single().refreshToken); assertEquals("", store.recs.values.single().accessToken)
        assertTrue("so the page offers to try again", a.signedIn(u) && a.needsSignIn(u)); assertEquals(setOf(a.key(u)), a.lost.value)
        assertFalse("a restart tries by itself", auth().needsSignIn(u))
        mcpOk = { it == "Bearer access-3" }; tokenReplies += tokens("access-3", "refresh-3")
        assertTrue(McpClient(u, "", a.bearer(u), http).tools().isEmpty()); a.report(u, null)
        assertFalse(a.needsSignIn(u)); assertTrue(a.lost.value.isEmpty())
    }

    @Test fun staticTokenStillWorksWithoutSignIn() = runBlocking {
        mcpOk = { it == "Bearer static" }
        val a = auth()
        McpClient("$base/mcp", "static", a.bearer("$base/mcp"), http).tools()
        assertEquals("Bearer static", seen.last { it.path == "/mcp" }.getHeader("Authorization"))
    }

    private fun notesHttp(): OkHttpClient {
        val port = srv.url("/").port
        return OkHttpClient.Builder().addInterceptor { c ->
            val r = c.request()
            if (r.url.host == "notes.example") {
                val u = r.url.newBuilder().scheme("http").host("127.0.0.1").port(port).build()
                c.proceed(r.newBuilder().url(u).build())
            } else c.proceed(r)
        }.build()
    }

    private fun notesServer(withMetadata: Boolean): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val body = request.body.readUtf8(); seen += request; bodies += body
            val u = "https://notes.example/mcp"
            return when {
                request.path == "/mcp" && body.contains("\"tools/call\"") ->
                    MockResponse().setResponseCode(401).setHeader("WWW-Authenticate", """Bearer resource_metadata="https://notes.example/.well-known/oauth-protected-resource/mcp"""")
                request.path == "/mcp" ->
                    json("""{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"list_notes","inputSchema":{"type":"object"}}]}}""")
                withMetadata && request.path == "/.well-known/oauth-protected-resource/mcp" ->
                    json("""{"resource":"$u","authorization_servers":["https://notes.example/as"],"scopes_supported":["read"]}""")
                withMetadata && request.path == "/.well-known/oauth-authorization-server/as" ->
                    json("""{"issuer":"https://notes.example/as","authorization_endpoint":"https://notes.example/as/authorize","token_endpoint":"https://notes.example/as/token","registration_endpoint":"https://notes.example/as/register","scopes_supported":["read"],"code_challenge_methods_supported":["S256"]}""")
                withMetadata && request.path == "/as/register" ->
                    MockResponse().setResponseCode(201).setBody("""{"client_id":"client-1"}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    private suspend fun openListThenProtectedCall(client: OkHttpClient, a: McpAuth) {
        val u = "https://notes.example/mcp"
        assertEquals(listOf("list_notes"), McpClient(u, "", a.bearer(u), http = client).tools().map { it.name })
        var e: RhException? = null
        val c = McpClient(u, "", a.bearer(u), http = client)
        try { c.call("list_notes", buildJsonObject { }); fail("the call should need a sign-in") }
        catch (x: RhException) { e = x }
        assertEquals(401, e?.code)
        a.callRefused(u, "list_notes", c.challenge, e!!)
    }

    @Test fun aServiceWithAnOpenListAndAProtectedCallAsksForASignIn() = runBlocking {
        srv.dispatcher = notesServer(withMetadata = true)
        val client = notesHttp()
        val a = McpAuth(store, OAuthEngine(client), { launched = it }, { clock })
        val u = "https://notes.example/mcp"
        openListThenProtectedCall(client, a)
        assertEquals(McpState.NeedsSignIn, a.states.value[a.key(u)]!!.state)
        a.report(u, null)
        assertEquals("a list that is open again does not say On", McpState.NeedsSignIn, a.states.value[a.key(u)]!!.state)
        assertEquals(BeginResult.Launched, a.begin(u))
        val url = launched!!
        assertTrue(url, url.startsWith("https://notes.example/as/authorize?"))
        assertEquals("client-1", query(url)["client_id"])
        assertEquals(u, query(url)["resource"])
    }

    /** One tool without a right is no service that is signed out. */
    @Test fun aRefusedToolLeavesTheOpenOnesAndEndsWhenItWorksAgain() = runBlocking {
        srv.dispatcher = notesServer(withMetadata = true)
        val client = notesHttp(); val a = McpAuth(store, OAuthEngine(client), { launched = it }, { clock })
        val u = "https://notes.example/mcp"
        a.report(u, RhException("No right to do this", 403))
        assertEquals("a 403 asks for no sign-in", McpState.Failed, a.states.value[a.key(u)]!!.state)
        a.report(u, null)
        openListThenProtectedCall(client, a)
        assertFalse("the open tools are still offered", a.needsSignIn(u))
        a.callWorked(u, "another_tool")
        assertEquals("another tool says nothing about it", McpState.NeedsSignIn, a.states.value[a.key(u)]!!.state)
        a.callWorked(u, "list_notes")
        assertEquals("the key was mended at the service", McpState.Connected, a.states.value[a.key(u)]!!.state)
        openListThenProtectedCall(client, a)
        a.callForgotten(u); a.report(u, null)
        assertEquals("the person entered another key", McpState.Connected, a.states.value[a.key(u)]!!.state)
        assertNull("no sign-in opens by itself", launched)
    }

    @Test fun aListThatAnswered401IsOnAgainWhenItIsOpen() = runBlocking {
        val a = McpAuth(store, OAuthEngine(OkHttpClient()), { launched = it }, { clock })
        val u = "https://notes.example/mcp"
        a.report(u, RhException("Sign in", 401))
        assertEquals(McpState.NeedsSignIn, a.states.value[a.key(u)]!!.state)
        a.report(u, null)
        assertEquals(McpState.Connected, a.states.value[a.key(u)]!!.state)
    }

    @Test fun aProtectedCallWithoutMetadataAsksForAClient() = runBlocking {
        srv.dispatcher = notesServer(withMetadata = false)
        val client = notesHttp()
        val a = McpAuth(store, OAuthEngine(client), { launched = it }, { clock })
        val u = "https://notes.example/mcp"
        openListThenProtectedCall(client, a)
        assertEquals(McpState.NeedsSignIn, a.states.value[a.key(u)]!!.state)
        val r = a.begin(u)
        assertTrue(r.toString(), r is BeginResult.NeedsClientId)
        assertEquals(McpState.NeedsSignIn, a.states.value[a.key(u)]!!.state)
        assertNull(launched)
    }

    @Test fun signOutForgetsTokens() = runBlocking {
        val a = auth(); signIn(a)
        a.signOut("$base/mcp")
        assertTrue(store.recs.isEmpty()); assertNull(a.bearer("$base/mcp").token())
    }

    @Test fun secretsNeverAppearInToStringOrMessages() = runBlocking {
        val rec = OAuthRecord("https://s/mcp", "https://s/mcp", "https://s", "a", "t", "cid", "SECRET-CS", "", "SECRET-AT", "SECRET-RT")
        val texts = listOf(rec.toString(), PendingAuth("STATE-X", "SECRET-VERIFIER", 0, rec).toString(), Tokens("SECRET-AT", "SECRET-RT", 1, "").toString())
        texts.forEach { t -> listOf("SECRET", "STATE-X").forEach { assertFalse("$t leaks $it", t.contains(it)) } }
        val a = auth(); signIn(a, "SECRET-ACCESS", "SECRET-REFRESH", exp = 10)
        clock += 100_000
        tokenReplies += json("""{"error":"invalid_grant","error_description":"SECRET-ACCESS SECRET-REFRESH"}""").setResponseCode(400)
        val msg = try { a.bearer("$base/mcp").token(); "" } catch (e: Exception) { e.message.orEmpty() }
        val status = a.states.value.values.joinToString { it.detail }
        assertFalse(msg.contains("SECRET")); assertFalse(status.contains("SECRET"))
    }

    @Test fun backupRulesExcludeTheTokenFile() {
        val res = File("src/main/res/xml"); val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("""android:allowBackup="false""""))
        assertTrue(manifest.contains("@xml/backup_rules")); assertTrue(manifest.contains("@xml/data_extraction_rules"))
        val file = SealedTokenStore.FILE + ".xml"
        for (f in listOf("backup_rules.xml", "data_extraction_rules.xml")) {
            val t = File(res, f).readText()
            val sections = if (f.startsWith("data")) listOf("cloud-backup", "device-transfer") else listOf("full-backup-content")
            sections.forEach { s ->
                val body = t.substringAfter("<$s>").substringBefore("</$s>")
                assertTrue("$f $s", body.contains("""<exclude domain="sharedpref" path="$file"""))
            }
        }
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @Test fun exportDoesNotCarryOAuthRecords() {
        val fields = BackupDoc.serializer().descriptor.elementNames.toSet()
        assertFalse(fields.any { it.contains("oauth", true) || it.contains("access", true) || it.contains("refresh", true) })
        assertEquals("mcp_auth", SealedTokenStore.FILE)
    }
}
