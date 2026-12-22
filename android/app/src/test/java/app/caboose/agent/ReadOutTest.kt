package app.caboose.agent

import app.caboose.MockWebServer
import app.caboose.data.Message
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ReadOutTest {
    private val web = MockWebServer()
    @Before fun up() = web.start()
    @After fun down() = web.shutdown()

    private val article = """
        <html><head><title>The Old Bridge</title><script>var menu = "Shop now";</script><style>.x{}</style></head>
        <body><header><a href="/">Home</a> <a href="/shop">Shop now</a></header>
        <nav><ul><li><a href="/news">News</a></li><li><a href="/sport">Sport</a></li></ul></nav>
        <main><article><h1>The Old Bridge</h1>
        <p>The bridge was built in 1890 of stone from the hills above the town, and it has carried carts, cars and buses since.</p>
        <p>Its three arches stand on piers that the river has never moved, not even in the flood of 1951 that took the mill.</p>
        </article></main>
        <aside>Subscribe to our newsletter</aside><footer>Cookie settings. Imprint.</footer></body></html>
    """.trimIndent()

    @Test fun aPageIsReadWithoutItsMenus() = runBlocking {
        web.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody(article))
        val w = ReadOut.page(web.url("/bridge").toString())
        assertEquals("The Old Bridge", w.title)
        assertTrue("three arches" in w.text); assertTrue("1890" in w.text)
        listOf("Shop now", "News", "Sport", "newsletter", "Cookie", "Imprint", "var menu").forEach { assertFalse(it, it in w.text) }
        assertEquals(ReadOut.Source.Page(web.url("/bridge").toString()), w.source)
    }

    @Test fun aPageThatIsShutSaysWhy() = runBlocking {
        web.enqueue(MockResponse().setResponseCode(403))
        val e = runCatching { ReadOut.page(web.url("/shut").toString()) }.exceptionOrNull()
        assertTrue(e is RhException)
        assertTrue(e!!.message.orEmpty(), "sign-in" in e.message.orEmpty())
    }

    @Test fun aPageThatIsOnlyAFormSaysThePlainReasonAndNotModelInstructions() = runBlocking {
        val old = PageReading.host
        val url = "https://example.org/signin"
        val page = Web.Page(url, "Sign in", "Welcome back\nSign in to read the harbour letter.", emptyList(), false, form = true)
        PageReading.host = object : PageReading.Host {
            override val settings = app.caboose.data.Settings()
            override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = ""
            override suspend fun image(url: String): ByteArray? = null
            override suspend fun phone(url: String): Web.Page = page
            override suspend fun article(url: String, title: String, text: String): Boolean = false
        }
        try {
            val e = runCatching { ReadOut.page(url) }.exceptionOrNull()
            assertTrue(e is RhException)
            val m = e!!.message.orEmpty()
            assertTrue(m, "holds only a form" in m)
            assertFalse("no instructions for the model", "Search results are not this page" in m)
            assertFalse("no card hint", "card offers" in m)
        } finally { PageReading.host = old }
    }

    @Test fun aPageWithoutWordsIsNotRead() = runBlocking {
        web.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html><body><img src='a.png'></body></html>"))
        assertTrue(runCatching { ReadOut.page(web.url("/empty").toString()) }.exceptionOrNull() is RhException)
    }

    @Test fun theSourceIsAnAddressAFileOrTheAnswer() {
        assertEquals(ReadOut.Source.Page("https://example.org/a"), ReadOut.source("https://example.org/a"))
        assertEquals(ReadOut.Source.Page("https://www.example.org/a"), ReadOut.source("www.example.org/a"))
        assertEquals(ReadOut.Source.Page("http://10.0.2.2:8080/p.html"), ReadOut.source(" <http://10.0.2.2:8080/p.html> "))
        assertEquals(ReadOut.Source.Answer(), ReadOut.source("answer")); assertEquals(ReadOut.Source.Answer(), ReadOut.source("Last answer"))
        assertEquals(ReadOut.Source.Answer(12), ReadOut.source("answer:12"))
        assertEquals(ReadOut.Source.Doc("Lease.pdf"), ReadOut.source("Lease.pdf"))
        assertNull(ReadOut.source("  "))
    }

    @Test fun theCardKeepsItsSourceToReadAgain() {
        listOf(ReadOut.Source.Page("https://example.org/a"), ReadOut.Source.Doc("Lease.pdf"), ReadOut.Source.Answer(7)).forEach { src ->
            val m = MadeRows.row(AgentEvent.Clip("/r.wav", "Title", ReadOut.note(src)), "c", 1)!!
            assertEquals("audio", m.kind); assertFalse(replayable(m)); assertEquals(src, ReadOut.of(m))
        }
        assertNull("a clip is no reading", ReadOut.of(MadeRows.row(AgentEvent.Clip("/c.wav", "Hello"), "c", 1)!!))
    }

    private fun msg(id: Long, role: String, text: String, kind: String = "text") = Message(id = id, conversationId = "c", role = role, content = text, createdAt = id, kind = kind)

    @Test fun theAnswerIsTheNewestWithWords() {
        val h = listOf(msg(1, "user", "Hi"), msg(2, "assistant", "First answer"), msg(3, "assistant", "a fox", "image"), msg(4, "assistant", "Second answer"), msg(5, "assistant", "Clip", "audio"), msg(6, "user", "Read it to me"))
        assertEquals(4L, ReadOut.answer(h)?.id); assertEquals(2L, ReadOut.answer(h, 2)?.id); assertNull(ReadOut.answer(h.take(1)))
        assertEquals(ReadOut.Source.Answer(4), ReadOut.words(ReadOut.answer(h)!!).source)
    }

    @Test fun anAnswerIsCalledByItsFirstLine() {
        assertEquals("Trains to Bern", ReadOut.title("## Trains to **Bern**\n\nThe 8:02 ..."))
        assertTrue(ReadOut.title("word ".repeat(40)).let { it.length <= 63 && it.endsWith("...") })
        assertEquals("Answer", ReadOut.title("  "))
    }

    @Test fun theModelIsToldThatItPlays() {
        val s = ReadOut.said("The Old Bridge", 9_000)
        assertTrue(s.startsWith("Playing to the user now: \"The Old Bridge\", about 10 minutes."))
        assertTrue("write out" in s); assertTrue(ReadOut.said("A", 10).contains("about 1 minute."))
    }

    @Test fun itIsOfferedWheneverSomebodyCanSpeak() {
        assertTrue("the phone's voice is enough", Caps(tts = true, clips = false).offers(ReadOut.NAME))
        assertFalse(Caps(tts = false, clips = false).offers(ReadOut.NAME))
    }

    @Test fun itStandsLastSoThatTheToolsBeforeItKeepTheirPlace() {
        val n = Builtins.all.map { it.name }
        // A new tool goes after these, so they keep their order and the prefix before them its bytes.
        assertTrue(n.windowed(6).contains(listOf(ReadOut.NAME, SelfHelp.STATUS_NAME, SelfHelp.CHANGE_NAME, "messages_read", "messages_draft", app.caboose.contacts.ContactsRead.NAME))); assertTrue(KeepRules.sorted(ReadOut.NAME)); assertTrue(ReadOut.NAME in PartTools.closed)
        assertTrue(ReadOut.LABEL in Builtins.shown)
    }

    @Test fun theClipToolLeadsToIt() = assertTrue(Builtins.all.first { it.name == ClipTool.NAME }.description.contains(ReadOut.NAME))
}
