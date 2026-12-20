package app.caboose.folders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Round 2e: I booked adds one appointment and one person. */
class Health2eFlowTest {
    private val zone = ZoneId.of("Europe/Berlin")

    private fun info(name: String = "Dr Lena Beispiel") = DoctorFind.CandidateInfo(
        name = name, kind = "Dermatologin", practice = "Hautpraxis Beispiel", address = "Ringstraße 4, 50667 Köln",
        insurance = "public", read = "2026-12-14",
        pages = listOf(DoctorFind.DoctorPageInfo(host = "hautpraxis-beispiel.example", facts = mapOf("name" to name))),
    )

    @Test fun iBookedAddsOneAppointmentAndOnePerson() = runBlocking {
        val dao = FakeFolders()
        val at = LocalDate.parse("2026-12-14").atStartOfDay(zone).toInstant().toEpochMilli()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = at, kind = Folder.HEALTH))
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { at }, zone, "English")
        val card = work.addCandidate(fid, info(), at)
        work.bookCandidate(fid, card.id, "2026-12-22T10:30")

        val entries = dao.entriesOnce(fid)
        val appointments = entries.filter { it.kind == "appointment" && !it.gone }
        assertEquals(1, appointments.size)
        assertEquals("2026-12-22T10:30", appointments.single().value)
        assertEquals("Appointment with Dr Lena Beispiel", appointments.single().words)
        val people = entries.filter { it.kind == "person" && !it.gone && HealthPeople.isPersonRow(it) }
        assertEquals(1, people.size)
        assertEquals("Dr Lena Beispiel", people.single().value)
        assertTrue(entries.single { it.id == card.id }.mine)

        // Asking again changes the one appointment and does not add another person.
        work.bookCandidate(fid, card.id, "2026-12-23T11:00")
        val again = dao.entriesOnce(fid)
        assertEquals(1, again.count { it.kind == "appointment" && !it.gone })
        assertEquals("2026-12-23T11:00", again.single { it.kind == "appointment" && !it.gone }.value)
        assertEquals(1, again.count { it.kind == "person" && !it.gone && HealthPeople.isPersonRow(it) })

        // The evening-before reminder exists for the appointment.
        val state = FolderState(emptyList(), again, zone)
        val remind = FolderRemind(state, FolderTold(), seenAt = at, now = java.time.ZonedDateTime.of(2026, 12, 23, 19, 0, 0, 0, zone))
        val n = remind.all.firstOrNull { it.kind == Nudge.Kind.Appointment }
        assertEquals("2026-12-23", n?.let { FolderCheck.date(it.entry!!.value)?.toString() } ?: "")
        assertTrue(remind.words(n!!).startsWith("Appointment with Dr Lena Beispiel"))
    }

    @Test fun chatKeepAddsOneDoctorToPeople() = runBlocking {
        val dao = FakeFolders()
        val at = LocalDate.parse("2026-12-14").atStartOfDay(zone).toInstant().toEpochMilli()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = at, kind = Folder.HEALTH))
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { at }, zone, "English")
        work.keepDoctor(fid, info())
        work.keepDoctor(fid, info())
        val people = dao.entriesOnce(fid).filter { it.kind == "person" && !it.gone && HealthPeople.isPersonRow(it) }
        assertEquals(1, people.size)
        assertEquals("Dr Lena Beispiel", people.single().value)
    }
}
