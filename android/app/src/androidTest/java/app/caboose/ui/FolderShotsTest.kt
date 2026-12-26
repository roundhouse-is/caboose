package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.shop.ShopPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Pictures of Chats and All folders with open, needing-you and closed folders, light and dark, normal and largest text. */
class FolderShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null

    @Before fun seed() = runBlocking {
        val dao = FolderDesk.dao(ctx); dao.clear()
        val db = AppDb.get(app)
        db.shop().clearPages()
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearMemories() }
        db.documents().clear()
        val now = System.currentTimeMillis(); val today = LocalDate.now()
        val names = listOf("Rent", "Boiler service", "Kitchen repair", "Harrowmere trip", "Car service")
        val steps = listOf("Pay the rent", "Book the boiler check", "Order the kitchen tiles", "Book the Harrowmere train", "Send the car to the garage")
        (1..26).forEach { i ->
            val name = when (i) {
                6 -> "Train tickets"
                7 -> "Your shopping"
                else -> if (i <= names.size) names[i - 1] else "Matter %02d".format(i)
            }
            val trip = if (i == 6) TripData(from = today.minusDays(3).toString(), to = today.minusDays(2).toString()) else null
            val seenAt = if (i in 2..5) now - 6 * 86_400_000L else now
            val id = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = now - i * 60_000L, checkedAt = now, seenAt = seenAt,
                kind = if (i == 6) Folder.TRIP else "", trip = trip?.text.orEmpty()))
            if (i == 1) dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", who = "person", words = steps[0], due = today.plusDays(7).toString(), quote = "Do it", source = FolderEntry.ADDED, sourceId = 0, at = now - 60_000L)))
            if (i in 2..5) {
                val at = now - 5 * 86_400_000L - i * 3_600_000L
                dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = i.toLong(), messageId = "<n$i@example>", sender = "service@kestrel.example", senderName = "Kestrel Laptops", subject = "Update on your matter", at = at, text = "There is news about this matter.", place = FolderMail.IN, readAt = at))
            }
            if (i == 7) {
                db.shop().putPage(ShopPage(folderId = id, role = ShopPage.SHOPPING))
                (1..2).forEach { j ->
                    val oid = dao.insert(Folder(name = "Order $j", state = Folder.KEPT, createdAt = now - (100 + j) * 60_000L, checkedAt = now, seenAt = now))
                    db.shop().putPage(ShopPage(folderId = oid, role = ShopPage.ORDER, parentId = id, number = "204$j", shop = "Kornhaus"))
                }
            }
            if (i == 8) dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", words = "Policy renewed", quote = "Policy renewed", source = FolderEntry.ADDED, sourceId = 0, at = now - 3 * 86_400_000L)))
            if (i == 9) dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<m1@example>", sender = "service@kestrel.example", senderName = "Kestrel Laptops", subject = "Your repair", at = now - 5 * 86_400_000L, text = "The repair is booked.", place = FolderMail.IN, readAt = now - 5 * 86_400_000L))
        }
        listOf("Lisbon trip", "Old claim", "Winter coat", "Archived lease").forEachIndexed { j, name ->
            val trip = if (j == 0) TripData(from = today.minusDays(30).toString(), to = today.minusDays(24).toString(), closed = true) else null
            val told = if (j == 1) FolderTold.write(FolderTold(closedOn = today.minusDays(17).toString())) else ""
            val cid = dao.insert(Folder(name = name, state = Folder.CLOSED, createdAt = now - (27 + j) * 60_000L, checkedAt = now,
                kind = if (j == 0) Folder.TRIP else "", trip = trip?.text.orEmpty(), told = told))
            if (j == 2) dao.insertEntries(listOf(FolderEntry(folderId = cid, kind = "money", label = "refund", words = "Refund", value = "49.00 EUR", quote = "Refunded 49.00 EUR", source = FolderEntry.ADDED, sourceId = 0, at = now - 4 * 86_400_000L)))
        }
        db.dao().upsert(Conversation("c1", "Boiler service quote", now, now))
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), theme = "system") }
    }

    @After fun tidy() = runBlocking {
        FolderDesk.dao(ctx).clear()
        AppDb.get(app).shop().clearPages()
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
        page.onNodeWithText("All folders").performScrollTo()
        shot("android-chats-$tag")
        page.runOnIdle { screen.value = "folders" }
        page.waitUntil(5_000) { page.onAllNodesWithText("NEEDS YOU", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        shot("android-folders-needs-$tag")
        page.onNodeWithText("Show 1 more closed").performScrollTo()
        shot("android-folders-closed-$tag")
    }

    @Test fun lightNormal() = tour("light", 1f, "light-normal")
    @Test fun darkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun lightLargest() = tour("light", 2f, "light-largest")
    @Test fun darkLargest() = tour("dark", 2f, "dark-largest")
}
