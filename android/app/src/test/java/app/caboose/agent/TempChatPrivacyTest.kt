package app.caboose.agent

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.FakePrefs
import app.caboose.data.JobPick
import app.caboose.data.McpServer
import app.caboose.data.Memory
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.data.keep
import app.caboose.browser.QuietRead
import app.caboose.mail.MapKv
import app.caboose.mail.PlainBox
import app.caboose.net.ChatGpt
import app.caboose.net.ChatGptAccount
import app.caboose.net.ChatGptAccounts
import app.caboose.net.McpClient
import app.caboose.net.NetworkProxyConfig
import app.caboose.net.PrivacyHeaders
import app.caboose.net.ProxyState
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.Service
import app.caboose.net.ServiceBuild
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TempChatPrivacyTest {
    private lateinit var savedDb: AppDb
    private lateinit var tempDb: AppDb

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        savedDb = Room.inMemoryDatabaseBuilder(ctx, AppDb::class.java).allowMainThreadQueries().build()
        tempDb = Room.inMemoryDatabaseBuilder(ctx, AppDb::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() {
        TempChatPrivacy.onDeviceModel = { OnDeviceModelState() }
        savedDb.close()
        tempDb.close()
    }

    @Test fun defaultsFollowOwnerDecisionsAndRememberWebSearchChoice() {
        val fake = FakePrefs()
        val prefs = Prefs(fake, PlainBox(), "1.0.0")
        assertTrue(prefs.value.tempWebSearch)

        val state = TempChatPrivacyState.forPrefs(prefs, OnDeviceModelState(available = false))
        assertTrue(state.switches.value.webSearch)
        assertFalse(state.switches.value.pageReading)
        assertFalse(state.switches.value.researchAndTools)
        assertTrue(state.switches.value.redact)
        assertFalse(state.switches.value.readerFallbacks)
        assertFalse(state.switches.value.shouldRedactAttachment("att-1"))
        assertFalse(state.switches.value.localOnlyAvailable)
        assertEquals("No save · Web on · Readers off · Tools off · Redact on", state.snapshot.value.statusLine)

        state.setWebSearch(false)
        assertFalse(prefs.value.tempWebSearch)
        assertEquals("No save · Web off · Tools off · Redact on", state.snapshot.value.statusLine)

        // A new temporary chat starts with the remembered web search choice.
        val next = TempChatPrivacyState.forPrefs(prefs, OnDeviceModelState(available = false))
        assertFalse(next.switches.value.webSearch)
    }

    @Test fun localOnlyRequiresAvailableOnDeviceModel() {
        val unavailable = TempChatPrivacyState(TempChatPrivacy.forChat(Settings(), OnDeviceModelState(false)), { Settings() })
        assertFalse(unavailable.setLocalOnly(true))
        assertFalse(unavailable.switches.value.localOnly)

        val available = TempChatPrivacyState(
            TempChatPrivacy.forChat(Settings(), OnDeviceModelState(true, label = "Local test")),
            { Settings() },
        )
        assertTrue(available.setLocalOnly(true))
        assertTrue(available.switches.value.localOnly)
        assertFalse(available.switches.value.effectiveWebSearch)
        assertFalse(available.switches.value.allowsNetwork)
        assertEquals("No save · Local only · Redact on", available.snapshot.value.statusLine)
    }

    @Test fun privateModeSetsOrdinaryChatDefaultsWithoutDeletingKeys() {
        val start = Settings(
            aboutOff = false,
            aboutCount = true,
            memOn = true,
            memUrl = "https://mem.example.test",
            memSync = true,
            memCard = true,
            suggestionsOn = true,
            privateBrowser = false,
            resolveMerchantsAuto = true,
            searchBy = SearchKind.Searxng.id,
            searchLogins = mapOf(SearchKind.Searxng.id to SearchLogin("https://search.example.test", "k")),
            searchFreeFallback = true,
        )
        assertFalse(TempChatPrivacy.isPrivateModeActive(start))

        val priv = TempChatPrivacy.applyPrivateMode(start)
        assertTrue(TempChatPrivacy.isPrivateModeActive(priv))
        assertTrue(priv.aboutOff)
        assertFalse(priv.aboutCount)
        assertFalse(priv.memOn)
        assertFalse(priv.memSync)
        assertFalse(priv.suggestionsOn)
        assertTrue(priv.privateBrowser)
        assertFalse(priv.resolveMerchantsAuto)
        assertEquals(false, priv.toolOn[PastChats.NAME])
        assertFalse(priv.searchFreeFallback)
        assertEquals("https://search.example.test", priv.searchLogin(SearchKind.Searxng).url)
        assertEquals("k", priv.searchLogin(SearchKind.Searxng).key)
    }

    @Test fun modesExtraRespectsTempChatSwitches() {
        val extra = setOf("web_fetch", "alarm_set", "open_url", "document_read", "image_generate")
        assertEquals(extra, Modes.filterExtra(extra, null))
        assertEquals(setOf("document_read"), Modes.filterExtra(extra, TempChatSwitches()))
        assertEquals(setOf("web_fetch", "document_read"), Modes.filterExtra(extra, TempChatSwitches(pageReading = true)))
        assertEquals(extra, Modes.filterExtra(extra, TempChatSwitches(pageReading = true, researchAndTools = true)))
        assertEquals(setOf("document_read"), Modes.filterExtra(extra, TempChatSwitches(pageReading = true, researchAndTools = true, localOnly = true, localOnlyAvailable = true)))
    }

    @Test fun statusLineFollowsSharedCanonicalVectors() {
        val vectors = Json.parseToJsonElement(
            javaClass.getResource("/temp-chat-status.json")!!.readText(),
        ).jsonObject
        for (c in vectors["cases"]!!.jsonArray.map { it.jsonObject }) {
            val name = c["name"]!!.jsonPrimitive.contentOrNull.orEmpty()
            val switches = TempChatSwitches(
                webSearch = c["web_search"]!!.jsonPrimitive.boolean,
                pageReading = c["page_reading"]!!.jsonPrimitive.boolean,
                researchAndTools = c["research_and_tools"]!!.jsonPrimitive.boolean,
                localOnly = c["local_only"]!!.jsonPrimitive.boolean,
                redact = c["redact"]!!.jsonPrimitive.boolean,
                readerFallbacks = c["reader_fallbacks"]!!.jsonPrimitive.boolean,
            )
            val kind = SearchKind.of(c["search_kind"]!!.jsonPrimitive.contentOrNull.orEmpty())
            assertEquals(name, c["want"]!!.jsonPrimitive.contentOrNull.orEmpty(), TempChatPrivacy.statusLine(switches, kind))
        }
    }

    @Test fun searchPrivacyCatalogRecommendsOwnSearxngAndMarksTermsUnverified() {
        val rec = SearchPrivacyCatalog.of(SearchPrivacyCatalog.recommended)
        assertEquals(SearchKind.Searxng, rec.kind)
        assertTrue(rec.recommended)
        assertTrue(rec.isPrivate)
        assertTrue(SearchPrivacyCatalog.all().all { !it.termsVerified })
        assertEquals(listOf("Parallel", "Firecrawl", "Exa"), SearchPrivacyCatalog.freePageReaders)

        val snap = TempChatPrivacy.snapshot(TempChatSwitches(webSearch = true), Settings(searchBy = "searxng"))
        assertTrue(snap.searchCard.visible)
        assertTrue(snap.searchCard.freePageReadersOff)
        assertEquals("No save · Web on (SearXNG) · Readers off · Tools off · Redact on", snap.statusLine)
        assertEquals(ProxyState.NO_PROXY_IP_NOTE, snap.ipVisibilityNote)
    }

    @Test fun proxyConfigParsesValidUrlsAndRejectsInvalidOrCredentialedUrls() {
        val empty = NetworkProxyConfig.parse("")
        assertFalse(empty.configured)
        assertEquals(ProxyState.NO_PROXY_IP_NOTE, empty.ipNote)

        val http = NetworkProxyConfig.parse("http://127.0.0.1:8080")
        assertTrue(http.valid)
        assertTrue(http.available)
        assertNotNull(http.toJavaProxy())
        assertEquals(ProxyState.PROXY_IP_NOTE, http.ipNote)

        val socks = NetworkProxyConfig.parse("socks5://127.0.0.1:9050")
        assertTrue(socks.valid)
        assertNotNull(socks.toJavaProxy())

        val https = NetworkProxyConfig.parse("https://127.0.0.1:8443")
        assertFalse(https.valid)
        assertNull(https.toJavaProxy())
        assertEquals("Use http:// or socks5://.", https.error)

        val missingPort = NetworkProxyConfig.parse("http://127.0.0.1")
        assertFalse(missingPort.valid)
        assertNull(missingPort.toJavaProxy())

        val withCreds = NetworkProxyConfig.parse("http://user:secret@127.0.0.1:8080")
        assertFalse(withCreds.valid)
        assertFalse(withCreds.toString().contains("secret"))
        assertFalse(withCreds.error.contains("secret"))
    }

    @Test fun privacyHeadersAndProxyApplyOnlyToEphemeralRequests() {
        val base = OkHttpClient()
        assertSame(base, PrivacyHeaders.clientFor(base, "http://127.0.0.1:8080", ephemeral = false))
        assertSame(base, PrivacyHeaders.clientFor(base, "", ephemeral = true))
        assertNotNull(PrivacyHeaders.clientFor(base, "http://127.0.0.1:8080", ephemeral = true).proxy)
        try {
            PrivacyHeaders.clientFor(base, "ftp://bad", ephemeral = true)
            fail("Expected invalid proxy to fail closed")
        } catch (_: RhException) {
            // Expected
        }

        val ordinaryReq = PrivacyHeaders.applyTo(Request.Builder().url("https://example.test"), ephemeral = false).build()
        assertNull(ordinaryReq.header("Cache-Control"))
        assertNull(ordinaryReq.header("DNT"))
        assertNull(ordinaryReq.header(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL))

        val tempReq = PrivacyHeaders.applyTo(Request.Builder().url("https://example.test"), ephemeral = true, roundhouse = true).build()
        assertEquals("no-store", tempReq.header("Cache-Control"))
        assertEquals("no-cache", tempReq.header("Pragma"))
        assertEquals("1", tempReq.header("DNT"))
        assertEquals("1", tempReq.header("Sec-GPC"))
        assertEquals("1", tempReq.header(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL))
    }

    @Test fun pageReadingSkipsFreeReadersAndKagiWhenFallbacksDisabled() = runBlocking {
        var freeCalled = false
        var kagiCalled = false
        val host = object : PageReading.Host {
            override val settings: Settings = Settings()
            override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = ""
            override suspend fun image(url: String): ByteArray? = null
            override fun kagiSignedIn(): Boolean = true
            override suspend fun kagiRead(url: String): String? { kagiCalled = true; return "kagi text" }
            override suspend fun freeRead(kind: SearchKind, url: String, ephemeral: Boolean, proxyUrl: String): String? {
                freeCalled = true
                return "reader text"
            }
            override suspend fun phone(url: String, ephemeral: Boolean, proxyUrl: String): Web.Page = throw PageAnswered(403)
            override suspend fun article(url: String, title: String, text: String): Boolean = true
        }
        try {
            PageReading.read("https://example.test/page", h = host, allowReaderFallbacks = false, ephemeral = true)
            fail("Expected PageUnread when fallbacks are disabled")
        } catch (_: PageUnread) {
            assertFalse(kagiCalled)
            assertFalse(freeCalled)
        }

        val withFallback = PageReading.read("https://example.test/page", h = host, allowReaderFallbacks = true, ephemeral = false)
        assertTrue(kagiCalled)
        assertEquals("kagi text", withFallback.text)
    }

    @Test fun tailNoteLivesOutsideSystemPromptAndMentionsPlaceholders() {
        val sysBefore = ContextEngine.template(Tier.Full, temporary = true)
        val note = TempChatPrivacy.tailNote(TempChatSwitches(webSearch = false, pageReading = false, researchAndTools = false, redact = true))
        assertTrue("Web search is off" in note)
        assertTrue("Page reading is off" in note)
        assertTrue("Research and external tools are off" in note)
        assertTrue("[NAME_1]" in note)
        assertEquals(sysBefore, ContextEngine.template(Tier.Full, temporary = true))
    }

    @Test fun memorySummaryAndResetClearSavedFactsWithoutTouchingTempDb() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox(), "1.0.0")
        prefs.update {
            it.copy(
                aboutOff = false,
                aboutCount = true,
                memOn = true,
                memUrl = "https://mem.example.test",
                memSync = true,
            )
        }
        savedDb.dao().upsert(Conversation("c-saved", "Saved chat", 1, 1))
        savedDb.dao().insert(Memory(text = "Likes tea", source = "learned", createdAt = 1, chat = "c-saved", key = "k1"))
        savedDb.dao().insert(Memory(text = "No loud rooms", source = "learned", createdAt = 2, never = true, chat = "c-saved"))
        tempDb.dao().upsert(Conversation("c-temp", "Temp chat", 1, 1))
        tempDb.dao().insert(Memory(text = "Temp note", source = "you", createdAt = 3))

        val desk = MemorySummaryDesk(savedDb, prefs)
        val before = desk.summary()
        assertTrue(before.aboutEnabled)
        assertEquals(2, before.aboutFactCount)
        assertEquals(1, before.aboutActiveCount)
        assertEquals(1, before.aboutTurnedDownCount)
        assertTrue(before.memEnabled)
        assertTrue(before.memSyncEnabled)
        assertTrue(before.pastChatsEnabled)
        assertEquals(MemorySummaryDesk.PROVIDER_LIMIT_NOTE, before.providerLimitNote)

        val reset = desk.reset()
        assertEquals(2, reset.deletedCount)
        assertEquals(1, reset.activeDeletedCount)
        assertEquals(1, reset.turnedDownDeletedCount)
        assertTrue(reset.aboutSetToNothing)
        assertTrue(reset.memUntouched)
        assertTrue(reset.chatsUntouched)
        assertTrue(prefs.value.aboutOff)
        assertFalse(prefs.value.aboutCount)
        assertTrue(savedDb.dao().memoriesOnce().isEmpty())
        assertTrue(savedDb.dao().conversation("c-saved")!!.forgot)
        assertEquals(1, tempDb.dao().memoriesOnce().size)
        assertEquals(0, reset.summary.aboutFactCount)
        assertEquals("Nothing", reset.summary.aboutStateLabel)
    }

    @Test fun memoryResetWithMemOffStillReportsMemUntouchedAndNothing() = runBlocking {
        val prefs = Prefs(FakePrefs(), PlainBox(), "1.0.0")
        prefs.update { it.copy(aboutOff = false, aboutCount = true, memOn = false, memUrl = "") }
        savedDb.dao().insert(Memory(text = "Prefers tea", source = "you", createdAt = 1))

        val reset = MemorySummaryDesk(savedDb, prefs).reset()
        assertEquals(1, reset.deletedCount)
        assertTrue(reset.aboutSetToNothing)
        assertTrue(reset.memUntouched)
        assertTrue(reset.chatsUntouched)
        assertEquals("Nothing", reset.summary.aboutStateLabel)
        assertFalse(reset.summary.memEnabled)
    }

    @Test fun rhSendsEphemeralRoundhouseHeaderOnlyToRoundhouseServers() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/").toString().trimEnd('/')
            val rhBody = """{"data":[{"id":"m1","owned_by":"roundhouse"}]}"""
            repeat(4) { server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(rhBody)) }

            val prevAccounts = runCatching { ChatGptAccounts.here }.getOrNull()
            val kv = MapKv()
            val box = PlainBox()
            val now = System.currentTimeMillis()
            val account = ChatGptAccount(
                client = "app_1",
                subject = "user-1",
                email = "sam@example.net",
                server = "srv-login",
                access = "tok-test",
                scopes = setOf(ChatGpt.PLAN_SCOPE),
                expiresAt = now + 3_600_000L,
            )
            kv.put("a:app_1", box.keep(Json.encodeToString(ChatGptAccount.serializer(), account)))
            ServiceBuild.base = url
            ChatGptAccounts.here = ChatGptAccounts(kv, box, now = { now })

            val roundhouse = ModelServer("srv-rh", url, "RH", key = "k")
            val openRouter = ModelServer("srv-or", Service.OpenRouter.api, "OR", key = "k")
            val loginServer = ModelServer("srv-login", url, "Login", key = "k", login = "chatgpt")
            val nonRh = ModelServer("srv-plain", url, "Plain", key = "k")
            Catalog.put("srv-plain", SavedList(emptyList(), ListState.Full, roundhouse = false, url = url), keep = false)
            try {
                Rh(roundhouse, ephemeral = true).page()
                val rhReq = server.takeRequest()
                assertEquals("1", rhReq.getHeader(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL))
                assertEquals("no-store", rhReq.getHeader("Cache-Control"))

                Rh(openRouter, ephemeral = true).page()
                val orReq = server.takeRequest()
                assertNull(orReq.getHeader(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL))
                assertEquals("no-store", orReq.getHeader("Cache-Control"))

                Rh(loginServer, ephemeral = true).page()
                val loginReq = server.takeRequest()
                assertNull(loginReq.getHeader(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL))
                assertEquals("no-store", loginReq.getHeader("Cache-Control"))

                Rh(nonRh, ephemeral = true).page()
                val plainReq = server.takeRequest()
                assertNull(plainReq.getHeader(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL))
                assertEquals("no-store", plainReq.getHeader("Cache-Control"))
            } finally {
                ServiceBuild.base = ""
                prevAccounts?.let { ChatGptAccounts.here = it }
                Catalog.forget("srv-rh")
                Catalog.forget("srv-or")
                Catalog.forget("srv-login")
                Catalog.forget("srv-plain")
            }
        }
    }

    @Test fun agentFailsClosedOnLocalOnlyEvenWhenModelMarkedAvailable() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs.get(ctx)
        val saved = prefs.value
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/").toString().trimEnd('/')
            prefs.update {
                it.copy(
                    servers = listOf(ModelServer(ModelServer.FIRST, url, "Local", key = "k")),
                    jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")),
                    onboarded = true,
                )
            }
            try {
                val switches = TempChatSwitches(localOnly = true, localOnlyAvailable = true)
                val agent = Agent(ctx, tempDb, temporary = true, tempSwitches = { switches })
                tempDb.dao().upsert(Conversation("c-local", "Local", 1, 1))
                val msg = Message(conversationId = "c-local", role = "user", content = "Hello", createdAt = 1)
                tempDb.dao().insert(msg)

                agent.warm("c-local", listOf(msg))
                assertEquals(0, server.requestCount)

                val err = runCatching {
                    agent.run("c-local", listOf(msg), null, useTools = true) {}
                }.exceptionOrNull()
                assertTrue(err is RhException)
                assertEquals(0, server.requestCount)
            } finally {
                prefs.update { saved }
            }
        }
    }

    @Test fun delegateAndCompactSendEphemeralHeadersInTempChat() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs.get(ctx)
        val saved = prefs.value
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/").toString().trimEnd('/')
            val sse = "data: {\"choices\":[{\"delta\":{\"content\":\"done\"},\"finish_reason\":\"stop\"}],\"model\":\"chat-a\"}\n\ndata: [DONE]\n\n"
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse))
            prefs.update {
                it.copy(
                    servers = listOf(ModelServer(ModelServer.FIRST, url, "RH", key = "k")),
                    jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")),
                    onboarded = true,
                )
            }
            try {
                val offEnv = ToolEnv(
                    ctx, tempDb, prefs, {}, model = "chat-a", temporary = true,
                    tempSwitches = TempChatSwitches(researchAndTools = false),
                )
                val refused = Delegate.run(buildJsonObject {
                    put("tasks", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("Check: inspect page")) })
                }, offEnv)
                assertTrue(refused.startsWith("Error:"))
                assertEquals(0, server.requestCount)

                val onEnv = ToolEnv(
                    ctx, tempDb, prefs, {}, model = "chat-a", temporary = true,
                    tempSwitches = TempChatSwitches(researchAndTools = true),
                )
                Delegate.run(buildJsonObject {
                    put("tasks", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("Check: answer briefly")) })
                }, onEnv)
                val subReq = server.takeRequest()
                assertEquals("no-store", subReq.getHeader("Cache-Control"))
                assertEquals("1", subReq.getHeader(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL))

                tempDb.dao().upsert(Conversation("c-sum", "Sum", 1, 1))
                repeat(10) { i ->
                    tempDb.dao().insert(Message(conversationId = "c-sum", role = if (i % 2 == 0) "user" else "assistant", content = "Turn $i words", createdAt = i.toLong()))
                }
                val compacted = ContextEngine(ctx, tempDb, temporary = true, tempSwitches = { TempChatSwitches() }).compact("c-sum", Budget.forCtx(16_000).copy(keepLast = 2))
                assertTrue(compacted)
                val sumReq = server.takeRequest()
                assertEquals("no-store", sumReq.getHeader("Cache-Control"))
                assertEquals("1", sumReq.getHeader(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL))
            } finally {
                prefs.update { saved }
            }
        }
    }

    @Test fun quietReadForwardsEphemeralAndDisablesReaderFallbacks() = runBlocking {
        val prevHost = PageReading.host
        var freeCalled = false
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/article").toString()
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody("<title>Hi</title><body><p>Public article text for the test.</p></body>"))
            PageReading.host = object : PageReading.Host {
                override val settings: Settings = Settings()
                override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = ""
                override suspend fun image(url: String): ByteArray? = null
                override fun isPublic(url: String): Boolean = true
                override suspend fun freeRead(kind: SearchKind, url: String, ephemeral: Boolean, proxyUrl: String): String? {
                    freeCalled = true
                    return "fallback"
                }
                override suspend fun phone(url: String, ephemeral: Boolean, proxyUrl: String): Web.Page =
                    if (url.endsWith("/blocked")) throw PageAnswered(403)
                    else Web.page(url, ephemeral = ephemeral, proxyUrl = proxyUrl)
                override suspend fun article(url: String, title: String, text: String): Boolean = true
            }
            try {
                val lane = object : QuietRead.Lane {
                    override val chat = "c-temp"
                    override val attended = true
                    override val room = 4_000
                    override val mayRead = true
                    override val allowReaderFallbacks = false
                    override val ephemeral = true
                    override fun busy(job: Job?) = false
                    override fun knows(url: String) = false
                    override suspend fun browse(raw: String) = "browser:$raw"
                }
                val readOut = QuietRead.open(url, lane)
                assertTrue(readOut.startsWith(QuietRead.READ))
                val req = server.takeRequest()
                assertEquals("no-store", req.getHeader("Cache-Control"))
                assertEquals("1", req.getHeader("DNT"))

                val blockedOut = QuietRead.open(server.url("/blocked").toString(), lane)
                assertTrue(blockedOut.startsWith("browser:"))
                assertFalse(freeCalled)
            } finally {
                PageReading.host = prevHost
            }
        }
    }

    @Test fun serverToolsRecreatesClientWhenProxyKeyChanges() {
        var currentProxy = ""
        val created = mutableListOf<String>()
        val tools = ServerTools(
            connect = { s -> created += currentProxy; McpClient(s.url, "", ephemeral = true, proxyUrl = currentProxy) },
            report = { _, _ -> },
            key = { currentProxy },
        )
        val srv = McpServer(id = 1L, name = "Demo", url = "https://mcp.example.test", token = "")
        val first = tools.client(srv)
        val same = tools.client(srv)
        assertSame(first, same)
        currentProxy = "http://127.0.0.1:8080"
        val rotated = tools.client(srv)
        assertTrue(first !== rotated)
        assertEquals(listOf("", "http://127.0.0.1:8080"), created)
    }

    @Test fun readOutPageHonorsTempPageReadingLocalOnlyAndReaderFallbacks() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(FakePrefs(), PlainBox(), "1.0.0")
        val prevHost = PageReading.host
        var freeCalled = false
        var kagiCalled = false
        MockWebServer().use { server ->
            server.start()
            val url = server.url("/article").toString()
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody("<title>Hi</title><body><p>Public article text for the test.</p></body>"))
            PageReading.host = object : PageReading.Host {
                override val settings: Settings = Settings()
                override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = ""
                override suspend fun image(url: String): ByteArray? = null
                override fun isPublic(url: String): Boolean = true
                override fun kagiSignedIn(): Boolean = true
                override suspend fun kagiRead(url: String): String? { kagiCalled = true; return "kagi text" }
                override suspend fun freeRead(kind: SearchKind, url: String, ephemeral: Boolean, proxyUrl: String): String? {
                    freeCalled = true
                    return "reader text"
                }
                override suspend fun phone(url: String, ephemeral: Boolean, proxyUrl: String): Web.Page =
                    if (url.endsWith("/blocked")) throw PageAnswered(403)
                    else Web.page(url, ephemeral = ephemeral, proxyUrl = proxyUrl)
                override suspend fun article(url: String, title: String, text: String): Boolean = true
            }
            try {
                val pageOffEnv = ToolEnv(
                    ctx, tempDb, prefs, {}, temporary = true,
                    tempSwitches = TempChatSwitches(pageReading = false, researchAndTools = true),
                )
                try {
                    ReadOut.page(url, pageOffEnv)
                    fail("Expected ReadOut.page to reject when pageReading is off")
                } catch (e: RhException) {
                    assertEquals("Page reading is off for this temporary chat.", e.message)
                }

                val localOnlyEnv = ToolEnv(
                    ctx, tempDb, prefs, {}, temporary = true,
                    tempSwitches = TempChatSwitches(pageReading = true, localOnly = true),
                )
                try {
                    ReadOut.page(url, localOnlyEnv)
                    fail("Expected ReadOut.page to reject when localOnly is on")
                } catch (e: RhException) {
                    assertEquals("Page reading is off for this temporary chat.", e.message)
                }
                assertEquals(0, server.requestCount)

                val allowEnv = ToolEnv(
                    ctx, tempDb, prefs, {}, temporary = true,
                    tempSwitches = TempChatSwitches(pageReading = true, readerFallbacks = false),
                )
                val words = ReadOut.page(url, allowEnv)
                assertTrue("Public article text" in words.text)
                val req = server.takeRequest()
                assertEquals("no-store", req.getHeader("Cache-Control"))
                assertEquals("1", req.getHeader("DNT"))

                try {
                    ReadOut.page(server.url("/blocked").toString(), allowEnv)
                    fail("Expected PageFault when fallbacks are disabled")
                } catch (_: ReadOut.PageFault) {
                    assertFalse(freeCalled)
                    assertFalse(kagiCalled)
                }
            } finally {
                PageReading.host = prevHost
            }
        }
    }
}
