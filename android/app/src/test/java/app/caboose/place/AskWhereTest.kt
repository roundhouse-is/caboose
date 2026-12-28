package app.caboose.place

import android.app.Application
import android.content.ContextWrapper
import android.content.Intent
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.RhException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** When Android asks for the place, in the chat and in Live. Invented data. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AskWhereTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val was = prefs.value
    private val server = MockWebServer()
    private val asked = CopyOnWriteArrayList<String>()
    private var word = "no"
    private var shown = 0
    private val phone = object : ContextWrapper(ctx) { override fun startActivity(intent: Intent) { if (intent.component?.className == LocationAccessActivity::class.java.name) shown++ } }
    private val dao get() = AppDb.get(ctx).dao()

    @Before fun up() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (!request.path.orEmpty().endsWith("/chat/completions")) return MockResponse().setResponseCode(404)
                asked += request.body.readUtf8()
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"$word\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
            }
        }
        server.start()
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, server.url("/").toString().trimEnd('/'))), jobs = mapOf(ModelJob.Chat to JobPick("", "small"))) }
        LocationAccess.waiting?.complete(true)
        onScreen(Lifecycle.State.STARTED); Dispatchers.setMain(Dispatchers.Unconfined)
    }
    @After fun down() { LocationAccess.waiting?.complete(true); Dispatchers.resetMain(); onScreen(Lifecycle.State.CREATED); prefs.update { was }; server.close() }

    private fun onScreen(s: Lifecycle.State) {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(r: Runnable) = r.run()
            override fun postToMainThread(r: Runnable) = r.run()
            override fun isMainThread() = true
        })
        try { (ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry).currentState = s } finally { ArchTaskExecutor.getInstance().setDelegate(null) }
    }
    private fun env(chat: String = "", voice: Boolean = false, said: String = "") = ToolEnv(phone, AppDb.get(ctx), prefs, show = {}, chat = chat, voice = voice, userText = said)

    /** Red while only the saved messages were read: in Live the newest one is an answer. */
    @Test fun whatWasSaidInLiveIsReadBeforeTheChat() = runBlocking {
        dao.insert(Message(conversationId = "w1", role = "user", content = "Hello", createdAt = 1)); dao.insert(Message(conversationId = "w1", role = "assistant", content = "Hello to you", createdAt = 2))
        assertTrue(PlaceTools.elsewhere(env("w1", voice = true, said = "Will it rain in Porto?")))
        assertTrue(asked.single(), "Will it rain in Porto?" in asked.single() && "Hello to you" in asked.single())
        word = "yes"; assertFalse(PlaceTools.elsewhere(env("w1", voice = true, said = "Will it rain?")))
        word = "unsure"; assertFalse(PlaceTools.elsewhere(env("w1", voice = true, said = "Will it rain?")))
    }

    /** Red while no decision model meant that Android asks. */
    @Test fun aTypedMessageThatNamesItsTownNeedsNoDecisionModel() = runBlocking {
        dao.insert(Message(conversationId = "w2", role = "user", content = "Rain in Porto?", createdAt = 1))
        assertTrue(PlaceTools.elsewhere(env("w2", said = "Rain in Porto?"))); assertTrue(PlaceTools.elsewhere(env("w2")))
    }

    /** Red while the answer in Live waited for the tap. */
    @Test fun liveDoesNotWaitForTheQuestion() = runBlocking {
        suspend fun ready(turn: String = "What is near me?") = withTimeout(5_000) { runCatching { LocationAccess.ready(phone, attended = true, voice = true, turn = turn) }.exceptionOrNull() as RhException }.message
        assertEquals(LocationAccess.ASKED, ready()); assertEquals(LocationAccess.ASKED, ready()); assertEquals("one question at a time", 1, shown)
        LocationAccess.waiting!!.complete(false)
        assertEquals("after a no", LocationAccess.MISSING, ready()); assertEquals(1, shown); assertEquals("a tap on Allow starts anew", null, LocationAccess.waiting)
        // Red while a no held for 30 seconds: the person who asked again, with the same words too, was sent to the settings.
        assertEquals("the next message", LocationAccess.ASKED, ready(String("What is near me?".toCharArray()))); assertEquals(2, shown)
    }

    @Test fun theChatWaitsForTheAnswer() = runBlocking {
        val said = async(Dispatchers.IO) { runCatching { LocationAccess.ensure(phone, Need.Notices, attended = true, voice = false) } }
        withTimeout(5_000) { while (LocationAccess.waiting == null) kotlinx.coroutines.yield() }
        assertFalse(said.isCompleted); LocationAccess.waiting!!.complete(false)
        assertEquals(false, withTimeout(5_000) { said.await() }.getOrThrow()); assertEquals(1, shown)
    }
}
