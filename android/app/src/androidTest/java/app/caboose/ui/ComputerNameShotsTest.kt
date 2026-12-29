package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.AnswerTag
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.computer.ComputerAsServer
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** A computer has the name that the person gave it wherever a model has its own. In a report it has none. All data is invented. */
class ComputerNameShotsTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val db get() = AppDb.get(ctx); private val now = System.currentTimeMillis(); private val id = "computer-c-1"
    private var theme by mutableStateOf("light"); private var at by mutableStateOf("chat")
    private val also = AnswerTag.also("answers", id)
    private val words = listOf(Message(conversationId = "name-1", role = "user", content = "Is it warm in Ostrelde?", createdAt = now),
        Message(conversationId = "name-1", role = "assistant", content = "Yes, 24 degrees.", createdAt = now + 1, mediaPath = AnswerTag.by("coder"), model = "coder"),
        Message(conversationId = "name-1", role = "assistant", content = "It is warm, and it stays dry.", createdAt = now + 2, mediaPath = also, model = "Home computer"))

    @Before fun begin() {
        clear(); Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Gateway"), ModelServer(id, ComputerAsServer.url("c-1"), "Home computer")), onboarded = true).choose(ModelJob.Chat, "answers", id) }
        Catalog.put(ModelServer.FIRST, SavedList(listOf(RhModel("coder", "text", "coder", false)), url = "http://127.0.0.1:1/"), keep = false)
        Catalog.put(id, SavedList(listOf(RhModel("answers", "text", "Home computer", true, vision = true)), roundhouse = false, ordered = true, url = ComputerAsServer.url("c-1")), keep = false)
        runBlocking { db.dao().upsert(Conversation("name-1", "The weather", now, now)); words.forEach { db.dao().insert(it) } }
    }
    @After fun end() { font(1f); clear(); Prefs.get(ctx).update { it.copy(servers = emptyList(), jobs = emptyMap()) } }
    private fun clear() = runBlocking { db.dao().let { it.clearMessages(); it.clearConversations() } }

    private fun font(size: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $size")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 15_000; while (abs(ctx.resources.configuration.fontScale - size) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "the text size did not come" }; SystemClock.sleep(40) }
    }
    /** The emulator draws the other theme a moment after the page has it. */
    private fun picture(name: String, theme: String) {
        val end = SystemClock.uptimeMillis() + 15_000
        while (true) {
            val b = inst.uiAutomation.takeScreenshot()
            if ((Color.red(b.getPixel(b.width / 2, b.height - 8)) > 120) == (theme == "light")) { File(ctx.getExternalFilesDir(null), "panel-shots").apply { mkdirs() }.resolve("$name-$theme.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; return }
            check(SystemClock.uptimeMillis() < end) { "$name did not turn $theme" }; SystemClock.sleep(40)
        }
    }

    @Test fun normal() { font(1f); named("normal") }
    @Test fun largest() { font(2f); named("largest") }
    private fun named(tag: String) {
        val app = ctx.applicationContext as Application; val chats = ChatVm(app, SavedStateHandle()).withPage(); val vm = AppVm(app).withPage(); chats.open("name-1")
        page.runOnUiThread { page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { Box(Modifier.fillMaxSize().background(C.bg)) {
            if (at == "report") Box(Modifier.safeDrawingPadding()) { ReportPage(words[2]) } else ChatScreen(chats, vm, onLibrary = {}, onTalk = {})
            if (at == "list") AskAnotherSheet(vm, AskAnother.Offer(words[1], false, setOf(JobPick(ModelServer.FIRST, "coder"))), "", 300, {}, {})
        } } }
        for ((name, says) in listOf("chat" to "Your next message goes to Home computer, as always.", "list" to "Home computer", "report" to Report.OWN)) {
            page.runOnIdle { at = name }
            page.waitUntil(name, 15_000) { listOf(ModelServer.FIRST, id).forEach { GatewayLink.set(it, Link.Ok) }; page.onAllNodesWithText(says, substring = true).fetchSemanticsNodes().isNotEmpty() }
            if (name == "report") page.onAllNodesWithText(says, substring = true).onLast().performScrollTo()
            page.onAllNodesWithText(says, substring = true).onLast().assertIsDisplayed()
            assertTrue(page.onAllNodes(hasText("answers")).fetchSemanticsNodes().isEmpty())
            if (name == "report") assertTrue(page.onAllNodes(hasText("Home computer", substring = true)).fetchSemanticsNodes().isEmpty())
            if (InstrumentationRegistry.getArguments().getString("shots") != null) for (t in listOf("light", "dark")) {
                page.runOnIdle { theme = t }; page.waitForIdle(); runCatching { inst.uiAutomation.waitForIdle(300, 3_000) }; picture("name-$name-$tag", t)
            }
        }
    }
}
