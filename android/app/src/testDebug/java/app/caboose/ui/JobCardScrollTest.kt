package app.caboose.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.computer.ComputerAnswered
import app.caboose.computer.ComputerBuild
import app.caboose.computer.ComputerCallResult
import app.caboose.computer.ComputerCalled
import app.caboose.computer.ComputerHello
import app.caboose.computer.ComputerOutcome
import app.caboose.computer.ComputerPageWords
import app.caboose.computer.ComputerSortBy
import app.caboose.computer.ComputerStanding
import app.caboose.computer.ComputerStore
import app.caboose.computer.ComputerWhat
import app.caboose.computer.ComputerWhatSortInner
import app.caboose.computer.ComputerWork
import app.caboose.computer.ComputerWorkKind
import app.caboose.computer.ComputerWorkState
import app.caboose.computer.ContractRules
import app.caboose.computer.JobNote
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** JobCardRow keeps in-flight tap state and fault lines when scrolled out of a LazyColumn and back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class JobCardScrollTest {
    @get:Rule val rule = createComposeRule()
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val json = Json { ignoreUnknownKeys = true }
    private var server: MockWebServer? = null
    private val chats = mutableListOf<String>()

    @After fun tearDown() {
        ComputerBuild.given(ctx, "")
        server?.close()
        server = null
        runBlocking { chats.forEach { AppDb.get(ctx).dao().deleteConversation(it) } }
        chats.clear()
    }

    private fun seedJob(chatId: String, computerId: String, workId: String): Message {
        TestKeyStore.install()
        val now = System.currentTimeMillis() / 1000
        val hello = ComputerHello(
            contract = ContractRules.SPEAKS,
            app = "0.4.0",
            computer = computerId,
            name = "Werkstatt-PC",
            language = "en",
            standing = ComputerStanding.In,
            can = listOf("folders", "jobs", "sort"),
        )
        val store = ComputerStore.get(ctx)
        val pairing = store.meets(computerId, "a".repeat(64), typed = true, computerKey = null)
        store.theyMatch(computerId, pairing, now)
        store.connected(computerId, pairing, hello, now)

        val work = ComputerWork(
            work = workId,
            kind = ComputerWorkKind.Sort,
            place = "Fotos 2027",
            started = now,
            doing = null,
            state = ComputerWorkState.Ended(
                ComputerOutcome(
                    files = emptyList(),
                    count = 0,
                    parcels = emptyList(),
                    moved = 2,
                    folders = 1,
                    undo = "did-$workId",
                )
            ),
        )
        val note = JobNote(
            computer = computerId,
            name = "Werkstatt-PC",
            work = workId,
            what = ComputerWhat.Sort(ComputerWhatSortInner(folder = "f-1", by = ComputerSortBy.Month)),
            folder = "Fotos 2027",
            last = work,
        )
        return runBlocking {
            val dao = AppDb.get(ctx).dao()
            chats += chatId
            dao.upsert(Conversation(id = chatId, title = "Sort holiday papers", createdAt = now, updatedAt = now))
            val id = dao.insert(Message(conversationId = chatId, role = "assistant", content = note.encode(), createdAt = now, kind = JobNote.KIND))
            dao.messagesOnce(chatId).single { it.id == id }
        }
    }

    private fun startServer(computerId: String, onCall: (ComputerCalled) -> MockResponse) {
        val hello = ComputerHello(
            contract = ContractRules.SPEAKS,
            app = "0.4.0",
            computer = computerId,
            name = "Werkstatt-PC",
            language = "en",
            standing = ComputerStanding.In,
            can = listOf("folders", "jobs", "sort"),
        )
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/caboose/hello" -> MockResponse().setHeader("Content-Type", "application/json").setBody(json.encodeToString(hello))
                    "/caboose/3/call" -> onCall(json.decodeFromString<ComputerCalled>(request.body.readUtf8()))
                    else -> MockResponse().setResponseCode(404)
                }
            }
            start()
            ComputerBuild.given(ctx, url("/").toString().trimEnd('/'))
        }
    }

    private fun showThread(chatId: String, initialJob: Message): LazyListState {
        val listState = LazyListState(firstVisibleItemIndex = 30)
        rule.setContent {
            CabooseTheme("light") {
                val rows by AppDb.get(ctx).dao().messages(chatId).collectAsState(initial = listOf(initialJob))
                val job = rows.firstOrNull { it.kind == JobNote.KIND } ?: initialJob
                LazyColumn(Modifier.size(320.dp, 400.dp), state = listState) {
                    items((0 until 30).toList(), key = { "before-$it" }) { i ->
                        Box(Modifier.fillMaxWidth().height(80.dp)) { Text("Before $i") }
                    }
                    item(key = job.id) { JobCardRow(job) }
                    items((0 until 30).toList(), key = { "after-$it" }) { i ->
                        Box(Modifier.fillMaxWidth().height(80.dp)) { Text("After $i") }
                    }
                }
            }
        }
        return listState
    }

    @Test fun theTakingItBackLabelSurvivesScrollingAway() {
        val chatId = "job-scroll-undo"
        val computerId = "c-scroll-undo"
        val seeded = seedJob(chatId, computerId, "w-demo")
        val releaseUndo = CountDownLatch(1)
        startServer(computerId) { called ->
            releaseUndo.await(10, TimeUnit.SECONDS)
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody(json.encodeToString(ComputerAnswered(called.id, ComputerCallResult.Done)))
        }
        val listState = showThread(chatId, seeded)
        try {
            rule.waitUntil(5_000) { rule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("Undo").performClick()
            rule.waitUntil(5_000) { rule.onAllNodesWithText("Taking it back").fetchSemanticsNodes().isNotEmpty() }

            rule.runOnIdle { runBlocking { listState.scrollToItem(0) } }
            rule.waitForIdle()
            rule.onNodeWithText("Taking it back").assertDoesNotExist()

            rule.runOnIdle { runBlocking { listState.scrollToItem(30) } }
            rule.waitForIdle()
            rule.onNodeWithText("Taking it back").assertIsDisplayed()
            rule.onNodeWithText("Undo").assertDoesNotExist()
        } finally {
            releaseUndo.countDown()
        }

        rule.waitUntil(10_000) { rule.onAllNodesWithText("Everything is back.").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Taking it back").assertDoesNotExist()
        rule.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test fun theFaultLineSurvivesScrollingAway() {
        val chatId = "job-scroll-fault"
        val computerId = "c-scroll-fault"
        val seeded = seedJob(chatId, computerId, "w-fault")
        startServer(computerId) { MockResponse().setResponseCode(500) }
        val listState = showThread(chatId, seeded)

        rule.waitUntil(5_000) { rule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText(ComputerPageWords.FAILED).fetchSemanticsNodes().isNotEmpty() }

        rule.runOnIdle { runBlocking { listState.scrollToItem(0) } }
        rule.waitForIdle()
        rule.onNodeWithText(ComputerPageWords.FAILED).assertDoesNotExist()

        rule.runOnIdle { runBlocking { listState.scrollToItem(30) } }
        rule.waitForIdle()
        rule.onNodeWithText(ComputerPageWords.FAILED).assertIsDisplayed()
        rule.onNodeWithText("Undo").assertIsDisplayed()
    }
}
