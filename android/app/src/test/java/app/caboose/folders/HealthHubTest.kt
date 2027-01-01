package app.caboose.folders

import app.caboose.agent.ExplainInfo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Unit tests for the health UX hub, review grouping, medicine courses, episodes, Explain helpers, and FolderWork undo flows. */
class HealthHubTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.parse("2027-01-01")
    private val erDay = LocalDate.parse("2026-12-29")
    private val erMs = erDay.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun paper(id: Long, subject: String, title: String = "", data: String = ""): FolderMail =
        FolderMail(id = id, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = subject, title = title, at = erMs, text = "text", place = FolderMail.IN, paper = FolderMail.DOC, readAt = erMs, filesAt = erMs, data = data)

    @Test fun reviewGroupsGroupByPaperWithHumanTitlesAndExcludeConfirmed() {
        val m1 = paper(10, "Scan of 29 December 2026, 5")
        val waitingMed = FolderEntry(
            id = 1, folderId = 1, kind = "medicine", value = "Ibuprofen", words = "600 mg", quote = "Ibuprofen 600 mg",
            source = FolderEntry.MAIL, sourceId = 10, at = erMs, doubt = FolderEntry.AWAITS,
            plan = HealthOrders.encodeInfo(MedicineInfo(course = HealthOrders.COURSE_SHORT_TERM, duration_days = "7", written = "2026-12-29")),
        )
        val waitingSafety = FolderEntry(
            id = 2, folderId = 1, kind = "safety_net", label = "safety_net", value = "Seek immediate help if pain worsens",
            words = "Get urgent help if pain worsens", quote = "Seek immediate help if pain worsens",
            source = FolderEntry.MAIL, sourceId = 10, at = erMs, doubt = FolderEntry.AWAITS,
            plan = HealthOrders.encodeCareStep(CareStepInfo(kind = "safety_net", date = "2026-12-29", paper_kind = "er_report")),
        )
        val confirmedMed = waitingMed.copy(id = 3, confirmed = true)
        val goneMed = waitingMed.copy(id = 4, fix = FolderEntry.GONE)

        val groups = HealthHub.reviewGroups(listOf(m1), listOf(waitingMed, waitingSafety, confirmedMed, goneMed), zone)
        assertEquals(1, groups.size)
        assertEquals("ER report \u00B7 29 Dec 2026", groups[0].title)
        assertEquals(listOf(1L, 2L), groups[0].entries.map { it.id })
        assertEquals("Short course -> Medicines", HealthHub.reviewBadge(waitingMed).destination)
        assertEquals("When to get help -> Care episode", HealthHub.reviewBadge(waitingSafety).destination)
    }

    @Test fun medicineGroupsAndShortCourseProgressRespectLifecycleAndPastState() {
        val ongoing = FolderEntry(
            id = 1, folderId = 1, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "",
            source = FolderEntry.ADDED, sourceId = 0, at = erMs, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = "2026-12-10", course = HealthOrders.COURSE_ONGOING)),
        )
        val shortCourse = FolderEntry(
            id = 2, folderId = 1, kind = "medicine", value = "Ibuprofen", words = "600 mg", quote = "",
            source = FolderEntry.MAIL, sourceId = 10, at = erMs, confirmed = true,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "3", course = HealthOrders.COURSE_SHORT_TERM, duration_days = "7", written = "2026-12-29")),
        )
        val prn = FolderEntry(
            id = 3, folderId = 1, kind = "medicine", value = "Cetirizin", words = "10 mg", quote = "",
            source = FolderEntry.ADDED, sourceId = 0, at = erMs, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(as_needed = true, course = HealthOrders.COURSE_AS_NEEDED)),
        )
        val finishedInfo = HealthOrders.markFinished(HealthOrders.parseInfo(shortCourse), today)
        val finished = shortCourse.copy(id = 4, plan = HealthOrders.encodeInfo(finishedInfo))
        assertFalse(HealthOrders.repeats(finishedInfo))
        assertNull(HealthOrders.order("Ibuprofen", finishedInfo, "DE").turn)
        assertEquals("Finished \u00B7 1 Jan 2027", HealthOrders.rowLine(finished, finishedInfo, "DE", today))

        val groups = HealthHub.medicineGroups(listOf(ongoing, shortCourse, prn, finished), "DE", today)
        assertEquals(listOf(1L), groups.ongoing.map { it.id })
        assertEquals(listOf(2L), groups.shortCourses.map { it.id })
        assertEquals(listOf(3L), groups.asNeeded.map { it.id })
        assertEquals(listOf(4L), groups.past.map { it.id })

        val progress = HealthOrders.shortCourseProgress(HealthOrders.parseInfo(shortCourse), erDay, today)
        assertEquals("Day 4 of 7 \u00B7 Ends Mon 4 Jan", progress)
        assertEquals(4f / 7f, HealthOrders.shortCourseFraction(HealthOrders.parseInfo(shortCourse), erDay, today)!!, 0.001f)
    }

    @Test fun todayAndNextExcludesSafetyNetsShortCoursesAndBookedFollowUps() {
        val ongoing = FolderEntry(
            id = 1, folderId = 1, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "",
            source = FolderEntry.ADDED, sourceId = 0, at = erMs, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = "2026-12-10", course = HealthOrders.COURSE_ONGOING)),
        )
        val shortMed = FolderEntry(
            id = 2, folderId = 1, kind = "medicine", value = "Ibuprofen", words = "600 mg", quote = "",
            source = FolderEntry.ADDED, sourceId = 0, at = erMs, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "3", course = HealthOrders.COURSE_SHORT_TERM, duration_days = "7")),
        )
        val safety = FolderEntry(
            id = 3, folderId = 1, kind = "safety_net", label = "safety_net", value = "Seek immediate help",
            words = "Seek immediate help", quote = "Seek immediate help", source = FolderEntry.MAIL, sourceId = 10, at = erMs, confirmed = true,
        )
        val followUp = FolderEntry(
            id = 4, folderId = 1, kind = "care_step", label = "follow_up", value = "Return to orthopedist",
            words = "Book orthopedist follow-up", due = "2027-01-12", quote = "Return", source = FolderEntry.MAIL, sourceId = 10, at = erMs, confirmed = true,
            plan = HealthOrders.encodeCareStep(CareStepInfo(kind = "follow_up", due = "2027-01-12", date = "2026-12-29")),
        )
        val booked = followUp.copy(id = 5, label = "booked")
        val state = FolderState(emptyList(), listOf(ongoing, shortMed, safety, followUp, booked), zone, today = today)
        val next = HealthHub.todayAndNext(state, "DE", today, limit = 3)
        assertEquals(listOf(1L, 4L), next.map { it.entry.id })
        assertTrue(next[0] is HealthHub.NextAction.RepeatOrder)
        assertTrue(next[1] is HealthHub.NextAction.FollowUp)
    }

    @Test fun episodeArchivePromptWaitsUntilShortMedsAndFollowUpsFinish() {
        val m = paper(10, "ER", title = "ER report")
        val activeMed = FolderEntry(
            id = 1, folderId = 1, kind = "medicine", value = "Ibuprofen", words = "600 mg", quote = "",
            source = FolderEntry.MAIL, sourceId = 10, at = erMs, confirmed = true,
            plan = HealthOrders.encodeInfo(MedicineInfo(course = HealthOrders.COURSE_SHORT_TERM, end_date = "2027-01-05", written = "2026-12-29")),
        )
        val doneMed = activeMed.copy(plan = HealthOrders.encodeInfo(HealthOrders.markFinished(HealthOrders.parseInfo(activeMed), today)))
        val openFollowUp = FolderEntry(
            id = 2, folderId = 1, kind = "care_step", label = "follow_up", value = "See ortho", words = "See ortho",
            due = "2027-01-12", quote = "See ortho", source = FolderEntry.MAIL, sourceId = 10, at = erMs, confirmed = true,
            plan = HealthOrders.encodeCareStep(CareStepInfo(kind = "follow_up", due = "2027-01-12", date = "2026-12-29", paper_kind = "er_report")),
        )
        val bookedFollowUp = openFollowUp.copy(label = "booked")
        val safety = FolderEntry(
            id = 3, folderId = 1, kind = "safety_net", label = "safety_net", value = "Red flag", words = "Red flag",
            quote = "Red flag", source = FolderEntry.MAIL, sourceId = 10, at = erMs, confirmed = true,
        )

        val stillActive = HealthHub.episodeViews(listOf(m), listOf(activeMed, openFollowUp, safety), FolderTold(), today, zone).single()
        assertFalse(stillActive.shouldOfferArchive)
        assertEquals(1, stillActive.visibleSafetyNets.size)

        val ready = HealthHub.episodeViews(listOf(m), listOf(doneMed, bookedFollowUp, safety), FolderTold(hiddenSafetyNets = listOf(3L)), today, zone).single()
        assertTrue(ready.shouldOfferArchive)
        assertEquals(0, ready.visibleSafetyNets.size)
        assertEquals(1, ready.hiddenSafetyNets.size)

        val keptActive = HealthHub.episodeViews(listOf(m), listOf(doneMed, bookedFollowUp), FolderTold(keptActiveEpisodes = listOf(10L)), today, zone).single()
        assertFalse(keptActive.shouldOfferArchive)
    }

    @Test fun explainHelpersStripRefsSplitGlanceAndDetectSavedExplanation() {
        val cleaned = HealthHub.stripParagraphRefs("The disc bulges slightly [2,3].\nSee [details](https://example.test).")
        assertEquals("The disc bulges slightly.\nSee [details](https://example.test).", cleaned)

        val parsed = ExplainParse.parse(
            "## Bottom line\nSimple summary.\n\n## At a glance\n- **Stands out:** Disc bulge [2]\n- **Not seen in this report:** No fracture [3]",
        )
        val split = HealthHub.splitAtAGlance(parsed.atAGlance)
        assertEquals(listOf("Disc bulge"), split.standsOut)
        assertEquals(listOf("No fracture"), split.notSeen)

        val saved = paper(99, "Explanation of MRI", data = "{\"explains\":42}")
        assertTrue(HealthHub.isSavedExplanation(saved))
        assertEquals(42L, HealthHub.explainsPaperId(saved))
        assertFalse(HealthHub.isSavedExplanation(paper(42, "MRI")))

        val header = HealthHub.paperHeaderLabel(ExplainInfo(1, 42, "Your health", "MRI lower back"), paper(42, "MRI lower back"), zone)
        assertEquals("MRI lower back \u00B7 29 Dec 2026", header)
    }

    @Test fun folderWorkBatchKeepSkipConvertBookAndSaveExplanationUndoCleanly() = runBlocking {
        val dao = FakeFolders()
        val fid = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = erMs, kind = Folder.HEALTH))
        val p = dao.insertMail(paper(0, "ER report", title = "ER report").copy(folderId = fid))
        val ids = dao.insertEntries(listOf(
            FolderEntry(folderId = fid, kind = "medicine", value = "Ibuprofen", words = "600 mg", quote = "Ibuprofen", source = FolderEntry.MAIL, sourceId = p, at = erMs, doubt = FolderEntry.AWAITS, plan = HealthOrders.encodeInfo(MedicineInfo(course = HealthOrders.COURSE_SHORT_TERM, duration_days = "7"))),
            FolderEntry(folderId = fid, kind = "diagnosis", value = "LWK 4/5 Bulging", words = "Disc bulge", quote = "Bulging", source = FolderEntry.MAIL, sourceId = p, at = erMs, doubt = FolderEntry.AWAITS, plan = HealthOrders.encodeDiagnosis(DiagnosisInfo(side = "links", date = "2026-12-29"))),
            FolderEntry(folderId = fid, kind = "care_step", label = "follow_up", value = "Return to ortho", words = "See ortho", due = "2027-01-12", quote = "Return", source = FolderEntry.MAIL, sourceId = p, at = erMs, doubt = FolderEntry.AWAITS),
        ))
        var healthAsked = 0
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> healthAsked++; "{}" } }, { erMs }, zone, "English")

        val oldKeep = work.keepEntries(fid, listOf(ids[0], ids[2]))
        assertEquals(2, oldKeep.size)
        assertTrue(dao.entriesOnce(fid).first { it.id == ids[0] }.confirmed)
        work.undo(fid, entries = oldKeep)
        assertFalse(dao.entriesOnce(fid).first { it.id == ids[0] }.confirmed)

        val oldSkip = work.skipEntries(fid, listOf(ids[0]))
        assertTrue(dao.entriesOnce(fid).first { it.id == ids[0] }.gone)
        assertEquals("source paper stays in Papers", 1, dao.mailsOnce(fid).size)
        work.undo(fid, entries = oldSkip)
        assertFalse(dao.entriesOnce(fid).first { it.id == ids[0] }.gone)

        val oldCat = work.convertCategory(fid, ids[1], "finding")
        assertNotNull(oldCat)
        assertEquals("finding", dao.entriesOnce(fid).first { it.id == ids[1] }.kind)
        assertTrue(dao.entriesOnce(fid).first { it.id == ids[1] }.mine)

        val oldBook = work.markBooked(fid, ids[2])
        assertNotNull(oldBook)
        assertEquals("booked", dao.entriesOnce(fid).first { it.id == ids[2] }.label)

        val oldTold = work.setEpisodeState(fid, p, archived = true)
        assertNotNull(oldTold)
        assertTrue(p in FolderTold.of(dao.one(fid)!!).archivedEpisodes)
        work.restoreTold(fid, oldTold!!)
        assertFalse(p in FolderTold.of(dao.one(fid)!!).archivedEpisodes)

        val savedId = work.saveExplanationPaper(fid, p, "ER report", "## Bottom line\nPlain summary.")
        assertNotNull(savedId)
        val savedMail = dao.mailsOnce(fid).single { it.id == savedId }
        assertTrue(savedMail.text.startsWith(HealthWords.EXPLAIN_FIRST_LINE))
        assertTrue(HealthHub.isSavedExplanation(savedMail))
        work.healthRead(fid, onlyIds = setOf(savedId!!))
        assertEquals("saved explanation must never be re-extracted", 0, healthAsked)
    }

    @Test fun healthWordsAvoidTurnLabelsAndDashes() {
        for (s in HealthWords.visible()) {
            assertFalse("your turn in $s", s.contains("your turn", ignoreCase = true))
            assertFalse("their turn in $s", s.contains("their turn", ignoreCase = true))
            assertFalse("em/en dash in $s", '\u2014' in s || '\u2013' in s)
        }
    }
}
