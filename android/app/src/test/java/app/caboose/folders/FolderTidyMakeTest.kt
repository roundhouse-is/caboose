package app.caboose.folders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Make changes of Tidy up, its one Undo, and what an unticked row teaches. The iPhone has the same in FolderTidyTests. */
class FolderTidyMakeTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 12, 14).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun folder(id: Long, name: String) = Folder(id = id, name = name, state = Folder.KEPT, createdAt = 1000L + id, checkedAt = 1000L, said = Folder.NONE)
    private fun mail(id: Long, from: String, subject: String, messageId: String) = FolderMail(id = id, folderId = 1, account = "1", box = "all", uid = id,
        messageId = messageId, sender = from, senderName = from.substringBefore('@'), subject = subject, at = day, text = subject, place = FolderMail.IN, fits = "yes", readAt = day)

    private suspend fun seeded(): Pair<FakeFolders, List<TidyProposal>> {
        val dao = FakeFolders()
        dao.insert(folder(1, "Trip to Lyon")); dao.insert(folder(2, "Car service"))
        dao.insertMails(listOf(mail(10, "service@garage-nordlicht.example", "Service due for CA-8841", "<garage@nordlicht.example>"),
            mail(11, "receipts@taxis-lyon.example", "Your ride receipt", "<taxi@taxis.example>")))
        fun tf(id: Long) = runBlocking { TidyFolder(dao.one(id)!!, dao.mailsOnce(id), dao.entriesOnce(id)) }
        val proposals = listOf(
            TidyProposal(key = "move", verb = TidyVerb.MOVE, folderId = 1, folderName = "Trip to Lyon", mailId = 10, title = "Service due for CA-8841",
                toId = 2, toName = "Car service", reason = "About the car", mark = FolderTidy.marks(tf(1), tf(2))),
            TidyProposal(key = "out", verb = TidyVerb.TAKE_OUT, folderId = 1, folderName = "Trip to Lyon", mailId = 11, title = "Your ride receipt",
                reason = "Dated 2 November; the trip was 12 to 16 December", mark = FolderTidy.mark(tf(1))),
        )
        return dao to proposals
    }

    private fun work(dao: FakeFolders) = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { day }, zone)

    @Test fun makeChangesMakesBothAndOneUndoPutsThemBack() = runBlocking {
        val (dao, proposals) = seeded()
        val w = work(dao)
        val r = w.tidyMake(proposals, setOf("move", "out"))
        assertEquals(2, r.made); assertEquals(0, r.skipped)
        assertEquals("1 moved, 1 taken out.", r.summary)
        assertEquals("the garage mail is in Car service", FolderMail.IN, dao.mailsOnce(2).single { it.messageId == "<garage@nordlicht.example>" }.place)
        assertEquals(FolderMail.OUT, dao.mailsOnce(1).single { it.id == 10L }.place)
        assertEquals("the taxi mail is out of the trip", FolderMail.OUT, dao.mailsOnce(1).single { it.id == 11L }.place)
        w.undoMake(r)
        assertEquals(listOf(FolderMail.IN, FolderMail.IN), dao.mailsOnce(1).sortedBy { it.id }.map { it.place })
        assertTrue("Car service has no mail again", dao.mailsOnce(2).isEmpty())
    }

    @Test fun anUntickedRowIsKeptByThePersonAndNotProposedAgain() = runBlocking {
        val (dao, proposals) = seeded()
        suspend fun asked() = FolderTidy.propose(listOf(1L, 2L).map { TidyFolder(dao.one(it)!!, dao.mailsOnce(it), dao.entriesOnce(it)) }, focus = 1,
            today = LocalDate.of(2026, 12, 14), nowMs = day, zone = zone, asks = TidyAsks(belongs = { _, m -> m.id != 10L }))
        assertTrue("before, the garage mail is asked about", asked().any { it.mailId == 10L })
        val r = work(dao).tidyMake(proposals, setOf("out"))
        assertEquals(1, r.made)
        val garage = dao.mailsOnce(1).single { it.id == 10L }
        assertEquals(FolderMail.IN, garage.place); assertTrue("the person kept it", garage.byPerson)
        assertTrue(dao.mailsOnce(2).isEmpty())
        val again = asked()
        assertTrue("not asked again: $again", again.none { it.mailId == 10L })
    }
}
