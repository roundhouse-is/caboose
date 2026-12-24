package app.caboose.ui

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.bills.BillBuild
import app.caboose.data.AppDb
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailHub
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.abs

/**
 * Screenshots for Your bills slice 7 (Mail and statements), light and dark, normal and largest text.
 * Captures all 9 states using full-window screenshots so dialogs and bottom sheets are visible.
 * Checks that no `@` email address is shown as a source on list, case, or statement screens.
 */
class BillsMailShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private var folderId by mutableLongStateOf(0L)
    private var mode by mutableStateOf("mail")
    private var theme by mutableStateOf("light")
    private var scale by mutableFloatStateOf(1f)
    private var selectedCase by mutableStateOf<Long?>(null)
    private var openWrite by mutableStateOf(false)

    @Before fun clean(): Unit = runBlocking {
        Locale.setDefault(Locale.US)
        dao.clear()
        AppDb.get(ctx).mailReads().clear()
        FolderReadStatus.clear()
        FolderDesk.start.value = null
        FolderDesk.openWhere.value = null
        FolderDesk.openStatement.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), onboarded = true, theme = "light") }
    }

    @After fun tidy(): Unit = runBlocking {
        setFontScale(1f)
        dao.clear()
        AppDb.get(ctx).mailReads().clear()
        FolderReadStatus.clear()
        FolderDesk.start.value = null
        FolderDesk.openWhere.value = null
        FolderDesk.openStatement.value = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
    }

    private fun shell(cmd: String): String {
        val p = inst.uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun setFontScale(value: Float) {
        shell("settings put system font_scale $value")
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            if (abs(ctx.resources.configuration.fontScale - value) < 0.05f) return
            SystemClock.sleep(40)
        }
        error("Timed out waiting for font_scale $value")
    }

    private fun shot(name: String) {
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
        page.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun assertNoEmailSource() {
        val nodes = page.onAllNodes(hasText("@", substring = true)).fetchSemanticsNodes()
        assertFalse("Unexpected email address on screen: ${nodes.map { it.config }}", nodes.isNotEmpty())
    }

    private fun waitText(text: String) {
        page.waitUntil(8_000) {
            page.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun openCase(caseMatch: String, folderId: Long): Long = runBlocking {
        val state = FolderState(dao.mailsOnce(folderId), dao.entriesOnce(folderId))
        val today = java.time.LocalDate.now()
        BillCases.of(state, java.time.ZoneId.systemDefault(), today).first { it.name.contains(caseMatch) }.id
    }

    private fun waitGone(text: String) {
        page.waitUntil(8_000) {
            page.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun runCombo(t: String, s: Float, tag: String) {
        theme = t; scale = s; selectedCase = null; openWrite = false
        setFontScale(s)
        val idMail = BillBuild.mailFolder(ctx, "mail", t)
        folderId = idMail
        mode = "mail"
        page.setContent {
            CabooseTheme(theme) {
                when (mode) {
                    "start-mail" -> NewFolderHost()
                    else -> key(folderId) { FolderPage(folderId) {} }
                }
            }
        }
        waitText("Mail checked today")
        assertNoEmailSource()
        shot("android-mail-list-$tag")
        page.onAllNodesWithText("All bills", substring = true).onLast().performScrollTo()
        assertNoEmailSource()
        assertFalse("Squashed mail body shown", page.onAllNodesWithText("Zahlungserinnerung Invoice", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertFalse("Squashed receipt body shown", page.onAllNodesWithText("Thank you for your payment", substring = true).fetchSemanticsNodes().isNotEmpty())
        waitText("Reminder 1, pay by")
        shot("android-mail-list-mails-$tag")

        // mail-slow
        val idSlow = BillBuild.mailFolder(ctx, "mail-slow", t)
        folderId = idSlow
        waitText("Gmail is slow to answer")
        assertNoEmailSource()
        shot("android-mail-slow-$tag")

        // where-to-look (both on, then one turned off)
        val idWhere = BillBuild.mailFolder(ctx, "mail-where", t)
        folderId = idWhere
        waitText("Where to look")
        shot("android-where-to-look-$tag")
        page.onAllNodesWithText("Posteo", substring = true).onLast().performScrollTo().performClick()
        waitText("Off")
        shot("android-where-to-look-$tag-off")
        shell("input keyevent KEYCODE_BACK")
        waitGone("Where to look")

        // statement (2 matches, reading, empty, error)
        val idStmt = BillBuild.mailFolder(ctx, "statement", t)
        folderId = idStmt
        waitText("From your statement")
        assertNoEmailSource()
        shot("android-statement-$tag")
        page.onAllNodesWithText("Cancel").onLast().performScrollTo().performClick()
        waitGone("From your statement")

        folderId = BillBuild.mailFolder(ctx, "statement-reading", t)
        waitText("Reading your statement")
        assertNoEmailSource()
        shot("android-statement-reading-$tag")

        folderId = BillBuild.mailFolder(ctx, "statement-empty", t)
        waitText("No open bills matched")
        assertNoEmailSource()
        shot("android-statement-empty-$tag")
        page.onAllNodesWithText("Close").onLast().performScrollTo().performClick()
        waitGone("No open bills matched")

        folderId = BillBuild.mailFolder(ctx, "statement-error", t)
        waitText("Your server did not answer")
        assertNoEmailSource()
        shot("android-statement-error-$tag")
        page.onAllNodesWithText("Close").onLast().performScrollTo().performClick()
        waitGone("Your server did not answer")

        // case-paid-mail
        val idCases = BillBuild.mailFolder(ctx, "mail", t)
        folderId = idCases
        waitText("All bills")
        page.onAllNodesWithText("All bills", substring = true).onLast().performScrollTo().performClick()
        waitText("Stromwerk Beispiel")
        page.onAllNodesWithText("Stromwerk Beispiel", substring = true).onLast().performScrollTo().performClick()
        waitText("Payment confirmation")
        assertNoEmailSource()
        shot("android-case-paid-mail-$tag")
        page.onAllNodesWithText("Payment confirmation", substring = true).onLast().performScrollTo()
        assertNoEmailSource()
        shot("android-case-paid-mail-steps-$tag")
        page.onAllNodesWithContentDescription("Back to Your bills").onLast().performClick()
        waitGone("Payment confirmation")

        // case-paid-statement
        waitText("Funkwelle Mobil")
        page.onAllNodesWithText("Funkwelle Mobil", substring = true).onLast().performScrollTo().performClick()
        waitText("in your statement")
        assertNoEmailSource()
        assertFalse("A paid bill that names no contract says nothing of an end", page.onAllNodesWithText("How to end it", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty())
        assertFalse("End date not known shown under How to end it", page.onAllNodes(hasText("End date not known", substring = true) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().isNotEmpty())
        shot("android-case-paid-statement-$tag")
        page.onAllNodesWithContentDescription("Back to Your bills").onLast().performClick()
        page.waitUntil(8_000) { page.onAllNodesWithContentDescription("Back to Your bills").fetchSemanticsNodes().size == 1 }
        page.onAllNodesWithContentDescription("Back to Your bills").onLast().performClick()
        page.waitUntil(8_000) {
            page.onAllNodesWithContentDescription("Back to Your bills").fetchSemanticsNodes().isEmpty()
        }

        // case-again
        waitText("Praxis Dr. Muster")
        page.onAllNodesWithText("Praxis Dr. Muster", substring = true).onLast().performScrollTo().performClick()
        waitText("I paid, write to them")
        assertNoEmailSource()
        shot("android-case-again-$tag")

        // paid-write sheet + post-tap approval confirmation card
        page.onAllNodesWithText("I paid, write to them").onFirst().performScrollTo().performClick()
        waitText("Write to Praxis Dr. Muster")
        shot("android-paid-write-$tag")
        page.onAllNodesWithText("Send mail").onLast().performScrollTo().performClick()
        waitText("Send this email?")
        shot("android-paid-write-confirm-$tag")
        page.onAllNodesWithText("Back").onLast().performScrollTo().performClick()
        waitText("Send mail")
        page.onAllNodesWithText("Cancel").onLast().performScrollTo().performClick()
        waitGone("Write to Praxis Dr. Muster")

        // start-mail
        BillBuild.mailFolder(ctx, "start-mail", t)
        mode = "start-mail"
        waitText("Start without mail")
        assertTrue("what the server sees stands under the mailboxes", page.onNodeWithText(BILLS_MAIL).getUnclippedBoundsInRoot().bottom <= page.onAllNodes(isToggleable()).onFirst().getUnclippedBoundsInRoot().top)
        shot("android-start-mail-$tag")
    }

    @Test fun lightNormal() = runCombo("light", 1f, "light-normal")
    @Test fun darkNormal() = runCombo("dark", 1f, "dark-normal")
    @Test fun lightLargest() = runCombo("light", 2f, "light-largest")
    @Test fun darkLargest() = runCombo("dark", 2f, "dark-largest")
}
