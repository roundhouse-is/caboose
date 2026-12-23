package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Putting two folders together, with one Undo for both. The same cases on the iPhone. */
class FolderJoinTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 12, 14).atStartOfDay(zone).toInstant().toEpochMilli()

    private fun folder(id: Long, name: String, given: String = "", state: String = Folder.KEPT, created: Long = 1000L, told: String = "") =
        Folder(id = id, name = name, state = state, createdAt = created, checkedAt = 1000L, said = Folder.NONE, given = given, told = told)
    private fun mail(id: Long, folder: Long, messageId: String, subject: String = "Mail", at: Long = day) =
        FolderMail(id = id, folderId = folder, account = "1", box = "all", uid = id, messageId = messageId, sender = "help@shop.example",
            senderName = "Shop", subject = subject, at = at, text = subject, place = FolderMail.IN, fits = "yes", readAt = at, byPerson = true)
    private fun work(dao: FakeFolders, same: suspend (String, String) -> Boolean? = { _, _ -> null }) =
        FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, { day }, zone, same = same)

    @Test fun oneCopyOfASharedMail() = runBlocking {
        val dao = FakeFolders()
        dao.insert(folder(1, "Washing machine", created = 2000)); dao.insert(folder(2, "New washing machine", created = 1000))
        val sharedKeep = mail(10, 1, "<shared@shop.example>", "Claim KL-4471")
        val uniqueKeep = mail(11, 1, "<keep@shop.example>", "Delivery")
        val sharedOther = mail(20, 2, "<shared@shop.example>", "Claim KL-4471 again")
        val uniqueOther = mail(21, 2, "<other@shop.example>", "Repair visit")
        dao.insertMails(listOf(sharedKeep, uniqueKeep, sharedOther, uniqueOther))
        val eKeep = FolderEntry(id = 30, folderId = 1, kind = "number", label = "case", words = "Case number", value = "KL-4471", quote = "Claim KL-4471", source = FolderEntry.MAIL, sourceId = 10, at = day)
        val eOther = FolderEntry(id = 40, folderId = 2, kind = "number", label = "case", words = "Case number", value = "KL-4471", quote = "Claim KL-4471 again", source = FolderEntry.MAIL, sourceId = 20, at = day + 1000)
        val eVisit = FolderEntry(id = 41, folderId = 2, kind = "event", words = "Repair visit booked", quote = "Repair visit", source = FolderEntry.MAIL, sourceId = 21, at = day + 1000)
        dao.insertEntries(listOf(eKeep, eOther, eVisit))
        val r = work(dao).join(1, 2)
        assertNotNull(r)
        val mails = dao.mailsOnce(1).filter { it.place == FolderMail.IN && !it.isPaper }
        assertEquals(listOf("<shared@shop.example>", "<keep@shop.example>", "<other@shop.example>").toSet(), mails.map { it.messageId }.toSet())
        assertEquals(3, mails.size)
        val unique = mails.single { it.messageId == "<other@shop.example>" }
        val visit = dao.entriesOnce(1).single { it.id == 41L || it.words == "Repair visit booked" }
        assertEquals(unique.id, visit.sourceId)
        val shared = mails.single { it.messageId == "<shared@shop.example>" }
        assertTrue(dao.entriesOnce(1).filter { it.kind == "number" }.all { it.sourceId == shared.id })
        assertEquals(Folder.REMOVED, dao.one(2)!!.state)
    }

    @Test fun twinStepsStayOnce() = runBlocking {
        val dao = FakeFolders()
        dao.insert(folder(1, "Washing machine", created = 2000)); dao.insert(folder(2, "New washing machine", created = 1000))
        val m1 = mail(10, 1, "<m1@shop.example>", "Pay the invoice"); val m2 = mail(20, 2, "<m2@shop.example>", "Settle the bill")
        dao.insertMails(listOf(m1, m2))
        val s1 = FolderEntry(id = 50, folderId = 1, kind = "step", who = "person", words = "Pay the invoice", due = "2026-12-20", quote = "Pay the invoice.", source = FolderEntry.MAIL, sourceId = 10, at = day)
        val s2 = FolderEntry(id = 60, folderId = 2, kind = "step", who = "person", words = "Settle the bill", due = "2026-12-21", quote = "Settle the bill.", source = FolderEntry.MAIL, sourceId = 20, at = day + 1000)
        dao.insertEntries(listOf(s1, s2))
        val same: suspend (String, String) -> Boolean? = { a, b -> (a == "Pay the invoice" && b == "Settle the bill") || (a == "Settle the bill" && b == "Pay the invoice") }
        assertNotNull(work(dao, same).join(1, 2))
        val entries = dao.entriesOnce(1)
        assertEquals(setOf("Pay the invoice", "Settle the bill"), entries.filter { it.kind == "step" }.map { it.words }.toSet())
        val ids = dao.mailsOnce(1).associate { it.messageId to it.id }
        assertEquals(setOf(ids.getValue("<m1@shop.example>"), ids.getValue("<m2@shop.example>")), entries.filter { it.kind == "step" }.map { it.sourceId }.toSet())
        val state = FolderState(dao.mailsOnce(1), entries, zone)
        assertEquals(1, state.stepCards.size)
    }

    /** What the decision model said when the folders were put together is kept only in the link, so opening the folder must leave it. */
    @Test fun twinStepsStayOnceWhenTheFolderIsReadAgain() = runBlocking {
        for (shared in listOf(false, true)) {
            val dao = FakeFolders()
            dao.insert(folder(1, "Washing machine", created = 2000)); dao.insert(folder(2, "New washing machine", created = 1000))
            dao.insertMails(listOf(mail(10, 1, "<m1@shop.example>", "Pay the invoice"), mail(20, 2, if (shared) "<m1@shop.example>" else "<m2@shop.example>", "Settle the bill")))
            dao.insertEntries(listOf(
                FolderEntry(id = 50, folderId = 1, kind = "step", who = "person", words = "Pay the invoice", quote = "Pay the invoice.", source = FolderEntry.MAIL, sourceId = 10, at = day),
                FolderEntry(id = 60, folderId = 2, kind = "step", who = "person", words = "Settle the bill", quote = "Settle the bill.", source = FolderEntry.MAIL, sourceId = 20, at = if (shared) day else day + 1000)))
            val w = work(dao) { _, _ -> true }
            assertNotNull(w.join(1, 2))
            val stored = dao.entriesOnce(1)
            w.read(1); w.read(1)
            assertEquals("one mail in both: $shared", 1, FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone).stepCards.size)
            assertEquals(stored, dao.entriesOnce(1))
        }
    }

    /** The answer is kept and not only the link, so settling the folder anew after an edit leaves one step. */
    @Test fun twinStepsStayOnceAfterAnEdit() = runBlocking {
        for (shared in listOf(false, true)) {
            val dao = FakeFolders()
            dao.insert(folder(1, "Washing machine", created = 2000)); dao.insert(folder(2, "New washing machine", created = 1000))
            dao.insertMails(listOf(mail(10, 1, "<m1@shop.example>"), mail(20, 2, if (shared) "<m1@shop.example>" else "<m2@shop.example>")))
            dao.insertEntries(listOf(step(50, 1, 10, "Pay the invoice"), step(60, 2, 20, "Settle the bill", if (shared) day else day + 1)))
            val w = work(dao) { _, _ -> true }
            assertNotNull(w.join(1, 2))
            val open = FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone).stepCards.single()
            w.correct(1, open.copy(words = "Pay it by card"))
            assertEquals("one mail in both: $shared", listOf("Pay it by card"), FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone).stepCards.map { it.words })
        }
    }

    /** An earlier version let a step of the others hide both, and kept nowhere that the two are one. */
    @Test fun twinsThatAStepOfTheOthersHidComeBackAsOne() = runBlocking {
        val dao = FakeFolders(); var asked = 0
        dao.insert(folder(1, "Washing machine"))
        dao.insertMails(listOf(mail(10, 1, "<m1@shop.example>"), mail(11, 1, "<m2@shop.example>", at = day + 1), mail(12, 1, "<m3@shop.example>", at = day + 2)))
        dao.insertEntries(listOf(step(50, 1, 10, "Send the photos", replacedBy = 52), step(51, 1, 11, "Mail them the pictures", day + 1, replacedBy = 52), step(52, 1, 12, "Send the offer", day + 2, who = "other")))
        val w = work(dao) { _, _ -> asked++; true }
        w.read(1)
        assertEquals(listOf(51L, 52L), FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone).stepCards.map { it.id })
        w.settled(1); w.read(1)
        assertEquals("it holds after a full settle", listOf(51L, 52L), FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone).stepCards.map { it.id })
        assertEquals("and is asked once", 1, asked)
    }

    @Test fun theSentencesGoWhenOnlyTheHeadlineChanges() = runBlocking {
        val dao = FakeFolders()
        dao.insert(folder(1, "Washing machine")); dao.setSaid(1, "The shop looks at it now.")
        dao.insertMails(listOf(mail(10, 1, "<m1@shop.example>"), mail(11, 1, "<m2@shop.example>", at = day + 1), mail(12, 1, "<m3@home.example>", at = day + 2).copy(own = true)))
        dao.insertEntries(listOf(step(50, 1, 10, "Send the photos", replacedBy = 52), step(52, 1, 11, "Look at the machine", day + 1, who = "other")))
        assertEquals("Look at the machine", FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone).next?.words)
        work(dao).read(1)
        val s = FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone)
        assertEquals("the cards are the same", listOf(52L), s.stepCards.map { it.id }); assertEquals("You answered. Wait for Shop", s.next?.words)
        assertNotEquals("The shop looks at it now.", dao.one(1)!!.said)
    }

    /** The cases of next-step.json, which the iPhone app runs too. */
    @Test fun theHeadlineWaitsForWhatTheOthersSaidLast() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/next-step.json")!!.readText()).jsonObject
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) {
            fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
            fun at(t: String) = java.time.Instant.parse(t).toEpochMilli()
            val mails = c["mails"]!!.jsonArray.map { it.jsonObject }.map { m -> mail(m.s("id").toLong(), 1, "<${m.s("id")}@hinge.example>", at = at(m.s("at"))).copy(senderName = "Hinge Works", own = m.s("own") == "true") }
            val steps = c["steps"]!!.jsonArray.map { it.jsonObject }.map { e -> step(e.s("id").toLong(), 1, e.s("mail").toLong(), e.s("words"), mails.first { it.id == e.s("mail").toLong() }.at, if (e.s("yours") == "true") "person" else "other").copy(due = e.s("due")) }
            val done = c.s("done").ifEmpty { null }?.let { FolderEntry(id = 9, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(steps[0].words), quote = "Done", source = FolderEntry.SAID, sourceId = 0, at = at(it), fix = FolderEntry.MINE) }
            val n = FolderState(mails, steps + listOfNotNull(done), ZoneId.of(doc["zone"]!!.jsonPrimitive.content)).next!!
            assertEquals(c.s("name"), listOf(c.s("next"), c.s("by"), c.s("yours")), listOf(n.words, n.by?.toString().orEmpty(), "${n.yours}"))
        }
    }
    private fun step(id: Long, folder: Long, mail: Long, words: String, at: Long = day, who: String = "person", replacedBy: Long? = null) =
        FolderEntry(id = id, folderId = folder, kind = "step", who = who, words = words, quote = "$words.", source = FolderEntry.MAIL, sourceId = mail, at = at, replacedBy = replacedBy)

    @Test fun givenNameWins() = runBlocking {
        data class Case(val keepName: String, val keepGiven: String, val keepAt: Long, val otherName: String, val otherGiven: String, val otherAt: Long, val want: String, val change: String? = null)
        val cases = listOf(
            Case("Washing machine", "My washer", 1000, "New washing machine", "Other name", 2000, "My washer"),
            Case("Older name", "", 1000, "Newer name", "The person's name", 2000, "The person's name"),
            Case("Older name", "", 1000, "Newer name", "", 2000, "Older name"),
            Case("Kept name", "", 2000, "Older name", "", 1000, "Older name"),
            Case("Kept name", "", 2000, "Older name", "", 1000, "Chosen name", "Chosen name"),
        )
        for ((i, c) in cases.withIndex()) {
            val dao = FakeFolders()
            dao.insert(folder(1, c.keepName, c.keepGiven, created = c.keepAt)); dao.insert(folder(2, c.otherName, c.otherGiven, created = c.otherAt))
            assertNotNull(work(dao).join(1, 2, c.change))
            assertEquals("case $i", c.want, dao.one(1)!!.shown)
        }
    }

    @Test fun remindersOffOnlyIfBothOff() = runBlocking {
        for ((a, b, want) in listOf(Triple(true, false, false), Triple(false, true, false), Triple(true, true, true), Triple(false, false, false))) {
            val dao = FakeFolders()
            dao.insert(folder(1, "One", told = FolderTold.write(FolderTold(off = a))))
            dao.insert(folder(2, "Two", told = FolderTold.write(FolderTold(off = b))))
            assertNotNull(work(dao).join(1, 2))
            assertEquals("$a and $b", want, FolderTold.of(dao.one(1)!!).off)
        }
    }

    @Test fun undoBringsBothBack() = runBlocking {
        val dao = FakeFolders()
        val told1 = FolderTold.write(FolderTold(off = true, moved = mapOf("turn:50:2026-12-20" to "2026-12-21")))
        val told2 = FolderTold.write(FolderTold(apart = listOf("1:2")))
        dao.insert(folder(1, "Washing machine", created = 2000, told = told1)); dao.insert(folder(2, "New washing machine", given = "New washer", created = 1000, told = told2))
        val m1 = mail(10, 1, "<m1@shop.example>", "Claim KL-4471"); val m2 = mail(20, 2, "<m2@shop.example>", "Repair visit")
        dao.insertMails(listOf(m1, m2))
        val e1 = FolderEntry(id = 50, folderId = 1, kind = "step", who = "person", words = "Pay the invoice", quote = "Pay it", source = FolderEntry.ADDED, sourceId = 0, at = day)
        val e2 = FolderEntry(id = 60, folderId = 2, kind = "event", words = "Visit booked", quote = "Visit", source = FolderEntry.MAIL, sourceId = 20, at = day)
        dao.insertEntries(listOf(e1, e2))
        val before1 = dao.one(1)!!; val before1Mails = dao.mailsOnce(1).map { it.copy() }; val before1Entries = dao.entriesOnce(1).map { it.copy() }
        val before2 = dao.one(2)!!; val before2Mails = dao.mailsOnce(2).map { it.copy() }; val before2Entries = dao.entriesOnce(2).map { it.copy() }
        val w = work(dao)
        val r = w.join(1, 2)
        assertNotNull(r)
        w.undoMove(r!!)
        assertEquals(before1, dao.one(1)); assertEquals(before2, dao.one(2))
        assertEquals(before1Mails, dao.mailsOnce(1)); assertEquals(before1Entries, dao.entriesOnce(1))
        assertEquals(before2Mails, dao.mailsOnce(2)); assertEquals(before2Entries, dao.entriesOnce(2))
    }
}
