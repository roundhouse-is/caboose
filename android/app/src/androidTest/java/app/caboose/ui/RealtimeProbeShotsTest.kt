package app.caboose.ui

import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.hasText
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
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.LiveService
import app.caboose.DoorBuild
import app.caboose.MainActivity
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.audio.pcmToWav
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.parseList
import java.io.File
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Pictures of Live with a realtime model found by probing the server, light and dark, normal and largest text. */
class RealtimeProbeShotsTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val server = MockWebServer()
    private val models = """{"object":"list","data":[
        {"id":"auto","owned_by":"roundhouse-alias","modality":"text"},
        {"id":"chat-a","modality":"text"},
        {"id":"talk-2b","name":"Talk 2B","modality":"text"},
        {"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},
        {"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}
    ]}"""
    private var savedPrefs: Settings? = null
    private var current: ActivityScenario<MainActivity>? = null

    @Before fun up() {
        savedPrefs = Prefs.get(ctx).value
        runCatching { shell("pm grant ${ctx.packageName} ${Manifest.permission.RECORD_AUDIO}") }
        runCatching { shell("wm dismiss-keyguard") }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when (path.substringBefore('?')) {
                    "/v1/models" -> MockResponse().setHeader("Content-Type", "application/json").setBody(models)
                    "/v1/realtime" -> MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("""{"type":"session.created","session":{"id":"s1"}}""")
                        }
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (text.contains("\"session.update\"")) webSocket.send("""{"type":"session.updated","session":{"id":"s1","type":"realtime"}}""")
                        }
                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                    })
                    "/v1/audio/voices" -> MockResponse().setBody("""{"data":[{"id":"alba"}]}""")
                    else -> MockResponse().setResponseCode(404).setBody("{}")
                }
            }
            override fun peek() = MockResponse().setResponseCode(500).setBody("No answer.")
        }
        server.start()
        val pcm = ByteArray(16_000 * 2) { i -> if (i % 2 == 0) 0 else 0x20 }
        File(ctx.filesDir, "rt-probe.wav").writeBytes(pcmToWav(pcm, 16_000))
    }

    @After fun down() {
        ctx.stopService(Intent(ctx, LiveService::class.java))
        runCatching { current?.close() }
        runCatching { setSystem(1f, 420) }
        server.shutdown()
        savedPrefs?.let { p -> Prefs.get(ctx).update { p } }
        Catalog.forget(ModelServer.FIRST)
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
            Settings(servers = listOf(s), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, restored = false,
                connectedLine = false, theme = theme, autoMode = false, memOn = false, instructions = "")
        }
        Catalog.forget(ModelServer.FIRST)
        val list = parseList(models)!!.copy(url = url, at = System.currentTimeMillis()).marking(setOf("talk-2b"))
        Catalog.put(ModelServer.FIRST, list, keep = false)
        GatewayLink.all.value = emptyMap(); GatewayLink.set(ModelServer.FIRST, Link.Ok, "4 models")
    }

    private fun launch(): ActivityScenario<MainActivity> {
        val i = Intent().setClassName(ctx, DoorBuild.DOOR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("mic_wav", "rt-probe.wav")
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
    /** The app opens on the chat list; a new chat is one tap away, and Live and Settings are on the list. */
    private fun newChatButton() = rule.onAllNodes(hasText("New chat", ignoreCase = true) or hasContentDescription("New chat"))
    private fun openNewChat() {
        // At large text the list keeps New chat in its menu.
        val menu = rule.onAllNodesWithContentDescription("More for Chats")
        rule.waitUntil(30_000) { newChatButton().fetchSemanticsNodes().isNotEmpty() || menu.fetchSemanticsNodes().isNotEmpty() }
        if (newChatButton().fetchSemanticsNodes().isEmpty()) {
            menu.onFirst().performClick()
            rule.waitUntil(30_000) { newChatButton().fetchSemanticsNodes().isNotEmpty() }
        }
        newChatButton().onFirst().performClick()
    }
    private fun backToChats() {
        val back = rule.onAllNodesWithContentDescription("Back to chats")
        rule.waitUntil(30_000) { back.fetchSemanticsNodes().isNotEmpty() }
        back.onFirst().performClick()
        rule.waitUntil(30_000) { back.fetchSemanticsNodes().isEmpty() && (newChatButton().fetchSemanticsNodes().isNotEmpty() || rule.onAllNodesWithContentDescription("More for Chats").fetchSemanticsNodes().isNotEmpty()) }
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
        val dir = File(ctx.getExternalFilesDir(null), "rt-probe-shots").apply { mkdirs() }
        dir.resolve("$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun corner(theme: String, size: String, fontScale: Float, density: Int) {
        setSystem(fontScale, density)
        val url = server.url("/").toString().trimEnd('/')
        seed(theme, url)
        launch().use {
            openNewChat()
            waitText("What are we working on?")
            backToChats()
            clickTab("Live")
            waitDesc("Voice: Talk anytime, model Talk 2B")
            waitText("LISTENING")
            shot("android-live-probed-$theme-$size")
            clickDesc("Voice: Talk anytime, model Talk 2B")
            waitText("Checked by Caboose")
            shot("android-info-probed-$theme-$size")
            ctx.stopService(Intent(ctx, LiveService::class.java))
        }
    }

    @Test fun lightNormal() = corner("light", "normal", 1f, 420)
    @Test fun darkNormal() = corner("dark", "normal", 1f, 420)
    @Test fun lightLargest() = corner("light", "largest", 2f, 630)
    @Test fun darkLargest() = corner("dark", "largest", 2f, 630)
}
