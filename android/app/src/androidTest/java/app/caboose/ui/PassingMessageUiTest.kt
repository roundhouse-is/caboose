package app.caboose.ui

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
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

/** The message with **Undo** lies over the end of the page for its few seconds. A swipe takes it away, when it has not gone by itself. */
internal fun ComposeTestRule.noMessage() {
    // The page has an Undo of its own in places. Only the message is announced.
    val message = hasText("Undo") and hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    runCatching { onNode(message).performTouchInput { swipeRight(startX = -400f, endX = 900f) } }
    waitUntil("the message is gone", 15_000) { onAllNodes(message).fetchSemanticsNodes().isEmpty() }
}

/** A message that passes lies over the page: the box at the foot and the rows of the list stay where they are. All names are invented. */
class PassingMessageUiTest {
    @get:Rule val page = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx); private val store = ViewModelStore()
    private var theme by mutableStateOf("light"); private var id = 0L

    @Before fun begin(): Unit = runBlocking {
        Locale.setDefault(Locale.US); dao.clear()
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), onboarded = true) }
        id = dao.insert(Folder(name = "Kitchen repair", state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE))
        dao.insertEntries((1..9).map { n -> FolderEntry(folderId = id, source = FolderEntry.SAID, kind = if (n == 1) "step" else "event", who = if (n == 1) "person" else "", words = "Step $n of the repair", quote = "Step $n", at = 1_796_000_000_000 + n * 86_400_000L, fix = FolderEntry.MINE) })
    }
    @After fun end() { scale(1f); inst.runOnMainSync { store.clear() }; runBlocking { dao.clear() }; Prefs.get(ctx).update { it.copy(servers = emptyList()) } }

    private fun scale(v: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $v")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) { if (abs(ctx.resources.configuration.fontScale - v) < 0.05f) return; SystemClock.sleep(40) }
        error("font_scale $v did not come")
    }
    private fun show(v: Float = 1f) {
        scale(v); val app = ctx.applicationContext as android.app.Application
        lateinit var appVm: AppVm; lateinit var chat: ChatVm
        page.runOnUiThread {
            appVm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppVm::class.java]
            chat = ViewModelProvider(store, object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
            })[ChatVm::class.java]
            page.activity.enableEdgeToEdge()
        }
        page.setContent { CabooseTheme(theme) { FolderPage(id, "", chat, appVm) {} } }
        page.waitUntil(10_000) { box().fetchSemanticsNodes().isNotEmpty() && page.onAllNodesWithText("Done").fetchSemanticsNodes().isNotEmpty() }
    }
    private fun box() = page.onAllNodes(hasContentDescription("Message"))
    private fun undo() = page.onAllNodesWithText("Undo")
    private fun boxTop() = box().onFirst().getUnclippedBoundsInRoot().top
    private fun done() { page.onAllNodes(hasText("Done") and hasClickAction()).onFirst().performScrollTo().performClick(); page.waitUntil(5_000) { undo().fetchSemanticsNodes().isNotEmpty() }; page.waitForIdle() }
    private fun shot(name: String, size: String) {
        for (t in listOf("dark", "light")) {
            page.runOnIdle { theme = t }; page.waitForIdle()
            var b = inst.uiAutomation.takeScreenshot(); val end = SystemClock.uptimeMillis() + 5_000
            while ((android.graphics.Color.luminance(b.getPixel(b.width / 90, b.height * 9 / 100)) > 0.5f) != (t == "light") && SystemClock.uptimeMillis() < end) { SystemClock.sleep(40); b = inst.uiAutomation.takeScreenshot() }
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-message-$name-$t-$size.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun staysPut(v: Float, size: String) {
        show(v); val before = boxTop(); shot("1-before", size)
        done(); assertEquals("the box moved for the message", before.value, boxTop().value, 0.5f)
        val u = undo().onFirst(); u.assertIsDisplayed()
        assertTrue("the message lies on the box", u.getUnclippedBoundsInRoot().bottom <= before + 1.dp)
        shot("2-during", size)
        // The last row can be scrolled free of the message.
        page.onNodeWithText("Reminders").performScrollTo()
        page.onAllNodes(hasScrollAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }; page.waitForIdle(); shot("2-during-end", size)
        assertTrue("the last row is under the message", page.onNodeWithText("At most one a day, and none at night.", substring = true).getUnclippedBoundsInRoot().bottom <= u.getUnclippedBoundsInRoot().top)
        val end = page.onNodeWithText("Reminders").getUnclippedBoundsInRoot().top
        u.performTouchInput { swipeRight(startX = -400f, endX = 900f) }
        page.waitUntil("the message is swiped away", 5_000) { undo().fetchSemanticsNodes().isEmpty() }
        assertEquals(before.value, boxTop().value, 0.5f)
        assertEquals("the list moved when the message went", end.value, page.onNodeWithText("Reminders").getUnclippedBoundsInRoot().top.value, 0.5f)
        shot("3-after", size)
    }
    @Test fun theBoxAndTheListStayPut() = staysPut(1f, "normal")
    @Test fun theBoxAndTheListStayPutInTheLargestText() = staysPut(2f, "largest")

    @Test fun undoStillWorks() {
        show(); done(); undo().onFirst().performClick()
        page.waitUntil(5_000) { undo().fetchSemanticsNodes().isEmpty() }
        page.waitUntil("Done is back", 5_000) { page.onAllNodesWithText("Done").fetchSemanticsNodes().isNotEmpty() }
    }
}
