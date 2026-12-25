package app.caboose.ui

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MainActivity
import app.caboose.data.AppLock
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderStart
import app.caboose.folders.HealthWords
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailState
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** A way out of a new folder, to Settings or a mailbox, comes back to the same step with everything chosen and typed. Invented data. */
class DetourUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var scenario: ActivityScenario<MainActivity>? = null
    /** The look of the pictures that are taken now. */
    private var look = "light-normal"

    @Before fun clean() = wipe()
    @After fun tidy() { scenario?.close(); textSize(1f); wipe() }

    private fun wipe() = runBlocking<Unit> {
        shell("locksettings clear --old 1379")
        FolderDesk.dao(ctx).clear(); FolderDesk.start.value = null; Links.wanted.value = null
        MailHub.accounts(ctx).let { l -> l.all.forEach { l.remove(it.id) } }
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), onboarded = true, theme = "light", lockOn = true) }
    }
    private var scale = 1f
    /** The size for the next [launch], which waits until its activity has it. Android can lose one that is set back and forth at once. */
    private fun textSize(to: Float) { if (to != scale) shell("settings put system font_scale $to"); scale = to }
    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
    private fun launch(start: FolderStart?, before: () -> Unit = {}) {
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        rule.waitUntil(10_000) { var has = 0f; scenario!!.onActivity { has = it.resources.configuration.fontScale }; has == scale }
        rule.waitForIdle()
        inst.runOnMainSync { before(); FolderDesk.start.value = start }
    }
    private fun lockThePhone() { shell("locksettings set-pin 1379"); assumeTrue("this phone took no screen lock", AppLock.hasScreenLock(ctx)) }
    private fun box(address: String) = MailHub.accounts(ctx).save(MailAccount(address = address, imapHost = "imap.post.example", smtpHost = "smtp.post.example", secret = "invented"), "", System.currentTimeMillis())
    private fun waits(text: String) = try { rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: ComposeTimeoutException) { throw AssertionError("no \"$text\" among " + rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString() }, e) }
    private fun gone(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes().isEmpty() }
    private fun tap(text: String) { waits(text); rule.onNodeWithText(text).performScrollTo().performClick() }
    private fun arrow() = rule.onNodeWithContentDescription("Back").performClick()
    private fun back() { rule.waitForIdle(); shell("input keyevent KEYCODE_BACK") }
    /** Out of the window of the app, which is drawn again for it. A picture of the whole screen can still show the page before. */
    private fun shot(name: String) {
        if (!shots) return
        val b = rule.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("detour-$look-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Light and dark, normal and largest text. The tests alone take the first. */
    @Test fun picturesInEveryLook() {
        assumeTrue("only with shots", shots)
        for (theme in listOf("light", "dark")) for (text in listOf("normal", "largest")) for (detour in listOf(::yourHealthIsThereAgainAfterTheLock, ::yourBillsKeepsItsMailboxesAfterASignIn)) {
            scenario?.close(); wipe(); textSize(if (text == "largest") 2f else 1f); look = "$theme-$text"
            runBlocking { Prefs.get(ctx).update { it.copy(theme = theme) } }
            detour()
        }
    }

    @Test fun yourHealthIsThereAgainAfterTheLock() {
        lockThePhone(); launch(FolderStart(healthCard = true))
        waits(HealthWords.START_LOCK_ON); shot("health-1")
        tap(HealthWords.OPEN_SETTINGS)
        waits(HealthWords.LOCK_SWITCH); shot("health-2-lock")
        // The switch asks for the lock of the phone first, which no test can give.
        runBlocking { Prefs.get(ctx).update { it.copy(lockOn = false) } }
        back()
        waits(HealthWords.START_TEXT); gone(HealthWords.START_LOCK_ON); shot("health-3-back")
    }

    @Test fun whoseHealthKeepsTheNameWhenThePhoneIsTurned() {
        lockThePhone(); launch(FolderStart(healthSomeone = true, healthPatient = "Mum"))
        tap(HealthWords.OPEN_SETTINGS); waits(HealthWords.LOCK_SWITCH)
        scenario!!.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        rule.waitUntil(10_000) { var wide = false; scenario!!.onActivity { wide = it.hasWindowFocus() && it.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }; wide }
        waits(HealthWords.LOCK_SWITCH); back()
        waits("Mum")
    }

    @Test fun yourBillsKeepsItsMailboxesAfterASignIn() {
        val works = box("mara@post.example"); val out = box("mara@work.example")
        launch(FolderStart(step = 2, bills = true, boxes = setOf(works.id), months = 12)) { out.setState(MailState.NeedsSignIn, System.currentTimeMillis()) }
        waits("Where to look?"); shot("bills-1")
        tap("Sign in again"); waits("Approvals, all mail accounts"); gone("Where to look?"); shot("bills-2-sign-in")
        arrow()
        waits("Where to look?"); shot("bills-3-back"); rule.onNode(isToggleable() and (hasText("mara@post.example", substring = true) or hasContentDescription("mara@post.example", substring = true))).assertIsOn()
        assertEquals(setOf(works.id), FolderDesk.start.value?.boxes)
    }

    @Test fun aFirstMailboxLeadsBackToTheStepThatAskedForIt() {
        launch(FolderStart(step = 2, about = "Flat deposit", months = 12))
        tap("Connect mail"); waits("Add an account")
        back()
        waits("Where to look?")
        assertEquals("Flat deposit", FolderDesk.start.value?.about)
    }

    /** Connections that the person opened: a mailbox from a notice comes up in it, and back leads to its list. */
    @Test fun aMailboxOverOpenConnectionsLeadsBackToTheList() {
        val box = box("mara@post.example"); box("mara@work.example")
        launch(null) { Links.wanted.value = Place.Connections() }
        val list = "Add another mailbox"; waits(list)
        inst.runOnMainSync { Links.wanted.value = Place.Mail(box.id) }
        waits("Approvals, all mail accounts"); gone(list); back()
        waits(list)
    }

    /** Its page fades out with what it showed, not blank, and takes no more taps. */
    @Test fun aNewFolderKeepsItsWordsOnTheWayOut() {
        launch(null)
        inst.runOnMainSync { FolderDesk.start.value = FolderStart(about = "Flat deposit") }
        scenario!!.onActivity { a -> a.setContent { CabooseTheme("light") { NewFolderPage() } } }
        waits("What is it about?")
        inst.runOnMainSync { FolderDesk.start.value = null }
        rule.waitForIdle(); waits("What is it about?")
        rule.onNodeWithText("My laptop repair").performClick()
        waits("Flat deposit"); assertEquals(null, FolderDesk.start.value)
    }
}
