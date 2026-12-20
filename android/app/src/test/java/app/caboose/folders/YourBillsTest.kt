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
}
