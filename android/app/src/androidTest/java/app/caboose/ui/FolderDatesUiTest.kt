package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * An invented repair whose other side promised a call weeks ago, then asked for three things and a pickup tomorrow, and the person said Done
 * today. The card waits without the old day, the rows say which mail they are from, and no other step is struck through. With `shots` as an
 * instrumentation argument, each screen is also kept as a picture.
 */
class FolderDatesUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private var id = 0L

    private fun at(days: Long, h: Int = 9) = today.plusDays(days).atTime(h, 0).atZone(zone).toInstant().toEpochMilli()

    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null
        val now = System.currentTimeMillis()
        // The app's own words stand on top, so that no model is asked.
        id = dao.insert(Folder(name = "Laptop repair", state = Folder.KEPT, createdAt = at(-30), checkedAt = now, seenAt = at(-26, 10), said = Folder.NONE))
        val t = "help@tern-repairs.example"
        dao.insertMails(listOf(
            FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, sender = t, senderName = "Tern Repairs", subject = "Your repair TR-5521", at = at(-26), text = "We will call you within a week. The courier contacts you.", place = FolderMail.IN, readAt = at(-26, 10)),
            FolderMail(folderId = id, account = "1", box = "INBOX", uid = 2, sender = t, senderName = "Tern Repairs", subject = "Re: Your repair TR-5521", at = at(-1), text = "The courier collects the laptop tomorrow. Back up your files. Take out the passwords. Pack the charger.", place = FolderMail.IN, readAt = now)))
        val (first, second) = dao.mailsOnce(id).sortedBy { it.at }
        fun step(n: Long, m: FolderMail, words: String, who: String) = FolderEntry(id = n, folderId = id, kind = "step", words = words, who = who, quote = words, sourceId = m.id, at = m.at)
        val done = now - 3_600_000
        val l = listOf(
            FolderEntry(id = 1, folderId = id, kind = "deadline", words = "They call you", value = today.minusDays(20).toString(), quote = "We will call you within a week.", sourceId = first.id, at = first.at),
            step(2, first, "The courier contacts you", "them"),
            FolderEntry(id = 3, folderId = id, kind = "appointment", words = "The courier collects the laptop", value = today.plusDays(1).toString(), quote = "The courier collects the laptop tomorrow.", sourceId = second.id, at = second.at),
            step(4, second, "Back up your files", "person"), step(5, second, "Take out the passwords", "person"), step(6, second, "Pack the charger", "person"),
            FolderEntry(id = 7, folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did("Back up your files"), quote = "Done", source = FolderEntry.SAID, sourceId = -done, at = done, fix = FolderEntry.MINE, fixedAt = done))
        dao.insertEntries(FolderState.settle(l, dao.mailsOnce(id), zone))
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null }

    private fun show(theme: String, scale: Float) = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { CabooseTheme(theme) { FolderPage(id) {} } }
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
        // Each open step has its own card, and the old promise is not a day to wait for.
        page.onNodeWithContentDescription("Done: Take out the passwords").assertExists()
        page.onNodeWithContentDescription("Done: Pack the charger").assertExists()
        page.onNodeWithText("Your turn: Take out the passwords", substring = true).assertExists()
        page.onAllNodesWithText("It was due by", substring = true).assertCountEquals(0)
        shot("dates-$tag-1-top")
        page.onNodeWithText("SINCE YOU LAST LOOKED").performScrollTo()
        page.onAllNodesWithText("Mail of ", substring = true).onFirst().assertExists()
        page.onNodeWithContentDescription("Before: The courier contacts you").assertDoesNotExist()
        page.onAllNodesWithText("Pack the charger")[0].performScrollTo(); shot("dates-$tag-2-news")
    }

    @Test fun lightNormal() = tour("light", 1f, "light")
    @Test fun darkNormal() = tour("dark", 1f, "dark")
    @Test fun lightLargest() = tour("light", 2f, "light-large")
    @Test fun darkLargest() = tour("dark", 2f, "dark-large")
}
