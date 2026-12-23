package app.caboose.ui

import android.graphics.Bitmap
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.Catalog
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.Memory
import app.caboose.data.ModelServer
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.documents.DocKind
import app.caboose.folders.FolderDesk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of Chats, its one search, Memory and Files, light and dark, normal and largest text. */
class Slice18ShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = System.currentTimeMillis()

    @Before fun seed() = runBlocking {
        val db = AppDb.get(app)
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearMemories(); d.clearServers() }
        db.documents().clear()
        FolderDesk.dao(ctx).clear()
        Catalog.forget(ModelServer.FIRST)
        db.dao().upsert(Conversation("c1", "Boiler service quote", now, now))
        db.dao().insert(Message(conversationId = "c1", role = "user", content = "Is 240 fair for a yearly boiler service?", createdAt = now))
        db.dao().insert(Message(conversationId = "c1", role = "assistant", content = "Quotes in your area mostly run from 180 to 260.", createdAt = now + 1000))
        db.dao().upsert(Conversation("c2", "Train to Harrowmere", now, now - 86_400_000L))
        db.dao().insert(Memory(text = "The boiler service is each autumn", source = "learned", createdAt = now - 1000))
        db.dao().insert(Memory(text = "Prefers a morning slot for visits", source = "you", createdAt = now - 5 * 86_400_000L, pinned = true))
        db.dao().insert(Memory(text = "The meter reading is due in January", source = "learned", createdAt = now - 9 * 86_400_000L))
        val id = db.documents().insert(Document(conversationId = "c1", name = "Boiler service report", about = "Yearly service and flue check", kind = DocKind.MARKDOWN, createdAt = now, updatedAt = now))
        db.documents().insert(DocVersion(documentId = id, number = 1, text = "# Boiler service report\n\nThe yearly service and flue check.", createdAt = now))
        listOf("Lease summary" to "The rent and the notice period", "Packing list" to "What to take on the ferry").forEach { (n, a) ->
            val d = db.documents().insert(Document(conversationId = "c2", name = n, about = a, kind = DocKind.MARKDOWN, createdAt = now - 86_400_000L, updatedAt = now - 86_400_000L))
            db.documents().insert(DocVersion(documentId = d, number = 1, text = "# $n\n\n$a.", createdAt = now))
        }
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), theme = "system", lastBackup = now - 3_600_000L, chatSeen = emptyMap(), chatUsed = emptyMap()) }
    }

    @After fun tidy() = runBlocking {
        val db = AppDb.get(app)
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearMemories() }
        db.documents().clear()
        FolderDesk.dao(ctx).clear()
    }

    private var keyboard: androidx.compose.ui.platform.SoftwareKeyboardController? = null
    private val imeUp = mutableStateOf(false)
    /** The keyboard of the emulator would shrink the page, and the picture leaves it out, so what lies under it would look missing. */
    private fun hideKeyboard() {
        page.runOnIdle { keyboard?.hide() }
        page.waitUntil(5_000) { !imeUp.value }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle {
            vmApp = AppVm(app)
            vmChat = ChatVm(app, SavedStateHandle())
        }
        val screen = mutableStateOf("chats")
        page.setContent {
            keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
            imeUp.value = @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class) androidx.compose.foundation.layout.WindowInsets.isImeVisible
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    key(screen.value) {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) {
                                when (screen.value) {
                                    "chats" -> ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}, onOpenMemory = {}, onOpenFiles = {})
                                    "memory" -> MemoryPage(onBack = {}, onBackup = {})
                                    else -> FilesPage(vmChat, onBack = {}, onDocument = {}, onOpenChat = {})
                                }
                            }
                            if (screen.value == "chats" && Chrome.tabsVisible("chats", big = scale > 1.3f)) NavBar("chats", live = true) {}
                        }
                    }
                }
            }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("Boiler service quote").fetchSemanticsNodes().isNotEmpty() }
        shot("chats-$tag")
        page.onNodeWithContentDescription("Search chats, folders, files and memory").performTextInput("boiler")
        hideKeyboard()
        page.waitUntil(5_000) { page.onAllNodesWithText("Chats · 1", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("search-$tag")
        page.onNodeWithContentDescription("Forget memory", substring = true).performScrollTo()
        shot("search-more-$tag")
        page.onNodeWithContentDescription("Search chats, folders, files and memory").performTextReplacement("zzqx")
        hideKeyboard()
        page.waitUntil(5_000) { page.onAllNodesWithText("Nothing found", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("search-none-$tag")
        page.runOnIdle { screen.value = "memory" }
        page.waitUntil(5_000) { page.onAllNodesWithText("Remembered", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("memory-$tag")
        page.runOnIdle { screen.value = "files" }
        page.waitUntil(5_000) { page.onAllNodesWithText("DOCUMENTS", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("files-$tag")
        runBlocking { AppDb.get(app).let { it.dao().clearMemories(); it.documents().clear() } }
        page.runOnIdle { screen.value = "memory" }
        page.waitUntil(5_000) { page.onAllNodesWithText("Nothing remembered", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("memory-empty-$tag")
        page.runOnIdle { screen.value = "files" }
        page.waitForIdle()
        shot("files-empty-$tag")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
