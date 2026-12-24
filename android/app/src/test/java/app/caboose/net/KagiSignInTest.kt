package app.caboose.net

import app.caboose.MockWebServer
import app.caboose.agent.Builtins
import app.caboose.agent.SearchFault
import app.caboose.agent.SearchFaultKind
import app.caboose.agent.SearchKind
import app.caboose.agent.SearchProvider
import app.caboose.agent.SearchRefused
import app.caboose.agent.Searching
import app.caboose.agent.WebSearch
import app.caboose.data.Sealer
import app.caboose.data.SecretBox
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.mail.MapKv
import app.caboose.mail.PlainBox
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.KeyGenerator

class KagiSignInTest {
    private lateinit var srv: MockWebServer
    private lateinit var base: String
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val bodies = CopyOnWriteArrayList<String>()

    private var withDeviceEndpoint = false
    private var expectedToken = "kagi-access-1"
    private var expectedRefresh = "kagi-refresh-1"
    private var mcpBehavior: (String, RecordedRequest, String) -> MockResponse = { method, req, _ -> defaultMcp(method, req) }
    private var restStatus = 401
    private var revokeCalled = false
    private var tokenHandler: ((String) -> MockResponse)? = null

    @Before
    fun setUp() {
        KagiSpike.reset()
        SearchProvider.resetCache()
        srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val body = request.body.readUtf8()
                bodies += body
                val p = request.path?.substringBefore('?').orEmpty()
                return when (p) {
                    "/kagi-mcp" -> {
                        val method = runCatching {
                            Json.parseToJsonElement(body).jsonObject["method"]?.jsonPrimitive?.content
                        }.getOrNull().orEmpty()
                        mcpBehavior(method, request, body)
                    }
                    "/.well-known/oauth-protected-resource/kagi-mcp" -> json(
                        """{"resource":"$base/kagi-mcp","authorization_servers":["$base/kagi-auth"],"scopes_supported":["kagi.mcp"]}""",
                    )
                    "/.well-known/oauth-authorization-server/kagi-auth" -> json(
                        """{"issuer":"$base/kagi-auth","authorization_endpoint":"$base/kagi-auth/oauth/v2/authorize","token_endpoint":"$base/kagi-auth/oauth/v2/token","revocation_endpoint":"$base/kagi-auth/oauth/v2/revoke",${
                            if (withDeviceEndpoint) """"device_authorization_endpoint":"$base/kagi-auth/oauth/v2/device_authorization",""" else ""
                        }"scopes_supported":["openid","offline_access","kagi.mcp"],"code_challenge_methods_supported":["S256"]}""",
                    )
                    "/kagi-auth/oauth/v2/token" -> tokenHandler?.invoke(body) ?: defaultToken(body)
                    "/kagi-auth/oauth/v2/device_authorization" -> json(
                        """{"device_code":"dev-code-1","user_code":"KQTR-WM4P","verification_uri":"$base/device","expires_in":300,"interval":1}""",
                    )
                    "/kagi-auth/oauth/v2/revoke" -> {
                        revokeCalled = true
                        MockResponse().setResponseCode(200)
                    }
                    "/kagi-api/search" -> MockResponse().setResponseCode(restStatus).setBody("{}")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        srv.start()
        base = srv.url("/").toString().trimEnd('/')
        ServiceBuild.base = base
    }

    @After
    fun tearDown() {
        ServiceBuild.base = ""
        srv.shutdown()
    }

    private fun json(s: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(s)

    private fun defaultToken(body: String): MockResponse {
        val params = "http://h/?$body".toHttpUrl()
        if (params.queryParameter("grant_type") == "refresh_token") {
            expectedToken = "kagi-access-2"
            expectedRefresh = "kagi-refresh-2"
        }
        return json("""{"access_token":"$expectedToken","refresh_token":"$expectedRefresh","token_type":"Bearer","expires_in":3600,"scope":"openid offline_access kagi.mcp"}""")
    }

    private fun defaultMcp(method: String, req: RecordedRequest): MockResponse {
        val auth = req.getHeader("Authorization")
        if (auth != "Bearer $expectedToken") {
            return MockResponse()
                .setResponseCode(401)
                .setHeader("WWW-Authenticate", """Bearer resource_metadata="$base/.well-known/oauth-protected-resource/kagi-mcp", scope="kagi.mcp"""")
                .setBody("""{"error":"invalid_token"}""")
        }
        return when (method) {
            "initialize" -> json("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-26","capabilities":{}}}""")
                .setHeader("Mcp-Session-Id", "kagi-sess-1")
            "notifications/initialized" -> MockResponse().setResponseCode(202)
            "tools/list" -> json(
                """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"kagi_search_fetch","inputSchema":{"type":"object","properties":{"queries":{"type":"array","items":{"type":"string"}},"limit":{"type":"integer"}},"required":["queries"]}},{"name":"kagi_extract","inputSchema":{"type":"object","properties":{"urls":{"type":"array"}}}}]}}""",
            )
            "tools/call" -> json(
                """{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"{\"meta\":{\"ms\":42},\"data\":{\"search\":[{\"title\":\"Kagi Result\",\"url\":\"https://example.org/kagi\",\"snippet\":\"From <b>Kagi</b> MCP\",\"published\":\"2026-12-17\"}]}}"}]}}""",
            )
            else -> MockResponse().setResponseCode(400)
        }
    }

    @Test
    fun pkceAuthUrlAndReplyChecks() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val challenge = Pkce.challenge(verifier)
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", challenge)
        val d = KagiAuth.Discovery(
            mcpUrl = "https://mcp.kagi.com/mcp",
            resource = "https://mcp.kagi.com/mcp",
            issuer = "https://account.kagi.com",
            authorizationEndpoint = "https://account.kagi.com/oauth/v2/authorize",
            tokenEndpoint = "https://account.kagi.com/oauth/v2/token",
            scope = "openid offline_access kagi.mcp",
        )
        val url = KagiAuth.authorizationUrl(d, "http://localhost:41234/signed-in", challenge, "st-1").toHttpUrl()
        assertEquals(KagiAuth.CLIENT_ID, url.queryParameter("client_id"))
        assertEquals("393794653092071821", url.queryParameter("client_id"))
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        assertEquals(challenge, url.queryParameter("code_challenge"))
        assertEquals("https://mcp.kagi.com/mcp", url.queryParameter("resource"))
        assertEquals("st-1", url.queryParameter("state"))
        assertFalse(url.toString().contains(verifier))

        assertEquals(KagiAuth.Reply.Code("c1"), KagiAuth.parseReply("/signed-in?code=c1&state=st-1&iss=https://account.kagi.com", "st-1", "https://account.kagi.com"))
        assertEquals(KagiAuth.Reply.Stranger, KagiAuth.parseReply("/signed-in?code=c1&state=other", "st-1", "https://account.kagi.com"))
        assertEquals(KagiAuth.Reply.Stranger, KagiAuth.parseReply("/signed-in?code=c1&state=st-1&iss=https://evil.example", "st-1", "https://account.kagi.com"))
        assertEquals(KagiAuth.Reply.Denied, KagiAuth.parseReply("/signed-in?error=access_denied&state=st-1", "st-1"))
        assertEquals(KagiAuth.Reply.Refused("invalid_client"), KagiAuth.parseReply("/signed-in?error=invalid_client&state=st-1", "st-1"))
    }

    @Test
    fun tokenSealingBackupExclusionAndRedaction() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealer = Sealer { key }
        val kv = MapKv()
        val store = KagiStore(kv, object : SecretBox {
            override fun seal(plain: String) = sealer.seal(plain)
            override fun open(sealed: String) = sealer.open(sealed)
        })
        val session = KagiSession(
            mcpUrl = "https://mcp.kagi.com/mcp",
            resource = "https://mcp.kagi.com/mcp",
            issuer = "https://account.kagi.com",
            tokenEndpoint = "https://account.kagi.com/oauth/v2/token",
            accessToken = "super-secret-kagi-access",
            refreshToken = "super-secret-kagi-refresh",
            expiresAt = 123456L,
        )
        store.put(session)
        val rawStored = kv.get("session")!!
        assertFalse(rawStored.contains("super-secret-kagi-access"))
        assertFalse(rawStored.contains("super-secret-kagi-refresh"))
        assertEquals(session, store.get())
        assertEquals("KagiSession(redacted)", session.toString())

        // Tampered ciphertext opens to empty / null.
        kv.put("session", rawStored.dropLast(4) + "AAAA")
        assertNull(store.get())

        assertEquals("kagi_auth", KagiStore.FILE)
        fun xml(name: String) = listOf(
            "src/main/res/xml/$name",
            "app/src/main/res/xml/$name",
            "android/app/src/main/res/xml/$name",
        ).map(::File).first { it.isFile }
        val backupRules = xml("backup_rules.xml")
        val extractionRules = xml("data_extraction_rules.xml")
        assertTrue(backupRules.readText().contains("""path="kagi_auth.xml""""))
        assertTrue(extractionRules.readText().contains("""path="kagi_auth.xml""""))
    }

    @Test
    fun loopbackSignInMcpSearchInChainAndSignOut() = runBlocking {
        val kv = MapKv()
        val store = KagiStore(kv, PlainBox())
        var searchBy = ""
        val controller = KagiController(store, OkHttpClient(), now = { 1_000_000L }, onSearchBy = { searchBy = it })

        var authPage = ""
        controller.begin(
            mcpUrl = "$base/kagi-mcp",
            openBrowser = { url ->
                authPage = url
                val u = url.toHttpUrl()
                val cb = u.queryParameter("redirect_uri")!!
                val st = u.queryParameter("state")!!
                // Simulate browser redirect hitting Loopback listener.
                Thread {
                    val conn = URL("$cb?code=auth-code-1&state=$st").openConnection() as HttpURLConnection
                    conn.instanceFollowRedirects = false
                    conn.responseCode
                    conn.disconnect()
                }.start()
                true
            },
            canListen = true,
        )

        val deadline = System.currentTimeMillis() + 5_000
        while (controller.status.value != KagiController.Status.SignedIn && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertEquals(KagiController.Status.SignedIn, controller.status.value)
        assertTrue(controller.isSignedIn)
        assertEquals("kagi", searchBy)
        assertTrue(authPage.contains("client_id=393794653092071821"))
        assertEquals(SpikeRowState.Passed, KagiSpike.report.value.row(KagiSpikeReport.LOOPBACK)?.state)

        // Ensure check step sent initialize + tools/list, NEVER tools/call (zero search cost).
        assertFalse(bodies.any { it.contains("tools/call") })

        // Now run a search through Searching chain with Kagi first.
        val settings = Settings(searchBy = "kagi", searchFreeFallback = true)
        val chain = Searching(settings, kagiBearer = controller.bearer(), kagiMcpUrl = "$base/kagi-mcp")
        val hits = chain.hits("heat pump test")
        assertEquals(1, hits.size)
        assertEquals("Kagi", hits[0].service)
        assertEquals("Kagi Result", hits[0].title)
        assertEquals("2026-12-17", hits[0].date)

        val toolCallBody = bodies.last { it.contains("tools/call") }
        assertTrue(toolCallBody.contains("kagi_search_fetch"))
        assertTrue(toolCallBody.contains(""""limit":6"""))
        assertFalse("extract_count must never be sent", toolCallBody.contains("extract_count"))
        val callReq = requests.last { it.path == "/kagi-mcp" }
        assertEquals(WebSearch.AGENT, callReq.getHeader("User-Agent"))
        assertEquals(SpikeRowState.Passed, KagiSpike.report.value.row(KagiSpikeReport.MCP_SEARCH)?.state)

        // Spike REST probe records HTTP 401 fallback without leaking query or token.
        assertEquals(401, controller.runSpikeRestProbe())
        assertEquals(SpikeRowState.Fallback, KagiSpike.report.value.row(KagiSpikeReport.REST_TOKEN)?.state)
        val summary = KagiSpike.report.value.summaryText()
        assertFalse(summary.contains(expectedToken))
        assertFalse(summary.contains("heat pump"))

        // Sign out revokes refresh token, clears store & searchBy.
        controller.signOut(clearChoice = true)
        assertTrue(revokeCalled)
        assertFalse(controller.isSignedIn)
        assertNull(store.get())
        assertEquals("", searchBy)
        assertTrue(controller.signOutNote.value)
    }

    @Test
    fun familyMemberRefusalClearsTokensAndRecordsErrorShape() = runBlocking {
        mcpBehavior = { method, _, _ ->
            if (method == "initialize") {
                MockResponse().setResponseCode(403).setBody("""{"error":"family_member_not_owner","message":"Only the owner can use API keys"}""")
            } else MockResponse().setResponseCode(403)
        }
        val kv = MapKv()
        val store = KagiStore(kv, PlainBox())
        var searchBy = ""
        val controller = KagiController(store, OkHttpClient(), now = { 1_000_000L }, onSearchBy = { searchBy = it })
        val d = KagiAuth.discover("$base/kagi-mcp")
        val p = PendingKagiAuth("st-fam", "ver-fam", 0, 1_000_000L, d)
        controller.handleCallback("/signed-in?code=fam-code&state=st-fam", "http://localhost:1/signed-in", p)

        assertEquals(KagiController.Status.FamilyMember, controller.status.value)
        assertNull(store.get())
        assertEquals("", searchBy)
        val errRow = KagiSpike.report.value.row(KagiSpikeReport.ERROR_SHAPE)
        assertEquals(403, errRow?.httpStatus)
        assertEquals(SpikeRowState.Passed, errRow?.state)
    }

    @Test
    fun refusedKeyRejectsWithoutSearchingAndRecordsInitVsList() = runBlocking {
        mcpBehavior = { method, req, _ ->
            if (method == "initialize" && req.getHeader("Authorization") == "Bearer bad-kagi-key") {
                MockResponse().setResponseCode(401).setBody("""{"error":"invalid_key"}""")
            } else defaultMcp(method, req)
        }
        val res = KagiAuth.checkKey("bad-kagi-key", "$base/kagi-mcp")
        assertEquals(KagiAuth.KeyCheck.Refused("initialize", 401), res)
        assertFalse(bodies.any { it.contains("tools/call") })

        val probe = KagiController(KagiStore(MapKv(), PlainBox())).runSpikeRefusedKeyProbe()
        assertTrue("a 401 says nothing about an owner", probe is KagiAuth.McpCheck.Refused)
        assertEquals(SpikeRowState.Passed, KagiSpike.report.value.row(KagiSpikeReport.REFUSED_KEY_INIT)?.state)
    }

    /** A sign-in that works, and then a new one that ends in [code]. */
    private fun again(code: Int): KagiController = runBlocking {
        val store = KagiStore(MapKv(), PlainBox())
        val old = KagiSession(mcpUrl = "$base/kagi-mcp", resource = "$base/kagi-mcp", issuer = "$base/kagi-auth", tokenEndpoint = "$base/kagi-auth/oauth/v2/token", accessToken = "old-access", refreshToken = "old-refresh")
        store.put(old)
        mcpBehavior = { _, _, _ -> MockResponse().setResponseCode(code).setBody("""{"error":"x"}""") }
        val c = KagiController(store, OkHttpClient(), now = { 1_000_000L })
        c.handleCallback("/signed-in?code=c&state=st", "http://localhost:1/signed-in", PendingKagiAuth("st", "ver", 0, 1_000_000L, KagiAuth.discover("$base/kagi-mcp")))
        assertEquals("$code keeps the sign-in from before", old, store.get()); assertTrue(c.isSignedIn)
        c
    }

    @Test
    fun aNewSignInThatDoesNotWorkKeepsTheOldOne() {
        assertEquals(KagiController.Status.NoCredit, again(402).status.value)
        assertEquals(KagiController.Status.Failed("Not signed in", "Kagi takes no more for now. Try again in a few minutes. If this lasts, your limit at Kagi may be reached."), again(429).status.value)
        assertEquals(KagiController.Status.Failed("Not signed in", "Kagi did not accept the new sign-in. Try again."), again(401).status.value)
        assertEquals(KagiController.Status.Failed("Not signed in", "Kagi does not allow this. It gave no reason."), again(403).status.value)
        assertEquals(KagiController.Status.Failed("Not signed in", "Kagi has a fault of its own (503). Try again later."), again(503).status.value)
    }

    @Test
    fun aWaitForTheCodeOutlastsAFaultOnTheWay() = runBlocking {
        val d = KagiAuth.discover("$base/kagi-mcp")
        suspend fun ask(r: MockResponse) = KagiAuth.pollDeviceCode(d.also { tokenHandler = { r } }, "dev-code-1", OkHttpClient())
        assertEquals(KagiAuth.DevicePoll.Pending, ask(MockResponse().setResponseCode(503)))
        assertEquals(KagiAuth.DevicePoll.SlowDown, ask(MockResponse().setResponseCode(429)))
        assertEquals(KagiAuth.DevicePoll.Pending, ask(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)))
        assertEquals(KagiAuth.DevicePoll.Denied, ask(MockResponse().setResponseCode(400).setBody("""{"error":"access_denied"}""")))
        assertEquals(KagiAuth.DevicePoll.Failed(400, "invalid_grant"), ask(MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}""")))
    }

    @Test
    fun tokenRefreshOn401AndChainFallbackSwitchAnd429() = runBlocking {
        val kv = MapKv()
        val store = KagiStore(kv, PlainBox())
        store.put(
            KagiSession(
                mcpUrl = "$base/kagi-mcp",
                resource = "$base/kagi-mcp",
                issuer = "$base/kagi-auth",
                tokenEndpoint = "$base/kagi-auth/oauth/v2/token",
                accessToken = "stale-access",
                refreshToken = "kagi-refresh-1",
                expiresAt = 9_999_999_999_000L,
            ),
        )
        val controller = KagiController(store, OkHttpClient(), now = { 1_000_000L })

        // First MCP call gets 401 for stale-access -> refreshes to kagi-access-2 -> succeeds.
        val chain = Searching(Settings(searchBy = "kagi"), kagiBearer = controller.bearer(), kagiMcpUrl = "$base/kagi-mcp")
        val hits = chain.hits("refresh test")
        assertEquals(1, hits.size)
        assertEquals("kagi-access-2", store.get()?.accessToken)
        assertEquals("kagi-refresh-2", store.get()?.refreshToken)

        // 429 on MCP maps to Quota and falls back to free chain when switch is on, or stops when off.
        mcpBehavior = { method, req, _ ->
            if (method == "tools/call") MockResponse().setResponseCode(429).setBody("""{"error":"usage_limit"}""")
            else defaultMcp(method, req)
        }
        val asked = mutableListOf<SearchKind>()
        val fallbackChain = Searching(
            Settings(searchBy = "kagi", searchFreeFallback = true),
            call = { k, l, q, lang ->
                asked += k
                if (k == SearchKind.Kagi) SearchProvider(k, l, bearer = controller.bearer(), kagiMcpUrl = "$base/kagi-mcp").hits(q, lang)
                else listOf(Builtins.Hit("Free", "https://free.example", "ok", service = k.label))
            },
        )
        val fbHits = fallbackChain.hits("quota test")
        assertEquals(listOf(SearchKind.Kagi, SearchKind.Parallel), asked)
        assertEquals("Parallel", fbHits.single().service)

        val stoppedChain = Searching(
            Settings(searchBy = "kagi", searchFreeFallback = false),
            kagiBearer = controller.bearer(),
            kagiMcpUrl = "$base/kagi-mcp",
        )
        val refused = try {
            stoppedChain.hits("quota test")
            null
        } catch (e: SearchRefused) {
            e
        }
        assertNotNull(refused)
        assertTrue(refused!!.problem!!.words.contains("Nothing else was asked"))
    }

    @Test
    fun deviceCodeFallbackStartsOnlyWhenOfferedAndCompletes() = runBlocking {
        withDeviceEndpoint = true
        var polls = 0
        tokenHandler = { body ->
            polls++
            if (polls == 1) MockResponse().setResponseCode(400).setBody("""{"error":"authorization_pending"}""")
            else defaultToken(body)
        }
        val kv = MapKv()
        val store = KagiStore(kv, PlainBox())
        val controller = KagiController(store, OkHttpClient(), now = { 1_000_000L })
        controller.startDeviceCode("$base/kagi-mcp")

        val deadline = System.currentTimeMillis() + 5_000
        while (controller.status.value != KagiController.Status.SignedIn && System.currentTimeMillis() < deadline) {
            Thread.sleep(25)
        }
        assertEquals(KagiController.Status.SignedIn, controller.status.value)
        assertEquals(SpikeRowState.Fallback, KagiSpike.report.value.row(KagiSpikeReport.LOOPBACK)?.state)
    }

    @Test
    fun researchPlanPriceLineAndSpikeSanitizer() {
        assertEquals("Searches with Kagi: 16, about $0.19. Kagi bills them.", KagiPrice.planLine(16))
        assertEquals("Searches with Kagi: 1, about $0.01. Kagi bills them.", KagiPrice.planLine(1))
        assertEquals("step_ok HTTP 200", KagiSpike.sanitize("step_ok\nHTTP 200!"))
    }
}
