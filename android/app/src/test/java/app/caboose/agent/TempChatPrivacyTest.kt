package app.caboose.agent

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.FakePrefs
import app.caboose.data.Memory
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.mail.PlainBox
import app.caboose.net.NetworkProxyConfig
import app.caboose.net.PrivacyHeaders
import app.caboose.net.ProxyState
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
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
        assertEquals(setOf("web_fetch", "open_url", "document_read"), Modes.filterExtra(extra, TempChatSwitches(pageReading = true)))
        assertEquals(setOf("document_read"), Modes.filterExtra(extra, TempChatSwitches(pageReading = true, researchAndTools = true, localOnly = true, localOnlyAvailable = true)))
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
        assertEquals("Off", reset.summary.aboutStateLabel)
    }
}
