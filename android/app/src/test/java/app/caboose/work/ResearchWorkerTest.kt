package app.caboose.work

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Constraints
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.agent.Catalog
import app.caboose.agent.PlanAvenue
import app.caboose.agent.ResearchJob
import app.caboose.agent.ResearchKept
import app.caboose.agent.ResearchLineState
import app.caboose.agent.ResearchRun
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.Settings
import app.caboose.net.parseModels
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A research that Android stops, or whose server goes away, against invented searches and pages. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ResearchWorkerTest {
    @get:Rule val bound: Timeout = Timeout.seconds(120)
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db get() = AppDb.get(app)
    private val prefs get() = Prefs.get(app)
    private val web = MockWebServer()
    private lateinit var model: MockWebServer
    private lateinit var saved: Settings
    private val searched: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val opened: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val read: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** Called with the page that the model is asked to read, before it answers. */
    @Volatile private var before: (String) -> Unit = {}

    private fun sse(text: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(text)}}}]}\n\ndata: [DONE]\n\n")

    private val answers = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            if (request.path?.startsWith("/v1/chat") != true) return MockResponse().setResponseCode(404)
            val body = request.body.readUtf8()
            return when {
                "Read the page text" in body -> {
                    val p = Regex("Garden (\\w+) opens").find(body)!!.groupValues[1]; read += p; before(p)
                    sse("""{"source_kind":"press","claims":[{"claim":"Garden $p opens at 7.","quote":"Garden $p opens at 7 in the morning","kind":"fact"}]}""")
                }
                "Write a grounded research report" in body -> sse("""{"title":"Gardens","confidence":"clear","verdict":"They open at 7 [C1]."}""")
                "short web search queries" in body -> sse("""{"queries":[]}""")
                else -> sse("yes")
            }
        }
    }

    @Before fun up() {
        TestKeyStore.install()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val u = request.requestUrl!!
                if (u.encodedPath == "/search") {
                    val q = u.queryParameter("q")!!; searched += q; val n = q.substringAfterLast(' ')
                    return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"results":[{"url":"http://127.0.0.1:${web.url("/").port}/p/${n}a","title":"A","content":""},{"url":"http://localhost:${web.url("/").port}/p/${n}b","title":"B","content":""}]}""")
                }
                val p = u.encodedPath.substringAfterLast('/'); opened += p
                return MockResponse().setHeader("Content-Type", "text/html").setBody("<html><head><title>$p</title></head><body><article><p>Garden $p opens at 7 in the morning on every day of the week, and visitors bring their own water.</p></article></body></html>")
            }
        }
        web.start()
        saved = prefs.value
        serve()
    }

    /** The server of the models, at a new address each time. */
    private fun serve() {
        model = MockWebServer().apply { dispatcher = answers; start() }
        val url = model.url("/").toString().trimEnd('/')
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "m")), onboarded = true, restored = false,
            searchBy = "searxng", searchLogins = mapOf("searxng" to SearchLogin(url = web.url("/").toString().trimEnd('/'))), searchRests = emptyMap()) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[{"id":"m","context_length":64000,"supported_parameters":["max_tokens"]}]}"""), url = url, at = System.currentTimeMillis()), keep = false)
    }

    @After fun down() {
        prefs.update { saved }; Catalog.forget(ModelServer.FIRST)
        runCatching { model.shutdown() }; web.shutdown()
    }

    /** A chat with a research of three questions, each with one search. */
    private suspend fun plan(): Message {
        val now = System.currentTimeMillis(); val c = "research-${UUID.randomUUID()}"
        db.dao().upsert(Conversation(id = c, title = "Gardens", createdAt = now, updatedAt = now))
        val lines = (1..3).map { ResearchLineState("L$it", "When does garden $it open?", listOf(PlanAvenue("press", "garden $it", "papers"))) }
        val m = Message(conversationId = c, role = "system", kind = ResearchJob.KIND, createdAt = now, content = ResearchJob.encode(ResearchRun("When do gardens open?", status = ResearchRun.QUEUED, subs = lines.map { it.question }, lines = lines, depth = "deep")))
        return m.copy(id = db.dao().insert(m))
    }

    /** Known to WorkManager and not begun by it, so a stop is one by Android and not by the person. */
    private fun known(): UUID = OneTimeWorkRequestBuilder<ResearchWorker>().setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build().also { WorkManager.getInstance(app).enqueue(it).result.get() }.id
    private fun worker(m: Message, id: UUID, attempt: Int = 0) =
        TestListenableWorkerBuilder<ResearchWorker>(app).setId(id).setRunAttemptCount(attempt).setInputData(workDataOf(ResearchWorker.MSG to m.id, ResearchWorker.CONV to m.conversationId)).build()

    /** Android stops the worker when the model is asked to read [page], and [others] pages and the questions they end are written down. */
    private suspend fun stopped(m: Message, id: UUID, page: String, others: Int) = coroutineScope {
        val job = async(Dispatchers.IO, CoroutineStart.LAZY) { worker(m, id).doWork() }
        before = { if (it == page) { runBlocking { while (db.workSteps().one("research:${m.id}", "kept")?.let { w -> Json.decodeFromString<ResearchKept>(w.result) }?.let { k -> k.pages == others && k.lines.count { it.ended } == others / 2 } != true) delay(20) }; job.cancel() } }
        job.join(); before = {}
        assertTrue("it was stopped", job.isCancelled)
    }

    private suspend fun card(m: Message) = db.dao().messagesOnce(m.conversationId).single { it.id == m.id }.let { ResearchJob.decode(it.content)!! }
    private suspend fun reports(m: Message) = db.documents().of(m.conversationId)
    private fun notices() = app.getSystemService(NotificationManager::class.java).activeNotifications.map { it.notification.extras.let { e -> "${e.getCharSequence(Notification.EXTRA_TITLE)}: ${e.getCharSequence(Notification.EXTRA_TEXT)}" } }

    @Test fun aResearchThatAndroidStopsGoesOnAndReadsNoPageTwice() = runBlocking {
        val m = plan(); val id = known()
        stopped(m, id, "3b", others = 5)
        assertEquals("it waits for its next start", ResearchRun.QUEUED, card(m).status)
        assertEquals("no question looks as if it were at work", emptyList<String>(), card(m).lines.filter { it.status == ResearchLineState.WORKING }.map { it.id })
        assertTrue(notices().toString(), notices().any { "It goes on by itself" in it })
        val done = read.toSet() - "3b"; read.clear()
        assertEquals(ListenableWorker.Result.success(), worker(m, id, 1).doWork())
        assertEquals("only what was not done is read", emptySet<String>(), read.toSet() intersect done)
        assertEquals("each search is made once", listOf("garden 1", "garden 2", "garden 3"), searched.sorted())
        val r = card(m)
        assertEquals(ResearchRun.DONE to 6, r.status to r.checkedClaims)
        assertEquals("one report", 1, reports(m).size)
        assertEquals("nothing is left of its steps", emptyList<Any>(), db.workSteps().of("research:${m.id}"))
    }

    /** The timetable clears away runs that never come back. A research that waits is none of them. */
    @Test fun aRunOfTheTimetableLeavesItsStepsAlone() = runBlocking {
        val m = plan()
        stopped(m, known(), "3b", others = 5)
        RunSteps.sweep(app)
        assertEquals(listOf("", "kept"), db.workSteps().of("research:${m.id}").map { it.step }.sorted())
        db.workSteps().forget(m.conversationId)
        assertEquals("its chat was deleted", listOf(""), db.workSteps().of("research:${m.id}").map { it.step })
    }

    @Test fun aServerThatGoesAwayIsWaitedFor() = runBlocking {
        val m = plan(); val id = known()
        before = { if (it.startsWith("3")) model.shutdown() }
        assertEquals(ListenableWorker.Result.retry(), worker(m, id).doWork())
        before = {}
        assertEquals("nothing is told as a result", ResearchRun.QUEUED, card(m).status); assertEquals(0, reports(m).size)
        serve()
        assertEquals(ListenableWorker.Result.success(), worker(m, id, 1).doWork())
        assertEquals(ResearchRun.DONE to 6, card(m).let { it.status to it.checkedClaims })
    }

    /** A proxy or a tunnel takes the call in place of a server that is off: it answers 502, or hangs up. */
    @Test fun aServerThatIsOffBehindAProxyIsWaitedForToo() = runBlocking {
        for (off in listOf(MockResponse().setResponseCode(502), MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))) {
            val m = plan(); val id = known()
            before = { if (it.startsWith("3")) model.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = off } }
            assertEquals("$off", ListenableWorker.Result.retry(), worker(m, id).doWork())
            before = {}; assertEquals("$off", 0, reports(m).size)
            model.dispatcher = answers
            assertEquals("$off", ListenableWorker.Result.success(), worker(m, id, 1).doWork())
            assertEquals("$off", ResearchRun.DONE to 6, card(m).let { it.status to it.checkedClaims })
        }
    }

    @Test fun oneThatNeverGetsOnBecomesAReportThatSaysWhatIsMissing() = runBlocking {
        val m = plan(); val id = known()
        repeat(4) { stopped(m, id, "3a", others = 4) }
        read.clear()
        assertEquals(ListenableWorker.Result.success(), worker(m, id, 4).doWork())
        assertEquals("nobody is asked again", emptyList<String>(), read.toList())
        val r = card(m); assertEquals(ResearchRun.DONE, r.status); assertTrue("it does not look whole", r.gaps)
        assertEquals("Report ready, with gaps", ResearchJob.doneTitle(r))
        val gaveUp = "Caboose was stopped 3 times without getting on."
        val text = db.documents().newest(reports(m).single().id)!!.text
        assertTrue(text, "**When does garden 3 open?:** Only part of this was searched. $gaveUp" in text || "**When does garden 3 open?:** This was not searched. $gaveUp" in text)
    }

    /** Without the one that stands for the pile. */
    private fun own() = notices().filterNot { it.startsWith("Caboose: ") }
    private suspend fun steps(m: Message) = db.workSteps().of("research:${m.id}").map { it.step }

    /** The computer sleeps over a night or a weekend, and the job is tried many times meanwhile. */
    @Test fun aServerThatIsAwayForDaysIsWaitedForAndThenGivenUp() = runBlocking {
        val m = plan(); val id = known()
        before = { if (it == "3b") runBlocking { while ((db.workSteps().one("research:${m.id}", "kept")?.let { w -> Json.decodeFromString<ResearchKept>(w.result).pages } ?: 0) < 5) delay(20); model.shutdown() } }
        assertEquals(ListenableWorker.Result.retry(), worker(m, id).doWork()); before = {}
        assertEquals("Waiting for the server", card(m).stage)
        repeat(3) { assertEquals(ListenableWorker.Result.retry(), worker(m, id, 40 + it).doWork()) }
        assertTrue(own().toString(), own().single().startsWith("Research not finished yet: 2 of 3 questions are done."))
        val since = db.workSteps().one("research:${m.id}", "away")!!
        db.workSteps().put(since.copy(at = since.at - ResearchWorker.AWAY_MS))
        assertEquals(ListenableWorker.Result.success(), worker(m, id, 90).doWork())
        assertTrue(ResearchJob.AWAY in db.documents().newest(reports(m).single().id)!!.text)
        assertEquals(emptyList<String>(), steps(m))
    }

    /** It goes away again at each try, before a page is done. That is no start that broke off by itself. */
    @Test fun aServerThatComesAndGoesDoesNotUseUpTheStarts() = runBlocking {
        val m = plan(); val id = known()
        repeat(5) {
            before = { p -> if (p.startsWith("3")) model.shutdown() }
            assertEquals(ListenableWorker.Result.retry(), worker(m, id, it).doWork()); before = {}
            serve()
        }
        assertEquals(ListenableWorker.Result.success(), worker(m, id, 5).doWork())
        assertEquals(ResearchRun.DONE to 6, card(m).let { it.status to it.checkedClaims }); assertEquals(false, card(m).gaps)
    }

    /** The key is changed at the server first, and the person enters the new one later. What was refused in between is no fault of its page. */
    @Test fun aKeyThatIsRefusedInTheMiddleIsWaitedFor() = runBlocking {
        for (from in listOf("Read the page text", "Claim: ")) {
            val m = plan(); val id = known(); val refuses = AtomicBoolean()
            model.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = request.body.clone().readUtf8()
                    if (from in body && "Garden 3b" in body) refuses.set(true)
                    return if (refuses.get()) MockResponse().setResponseCode(401) else answers.dispatch(request)
                }
            }
            assertEquals(from, ListenableWorker.Result.retry(), worker(m, id).doWork())
            assertEquals(from, 0, reports(m).size)
            model.shutdown(); serve()
            assertEquals(from, ListenableWorker.Result.success(), worker(m, id, 1).doWork())
            assertEquals(from, ResearchRun.DONE to 6, card(m).let { it.status to it.checkedClaims })
        }
    }

    /** A short refusal is a key that is being changed. One that is still there at the next try needs the person, so the card and the notice say it. */
    @Test fun aKeyThatStaysRefusedIsTold() = runBlocking {
        val m = plan(); val id = known(); val words = "The server refused this key. Check it in Settings."
        val refuses = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(401) }
        before = { if (it == "3b") { before = {}; model.dispatcher = refuses } }
        assertEquals(ListenableWorker.Result.retry(), worker(m, id).doWork())
        assertEquals("not at the first time", "Waiting for the server", card(m).stage)
        assertEquals("Research not finished yet", own().single().substringBefore(":")); assertTrue("It goes on by itself" in own().single())
        val done = opened.size
        repeat(2) {
            assertEquals(ListenableWorker.Result.retry(), worker(m, id, 1 + it).doWork())
            assertEquals(words, card(m).stage); assertEquals(ResearchRun.QUEUED, card(m).status)
            assertEquals("Research not finished yet: $words", own().single())
        }
        assertEquals("no page is opened for a key that is refused", done, opened.size)
        model.shutdown(); serve()
        assertEquals(ListenableWorker.Result.success(), worker(m, id, 3).doWork())
        assertEquals(ResearchRun.DONE to 6, card(m).let { it.status to it.checkedClaims })
    }

    private suspend fun works(m: Message) = WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(ResearchJob.workName(m.id))
    /** Lets WorkManager run the start that waits, to its end. */
    private suspend fun runs(m: Message, not: UUID? = null): UUID {
        val w = works(m).first { l -> l.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount == 0 && it.id != not } }.single()
        WorkManagerTestInitHelper.getTestDriver(app)!!.setAllConstraintsMet(w.id)
        works(m).first { l -> l.single().let { it.state.isFinished || it.runAttemptCount > 0 && it.state == WorkInfo.State.ENQUEUED } }
        return w.id
    }

    /**
     * Two wait for one key. Each opening of the app asks once for each, whatever the server does meanwhile, and reads no page. The right key
     * lets both go on, and nobody touches them.
     */
    @Test fun aRefusedKeyIsAskedAboutOnceForEachOpening() = runBlocking {
        val both = listOf(plan(), plan()); val asked = java.util.concurrent.atomic.AtomicInteger(); val off = AtomicBoolean()
        val refuses = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (off.get()) return MockResponse().setResponseCode(502)
                if (request.getHeader("Authorization") == "Bearer good") return answers.dispatch(request)
                if (request.path?.startsWith("/v1/chat") == true) asked.incrementAndGet()
                return MockResponse().setResponseCode(401)
            }
        }
        val last = both.map { m ->
            model.dispatcher = answers
            before = { if (it == "3b") { before = {}; model.dispatcher = refuses } }
            ResearchWorker.enqueue(app, m.conversationId, m.id, ""); runs(m)
        }.toMutableList()
        assertEquals(listOf(1, 1), both.map { card(it).refusals })
        val pages = opened.size; asked.set(0)
        val follows = launch(Dispatchers.IO) { ResearchWorker.follow(app, prefs.flow) }
        repeat(10) { n ->
            // Every third time the server is off. The clock of the phone was set back by a day.
            off.set(n % 3 == 2); both.forEach { m -> db.workSteps().one("research:${m.id}", "away")?.let { w -> db.workSteps().put(w.copy(at = System.currentTimeMillis() + 86_400_000L)) } }
            ResearchWorker.wake(app)
            if (!off.get()) both.forEachIndexed { i, m -> last[i] = runs(m, last[i]) }
        }
        assertEquals("one word for each and opening", 14, asked.get()); assertEquals("no page", pages, opened.size)
        assertTrue(both.all { card(it).keyRefused })
        for (key in listOf("wrong too", "good")) {
            prefs.update { s -> s.copy(servers = s.servers.map { it.copy(key = key) }) }
            both.forEachIndexed { i, m -> last[i] = runs(m, last[i]) }
            assertEquals("$key: one word for each wrong key", 16, asked.get())
        }
        assertEquals(List(2) { ResearchRun.DONE to 6 }, both.map { m -> card(m).let { it.status to it.checkedClaims } })
        follows.cancel()
    }

    /** The app comes to the front while a new login is being looked at. Red while the later of the two threw away the start that the first had made. */
    @Test fun aStartThatWasMadeMeanwhileIsNotReplaced() = runBlocking {
        val m = plan(); val hold = AtomicBoolean(); val held = CountDownLatch(1); val go = CountDownLatch(1)
        val refuses = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path?.startsWith("/v1/chat") != true && hold.compareAndSet(true, false)) { held.countDown(); go.await(10, TimeUnit.SECONDS) }
                return MockResponse().setResponseCode(401)
            }
        }
        before = { if (it == "3b") { before = {}; model.dispatcher = refuses } }
        ResearchWorker.enqueue(app, m.conversationId, m.id, ""); val first = runs(m)
        hold.set(true)
        val late = async(Dispatchers.IO) { ResearchWorker.wake(app) }
        assertTrue("the later one looks at the server", held.await(10, TimeUnit.SECONDS))
        ResearchWorker.wake(app); val second = runs(m, first)
        go.countDown(); late.await()
        assertEquals(listOf(second), works(m).first().map { it.id })
    }

    /** The right key is entered while the old one is being asked about. */
    @Test fun aKeyThatIsEnteredDuringTheQuestionGoesOnAtOnce() = runBlocking {
        val m = plan(); val id = known(); val asks = AtomicBoolean()
        val refuses = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.getHeader("Authorization") == "Bearer good") return answers.dispatch(request)
                if (asks.get() && request.path?.startsWith("/v1/chat") == true) prefs.update { s -> s.copy(servers = s.servers.map { it.copy(key = "good") }) }
                return MockResponse().setResponseCode(401)
            }
        }
        before = { if (it == "3b") { before = {}; model.dispatcher = refuses } }
        assertEquals(ListenableWorker.Result.retry(), worker(m, id).doWork()); asks.set(true)
        assertEquals(ListenableWorker.Result.success(), worker(m, id, 1).doWork())
        assertEquals(ResearchRun.DONE to 6, card(m).let { it.status to it.checkedClaims })
    }

    /** A server that is off in between says nothing of the key. */
    @Test fun aServerThatIsAwayAfterARefusalIsWaitedForAsBefore() = runBlocking {
        val m = plan(); val id = known()
        val refuses = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(401) }
        before = { if (it == "3b") { before = {}; model.dispatcher = refuses } }
        assertEquals(ListenableWorker.Result.retry(), worker(m, id).doWork())
        assertEquals(ListenableWorker.Result.retry(), worker(m, id, 1).doWork())
        model.shutdown()
        assertEquals(ListenableWorker.Result.retry(), worker(m, id, 2).doWork())
        assertEquals("Waiting for the server", card(m).stage); assertTrue("It goes on by itself" in own().single())
    }

    /** A key that never worked has nothing to go on from. The person hears of it at once. */
    @Test fun aKeyThatNeverWorkedIsNotWaitedFor() = runBlocking {
        val m = plan()
        model.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(401) }
        assertEquals(ListenableWorker.Result.failure(), worker(m, known()).doWork())
        assertEquals(ResearchRun.FAILED, card(m).status)
    }

    /** The person changes the server while a research is at work: the old one takes the key no more, the new one answers. */
    @Test fun aServerThatIsChangedInTheMiddleIsNoFaultOfThePages() = runBlocking {
        val m = plan(); val id = known(); var replaced: MockWebServer? = null
        before = { if (it == "3b") { before = {}; val old = model; old.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(401) }; replaced = old; serve() } }
        assertEquals(ListenableWorker.Result.retry(), worker(m, id).doWork())
        assertEquals(ListenableWorker.Result.success(), worker(m, id, 1).doWork())
        assertEquals(ResearchRun.DONE to 6, card(m).let { it.status to it.checkedClaims })
        replaced!!.shutdown()
    }

    /** Chats run on another server, which answers all the time. */
    @Test fun itWaitsForTheServerOfTheResearch() = runBlocking {
        val chats = MockWebServer().apply { dispatcher = answers; start() }
        val own = prefs.value.servers.single()
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, chats.url("/").toString().trimEnd('/'), key = "stand-in"), own.copy(id = "own")),
            jobs = mapOf(ModelJob.Chat to JobPick("", "m"), ModelJob.Research to JobPick("own", "m"))) }
        Catalog.put("own", SavedList(parseModels("""{"data":[{"id":"m","context_length":64000,"supported_parameters":["max_tokens"]}]}"""), url = own.url, at = System.currentTimeMillis()), keep = false)
        val m = plan()
        before = { if (it.startsWith("3")) model.shutdown() }
        try { assertEquals(ListenableWorker.Result.retry(), worker(m, known()).doWork()); assertEquals(0, reports(m).size) }
        finally { chats.shutdown(); Catalog.forget("own") }
    }

    /** Android ended the app between the report and its notice. */
    @Test fun aReportThatWasNotToldIsToldByTheNextStart() = runBlocking {
        val m = plan()
        db.dao().update(m.copy(content = ResearchJob.encode(card(m).copy(status = ResearchRun.DONE, found = 2, checkedClaims = 2))))
        db.workSteps().begin("research:${m.id}", "", "begun", m.conversationId, System.currentTimeMillis())
        assertEquals(ListenableWorker.Result.success(), worker(m, known(), 1).doWork())
        assertTrue(notices().toString(), own().single().startsWith("Report ready"))
        assertEquals("told once, and nothing is made again", emptyList<String>() to 0, steps(m) to reports(m).size)
    }

    @Test fun oneThatThePersonStopsWhileItWaitsLeavesNothing() = runBlocking {
        val m = plan()
        stopped(m, known(), "3b", others = 5)
        ResearchWorker.cancel(app, m.id)
        assertEquals(emptyList<String>(), steps(m)); assertEquals(emptyList<String>(), notices())
    }
}
