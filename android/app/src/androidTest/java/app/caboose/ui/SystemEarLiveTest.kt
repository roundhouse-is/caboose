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
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.LiveService
import app.caboose.DoorBuild
import app.caboose.MainActivity
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.audio.pcmToWav
import app.caboose.data.AppDb
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.RhModel
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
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

/**
 * Live on a chat-only fake server where Parakeet does not fit and the phone's own recognizer is faked. Also the four screenshot corners
 * of Live and the hearing settings, saved with the `shots` instrumentation argument.
 */
class SystemEarLiveTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val server = MockWebServer()
    private val chats = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val transcriptions = AtomicInteger()
    private val modelsJson = """{"data":[{"id":"auto","architecture":{"output_modalities":["text"]}}]}"""
    private val words = "How long is the platform?"
    private lateinit var url: String
    private lateinit var savedPrefs: Settings
    private var savedList: SavedList? = null
    @Volatile private var current: ActivityScenario<MainActivity>? = null

    @Before fun up() {
        savedPrefs = Prefs.get(ctx).value
        savedList = Catalog.lists.value[ModelServer.FIRST]
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path?.substringBefore('?').orEmpty()
                return when (path) {
                    "/v1/models" -> MockResponse().setHeader("Content-Type", "application/json").setBody(modelsJson)
                    "/v1/chat/completions" -> {
                        chats += request.body.readUtf8()
                        val answer = "It leaves at 14:05."
                        val chunk = """{"model":"stand-in","choices":[{"index":0,"delta":{"content":"$answer"}}]}"""
                        val end = """{"model":"stand-in","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}"""
                        MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: $chunk\n\ndata: $end\n\ndata: [DONE]\n\n")
                    }
                    "/v1/audio/transcriptions" -> { transcriptions.incrementAndGet(); MockResponse().setResponseCode(404) }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            override fun peek() = MockResponse().setResponseCode(500).setBody("No answer.")
        }
        server.start()
        url = server.url("/").toString().trimEnd('/')
        runCatching { shell("pm grant ${ctx.packageName} ${Manifest.permission.RECORD_AUDIO}") }
        runCatching { shell("wm dismiss-keyguard") }
        val pcm = ByteArray(16_000 * 2) { i -> if (i % 2 == 0) 0 else 0x40 }
        File(ctx.filesDir, "ear-live.wav").writeBytes(pcmToWav(pcm, 16_000))
    }

    @After fun down() {
        ctx.stopService(Intent(ctx, LiveService::class.java))
        runCatching { current?.close() }
        runCatching { setSystem(1f, 420, false) }
        server.shutdown()
        Prefs.get(ctx).update { savedPrefs }
        savedList?.let { Catalog.put(ModelServer.FIRST, it, keep = false) } ?: Catalog.forget(ModelServer.FIRST)
    }

    private fun shell(cmd: String): String {
        val p = inst.uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun setSystem(fontScale: Float, density: Int, animationsOff: Boolean) {
        shell("settings put system font_scale $fontScale")
        if (density == 420) shell("wm density reset") else shell("wm density $density")
        shell("settings put global animator_duration_scale ${if (animationsOff) 0 else 1}")
        shell("settings put global window_animation_scale ${if (animationsOff) 0 else 1}")
        shell("settings put global transition_animation_scale ${if (animationsOff) 0 else 1}")
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            val c = ctx.resources.configuration
            if (c.densityDpi == density && abs(c.fontScale - fontScale) < 0.05f) return
            SystemClock.sleep(40)
        }
    }

    private fun seed(theme: String) {
        runBlocking { AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() } }
        val s = ModelServer(ModelServer.FIRST, url, "Roundhouse")
        Prefs.get(ctx).update { Settings(theme = theme, onboarded = true, servers = listOf(s)) }
        Catalog.forget(ModelServer.FIRST)
        val list = SavedList(models = listOf(RhModel("auto", "text", "auto", false, tools = true)), state = ListState.Full, url = url)
        Catalog.put(ModelServer.FIRST, list, keep = false)
        GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model")
    }

    private fun launch(vararg extras: Pair<String, String>): ActivityScenario<MainActivity> {
        val i = Intent().setClassName(ctx, DoorBuild.DOOR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        extras.forEach { (k, v) -> i.putExtra(k, v) }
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
    private fun waitText(text: String, substring: Boolean = false, timeout: Long = 15_000) =
        rule.waitUntil(timeout) { rule.onAllNodesWithText(text, substring = substring, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }

    private fun tabNodes(label: String) = rule.onAllNodes(SemanticsMatcher("tab $label") { n ->
        val role = n.config.getOrNull(SemanticsProperties.Role)
        val desc = n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        role == Role.Tab && (desc == label || desc.startsWith("$label,") || desc.startsWith("$label "))
    })

    /** Settings is beside New chat on the chat list, or in its menu at large text. */
    private fun openSettings() {
        val menu = rule.onAllNodesWithContentDescription("More for Chats")
        rule.waitUntil(10_000) { menu.fetchSemanticsNodes().isNotEmpty() || rule.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty() }
        if (menu.fetchSemanticsNodes().isNotEmpty()) { menu.onFirst().performClick(); clickText("Settings") } else clickDesc("Settings")
    }

    private fun clickTab(label: String) {
        rule.waitUntil(10_000) { tabNodes(label).fetchSemanticsNodes().isNotEmpty() }
        tabNodes(label).onFirst().performClick(); rule.waitForIdle()
    }

    private fun clickDesc(desc: String, substring: Boolean = false) {
        rule.waitUntil(10_000) { rule.onAllNodes(hasContentDescription(desc, substring = substring)).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(hasContentDescription(desc, substring = substring)).onFirst().performClick(); rule.waitForIdle()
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
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun dragUp() {
        val nodes = rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes()
        if (nodes.isNotEmpty()) {
            val idx = nodes.indices.maxByOrNull { i -> val b = nodes[i].boundsInRoot; b.width * b.height }!!
            rule.onAllNodes(hasScrollAction())[idx].performTouchInput {
                swipe(androidx.compose.ui.geometry.Offset(centerX, height * 0.72f), androidx.compose.ui.geometry.Offset(centerX, height * 0.28f), durationMillis = 350)
            }
        }
        rule.waitForIdle()
    }

    @Test fun liveShowsAndHearsOnAChatOnlyServerWithTheSystemRecognizer() {
        seed("light")
        launch("ear_unfit" to "1", "system_ear_words" to words, "mic_wav" to "ear-live.wav").use {
            openNewChat()
            waitText("What are we working on?")
            backToChats()
            assertTrue("Live tab is shown", tabNodes("Live").fetchSemanticsNodes().isNotEmpty())
            clickTab("Live")
            waitText("Say something")
            waitText("Your phone's speech recognition (Google)", substring = true)
            rule.waitUntil(20_000) { chats.any { it.contains(words) } }
            waitText("It leaves at 14:05.", substring = true)
            assertEquals("the server's audio transcription is never called", 0, transcriptions.get())
            assertTrue("the chat request carried the system recognizer's words", chats.any { it.contains(words) })
        }
    }

    private fun corner(theme: String, size: String, fontScale: Float, density: Int) {
        setSystem(fontScale, density, true)
        seed(theme)
        launch("ear_unfit" to "1", "system_ear_words" to words).use {
            openNewChat()
            waitText("What are we working on?")
            backToChats()
            clickTab("Live")
            waitText("Your phone's speech recognition (Google)", substring = true)
            shot("android-live-$theme-$size")
            clickDesc("End live session")
            rule.waitForIdle()
            openSettings()
            waitText("SETTINGS", substring = true)
            clickText("Voice")
            waitText("WHO LISTENS", substring = true)
            rule.waitForIdle()
            val target = rule.onAllNodesWithText("Your voice goes to Google.", substring = true).onFirst()
            runCatching { target.performScrollTo() }
            rule.waitForIdle()
            if (size == "largest") { dragUp() }
            waitText("Your phone's speech recognition (Google)", substring = true)
            shot("android-hearing-$theme-$size")
        }
    }

    @Test fun lightNormal() = corner("light", "normal", 1f, 420)
    @Test fun darkNormal() = corner("dark", "normal", 1f, 420)
    @Test fun lightLargest() = corner("light", "largest", 2f, 630)
    @Test fun darkLargest() = corner("dark", "largest", 2f, 630)
}
