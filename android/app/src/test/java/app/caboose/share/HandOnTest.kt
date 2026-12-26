package app.caboose.share

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.bills.BankApps
import app.caboose.bills.Bill
import app.caboose.data.MediaItem
import app.caboose.folders.FolderFile
import app.caboose.ui.OneSheet
import app.caboose.ui.PanelLogic
import app.caboose.ui.Report
import app.caboose.ui.openElsewhere
import app.caboose.ui.openStored
import app.caboose.ui.shareAudio
import app.caboose.ui.shareFile
import app.caboose.ui.shareImage
import app.caboose.ui.shareSkills
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File

/** From a share button to the other app: it can read the bytes, or the person reads which step failed. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class HandOnTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    // The test itself holds the main thread, so what hops there runs in place.
    @Before fun main() { Dispatchers.setMain(Dispatchers.Unconfined); forgetProviderPaths() }
    @After fun back() = Dispatchers.resetMain()

    /** A phone whose other apps take everything, or nothing. */
    private class Phone(base: Context, val takes: Boolean, val mail: Boolean = true) : ContextWrapper(base) {
        val started = mutableListOf<Intent>()
        override fun startActivity(intent: Intent) { if (!takes || !mail && intent.action == Intent.ACTION_SENDTO)throw ActivityNotFoundException("no app"); started += intent }
    }

    private fun sound() = File(app.cacheDir, "audio").apply { mkdirs() }.resolve("read_1.wav").apply { writeBytes(ByteArray(64) { it.toByte() }) }

    @Test fun aRecordingArrivesWithItsBytes() = runBlocking {
        val phone = Phone(app, true); val f = sound()
        assertNull(shareAudio(phone, f.path, "The Old Bridge", null))
        @Suppress("DEPRECATION") val sent = phone.started.single().getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        @Suppress("DEPRECATION") val uri = sent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertEquals("The Old Bridge.wav", uri.lastPathSegment)
        assertArrayEquals(f.readBytes(), app.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
    }

    @Test fun aRecordingThatDoesNotGoSaysWhy() = runBlocking {
        assertEquals(ShareFiles.NO_APP, shareAudio(Phone(app, false), sound().path, "The Old Bridge", null))
        assertEquals("Could not share the recording.", shareAudio(Phone(app, true), "/gone/read_2.wav", "The Old Bridge", null))
    }

    @Test fun aPictureThatDoesNotGoSaysWhy() {
        val picture = File(app.filesDir, "media").apply { mkdirs() }.resolve("a.png").apply { writeText("x") }
        shareImage(Phone(app, false), picture.path)
        assertEquals(ShareFiles.NO_APP, ShadowToast.getTextOfLatestToast())
        shareImage(Phone(app, true), "/elsewhere/a.png")
        assertEquals("Could not make the file to share.", ShadowToast.getTextOfLatestToast())
    }

    @Test fun aBillWithNoPictureSaysThatAndNotThatTheBankDidNotOpen() = runBlocking {
        val noAccount = Bill(payee = "Stromwerk Beispiel", amount = "84.00", currency = "EUR")
        assertEquals("The payment picture could not be made.", BankApps.handPicture(Phone(app, true), "com.example.bank", noAccount, pdf = false, temp = null))
    }

    @Test fun aFileThatIsGoneOrThatNoAppTakesSaysWhy() {
        val unmade = "Could not make the file to share."; val gone = "This file is no longer on this phone."
        val kept = File(app.filesDir, "media").apply { mkdirs() }.resolve("note.pdf").apply { writeText("x") }
        fun file(path: String) = PanelLogic.ChatFile("k", "note.pdf", "Audio", path, from = "You")
        fun item(path: String) = MediaItem("f1", path, "note.pdf", "application/pdf", 1, 0)
        val row = FolderFile(folderId = 1, mailId = 1, name = "ticket.pdf", mime = FolderFile.PDF, size = 1)
        val lost = File(app.filesDir, "media/lost.pdf")
        fun toast(say: (Phone) -> Unit, takes: Boolean): String? { ShadowToast.reset(); val p = Phone(app, takes); say(p); return ShadowToast.getTextOfLatestToast().also { if (it != null) assertEquals(emptyList<Intent>(), p.started) } }

        assertEquals(unmade, toast({ shareFile(it, file(lost.path)) }, true))
        assertEquals(ShareFiles.NO_APP, toast({ shareFile(it, file(kept.path)) }, false))
        assertEquals(gone, toast({ openElsewhere(it, lost, row) }, true))
        assertEquals(unmade, toast({ shareImage(it, lost.path) }, true))
        assertEquals(ShareFiles.NO_APP, toast({ assertEquals(Report.Went.NOWHERE, Report.open(it, Intent(Intent.ACTION_SENDTO), Intent(Intent.ACTION_SEND))) }, false))
        val said = mutableListOf<String>()
        openStored(Phone(app, true), item(lost.path)) { said += it }
        openStored(Phone(app, false), item(kept.path)) { said += it }
        assertEquals(listOf(gone, ShareFiles.NO_APP), said)
        openStored(Phone(app, true), item(kept.path)) { said += it }
        assertEquals(2, said.size)
    }

    /** A phone with apps that take a share and none that takes a mail. */
    @Test fun aReportGoesToTheMailAppAndWithoutOneToTheShareSheet() {
        val d = Report.Draft(words = "The button Paid does nothing.", app = "Caboose 0.21.0, Pixel 9, Android 16")
        fun go(phone: Phone) = Report.open(phone, Report.intent(d, emptyList(), "reports@example.org", mail = true), Report.intent(d, emptyList(), "reports@example.org", mail = false))
        val all = Phone(app, true)
        assertEquals(Report.Went.MAIL, go(all))
        val mail = all.started.single()
        assertEquals(listOf(Intent.ACTION_SENDTO, d.subject, d.mail), listOf(mail.action, mail.getStringExtra(Intent.EXTRA_SUBJECT), mail.getStringExtra(Intent.EXTRA_TEXT)))
        assertArrayEquals(arrayOf("reports@example.org"), mail.getStringArrayExtra(Intent.EXTRA_EMAIL))
        val noMail = Phone(app, true, mail = false)
        assertEquals(Report.Went.SHARE, go(noMail))
        @Suppress("DEPRECATION") val share = noMail.started.single().getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(listOf(Intent.ACTION_SEND, d.mail), listOf(share.action, share.getStringExtra(Intent.EXTRA_TEXT)))
    }

    @Test fun skillsThatDoNotGoSayWhyAndLeavingThePageSaysNothing() = runBlocking {
        val zip = File(app.cacheDir, "skills").apply { mkdirs() }.resolve("a.zip").apply { writeText("x") }
        val said = mutableListOf<String>()
        assertTrue(shareSkills(Phone(app, true), { said += it }) { zip }); assertEquals(emptyList<String>(), said)
        assertFalse(shareSkills(Phone(app, false), { said += it }) { zip })
        assertFalse(shareSkills(Phone(app, true), { said += it }) { throw java.io.IOException("full") })
        assertEquals(listOf(ShareFiles.NO_APP, "Could not make the file to share."), said)
        val begun = CompletableDeferred<Unit>()
        val leaving = launch { shareSkills(Phone(app, true), { said += it }) { begun.complete(Unit); awaitCancellation() } }
        begun.await(); leaving.cancelAndJoin()
        assertEquals(2, said.size)
    }

    @Test fun aSecondTapOpensNoSecondSheet() = runBlocking {
        val made = CompletableDeferred<Unit>(); val covered = CompletableDeferred<Unit>(); var opened = 0
        val sheet = OneSheet(CoroutineScope(coroutineContext + Dispatchers.Unconfined)) { covered.await() }
        fun tap() = sheet.open { made.await(); opened++; true }
        tap(); tap(); made.complete(Unit); tap()
        assertEquals("while the file is made and while the sheet comes up", 1, opened)
        covered.complete(Unit); tap()
        assertEquals("after the sheet was there", 2, opened)
    }
}
