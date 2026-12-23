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
import app.caboose.ui.shareAudio
import app.caboose.ui.shareImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    private class Phone(base: Context, val takes: Boolean) : ContextWrapper(base) {
        val started = mutableListOf<Intent>()
        override fun startActivity(intent: Intent) { if (!takes) throw ActivityNotFoundException("no app"); started += intent }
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
}
