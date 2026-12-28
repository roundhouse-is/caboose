package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.agent.Fault
import app.caboose.agent.ImageChange
import app.caboose.agent.Made
import app.caboose.agent.SavedList
import app.caboose.agent.Used
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.net.NoSeveral
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** The names under several pictures for one change, with invented pictures: those in the folder `pictures` of the app's files, or plain shapes. */
class SeveralPicturesUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private lateinit var chat: ChatVm; private lateinit var before: app.caboose.data.Settings
    private val made = "Image of this chat: Two people on a park bench"; private val words = "Put this face on the woman on the left"

    private fun picture(name: String, color: Int): String {
        File(ctx.getExternalFilesDir(null), "pictures/$name.png").takeIf { it.exists() }?.let { return it.path }
        val b = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888); Canvas(b).run { drawColor(color); drawCircle(300f, 200f, 100f, android.graphics.Paint().apply { this.color = Color.WHITE }) }
        return File(ctx.cacheDir, "$name.png").apply { outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }.path
    }
    @Before fun begin(): Unit = runBlocking {
        Locale.setDefault(Locale.US); before = Prefs.get(ctx).value; clean()
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat"), ModelJob.Images to JobPick("", "flux")), onboarded = true, connectedLine = false, autoMode = false) }
    }
    @After fun end() { scale(1f); runBlocking { clean() }; Prefs.get(ctx).update { before }; Catalog.forget(ModelServer.FIRST) }
    private suspend fun clean() = AppDb.get(ctx).dao().run { clearMessages(); clearConversations() }
    private fun scale(v: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return; SystemClock.sleep(40) }
        error("font_scale $v did not come")
    }
    private fun open(size: Float, theme: String = "light") {
        scale(size); lateinit var app: AppVm
        page.runOnUiThread { app = AppVm(ctx.applicationContext as Application).withPage(); chat = ChatVm(ctx.applicationContext as Application, SavedStateHandle()).withPage(); page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { ChatScreen(chat, app, onLibrary = {}) } }
    }
    /** `roles`, `many` and `one` have the photo in the text box, `result` and `refused` are sent. */
    private fun state(mode: String) {
        val sent = mode == "result" || mode == "refused"; val id = "c-$mode"; val photo = picture("photo", Color.rgb(48, 176, 199))
        runBlocking {
            AppDb.get(ctx).dao().run {
                upsert(Conversation(id, "Park bench", 1, 1)); insert(Message(conversationId = id, role = "user", content = "Two people on a park bench", createdAt = 1, mediaPath = "mode:image:1"))
                val bench = insert(Message(conversationId = id, role = "assistant", content = "Two people on a park bench", createdAt = 2, kind = "image", mediaPath = picture("made", Color.rgb(255, 149, 0)), model = "flux", made = ImageChange.encode(Made(42))))
                if (sent) {
                    val p = insert(Message(conversationId = id, role = "user", content = "", createdAt = 3, kind = "image", mediaPath = photo))
                    insert(Message(conversationId = id, role = "user", content = words, createdAt = 3, mediaPath = "mode:image:1:$bench:-:1"))
                    if (mode == "refused") insert(Fault.row(id, NoSeveral(2, "the photo"), false).copy(createdAt = 4))
                    else insert(Message(conversationId = id, role = "assistant", content = "Two people on a park bench", createdAt = 4, kind = "image", mediaPath = picture("result", Color.rgb(52, 199, 89)), model = "image-edit", made = ImageChange.encode(Made(42, Made.EDITED, bench, words = words, with = listOf(Used(p, photo = true))))))
                }
            }
        }
        Catalog.put(ModelServer.FIRST, SavedList(listOf(RhModel("chat", "text", "chat", true, vision = true)) + (if (mode == "one") listOf("flux") else listOf("flux", "image-edit")).map { RhModel(it, "image_generation", it, true, vision = true) }, url = "http://127.0.0.1:1", roundhouse = true), keep = false)
        GatewayLink.all.value = emptyMap(); GatewayLink.set(ModelServer.FIRST, Link.Ok, "3 models")
        // One change at a time: the test clock runs what follows a change at once, also in the middle of a layout, which the thread cannot take.
        page.runOnIdle { chat.attached.value = emptyList(); chat.draft.value = ""; chat.mode.value = "Text" }; page.waitForIdle()
        page.runOnIdle { chat.open(id) }
        page.waitUntil("the chat is there", 10_000) { chat.convId.value == id && chat.messages.value.isNotEmpty() }
        page.runOnIdle { chat.draft.value = if (sent) "" else words; chat.attached.value = if (sent) emptyList() else List(if (mode == "many") 3 else 1) { Attachment.Image(Uri.fromFile(File(photo)), "photo.png") }; chat.mode.value = if (sent) "Text" else "Image" }
        val there = when (mode) { "result" -> hasText("Edited from the earlier image, with your photo"); "refused" -> hasText("Change it without the photo"); "many" -> hasContentDescription("Your photo 1"); else -> hasContentDescription("Your photo") }
        page.waitUntil("$mode is there", 10_000) { page.onAllNodes(there).fetchSemanticsNodes().isNotEmpty() }; page.waitForIdle()
    }
    private fun names(a: String, b: String) {
        page.waitUntil("$a and $b", 10_000) { listOf(made, "Your photo").map { page.onAllNodes(hasContentDescription(it) and hasClickAction()).fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.StateDescription) } == listOf(a, b) }
        assertEquals(listOf(a == "Is changed", b == "Is changed"), listOf(made, "Your photo").map { page.onNode(hasContentDescription(it) and hasClickAction()).fetchSemanticsNode().config[SemanticsProperties.Selected] })
    }
    private fun tap(name: String) { page.onNode(hasContentDescription(name) and hasClickAction()).performClick(); page.waitForIdle() }
    private fun turn(size: Float) {
        open(size); state("roles"); names("Is changed", "Is used")
        tap("Your photo"); names("Is used", "Is changed"); tap(made); names("Is changed", "Is used")
        for (name in listOf("Do not use this image", "Remove photo")) page.onNode(hasContentDescription(name)).getUnclippedBoundsInRoot().let { assertTrue("$name is $it", it.right - it.left >= 47.9.dp && it.bottom - it.top >= 47.9.dp) }
        tap("Remove photo"); page.waitUntil("with one picture all is as before", 10_000) { page.onAllNodes(hasContentDescription("Do not change this image")).fetchSemanticsNodes().isNotEmpty() && chat.attached.value.isEmpty() }
    }
    @Test fun oneTapTurnsThemRound() = turn(1f)
    @Test fun oneTapTurnsThemRoundAtTheLargestText() = turn(2f)
    @Test fun aModelWithOnePictureSaysSo() {
        open(1f); state("one"); names("Is changed", "Not used"); assertTrue(page.onAllNodesWithText("This model works with one picture. Tap the one to change.").fetchSemanticsNodes().isNotEmpty())
        tap("Do not use this image"); page.waitUntil("the photo alone", 10_000) { page.onAllNodesWithText("Your photo is changed as you ask.").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun shots(theme: String, size: Float) {
        open(size, theme)
        for (mode in listOf("roles", "many", "one", "result", "refused")) {
            state(mode); SystemClock.sleep(2_000)
            if (mode == "result" || mode == "refused") repeat(3) { page.onRoot().performTouchInput { swipeUp() }; page.waitForIdle() }
            runCatching { inst.uiAutomation.waitForIdle(400, 5_000) }; SystemClock.sleep(2_000); page.waitForIdle()
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$mode-$theme-${if (size > 1f) "largest" else "normal"}.png").outputStream().use { inst.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    @Test fun shotsLight() = shots("light", 1f)
    @Test fun shotsDarkLargest() = shots("dark", 2f)
}
