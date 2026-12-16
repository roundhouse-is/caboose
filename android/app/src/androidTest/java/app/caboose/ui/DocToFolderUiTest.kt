package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.DocItem
import app.caboose.documents.DocKind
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
 * An invented document, "Repair notes", goes into the folder "Laptop repair" from its menu in Library, and into a new folder, at the
 * largest text size, light and dark. With `shots` as an instrumentation argument, each screen is also kept as a picture.
 */
class DocToFolderUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var id = 0L
    private val notes = "# Repair notes\n\nCase **KL-4471902** at Kestrel Laptops.\n\n- The screen flickers again\n- Collection on Thursday between 8 and 12"
    private val doc = DocItem(7, "c1", "Repair notes", "Case, collection and what is wrong", 1, 1, "Laptop repair")

    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null; FolderDesk.told.value = null
        val now = System.currentTimeMillis()
        id = dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = "The workshop has your laptop and waits for a new screen."))
        dao.insert(Folder(name = "Flat deposit", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = Long.MAX_VALUE / 2))
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null; FolderDesk.told.value = null }

    private fun show(theme: String, scale: Float, what: @Composable () -> Unit) = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { CabooseTheme(theme) { what() } }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        // The whole screen, so that a menu or a sheet in a window of its own is in it too.
        val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The row of the document in Library, with the sheet its menu opens. */
    @Composable private fun Row(said: MutableState<String>) {
        val scope = rememberCoroutineScope(); var filing by remember { mutableStateOf(false) }
        val act = LibraryActions({}, {}, {}, {}, {}, folder = { filing = true })
        Column(androidx.compose.ui.Modifier.background(C.bg).safeDrawingPadding().padding(horizontal = 16.dp)) {
            LibraryRow(LibraryEntry(doc, null, doc.title), chosen = null, act = act)
            if (said.value.isNotEmpty()) Text(said.value)
        }
        if (filing) AddToFolderSheet(scope, { FolderThing.document(doc.name, DocKind.MARKDOWN, notes) }, { said.value = it }) { filing = false }
        NewFolderHost()
    }

    private fun papers() = runBlocking { dao.mailsOnce(id).filter { it.isPaper } }
    /** Its words count as read, so the page does not wait for a server that the test does not have. */
    private fun read(p: FolderMail) = runBlocking { dao.updateMails(listOf(p.copy(readAt = System.currentTimeMillis()))) }

    private fun tour(theme: String, scale: Float, tag: String) {
        val said = mutableStateOf(""); val folder = mutableStateOf(false)
        show(theme, scale) { if (folder.value) FolderPage(id) {} else Row(said) }
        page.onNodeWithContentDescription("More for Repair notes").performClick()
        page.onNodeWithText("Add to a folder").assertExists(); shot("doc-$tag-1-menu")
        page.onNodeWithText("Add to a folder").performClick()
        page.onNodeWithText("Laptop repair").assertExists(); page.onNodeWithText("New folder").assertExists(); shot("doc-$tag-2-sheet")
        page.onNodeWithText("Laptop repair").performClick()
        page.waitUntil(10_000) { said.value.isNotEmpty() }
        assertEquals("Kept in Laptop repair", said.value)
        val p = papers().single(); assertEquals(FolderMail.DOC, p.paper); assertTrue(p.text, "KL-4471902" in p.text && '*' !in p.text)
        read(p)
        folder.value = true
        page.onNodeWithText("Add a paper").performScrollTo()
        page.onNodeWithText("Repair notes").assertExists(); page.onNodeWithText("From your Library", substring = true).assertExists(); shot("doc-$tag-3-folder")
    }

    @Test fun lightNormal() = tour("light", 1f, "light")
    @Test fun darkNormal() = tour("dark", 1f, "dark")
    @Test fun lightLargest() = tour("light", 2f, "light-large")
    @Test fun darkLargest() = tour("dark", 2f, "dark-large")

    @Test fun theSameDocumentGoesInOnce() {
        runBlocking { FolderDesk.bring(ctx, id, FolderThing.document(doc.name, DocKind.MARKDOWN, notes)) }
        val said = mutableStateOf("")
        show("light", 1f) { Row(said) }
        page.onNodeWithContentDescription("More for Repair notes").performClick(); page.onNodeWithText("Add to a folder").performClick(); page.onNodeWithText("Laptop repair").performClick()
        page.waitUntil(10_000) { said.value.isNotEmpty() }
        assertEquals("This paper is in the folder already.", said.value); assertEquals(1, papers().size)
    }

    @Test fun takingItOutLeavesTheDocument() {
        val docs = app.caboose.data.AppDb.get(ctx).documents(); val now = System.currentTimeMillis()
        val d = runBlocking { docs.insert(app.caboose.data.Document(conversationId = "doc-to-folder-test", name = "Repair notes", kind = DocKind.MARKDOWN, createdAt = now, updatedAt = now)).also { docs.insert(app.caboose.data.DocVersion(documentId = it, number = 1, text = notes, createdAt = now)) } }
        try {
            val t = runBlocking { folderThing(ctx, LibraryEntry(doc.copy(id = d), null, doc.title))!! }
            assertEquals(null, runBlocking { FolderDesk.bring(ctx, id, t) }); read(papers().single())
            show("light", 1f) { FolderPage(id) {} }
            page.onNodeWithContentDescription("More for the paper Repair notes").performScrollTo().performClick()
            page.onNodeWithText("Not this").performClick()
            page.waitUntil(10_000) { papers().none { it.place == FolderMail.IN } }
            runBlocking { FolderFiles.tidy(ctx, left = true) }
            assertTrue("the paper is gone", papers().isEmpty())
            assertEquals("the document stays", notes, runBlocking { docs.newest(d)?.text })
        } finally { runBlocking { docs.delete(d) } }
    }

    @Test fun aNewFolderStartsWithTheDocument() {
        val said = mutableStateOf("")
        show("dark", 2f) { Row(said) }
        page.onNodeWithContentDescription("More for Repair notes").performClick(); page.onNodeWithText("Add to a folder").performClick()
        page.onNodeWithText("New folder").performClick()
        page.onNodeWithText("STEP 1 OF 3").assertExists(); page.onNodeWithText("It starts with “Repair notes” in it.").assertExists(); shot("doc-dark-large-4-new-folder")
        page.onNodeWithText("Start empty").performClick()
        page.waitUntil(10_000) { FolderDesk.start.value == null }
        val made = runBlocking { dao.allOnce().first { it.name == "New folder" } }
        assertEquals(listOf("Repair notes"), runBlocking { dao.mailsOnce(made.id).filter { it.isPaper }.map { it.subject } })
    }
}
