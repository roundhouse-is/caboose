package app.caboose.ui

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.remind.PlainReminder
import app.caboose.work.Notif
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Notices are asked for once, at a due item; other screens show one quiet line with no second button. */
class NoticeQuietUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)

    @Before fun setUp() {
        assertFalse("a fresh install has no notice permission yet", Notif.canPost(ctx))
        ctx.getSharedPreferences("folder_watch", Context.MODE_PRIVATE).edit().putBoolean("asked", true).commit()
    }

    @After fun tearDown() {
        runBlocking { dao.clear() }
        FolderDesk.start.value = null
        ctx.getSharedPreferences("folder_watch", Context.MODE_PRIVATE).edit().putBoolean("asked", false).commit()
    }

    @Test fun theFolderRemindersCardKeepsOneQuietLineAndNoSecondAllowButton() {
        val id = runBlocking {
            val now = System.currentTimeMillis()
            val id = dao.insert(Folder(name = "My laptop repair", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", who = "person", words = "Reply to the workshop", due = java.time.LocalDate.now().toString(), quote = "Can you confirm?", at = now)))
            id
        }
        page.setContent { CabooseTheme("light") { FolderPage(id) {} } }
        page.waitUntil(5_000) { page.onAllNodesWithText("Reminders").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Android hides the notices of Caboose, so reminders only show here.").performScrollTo().assertExists()
        page.onAllNodesWithText("Allow notices").assertCountEquals(0)
    }

    @Test fun theTimetableReminderCardKeepsOneQuietLineAndNoAllowButton() {
        page.setContent {
            CabooseTheme("light") { ReminderList(listOf(PlainReminder(id = 1, text = "Call the dentist", at = System.currentTimeMillis()))) }
        }
        page.waitUntil(5_000) { page.onAllNodesWithText("REMINDERS").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Android hides the notices of Caboose, so a reminder only shows here.").assertExists()
        page.onAllNodesWithText("Allow notices").assertCountEquals(0)
    }
}
