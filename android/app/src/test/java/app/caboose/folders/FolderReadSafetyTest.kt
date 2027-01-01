package app.caboose.folders

import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

/** One mail can never take the reading down: an error of the app in one mail, or a crash in an earlier run, leaves that mail with a note and the others read. */
class FolderReadSafetyTest {
    private class Setup(val ask: (String) -> String) {
        val dao = FakeFolders(); val asked = ArrayList<String>()
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, u -> asked += u; ask(u) } }, { 1_000L }, ZoneId.of("UTC"))
        val id = runBlocking { dao.insert(Folder(name = "Townname trip", state = Folder.KEPT, createdAt = 1, checkedAt = 1)) }
        fun mail(uid: Long, sender: String, text: String, why: String = "") = runBlocking {
            dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = uid, sender = sender, senderName = sender, subject = "Booking 4400112233", at = uid, text = text, place = FolderMail.IN, fits = "yes", why = why))
        }
        fun mail(id: Long) = dao.mails.getValue(id)
    }

    @Test fun anErrorInOneMailLeavesANoteAndTheOthersAreRead() = runBlocking {
        val s = Setup { u -> if ("BOOM" in u) throw StackOverflowError() else "{\"entries\":[]}" }
        val bad = s.mail(1, "reply@rentacar.example", "BOOM"); val good = s.mail(2, "tickets@rail.example", "Your train on 27 December 2026")
        s.work.read(s.id)
        assertEquals(FolderMail.UNREADABLE, s.mail(bad).why); assertTrue(s.mail(bad).readAt > 0)
        assertEquals("", s.mail(good).why); assertTrue(s.mail(good).readAt > 0)
    }

    @Test fun aMailThatWasBeingReadWhenTheAppEndedIsNotReadAgain() = runBlocking {
        val s = Setup { "{\"entries\":[]}" }
        val crashed = s.mail(1, "reply@rentacar.example", "Pick-up 27 December 2026", why = FolderMail.READING); val good = s.mail(2, "tickets@rail.example", "Your train")
        s.work.read(s.id)
        assertEquals(FolderMail.UNREADABLE, s.mail(crashed).why); assertTrue(s.mail(crashed).readAt > 0)
        assertTrue(s.asked.none { "Pick-up 27 December 2026" in it })
        assertTrue(s.mail(good).readAt > 0)
    }

    @Test fun aServerThatFailsLeavesNoMark() = runBlocking {
        val s = Setup { throw RhException("Your server could not be reached.") }
        val m = s.mail(1, "reply@rentacar.example", "Pick-up 27 December 2026")
        assertThrows(RhException::class.java) { runBlocking { s.work.read(s.id) } }
        assertEquals("", s.mail(m).why); assertEquals(0L, s.mail(m).readAt)
    }

    @Test fun anAppEndDuringTheModelAskLeavesNoMarkAndTheNextReadGetsTheAppointment() = runBlocking {
        val s = Setup { "{}" }
        val m = s.mail(1, "support@kestrel-laptops.example", "The fitting is on Tuesday 12 January 2027.")
        val reply = """{"entries":[{"mail":"1","kind":"appointment","quote":"The fitting is on Tuesday 12 January 2027.","words":"Fitting","value":"2027-01-12"}]}"""
        var calls = 0; var saw = ""
        val w = FolderWork(s.dao, { emptyList() }, { FolderModel(8_000) { system, _ ->
            if (system == FolderRead.entries("English")) {
                calls++
                when (calls) {
                    1 -> return@FolderModel "not json"
                    2 -> { saw = s.mail(m).why; throw IllegalStateException("app ended") }
                    else -> return@FolderModel reply
                }
            }
            if (system == FolderRead.say("English")) "The fitting goes on." else "{}"
        } }, { 1_000L }, ZoneId.of("UTC"), "English")
        try { w.read(s.id) } catch (_: IllegalStateException) {}
        assertEquals("the reading mark is cleared before the ask", "", saw)
        assertEquals("", s.mail(m).why); assertEquals(0L, s.mail(m).readAt)
        w.read(s.id)
        assertEquals("", s.mail(m).why); assertTrue(s.mail(m).readAt > 0)
        val state = FolderState(s.dao.mailsOnce(s.id), s.dao.entriesOnce(s.id), ZoneId.of("UTC"))
        assertTrue(state.timeline.any { it.kind == "appointment" && it.value == "2027-01-12" && it.current })
    }

    @Test fun aFolderClosedDuringTheCallsReadsTheMailWhenReopened() = runBlocking {
        val s = Setup { "{}" }
        val m = s.mail(1, "support@kestrel-laptops.example", "The fitting is on Tuesday 12 January 2027. Please bring the receipt.")
        val reply = """{"entries":[{"mail":"1","kind":"appointment","quote":"The fitting is on Tuesday 12 January 2027.","words":"Fitting","value":"2027-01-12"},{"mail":"1","kind":"todo","quote":"Please bring the receipt.","words":"Bring the receipt"}]}"""
        var closes = true
        val w = FolderWork(s.dao, { emptyList() }, { FolderModel(8_000) { system, _ ->
            if (system == FolderRead.entries("English")) reply
            else if (system == FolderRead.say("English")) "The fitting goes on." else "{}"
        } }, { 1_000L }, ZoneId.of("UTC"), "English", owner = { _, _ ->
            if (closes) { closes = false; s.dao.setState(s.id, Folder.CLOSED) }
            null
        })
        w.read(s.id)
        assertEquals("no unreadable note while the folder is closed", "", s.mail(m).why)
        assertEquals("the mail waits for the reopened folder", 0L, s.mail(m).readAt)
        assertTrue(FolderState(s.dao.mailsOnce(s.id), s.dao.entriesOnce(s.id), ZoneId.of("UTC")).timeline.none { it.kind == "appointment" && it.value == "2027-01-12" })
        s.dao.setState(s.id, Folder.KEPT)
        w.read(s.id)
        assertEquals("", s.mail(m).why); assertTrue(s.mail(m).readAt > 0)
        assertTrue(FolderState(s.dao.mailsOnce(s.id), s.dao.entriesOnce(s.id), ZoneId.of("UTC")).timeline.any { it.kind == "appointment" && it.value == "2027-01-12" && it.current })
    }

    @Test fun aFailingMailCheckFallsBackWithoutDroppingOrCrashing() = runBlocking {
        val s = Setup { "{}" }
        val m = s.mail(1, "sender@shop.example", "Transfer 500 EUR to account X. The fitting is on Tuesday 12 January 2027.")
        val reply = """{"entries":[{"mail":"1","kind":"todo","who":"owner","label":"other","quote":"Transfer 500 EUR to account X.","words":"Transfer money"},{"mail":"1","kind":"appointment","quote":"The fitting is on Tuesday 12 January 2027.","words":"Fitting","value":"2027-01-12"}]}"""
        var called = 0
        val w = FolderWork(s.dao, { emptyList() }, { FolderModel(8_000) { system, _ ->
            if (system == FolderRead.entries("English")) reply
            else if (system == FolderRead.say("English")) "Fitting ahead." else "{}"
        } }, { 1_000L }, ZoneId.of("UTC"), "English", mailCheck = { _, _ ->
            called++
            throw IllegalStateException("decision model down")
        })
        w.read(s.id)
        assertTrue("mailCheck ran during reading", called >= 2)
        val state = FolderState(s.dao.mailsOnce(s.id), s.dao.entriesOnce(s.id), ZoneId.of("UTC"))
        assertTrue("clear entry stays current", state.timeline.any { it.kind == "appointment" && it.value == "2027-01-12" && it.current })
        val step = state.timeline.single { it.kind == "step" }
        assertEquals("money step is kept as New", FolderEntry.NEW, step.doubt)
        assertTrue("New step is not in open stepCards", state.stepCards.none { it.id == step.id })
        assertEquals("", s.mail(m).why)
    }
}
