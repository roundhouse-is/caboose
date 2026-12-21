package app.caboose.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.LiveService
import app.caboose.MainActivity
import app.caboose.agent.Catalog
import app.caboose.net.parseList
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.speech.PhoneEar
import app.caboose.speech.PhoneVoice
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The words and buttons when the phone's hearing is not there yet, fails to start, or cannot fit on this phone. */
class EarStatesUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val server = MockWebServer()
    private var current: ActivityScenario<MainActivity>? = null
    private val models = """{"object":"list","data":[
        {"id":"chat-a","type":"chat","modalities":{"input":["text"],"output":["text"]}},
        {"id":"codex-r","type":"chat","modalities":{"input":["text"],"output":["text"]},"api":{"responses":{}}}
    ]}"""
    private val words = "How long is the platform?"

    @Before fun up() {
        shell("pm grant ${ctx.packageName} ${Manifest.permission.RECORD_AUDIO}")
        PhoneVoice.attach(ctx)
        runBlocking { PhoneVoice.look().join() }
        PhoneEar.dir(ctx).deleteRecursively()
        ctx.getSharedPreferences("phone_ear", Context.MODE_PRIVATE).edit().clear().commit()
        runBlocking { AppDb.get(app).dao().let { it.clearMessages(); it.clearConversations() } }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path.orEmpty().substringBefore('?')) {
                "/v1/models" -> MockResponse().setResponseCode(200).setBody(models)
                "/m/words.txt" -> MockResponse().setResponseCode(200).setBody(words)
                else -> MockResponse().setResponseCode(404).setBody("{}")
            }
        }
        server.start()
    }

    @After fun down() {
        current?.close(); current = null
        ctx.stopService(Intent(ctx, LiveService::class.java))
        server.close()
        PhoneEar.hold(false)
        runBlocking { AppDb.get(app).dao().let { it.clearMessages(); it.clearConversations() } }
    }

    private fun shell(cmd: String) {
        val p = inst.uiAutomation.executeShellCommand(cmd)
        ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes() }
    }

    private fun seed(url: String) {
        val list = parseList(models)!!.copy(url = url, at = System.currentTimeMillis())
        Catalog.put(ModelServer.FIRST, list, keep = false)
        Prefs.get(ctx).update {
            Settings(
                servers = listOf(ModelServer(ModelServer.FIRST, url, "Local")),
                jobs = mapOf(ModelJob.Chat to JobPick("", "codex-r")),
                onboarded = true, restored = false, connectedLine = false, theme = "light",
                autoMode = false, memOn = false, instructions = "",
            )
        }
        GatewayLink.all.value = emptyMap(); GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
    }

    private fun waitFor(what: String, timeout: Long = 30_000, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return
            SystemClock.sleep(50)
        }
        error("Timed out waiting for $what")
    }

    private fun texts(text: String, substring: Boolean = false) = rule.onAllNodesWithText(text, substring = substring, ignoreCase = true)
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
    private fun waitText(text: String, substring: Boolean = false, timeout: Long = 30_000) = waitFor("text $text", timeout) { texts(text, substring).fetchSemanticsNodes().isNotEmpty() }
    private fun waitNoText(text: String, substring: Boolean = false, timeout: Long = 10_000) = waitFor("no text $text", timeout) { texts(text, substring).fetchSemanticsNodes().isEmpty() }
    private fun waitDesc(desc: String, timeout: Long = 30_000) = waitFor("description $desc", timeout) { rule.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty() }
    private fun tab(label: String) = rule.onAllNodes(SemanticsMatcher("tab $label") { n ->
        n.config.getOrNull(SemanticsProperties.Role) == Role.Tab && n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == label }
    })

    private fun launch(url: String, vararg extras: Pair<String, String>) {
        val intent = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        extras.forEach { (k, v) -> intent.putExtra(k, v) }
        current = ActivityScenario.launch(intent)
        waitFor("window") {
            var on = false
            runCatching { current?.onActivity { a -> on = a.hasWindowFocus() && a.window.decorView.isShown } }
            on
        }
    }

    @Test fun theDownloadIsOfferedBeforeTheEarIsLoaded() {
        val url = server.url("/").toString().trimEnd('/')
        seed(url)
        launch(url, "ear_fit" to "ok", "ear_url" to "$url/m/")
        openNewChat()
        waitDesc("Dictate")
        backToChats()
        waitFor("Live tab") { tab("Live").fetchSemanticsNodes().isNotEmpty() }
        tab("Live").onFirst().performClick()
        waitText("How should Caboose listen?")
        waitText("Download 672 MB")
        assertTrue(texts("Add a voice service").fetchSemanticsNodes().isNotEmpty())
        waitNoText("Start talking")
    }

    @Test fun aDownloadThatCannotStartOffersDeleteNotAnotherDownload() {
        val url = server.url("/").toString().trimEnd('/')
        seed(url)
        launch(url, "ear_fit" to "ok", "ear_url" to "$url/m/", "ear_fail_start" to "true")
        waitFor("Live tab") { tab("Live").fetchSemanticsNodes().isNotEmpty() }
        tab("Live").onFirst().performClick()
        waitText("Download 672 MB")
        texts("Download 672 MB").onFirst().performClick()
        waitText("This phone could not listen. Delete the download and download it again.", timeout = 30_000)
        waitText("Delete download")
        waitNoText("Download 672 MB")
        waitNoText("Start talking")
    }

    @Test fun belowTheMemoryLimitNothingIsOfferedAndTheWordsSayWhatToDo() {
        val url = server.url("/").toString().trimEnd('/')
        seed(url)
        launch(url, "ear_fit" to "memory", "system_ear_none" to "true")
        openNewChat()
        waitText("What are we working on?")
        assertTrue("the microphone is hidden when nothing can hear", rule.onAllNodesWithContentDescription("Dictate").fetchSemanticsNodes().isEmpty())
        backToChats()
        assertTrue("Live is hidden when nothing can hear", tab("Live").fetchSemanticsNodes().isEmpty())
        rule.onAllNodesWithContentDescription("Settings").onFirst().performClick()
        waitText("SETTINGS")
        waitText("Voice")
        texts("Voice").onFirst().performClick()
        waitText("Who listens")
        texts("Who listens").onFirst().performScrollTo()
        waitText("This phone has too little memory to listen by itself. That needs 6 GB. Use a server that can listen.")
    }
}
