package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** A chat and a folder page that are longer than the screen, with the box at the foot. All of it is invented. */
abstract class ClearBoxPages {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    protected val inst = InstrumentationRegistry.getInstrumentation(); protected val ctx = inst.targetContext
    protected var theme by mutableStateOf("light"); private var folder = 0L; protected var keyboard = 0
    protected lateinit var chat: ChatVm

    @Before fun begin(): Unit = runBlocking {
        Locale.setDefault(Locale.US); shell("settings put secure high_text_contrast_enabled 0"); shell("settings put secure show_ime_with_hard_keyboard 1")
        AppDb.get(ctx).dao().let { d ->
            d.clearMessages(); d.clearConversations()
            d.upsert(Conversation("c1", "Packing for the coast", 1, 1))
            d.insert(Message(conversationId = "c1", role = "user", content = "What do I take for a week at the coast?", createdAt = 1))
            d.insert(Message(conversationId = "c1", role = "assistant", content = (1..14).joinToString("\n\n") { "Day $it: walk along the harbour wall, then lunch in the old town. Take a warm coat, the wind comes from the sea." }, createdAt = 2))
        }
        FolderDesk.dao(ctx).run {
            clear(); folder = insert(Folder(name = "Kitchen repair", state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE))
            insertEntries((1..24).map { n -> FolderEntry(folderId = folder, source = FolderEntry.SAID, kind = "event", words = "Step $n of the kitchen repair is done by the joiner", quote = "Step $n", at = 1_796_000_000_000 + n * 86_400_000L, fix = FolderEntry.MINE) })
        }
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), onboarded = true, connectedLine = false, autoMode = false) }
    }
    @After fun end() {
        shell("settings put secure high_text_contrast_enabled 0"); scale(1f)
        runBlocking { AppDb.get(ctx).dao().let { it.clearMessages(); it.clearConversations() }; FolderDesk.dao(ctx).clear() }
        Prefs.get(ctx).update { it.copy(servers = emptyList()) }
    }

    protected fun shell(line: String) { ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(line)).use { it.readBytes() } }
    protected fun scale(v: Float) {
        shell("settings put system font_scale $v")
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return; SystemClock.sleep(40) }
        error("font_scale $v did not come")
    }

    protected fun open(size: Float = 1f, onFolder: Boolean = false) {
        scale(size); lateinit var app: AppVm
        page.runOnUiThread { app = AppVm(ctx.applicationContext as Application).withPage(); chat = ChatVm(ctx.applicationContext as Application, SavedStateHandle()).withPage(); page.activity.enableEdgeToEdge() }
        page.setContent { CabooseTheme(theme) { keyboard = WindowInsets.ime.getBottom(LocalDensity.current); if (onFolder) FolderPage(folder, "", chat, app) {} else ChatScreen(chat, app, onLibrary = {}) } }
        if (!onFolder) page.runOnIdle { chat.open("c1"); chat.draft.value = ""; chat.attached.value = emptyList() }
        GatewayLink.all.value = emptyMap(); GatewayLink.set(ModelServer.FIRST, Link.Ok, "2 models")
        val there = if (onFolder) "Step 24" else "Day 14"
        page.waitUntil("the page is there", 10_000) { page.onAllNodes(hasContentDescription("Message")).fetchSemanticsNodes().isNotEmpty() && page.onAllNodesWithText(if (onFolder) "Step" else there, substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.waitForIdle()
    }

    /** The box, from the button or the field at its top: both stand 2 dp under its edge. */
    protected fun boxTop(onFolder: Boolean = false) = with(page.density) { (page.onAllNodes(hasContentDescription(if (onFolder) "Message" else "Add")).onFirst().getUnclippedBoundsInRoot().top - 2.dp).toPx() }
    protected fun by(px: Float) { page.onAllNodes(hasScrollAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, px) }; page.waitForIdle() }
    protected fun field() = page.onAllNodes(hasSetTextAction()).onLast()
    protected fun type(words: String) {
        field().performClick(); field().performTextInput(words)
        page.waitUntil("the keyboard is up", 15_000) { page.runOnIdle { keyboard } > 0 }; page.waitForIdle()
    }
    protected fun shows(): Bitmap { page.waitForIdle(); return inst.uiAutomation.takeScreenshot() }
}

/** Issue 263: the page goes on behind the box at its foot, and all of it can still be read and reached above the box. */
class ClearBoxUiTest : ClearBoxPages() {
    /** Dark words on the light ground, in the 3 dp above the box and in the corner that its round edge leaves. */
    private fun words(top: Float): Boolean {
        val b = shows(); val dp = page.density.density
        fun dark(x: IntRange, y: IntRange) = y.any { j -> x.any { i -> Color.luminance(b.getPixel(i, j)) < 0.1f } }
        return dark((16 * dp).toInt()..(b.width - 16 * dp).toInt(), (top - 3 * dp).toInt()..(top - dp).toInt()) && !dark((60 * dp).toInt()..(b.width / 2), (top + 3 * dp).toInt()..(top + 8 * dp).toInt())
    }
    private fun behind(onFolder: Boolean): Boolean {
        val top = boxTop(onFolder)
        by(-100_000f)
        return (1..14).any { by(23f); words(top) }
    }

    @Test fun theThreadShowsRightAboveTheBox() { open(); assertTrue("the ground hides the thread beside the box", behind(false)) }
    @Test fun theFolderPageShowsRightAboveTheBox() { open(onFolder = true); assertTrue("the ground hides the page beside the box", behind(true)) }
    @Test fun moreContrastKeepsTheGround() {
        shell("settings put secure high_text_contrast_enabled 1")
        open(); assertFalse("words beside the box although the phone asks for contrast", behind(false))
    }

    private fun lastRowIsFree(size: Float) {
        open(size)
        fun free(what: String) {
            by(100_000f)
            val end = page.onAllNodesWithText("Day 14", substring = true).onLast().getUnclippedBoundsInRoot().bottom
            val row = page.onAllNodes(hasContentDescription("More", substring = true)).fetchSemanticsNodes().filter { it.boundsInRoot.top >= with(page.density) { end.toPx() } - 1 }
            assertTrue("$what: no row of buttons under the answer", row.isNotEmpty())
            assertTrue("$what: the buttons end under the box", row.all { it.boundsInRoot.bottom <= boxTop() })
        }
        free("at rest"); type("One line"); free("keyboard")
        field().performTextInput("\nand two\nand three\nand four"); page.waitForIdle()
        // The box grew upwards, and its button stays at its foot.
        by(100_000f)
        val top = field().fetchSemanticsNode().boundsInRoot.top
        assertTrue("the end lies under a tall box", page.onAllNodesWithText("Day 14", substring = true).onLast().fetchSemanticsNode().boundsInRoot.bottom <= top)
    }
    @Test fun theLastButtonsAreFree() = lastRowIsFree(1f)
    @Test fun theLastButtonsAreFreeInTheLargestText() = lastRowIsFree(2f)

    /** A window that is short for a moment, as while the keyboard goes, left the word in the box at half its size. */
    @Test fun theWordInTheBoxKeepsItsSizeAfterAShortWindow() {
        var high by mutableStateOf(48.dp)
        page.setContent { CabooseTheme("light") { Box(Modifier.size(300.dp, high)) { FitLabel("Message", T.body, C.text3) } } }
        fun size() = page.onNodeWithText("Message").fetchSemanticsNode().size
        val before = size()
        page.runOnIdle { high = 6.dp }; page.waitForIdle(); page.runOnIdle { high = 48.dp }; page.waitForIdle()
        assertEquals(before, size())
    }

    @Test fun aFingerBesideTheBoxMovesTheThreadAndOneOnItsEdgeTypes() {
        open(); by(100_000f); by(-900f); val dp = page.density.density
        fun at() = page.onAllNodes(hasScrollAction()).onFirst().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        fun drag(y: Float) { page.onRoot().performTouchInput { down(Offset(center.x, y)); repeat(8) { moveBy(Offset(0f, 30f)) }; up() }; page.waitForIdle() }
        val box = page.onAllNodes(hasContentDescription("Add")).onFirst().getUnclippedBoundsInRoot(); val under = with(page.density) { box.bottom.toPx() } + 6 * dp
        var was = at(); drag(under); assertTrue("the strip under the box takes the finger", was != at())
        was = at(); drag(boxTop() + dp); assertEquals("the box lets the finger through", was, at())
        field().assertIsNotFocused(); page.onRoot().performTouchInput { click(Offset(center.x, boxTop() + dp)) }; field().assertIsFocused()
    }
}

/** Pictures of the box over a chat and a folder page: `-e shots 1`. */
class ClearBoxShotsTest : ClearBoxPages() {
    private val asked = InstrumentationRegistry.getArguments().getString("shots") != null
    private fun shot(name: String, size: String) {
        for (t in listOf("light", "dark")) {
            page.runOnIdle { theme = t }
            var b = shows(); val end = SystemClock.uptimeMillis() + 5_000
            while ((Color.luminance(b.getPixel(b.width / 90, b.height * 9 / 100)) > 0.5f) != (t == "light") && SystemClock.uptimeMillis() < end) { SystemClock.sleep(40); b = shows() }
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-box-$name-$t-$size.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun chat(v: Float, size: String) {
        if (!asked) return
        open(v); by(100_000f); shot("1-end", size); by(-1000f); shot("2-middle", size)
        type("Is the coat needed?"); shot("3-keyboard", size)
        field().performTextInput("\nIt weighs a lot\nand it is June"); shot("4-lines", size)
        page.runOnIdle { chat.attached.value = listOf(Attachment.Doc("Ferry times.pdf", Paste.doc("The ferry leaves at 09:10 and at 14:40."))) }
        shot("5-attached", size)
        page.runOnIdle { chat.attached.value = emptyList(); chat.draft.value = "" }
        Prefs.get(ctx).update { it.copy(autoMode = true) }; GatewayLink.set(ModelServer.FIRST, Link.Down, ""); shot("6-auto-away", size)
        Prefs.get(ctx).update { it.copy(autoMode = false) }
    }
    private fun folder(v: Float, size: String) { if (!asked) return; open(v, onFolder = true); shot("7-folder", size); by(100_000f); shot("8-folder-end", size) }
    @Test fun chatNormal() = chat(1f, "normal")
    @Test fun chatLargest() = chat(2f, "largest")
    @Test fun folderNormal() = folder(1f, "normal")
    @Test fun folderLargest() = folder(2f, "largest")
}
