package app.caboose.agent

import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.Decide
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The words of a read count only when the decision model says they are the page's main content. Shared cases in `read-pages.json`. */
class ReadJudgeTest {
    private val old = PageReading.host
    private val servers = mutableListOf<MockWebServer>()

    @Before fun reset() {
        Decide.memory = Decide.InMemory()
        PageReading.forgetPictures()
    }

    @After fun restore() {
        PageReading.host = old
        PageReading.forgetPictures()
        servers.forEach { it.shutdown() }
        Decide.memory = Decide.InMemory()
    }

    private fun judged(name: String): JsonObject = Json.parseToJsonElement(javaClass.getResource("/read-pages.json")!!.readText()).jsonObject
        .getValue("judged").jsonArray.map { it.jsonObject }.first { it.getValue("name").jsonPrimitive.content == name }

    private class Decision(val server: MockWebServer, val asked: MutableList<String>, val replies: ArrayDeque<Double>)

    private fun decision(vararg answers: Double): Decision = decision(0, *answers)

    private fun decision(delayMs: Long, vararg answers: Double): Decision {
        val server = MockWebServer()
        val asked = mutableListOf<String>()
        val replies = ArrayDeque(answers.toList())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                asked += body.getValue("questions").jsonObject.getValue("answer").jsonObject.getValue("instructions").jsonPrimitive.content
                val reply = if (replies.isEmpty()) 0.0 else replies.removeFirst()
                if (delayMs > 0) Thread.sleep(delayMs)
                return MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"answers":{"answer":{"type":"noul","noul":$reply}}}""")
            }
        }
        server.start()
        servers += server
        return Decision(server, asked, replies)
    }

    private fun settings(decision: MockWebServer?): Settings {
        if (decision == null) return Settings()
        val srv = ModelServer("judge", decision.url("/").toString().trimEnd('/'), "Judge", "k")
        return Settings(servers = listOf(srv), jobs = mapOf(ModelJob.Decisions to JobPick("judge", "decision")))
    }

    private class Host(
        override val settings: Settings,
        private val phonePage: Web.Page? = null,
        private val browserPage: Web.Page? = null,
        private val freeArticle: String? = null,
        private val publicURL: Boolean = true,
        private val refuse: Int? = null,
    ) : PageReading.Host {
        var freeCalls = 0
        override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = ""
        override suspend fun image(url: String): ByteArray? = null
        override suspend fun phone(url: String): Web.Page {
            if (refuse != null) throw PageAnswered(refuse)
            return phonePage ?: Web.page(url)
        }
        override suspend fun browser(url: String): Web.Page? = browserPage
        override suspend fun freeRead(kind: SearchKind, url: String): String? {
            freeCalls++
            return freeArticle?.takeIf { kind == SearchKind.Parallel }
        }
        override fun isPublic(url: String): Boolean = publicURL
    }

    private fun case(name: String) = judged(name).let { c ->
        val form = c.getValue("form").jsonPrimitive.content
        val article = c.getValue("article").jsonPrimitive.content
        val url = c.getValue("url").jsonPrimitive.content
        val title = c.getValue("title").jsonPrimitive.content
        Triple(c, Web.Page(url, title, form, emptyList(), false), Web.Page(url, title, article, emptyList(), false))
    }

    @Test fun theFormBeforeTheArticleIsNotCountedAndTheBrowserArticleIsRead() = runBlocking {
        val d = decision(0.0, 1.0)
        val (_, form, article) = case("formUnmarked")
        val h = Host(settings(d.server), form, article)
        val p = PageReading.read(form.url, h)
        assertEquals(article.text, p.text)
        assertEquals(2, d.asked.size)
        assertTrue("main content" in d.asked.first())
    }

    @Test fun theToolShowsTheArticleAndLeavesTheFormOut() = runBlocking {
        val d = decision(0.0, 1.0)
        val (_, form, article) = case("formUnmarked")
        val h = Host(settings(d.server), form, article)
        PageReading.host = h
        val out = WebPages.read(kotlinx.serialization.json.buildJsonObject { put("url", kotlinx.serialization.json.JsonPrimitive(form.url)) }, 6_000)
        assertTrue(out, "The ferry to the island" in out)
        assertFalse(out, "Get the harbour letter" in out)
    }

    @Test fun readOutReadsTheJudgedArticleNotTheForm() = runBlocking {
        val d = decision(0.0, 1.0)
        val (_, form, article) = case("formUnmarked")
        val h = Host(settings(d.server), form, article)
        PageReading.host = h
        val w = ReadOut.page(form.url)
        assertTrue(w.text, "The ferry to the island" in w.text)
        assertFalse(w.text, "Get the harbour letter" in w.text)
    }

    @Test fun aFreeReaderIsTriedWhenThePhoneAndBrowserGiveOnlyTheForm() = runBlocking {
        val d = decision(0.0, 1.0)
        val (_, form, article) = case("formUnmarked")
        val h = Host(settings(d.server), form, browserPage = null, freeArticle = article.text)
        val p = PageReading.read(form.url, h)
        assertEquals(SearchKind.Parallel.label, p.readBy)
        assertEquals(article.text, p.text)
    }

    @Test fun aGoodPageThatIsNotAnArticleIsAcceptedAsThePagesMainContent() = runBlocking {
        val d = decision(1.0)
        val url = "https://example.org/hours"
        val page = Web.Page(url, "Harbour library", "Monday to Friday, 9 to 17. Saturday, 10 to 14. Closed on Sundays. Tickets cost four euros.", emptyList(), false)
        val h = Host(settings(d.server), page)
        val p = PageReading.read(url, h)
        assertEquals(page.text, p.text)
        val q = d.asked.single()
        assertTrue(q, "main content" in q && "this address" in q)
    }

    @Test fun aLateJudgeCountsAsYes() = runBlocking {
        val d = decision(1_800, 1.0)
        val (_, _, article) = case("formUnmarked")
        val h = Host(settings(d.server), article)
        val p = PageReading.read(article.url, h)
        assertEquals(article.text, p.text)
        assertTrue(d.asked.single(), "main content" in d.asked.single())
    }

    @Test fun aPasswordPageWithWordsIsJudgedNotRefused() = runBlocking {
        val url = "https://example.org/notice"
        val notice = "Notice to residents. The water will be turned off on Tuesday from nine to noon while the main is repaired. " +
            "Fill a container the night before. The library on Market Street has drinking water during the works. " +
            "The clinic is open as usual. Call the town office for help carrying water if you cannot manage alone. ".repeat(3)
        val page = Web.Page(url, "Water notice", notice, emptyList(), false, signIn = true)
        val yes = decision(1.0)
        val ok = PageReading.read(url, Host(settings(yes.server), page))
        assertEquals(notice, ok.text)
        assertEquals(1, yes.asked.size)
        val no = decision(0.0)
        val e = runCatching { PageReading.read(url, Host(settings(no.server), page)) }.exceptionOrNull()
        assertTrue(e is PageUnread)
        assertTrue(e!!.message.orEmpty(), "sign-in" in e.message.orEmpty())
        assertEquals(1, no.asked.size)
    }

    @Test fun aPasswordPageWithNoDecisionModelIsReadAsOnMain() = runBlocking {
        val url = "https://example.org/notice"
        val page = Web.Page(url, "Water notice", "The water will be turned off on Tuesday from nine to noon. Fill a container the night before.", emptyList(), false, signIn = true)
        val p = PageReading.read(url, Host(Settings(), page))
        assertEquals(page.text, p.text)
        val empty = Web.Page(url, "Sign in", "", emptyList(), false, signIn = true)
        val q = PageReading.read(url, Host(Settings(), empty))
        assertEquals(url, q.url)
    }

    @Test fun atMostTwoJudgeCallsAndOnePerReaderResult() = runBlocking {
        val d = decision(0.0, 0.0, 1.0)
        val (_, form, article) = case("formUnmarked")
        val h = Host(settings(d.server), form, browserPage = form, freeArticle = article.text)
        val e = runCatching { PageReading.read(form.url, h) }.exceptionOrNull()
        assertTrue(e is PageUnread)
        assertEquals(2, d.asked.size)
        assertEquals("no third reader is tried after two no answers", 0, h.freeCalls)
    }

    @Test fun theFrontPageOfAMissingAddressIsNotJudged() = runBlocking {
        val d = decision(0.0)
        val url = "https://example.org/missing-page"
        val root = "https://example.org/"
        val front = Web.Page(root, "Harbour", "# Harbour opens at nine", listOf(HtmlText.Link("Timetable", "https://example.org/timetable")), false)
        val h = Host(settings(d.server), front)
        PageReading.host = h
        val missing = PageAnswered(404, Web.Page(url, "Not found", "", emptyList(), false))
        val out = WebPages.missing(missing, url, "", 6_000)
        assertTrue(out, "https://example.org/timetable" in out)
        assertEquals("the front page is read without the decision model", 0, d.asked.size)
    }

    @Test fun aPageThatIsOnlyAFormSaysOneLineWithOpenInBrowser() = runBlocking {
        val d = decision(0.0)
        val (_, form, _) = case("formOnlyUnmarked")
        val h = Host(settings(d.server), form)
        PageReading.host = h
        val out = WebPages.read(kotlinx.serialization.json.buildJsonObject { put("url", kotlinx.serialization.json.JsonPrimitive(form.url)) }, 6_000)
        assertTrue(out, out.startsWith("Error:"))
        assertFalse("one line", '\n' in out)
        assertTrue(out, form.url in out && "Open in browser" in out && "could not read the page" in out.lowercase())
        assertTrue(out, "Search results are not this page" in out && "must not be presented as it" in out)
        assertFalse(out, "Welcome back" in out)
        assertTrue(d.asked.single().contains("main content"))
    }

    @Test fun aRejectedPageThatShowsAFormSaysOnlyAForm() = runBlocking {
        val web = MockWebServer()
        web.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(
            "<html><head><title>Sign in</title></head><body><main><h1>Welcome back</h1><form>Your e-mail <input name=\"email\"></form></main></body></html>"))
        web.start(); servers += web
        val url = web.url("/form").toString()
        val d = decision(0.0)
        val h = Host(settings(d.server))
        PageReading.host = h
        val out = WebPages.read(kotlinx.serialization.json.buildJsonObject { put("url", kotlinx.serialization.json.JsonPrimitive(url)) }, 6_000)
        assertTrue(out, "holds only a form" in out)
    }

    @Test fun aRejectedPageWithoutAFormSaysNothingReadable() = runBlocking {
        val d = decision(0.0)
        val url = "https://example.org/menu"
        val page = Web.Page(url, "Menu", "Home About Contact News Shop", emptyList(), false)
        val h = Host(settings(d.server), page)
        val e = runCatching { PageReading.read(url, h) }.exceptionOrNull()
        assertTrue(e is PageUnread)
        assertTrue(e!!.message.orEmpty(), "no readable text" in e.message.orEmpty())
    }

    @Test fun aRefusedPageSaysItWasRefusedNotEmptyForm() = runBlocking {
        val url = "https://example.org/closed"
        val h = Host(Settings(), refuse = 403)
        PageReading.host = h
        val out = WebPages.read(kotlinx.serialization.json.buildJsonObject { put("url", kotlinx.serialization.json.JsonPrimitive(url)) }, 6_000)
        assertTrue(out, out.startsWith("Error:"))
        assertTrue(out, "turned the phone away" in out && "Search results are not this page" in out)
        assertFalse(out, "holds only a form" in out)
    }

    @Test fun readOutDoesNotReadAFormAloud() = runBlocking {
        val d = decision(0.0)
        val (_, form, _) = case("formOnlyUnmarked")
        val h = Host(settings(d.server), form)
        PageReading.host = h
        val e = runCatching { ReadOut.page(form.url) }.exceptionOrNull()
        assertTrue(e is RhException)
        val m = e!!.message.orEmpty()
        assertTrue(m, form.url in m && "Open in browser" in m && "could not read the page" in m.lowercase())
        assertTrue(m, "Search results are not this page" in m)
        assertFalse(m, "Welcome back" in m)
    }

    @Test fun addressesKeepTheirBracketsAndMatchBothPhones() {
        val all = Json.parseToJsonElement(javaClass.getResource("/read-pages.json")!!.readText()).jsonObject
        for (c in all.getValue("addresses").jsonArray.map { it.jsonObject }) {
            val text = c.getValue("text").jsonPrimitive.content
            val want = c.getValue("url").jsonPrimitive.content
            assertEquals(text, want, PageReading.address(text))
        }
    }
}
