package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.net.RhModel
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Pictures of Your shopping in each reading state and of the mailbox choice, light and dark, normal and largest text. */
class MailReadingShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folders = FolderDesk.dao(ctx)
    private val shop = ShopDesk.dao(ctx)
    private var id = 0L

    @Before fun clean(): Unit = runBlocking {
        shop.allPages().forEach { folders.drop(it.folderId) }
        folders.clear(); FolderReadStatus.clear(); FolderDesk.start.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }
    @After fun tidy(): Unit = runBlocking {
        shop.allPages().forEach { folders.drop(it.folderId) }
        folders.clear(); FolderReadStatus.clear(); FolderDesk.start.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }

    private fun box(address: String, provider: String) = runBlocking {
        val core = MailHub.accounts(ctx).save(MailAccount(address = address, imapHost = "imap.example.com", smtpHost = "smtp.example.com", secret = "invented", provider = provider), "", System.currentTimeMillis())
        core.store.update { it.copy(read = true) }
    }

    private fun seed() = runBlocking {
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse", key = "k")), onboarded = true) }
        app.caboose.agent.Catalog.put(ModelServer.FIRST, app.caboose.agent.SavedList(listOf(RhModel("auto", "text", "auto", alias = true, tools = true)), state = app.caboose.agent.ListState.Full), keep = false)
        GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model")
        box("lena.hartwig@mail.example", "Gmail"); box("lena@posteo.example", "Posteo"); box("l.hartwig@work.example", "Outlook")
        id = ShopDesk.start(ctx)
        val now = System.currentTimeMillis()
        val oid = folders.insert(Folder(name = "Voltwerk: Halden Arc 7700 16 GB", state = Folder.KEPT, createdAt = now - 3 * 86_400_000L, checkedAt = now, said = Folder.NONE))
        shop.putPage(ShopPage(folderId = oid, role = ShopPage.ORDER, parentId = id, number = "VW-418833", shop = "voltwerk.example"))
        val m = folders.insertMail(FolderMail(folderId = oid, account = "1", box = "all", uid = 1, sender = "orders@voltwerk.example", senderName = "Voltwerk", subject = "Your order is packed", at = now - 86_400_000L,
            text = "Order number: VW-418833\nStatus: Packed\n", hosts = "voltwerk.example", place = FolderMail.IN, readAt = now))
        folders.insertEntries(listOf(
            FolderEntry(folderId = oid, kind = "number", label = "order", value = "VW-418833", quote = "Order number: VW-418833", sourceId = m, at = now),
            FolderEntry(folderId = oid, kind = "stage", value = "packed", quote = "Status: Packed", sourceId = m, at = now),
        ))
        shop.putPage(ShopPage(folderId = id, role = ShopPage.SHOPPING, findAsked = ShopPage.ASK_YES))
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun capture(theme: String, scale: Float, tag: String): Unit = runBlocking {
        seed()
        var choice by mutableStateOf(false)
        ruleSet(theme, scale) { FolderPage(id) {} }
        val states = listOf(
            "all_well" to ReadStatus(ReadState.ALL_WELL, time = "18:42"),
            "reading" to ReadStatus(ReadState.READING, name = "Gmail", count = 34, of = 120),
            "nothing_found" to ReadStatus(ReadState.NOTHING_FOUND),
            "some_failing" to ReadStatus(ReadState.SOME_FAILING, ReadCause.SLOW, name = "Gmail", time = "18:40", others = "Posteo is read."),
            "all_failing_same" to ReadStatus(ReadState.ALL_FAILING_SAME, ReadCause.SLOW, time = "18:40"),
            "all_failing_different" to ReadStatus(ReadState.ALL_FAILING_DIFFERENT, ReadCause.SIGNED_OUT, name = "Gmail", time = "18:40", more = 1),
            "recovered" to ReadStatus(ReadState.RECOVERED, count = 12),
            "none_on" to ReadStatus(ReadState.NONE_ON),
        )
        for ((name, status) in states) {
            FolderReadStatus.set(id, status)
            page.waitUntil(5_000) { page.onAllNodesWithText(ReadLine.of(status.state, cause = status.cause, name = status.name, time = status.time, count = status.count, of = status.of, others = status.others, more = status.more).line, substring = true).fetchSemanticsNodes().isNotEmpty() }
            shot("$name-$tag")
        }
        FolderReadStatus.clear(id)
        shop.putPage(ShopPage(folderId = id, role = ShopPage.SHOPPING, findAsked = ShopPage.ASK_NOT))
        page.waitUntil(5_000) { page.onAllNodesWithText("Find your", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("mailbox_choice-$tag")
    }

    private fun ruleSet(theme: String, scale: Float, content: @Composable () -> Unit) {
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) { content() }
            }
        }
    }

    @Test fun lightNormal() = capture("light", 1f, "light-normal")
    @Test fun darkNormal() = capture("dark", 1f, "dark-normal")
    @Test fun lightLargest() = capture("light", 2f, "light-largest")
    @Test fun darkLargest() = capture("dark", 2f, "dark-largest")
}
