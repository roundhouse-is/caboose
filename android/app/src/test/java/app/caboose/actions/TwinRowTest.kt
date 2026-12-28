package app.caboose.actions

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.docs.DocText
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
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
        db.reminders().clear()
        val f = folders.insert(Folder(name = "New folder", given = "Margaret", state = Folder.KEPT, createdAt = 1_000, checkedAt = 1_000, seenAt = 1_000))
        val paper = folders.insertMail(FolderMail(folderId = f, account = "", box = "", uid = 0, sender = "", subject = "Letter", at = 1_000, text = "Elm Water, case 48213377. Send it.", place = FolderMail.IN, readAt = 1_000, paper = FolderMail.CAMERA))
        folders.insertEntries(listOf(FolderEntry(folderId = f, kind = "step", words = "Send the form back", who = "person", due = "$today", quote = "Send it.", sourceId = paper, at = 1_000)))
        db.dao().upsert(Conversation("twin", "Letter", 1_000, 1_000))
        val dir = java.io.File(ctx.cacheDir, "twin").apply { mkdirs() }
        fun page(text: String) = dir.resolve("words.txt").writeText(DocText.ofPages(listOf(text)).encode())
        val letter = LetterNote(Letter("Elm Water", items = listOf(LetterItem(LetterItem.DO, "Send the form back", value = "$today", quote = "Send it."))), words = "words.txt")
        val m = db.dao().insert(letter.row("twin", 1_000, dir.resolve("words.txt").path))
        suspend fun rows() = ActionsStore.snapshot(ctx, db, gates = emptyList(), mailAccounts = emptyList()).rows
        page("Elm Water, case 48213378. Send it."); assertEquals("another letter", 2, rows().size)
        page("Elm Water, case 48213377. Send it."); val row = rows().single()
        suspend fun card() = LetterNote.of(db.dao().message(m)!!)!!.doneOn
        assertEquals(ActionKind.FOLDER_STEP, row.input.kind); assertEquals("Margaret", row.input.fromName)
        val undo = ActionsStore.done(ctx, row, db)
        assertNotNull(undo); assertEquals("$today", card()); assertEquals(2, folders.entriesOnce(f).size)
        undo!!(); assertNull(card()); assertEquals(1, folders.entriesOnce(f).size)
    }
}
