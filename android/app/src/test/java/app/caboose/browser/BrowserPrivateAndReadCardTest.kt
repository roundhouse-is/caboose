package app.caboose.browser

import android.webkit.WebView
import app.caboose.MockWebServer
import app.caboose.agent.Builtins
import app.caboose.agent.Caps
import app.caboose.agent.KeepRules
import app.caboose.agent.ToolStep
import app.caboose.agent.Web
import app.caboose.net.RhException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BrowserPrivateAndReadCardTest {
    private val web = MockWebServer()
    private lateinit var realBackend: ProfileJar

    private class FakeProfileJar(var isSupported: Boolean = true) : ProfileJar {
        val defaultJarCookies = mutableMapOf("example.org" to "session=saved")
        val cookies = mutableMapOf<String, MutableMap<String, String>>()
        val storage = mutableMapOf<String, MutableMap<String, String>>()
        val created = mutableListOf<String>()
        val deleted = mutableListOf<String>()

        override fun supported(): Boolean = isSupported

        override fun open(name: String): JarHandle {
            created += name
            cookies[name] = mutableMapOf()
            storage[name] = mutableMapOf()
            return object : JarHandle {
                override val name: String = name
                override fun attach(w: WebView) {}
                override fun clear(w: WebView) {
                    cookies[name]?.clear()
                    storage[name]?.clear()
                }
            }
        }

        override fun delete(name: String): Boolean {
            deleted += name
            cookies.remove(name)
            storage.remove(name)
            return true
        }

        override fun names(): List<String> = cookies.keys.toList()
    }

    private class FakeLane(
        override val chat: String,
        override val privateTask: Boolean = false,
        var signedIn: Boolean = false,
        var read: Boolean = true,
    ) : QuietRead.Lane {
        val opened = mutableListOf<Pair<String, Boolean>>()
        val recorded = mutableListOf<ReadPageCard>()
        var knowsChecks = 0
        override val attended = true
        override val room = 6_000
        override val mayRead get() = read

        override fun busy(job: Job?) = false
        override fun knows(url: String): Boolean {
            knowsChecks++
            return signedIn
        }

        override suspend fun browse(raw: String): String = browse(raw, privateTask)
        override suspend fun browse(raw: String, privateTask: Boolean): String {
            opened += raw to privateTask
            return "[1] a link: More"
        }

        override suspend fun record(card: ReadPageCard) {
            recorded += card
        }
    }

    @Before
    fun setUp() {
        realBackend = PrivateJar.backend
        web.start()
    }

    @After
    fun tearDown() {
        PrivateJar.backend = realBackend
        web.shutdown()
    }

    private fun at(path: String) = web.url(path).toString()

    // ---- private tasks: no saved sign-ins and nothing is kept after ----

    @Test
    fun privateBrowserCopyUsesPlainWordingWithoutJargon() {
        assertEquals("No saved sign-ins. Nothing is kept after.", PRIVATE_CARD_NOTICE)
        assertFalse(PRIVATE_CARD_NOTICE.contains("jar", ignoreCase = true))
        assertFalse(PRIVATE_PANEL_IDLE.contains("jar", ignoreCase = true))
    }

    @Test
    fun privateTaskStartsWithEmptyJarAndDeletesProfileOnFinish() {
        val fake = FakeProfileJar()
        PrivateJar.backend = fake

        val job = Job()
        val task = Browser.begin(job, chat = "c-priv", privateTask = true)
        assertTrue(task.privateTask)
        assertTrue(task.ui.value.privateTask)

        val handle = task.openJar()
        assertTrue(PrivateJar.isPrivateProfile(handle.name))
        assertTrue(fake.cookies.getValue(handle.name).isEmpty())
        assertTrue(fake.storage.getValue(handle.name).isEmpty())

        fake.cookies.getValue(handle.name)["example.org"] = "temp=1"
        fake.storage.getValue(handle.name)["k"] = "v"
        assertEquals("session=saved", fake.defaultJarCookies["example.org"])

        job.complete()

        assertTrue(handle.name in fake.deleted)
        assertFalse(handle.name in fake.cookies)
        assertFalse(handle.name in fake.storage)
        assertEquals("session=saved", fake.defaultJarCookies["example.org"])
        assertNull(runBlocking { QuietRead.turnTo(FakeLane("c-priv")) })
    }

    @Test
    fun privateTaskLeavesNothingBehindOnStop() {
        val fake = FakeProfileJar()
        PrivateJar.backend = fake

        val job = Job()
        val task = Browser.begin(job, chat = "c-stop", privateTask = true)
        val handle = task.openJar()
        fake.cookies.getValue(handle.name)["rooms.example"] = "sid=abc"

        task.stop()
        assertTrue(task.stopped())
        assertTrue(handle.name in fake.deleted)
        assertFalse(handle.name in fake.cookies)
        job.complete()
    }

    @Test
    fun unsupportedMultiProfileFailsClosed() {
        val fake = FakeProfileJar(isSupported = false)
        PrivateJar.backend = fake

        val job = Job()
        val task = Browser.begin(job, chat = "c-unsup", privateTask = true)
        val err = runCatching { task.openJar() }.exceptionOrNull()
        assertTrue(err is RhException)
        assertTrue(fake.created.isEmpty())
        job.complete()
    }

    @Test
    fun privateAndNormalTasksNeverReuseEachOther() {
        val first = Job()
        val normal = Browser.begin(first, chat = "c-mix", privateTask = false)
        Browser.show(normal)
        first.complete()

        val privJob = Job()
        val priv = Browser.begin(privJob, chat = "c-mix", privateTask = true)
        assertNotSame(normal, priv)
        assertTrue(priv.privateTask)

        Browser.hide()
        privJob.complete()
    }

    @Test
    fun quietReadSkipsSavedSignInsWhenPrivateAndCarriesFlagToBrowser() = runBlocking {
        web.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<title>Fares</title><body><p>Day pass is 9.50.</p></body>"))
        val lane = FakeLane("c-qr", signedIn = true)
        val out = QuietRead.open(at("/fares"), lane, privateTask = true)

        assertTrue(out.startsWith(QuietRead.READ))
        assertEquals("private tasks must ignore saved sign-ins", 0, lane.knowsChecks)
        assertTrue(lane.recorded.single().privateTask)

        val turned = QuietRead.turnTo(lane)
        assertEquals("[1] a link: More", turned)
        assertEquals(listOf(at("/fares") to true), lane.opened)
    }

    @Test
    fun crashSweepDeletesLeftoverProfilesExceptActiveOnes() {
        val fake = FakeProfileJar()
        PrivateJar.backend = fake
        fake.open("private-crashed-1")
        fake.open("private-active-2")

        PrivateJar.sweep(null, keep = setOf("private-active-2"))

        assertTrue("private-crashed-1" in fake.deleted)
        assertFalse("private-active-2" in fake.deleted)
        assertFalse("private-crashed-1" in fake.cookies)
        assertTrue("private-active-2" in fake.cookies)
    }

    @Test
    fun browserOpenToolSchemaHasOptionalPrivateAndKeepsPrefixStable() {
        val openTool = Builtins.all.first { it.name == "browser_open" }
        val desc120 = openTool.description.take(120)
        assertTrue(listOf("sign in", "fill in", "press", "web_fetch").all { it in desc120 })
        val props = openTool.schema["properties"]!!.jsonObject
        assertEquals("string", props["url"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("boolean", props["private"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val req = openTool.schema["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("url"), req)

        val a = openTool.schema.toString()
        val b = BrowserTools.all.first { it.name == "browser_open" }.schema.toString()
        assertEquals(a, b)
        assertTrue(Caps.researchTools.containsAll(BrowserTools.names))
    }

    // ---- read card in chat ----

    @Test
    fun readCardCapturesHostOnlyWordCountAndThreeLineExcerpt() = runBlocking {
        web.enqueue(
            MockResponse().setHeader("Content-Type", "text/html").setBody(
                "<title>Departures and fares, Line 4</title>" +
                    "<body><h1>Line 4</h1><p>Day pass is 9.50.</p><p>Evening pass is 6.00.</p><p>Weekend pass is 12.00.</p><p>Night bus runs hourly.</p></body>",
            ),
        )
        val lane = FakeLane("c-card")
        QuietRead.open(at("/line-4/fares?token=secret123"), lane)

        val card = lane.recorded.single()
        assertFalse(card.failed)
        assertEquals("Departures and fares, Line 4", card.title)
        assertFalse("token" in card.host)
        assertFalse("/line-4" in card.host)
        assertTrue(card.words > 0)
        assertTrue(card.excerpt.lines().size <= 3)

        val items = ReadPageCard.fromSteps(listOf(ToolStep("1", "browser.open", """{"url":"${at("/line-4/fares")}"}""", "done", QuietRead.READ + "...", readPage = card)))
        val ready = items.single() as ReadCardItem.Ready
        assertEquals(card, ready.card)
    }

    @Test
    fun readCardShowsReadingFailedAndHidesOnceBrowserIsUsed() {
        val url = "https://example.org/line-4/fares"
        val reading = ReadPageCard.fromSteps(listOf(ToolStep("1", "browser.open", """{"url":"$url","private":true}""", "running")))
        assertTrue(reading.single() is ReadCardItem.Reading)
        assertTrue((reading.single() as ReadCardItem.Reading).privateTask)

        val failedCard = ReadPageCard.failed(url, status = 403, privateTask = true)
        assertTrue(failedCard.failed)
        assertEquals("Could not read this page. It needs a sign-in.", failedCard.reason)
        val failedItems = ReadPageCard.fromSteps(listOf(ToolStep("1", "web.fetch", """{"url":"$url"}""", "failed", readPage = failedCard)))
        assertEquals("Could not read this page. It needs a sign-in.", (failedItems.single() as ReadCardItem.Ready).card.reason)

        val doneCard = ReadPageCard.done(Web.Page(url, "Fares", "Day pass 9.50.", emptyList(), false))
        val afterBrowser = ReadPageCard.fromSteps(
            listOf(
                ToolStep("1", "browser.open", """{"url":"$url"}""", "done", QuietRead.READ + "...", readPage = doneCard),
                ToolStep("2", "browser.read", "{}", "done", "Page"),
            ),
        )
        assertTrue(afterBrowser.isEmpty())
    }

    @Test
    fun readCardButtonsDecideDirectVsConfirmCopyAndSuppressDuplicatePageButtons() {
        assertEquals(ReadCardActions.OpenDecision.Direct, ReadCardActions.openDecision("https://example.org/line-4/fares"))
        assertEquals(ReadCardActions.OpenDecision.Confirm, ReadCardActions.openDecision("http://example.org/line-4"))
        assertEquals(ReadCardActions.OpenDecision.Confirm, ReadCardActions.openDecision("https://xn--80ak6aa92e.example/"))
        assertEquals(ReadCardActions.OpenDecision.Confirm, ReadCardActions.openDecision("https://user:pass@example.org/"))
        assertEquals(ReadCardActions.OpenDecision.Invalid, ReadCardActions.openDecision("javascript:alert(1)"))

        val card = ReadPageCard("https://example.org/line-4/fares", "example.org", "Fares", 12, "Day pass 9.50.")
        assertEquals("https://example.org/line-4/fares", ReadCardActions.copyUrl(card))

        val steps = listOf(
            ToolStep("1", "browser.open", """{"url":"https://example.org/line-4/fares"}""", "done", QuietRead.READ + "...", readPage = card),
            ToolStep("2", "phone.open", """{"url":"https://rooms.example/book"}""", "done", QuietRead.BUTTON + "..."),
        )
        val shown = ReadPageCard.shownUrls(steps)
        assertEquals(setOf("https://example.org/line-4/fares"), shown)
        val remaining = QuietRead.links(steps, "").filterNot { it in shown }
        assertEquals(listOf("https://rooms.example/book"), remaining)
    }

    @Test
    fun keepRulesSanitizeReadCardSecrets() {
        val step = ToolStep(
            id = "1",
            name = "web.fetch",
            args = """{"url":"https://example.org/"}""",
            status = "done",
            result = "ok",
            readPage = ReadPageCard(
                url = "https://example.org/",
                host = "example.org",
                title = "Key sk-abcdefghijklmnop1234",
                words = 4,
                excerpt = "Use sk-abcdefghijklmnop1234",
            ),
        )
        val saved = KeepRules.saved(step)
        assertNotNull(saved.readPage)
        assertFalse("sk-abcdefghijklmnop1234" in saved.readPage!!.title)
        assertFalse("sk-abcdefghijklmnop1234" in saved.readPage!!.excerpt)
        assertTrue(KeepRules.HIDDEN in saved.readPage!!.excerpt)
    }
}
