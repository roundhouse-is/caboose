package app.caboose.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.actions.ActionBoard
import app.caboose.agent.Catalog
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Issue 140: Try again on the chat line, from the tap to the line, against a stand-in server. */
class RetryWordUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val server = MockWebServer()
    private val up = AtomicBoolean(false)
    private val modelCalls = AtomicInteger()
    private val chatCalls = AtomicInteger()
    private val inFlight = AtomicInteger()
    @Volatile private var gate: CountDownLatch? = null
    @Volatile private var entered: CountDownLatch? = null
    private lateinit var vmApp: AppVm
    private lateinit var vmChat: ChatVm

    private val models = """{"object":"list","data":[{"id":"chat","modality":"text"}]}"""

    @Before fun setUp() = runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearAutomations(); d.clearServers() }
        Catalog.forget(ModelServer.FIRST)
        GatewayLink.all.value = emptyMap(); GatewayLink.network.value = true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                inFlight.incrementAndGet()
                try {
                    return when (request.path?.substringBefore('?')) {
                        "/v1/models" -> {
                            modelCalls.incrementAndGet()
                            gate?.let { g -> entered?.countDown(); g.await(10, TimeUnit.SECONDS) }
                            if (up.get()) MockResponse().setHeader("Content-Type", "application/json").setBody(models)
                            else MockResponse().setResponseCode(503).setBody("away")
                        }
                        "/v1/chat/completions" -> {
                            chatCalls.incrementAndGet()
                            if (!up.get()) MockResponse().setResponseCode(503)
                            else MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Back at once.\"}}]}\n\ndata: [DONE]\n\n")
                        }
                        else -> MockResponse().setResponseCode(404)
                    }
                } finally { inFlight.decrementAndGet() }
            }
        }
        server.start()
        Prefs.get(ctx).update {
            Settings(theme = "light", onboarded = true).put(ModelServer(ModelServer.FIRST, server.url("/").toString().trimEnd('/'), "Studio")).choose(ModelJob.Chat, "chat")
        }
    }

    @After fun tidy() = runBlocking {
        release()
        server.shutdown()
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearAutomations(); d.clearServers() }
        Catalog.forget(ModelServer.FIRST)
        GatewayLink.all.value = emptyMap(); GatewayLink.network.value = true
    }

    private fun open() {
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent { CabooseTheme("light") { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
        waitText("Studio is not answering.")
    }

    private fun waitText(text: String, timeout: Long = 10_000) = page.waitUntil(timeout) { page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    private fun has(text: String) = page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun holdNext() { entered = CountDownLatch(1); gate = CountDownLatch(1) }
    private fun awaitEntered() = assertTrue("the check did not reach the stand-in", entered!!.await(5, TimeUnit.SECONDS))
    private fun release() { val g = gate; gate = null; g?.countDown() }

    @Test fun oneTapShowsTryingThenStillAwayAndSecondTapOrAutomaticCheckJoins() {
        open()
        val before = modelCalls.get()
        holdNext()
        page.onNodeWithText("Try again").performClick()
        waitText("Trying...")
        assertTrue("the line stays while trying", has("Studio is not answering."))
        assertEquals("Try again is replaced", 0, page.onAllNodesWithText("Try again").fetchSemanticsNodes().size)
        awaitEntered()
        assertEquals("one check for the tap", before + 1, modelCalls.get())
        // A second tap and an automatic check while it is running do not start another check or cancel this one.
        page.runOnIdle { vmChat.retryServer(vmApp) }
        page.runOnIdle { vmApp.recheck() }
        assertEquals("one check still", before + 1, modelCalls.get())
        release()
        waitText("Still not answering. Tried just now.")
        waitText("Try again")
        assertTrue("Trying is gone", !has("Trying..."))
    }

    @Test fun serverComingBackDuringCheckSendsWaitingMessageAtOnce() {
        open()
        val sent = page.runOnIdle { vmChat.send("Hello", emptyList(), "Text") }
        assertTrue(sent)
        page.waitUntil(5_000) { vmChat.queue.value.size == 1 }
        val beforeChat = chatCalls.get()
        holdNext()
        up.set(true)
        page.onNodeWithText("Try again").performClick()
        waitText("Trying...")
        awaitEntered()
        release()
        page.waitUntil(5_000) { chatCalls.get() > beforeChat }
        page.waitUntil(5_000) { page.onAllNodesWithText("Studio is not answering.").fetchSemanticsNodes().isEmpty() && page.onAllNodesWithText("Try again").fetchSemanticsNodes().isEmpty() }
        page.waitUntil(10_000) { has("Back at once.") }
    }

    @Test fun automaticCheckLeavesTheLineAndButtonAlone() {
        open()
        val before = modelCalls.get()
        holdNext()
        page.runOnIdle { vmApp.recheck() }
        awaitEntered()
        assertEquals("the automatic check ran", before + 1, modelCalls.get())
        assertTrue("the line is unchanged during the automatic check", has("Studio is not answering.") && has("Try again") && !has("Trying...") && !has("Still not answering. Tried just now."))
        release()
        page.waitUntil(10_000) { inFlight.get() == 0 && modelCalls.get() == before + 1 }
        assertTrue("the line is unchanged after the automatic check", has("Studio is not answering.") && has("Try again") && !has("Trying...") && !has("Still not answering. Tried just now."))
    }

    @Test fun noInternetReplacesTheServerOnlyWhenThePhoneHasNoNetwork() {
        open()
        assertTrue("only the server is away", has("Studio is not answering.") && !has("No internet."))
        page.runOnIdle { GatewayLink.network.value = false }
        waitText("No internet.")
        page.runOnIdle { GatewayLink.network.value = true }
        waitText("Studio is not answering.")
    }
}
