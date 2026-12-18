package app.caboose.folders

import app.caboose.mail.MailStore
import app.caboose.mail.MapKv
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** A paper read for health once, not twice, and its diagnosis link kept. */
class HealthReadFlowTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val answer = """{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","medicines":[{"name":"Ramipril","strength":"5 mg","dose_words":"1-0-0","per_day":"1","for":"1","for_quote":"bei arterieller Hypertonie","quote":"Ramipril 5 mg 1-0-0 bei arterieller Hypertonie"}],"diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)"}]}"""
    private val page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)\nMedikation:\nRamipril 5 mg 1-0-0 bei arterieller Hypertonie"

    @Test fun aPaperIsReadOnceAndARepeatedReadingAddsNothing() = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = 1000, kind = Folder.HEALTH))
        val at = LocalDate.parse("2026-11-03").atStartOfDay(zone).toInstant().toEpochMilli()
        val paper = dao.insertMail(FolderPapers.added(fid, FolderMail.DOC, "Arztbrief", at, page).copy(readAt = at, filesAt = at))
        var asked = 0
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { sys, _ -> if (sys.startsWith("You read a paper from a person's health")) { asked++; answer } else "" } }, { at }, zone, "English")
        work.read(fid)
        assertEquals(1, asked)
        val med = dao.entriesOnce(fid).single { it.kind == "medicine" }
        val diag = dao.entriesOnce(fid).single { it.kind == "diagnosis" }
        assertEquals(FolderEntry.AWAITS, med.doubt); assertEquals(FolderEntry.AWAITS, diag.doubt)
        assertEquals(listOf(MedLink(diag.id, "letter", "2026-11-03")), HealthOrders.parseInfo(med).links)
        assertEquals("High blood pressure", diag.words); assertEquals("Arterielle Hypertonie", diag.value)
        work.read(fid)
        assertEquals("told keeps it from being read again", 1, asked)
        // A backup leaves told out: the same item is still not added a second time.
        dao.setTold(fid, FolderTold.write(FolderTold()))
        work.read(fid)
        assertEquals(2, asked)
        assertEquals(1, dao.entriesOnce(fid).count { it.kind == "medicine" })
        assertEquals(1, dao.entriesOnce(fid).count { it.kind == "diagnosis" })
        assertTrue(paper != 0L)
    }

    @Test fun healthEntriesStayOutOfTheOrdinaryPage() {
        val now = LocalDate.parse("2026-12-14").atStartOfDay(zone).toInstant().toEpochMilli()
        val med = FolderEntry(folderId = 1, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = "2026-11-24")))
        val diag = FolderEntry(folderId = 1, kind = "diagnosis", value = "Arterielle Hypertonie", words = "High blood pressure", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE)
        val s = FolderState(emptyList(), listOf(med, diag), zone)
        assertTrue(s.timeline.isEmpty()); assertTrue(s.numbers.isEmpty()); assertEquals(null, s.next)
        assertEquals(2, s.health.size)
    }
}
