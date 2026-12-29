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
    private fun work(dao: FakeFolders, answered: suspend (FolderEntry, FolderMail) -> Boolean? = { _, _ -> null }, now: Long = day, ask: (String, String) -> String = { _, _ -> """{"entries":[]}""" }, same: suspend (String, String) -> Boolean? = { _, _ -> null }) =
        FolderWork(dao, { emptyList() }, { FolderModel(8_000, ask) }, { now }, zone, same = same, answered = answered)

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
        assertNotNull(work(dao, same = same).join(1, 2))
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
        dao.insertEntries(listOf(
            step(50, 1, 10, "Send the photos", replacedBy = 52),
            step(52, 1, 11, "Look at the machine", day + 1, who = "other"),
            FolderEntry(id = 53, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did("Send the photos"), quote = FolderEntry.ANSWERED, source = FolderEntry.MAIL, sourceId = 12, at = day + 2),
        ))
        assertEquals("Look at the machine", FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone).next?.words)
        work(dao).read(1)
        val s = FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone)
        assertEquals("the cards are the same", listOf(52L), s.stepCards.map { it.id }); assertEquals("You answered. Wait for Shop", s.next?.words)
        assertNotEquals("The shop looks at it now.", dao.one(1)!!.said)
    }

    /** The cases of next-step.json, which the iPhone app runs too. */
    @Test fun theHeadlineWaitsForWhatTheOthersSaidLast() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/next-step.json")!!.readText()).jsonObject
        val zone = ZoneId.of(doc["zone"]!!.jsonPrimitive.content)
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) {
            fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
            fun at(t: String) = java.time.Instant.parse(t).toEpochMilli()
            val rawMails = c["mails"]!!.jsonArray.map { it.jsonObject }
            val mails = rawMails.map { m ->
                val mid = m.s("id").toLong()
                mail(mid, 1, m.s("messageId").ifEmpty { "<$mid@hinge.example>" }, m.s("text").ifEmpty { "Mail" }, at = at(m.s("at")))
                    .copy(senderName = "Hinge Works", own = m.s("own") == "true", refs = m.s("refs"))
            }
            val steps = c["steps"]!!.jsonArray.map { it.jsonObject }.map { e ->
                step(e.s("id").toLong(), 1, e.s("mail").toLong(), e.s("words"), mails.first { it.id == e.s("mail").toLong() }.at, if (e.s("yours") == "true") "person" else "other")
                    .copy(due = e.s("due"), label = e.s("label"))
            }
            var nextId = 9L
            val answered = rawMails.mapNotNull { m ->
                val sid = m["answered"]?.jsonPrimitive?.content?.toLongOrNull() ?: return@mapNotNull null
                val target = steps.first { it.id == sid }
                val from = mails.first { it.id == m.s("id").toLong() }
                FolderEntry(id = nextId++, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(target.words), quote = "Answered", source = FolderEntry.MAIL, sourceId = from.id, at = from.at)
            }
            val done = c.s("done").ifEmpty { null }?.let { FolderEntry(id = nextId++, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(steps[0].words), quote = "Done", source = FolderEntry.SAID, sourceId = 0, at = at(it), fix = FolderEntry.MINE) }
            val s = FolderState(mails, steps + answered + listOfNotNull(done), zone)
            val n = s.next!!
            assertEquals(c.s("name"), listOf(c.s("next"), c.s("by"), c.s("yours")), listOf(n.words, n.by?.toString().orEmpty(), "${n.yours}"))
            c["open"]?.jsonArray?.map { it.jsonPrimitive.content }?.let { assertEquals(c.s("name"), it, s.openSteps.map { e -> e.words }) }
        }
    }

    @Test fun aPoliteReplyAfterAnEditedStepStillAsks() {
        val m1 = mail(1, 1, "<m1@shop.example>", "Send photos", at = day)
        val polite = mail(2, 1, "<m2@home.example>", "Thanks, I will look into it.", at = day + 86_400_000L).copy(own = true, refs = "<m1@shop.example>")
        val m3 = mail(3, 1, "<m3@shop.example>", "Send photos tomorrow", at = day + 2 * 86_400_000L)
        val edited = FolderEntry(id = 1, folderId = 1, kind = "step", who = "person", words = "Send photos on Friday", quote = "Send photos.", source = FolderEntry.MAIL, sourceId = 1, at = m1.at, fix = FolderEntry.MINE, fixedAt = m1.at + 1000, was = "Send photos")
        val later = FolderEntry(id = 2, folderId = 1, kind = "step", who = "person", words = "Send photos tomorrow", quote = "Send photos tomorrow.", source = FolderEntry.MAIL, sourceId = 3, at = m3.at)
        val settled = FolderState.settle(listOf(edited, later), listOf(m1, polite, m3), zone)
        assertEquals(listOf("Send photos tomorrow"), FolderState(listOf(m1, polite, m3), settled, zone).asks.map { it.words })
    }

    @Test fun theLatestCompletedStepSetsTheWait() {
        val m1 = mail(1, 1, "<m1@shop.example>", "Send laptop", at = day)
        val m2 = mail(2, 1, "<m2@shop.example>", "Repair hinge?", at = day + 5 * 86_400_000L)
        val ans = mail(3, 1, "<m3@home.example>", "Yes, repair it.", at = day + 7 * 86_400_000L).copy(own = true, refs = "<m2@shop.example>")
        val s1 = step(1, 1, 1, "Hand the laptop over", day).copy(due = "2026-12-18")
        val s2 = step(2, 1, 2, "Say yes or no to the hinge", m2.at).copy(due = "2027-01-05")
        val done1 = FolderEntry(id = 3, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(s1.words), quote = "Done", source = FolderEntry.SAID, sourceId = 0, at = day + 2 * 86_400_000L, fix = FolderEntry.MINE)
        val done2 = FolderEntry(id = 4, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(s2.words), quote = FolderEntry.ANSWERED, source = FolderEntry.MAIL, sourceId = 3, at = ans.at)
        val next = FolderState(listOf(m1, m2, ans), listOf(s1, s2, done1, done2), zone).next!!
        assertFalse(next.yours)
        assertEquals("You answered. Wait for Shop", next.words)
        assertEquals("2026-12-21", next.since.toString())
    }

    @Test fun aReplyMailEndsTheStepOnlyWhenItActuallyAnswersIt() = runBlocking {
        suspend fun run(replyText: String, decide: Boolean?, mailAt: Long = day + 86_400_000L): Pair<FakeFolders, FolderState> {
            val dao = FakeFolders()
            dao.insert(folder(1, "Laptop repair"))
            val m1 = mail(10, 1, "<m1@shop.example>", "Send photos", at = day)
            val reply = mail(11, 1, "<m2@home.example>", replyText, at = mailAt).copy(own = true, refs = "<m1@shop.example>", readAt = 0)
            dao.insertMails(listOf(m1, reply))
            val open = step(50, 1, 10, "Send photos of the hinge", day).copy(due = "2026-12-15")
            dao.insertEntries(listOf(open))
            work(dao, answered = { _, _ -> decide }).read(1)
            return dao to FolderState(dao.mailsOnce(1), dao.entriesOnce(1), zone)
        }
        // Polite reply rejected by decision model: step stays open, no DONE entry.
        val (dFalse, sFalse) = run("Thanks, I will look into it.", false)
        assertEquals(listOf("Send photos of the hinge"), sFalse.openSteps.map { it.words })
        assertTrue(sFalse.next!!.yours)
        assertTrue(dFalse.entriesOnce(1).none { it.label == FolderEntry.DONE })
        // Polite reply with no decision model answer (offline/missing): fails open.
        val (dNull, sNull) = run("Thanks, I will look into it.", null)
        assertEquals(listOf("Send photos of the hinge"), sNull.openSteps.map { it.words })
        assertTrue(sNull.next!!.yours)
        assertTrue(dNull.entriesOnce(1).none { it.label == FolderEntry.DONE })
        // Real answering reply confirmed by decision model: step ends with ANSWERED DONE entry.
        val (dTrue, sTrue) = run("Here are the photos of the hinge.", true)
        assertTrue(sTrue.openSteps.isEmpty())
        assertEquals("You answered. Wait for Shop", sTrue.next!!.words)
        assertFalse(sTrue.next!!.yours)
        assertTrue(dTrue.entriesOnce(1).any { it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED && it.sourceId == 11L })
        // Late step kept open after a newer mail can still be ended by Done or Take out.
        val (dDone, sDone) = run("Thanks, I will look into it.", false, mailAt = day + 5 * 86_400_000L)
        assertEquals(listOf("Send photos of the hinge"), sDone.openSteps.map { it.words })
        val doneId = FolderCare(work(dDone, now = day + 5 * 86_400_000L)).done(1, 50)
        assertNotNull(doneId)
        assertTrue(FolderState(dDone.mailsOnce(1), dDone.entriesOnce(1), zone).openSteps.isEmpty())
        val (dOut, _) = run("Thanks, I will look into it.", false, mailAt = day + 5 * 86_400_000L)
        assertTrue(work(dOut).takeOut(1, 50).isNotEmpty())
        assertTrue(FolderState(dOut.mailsOnce(1), dOut.entriesOnce(1), zone).openSteps.isEmpty())
    }

    @Test fun aReplyReadBeforeOrSeparatelyFromItsStepStillClosesIt() = runBlocking {
        val stepJson = """{"entries":[{"mail":"1","kind":"todo","who":"owner","label":"send","words":"Send photos of the hinge","quote":"Please send photos of the hinge."}]}"""
        val ask: (String, String) -> String = { _, user -> if ("My hinge broke." !in user && "Please send photos of the hinge." in user) stepJson else """{"entries":[]}""" }
        // Multi-batch in one read: owner started the thread so the own batch runs before the shop batch.
        val d1 = FakeFolders(); d1.insert(folder(1, "Laptop repair"))
        val m0 = mail(10, 1, "<m0@home.example>", "My hinge broke.", at = day - 1_000L).copy(sender = "me@home.example", senderName = "Me", own = true, readAt = 0)
        val m1 = mail(11, 1, "<m1@shop.example>", "Please send photos of the hinge.", at = day).copy(refs = "<m0@home.example>", readAt = 0)
        val m2 = mail(12, 1, "<m2@home.example>", "Here are the photos of the hinge.", at = day + 86_400_000L).copy(sender = "me@home.example", senderName = "Me", own = true, refs = "<m0@home.example> <m1@shop.example>", readAt = 0)
        d1.insertMails(listOf(m0, m1, m2))
        val asked1 = ArrayList<Long>()
        work(d1, answered = { _, m -> asked1 += m.id; m.id == 12L }, now = day + 86_400_000L, ask = ask).read(1)
        assertFalse("thread starter before step is not asked", 10L in asked1)
        assertEquals(listOf(12L), asked1)
        val s1 = FolderState(d1.mailsOnce(1), d1.entriesOnce(1), zone)
        assertTrue(s1.openSteps.isEmpty())
        assertEquals("You answered. Wait for Shop", s1.next?.words)
        assertFalse(s1.next!!.yours)
        assertEquals(1, d1.entriesOnce(1).count { it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED && it.sourceId == 12L })
        // Incoming mail accepted or retried after the own reply was already read.
        val d2 = FakeFolders(); d2.insert(folder(1, "Laptop repair"))
        val late = mail(11, 1, "<m1@shop.example>", "Please send photos of the hinge.", at = day).copy(readAt = 0)
        val already = mail(12, 1, "<m2@home.example>", "Here are the photos of the hinge.", at = day + 86_400_000L).copy(sender = "me@home.example", senderName = "Me", own = true, refs = "<m1@shop.example>", readAt = day + 86_400_000L)
        d2.insertMails(listOf(late, already))
        work(d2, answered = { _, m -> m.id == 12L }, now = day + 86_400_000L, ask = ask).read(1)
        val s2 = FolderState(d2.mailsOnce(1), d2.entriesOnce(1), zone)
        assertTrue(s2.openSteps.isEmpty())
        assertEquals("You answered. Wait for Shop", s2.next?.words)
        assertEquals(1, d2.entriesOnce(1).count { it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED && it.sourceId == 12L })
    }

    @Test fun twoOwnRepliesCloseAStepOnceWithoutExtraModelCalls() = runBlocking {
        // Two answering own mails in the same batch: only the earliest runs and only one DONE event is written.
        val d1 = FakeFolders(); d1.insert(folder(1, "Laptop repair"))
        d1.insertMails(listOf(
            mail(10, 1, "<m1@shop.example>", "Send photos", at = day),
            mail(11, 1, "<r1@home.example>", "Here are the photos.", at = day + 1_000L).copy(own = true, refs = "<m1@shop.example>", readAt = 0),
            mail(12, 1, "<r2@home.example>", "Just confirming I sent the photos.", at = day + 2_000L).copy(own = true, refs = "<m1@shop.example>", readAt = 0),
        ))
        d1.insertEntries(listOf(step(50, 1, 10, "Send photos of the hinge", day)))
        var calls1 = 0
        work(d1, answered = { _, _ -> calls1++; true }, now = day + 2_000L).read(1)
        assertEquals(1, calls1)
        val done1 = d1.entriesOnce(1).filter { it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED }
        assertEquals(listOf(11L), done1.map { it.sourceId })
        assertTrue(FolderState(d1.mailsOnce(1), d1.entriesOnce(1), zone).openSteps.isEmpty())
        // Polite reply first, real answer second: polite one is rejected and cached, second closes the step.
        val d2 = FakeFolders(); d2.insert(folder(1, "Laptop repair"))
        d2.insertMails(listOf(
            mail(10, 1, "<m1@shop.example>", "Send photos", at = day),
            mail(11, 1, "<r1@home.example>", "Thanks, I will look into it.", at = day + 1_000L).copy(own = true, refs = "<m1@shop.example>", readAt = 0),
            mail(12, 1, "<r2@home.example>", "Here are the photos.", at = day + 2_000L).copy(own = true, refs = "<m1@shop.example>", readAt = 0),
        ))
        d2.insertEntries(listOf(step(50, 1, 10, "Send photos of the hinge", day)))
        var calls2 = 0
        work(d2, answered = { _, m -> calls2++; m.id == 12L }, now = day + 2_000L).read(1)
        assertEquals(2, calls2)
        val done2 = d2.entriesOnce(1).filter { it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED }
        assertEquals(listOf(12L), done2.map { it.sourceId })
    }

    @Test fun existingReadOwnRepliesAreCheckedOnceOnRead() = runBlocking {
        // Offline decision model retries later; false is cached so a second read skips it.
        val d1 = FakeFolders(); d1.insert(folder(1, "Laptop repair"))
        d1.insertMails(listOf(
            mail(10, 1, "<m1@shop.example>", "Send photos", at = day),
            mail(11, 1, "<r1@home.example>", "Thanks, I will look into it.", at = day + 1_000L).copy(own = true, refs = "<m1@shop.example>"),
        ))
        d1.insertEntries(listOf(step(50, 1, 10, "Send photos of the hinge", day)))
        var decide: Boolean? = null; var calls = 0
        val w1 = work(d1, answered = { _, _ -> calls++; decide }, now = day + 2_000L)
        w1.read(1)
        assertEquals(1, calls)
        assertEquals(listOf("Send photos of the hinge"), FolderState(d1.mailsOnce(1), d1.entriesOnce(1), zone).openSteps.map { it.words })
        decide = false
        w1.read(1)
        assertEquals(2, calls)
        w1.read(1)
        assertEquals("rejected pair is not asked again", 2, calls)
        // Already-read real reply from before upgrade closes the step with no unread mails.
        val d2 = FakeFolders(); d2.insert(folder(1, "Laptop repair"))
        d2.setSaid(1, "Old sentence.")
        d2.insertMails(listOf(
            mail(10, 1, "<m1@shop.example>", "Send photos", at = day),
            mail(11, 1, "<r1@home.example>", "Here are the photos.", at = day + 1_000L).copy(own = true, refs = "<m1@shop.example>"),
        ))
        d2.insertEntries(listOf(step(50, 1, 10, "Send photos of the hinge", day)))
        work(d2, answered = { _, _ -> true }, now = day + 2_000L).read(1)
        val s2 = FolderState(d2.mailsOnce(1), d2.entriesOnce(1), zone)
        assertTrue(s2.openSteps.isEmpty())
        assertEquals("You answered. Wait for Shop", s2.next?.words)
        assertNotEquals("Old sentence.", d2.one(1)!!.said)
    }

    @Test fun takingOutAnAnsweredEventDoesNotRecloseItOnRead() = runBlocking {
        // False-positive answeredAgain event: Take out reopens the step, read skips (e, m), Undo restores it.
        val d1 = FakeFolders(); d1.insert(folder(1, "Laptop repair"))
        d1.insertMails(listOf(
            mail(10, 1, "<m1@shop.example>", "Send photos", at = day),
            mail(11, 1, "<r1@home.example>", "Thanks, I will look into it.", at = day + 1_000L).copy(own = true, refs = "<m1@shop.example>"),
        ))
        d1.insertEntries(listOf(step(50, 1, 10, "Send photos of the hinge", day)))
        var calls1 = 0
        val w1 = work(d1, answered = { _, _ -> calls1++; true }, now = day + 2_000L)
        w1.read(1)
        assertEquals(1, calls1)
        val done1 = d1.entriesOnce(1).single { it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED }
        val old1 = w1.takeOut(1, done1.id)
        assertEquals(listOf("Send photos of the hinge"), FolderState(d1.mailsOnce(1), d1.entriesOnce(1), zone).openSteps.map { it.words })
        calls1 = 0
        w1.read(1)
        assertEquals("taken-out pair is not asked again", 0, calls1)
        assertEquals(listOf("Send photos of the hinge"), FolderState(d1.mailsOnce(1), d1.entriesOnce(1), zone).openSteps.map { it.words })
        assertTrue(d1.entriesOnce(1).none { !it.gone && it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED })
        assertTrue(FolderTold.of(d1.one(1)!!).answeredRead.isEmpty())
        w1.undo(1, entries = old1)
        assertTrue(FolderState(d1.mailsOnce(1), d1.entriesOnce(1), zone).openSteps.isEmpty())
        assertEquals(1, d1.entriesOnce(1).count { !it.gone && it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED && it.id == done1.id })
        w1.read(1)
        assertEquals(0, calls1)
        assertEquals(1, d1.entriesOnce(1).count { !it.gone && it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED })
        // replySent event: Take out reopens the step, read skips the sent mail, Undo restores it.
        val d2 = FakeFolders(); d2.insert(folder(1, "Laptop repair"))
        d2.insertMails(listOf(mail(10, 1, "<m1@shop.example>", "Send photos", at = day)))
        d2.insertEntries(listOf(step(50, 1, 10, "Send photos of the hinge", day)))
        var calls2 = 0
        val w2 = work(d2, answered = { _, _ -> calls2++; true }, now = day + 2_000L)
        FolderCare(w2).replySent(1, ReplyDraft(step = 50, choice = "", mail = 10, to = "help@shop.example", subject = "Re: Send photos", body = "Here are the photos."), "<r1@home.example>")
        val sent = d2.mailsOnce(1).single { it.own }
        d2.updateMails(listOf(sent.copy(readAt = sent.at)))
        val done2 = d2.entriesOnce(1).single { it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED }
        val old2 = w2.takeOut(1, done2.id)
        assertEquals(listOf("Send photos of the hinge"), FolderState(d2.mailsOnce(1), d2.entriesOnce(1), zone).openSteps.map { it.words })
        w2.read(1)
        assertEquals("taken-out replySent pair is not asked again", 0, calls2)
        assertEquals(listOf("Send photos of the hinge"), FolderState(d2.mailsOnce(1), d2.entriesOnce(1), zone).openSteps.map { it.words })
        assertTrue(d2.entriesOnce(1).none { !it.gone && it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED })
        assertTrue(FolderTold.of(d2.one(1)!!).answeredRead.isEmpty())
        w2.undo(1, entries = old2)
        assertTrue(FolderState(d2.mailsOnce(1), d2.entriesOnce(1), zone).openSteps.isEmpty())
        assertEquals(1, d2.entriesOnce(1).count { !it.gone && it.label == FolderEntry.DONE && it.quote == FolderEntry.ANSWERED && it.id == done2.id })
    }

    @Test fun closingFolderWhileCheckingAnswersStopsRemainingCalls() = runBlocking {
        // answered returns false after folder is removed: stops without calling again or writing answeredRead.
        val d1 = FakeFolders(); d1.insert(folder(1, "Laptop repair"))
        d1.insertMails(listOf(
            mail(10, 1, "<m1@shop.example>", "Send photos", at = day),
            mail(11, 1, "<r1@home.example>", "First reply.", at = day + 1_000L).copy(own = true, refs = "<m1@shop.example>"),
            mail(12, 1, "<r2@home.example>", "Second reply.", at = day + 2_000L).copy(own = true, refs = "<m1@shop.example>"),
        ))
        d1.insertEntries(listOf(step(50, 1, 10, "Send photos of the hinge", day)))
        var calls1 = 0
        work(d1, answered = { _, _ -> calls1++; d1.setState(1, Folder.REMOVED); false }, now = day + 3_000L).read(1)
        assertEquals(1, calls1)
        assertTrue(FolderTold.of(d1.one(1)!!).answeredRead.isEmpty())
        // answered returns true after folder is removed: stops without checking remaining steps or inserting DONE.
        val d2 = FakeFolders(); d2.insert(folder(1, "Laptop repair"))
        d2.insertMails(listOf(
            mail(10, 1, "<m1@shop.example>", "Send photos", at = day),
            mail(11, 1, "<m2@shop.example>", "Send serial", at = day),
            mail(12, 1, "<r1@home.example>", "Here is both.", at = day + 1_000L).copy(own = true, refs = "<m1@shop.example> <m2@shop.example>"),
        ))
        d2.insertEntries(listOf(
            step(50, 1, 10, "Send photos of the hinge", day),
            step(51, 1, 11, "Send the serial number", day),
        ))
        var calls2 = 0
        work(d2, answered = { _, _ -> calls2++; d2.setState(1, Folder.REMOVED); true }, now = day + 2_000L).read(1)
        assertEquals(1, calls2)
        assertTrue(d2.entriesOnce(1).none { it.label == FolderEntry.DONE })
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
