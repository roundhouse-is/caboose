package app.caboose.folders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The owner's case end to end: a scanned reminder in a new folder becomes a folder of a bill. */
class FolderBillFlowTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val page = listOf("Abrechnungsstelle Nord GmbH", "Zahlungserinnerung", "Rechnung Nr. 2026-118804 vom 03.11.2026", "Offener Betrag 189,90 EUR",
        "Bitte überweisen Sie den offenen Betrag bis zum 30.12.2026.", "Zahlungsempfänger: Abrechnungsstelle Nord GmbH", "IBAN: DE89 3704 0044 0532 0130 00").joinToString("\n")
    // What a model said of it: a step without its day, and the account as a number.
    private val answer = """{"entries":[{"mail":"1","kind":"todo","who":"owner","label":"pay","words":"Pay the outstanding invoice amount","quote":"Bitte überweisen Sie den offenen Betrag bis zum 30.12.2026."},""" +
        """{"mail":"1","kind":"number","label":"account","words":"IBAN","value":"DE89 3704 0044 0532 0130 00","quote":"IBAN: DE89 3704 0044 0532 0130 00"},""" +
        """{"mail":"1","kind":"number","label":"case","words":"Invoice number","value":"2026-118804","quote":"Rechnung Nr. 2026-118804 vom 03.11.2026"}]}"""

    @Test fun aScannedReminderBecomesAFolderOfItsBill() = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = FolderBill.DEFAULT_NAME, state = Folder.KEPT, createdAt = 1000))
        val at = LocalDate.parse("2026-12-19").atStartOfDay(zone).toInstant().toEpochMilli()
        dao.insertMail(FolderPapers.added(fid, FolderMail.CAMERA, "Scan", at, page).copy(filesAt = at))
        var sentences = 0
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { sys, _ -> if (sys == FolderRead.say("English")) { sentences++; "Next, you will receive an answer in a new folder." } else answer } }, { at }, zone, "English")
        work.read(fid)
        val f = dao.one(fid)!!
        assertEquals("Abrechnungsstelle Nord GmbH", f.shown)
        assertEquals("no model sentence for a bill", 0, sentences)
        assertEquals(Folder.NONE, f.said)
        val state = FolderState(dao.mailsOnce(fid), dao.entriesOnce(fid), zone)
        val step = state.stepCards.single()
        assertEquals("Pay Abrechnungsstelle Nord GmbH, 189.90 EUR", step.words); assertEquals("2026-12-30", step.due)
        assertTrue("a bill the person scanned is no stranger's ask", step.sure)
        assertEquals("A bill from Abrechnungsstelle Nord GmbH. 189.90 EUR to pay by Wednesday 30 December 2026.", FolderBill.line(f, state, LocalDate.parse("2026-12-19")))
        assertEquals(listOf("DE89 3704 0044 0532 0130 00"), state.numbers.filter { it.label == "account" }.map { it.value })
    }
}
