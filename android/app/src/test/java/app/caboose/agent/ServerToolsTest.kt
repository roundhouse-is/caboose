package app.caboose.agent

import app.caboose.data.McpServer
import app.caboose.net.McpClient
import app.caboose.net.RhException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The servers behind the tool block: asked together, not for long, and the same for an open chat until the user acts. */
class ServerToolsTest {
    /** One fake server: its tools, how long it takes, and how often its list was read. */
    private class Srv(var tools: List<String>, var delayMs: Long = 0, var code: Int = 200) {
        val listed = AtomicInteger(0); val asked = CompletableDeferred<Unit>()
        /** What it waits for before it answers. */
        @Volatile var first: () -> Unit = {}
        val web = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val b = request.body.readUtf8(); if (request.method != "POST") return MockResponse().setResponseCode(404)
                    val id = Regex("\"id\":(\\d+)").find(b)?.groupValues?.get(1) ?: return MockResponse().setResponseCode(202)
                    if ("tools/list" !in b) return MockResponse().setBody("""{"id":$id,"result":{}}""")
                    listed.incrementAndGet(); asked.complete(Unit); first()
                    if (code != 200) return MockResponse().setResponseCode(code)
                    return MockResponse().setBody("""{"id":$id,"result":{"tools":[${tools.joinToString(",") { """{"name":"$it"}""" }}]}}""").setBodyDelay(delayMs, TimeUnit.MILLISECONDS)
                }
            }
            start()
        }
    }
    private val a = Srv(listOf("a1")); private val b = Srv(listOf("b1")); private val c = Srv(listOf("c1"))
    private val reports = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Throwable?>>())
    private var clock = 0L
    private fun row(id: Long, s: Srv) = McpServer(id = id, name = "s$id", url = s.web.url("/mcp").toString())
    private lateinit var rows: List<McpServer>
    private lateinit var t: ServerTools
    private val out = mutableSetOf<Long>()

    @Before fun up() {
        rows = listOf(row(1, a), row(2, b), row(3, c))
        t = ServerTools({ McpClient(it.url, "") }, { u, e -> reports += u to e }, waitMs = WAIT, restMs = 1_000, now = { clock })
    }
    @After fun down() = listOf(a, b, c).forEach { it.web.shutdown() }
    private suspend fun names(chat: String) = t.forChat(chat, rows) { it.id in out }.flatMap { it.second }.map { it.name }

    /** The clock of the wait is moved by hand, so the time that this machine needs does not count. */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test(timeout = 120_000) fun oneSlowServerDelaysNobodyForLongAndTheOthersAreAskedTogether() {
        val together = CountDownLatch(2); val over = CountDownLatch(1); val time = TestCoroutineScheduler()
        val met = java.util.concurrent.ConcurrentLinkedQueue<Boolean>()
        for (s in listOf(a, b)) s.first = { together.countDown(); met += together.await(30, TimeUnit.SECONDS) }
        c.first = { over.await(60, TimeUnit.SECONDS) }
        try {
            val got = CoroutineScope(StandardTestDispatcher(time)).async { names("chat") }
            while (reports.size < 2 || !c.asked.isCompleted) { time.runCurrent(); Thread.yield() }
            assertEquals("both were asked before either answered", listOf(true, true), met.toList())
            time.advanceTimeBy(WAIT); assertFalse("it waits as long as it may", got.isCompleted)
            // No longer: the clock stands still from here on, and that server still has not answered.
            while (!got.isCompleted) { time.runCurrent(); Thread.yield() }
            assertEquals(1L, over.count); assertEquals(listOf("a1", "b1"), got.getCompleted())
            assertEquals("The service did not answer in time.", reports.single { it.first == rows[2].url }.second?.message)
        } finally { over.countDown() }
    }

    @Test fun aFailureIsRememberedForAWhile() = runBlocking {
        b.code = 500
        names("one"); names("two"); assertEquals(1, b.listed.get())
        clock = 2_000; b.code = 200
        assertEquals(listOf("a1", "b1", "c1"), names("three"))
    }

    /** One look at a key that does not open costs that message the service, and it is said. It is not a fault of the service. */
    @Test fun aServiceWhoseKeyDoesNotOpenIsNamedAndIsBackWithTheNextMessage() = runBlocking {
        var opens = false; val why = "This phone cannot open the saved key right now."
        t = ServerTools({ if (it.id == 2L && !opens) throw app.caboose.data.KeyShut(why); McpClient(it.url, "") }, { u, e -> reports += u to e }, waitMs = WAIT, restMs = 1_000, now = { clock })
        assertEquals(listOf("a1", "c1"), names("chat"))
        t.sent("chat")
        assertEquals("\n\n[s2 cannot be used in this answer. $why If the question needs it, tell the user so.]", t.shutTail("chat"))
        assertEquals("", t.shutTail("other")); assertEquals("a run hears only of what it may use", "", t.shutTail("chat", setOf("web_search", "s1__a1")))
        assertTrue(t.shutTail("chat", setOf("s2__b1")).isNotEmpty()); assertEquals(0, b.listed.get())
        opens = true
        assertEquals(listOf("a1", "b1", "c1"), names("chat")); assertEquals("", t.shutTail("chat"))
        opens = false
        assertEquals("the chat keeps what it has", listOf("a1", "b1", "c1"), names("chat")); assertEquals("", t.shutTail("chat"))
    }

    @Test(timeout = 20_000) fun aStopEndsTheWaitAndIsNoFault() = runBlocking {
        a.delayMs = 3_000; rows = rows.take(1)
        val slow = ServerTools({ McpClient(it.url, "") }, { u, e -> reports += u to e })
        val j = launch(Dispatchers.Default) { slow.forChat("chat", rows) { false } }
        a.asked.await()
        val t0 = System.nanoTime(); j.cancelAndJoin()
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 1_500)
        assertTrue("$reports", reports.isEmpty())
        a.delayMs = 0; assertEquals(1, slow.forChat("chat", rows) { false }.single().second.size)
    }

    @Test fun anOpenChatKeepsItsToolsUntilTheUserActs() = runBlocking {
        b.code = 500
        assertEquals(listOf("a1", "c1"), names("open")); t.sent("open")
        // The server is back and another one has changed, but the prompt of this chat is already in the gateway's cache.
        clock = 5_000; b.code = 200; a.tools = listOf("a1", "a2")
        assertEquals(listOf("a1", "c1"), names("open"))
        assertEquals(listOf("a1", "b1", "c1"), names("new"))
        t.list(rows[0], refresh = true); t.list(rows[1], refresh = true)
        assertEquals(listOf("a1", "a2", "b1", "c1"), names("open"))
    }

    /** A first message that never left the phone has no prompt to keep stable. */
    @Test fun aChatThatWasNeverSentGetsAServerThatIsBack() = runBlocking {
        b.code = 500; names("open"); b.code = 200; t.offline()
        assertEquals(listOf("a1", "b1", "c1"), names("open"))
    }

    @Test fun signingOutTakesTheToolsFromAnOpenChatAndSigningInBringsThemBack() = runBlocking {
        names("open"); t.sent("open")
        out += 2
        assertEquals("an expired sign-in leaves the block alone", listOf("a1", "b1", "c1"), names("open"))
        t.forget(2); assertEquals(listOf("a1", "c1"), names("open"))
        out -= 2; assertEquals(listOf("a1", "b1", "c1"), names("open"))
    }

    @Test fun aNewAddressGetsANewConnection() = runBlocking {
        names("x"); val before = t.client(rows[0])
        assertSame(before, t.client(rows[0])); assertNotSame(before, t.client(rows[0].copy(url = rows[1].url)))
    }

    private companion object { /** Longer than any server here needs, however busy the machine is. */ const val WAIT = 60_000L }
}
