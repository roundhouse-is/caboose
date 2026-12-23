package app.caboose.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Looper
import android.os.StrictMode
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import app.caboose.mail.MailAccount
import app.caboose.mail.MailAuthStore
import app.caboose.mail.MailHub
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopHome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Opening a folder reads nothing from disk on the main thread: the mail accounts and the rest come in on IO and the page draws first. */
class FolderMainThreadUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shop = ShopDesk.dao(ctx)
    private val told = Executors.newSingleThreadExecutor()
    private val seen = CopyOnWriteArrayList<String>()

    /** No mailbox, so each page ends on Connect mail once the accounts have come in from IO. */
    private fun clear(): Unit = runBlocking<Unit> {
        shop.allPages().forEach { dao.drop(it.folderId) }
        dao.clear(); FolderDesk.start.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }

    @Before fun seed() = clear()
    @After fun clean() { clear(); told.shutdown() }

    /** Shows the page of [id] under a policy that notes each disk read on the main thread, until every part of it has come in. */
    private fun opened(id: Long) {
        inst.runOnMainSync {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().penaltyListener(told) { v ->
                seen += v.stackTrace.map { it.toString() }.filter { it.startsWith("app.caboose.") && !it.contains("FolderMainThreadUiTest") }.take(6).joinToString(" < ")
            }.build())
        }
        page.setContent { CabooseTheme("light") { FolderPage(id) {} } }
        page.waitUntil(10_000) { page.onAllNodesWithText("Connect mail").fetchSemanticsNodes().isNotEmpty() }
        page.waitForIdle()
        inst.runOnMainSync { StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.LAX) }
        // The listener runs on its own thread: a task queued behind it ends once every read it was told of is noted.
        told.submit {}.get(10, TimeUnit.SECONDS)
        assertTrue("main thread disk reads: " + seen.filter { it.isNotBlank() }.joinToString("\n"), seen.none { it.isNotBlank() })
    }

    @Test fun openingAFolderReadsNoDiskOnTheMainThread() =
        opened(runBlocking { dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE)) })

    @Test fun openingYourShoppingReadsNoDiskOnTheMainThread() = opened(runBlocking { ShopDesk.start(ctx) })

    /** The accounts are not in memory yet. The part of the page is shown alone, because the page around it reads them too. */
    @Test fun yourShoppingReadsTheMailboxesOffTheMainThread() {
        MailHub.accounts(ctx).save(MailAccount(address = "mara@post.example", imapHost = "imap.post.example", smtpHost = "smtp.post.example", secret = "invented"), "", System.currentTimeMillis())
        val id = runBlocking { ShopDesk.start(ctx) }; val folder = runBlocking { dao.one(id)!! }
        val readers = CopyOnWriteArrayList<Thread>()
        class Noting : ContextWrapper(ctx) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                if (name == MailAuthStore.FILE) readers += Thread.currentThread()
                return super.getSharedPreferences(name, mode)
            }
        }
        val kept = MailHub::class.java.getDeclaredField("accounts").apply { isAccessible = true }
        page.setContent {
            // Forgotten only here, so that no other part of the app can read them again before the page does.
            val noting = remember { kept.set(MailHub, null); Noting() }
            CompositionLocalProvider(LocalContext provides noting) { CabooseTheme("light") { Column { ShopHome(id, folder, false, {}, {}, {}, remember { SnackbarHostState() }) } } }
        }
        page.waitUntil(10_000) { page.onAllNodesWithText("Add receipt or watch").fetchSemanticsNodes().isNotEmpty() }
        assertTrue("nobody read the mailboxes", readers.isNotEmpty())
        assertTrue("the main thread read the mailboxes", readers.none { it === Looper.getMainLooper().thread })
    }
}
