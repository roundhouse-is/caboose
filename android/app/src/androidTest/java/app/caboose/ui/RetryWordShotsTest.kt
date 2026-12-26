package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The chat line in away, trying and still away, light and dark, normal and largest text. */
class RetryWordShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val server = MockWebServer()
    @Volatile private var gate: CountDownLatch? = null
    @Volatile private var entered: CountDownLatch? = null
    private lateinit var vmApp: AppVm
    private lateinit var vmChat: ChatVm
    private val theme = mutableStateOf("light")
    private val models = """{"object":"list","data":[{"id":"chat","modality":"text"}]}"""

    @Before fun setUp() = runBlocking {
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearAutomations(); d.clearServers() }
        Catalog.forget(ModelServer.FIRST)
        GatewayLink.all.value = emptyMap(); GatewayLink.network.value = true
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path?.substringBefore('?') != "/v1/models") return MockResponse().setResponseCode(404)
                gate?.let { g -> entered?.countDown(); g.await(10, TimeUnit.SECONDS) }
                return MockResponse().setResponseCode(503).setBody("away")
            }
        }
        server.start()
        Prefs.get(ctx).update {
            Settings(theme = "light", onboarded = true).put(ModelServer(ModelServer.FIRST, server.url("/").toString().trimEnd('/'), "Studio")).choose(ModelJob.Chat, "chat")
        }
    }

    @After fun tidy() = runBlocking {
        val g = gate; gate = null; g?.countDown()
        server.shutdown()
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearAutomations(); d.clearServers() }
        Catalog.forget(ModelServer.FIRST)
        GatewayLink.all.value = emptyMap(); GatewayLink.network.value = true
    }

    private fun waitText(text: String, timeout: Long = 10_000) = page.waitUntil(timeout) { page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun both(name: String, size: String) {
        for (look in listOf("light", "dark")) { theme.value = look; page.waitForIdle(); shot("android-retry-$name-$look-$size") }
    }

    private fun capture(scale: Float, size: String) {
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme.value) { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } }
            }
        }
        waitText("Studio is not answering.")
        both("away", size)

        entered = CountDownLatch(1); gate = CountDownLatch(1)
        page.onNodeWithText("Try again").performClick()
        waitText("Trying...")
        assertTrue("the check did not reach the stand-in", entered!!.await(5, TimeUnit.SECONDS))
        both("trying", size)

        val g = gate; gate = null; g?.countDown()
        waitText("Still not answering. Tried just now.")
        waitText("Try again")
        both("still", size)
    }

    @Test fun normal() = capture(1f, "normal")
    @Test fun largest() = capture(2f, "largest")
}
