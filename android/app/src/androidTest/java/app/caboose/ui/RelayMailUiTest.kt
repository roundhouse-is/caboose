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
import app.caboose.mail.Forwarded
import app.caboose.mail.MailText
import app.caboose.mail.Mime
import app.caboose.mail.Relay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * A trip folder with two invented car rental mails that a relay brought, at the normal and the largest text, light and dark. The mails are
 * from the rental, by name, and show neither the relay's banner nor its alias. With `shots` as an instrumentation argument, each screen is
 * also kept as a picture.
 */
class RelayMailUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var id = 0L

    @Before fun seed(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null
        val now = System.currentTimeMillis()
        id = dao.insert(Folder(name = "Trip", given = "Townname Trip December 2026", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = Long.MAX_VALUE / 2,
            said = "Your rental car is booked: pick-up on Sunday 27 December at Rentacar Example Townname Station, return on Sunday 3 January."))
        val mails = listOf("relay-rentacar-booked.eml", "relay-rentacar-pickup.eml").mapIndexed { i, file ->
            val p = Mime.parse(javaClass.getResource("/$file")!!.readBytes())
            val (name, from) = Mime.address(p.header("from"))
            val j = Forwarded.judge(from, name, MailText.header(p.header("subject")), Mime.dateMs(p.header("date")), p.text, Relay.original(p, "lena@home.example", "Other"))
            FolderMail(folderId = id, account = "1", box = "INBOX", uid = i + 1L, messageId = p.header("message-id"), sender = j.sender, senderName = j.name, subject = j.subject,
                at = j.at, text = MailText.clean(p.text), data = p.data, place = FolderMail.IN, readAt = now, filesAt = now)
        }
        dao.insertMails(mails)
        val booked = dao.mailsOnce(id).first { it.uid == 1L }
        // The words of the first mail are read as 11:00 and the booking details say 10:00, so its page shows the note of BookingDiff.
        dao.insertEntries(Bookings.join(booked, emptyList()).map { it.copy(quote = "Pick-up: Sunday, 27 December 2026, 11:00") })
    }

    @After fun clean(): Unit = runBlocking<Unit> { dao.clear(); FolderDesk.start.value = null }

    private fun show(theme: String, scale: Float, what: @androidx.compose.runtime.Composable () -> Unit) = page.setContent {
        val d = LocalDensity.current
        // The configuration says the font scale too, as a phone with that setting does, so that layouts for large text apply.
        val config = android.content.res.Configuration(androidx.compose.ui.platform.LocalConfiguration.current).apply { fontScale = scale }
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale), androidx.compose.ui.platform.LocalConfiguration provides config) { CabooseTheme(theme) { what() } }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        show(theme, scale) { FolderPage(id) {} }
        page.onNodeWithText("Townname Trip December 2026").assertExists()
        page.onNodeWithText("WHERE IT STANDS").assertExists()
        shot("relay-$tag-1-folder")
        page.onAllNodesWithText("Rentacar Example", substring = true).onFirst().assertExists()
        page.onNodeWithText("Your booking 4400112233 is confirmed").performScrollTo(); shot("relay-$tag-2-mails")
        page.onAllNodesWithText("relay.example", substring = true).assertCountEquals(0)
        page.onNodeWithText("Your booking 4400112233 is confirmed").performClick()
        page.onNodeWithText("Your booking number is 4400112233.", substring = true).assertExists()
        page.onAllNodesWithText("Manage this mask", substring = true).assertCountEquals(0)
        page.onAllNodesWithText("Begin Email", substring = true).assertCountEquals(0)
        page.onNodeWithText("The text of the mail says 11:00. The booking details sent with it say 10:00, which Caboose uses.").assertExists()
        shot("relay-$tag-3-mail")
    }

    @Test fun lightNormal() = tour("light", 1f, "light")
    @Test fun darkNormal() = tour("dark", 1f, "dark")
    @Test fun lightLargest() = tour("light", 2f, "light-large")
    @Test fun darkLargest() = tour("dark", 2f, "dark-large")
}
