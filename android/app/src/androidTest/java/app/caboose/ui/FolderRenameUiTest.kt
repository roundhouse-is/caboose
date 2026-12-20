package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * A folder of an invented employment contract, renamed from its library row. With `shots` as an instrumentation argument, the sheet
 * and the renamed row are also kept as pictures.
 */
class FolderRenameUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var id = 0L

    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null
        val now = System.currentTimeMillis()
        id = dao.insert(Folder(name = "Employment contract", given = "Old name", state = Folder.KEPT, createdAt = now - 2_000, checkedAt = now, seenAt = now, said = Folder.NONE))
        val other = dao.insert(Folder(name = "Flight to Lisbon", state = Folder.KEPT, createdAt = now - 1_000, checkedAt = now, seenAt = now, said = Folder.NONE))
        fun mail(folder: Long, uid: Long, subject: String) = FolderMail(folderId = folder, account = "1", box = "INBOX", uid = uid, sender = "desk@example.org", senderName = "Desk",
            subject = subject, at = now - 86_400_000L * 2, text = "Hello.", place = FolderMail.IN, readAt = now, filesAt = now)
        dao.insertMails(listOf(mail(id, 1, "Your contract"), mail(other, 2, "Your flight")))
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null }

    private fun show(theme: String, scale: Float) = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { CabooseTheme(theme) {
            val snack = remember { SnackbarHostState() }
            Box(Modifier.fillMaxSize().background(C.bg)) {
                FolderShelf(home = true, modifier = Modifier.padding(16.dp), snack = snack)
                PassingMessage(snack, Modifier.align(Alignment.BottomCenter))
            }
        } }
    }

    /** Keeps what is on the screen as [name].png in the app's files, for `adb pull`. */
    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        show(theme, scale)
        val row = page.onNodeWithContentDescription("Old name.", substring = true)
        row.assertExists()
        row.assert(SemanticsMatcher("Rename action") { node -> node.config.getOrNull(SemanticsActions.CustomActions)?.any { it.label == "Rename" } == true })
        // A long press opens the row's menu, with Rename first.
        row.performTouchInput { longClick() }
        page.onNodeWithText("Rename").assertExists(); shot("rename-$tag-menu")
        page.onNodeWithText("Rename").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithContentDescription("Folder name").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Rename folder").assertExists()
        page.onNodeWithText("Use Caboose's name: Employment contract").assertExists()
        // Spaces only and a duplicate are refused with words under the field.
        page.onNodeWithContentDescription("Folder name").performTextReplacement("   ")
        page.onNodeWithText("Give the folder a name.").assertExists()
        page.onNodeWithContentDescription("Folder name").performTextReplacement("FLIGHT TO LISBON")
        page.onNodeWithText("Another folder is called this. Pick a different name.").assertExists()
        page.onNodeWithContentDescription("Folder name").performTextReplacement("  Laptop   repair ")
        page.onNodeWithText("Save").assertIsEnabled()
        shot("rename-$tag-sheet")
        page.onNodeWithText("Save").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Renamed to Laptop repair.").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("Laptop repair.", substring = true).assertExists()
        shot("rename-$tag-renamed")
        val saved = runBlocking { dao.one(id)!! }
        assertEquals("Laptop repair", saved.given); assertEquals("Employment contract", saved.name); assertEquals("Laptop repair", saved.shown)
        // Undo puts the earlier name back.
        page.onNodeWithText("Undo").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithContentDescription("Old name.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("Old name", runBlocking { dao.one(id)!! }.given)
    }

    @Test fun cancelStandsLeftOfSave() {
        show("light", 1f)
        val row = page.onNodeWithContentDescription("Old name.", substring = true)
        row.performTouchInput { longClick() }
        page.onNodeWithText("Rename").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithContentDescription("Folder name").fetchSemanticsNodes().isNotEmpty() }
        val cancel = page.onNodeWithText("Cancel").fetchSemanticsNode().boundsInRoot
        val save = page.onNodeWithText("Save").fetchSemanticsNode().boundsInRoot
        assertTrue("Cancel sits left of Save", cancel.right <= save.left)
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
