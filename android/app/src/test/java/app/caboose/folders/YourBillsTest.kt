package app.caboose.folders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Your bills is made once, with its recipe and no mailbox, and Paid on a case marks the bill's step done until Not paid after all. */
class YourBillsTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-19T10:00:00Z").toEpochMilli()
    private val dao = FakeFolders()
    private val work = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone)

    @Test fun `Your bills is one kept folder with the built-in recipe`() = runBlocking {
        val id = work.bills()
        val f = dao.one(id)!!
        assertEquals(Folder.KEPT, f.state); assertEquals(Folder.BILLS, f.kind); assertEquals("Your bills", f.shown)
        assertEquals(Recipes.text(Recipes.builtin(Folder.BILLS)!!), f.recipe)
        assertTrue(f.boxIds().isEmpty())
        assertNotNull(Recipes.of(f.recipe))
        assertEquals(id, work.bills())
        assertEquals(1, dao.allOnce().count { it.kind == Folder.BILLS })
    }

    @Test fun `what the folder has to say is worked out beside the thread that asks`(): Unit = runBlocking {
        val id = work.bills(); val on = mutableSetOf<Thread>()
        FolderCare(FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { on += Thread.currentThread(); now }, zone = zone)).next(id)
        assertTrue(on.isNotEmpty()); assertFalse(Thread.currentThread() in on)
    }

    @Test fun `Paid marks the step done and Not paid after all opens it again`() = runBlocking {
        val id = work.bills()
        dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan", now - 86_400_000L, "Stromwerk Beispiel"))
        val bill = app.caboose.bills.Bill(payee = "Stromwerk Beispiel", amount = "84.00", currency = "EUR", due = "2026-12-21", account = "DE89370400440532013000")
        dao.insertEntries(FolderBill.merge(dao.mailsOnce(id).first(), emptyList(), bill))
        val today = LocalDate.parse("2026-12-19")
        fun case() = runBlocking { BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, today).single() }
        assertTrue(case().open)
        val done = FolderCare(work).done(id, case().id)
        assertNotNull(done)
        assertFalse(case().open); assertEquals("Paid 19 Dec, you said", case().state)
        work.untell(id, listOf(done!!))
        assertTrue(case().open); assertEquals("Due Mon 21 Dec", case().state)
    }

    /** Two bills of one payee and a third of another, as papers of Your bills. Gives the folder. */
    private suspend fun two(w: FolderWork): Long {
        val id = w.bills()
        fun put(at: Long, payee: String, text: String) = runBlocking {
            dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan", at, text))
            val bill = app.caboose.bills.Bill(payee = payee, amount = "84.00", currency = "EUR", due = "2026-12-21", account = "DE89370400440532013000")
            dao.insertEntries(FolderBill.merge(dao.mailsOnce(id).maxByOrNull { it.id }!!, emptyList(), bill).map { it.copy(at = at) })
        }
        put(now - 3_000, "Stromwerk Beispiel", "Stromwerk Beispiel\nVertragsnummer: V-48151\nAbschlag 84,00 EUR")
        put(now - 2_000, "Malerbetrieb Lindner", "Malerbetrieb Lindner\nRechnung 84,00 EUR")
        return id
    }
    private fun sections(id: Long) = runBlocking { dao.entriesOnce(id).mapNotNull(FolderBill::of).associate { it.payee to (it.section to it.how) } }

    @Test fun `the decision model's answer is kept on each bill, and a missing answer keeps nothing`() = runBlocking {
        val asked = mutableListOf<BillSections.Facts>()
        val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone, section = { f -> asked += f; if (f.creditor.startsWith("Strom")) mapOf("subscriptions" to 0.9, "one_off" to 0.1) else mapOf("medical" to 0.4, "one_off" to 0.35) })
        val id = two(w)
        w.sectionBills(id)
        assertEquals(mapOf("Stromwerk Beispiel" to ("subscriptions" to "model"), "Malerbetrieb Lindner" to ("one_off" to "unsure")), sections(id))
        assertTrue("the first bill's paper gave contract number", asked.first().contract)
        asked.clear(); w.sectionBills(id)
        assertTrue("asked once for each bill", asked.isEmpty())
    }

    @Test fun `with no answer nothing is kept, and the page draws the section of the reading rules`() = runBlocking {
        val id = two(work)
        work.sectionBills(id)
        assertEquals(setOf("" to ""), sections(id).values.toSet())
        val cases = BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone), zone, LocalDate.parse("2026-12-19")).associate { it.name to (it.section to it.how) }
        assertEquals(mapOf("Stromwerk Beispiel" to ("subscriptions" to "rule"), "Malerbetrieb Lindner" to ("one_off" to "rule")), cases)
    }

    @Test fun `a bill put back without its words takes the section of the paper that speaks for it`() = runBlocking {
        val asked = mutableListOf<BillSections.Facts>()
        val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone, section = { f ->
            asked += f
            if (f.contract) mapOf("subscriptions" to 0.9) else mapOf("one_off" to 0.9)
        })
        val id = w.bills()
        fun parent(uid: Long, at: Long) = FolderMail(folderId = id, account = "1", box = "INBOX", uid = uid, sender = "office@example.test", senderName = "Office",
            subject = "Scan", at = at, text = "Here", place = FolderMail.IN, readAt = 1, filesAt = 1)
        val parent1 = dao.insertMail(parent(1, now - 3000))
        val parent2 = dao.insertMail(parent(2, now - 2000))
        val putBack = FolderPapers.of(dao.mailsOnce(id).first { it.id == parent1 }, "invoice.pdf", 7, "", now - 3000).copy(
            text = "", reader = "", title = "", photoKind = "", shows = "", lookedAt = 0, filesAt = 50, readAt = 60)
        val speaker = FolderPapers.of(dao.mailsOnce(id).first { it.id == parent2 }, "invoice.pdf", 7, "", now - 2000).copy(
            text = "Stromwerk Beispiel\nVertragsnummer: V-48151\nAbschlag 84,00 EUR", reader = app.caboose.scan.Reader.SERVER,
            photoKind = app.caboose.scan.PictureLook.PAPER, shows = "", lookedAt = 80, filesAt = 70, readAt = 70)
        val putBackId = dao.insertMail(putBack)
        dao.insertMail(speaker)
        val info = FolderBill.Info(payee = "Stromwerk Beispiel", amount = "84.00", currency = "EUR", due = "2026-12-21")
        val stepId = dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, words = FolderBill.pay(info),
            quote = "Abschlag 84,00 EUR", source = FolderEntry.MAIL, sourceId = putBackId, at = now - 3000, plan = FolderBill.write(info)))).single()
        w.sectionBills(id)
        val facts = asked.single()
        assertTrue("the contract on the speaking paper is read", facts.contract)
        assertEquals("subscriptions", FolderBill.of(dao.entriesOnce(id).first { it.id == stepId })?.section)
    }

    @Test fun `a move of the person stands, undoes exactly, and later bills of that payee follow it`() = runBlocking {
        val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone, section = { mapOf("one_off" to 0.9) })
        val id = two(w)
        w.sectionBills(id)
        val step = dao.entriesOnce(id).first { FolderBill.of(it)?.payee == "Malerbetrieb Lindner" }
        val old = w.moveBill(id, step.id, "taxes")
        assertEquals("taxes" to "person", sections(id)["Malerbetrieb Lindner"])
        w.undo(id, entries = old)
        assertEquals("one_off" to "model", sections(id)["Malerbetrieb Lindner"])
        assertEquals("a section that does not exist is no move", emptyList<FolderEntry>(), w.moveBill(id, step.id, "hobby"))
        w.moveBill(id, step.id, "taxes")
        // A newer paper of the same payee, in other letters, is not asked about.
        dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan", now, "Malerbetrieb  Lindner"))
        dao.insertEntries(FolderBill.merge(dao.mailsOnce(id).maxByOrNull { it.id }!!, emptyList(), app.caboose.bills.Bill(payee = "MALERBETRIEB LINDNER", amount = "10.00", currency = "EUR", due = "2026-12-28", account = "DE89370400440532013000")).map { it.copy(at = now) })
        w.sectionBills(id)
        assertEquals("taxes" to "person", sections(id)["MALERBETRIEB LINDNER"])
    }
}
