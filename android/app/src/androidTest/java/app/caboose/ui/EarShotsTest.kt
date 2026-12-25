package app.caboose.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Choreographer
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
import app.caboose.DoorBuild
import app.caboose.MainActivity
import app.caboose.agent.Catalog
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.parseList
import app.caboose.speech.PhoneEar
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Pictures of the hearing states on a server that only chats, light and dark, normal and largest text. */
class EarShotsTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val server = MockWebServer()
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val models = """{"object":"list","data":[
        {"id":"chat-a","type":"chat","modalities":{"input":["text"],"output":["text"]}},
        {"id":"codex-r","type":"chat","modalities":{"input":["text"],"output":["text"]},"api":{"responses":{}}}
    ]}"""
    private val words = "How long is the platform?"
    private var current: ActivityScenario<MainActivity>? = null

    @Before fun up() {
        shell("pm grant ${ctx.packageName} ${Manifest.permission.RECORD_AUDIO}")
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
        close()
        server.close()
        ctx.stopService(Intent(ctx, LiveService::class.java))
        PhoneEar.hold(false)
        runCatching { setSystem(1f, 420) }
    }

    private fun shell(cmd: String): String {
        val p = inst.uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun setSystem(fontScale: Float, density: Int) {
        shell("settings put system font_scale $fontScale")
        if (density == 420) shell("wm density reset") else shell("wm density $density")
        waitFor("display $density/$fontScale") {
            val c = ctx.resources.configuration
            c.densityDpi == density && abs(c.fontScale - fontScale) < 0.05f
        }
    }

    private fun waitFor(what: String, timeout: Long = 30_000, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return
            SystemClock.sleep(40)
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
    private fun waitDesc(desc: String, timeout: Long = 30_000) = waitFor("description $desc", timeout) { rule.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty() }
    private fun tab(label: String) = rule.onAllNodes(SemanticsMatcher("tab $label") { n ->
        n.config.getOrNull(SemanticsProperties.Role) == Role.Tab && n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == label }
    })

    private fun close() { current?.close(); current = null }
    private fun cleanEar() {
        PhoneEar.dir(ctx).deleteRecursively()
        ctx.getSharedPreferences("phone_ear", Context.MODE_PRIVATE).edit().clear().commit()
    }
    private fun seed(theme: String, url: String) {
        runBlocking { AppDb.get(app).dao().let { it.clearMessages(); it.clearConversations() } }
        val list = parseList(models)!!.copy(url = url, at = System.currentTimeMillis())
        Catalog.put(ModelServer.FIRST, list, keep = false)
        Prefs.get(ctx).update {
            Settings(
                servers = listOf(ModelServer(ModelServer.FIRST, url, "Local")),
                jobs = mapOf(ModelJob.Chat to JobPick("", "codex-r")),
                onboarded = true, restored = false, connectedLine = false, theme = theme,
                autoMode = false, memOn = false, instructions = "",
            )
        }
        GatewayLink.all.value = emptyMap(); GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
    }
    private fun launch(url: String, vararg extras: Pair<String, String>) {
        val intent = Intent().setClassName(ctx, DoorBuild.DOOR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        extras.forEach { (k, v) -> intent.putExtra(k, v) }
        current = ActivityScenario.launch(intent)
        waitFor("window") {
            var on = false
            runCatching { current?.onActivity { a -> on = a.hasWindowFocus() && a.window.decorView.isShown } }
            on
        }
    }

    private fun awaitFrame() {
        val latch = CountDownLatch(1)
        val s = current ?: return
        runCatching { s.onActivity {
            Choreographer.getInstance().postFrameCallback {
                Choreographer.getInstance().postFrameCallback { latch.countDown() }
            }
        } }
        latch.await(5, TimeUnit.SECONDS)
    }

    private fun shot(name: String) {
        if (!shots) return
        rule.waitForIdle(); awaitFrame()
        runCatching { inst.waitForIdleSync() }
        var b = inst.uiAutomation.takeScreenshot()
        var stable = 0
        val end = SystemClock.uptimeMillis() + 5_000
        while (stable < 3 && SystemClock.uptimeMillis() < end) {
            SystemClock.sleep(90)
            val next = inst.uiAutomation.takeScreenshot()
            if (next.sameAs(b)) stable++ else stable = 0
            b = next
        }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }
            .resolve("$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, size: String, fontScale: Float, density: Int) {
        val tag = "$theme-$size"
        setSystem(fontScale, density)
        val url = server.url("/").toString().trimEnd('/')
        try {
            // Ear not downloaded yet: the download is offered, with the other way beside it.
            close(); cleanEar(); seed(theme, url)
            launch(url, "ear_fit" to "ok")
            openNewChat()
            waitDesc("Dictate")
            backToChats()
            waitFor("Live tab") { tab("Live").fetchSemanticsNodes().isNotEmpty() }
            tab("Live").onFirst().performClick()
            waitText("How should Caboose listen?")
            waitText("Download 672 MB")
            runCatching { texts("Download 672 MB").onFirst().performScrollTo() }
            shot("android-ear-offer-$tag")

            // The download completes and the model cannot start: delete, never another download that can only fail.
            close(); cleanEar(); seed(theme, url)
            launch(url, "ear_fit" to "ok", "ear_url" to "$url/m/", "ear_fail_start" to "true")
            waitFor("Live tab") { tab("Live").fetchSemanticsNodes().isNotEmpty() }
            tab("Live").onFirst().performClick()
            waitText("Download 672 MB")
            runCatching { texts("Download 672 MB").onFirst().performScrollTo() }
            texts("Download 672 MB").onFirst().performClick()
            waitText("This phone could not listen. Delete the download and download it again.")
            waitText("Delete download")
            runCatching { texts("This phone could not listen. Delete the download and download it again.").onFirst().performScrollTo() }
            shot("android-ear-failed-$tag")

            // Below the memory limit: Live and the microphone are hidden, and Voice says what to do.
            close(); cleanEar(); seed(theme, url)
            launch(url, "ear_fit" to "memory", "system_ear_none" to "true")
            openNewChat()
            waitText("What are we working on?")
            backToChats()
            // At large text Settings is in the list's menu too.
            rule.onAllNodesWithContentDescription("More for Chats").fetchSemanticsNodes().takeIf { it.isNotEmpty() }?.let {
                rule.onAllNodesWithContentDescription("More for Chats").onFirst().performClick()
                waitText("Settings")
                texts("Settings").onFirst().performClick()
            } ?: rule.onAllNodesWithContentDescription("Settings").onFirst().performClick()
            waitText("SETTINGS")
            waitText("Voice")
            texts("Voice").onFirst().performClick()
            waitText("Who listens")
            runCatching { texts("Who listens").onFirst().performScrollTo() }
            waitText("This phone has too little memory to listen by itself. That needs 6 GB. Use a server that can listen.")
            runCatching { texts("This phone has too little memory to listen by itself. That needs 6 GB. Use a server that can listen.").onFirst().performScrollTo() }
            shot("android-ear-unfit-$tag")
        } finally {
            close()
            ctx.stopService(Intent(ctx, LiveService::class.java))
        }
    }

    @Test fun lightNormal() = tour("light", "normal", 1f, 420)
    @Test fun darkNormal() = tour("dark", "normal", 1f, 420)
    @Test fun lightLargest() = tour("light", "largest", 2f, 630)
    @Test fun darkLargest() = tour("dark", "largest", 2f, 630)
}
