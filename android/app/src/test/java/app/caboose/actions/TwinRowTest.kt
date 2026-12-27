package app.caboose.actions

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.letters.Letter
import app.caboose.letters.LetterItem
import app.caboose.letters.LetterNote
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** A letter scanned in a chat that is in a folder too. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TwinRowTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()

    /** The other tests read the same database. */
    @After fun tidy() = runBlocking { FolderDesk.dao(ctx).clear(); AppDb.get(ctx).dao().let { it.clearMessages(); it.clearConversations() } }

    @Test fun doneEndsBothAndUndoOpensBoth() = runBlocking {
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        val db = AppDb.get(ctx); val folders = FolderDesk.dao(ctx); val today = LocalDate.now()
        val f = folders.insert(Folder(name = "New folder", given = "Margaret", state = Folder.KEPT, createdAt = 1_000, checkedAt = 1_000, seenAt = 1_000))
        folders.insertEntries(listOf(FolderEntry(folderId = f, kind = "step", words = "Send the form back", who = "person", due = "$today", quote = "Send it.", source = FolderEntry.SAID, sourceId = -1, at = 1_000, fix = FolderEntry.MINE, fixedAt = 1_000)))
        val step = folders.entriesOnce(f).single().id
        db.dao().upsert(Conversation("twin", "Letter", 1_000, 1_000))
        val letter = LetterNote(Letter("Elm Water", items = listOf(LetterItem(LetterItem.DO, "Send the form back", value = "$today", quote = "Send it."))))
        val m = db.dao().insert(letter.row("twin", 1_000, null))
        fun input(id: String, kind: ActionKind, target: ActionTarget) = ActionInput(id, kind, "Send the form back", "", "", 1_000, today, target = target)
        val row = ActionRules.build(listOf(input("l", ActionKind.LETTER_STEP, ActionTarget.LetterStep(m, 0, 0)), input("f", ActionKind.FOLDER_STEP, ActionTarget.FolderStep(f, step))), today).rows.single()
        suspend fun card() = LetterNote.of(db.dao().message(m)!!)!!.doneOn
        assertEquals("f", row.id)
        val undo = ActionsStore.done(ctx, row, db)
        assertNotNull(undo); assertEquals("$today", card()); assertEquals(2, folders.entriesOnce(f).size)
        undo!!(); assertNull(card()); assertEquals(1, folders.entriesOnce(f).size)
    }
}
