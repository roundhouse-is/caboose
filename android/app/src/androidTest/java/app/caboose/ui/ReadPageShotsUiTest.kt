package app.caboose.ui

import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.PageReading
import app.caboose.agent.ReadOut
import app.caboose.agent.SavedList
import app.caboose.agent.ToolStep
import app.caboose.agent.Web
import app.caboose.net.RhModel
import app.caboose.audio.AudioStore
import app.caboose.browser.ReadPageCard
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Shots of a page read aloud in the chat, of a failed page read card, of Make it again after the page now fails, and of the approval card naming two tools. Invented data. */
class ReadPageShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val harbor = "https://example.org/harbour"
    private val signin = "https://example.org/signin"
    private var host: View? = null

    @After fun tidy() {
        runBlocking {
            fontScale(1f)
            AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() }
            File(ctx.filesDir, "read-page-harbour.wav").delete()
        }
    }

    private fun fontScale(value: Float) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $value")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - value) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "font_scale $value" }; SystemClock.sleep(40) }
    }

    private fun awaitDrawn(name: String) {
        val view = checkNotNull(host) { "shot $name: no compose host view" }
        val end = SystemClock.uptimeMillis() + 10_000
        var focused = false
        var why = ""
        while (!focused) {
            inst.runOnMainSync {
                focused = view.isAttachedToWindow && view.windowVisibility == View.VISIBLE && view.hasWindowFocus()
                why = "attached=${view.isAttachedToWindow} visibility=${view.windowVisibility} focus=${view.hasWindowFocus()} shown=${view.isShown} rootFocus=${view.rootView.hasWindowFocus()}"
            }
            if (focused) break
            check(SystemClock.uptimeMillis() < end) { "shot $name: window did not take focus ($why)" }
            SystemClock.sleep(20)
        }
        val drawn = CountDownLatch(1)
        val committed = CountDownLatch(1)
        val listener = ViewTreeObserver.OnDrawListener { drawn.countDown() }
        val commit = Runnable { committed.countDown() }
        val observed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        inst.runOnMainSync {
            view.viewTreeObserver.addOnDrawListener(listener)
            if (observed) view.viewTreeObserver.registerFrameCommitCallback(commit)
            view.invalidate()
        }
        try {
            check(drawn.await(10, TimeUnit.SECONDS)) { "shot $name: no drawn frame" }
            if (observed) {
                check(committed.await(10, TimeUnit.SECONDS)) { "shot $name: drawn frame was not presented" }
            } else {
                val presented = CountDownLatch(1)
                inst.runOnMainSync {
                    Choreographer.getInstance().postFrameCallback {
                        Choreographer.getInstance().postFrameCallback { presented.countDown() }
                    }
                }
                check(presented.await(10, TimeUnit.SECONDS)) { "shot $name: no presented frame" }
            }
        } finally {
            inst.runOnMainSync {
                runCatching { view.viewTreeObserver.removeOnDrawListener(listener) }
                if (observed) runCatching { view.viewTreeObserver.unregisterFrameCommitCallback(commit) }
            }
        }
        inst.waitForIdleSync()
    }

    private fun statusBarHeight(): Int {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        awaitDrawn(name)
        val b = inst.uiAutomation.takeScreenshot()
        val top = statusBarHeight().coerceIn(0, b.height - 1)
        val first = b.getPixel(0, top)
        var varied = false
        for (y in top until b.height) {
            for (x in 0 until b.width) if (b.getPixel(x, y) != first) { varied = true; break }
            if (varied) break
        }
        check(varied) { "shot $name is one flat colour below the status bar" }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private class FailingPageHost(override val settings: app.caboose.data.Settings) : PageReading.Host {
        override suspend fun look(model: String, system: String, user: String, jpeg: ByteArray): String = ""
        override suspend fun image(url: String): ByteArray? = null
        override suspend fun phone(url: String) = Web.Page(url, "Sign in", "Welcome back\nSign in to read the harbour letter.", emptyList(), false, form = true)
        override suspend fun browser(url: String): app.caboose.agent.BrowserOutcome = app.caboose.agent.BrowserOutcome.Nothing
        override fun isPublic(url: String): Boolean = false
        override suspend fun article(url: String, title: String, text: String): Boolean = false
    }

    private fun seed(theme: String, mode: String) = runBlocking {
        val now = System.currentTimeMillis()
        AppDb.get(app).dao().let { d ->
            d.clearMessages(); d.clearConversations()
            d.upsert(Conversation(CHAT, when (mode) { "player" -> "Harbour news"; "always" -> "Read the harbour page"; else -> "Sign in page" }, now - 60_000, now))
            when (mode) {
                "always" -> d.insert(Message(conversationId = CHAT, role = "user", content = "Read me $harbor", createdAt = now - 50_000))
                "player" -> {
                    val wav = File(ctx.filesDir, "read-page-harbour.wav")
                    wav.writeBytes(AudioStore.wav(ByteArray(16_000 * 2 * 3), 16_000))
                    d.insert(Message(conversationId = CHAT, role = "user", content = "Read me $harbor", createdAt = now - 50_000))
                    d.insert(Message(conversationId = CHAT, role = "assistant", content = "Harbour news", createdAt = now - 40_000,
                        kind = "audio", mediaPath = wav.absolutePath, made = ReadOut.note(ReadOut.Source.Page(harbor))))
                    d.insert(Message(conversationId = CHAT, role = "assistant", content = "Playing the article.", createdAt = now - 30_000))
                }
                "again" -> {
                    d.insert(Message(conversationId = CHAT, role = "user", content = "Read me $harbor", createdAt = now - 50_000))
                    d.insert(Message(conversationId = CHAT, role = "assistant", content = "Harbour news", createdAt = now - 40_000,
                        kind = "audio", mediaPath = "/no/such/read-page.wav", made = ReadOut.note(ReadOut.Source.Page(harbor))))
                }
                else -> {
                    d.insert(Message(conversationId = CHAT, role = "user", content = "Read me $signin", createdAt = now - 50_000))
                    val step = ToolStep("read-1", "read.out", """{"source":"$signin"}""", status = "failed", ms = 520,
                        result = "Error: Could not read this page. The page had words, but they did not look like its main content.",
                        readPage = ReadPageCard.failed(signin, detail = "The page had words, but they did not look like its main content."))
                    d.insert(Message(conversationId = CHAT, role = "assistant", content = "I could not read that page.", createdAt = now - 40_000, toolJson = SavedSteps.encode(listOf(step))))
                }
            }
        }
    }

    private fun awaitTitle() {
        page.waitUntil(10_000) { page.onAllNodesWithText("New chat").fetchSemanticsNodes().isEmpty() }
    }

    private fun render(theme: String, scale: Float, tag: String, mode: String) {
        val oldPrefs = Prefs.get(app).value
        val oldList = Catalog.lists.value[ModelServer.FIRST]
        val oldHost = PageReading.host
        val oldLink = GatewayLink.all.value[ModelServer.FIRST]
        try {
            fontScale(scale)
            seed(theme, mode)
            val server = ModelServer(ModelServer.FIRST, "", "Roundhouse")
            Catalog.put(ModelServer.FIRST, SavedList(listOf(RhModel("chat", "text", "Chat", alias = false, tools = true), RhModel("speaks", "speech", "Speaks", alias = false, tools = false)), state = ListState.Full), keep = false)
            Prefs.get(app).update {
                it.copy(servers = listOf(server), jobs = mapOf(ModelJob.Chat to JobPick("", "chat"), ModelJob.Tts to JobPick("", "speaks")), ttsVoice = if (mode == "again") "v" else it.ttsVoice, theme = theme, onboarded = true, connectedLine = false)
                    .choose(ModelJob.Chat, "chat").choose(ModelJob.Tts, "speaks")
            }
            GatewayLink.forget(ModelServer.FIRST)
            if (mode == "again") PageReading.host = FailingPageHost(Prefs.get(app).value)
            lateinit var vmApp: AppVm
            lateinit var vmChat: ChatVm
            page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
            page.setContent {
                host = LocalView.current
                CabooseTheme(theme) { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } }
            }
            page.runOnIdle { vmChat.open(CHAT) }
            if (mode == "always") page.runOnIdle {
                val step = ToolStep("read-1", "read.out", """{"source":"$harbor"}""", status = "waiting", risk = "read")
                vmChat.turn.value.live.value = LiveTurn(steps = listOf(step), gate = GateReq(step, "Read the harbour page aloud?\nThe ferry timetable at example.org, read out in full.", CompletableDeferred(), tool = "read_out", saves = listOf("read_out", "web_fetch")))
            }
            when (mode) {
                "always" -> {
                    val label = "Always for Read out a page or file and Read a web page"
                    page.waitUntil(10_000) { page.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty() }
                    page.onAllNodesWithText(label, substring = true)[0].performScrollTo()
                    awaitTitle()
                    shot("android-always-two-tools-$tag")
                }
                "player" -> {
                    page.waitUntil(10_000) { page.onAllNodesWithText("Harbour news", substring = true).fetchSemanticsNodes().isNotEmpty() }
                    runCatching { page.onNodeWithText("Harbour news", substring = true).performScrollTo() }
                    awaitTitle()
                    shot("android-player-$tag")
                }
                "again" -> {
                    page.waitUntil(10_000) { page.onAllNodesWithText("Make it again").fetchSemanticsNodes().isNotEmpty() }
                    page.onAllNodesWithText("Make it again")[0].performScrollTo().performClick()
                    page.waitUntil(10_000) { page.onAllNodesWithText("holds only a form", substring = true).fetchSemanticsNodes().isNotEmpty() }
                    awaitTitle()
                    shot("android-make-again-$tag")
                }
                else -> {
                    page.waitUntil(10_000) { page.onAllNodesWithText("Open in browser", substring = true).fetchSemanticsNodes().isNotEmpty() }
                    page.onAllNodesWithText("Open in browser", substring = true)[0].performScrollTo()
                    awaitTitle()
                    shot("android-could-not-$tag")
                }
            }
        } finally {
            PageReading.host = oldHost
            oldLink?.let { GatewayLink.set(ModelServer.FIRST, it.link, it.note) } ?: GatewayLink.forget(ModelServer.FIRST)
            Prefs.get(app).update { oldPrefs }
            oldList?.let { Catalog.put(ModelServer.FIRST, it, keep = false) } ?: Catalog.forget(ModelServer.FIRST)
        }
    }

    @Test fun playerNormalLight() { if (shots) render("light", 1f, "normal-light", "player") }
    @Test fun playerNormalDark() { if (shots) render("dark", 1f, "normal-dark", "player") }
    @Test fun playerLargestLight() { if (shots) render("light", 2f, "largest-light", "player") }
    @Test fun playerLargestDark() { if (shots) render("dark", 2f, "largest-dark", "player") }
    @Test fun failedNormalLight() { if (shots) render("light", 1f, "normal-light", "failed") }
    @Test fun failedNormalDark() { if (shots) render("dark", 1f, "normal-dark", "failed") }
    @Test fun failedLargestLight() { if (shots) render("light", 2f, "largest-light", "failed") }
    @Test fun failedLargestDark() { if (shots) render("dark", 2f, "largest-dark", "failed") }
    @Test fun makeAgainNormalLight() { if (shots) render("light", 1f, "normal-light", "again") }
    @Test fun makeAgainNormalDark() { if (shots) render("dark", 1f, "normal-dark", "again") }
    @Test fun makeAgainLargestLight() { if (shots) render("light", 2f, "largest-light", "again") }
    @Test fun makeAgainLargestDark() { if (shots) render("dark", 2f, "largest-dark", "again") }
    @Test fun alwaysNormalLight() { if (shots) render("light", 1f, "normal-light", "always") }
    @Test fun alwaysNormalDark() { if (shots) render("dark", 1f, "normal-dark", "always") }
    @Test fun alwaysLargestLight() { if (shots) render("light", 2f, "largest-light", "always") }
    @Test fun alwaysLargestDark() { if (shots) render("dark", 2f, "largest-dark", "always") }

    private companion object { const val CHAT = "read-page-shots" }
}
