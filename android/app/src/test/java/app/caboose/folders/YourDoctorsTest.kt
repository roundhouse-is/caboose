package app.caboose.folders

import app.caboose.notforme.NotForMe
import app.caboose.place.Spot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Your doctors grow from the practice entry and People rows; found lists leave them and the places not for the person out, and fold. */
class YourDoctorsTest {
    private val at = 1_766_300_000_000L
    private fun page(host: String, vararg facts: Pair<String, String>) = DoctorFind.DoctorPageInfo(url = "https://$host/", host = host, facts = mapOf(*facts))
    private val origin = Spot(50.10, 8.60)
    private fun doctor(name: String, address: String, host: String, lat: Double?, kind: String = "gp", vararg facts: Pair<String, String>) = DoctorFind.CandidateInfo(
        name = name, address = address, lat = lat, lon = lat?.let { 8.60 }, originLat = 50.10, originLon = 8.60, searched = kind, read = "2026-12-21",
        pages = listOf(page(host, "name" to name, "address" to address, *facts)),
    )
    private val varga = doctor("Dr Ines Varga", "Lindenweg 4, Altbruck", "praxis-varga.example", 50.1054, "gp", "new_patients" to "yes", "open_now" to "Open until 18:00")
    private val markt = doctor("Marktplatz Practice", "Marktplatz 2, Altbruck", "marktplatz-praxis.example", 50.1099)
    private val brenner = doctor("Dr Otto Brenner", "Kirchgasse 17, Oberwiesen", "praxis-brenner.example", 50.1612, "gp", "new_patients" to "no")
    private val far = doctor("Praxis am See", "Seeweg 1, Seefeld", "praxis-see.example", 50.40)
    private val unknown = doctor("Praxis am Weiher", "Weiherweg 9, Seefeld-Nord", "praxis-weiher.example", null)

    @Test fun foundListLeavesOutOwnAndListedAndFolds() {
        val own = listOf(NotForMe.Place("Marktplatz Practice", "Marktplatz 2", ""))
        val listed = listOf(NotForMe.Place("Dr. Otto Brenner", "Kirchgasse 17", id = 4))
        val s = DoctorFind.arrange(listOf(unknown, far, brenner, markt, varga), { it }, listed, own, origin, soonest = false)
        assertEquals(listOf("Dr Ines Varga", "Praxis am See", "Praxis am Weiher"), s.rows.map { it.name })
        assertEquals(listOf(0), s.fold.shown)
        assertEquals("2 more, farther than 20 km or distance not known", s.fold.restLine)
        assertEquals(listOf(4L), s.hidden.map { it.id })
        assertEquals("Family doctors found · 3", HealthWords.foundTitle("gp", s.rows.size))
    }

    @Test fun aFoldedRowSaysDistanceAndTwoFacts() {
        val f = DoctorFind.folded(varga, origin)
        assertEquals("Dr Ines Varga", f.name)
        assertEquals("0.6 km · Takes new patients · Open until 18:00", f.line)
        val b = DoctorFind.folded(brenner, origin)
        assertEquals("No new patients", b.flag)
        assertEquals("6.8 km", b.line)
        val rows = DoctorFind.card(varga, origin)
        assertEquals("Not found: insurance, languages, how to book. Nothing found against it in 1 page. Read 21 Dec.", DoctorFind.notFound(varga, rows))
    }

    @Test fun myDoctorMakesThePracticeOrOneOfYourDoctors() = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = at, kind = Folder.HEALTH))
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "" } }, { at })
        val card = work.addCandidate(fid, varga.copy(practice = "Praxis Varga", pages = varga.pages.map { it.copy(facts = it.facts + ("phone" to "0555 2201 40")) }), at)
        assertNull(work.ownOfKind(fid, "gp"))
        val was = work.myDoctor(fid, card.id, replace = false)
        assertNotNull(was)
        val practice = dao.entriesOnce(fid).single { it.label == "practice" }
        assertEquals("Praxis Varga", practice.value)
        assertEquals("Dr Ines Varga", practice.words)
        assertEquals("Lindenweg 4, Altbruck", HealthOrders.parsePractice(practice).address)
        assertEquals("0555 2201 40", HealthOrders.parsePractice(practice).phone)
        assertTrue(dao.entriesOnce(fid).single { it.id == card.id }.gone)
        assertEquals(practice.id, work.ownOfKind(fid, "gp")?.id)

        val dentist = work.addCandidate(fid, doctor("Dr Jonas Feld", "Bahnhofstrasse 30, Altbruck", "praxis-feld.example", 50.11, "dentist"), at)
        work.myDoctor(fid, dentist.id, replace = false)
        val feld = dao.entriesOnce(fid).single { it.value == "Dr Jonas Feld" && it.kind == "person" }
        assertTrue(HealthPeople.isOwnDoctor(feld))
        assertEquals("https://praxis-feld.example/", HealthPeople.parse(feld).site)
        val other = work.addCandidate(fid, doctor("Dr Lea Kern", "Ringweg 1, Altbruck", "praxis-kern.example", 50.12, "dentist"), at)
        assertEquals(feld.id, work.ownOfKind(fid, "dentist")?.id)
        val replaced = work.myDoctor(fid, other.id, replace = true)!!
        assertFalse(HealthPeople.isOwnDoctor(dao.entriesOnce(fid).single { it.id == feld.id }))
        assertEquals("Your doctors: Your practice: Praxis Varga, Dr Ines Varga, Lindenweg 4, Altbruck, 0555 2201 40, praxis-varga.example; Dentist: Dr Lea Kern, Ringweg 1, Altbruck, praxis-kern.example",
            HealthPeople.cardLine(dao.entriesOnce(fid)))
        work.undoWas(fid, replaced)
        assertTrue(HealthPeople.isOwnDoctor(dao.entriesOnce(fid).single { it.id == feld.id }))
        assertTrue(dao.entriesOnce(fid).none { it.value == "Dr Lea Kern" && it.kind == "person" })
        assertFalse(dao.entriesOnce(fid).single { it.id == other.id }.gone)
    }

    @Test fun pastedDetailsKeepOnlyWhatTheTextSays() {
        val text = "Zahnarztpraxis Feld\nDr Jonas Feld\nBahnhofstraße 30, Altbruck\nTel. 0555 2290 75"
        val p = HealthPeople.pasted(text, """{"kind":"Dentist","name":"Dr Jonas Feld","practice":"Zahnarztpraxis Feld","address":"Bahnhofstrasse 30, Altbruck","phone":"0555 2290 75","site":"praxis-feld.example"}""")
        assertEquals(HealthPeople.Pasted("Dentist", "Dr Jonas Feld", "Zahnarztpraxis Feld", "Bahnhofstrasse 30, Altbruck", "0555 2290 75", ""), p)
        assertEquals("dentist", HealthWords.kindKey(p.kind))
        assertEquals("gp", HealthWords.kindKey("Family doctor"))
        assertEquals("Osteopath", HealthWords.kindKey("Osteopath"))
    }
}
