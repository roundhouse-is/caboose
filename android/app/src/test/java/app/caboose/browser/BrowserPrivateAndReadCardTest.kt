package app.caboose.browser

import android.webkit.WebView
import app.caboose.MockWebServer
import app.caboose.agent.Builtins
import app.caboose.agent.Caps
import app.caboose.agent.KeepRules
import app.caboose.agent.SearchLine
import app.caboose.agent.SearchProblem
import app.caboose.agent.SearchSource
import app.caboose.agent.ToolStep
import app.caboose.agent.Web
import app.caboose.net.RhException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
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
import java.io.File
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

        override suspend fun open(name: String): JarHandle {
            created += name
            cookies[name] = mutableMapOf()
            storage[name] = mutableMapOf()
            return object : JarHandle {
                override val name: String = name
                override fun attach(w: WebView) {}
                override suspend fun clear(w: WebView) {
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

        val handle = runBlocking { task.openJar() }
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
        val handle = runBlocking { task.openJar() }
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
        val err = runBlocking { runCatching { task.openJar() }.exceptionOrNull() }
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
    fun aFailedReadOutGetsTheReadCard() {
        val url = "https://example.org/signin"
        val card = ReadPageCard.failed(url, detail = "It needs a sign-in.")
        val out = ToolStep("1", "read.out", """{"source":"$url"}""", "failed", readPage = card)
        assertEquals(card, ReadPageCard.failedCard(out))
        val other = ToolStep("2", "read_out", """{"source":"$url"}""", "failed")
        assertEquals("example.org", ReadPageCard.failedCard(other)?.host)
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
        runBlocking { fake.open("private-crashed-1") }
        runBlocking { fake.open("private-active-2") }

        PrivateJar.sweep(null, keep = setOf("private-active-2"))

        assertTrue("private-crashed-1" in fake.deleted)
        assertFalse("private-active-2" in fake.deleted)
        assertFalse("private-crashed-1" in fake.cookies)
        assertTrue("private-active-2" in fake.cookies)
    }

    @Test
    fun privateJarConfiguresFirstPartyCookiesAndAttachesBeforeSettings() {
        val jar = File("src/main/java/app/caboose/browser/PrivateJar.kt").readText()
        assertFalse("PrivateJar must not touch the global CookieManager", "CookieManager.getInstance()" in jar)

        val wipe = jar.substringAfter("private suspend fun wipe(").substringBefore("override suspend fun open(")
        val removeAt = wipe.indexOf("removeAllCookies(profile)")
        val flushAt = wipe.indexOf("profile.cookieManager.flush()")
        val deleteDataAt = wipe.indexOf("deleteBrowsingData(profile)")
        val deleteWebStorageAt = wipe.indexOf("profile.webStorage.deleteAllData()")
        val throwClearAt = wipe.lastIndexOf("""throw RhException("The private browser could not be cleared.")""")
        assertTrue("wipe must await removeAllCookies before flush", removeAt in 0 until flushAt)
        assertTrue("wipe must still clear browsing data after flush", flushAt in 0 until deleteDataAt)
        assertTrue("wipe must still clear webStorage after flush", flushAt in 0 until deleteWebStorageAt)
        assertTrue("wipe must throw only after attempting cookie and storage clears", deleteWebStorageAt in 0 until throwClearAt)
        assertTrue("wipe must rethrow CancellationException", "catch (e: CancellationException)" in wipe)

        val attach = jar.substringAfter("override fun attach(w: WebView) {").substringBefore("override suspend fun clear(")
        val setProfileAt = attach.indexOf("WebViewCompat.setProfile(w, name)")
        val acceptFirstPartyAt = attach.indexOf("profile.cookieManager.setAcceptCookie(true)")
        val blockThirdPartyAt = attach.indexOf("profile.cookieManager.setAcceptThirdPartyCookies(w, false)")
        assertTrue("setProfile must run before cookie flags", setProfileAt in 0 until acceptFirstPartyAt)
        assertTrue("first-party accept must run alongside third-party block", acceptFirstPartyAt in 0 until blockThirdPartyAt)

        val clear = jar.substringAfter("override suspend fun clear(w: WebView) {").substringBefore("override fun delete(")
        val wipeInClearAt = clear.indexOf("wipe(profile)")
        val finallyAt = clear.indexOf("finally {")
        assertTrue("clear must run cache/history/formData cleanup in finally", wipeInClearAt in 0 until finallyAt)
        assertTrue("clear must wrap clearCache in runCatching", "runCatching { w.clearCache(true) }" in clear.substring(finallyAt))
        assertTrue("clear must wrap clearHistory in runCatching", "runCatching { w.clearHistory() }" in clear.substring(finallyAt))
        assertTrue("clear must wrap clearFormData in runCatching", "runCatching { w.clearFormData() }" in clear.substring(finallyAt))

        val task = File("src/main/java/app/caboose/browser/BrowserTask.kt").readText()
        val webView = task.substringAfter("private suspend fun webView(").substringBefore("/** A page that is in no window")
        val openJarAt = webView.indexOf("openJar()")
        val cancelCheckAt = webView.indexOf("if (opened != null && (released || stopped() || (!allowOver && over)))")
        val createWebViewAt = webView.indexOf("WebView(ctx.applicationContext)")
        val attachAt = webView.indexOf("opened.attach(w)")
        val settingsAt = webView.indexOf("w.settings.apply")
        val downloadAt = webView.indexOf("w.setDownloadListener")
        assertTrue("openJar must run before close check", openJarAt in 0 until cancelCheckAt)
        assertTrue("close check must run before WebView allocation", cancelCheckAt in 0 until createWebViewAt)
        assertTrue("WebView allocation must run before attach", createWebViewAt in 0 until attachAt)
        assertTrue("attach must run before settings", attachAt in 0 until settingsAt)
        assertTrue("attach must run before download listener", attachAt in 0 until downloadAt)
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

        val steps = listOf(ToolStep("1", "browser.open", """{"url":"${at("/line-4/fares")}"}""", "done", QuietRead.READ + "...", readPage = card))
        // A page that was read joins the source line, never a card.
        assertEquals(listOf(card), ReadPageCard.sources(steps))
        assertTrue(ReadPageCard.fromSteps(steps, hasAnswer = true).isEmpty())
    }

    @Test
    fun onlyAFailedReadGetsACardAndNothingOnceBrowserIsUsed() {
        val url = "https://example.org/line-4/fares"
        // A page being read shows in the steps only.
        val reading = listOf(ToolStep("1", "browser.open", """{"url":"$url","private":true}""", "running"))
        assertTrue(ReadPageCard.fromSteps(reading, finished = false).isEmpty())
        assertTrue(ReadPageCard.sources(reading).isEmpty())

        val failedCard = ReadPageCard.failed(url, status = 403, privateTask = true)
        assertTrue(failedCard.failed)
        assertEquals("Could not read this page. It needs a sign-in.", failedCard.reason)
        val failedItems = ReadPageCard.fromSteps(listOf(ToolStep("1", "web.fetch", """{"url":"$url"}""", "failed", readPage = failedCard)))
        assertEquals("Could not read this page. It needs a sign-in.", failedItems.single().reason)

        val doneCard = ReadPageCard.done(Web.Page(url, "Fares", "Day pass 9.50.", emptyList(), false))
        val afterBrowser = ReadPageCard.fromSteps(
            listOf(
                ToolStep("1", "browser.open", """{"url":"$url"}""", "done", QuietRead.READ + "...", readPage = doneCard),
                ToolStep("2", "browser.read", "{}", "done", "Page"),
            ),
        )
        assertTrue(afterBrowser.isEmpty())
        assertTrue(ReadPageCard.sources(listOf(ToolStep("1", "browser.open", """{"url":"$url"}""", "done", QuietRead.READ + "...", readPage = doneCard), ToolStep("2", "browser.read", "{}", "done", "Page"))).isEmpty())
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

    @Test
    fun readCardsFollowSharedRecoveryVectors() {
        val root = Json.parseToJsonElement(javaClass.getResource("/read-cards.json")!!.readText()).jsonObject
        val cases = root.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 15)
        for (c in cases) {
            val id = c.getValue("id").jsonPrimitive.content
            val hasAnswer = c.getValue("hasAnswer").jsonPrimitive.boolean
            val finished = c.getValue("finished").jsonPrimitive.boolean
            val steps = c.getValue("steps").jsonArray.map { el ->
                val o = el.jsonObject
                val sources = o["sources"]?.jsonArray?.map { srcEl ->
                    val s = srcEl.jsonObject
                    SearchSource(
                        title = s.getValue("title").jsonPrimitive.content,
                        url = s.getValue("url").jsonPrimitive.content,
                        date = s["date"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        service = s["service"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }.orEmpty()
                val problem = o["searchProblem"]?.jsonPrimitive?.contentOrNull?.let {
                    SearchProblem(title = "Search turned away", words = "Refused", why = it)
                }
                val card = o["readPage"]?.jsonObject?.let { rp ->
                    ReadPageCard(
                        url = rp.getValue("url").jsonPrimitive.content,
                        host = rp.getValue("host").jsonPrimitive.content,
                        title = rp["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        words = rp["words"]?.jsonPrimitive?.intOrNull ?: 0,
                        excerpt = rp["excerpt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        failed = rp["failed"]?.jsonPrimitive?.booleanOrNull ?: false,
                        reason = rp["reason"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }
                ToolStep(
                    id = o.getValue("id").jsonPrimitive.content,
                    name = o.getValue("name").jsonPrimitive.content,
                    args = o["args"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    status = o.getValue("status").jsonPrimitive.content,
                    result = o["result"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    sources = sources,
                    searchProblem = problem,
                    readPage = card,
                )
            }
            val got = ReadPageCard.fromSteps(steps, hasAnswer = hasAnswer, finished = finished).map { it.url to it.failed }
            val want = c.getValue("expected").jsonArray.map { el ->
                val o = el.jsonObject
                o.getValue("url").jsonPrimitive.content to o.getValue("failed").jsonPrimitive.boolean
            }
            assertEquals("cards mismatch for $id", want, got)
            val wantReads = c.getValue("reads").jsonArray.map { it.jsonPrimitive.content }
            assertEquals("source line reads mismatch for $id", wantReads, ReadPageCard.sources(steps).map { it.url })

            val wantFailed = c["failedSteps"]?.jsonArray
            if (wantFailed != null) {
                val expectedById = wantFailed.associate { el ->
                    val o = el.jsonObject
                    o.getValue("id").jsonPrimitive.content to (
                        o.getValue("host").jsonPrimitive.content to o.getValue("reason").jsonPrimitive.content
                        )
                }
                for (step in steps) {
                    val card = ReadPageCard.failedCard(step)
                    val exp = expectedById[step.id]
                    if (exp == null) {
                        assertNull("expected no failedCard for $id step ${step.id}", card)
                    } else {
                        assertNotNull("expected failedCard for $id step ${step.id}", card)
                        assertEquals("host mismatch for $id step ${step.id}", exp.first, card!!.host)
                        assertEquals("reason mismatch for $id step ${step.id}", exp.second, card.reason)
                    }
                }
            }
        }
        // Snake_case names work the same as dotted tool labels.
        val snakeSteps = listOf(
            ToolStep("1", "web_search", """{"query":"Harbour Noodle"}""", "done", "1 result", sources = listOf(SearchSource("Harbour Noodle", "https://harbour-noodle.example/menu", "2026-11-10", "Kagi"))),
            ToolStep("2", "web_fetch", """{"url":"https://noodle-zone.example/menu"}""", "failed", "Error: HTTP 404"),
        )
        assertTrue(ReadPageCard.fromSteps(snakeSteps, hasAnswer = true, finished = true).isEmpty())
        assertEquals("noodle-zone.example", ReadPageCard.failedCard(snakeSteps[1])?.host)
    }

    @Test
    fun sourceLineWordsFollowSharedVectors() {
        val root = Json.parseToJsonElement(javaClass.getResource("/read-cards.json")!!.readText()).jsonObject
        val lines = root.getValue("lines").jsonArray.map { it.jsonObject }
        assertTrue(lines.size >= 10)
        for (c in lines) {
            val id = c.getValue("id").jsonPrimitive.content
            val services = c["services"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
            val results = c["results"]?.jsonPrimitive?.intOrNull ?: 0
            val sources = (0 until results).map { i -> SearchSource("Result $i", "https://found.example/$i", "2026-12-0${i % 9 + 1}", services[i % services.size]) }
            val note = c["note"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val reads = c.getValue("reads").jsonArray.map { it.jsonPrimitive.content }
            val readNote = c["readNote"]?.jsonPrimitive?.contentOrNull.orEmpty()
            assertEquals("text for $id", c.getValue("text").jsonPrimitive.content, SearchLine.text(sources, note, reads, readNote))
            assertEquals("spoken for $id", c.getValue("spoken").jsonPrimitive.content, SearchLine.spoken(sources, note, reads, readNote))
        }
    }

    @Test
    fun aFailedReadSaysWhyFollowingSharedVectors() {
        val root = Json.parseToJsonElement(javaClass.getResource("/read-cards.json")!!.readText()).jsonObject
        for (el in root.getValue("reasons").jsonArray) {
            val o = el.jsonObject
            val status = o.getValue("status").jsonPrimitive.int
            val detail = o.getValue("detail").jsonPrimitive.content
            assertEquals("reason for $status '$detail'", o.getValue("reason").jsonPrimitive.content, ReadPageCard.failureLine(status, detail))
        }
    }
}
