package app.caboose.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Choreographer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.LiveService
import app.caboose.DoorBuild
import app.caboose.MainActivity
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.agent.RtRoutes
import app.caboose.audio.pcmToWav
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.parseList
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** UI tests and screenshots for picking Live's Talk anytime (realtime) voice model in Settings > Models and in How Live talks. */
class LiveVoicePickShotsTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val server = MockWebServer()
    private val wsPaths = ConcurrentLinkedQueue<String>()
    private val models = """{"object":"list","data":[
        {"id":"auto","owned_by":"roundhouse-alias","modality":"text"},
        {"id":"chat-a","modality":"text"},
        {"id":"realtime-fake","name":"Realtime Fake","modality":"text"},
        {"id":"lfm3-audio-2b","name":"LFM3 Audio 2B","modality":"text","roundhouse":{"caps":{"realtime":true,"audio_in":true,"audio_out":true}}},
        {"id":"talk-2b","name":"Talk 2B","modality":"text"},
        {"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},
        {"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}
    ]}"""
    private var savedPrefs: Settings? = null
    /** The model whose session the server does not open. */
    @Volatile private var refuses = ""
    private var current: ActivityScenario<MainActivity>? = null

    @Before fun up() {
        savedPrefs = Prefs.get(ctx).value
        wsPaths.clear()
        runCatching { shell("pm grant ${ctx.packageName} ${Manifest.permission.RECORD_AUDIO}") }
        runCatching { shell("wm dismiss-keyguard") }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when (path.substringBefore('?')) {
                    "/v1/models" -> MockResponse().setHeader("Content-Type", "application/json").setBody(models)
                    "/v1/realtime" -> {
                        wsPaths += path
                        MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                webSocket.send("""{"type":"session.created","session":{"id":"s1"}}""")
                            }
                            override fun onMessage(webSocket: WebSocket, text: String) {
                                if (refuses.isNotEmpty() && path.endsWith("model=$refuses")) webSocket.send("""{"type":"error","error":{"type":"invalid_request_error","code":"not_implemented"}}""")
                                else if (text.contains("\"session.update\"")) webSocket.send("""{"type":"session.updated","session":{"id":"s1","type":"realtime"}}""")
                            }
                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                        })
                    }
                    "/v1/audio/voices" -> MockResponse().setBody("""{"data":[{"id":"alba"}]}""")
                    else -> MockResponse().setResponseCode(404).setBody("{}")
                }
            }
            override fun peek() = MockResponse().setResponseCode(500).setBody("No answer.")
        }
        server.start()
        val pcm = ByteArray(16_000 * 2) { i -> if (i % 2 == 0) 0 else 0x20 }
        File(ctx.filesDir, "live-pick.wav").writeBytes(pcmToWav(pcm, 16_000))
    }

    @After fun down() {
        ctx.stopService(Intent(ctx, LiveService::class.java))
        runCatching { current?.close() }
        runCatching { setSystem(1f, 420) }
        server.shutdown()
        savedPrefs?.let { p -> Prefs.get(ctx).update { p } }
        Catalog.forget(ModelServer.FIRST)
        RtRoutes.forget()
    }

    private fun shell(cmd: String): String {
        val p = inst.uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun setSystem(fontScale: Float, density: Int) {
        shell("settings put system font_scale $fontScale")
        if (density == 420) shell("wm density reset") else shell("wm density $density")
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            val c = ctx.resources.configuration
            if (c.densityDpi == density && abs(c.fontScale - fontScale) < 0.05f) return
            SystemClock.sleep(40)
        }
    }

    private fun seed(theme: String, url: String) {
        runBlocking { AppDb.get(app).dao().let { it.clearMessages(); it.clearConversations() } }
        val s = ModelServer(ModelServer.FIRST, url, "Local")
        Prefs.get(ctx).update {
            Settings(
                servers = listOf(s),
                jobs = mapOf(ModelJob.Chat to JobPick("", "auto")),
                onboarded = true, restored = false, connectedLine = false,
                theme = theme, autoMode = false, memOn = false, instructions = "",
            )
        }
        Catalog.forget(ModelServer.FIRST)
        val list = parseList(models)!!.copy(url = url, at = System.currentTimeMillis()).marking(setOf("talk-2b"))
        Catalog.put(ModelServer.FIRST, list, keep = false)
        GatewayLink.all.value = emptyMap()
        GatewayLink.set(ModelServer.FIRST, Link.Ok, "7 models")
    }

    private fun launch(): ActivityScenario<MainActivity> {
        val i = Intent().setClassName(ctx, DoorBuild.DOOR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("mic_wav", "live-pick.wav")
        val s = ActivityScenario.launch<MainActivity>(i)
        current = s
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            var on = false
            runCatching { s.onActivity { a -> on = a.hasWindowFocus() && a.window.decorView.isShown } }
            if (on) return s
            SystemClock.sleep(40)
        }
        return s
    }

    private fun waitFor(what: String, timeout: Long = 30_000, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return
            SystemClock.sleep(40)
        }
        error("Timed out waiting for $what")
    }
    private fun waitText(text: String, substring: Boolean = false, timeout: Long = 30_000) =
        waitFor("text $text", timeout) { rule.onAllNodesWithText(text, substring = substring, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
    private fun waitDesc(desc: String, timeout: Long = 30_000) =
        waitFor("description $desc", timeout) { rule.onAllNodes(hasContentDescription(desc, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    private fun tab(label: String) = rule.onAllNodes(SemanticsMatcher("tab $label") { n ->
        n.config.getOrNull(SemanticsProperties.Role) == Role.Tab && n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ").startsWith(label)
    })
    private fun clickTab(label: String) {
        waitFor("tab $label") { tab(label).fetchSemanticsNodes().isNotEmpty() }
        tab(label).onFirst().performClick(); rule.waitForIdle()
    }
    private fun clickDesc(desc: String) {
        waitDesc(desc)
        rule.onAllNodes(hasContentDescription(desc, substring = true)).onFirst().performClick(); rule.waitForIdle()
    }
    private fun clickText(text: String, substring: Boolean = false) {
        waitText(text, substring)
        rule.onAllNodesWithText(text, substring = substring, ignoreCase = true).onFirst().performClick(); rule.waitForIdle()
    }
    private fun awaitFrame() {
        val latch = CountDownLatch(1)
        val s = current ?: return
        runCatching { s.onActivity { Choreographer.getInstance().postFrameCallback { Choreographer.getInstance().postFrameCallback { latch.countDown() } } } }
        latch.await(5, TimeUnit.SECONDS)
    }
    private fun shot(name: String) {
        if (!shots) return
        rule.waitForIdle(); awaitFrame(); runCatching { inst.waitForIdleSync() }
        val b = inst.uiAutomation.takeScreenshot()
        val dir = File(ctx.getExternalFilesDir(null), "live-pick-shots").apply { mkdirs() }
        dir.resolve("$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun corner(theme: String, size: String, fontScale: Float, density: Int) {
        setSystem(fontScale, density)
        val url = server.url("/").toString().trimEnd('/')
        wsPaths.clear()
        seed(theme, url)
        launch().use {
            waitText("CHATS")
            if (fontScale >= 1.5f) {
                clickDesc("More for Chats")
                clickText("Settings")
            } else {
                clickDesc("Settings")
            }
            waitText("Server")
            clickText("Server")
            waitDesc("Live voice. Chosen by Caboose.")
            val liveNode = rule.onAllNodes(hasContentDescription("Live voice. Chosen by Caboose.", substring = true)).onFirst()
            runCatching { liveNode.performScrollTo() }; rule.waitForIdle()
            if (fontScale >= 1.5f) {
                runCatching { rule.onAllNodes(hasContentDescription("Second opinion", substring = true)).onFirst().performScrollTo() }; rule.waitForIdle()
            }
            val ttsNode = rule.onAllNodes(hasContentDescription("Text to speech", substring = true)).onFirst()
            val ttsY = ttsNode.fetchSemanticsNode().boundsInRoot.top
            val liveY = liveNode.fetchSemanticsNode().boundsInRoot.top
            assertTrue("Live voice must appear after Text to speech", liveY > ttsY)
            shot("android-models-$theme-$size")

            liveNode.performClick(); rule.waitForIdle()
            waitText("Listed by your server")
            waitText("Checked by Caboose")
            waitText("Chosen by Caboose")
            assertTrue("non-realtime model must not appear in picker", rule.onAllNodesWithText("Realtime Fake", substring = true).fetchSemanticsNodes().isEmpty())
            assertTrue("single-server picker must not show Another server", rule.onAllNodesWithText("Another server", substring = true).fetchSemanticsNodes().isEmpty())
            shot("android-picker-$theme-$size")

            clickText("Talk 2B")
            waitDesc("Live voice. Talk 2B.")

            clickDesc("Back")
            waitText("SETTINGS")
            clickDesc("Back")
            waitText("CHATS")

            clickTab("Live")
            waitDesc("Voice: Talk anytime, model Talk 2B")
            waitFor("ws talk-2b") { wsPaths.any { it.contains("model=talk-2b") } }
            clickDesc("Voice: Talk anytime, model Talk 2B")
            waitText("How Live talks")
            waitText("Checked by Caboose")
            assertTrue("old wording must not appear in sheet", rule.onAllNodesWithText("Found by checking your server", substring = true).fetchSemanticsNodes().isEmpty())
            waitText("Model: Talk 2B")
            shot("android-live-sheet-$theme-$size")

            clickText("Model: Talk 2B")
            waitText("LFM3 Audio 2B")
            assertTrue("non-realtime model must not appear in sheet picker", rule.onAllNodesWithText("Realtime Fake", substring = true).fetchSemanticsNodes().isEmpty())
            shot("android-sheet-picker-$theme-$size")
            clickText("LFM3 Audio 2B")
            waitText("Model: LFM3 Audio 2B")
            waitText("Listed by your server")
            assertTrue("sheet must not add trailing period", rule.onAllNodesWithText("Listed by your server.").fetchSemanticsNodes().isEmpty())
            waitFor("ws lfm3-audio-2b") { wsPaths.any { it.contains("model=lfm3-audio-2b") } }
            assertFalse("mock server should not receive non-realtime upgrade", wsPaths.any { it.contains("realtime-fake") })
            ctx.stopService(Intent(ctx, LiveService::class.java))
        }
    }

    /** A model that the server lists and does not start: Live says it, and Settings says it in the row and over the list. */
    private fun refused(theme: String, size: String, fontScale: Float, density: Int) {
        setSystem(fontScale, density)
        refuses = "lfm3-audio-2b"
        seed(theme, server.url("/").toString().trimEnd('/'))
        launch().use {
            clickTab("Live")
            waitText("Talk anytime did not start", substring = true)
            ctx.stopService(Intent(ctx, LiveService::class.java))
        }
        val line = "LFM3 Audio 2B did not start. Using Talk 2B for now."
        launch().use {
            waitText("CHATS")
            if (fontScale >= 1.5f) { clickDesc("More for Chats"); clickText("Settings") } else clickDesc("Settings")
            waitText("Server"); clickText("Server")
            waitDesc("Live voice. Chosen by Caboose.")
            val row = rule.onAllNodes(hasContentDescription("Live voice. Chosen by Caboose.", substring = true)).onFirst()
            runCatching { row.performScrollTo() }; rule.waitForIdle()
            waitFor("the line in the row") { rule.onAllNodes(hasContentDescription(line, substring = true)).fetchSemanticsNodes().isNotEmpty() || rule.onAllNodesWithText(line, substring = true).fetchSemanticsNodes().isNotEmpty() }
            shot("android-refused-models-$theme-$size")
            row.performClick(); rule.waitForIdle()
            waitText("Listed by your server"); waitText(line, substring = true)
            shot("android-refused-picker-$theme-$size")
        }
    }

    @Test fun refusedLightNormal() = refused("light", "normal", 1f, 420)
    @Test fun refusedDarkNormal() = refused("dark", "normal", 1f, 420)
    @Test fun refusedLightLargest() = refused("light", "largest", 2f, 630)
    @Test fun refusedDarkLargest() = refused("dark", "largest", 2f, 630)
    @Test fun lightNormal() = corner("light", "normal", 1f, 420)
    @Test fun darkNormal() = corner("dark", "normal", 1f, 420)
    @Test fun lightLargest() = corner("light", "largest", 2f, 630)
    @Test fun darkLargest() = corner("dark", "largest", 2f, 630)
}
