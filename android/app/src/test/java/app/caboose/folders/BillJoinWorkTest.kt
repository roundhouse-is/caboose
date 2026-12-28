package app.caboose.folders

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** The work of Your bills with reminders: papers matched in the order they came, the model's row only offering Compare, the person's answer, and the notices. */
class BillJoinWorkTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-12-19T10:00:00Z").toEpochMilli()
    private var dao = FakeFolders()

    private fun put(id: Long, at: Long, info: FolderBill.Info) = runBlocking {
        dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan", at, "Bill"))
        val mail = dao.mailsOnce(id).maxByOrNull { it.id }!!
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info), due = info.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = mail.id, at = at, plan = FolderBill.write(info))))
    }
    private fun infos(id: Long) = runBlocking { dao.entriesOnce(id).sortedBy { it.at }.mapNotNull(FolderBill::of) }
    private val invoice = FolderBill.Info("Abrechnungsstelle Nord GmbH", "187.40", "EUR", "2027-01-05", number = "2026-118")
    private val reminder = invoice.copy(amount = "189.90", due = "2027-01-20", kind = BillJoin.REMINDER, lines = listOf(BillJoin.Line("fee", "2.50 EUR")))

    @Test fun `a reminder with the number of the invoice joins it, and takes its section`() = runBlocking {
        val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone)
        val id = w.bills()
        put(id, now - 3_000, invoice.copy(section = "medical", how = BillSections.MODEL, creditor = "Praxis Dr. Muster")); put(id, now - 2_000, reminder)
        w.joinBills(id)
        val got = infos(id)
        assertEquals(BillJoin.NEW, got[0].join)
        assertEquals(BillJoin.SAME, got[1].join); assertEquals(1, got[1].rule); assertEquals("medical", got[1].section); assertEquals("Praxis Dr. Muster", got[1].creditor)
        assertTrue(got[1].into > 0)
    }

    @Test fun `the model only offers Compare, from 0 point 6 it asks and below it the paper is a case of its own`() = runBlocking {
        val asked = mutableListOf<Int>()
        fun work(p: Double?) = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone, follows = { c, _ -> asked += c.size; p?.let { mapOf("case_${c.first().head.id}" to it, BillJoin.NONE to 1 - it) } })
        val other = reminder.copy(payee = "Praxis Dr. Muster", number = "", kind = "", lines = emptyList(), amount = "50.00")
        for ((p, want) in listOf(0.9 to BillJoin.ASK, 0.4 to BillJoin.NEW, null to BillJoin.NEW)) {
            dao = FakeFolders(); val w = work(p); val id = w.bills()
            put(id, now - 3_000, invoice); put(id, now - 2_000, other)
            w.joinBills(id)
            assertEquals("$p", want, infos(id)[1].join)
            if (want == BillJoin.ASK) assertEquals(5, infos(id)[1].rule)
        }
        assertEquals("only the second paper of each folder is asked about, and only when an open case stands", listOf(1, 1, 1), asked)
    }

    @Test fun `nothing is asked of the model for the first bill`() = runBlocking {
        val asked = mutableListOf<Int>()
        val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone, follows = { c, _ -> asked += c.size; null })
        val id = w.bills(); put(id, now - 3_000, invoice); w.joinBills(id)
        assertTrue(asked.isEmpty()); assertEquals(BillJoin.NEW, infos(id).single().join)
    }

    @Test fun `the person answers Compare, Undo takes it back, and a paper never asked about stays as it is`() = runBlocking {
        val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone)
        val id = w.bills()
        put(id, now - 3_000, invoice.copy(join = BillJoin.NEW, creditor = "Praxis Dr. Muster", section = "medical", how = BillSections.MODEL))
        put(id, now - 2_000, reminder.copy(number = "", join = BillJoin.ASK, ask = dao.entriesOnce(id).single().id, rule = 4))
        val steps = dao.entriesOnce(id).sortedBy { it.at }; val second = steps.last().id
        assertEquals(emptyList<FolderEntry>(), w.joinBill(id, steps.first().id, true))
        val old = w.joinBill(id, second, true)
        assertEquals(1, old.size)
        assertEquals(BillJoin.SAME, infos(id)[1].join); assertEquals(0, infos(id)[1].rule); assertEquals("medical", infos(id)[1].section)
        w.undo(id, entries = old)
        assertEquals(BillJoin.ASK, infos(id)[1].join)
        w.joinBill(id, second, false)
        assertEquals(BillJoin.NEW, infos(id)[1].join); assertEquals(0L, infos(id)[1].ask)
    }

    @Test fun `only an answer of the person tells two accounts apart`() = runBlocking {
        val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone)
        val id = w.bills(); val one = "DE89370400440532013000"; val two = "FR1420041010050500013M02606"
        // Both later papers ask about the first one, as an earlier version kept it.
        put(id, now - 3_000, invoice.copy(account = one, join = BillJoin.NEW)); val first = dao.entriesOnce(id).single().id
        put(id, now - 2_000, invoice.copy(account = one, amount = "190.00", join = BillJoin.ASK, ask = first, rule = 1))
        put(id, now - 1_000, invoice.copy(account = two, join = BillJoin.ASK, ask = first, rule = 1)); val third = dao.entriesOnce(id).maxBy { it.at }.id
        suspend fun apart() = BillJoin.toldApart(one, two, BillJoin.groups(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).bills))
        assertEquals("nobody answered", false, apart())
        w.joinBill(id, third, false)
        assertEquals("not the same bill", true, apart()); assertEquals(listOf(one), infos(id)[2].refused)
    }

    @Test fun `a bill is said on its day and once on the day after, and a reminder says what came`() {
        val i = invoice.copy(due = "2026-12-30")
        val step = FolderEntry(id = 1, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = 1, at = 1_000, plan = FolderBill.write(i))
        val mail = FolderMail(id = 1, folderId = 1, account = "", box = "", uid = 0, sender = "", subject = "Scan", at = 1_000, text = "Bill", place = FolderMail.IN, paper = FolderMail.CAMERA, readAt = 1)
        val s = FolderState(listOf(mail), listOf(step), zone)
        fun words(at: String): List<String> { val d = LocalDateTime.parse(at).atZone(zone); val r = FolderRemind(s, FolderTold(), Long.MAX_VALUE, d); return r.lines(r.notice) }
        assertEquals(emptyList<String>(), words("2026-12-26T09:00"))
        assertEquals("three days before it only stands in the Timetable", emptyList<String>(), words("2026-12-27T09:00"))
        val named = FolderBill.sum(i).orEmpty().let { sum -> "${i.from}, $sum, " }
        assertEquals(listOf("${named}due today"), words("2026-12-30T09:00"))
        assertEquals(listOf("${named}was due yesterday"), words("2026-12-31T09:00"))
        assertEquals(emptyList<String>(), words("2027-01-01T09:00"))
        val r = FolderBill.Info("A", "189.90", "EUR", "2026-12-30", kind = BillJoin.REMINDER, lines = listOf(BillJoin.Line("claim", "187.40 EUR"), BillJoin.Line("fee", "2.50 EUR")))
        val got = FolderRemind(s, FolderTold(), 0, LocalDateTime.parse("2026-12-19T09:00").atZone(zone))
        assertEquals("A reminder came with a fee of 2.50 EUR", got.paperCame(r))
    }

    @Test fun `a bill that a direct debit may have paid is said before its day and on it, and never planned as late`() {
        val i = invoice.copy(due = "2026-12-30", number = ""); val debit = i.copy(due = "", paper = BillPaper.DEBIT, kind = BillPaper.DEBIT, paid = "2026-12-28")
        fun step(id: Long, i: FolderBill.Info) = FolderEntry(id = id, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = 1, at = id * 1_000, plan = FolderBill.write(i))
        val mail = FolderMail(id = 1, folderId = 1, account = "", box = "", uid = 0, sender = "", subject = "Scan", at = 1_000, text = "Bill", place = FolderMail.IN, paper = FolderMail.CAMERA, readAt = 1)
        fun planned(d: FolderBill.Info): List<String> = FolderRemind(FolderState(listOf(mail), listOf(step(1, i), step(2, d)), zone, LocalDate.parse("2026-12-29")), FolderTold(), Long.MAX_VALUE, LocalDateTime.parse("2026-12-29T09:00").atZone(zone)).all
            .filter { it.entry?.id == 1L }.map { "${it.at.toLocalDate()}" }
        assertEquals(listOf("2026-12-27", "2026-12-30"), planned(debit))
        assertEquals("the page asks only once the money was taken", listOf("2026-12-27", "2026-12-30", "2026-12-31"), planned(debit.copy(paid = "2027-01-02")))
        assertEquals(listOf("2026-12-27", "2026-12-30", "2026-12-31"), planned(debit.copy(amount = "12.00")))
    }
}
