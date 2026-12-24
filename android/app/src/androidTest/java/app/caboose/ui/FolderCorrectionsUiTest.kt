package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * An invented claim of three mails. The person said which number is the complaint and which the case, took out a name and did the step,
 * and the two later mails name the same numbers under other labels, one doubtful, and ask for the step again. Each number shows once, as the
 * person named it, their turn stays done, and the step asked again strikes nothing. Both numbers stand on top, where a long press or the
 * screen reader puts them right. With `shots` as an instrumentation argument, each screen is also kept as a picture.
 */
class FolderCorrectionsUiTest {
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
        val now = System.currentTimeMillis(); val fixed = at(-5)
        // The app's own words stand on top, so that no model is asked.
        id = dao.insert(Folder(name = "Frame claim", state = Folder.KEPT, createdAt = at(-6), checkedAt = now, seenAt = at(-5, 10), said = Folder.NONE))
        val v = "claims@veloworks.example"; val subject = "Complaint C-30117 - case 77810452"
        fun mail(uid: Long, days: Long, text: String) = FolderMail(folderId = id, account = "1", box = "INBOX", uid = uid, sender = v, senderName = "Velo Works", subject = if (uid == 1L) subject else "Re: $subject", at = at(days), text = text,
            place = FolderMail.IN, readAt = at(days, 10), filesAt = now)
        dao.insertMails(listOf(
            mail(1, -6, "We registered your complaint C-30117.\nYour case number is 77810452.\nVelo Works, claims desk\nPlease back up the bike computer before you bring it."),
            mail(2, -4, "Thank you, we have the bike.\nYour case 77810452 is with our workshop.\nPlease back up the bike computer before you bring it."),
            mail(3, -2, "Your complaint C-30117 is accepted.\nVelo Works, claims desk\nThe new frame comes on ${FolderState.on(today.plusDays(5)).substringAfter(' ')}.")))
        val (one, two, three) = dao.mailsOnce(id).sortedBy { it.at }
        fun number(n: Long, m: FolderMail, value: String, label: String, words: String, quote: String) = FolderEntry(id = n, folderId = id, kind = "number", label = label, words = words, value = value, quote = quote, sourceId = m.id, at = m.at)
        fun step(n: Long, m: FolderMail) = FolderEntry(id = n, folderId = id, kind = "step", who = "person", words = "Back up the bike computer", quote = "Please back up the bike computer before you bring it.", sourceId = m.id, at = m.at)
        val l = listOf(
            number(1, one, "C-30117", "other", "Complaint ID", "We registered your complaint C-30117.").copy(fix = FolderEntry.MINE, fixedAt = fixed, was = "C-30117"),
            number(2, one, "77810452", "case", "Case number", "Your case number is 77810452.").copy(fix = FolderEntry.MINE, fixedAt = fixed, was = "77810452"),
            FolderEntry(id = 3, folderId = id, kind = "person", words = "The bike shop", value = "Velo Works", quote = "Velo Works, claims desk", sourceId = one.id, at = one.at, fix = FolderEntry.GONE, fixedAt = fixed),
            step(4, one),
            FolderEntry(id = 5, folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did("Back up the bike computer"), quote = "Done", source = FolderEntry.SAID, sourceId = -fixed, at = fixed, fix = FolderEntry.MINE, fixedAt = fixed),
            // The model quoted the subject, which the text does not have.
            number(6, two, "C-30117", "case", "Case number", "Re: $subject").copy(doubt = FolderEntry.COMPARE),
            number(7, two, "77810452", "account", "Customer account", "Your case 77810452 is with our workshop."),
            step(8, two),
            number(9, three, "C-30117", "case", "Case number", "Your complaint C-30117 is accepted."),
            FolderEntry(id = 10, folderId = id, kind = "person", words = "Claims desk", value = "Velo Works", quote = "Velo Works, claims desk", sourceId = three.id, at = three.at),
            FolderEntry(id = 11, folderId = id, kind = "deadline", words = "New frame", value = today.plusDays(5).toString(), quote = three.text.lines().last(), sourceId = three.id, at = three.at))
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
        // The step done before the later mail asked again leaves the turn with the others.
        page.onNodeWithText("Waiting for Velo Works", substring = true).assertExists()
        // The step asked again in the same words is news, without a struck line of itself.
        page.onAllNodesWithContentDescription("Before: Back up the bike computer", useUnmergedTree = true).assertCountEquals(0)
        shot("corr-$tag-1-top")
        page.onAllNodesWithText("Back up the bike computer").onFirst().performScrollTo(); shot("corr-$tag-1-news")
        // Only the case number is a row field on top; the complaint ID (other) stays in Numbers and people.
        page.onAllNodesWithText("Case number 77810452").assertCountEquals(1)
        page.onAllNodesWithText("Complaint ID C-30117").assertCountEquals(0)
        page.onAllNodesWithText("NUMBERS AND PEOPLE").assertCountEquals(1)
        page.onAllNodesWithText("Customer account").assertCountEquals(0)
        page.onAllNodesWithText("Velo Works").assertCountEquals(0)
        page.onAllNodesWithText("Compare").assertCountEquals(0); page.onAllNodesWithText("New. Check it").assertCountEquals(0)
        // The complaint ID is corrected from the sheet that a hold on its row opens.
        page.onNodeWithContentDescription("Complaint ID, C-30117, copies").performScrollTo().performTouchInput { longClick() }
        page.waitUntil(5_000) { page.onAllNodesWithText("Edit").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Edit").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("What is right?", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("What is right?", ignoreCase = true).assertExists(); page.onNodeWithContentDescription("Name").assertExists()
        shot("corr-$tag-2-name")
        page.onNodeWithContentDescription("Number").performTextReplacement("C-30118")
        page.onNodeWithText("Save").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("C-30118").fetchSemanticsNodes().isNotEmpty() }
        // The old number is only in the words of the mails.
        page.onAllNodesWithText("Complaint ID C-30117").assertCountEquals(0); page.onAllNodesWithText("C-30117").assertCountEquals(0)
        val held = runBlocking { FolderState(dao.mailsOnce(id), dao.entriesOnce(id)) }
        assertEquals("the stored correction", listOf("C-30118" to "Complaint ID", "77810452" to "Case number"), held.numbers.map { it.value to FolderWords.label(it) })
        assertTrue(held.numbers.all { it.mine })
        shot("corr-$tag-3-fixed")
        // A chip on top copies with a tap and is put right with a long press, which the screen reader offers as an action of its own.
        val chip = page.onNodeWithText("Case number 77810452")
        chip.assert(SemanticsMatcher("correct it") { it.config.getOrNull(SemanticsActions.OnLongClick)?.label == "correct it" })
        chip.performScrollTo().performTouchInput { longClick() }
        page.onNodeWithText("What is right?", ignoreCase = true).assertExists(); page.onNodeWithContentDescription("Number").assert(hasText("77810452"))
        shot("corr-$tag-4-case")
    }

    @Test fun lightNormal() = tour("light", 1f, "light")
    @Test fun darkNormal() = tour("dark", 1f, "dark")
    @Test fun lightLargest() = tour("light", 2f, "light-large")
    @Test fun darkLargest() = tour("dark", 2f, "dark-large")
}
