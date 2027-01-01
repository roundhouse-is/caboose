package app.caboose.ui

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.agent.BrowserOutcome
import app.caboose.agent.PageReading
import app.caboose.agent.PlanAvenue
import app.caboose.agent.PlanLine
import app.caboose.agent.Research
import app.caboose.agent.ResearchGiven
import app.caboose.agent.ResearchJob
import app.caboose.agent.ResearchRun
import app.caboose.agent.SupportVerdict
import app.caboose.agent.Web
import app.caboose.data.AppDb
import app.caboose.data.Memory
import app.caboose.data.Prefs
import app.caboose.data.one
import app.caboose.net.RhException
import app.caboose.turns.Away
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ResearchChatAddressTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = ViewModelStore()
    private var oldHost: PageReading.Host? = null

    private fun vm(): ChatVm = ViewModelProvider(store, object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
    }).get(ChatVm::class.java)

    private fun sse(text: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(text)}}}]}\n\ndata: [DONE]\n\n")

    @Before fun clean() = runBlocking {
        TestKeyStore.install()
        Away.attach(app)
        AppDb.get(app).dao().clearMessages()
        AppDb.get(app).dao().clearConversations()
        AppDb.get(app).dao().clearMemories()
        ResearchGiven.clear()
        oldHost = PageReading.host
    }

    @After fun tidy() {
        PageReading.host = oldHost
        ResearchGiven.clear()
        store.end()
        runBlocking {
            AppDb.get(app).dao().clearMessages()
            AppDb.get(app).dao().clearConversations()
            AppDb.get(app).dao().clearMemories()
        }
    }

    private val url = "https://kanzlei-beispiel.example/"
    private val title = "Kanzlei Beispiel: Mara Beispiel"
    private val text = "Rechtsanwaeltin Mara Beispiel berat in Musterstadt zu Arbeitsrecht und Mietrecht."
    private val claim = "{\"source_kind\":\"official\",\"page_date\":\"\",\"claims\":[{\"claim\":\"Mara Beispiel is a lawyer in Musterstadt.\",\"quote\":\"Mara Beispiel berat in Musterstadt\",\"kind\":\"marketing\"}]}"

    private fun host(fetched: CopyOnWriteArrayList<String>, failFirst: Boolean = false, throwOn: (String) -> Boolean = { false }): PageReading.Host {
        var first = failFirst
        return object : PageReading.Host {
            override val settings = Prefs.get(app).value
            override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = ""
            override suspend fun image(url: String): ByteArray? = null
            override suspend fun phone(url: String): Web.Page {
                fetched += url
                if (first) { first = false; throw RhException("no") }
                if (throwOn(url)) throw RhException("no")
                return Web.Page(url, title, text, emptyList(), false)
            }
            override suspend fun browser(url: String): BrowserOutcome = BrowserOutcome.Nothing
            override suspend fun article(url: String, title: String, text: String): Boolean = true
        }
    }

    private fun model(s: MockWebServer, plans: CopyOnWriteArrayList<String> = CopyOnWriteArrayList(), seekClarify: Boolean = false): MockResponse? {
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method != "POST") return MockResponse().setResponseCode(404)
                val raw = request.body.readUtf8()
                return when {
                    "Plan a web research job" in raw -> {
                        plans += raw
                        sse("{\"perspectives\":[\"client\"],\"lines\":[{\"question\":\"Mara Beispiel lawyer\",\"avenues\":[{\"kind\":\"official\",\"query\":\"Mara Beispiel Musterstadt Anwaeltin\"}]}],\"expected\":\"A report.\"}")
                    }
                    "Decide whether this research question" in raw && seekClarify -> sse("{\"questions\":[\"Which office?\"]}")
                    "Write a grounded research report" in raw -> sse("{\"title\":\"Mara Beispiel\",\"confidence\":\"open\",\"verdict\":\"\",\"sections\":[]}")
                    "Write 1 to 3 short web search queries" in raw -> sse("{\"queries\":[],\"contradictions\":[]}")
                    "Read the page text" in raw -> sse(claim)
                    else -> sse("{\"questions\":[]}")
                }
            }
        }
        return null
    }

    private fun waitCard(status: String, previousId: Long = 0): app.caboose.data.Message = runBlocking {
        withTimeout(10_000) {
            var found: app.caboose.data.Message? = null
            while (found == null) {
                val m = AppDb.get(app).dao().ofKind(ResearchJob.KIND).firstOrNull { it.id != previousId && ResearchJob.decode(it.content)?.status == status }
                if (m != null) found = m else delay(20)
            }
            found
        }
    }

    private fun waitStatus(id: Long, status: String): app.caboose.data.Message = runBlocking {
        withTimeout(10_000) {
            var found: app.caboose.data.Message? = null
            while (found == null) {
                val m = AppDb.get(app).dao().ofKind(ResearchJob.KIND).firstOrNull { it.id == id && ResearchJob.decode(it.content)?.status == status }
                if (m != null) found = m else delay(20)
            }
            found
        }
    }

    private fun report(run: ResearchRun) = runBlocking {
        val lines = run.lines.map { PlanLine(it.question, it.avenues) }
        Research.execute(
            s = Prefs.get(app).value,
            question = ResearchJob.asked(run),
            chatModel = "m",
            depth = run.parsedDepth,
            plannedLines = lines,
            search = { emptyList() },
            fetch = { PageReading.read(it) },
            decide = { _, _ -> SupportVerdict.Yes },
            givenAddresses = ResearchJob.givenAddresses(run),
        )
    }

    @Test fun anAddressAfterCharacter500IsReadThroughTheChatPath() = MockWebServer().use { s ->
        val fetched = CopyOnWriteArrayList<String>()
        val plans = CopyOnWriteArrayList<String>()
        model(s, plans)
        val base = one(url = s.url("/").toString(), key = "k", chatModel = "m")
        Prefs.get(app).update { it.copy(servers = base.servers, jobs = base.jobs) }
        PageReading.host = host(fetched)
        val question = "Please check the register and the directory for this lawyer carefully. ".repeat(9) + url
        assertTrue(question.indexOf(url) > 500)
        val chat = vm()
        chat.planResearch(question)
        val message = waitCard(ResearchRun.PLAN)
        val run = ResearchJob.decode(message.content)!!
        assertEquals(500, run.question.length)
        assertEquals("page read before the cut lost its address", 1, fetched.size)
        assertTrue("plan got the page title: ${plans.firstOrNull()}", plans.isNotEmpty() && plans.all { title in it })
        assertTrue("plan got the page words: ${plans.firstOrNull()}", plans.all { "Mara Beispiel berat in Musterstadt" in it })
        assertTrue("page wrapped untrusted: ${plans.firstOrNull()}", plans.all { "<web_text trust=\\\"untrusted\\\">" in it })
        val r = report(run)
        assertEquals("only the whole page is fetched to the report", listOf(url), fetched.toList())
        assertEquals("checked claims", 1, r.checkedClaims)
        assertEquals("used sources", 1, r.sources.size)
        assertEquals(url, r.sources.firstOrNull()?.url)
    }

    @Test fun anAddressStartingAtCharacter480IsReadWholeThroughTheChatPath() = MockWebServer().use { s ->
        val fetched = CopyOnWriteArrayList<String>()
        model(s)
        val base = one(url = s.url("/").toString(), key = "k", chatModel = "m")
        Prefs.get(app).update { it.copy(servers = base.servers, jobs = base.jobs) }
        PageReading.host = host(fetched)
        val question = "a".repeat(480) + url
        assertEquals(480, question.indexOf(url))
        val chat = vm()
        chat.planResearch(question)
        val message = waitCard(ResearchRun.PLAN)
        val run = ResearchJob.decode(message.content)!!
        assertTrue("given keeps the full address: ${run.given}", url in run.given)
        val r = report(run)
        assertEquals("only the whole page is fetched, no cut address", listOf(url), fetched.toList())
        assertEquals(1, r.checkedClaims)
        assertEquals(1, r.sources.size)
        assertTrue("no cut host in report: ${r.text}", !Regex("kanzlei-beispi(?!el)").containsMatchIn(r.text))
    }

    @Test fun anAddressCrossingCharacter500OfAnswersIsReadWholeThroughTheChatPath() = MockWebServer().use { s ->
        val fetched = CopyOnWriteArrayList<String>()
        model(s, seekClarify = true)
        val base = one(url = s.url("/").toString(), key = "k", chatModel = "m")
        Prefs.get(app).update { it.copy(servers = base.servers, jobs = base.jobs) }
        PageReading.host = host(fetched)
        val chat = vm()
        chat.planResearch("Research this lawyer for me.")
        val clarify = waitCard(ResearchRun.CLARIFY)
        val answers = "z ".repeat(245) + url
        assertTrue("address crosses 500 of answers", answers.indexOf(url) < 500 && answers.indexOf(url) + url.length > 500)
        chat.answerResearch(clarify, answers)
        val message = waitStatus(clarify.id, ResearchRun.PLAN)
        val run = ResearchJob.decode(message.content)!!
        assertEquals("given keeps the full answer address", listOf(url), run.given)
        val r = report(run)
        assertEquals("only the whole page is fetched, no cut address", listOf(url), fetched.toList())
        assertEquals(1, r.checkedClaims)
        assertTrue("no cut host in report: ${r.text}", !Regex("kanzlei-beispi(?!el)").containsMatchIn(r.text))
    }

    @Test fun aNewPreparationTriesAFailedGivenPageAgain() = MockWebServer().use { s ->
        val fetched = CopyOnWriteArrayList<String>()
        model(s)
        val base = one(url = s.url("/").toString(), key = "k", chatModel = "m")
        Prefs.get(app).update { it.copy(servers = base.servers, jobs = base.jobs) }
        PageReading.host = host(fetched, failFirst = true)
        val chat = vm()
        chat.planResearch("Research this lawyer for me.\n$url")
        val first = waitCard(ResearchRun.PLAN)
        assertEquals("first preparation tried the page", 1, fetched.size)
        chat.planResearch("Research this lawyer for me.\n$url")
        val second = waitCard(ResearchRun.PLAN, first.id)
        assertTrue(second.id != first.id)
        assertEquals("new preparation tried the failed page again", 2, fetched.size)
    }

    @Test fun unrelatedPersonalMemoriesAreExcludedFromResearchPlans() = MockWebServer().use { s ->
        runBlocking {
            AppDb.get(app).dao().insert(Memory(text = "Rides a blue Bergfex gravel bike", createdAt = 1L))
            AppDb.get(app).dao().insert(Memory(text = "Likes baking rye bread", createdAt = 2L))
        }
        val plans = CopyOnWriteArrayList<String>()
        model(s, plans)
        val base = one(url = s.url("/").toString(), key = "k", chatModel = "m")
        Prefs.get(app).update { it.copy(servers = base.servers, jobs = base.jobs, aboutOff = false) }
        val chat = vm()
        chat.planResearch("How do heat pumps work in winter?")
        val message = waitCard(ResearchRun.PLAN)
        val run = ResearchJob.decode(message.content)!!
        assertEquals("", run.forYou)
        assertTrue("planner prompt was sent", plans.isNotEmpty())
        assertTrue("unrelated memories excluded: $plans", plans.all { "Bergfex" !in it && "gravel bike" !in it && "rye bread" !in it && "User context" !in it })
    }

    @Test fun matchingPersonalMemoryIsKeptInResearchPlans() = MockWebServer().use { s ->
        runBlocking {
            AppDb.get(app).dao().insert(Memory(text = "Rides a blue Bergfex gravel bike", createdAt = 1L))
            AppDb.get(app).dao().insert(Memory(text = "Has a heat pump from Nordtherm", createdAt = 2L))
        }
        val plans = CopyOnWriteArrayList<String>()
        model(s, plans)
        val base = one(url = s.url("/").toString(), key = "k", chatModel = "m")
        Prefs.get(app).update { it.copy(servers = base.servers, jobs = base.jobs, aboutOff = false) }
        val chat = vm()
        chat.planResearch("How do heat pumps work in winter?")
        val message = waitCard(ResearchRun.PLAN)
        val run = ResearchJob.decode(message.content)!!
        assertTrue("matching memory kept: ${run.forYou}", "Nordtherm" in run.forYou)
        assertTrue("unrelated memory excluded: ${run.forYou}", "Bergfex" !in run.forYou)
        assertTrue("planner prompt keeps matching memory: $plans", plans.isNotEmpty() && plans.all { "Nordtherm" in it && "Bergfex" !in it })
    }
}
