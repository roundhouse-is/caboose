package app.caboose.net

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import app.caboose.MockWebServer
import app.caboose.agent.ask as side
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** One scored answer, as the decision API would give it. */
fun scored(p: Double) = Scored.Of(buildJsonObject { put(Decide.ONE, buildJsonObject { put("type", "noul"); put("noul", p) }) })

class DecideTest {
    /** A time that no answer here needs, however busy the machine is. */
    private val LONG = 60_000L
    private val srv = MockWebServer()
    private val asked = AtomicInteger(); private val chats = AtomicInteger()
    private var api: () -> MockResponse = { answer(0.8) }
    private var word = "yes"
    private var last: RecordedRequest? = null
    private var t = 1_000_000L

    private fun answer(p: Double) = MockResponse().setBody("""{"model":"d","answers":{"answer":{"type":"noul","noul":$p}}}""")

    @Before fun start() {
        Decide.memory = Decide.InMemory()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when ("${request.method} ${request.path}") {
                "POST /v1/systemone" -> { asked.incrementAndGet(); last = request; api() }
                "POST /v1/chat/completions" -> { chats.incrementAndGet(); last = request
                    MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"$word\"}}]}\n\ndata: [DONE]\n\n") }
                else -> MockResponse().setResponseCode(404)
            }
        }
        srv.start()
    }
    @After fun stop() { srv.shutdown(); Decide.memory = Decide.InMemory() }

    private fun client(model: String? = "d", key: String = "k") = Decide(srv.url("/").toString(), key, model) { t }
    private fun ask(d: Decide = client(), limit: Long = LONG) = runBlocking { d.score("Is it?", buildJsonObject { put("message", "m") }, limit, "background") }

    @Test fun aScoreIsRead() {
        assertEquals(0.8, (ask() as Scored.Of).p()!!, 0.0001)
        val body = Json.parseToJsonElement(last!!.body.readUtf8()).jsonObject
        assertEquals("d", body["model"]!!.jsonPrimitive.content)
        assertEquals("noul", body["questions"]!!.jsonObject[Decide.ONE]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("Bearer k", last!!.getHeader("Authorization"))
    }
    @Test fun theOddsOfAChoiceAreRead() {
        fun odds(v: String) { api = { MockResponse().setBody("""{"answers":{"answer":{"type":"choice","choice":"a","probabilities":$v}}}""") } }
        odds("""{"a":0.7,"b":0.3}"""); assertEquals(mapOf("a" to 0.7, "b" to 0.3), (ask() as Scored.Of).odds())
        odds("""{"a":7}"""); assertEquals(Scored.Unread, ask())
    }
    @Test fun aServerWithoutAKeyGetsNoAuthorizationHeader() { ask(client(key = "")); assertNull(last!!.getHeader("Authorization")) }
    @Test fun noDecisionModelSendsNothing() { assertEquals(Scored.Missing, ask(client(model = null))); assertEquals(0, asked.get()) }

    @Test fun aMissingApiIsRememberedForADayAndThenTriedAgain() {
        for (code in listOf(404, 405, 501)) {
            Decide.memory = Decide.InMemory(); asked.set(0); api = { MockResponse().setResponseCode(code) }
            assertEquals(Scored.Missing, ask()); assertEquals(Scored.Missing, ask()); assertEquals("$code", 1, asked.get())
            t += 24 * 3_600_000L + 1; api = { answer(0.2) }
            assertTrue(ask() is Scored.Of); assertEquals(2, asked.get())
        }
    }
    /** Red while one such answer switched the decision model off for a day. */
    @Test fun anAnswerThatCannotBeReadCostsOnlyItsOwnQuestion() {
        for (b in listOf("<html>", "{}", """{"answers":{}}""", """{"answers":{"answer":{"noul":7}}}""", """{"answers":{"answer":{"noul":"NaN"}}}""")) {
            Decide.memory = Decide.InMemory(); api = { MockResponse().setBody(b) }
            assertEquals(b, Scored.Unread, ask())
            api = { answer(0.8) }; assertTrue(b, ask() is Scored.Of); assertFalse(b, client().failed())
        }
    }
    /** Red while nothing counted them: the page of the server then said nothing about a model that never answers well. */
    @Test fun severalInARowThatCannotBeReadAreSaidOnThePageOfTheServer() {
        api = { MockResponse().setBody("{}") }
        repeat(Decide.BROKEN - 1) { ask() }; assertFalse(client().failed())
        api = { MockResponse().setResponseCode(503) }; ask(); assertFalse("a busy server is no such answer", client().failed())
        api = { MockResponse().setBody("{}") }; ask(); assertTrue(client().failed()); assertFalse("of this model only", client(model = "other").failed())
        assertEquals("it is still asked", Scored.Unread, ask())
        api = { answer(0.8) }; assertTrue(ask() is Scored.Of); assertFalse(client().failed())
        api = { MockResponse().setBody("{}") }; ask(); assertFalse("the count began again", client().failed())
    }
    /** From the answer of the server to what a mail rule does. Red while an unreadable answer put the mail off for a day and then dropped it. */
    @Test fun aMailRuleAsksTheChatModelWhenTheAnswerCannotBeRead() {
        val judge = object : app.caboose.mail.Judge {
            override val hasDecision = true; override val hasSmall = true
            override suspend fun decide(condition: String, wrapped: String) = client().score(condition, buildJsonObject { put("message", wrapped) }, LONG, "background")
            override suspend fun small(condition: String, wrapped: String) = client().word("fast", condition, wrapped, LONG, "mail")
        }
        val rule = app.caboose.mail.WatchRule("r", "r", textCondition = "asks me for a document")
        val mail = app.caboose.mail.Header(1, "office@visa.example", subject = "Your papers", dateMs = 1L)
        fun outcome() = runBlocking { app.caboose.mail.Rules.evaluate(rule, mail, { "Please send us your passport." }, judge) }
        for (b in listOf("<html>", """{"answers":{}}""")) {
            api = { MockResponse().setBody(b) }
            word = "yes"; assertEquals(b, app.caboose.mail.RuleOutcome.Match, outcome()); word = "no"; assertEquals(b, app.caboose.mail.RuleOutcome.NoMatch, outcome())
        }
        chats.set(0); api = { MockResponse().setResponseCode(503) }; assertEquals("a busy server is asked again later", app.caboose.mail.RuleOutcome.Late, outcome()); assertEquals(0, chats.get())
    }
    @Test fun aBusyOrFailingServerSaysNothingAboutTheApi() {
        for (code in listOf(400, 401, 429, 500, 503)) {
            api = { MockResponse().setResponseCode(code) }; assertEquals("$code", Scored.Silent, ask())
        }
        api = { answer(0.8) }; assertTrue(ask() is Scored.Of)
    }
    @Test fun aLateAnswerIsNotRemembered() {
        api = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }; assertEquals(Scored.Silent, ask(limit = 300))
        api = { answer(0.8) }; assertTrue(ask() is Scored.Of)
    }
    @Test fun whatIsMissingIsKnownPerServerAndModel() {
        api = { MockResponse().setResponseCode(404) }; ask()
        api = { answer(0.8) }; assertTrue(ask(client(model = "other")) is Scored.Of)
    }

    private fun word(d: Decide = client()) = runBlocking { d.word("fast", "Is it?", "some text", LONG, "s") }
    @Test fun theSmallModelAnswersWithOneWord() {
        assertEquals(Word.Yes, word()); assertEquals(1, chats.get()); assertEquals(0, asked.get())
        val body = last!!.body.readUtf8(); assertTrue(body.contains("Is it?")); assertTrue(body.contains("some text"))
        word = "maybe"; assertEquals(Word.Unclear, word())
        word = ""; assertNull(word())
    }
    @Test fun onlyTheFixedFormatIsRead() {
        assertEquals(Word.No, Decide.readWord(" No.")); assertEquals(Word.Unsure, Decide.readWord("**unsure**")); assertEquals(Word.Yes, Decide.readWord("yes, it does"))
        for (x in listOf("not sure", "no idea", "yesterday", "I think yes")) assertEquals(x, Word.Unclear, Decide.readWord(x))
        assertNull(Decide.readWord(" "))
    }
    @Test fun anUnreachableServerIsSilent() {
        val d = Decide("http://gateway.invalid", "k", "d")
        assertEquals(Scored.Silent, ask(d)); assertNull(word(d)); assertEquals(Scored.Silent, ask(Decide("not an address", "k", "d")))
    }
    @Test fun oneServerIsAskedOneThingAtATime() = runBlocking {
        val now = AtomicInteger(); val most = AtomicInteger(); val all = java.util.concurrent.CountDownLatch(3)
        // Each answer waits until all three have asked, so a second request would come while the first is open.
        api = { most.accumulateAndGet(now.incrementAndGet(), ::maxOf); all.await(60, java.util.concurrent.TimeUnit.SECONDS); now.decrementAndGet(); answer(0.8) }
        val said = List(3) { async(Dispatchers.IO) { all.countDown(); client().score("Is it?", buildJsonObject { put("message", "m$it") }, LONG, "background") } }.awaitAll()
        assertEquals(1, most.get()); assertTrue(said.all { (it as Scored.Of).p() == 0.8 })
    }
    @Test fun waitingForTheOneBeforeCountsAsTime() = runBlocking {
        val sent = CompletableDeferred<Unit>(); val answered = java.util.concurrent.CountDownLatch(1)
        api = { sent.complete(Unit); answered.await(60, java.util.concurrent.TimeUnit.SECONDS); answer(0.8) }
        val first = async(Dispatchers.IO) { client().score("Is it?", buildJsonObject { }, LONG, "background") }
        sent.await()
        // The one before has no answer until then, so this one ended by its own time.
        try { assertEquals(Scored.Silent, client().score("Is it?", buildJsonObject { }, 200, "interactive")); assertTrue(first.isActive && answered.count == 1L) } finally { answered.countDown() }
        assertEquals("it was never sent", 1, asked.get()); assertTrue(first.await() is Scored.Of)
        assertTrue("the next one is asked again", client().score("Is it?", buildJsonObject { }, LONG, "interactive") is Scored.Of)
    }

    /** A server whose model thinks for [thought] tokens and then says [says]. The limit of the request counts for both, as it does with every server. */
    private fun thinks(thought: Int, says: String, block: suspend (Rh) -> Unit) = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val most = Json.parseToJsonElement(request.body.readUtf8()).jsonObject["max_tokens"]!!.jsonPrimitive.int
                val end = if (most > thought) """{"content":${JsonPrimitive(says)}},"finish_reason":"stop"""" else """{"content":""},"finish_reason":"length""""
                return MockResponse().setHeader("Content-Type", "text/event-stream")
                    .setBody("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"We need answer one word: no\"}}]}\n\ndata: {\"choices\":[{\"delta\":$end}]}\n\ndata: [DONE]\n\n")
            }
        }
        s.start(); thinker = server(s); runBlocking { block(Rh(thinker)) }
    }
    private lateinit var thinker: app.caboose.data.ModelServer
    private fun server(s: MockWebServer) = app.caboose.data.ModelServer(id = "s", url = s.url("/").toString(), key = "k")
    private suspend fun Rh.read(words: Int) = side("m", "Read the bill.", "A bill", "bill", "interactive", words, app.caboose.agent.Tally(9_000))

    @Test fun aModelThatThinksFirstHasRoomForItsWord() = thinks(600, "yes") { assertEquals(Word.Yes, Decide(thinker, null).word("m", "Is it a bill?", "Total 20 EUR", 5_000, "mail")) }
    @Test fun aWordThatNeverCameIsNoAnswerAndNotANo() = thinks(90_000, "yes") { assertNull(Decide(thinker, null).word("m", "Is it a bill?", "Total 20 EUR", 5_000, "mail")) }
    @Test fun aBillIsReadByAModelThatThinksForLong() = thinks(2_300, "payee: Lindenwerk") { assertEquals("payee: Lindenwerk", it.read(1_500)) }
    @Test fun anAnswerThatEndedInTheThoughtsIsAFaultAndNotEmpty() = thinks(90_000, "never") { rh ->
        assertTrue(runCatching { rh.read(1_500) }.exceptionOrNull() is Unspoken)
        word = ""; assertEquals("an answer that ended by itself may be empty", "", Rh(server(srv)).read(1_500))
    }
    @Test fun aSmallWindowGivesOnlyAnEighthToTheThoughts() {
        assertEquals(listOf(4_104, 1_032, 4_104), listOf(0, 8_192, 1_000_000).map { app.caboose.agent.roomy(8, it) })
        assertEquals("the page of a paper still fits beside a long answer", listOf(6_000, 8_048, 10_096), listOf(8_192, 16_384, 131_072).map { app.caboose.agent.roomy(6_000, it) })
    }
}
