package app.caboose.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.folders.DoctorFind
import app.caboose.messages.DraftSend
import app.caboose.messages.MsgApp
import app.caboose.messages.saveContact
import app.caboose.share.ShareFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** A button that hands something to another app says so when no app on the phone takes it, and does not pretend it worked. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class NoAppTakesTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()

    /** A phone on which nothing takes an intent. */
    private class Bare(base: Context) : ContextWrapper(base) {
        val started = mutableListOf<Intent>()
        override fun startActivity(intent: Intent) { started += intent; throw ActivityNotFoundException("no app") }
    }

    /** A phone on which an app takes everything. */
    private class Willing(base: Context) : ContextWrapper(base) {
        val started = mutableListOf<Intent>()
        override fun startActivity(intent: Intent) { started += intent }
    }

    private fun sheet(phone: Context, kind: Chips.Kind, intent: Intent, closed: () -> Unit) {
        rule.setContent {
            CabooseTheme("light") {
                CompositionLocalProvider(LocalContext provides phone) {
                    val chips = rememberChips()
                    ChipSheet(ChipState.Held("a chip", null), chips, look = { _, _ -> ChipKinds.Found(kind, intent) }, onClose = closed)
                }
            }
        }
    }

    private val rows = listOf(
        Triple(Chips.Kind.Phone, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", "0301234567", null)), "Call"),
        Triple(Chips.Kind.Address, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=Pier+Street+12")), "Open in Maps"),
        Triple(Chips.Kind.Email, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", "sam@example.com", null)), "Write an email"),
        Triple(Chips.Kind.Date, Intent(Intent.ACTION_INSERT, Uri.parse("content://com.android.calendar/events")), "Add to calendar"),
    )

    private fun saysSoAndStaysOpen(n: Int) {
        val (kind, intent, label) = rows[n]
        val phone = Bare(app); var closed = 0
        sheet(phone, kind, intent) { closed++ }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount(label) > 0 }
        rule.onNodeWithText(label).performClick()
        rule.onNodeWithText(ShareFiles.NO_APP).assertExists()
        assertEquals(label, 1, phone.started.size)
        assertEquals("$label: the sheet stays, so the line is read where it was tapped", 0, closed)
    }

    @Test fun theCallRowSaysSoWhenNoAppTakesIt() = saysSoAndStaysOpen(0)
    @Test fun theMapRowSaysSoWhenNoAppTakesIt() = saysSoAndStaysOpen(1)
    @Test fun theMailRowSaysSoWhenNoAppTakesIt() = saysSoAndStaysOpen(2)
    @Test fun theCalendarRowSaysSoWhenNoAppTakesIt() = saysSoAndStaysOpen(3)

    @Test fun aRowThatWorksClosesTheSheetAndSaysNothing() {
        val phone = Willing(app); var closed = 0
        sheet(phone, Chips.Kind.Phone, rows[0].second) { closed++ }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Call") > 0 }
        rule.onNodeWithText("Call").performClick()
        assertEquals(1, closed)
        assertEquals(1, phone.started.size)
        rule.onNodeWithText(ShareFiles.NO_APP).assertDoesNotExist()
    }

    @Test fun theMapOfADoctorAndTheWhatsAppOfADraftAndTheContactSaySoToo() {
        ShadowToast.reset()
        val bare = Bare(app)
        openMaps(bare, DoctorFind.CandidateInfo(name = "Dr Beispiel", address = "Pier Street 12, Kessling"))
        assertEquals(ShareFiles.NO_APP, ShadowToast.getTextOfLatestToast())
        ShadowToast.reset()
        // WhatsApp is not installed in the test phone, so there is no app to open.
        DraftSend.openApp(app, MsgApp.WhatsApp)
        assertEquals(ShareFiles.NO_APP, ShadowToast.getTextOfLatestToast())
        ShadowToast.reset()
        assertFalse(saveContact(bare, "0301234567"))
        ShareFiles.startOrSay(bare, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), false)
        assertEquals(1, ShadowToast.shownToastCount())
        assertEquals(ShareFiles.NO_APP, ShadowToast.getTextOfLatestToast())
    }

    @Test fun aHandOverThatWorksSaysNothing() {
        ShadowToast.reset()
        val ok = Willing(app)
        assertTrue(ShareFiles.startOrSay(ok, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), false))
        assertEquals(0, ShadowToast.shownToastCount())
    }

    @Test fun anAppThatRefusesTheHandOverDoesNotCrashAndTheLineIsRead() {
        ShadowToast.reset()
        val refusing = object : ContextWrapper(app) { override fun startActivity(intent: Intent) { throw SecurityException("refused") } }
        assertFalse(ShareFiles.startOrSay(refusing, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), false))
        assertEquals(ShareFiles.NO_APP, ShadowToast.getTextOfLatestToast())
        var closed = 0
        sheet(refusing, Chips.Kind.Phone, rows[0].second) { closed++ }
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Call") > 0 }
        rule.onNodeWithText("Call").performClick()
        rule.onNodeWithText(ShareFiles.NO_APP).assertExists()
        assertEquals(0, closed)
    }

    @Test fun aStartFromTheApplicationContextWorks() {
        assertTrue(ShareFiles.start(app, Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")), false))
        val sent = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
        assertTrue(sent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun theLineGoesWhenAnotherRowIsTapped() {
        sheet(Bare(app), Chips.Kind.Phone, rows[0].second) {}
        rule.waitUntil(5_000) { rule.onAllNodesWithTextCount("Call") > 0 }
        rule.onNodeWithText("Call").performClick()
        rule.onNodeWithText(ShareFiles.NO_APP).assertExists()
        rule.onNodeWithText("Copy").performClick()
        rule.onNodeWithText(ShareFiles.NO_APP).assertDoesNotExist()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(t: String) =
        onAllNodes(androidx.compose.ui.test.hasText(t)).fetchSemanticsNodes().size
}
