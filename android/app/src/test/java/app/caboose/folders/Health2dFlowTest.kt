package app.caboose.folders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** People, referrals and candidate cards kept in a health folder. */
class Health2dFlowTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val page = "Praxis Dr. Beispiel\nÜberweisung an Dermatologie, Terminservicestelle 123456789012\nBei Verdacht auf ein Muttermal."
    private val answer = """{"letter_date":"2026-11-03","date_quote":"","medicines":[],"diagnoses":[],"referrals":[{"kind":"Dermatologie","reason":"Bei Verdacht auf ein Muttermal","code":"123456789012","quote":"Überweisung an Dermatologie, Terminservicestelle 123456789012"}]}"""

    @Test fun referralPeopleRolesAndCardsStayAndExpireAsSpecified() = runBlocking {
        val dao = FakeFolders()
        val at = LocalDate.parse("2026-11-03").atStartOfDay(zone).toInstant().toEpochMilli()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = at, kind = Folder.HEALTH))
        val paper = dao.insertMail(FolderPapers.added(fid, FolderMail.DOC, "Überweisung", at, page).copy(readAt = at, filesAt = at))
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> answer } }, { at }, zone, "English")
        work.read(fid)

        val ref = dao.entriesOnce(fid).single { it.kind == "person" && it.label == "referral" }
        assertEquals("Dermatologie", ref.value)
        assertEquals("Bei Verdacht auf ein Muttermal", ref.words)
        assertEquals("123456789012", HealthPeople.referralCode(ref))
        assertTrue(paper != 0L)

        val person = work.addPerson(fid, "Dr Anna Beispiel", "Radiologin", "0221 5550101")
        assertEquals("Radiologin", dao.entriesOnce(fid).single { it.id == person.id }.words)
        assertEquals("0221 5550101", HealthPeople.parse(dao.entriesOnce(fid).single { it.id == person.id }).phone)
        work.setPersonRole(fid, person.id, "preferred")
        assertEquals("preferred", HealthPeople.parse(dao.entriesOnce(fid).single { it.id == person.id }).role)

        val full = DoctorFind.CandidateInfo(
            name = "Dr Erika Muster", kind = "Dermatologin", practice = "Praxis am Markt", address = "Marktplatz 3, Köln",
            insurance = "public", read = "2026-12-14",
            pages = listOf(DoctorFind.DoctorPageInfo(host = "praxis-markt", facts = mapOf("name" to "Dr Erika Muster", "new_patients" to "no"))),
        )
        val card = work.addCandidate(fid, full, at)
        work.keepCandidate(fid, card.id)
        assertTrue(dao.entriesOnce(fid).single { it.id == card.id }.mine)
        assertTrue(dao.entriesOnce(fid).any { it.kind == "person" && it.value == "Dr Erika Muster" && it.label == "doctor" })

        val old = work.addCandidate(fid, full.copy(name = "Dr Alt"), at - 31L * 86_400_000L)
        work.sweepCandidates(fid, at)
        assertFalse(dao.entriesOnce(fid).any { it.id == old.id })
        assertTrue(dao.entriesOnce(fid).any { it.id == card.id })
    }
}
