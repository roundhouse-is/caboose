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

    @Test fun healthFolderSkipsGenericReadAndSeparatesSafetyNet() = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = 1000, kind = Folder.HEALTH))
        val at = LocalDate.parse("2026-12-29").atStartOfDay(zone).toInstant().toEpochMilli()
        val erPage = "Klinik am Rhein\nEntlassbrief vom 29.12.2026\nIbuprofen 600 mg 1-1-1 für 7 Tage\nRamipril 5 mg 1-0-0 Dauermedikation\nReturn for follow-up with outpatient orthopedist by 12.01.2027.\nSeek immediate help if pain worsens or neuro symptoms appear.\nBefund: LWK 4/5 Bandscheiben-Bulging links."
        val erAnswer = """{"letter_date":"2026-12-29","date_quote":"Entlassbrief vom 29.12.2026","paper_kind":"er_report","medicines":[{"name":"Ibuprofen","strength":"600 mg","dose_words":"1-1-1","course":"ongoing","duration_days":"7","duration_quote":"für 7 Tage","quote":"Ibuprofen 600 mg 1-1-1 für 7 Tage"},{"name":"Ramipril","strength":"5 mg","dose_words":"1-0-0","course":"ongoing","duration_quote":"Dauermedikation","quote":"Ramipril 5 mg 1-0-0 Dauermedikation"}],"diagnoses":[],"findings":[{"words":"LWK 4/5 Bandscheiben-Bulging links","translation":"Lower back disc bulge on the left","side":"links","quote":"Befund: LWK 4/5 Bandscheiben-Bulging links."}],"care_steps":[{"kind":"follow_up","words":"Return for follow-up with outpatient orthopedist","translation":"See an outpatient orthopaedist","due":"2027-01-12","quote":"Return for follow-up with outpatient orthopedist by 12.01.2027."},{"kind":"follow_up","words":"Seek immediate help if pain worsens or neuro symptoms appear","translation":"Get urgent help if pain gets worse","quote":"Seek immediate help if pain worsens or neuro symptoms appear."}]}"""
        val paper = dao.insertMail(FolderPapers.added(fid, FolderMail.DOC, "ER scan", at, erPage).copy(readAt = 0L, filesAt = at))
        var genericAsked = 0
        var healthAsked = 0
        val work = FolderWork(dao, { emptyList() }, {
            FolderModel(8_000) { sys, _ ->
                if (sys.startsWith("You read mails for a folder")) { genericAsked++; """{"entries":[{"mail":"1","kind":"todo","who":"owner","words":"Duplicate task","quote":"Ibuprofen 600 mg 1-1-1 für 7 Tage"}]}""" }
                else if (sys.startsWith("You read a paper from a person's health")) { healthAsked++; erAnswer }
                else ""
            }
        }, { at }, zone, "English")
        work.read(fid)
        assertEquals("generic FolderRead must not run on health folders", 0, genericAsked)
        assertEquals(1, healthAsked)
        assertTrue(dao.mailsOnce(fid).any { it.id == paper })
        val entries = dao.entriesOnce(fid)
        val state = FolderState(dao.mailsOnce(fid), entries, zone)
        assertTrue(state.stepCards.isEmpty())
        assertTrue(state.openSteps.isEmpty())
        assertTrue(state.timeline.isEmpty())
        assertEquals(null, state.next)
        val followUp = entries.single { it.kind == "care_step" }
        assertEquals("follow_up", followUp.label)
        assertEquals("person", followUp.who)
        val safety = entries.single { it.kind == "safety_net" }
        assertEquals("", safety.who)
        assertEquals("", safety.due)
        assertEquals(1, entries.count { it.kind == "finding" })
        val ibu = entries.single { it.kind == "medicine" && it.value == "Ibuprofen" }
        assertEquals(HealthOrders.COURSE_SHORT_TERM, HealthOrders.parseInfo(ibu).course)
        assertEquals(null, HealthOrders.order(ibu.value, HealthOrders.parseInfo(ibu), "DE").turn)
        val rami = entries.single { it.kind == "medicine" && it.value == "Ramipril" }
        assertEquals(HealthOrders.COURSE_ONGOING, HealthOrders.parseInfo(rami).course)
        val episodes = HealthEpisodes.group(dao.mailsOnce(fid), entries, zone)
        assertEquals(1, episodes.size)
        assertEquals("ER report", episodes.single().title)
        assertEquals(listOf("Ibuprofen"), episodes.single().medicines.map { it.value })
    }

    @Test fun healthReadFallbackKeepsPaperAndEntriesOnMissingModelOrBadJson() = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = 1000, kind = Folder.HEALTH))
        val at = LocalDate.parse("2026-12-29").atStartOfDay(zone).toInstant().toEpochMilli()
        val paper = dao.insertMail(FolderPapers.added(fid, FolderMail.DOC, "ER scan", at, page).copy(readAt = 0L, filesAt = at))
        val existing = dao.insertEntries(listOf(FolderEntry(folderId = fid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "Added by you", source = FolderEntry.ADDED, at = at, fix = FolderEntry.MINE))).single()

        val noModel = FolderWork(dao, { emptyList() }, { error("server unavailable") }, { at }, zone, "English")
        noModel.read(fid)
        assertTrue(dao.mailsOnce(fid).any { it.id == paper })
        assertEquals(listOf(existing), dao.entriesOnce(fid).map { it.id })
        assertTrue(paper !in FolderTold.of(dao.one(fid)!!).health)

        val badJson = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "not json" } }, { at }, zone, "English")
        badJson.read(fid)
        assertTrue(dao.mailsOnce(fid).any { it.id == paper })
        assertEquals(listOf(existing), dao.entriesOnce(fid).map { it.id })
        assertTrue(paper !in FolderTold.of(dao.one(fid)!!).health)
    }

    @Test fun waitingShortOrUnknownTwinDoesNotDisableLegacyRepeatingMedicine() = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = 1000, kind = Folder.HEALTH))
        val at = LocalDate.parse("2026-12-29").atStartOfDay(zone).toInstant().toEpochMilli()
        val ids = dao.insertEntries(listOf(
            FolderEntry(
                folderId = fid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "Added by you",
                source = FolderEntry.ADDED, at = at, fix = FolderEntry.MINE,
                plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = "2026-11-24")),
            ),
            FolderEntry(
                folderId = fid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "Ramipril 5 mg 1-0-0 für 7 Tage",
                source = FolderEntry.MAIL, sourceId = 1, at = at, doubt = FolderEntry.AWAITS,
                plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", course = HealthOrders.COURSE_SHORT_TERM, duration_days = "7", end_date = "2027-01-05", duration_quote = "für 7 Tage")),
            ),
            FolderEntry(
                folderId = fid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "Ramipril 5 mg 1-0-0",
                source = FolderEntry.MAIL, sourceId = 2, at = at, doubt = FolderEntry.AWAITS,
                plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", course = HealthOrders.COURSE_UNKNOWN, duration_quote = "unclear")),
            ),
            FolderEntry(
                folderId = fid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "Ramipril 5 mg 1-0-0 Dauermedikation",
                source = FolderEntry.MAIL, sourceId = 3, at = at, doubt = FolderEntry.AWAITS,
                plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", course = HealthOrders.COURSE_ONGOING, duration_quote = "Dauermedikation")),
            ),
        ))
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "" } }, { at }, zone, "English")

        work.keepEntry(fid, ids[1])
        var kept = HealthOrders.parseInfo(dao.entriesOnce(fid).single { it.id == ids[0] })
        assertEquals("", kept.course)
        assertEquals("", kept.duration_days)
        assertEquals("", kept.end_date)
        assertEquals("", kept.duration_quote)
        assertTrue(HealthOrders.repeats(kept))

        work.keepEntry(fid, ids[2])
        kept = HealthOrders.parseInfo(dao.entriesOnce(fid).single { it.id == ids[0] })
        assertEquals("", kept.course)
        assertEquals("", kept.duration_quote)
        assertTrue(HealthOrders.repeats(kept))

        work.keepEntry(fid, ids[3])
        kept = HealthOrders.parseInfo(dao.entriesOnce(fid).single { it.id == ids[0] })
        assertEquals(HealthOrders.COURSE_ONGOING, kept.course)
        assertEquals("", kept.duration_days)
        assertEquals("", kept.end_date)
        assertEquals("Dauermedikation", kept.duration_quote)
        assertTrue(HealthOrders.repeats(kept))
    }
}
