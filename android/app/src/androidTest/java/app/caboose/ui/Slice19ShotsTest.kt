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
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Prefs
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Pictures of Chats with many folders and the Folders page, light and dark, normal and largest text. */
class Slice19ShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    @Before fun seed() = runBlocking {
        val dao = FolderDesk.dao(ctx); dao.clear()
        val db = AppDb.get(app)
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearMemories() }
        db.documents().clear()
        val now = System.currentTimeMillis(); val today = LocalDate.now()
        val names = listOf("Rent", "Boiler service", "Kitchen repair", "Harrowmere trip", "Car service")
        val steps = listOf("Pay the rent", "Book the boiler check", "Order the kitchen tiles", "Book the Harrowmere train", "Send the car to the garage")
        (1..30).forEach { i ->
            val name = if (i <= names.size) names[i - 1] else "Matter %02d".format(i)
            val id = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = now - i * 60_000L, checkedAt = now, seenAt = now))
            if (i <= 5) dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", who = "person", words = steps[i - 1], due = today.plusDays((12 - i).toLong()).toString(), quote = "Do it", source = FolderEntry.ADDED, sourceId = 0, at = now - i * 60_000L)))
        }
        db.dao().upsert(Conversation("c1", "Boiler service quote", now, now))
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), theme = "system") }
    }

    @After fun tidy() = runBlocking {
        FolderDesk.dao(ctx).clear()
        AppDb.get(app).dao().let { d -> d.clearMessages(); d.clearConversations() }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        val screen = mutableStateOf("chats")
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    key(screen.value) {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f)) {
                                if (screen.value == "chats") ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {})
                                else FoldersPage {}
                            }
                            if (screen.value == "chats" && Chrome.tabsVisible("chats", big = scale > 1.3f)) NavBar("chats", live = true) {}
                        }
                    }
                }
            }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("All folders").fetchSemanticsNodes().isNotEmpty() }
        shot("chats-$tag")
        page.onAllNodesWithText("New folder")[0].performScrollTo()
        shot("chats-folders-heading-$tag")
        page.onNodeWithText("All folders").performScrollTo()
        shot("chats-all-folders-$tag")
        page.runOnIdle { screen.value = "folders" }
        page.waitUntil(5_000) { page.onAllNodesWithText("Needs you", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("folders-$tag")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
