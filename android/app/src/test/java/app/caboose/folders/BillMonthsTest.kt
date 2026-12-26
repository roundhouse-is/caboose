package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Three bills of a contract, whose one number stands on each, and their receipts, on all the days and in all the orders of `months` in
 * bills-pairs.json, which the iPhone makes too. The person answers what is asked, and always says what is true.
 */
class BillMonthsTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.parse("2026-12-22")
    private val months = Json.parseToJsonElement(javaClass.getResource("/bills-pairs.json")!!.readText()).jsonObject.getValue("months").jsonObject
    private val due = months.getValue("due").jsonArray.map { LocalDate.parse(it.jsonPrimitive.content) }
    /** The day of a payment, in days after the day to pay by, and whether its receipt comes after the next bill. None is a month without one. */
    private data class Paid(val days: Long, val late: Boolean)
    private val paid = listOf(null) + months.getValue("paid").jsonArray.flatMap { d -> listOf(false, true).map { Paid(d.jsonPrimitive.long, it) } }
    private var questions = 0

    /** What is wrong in the row of these payments. [together]: the person keeps the months as one bill, so that the newest one is to pay. */
    private fun wrong(row: List<Paid?>, together: Boolean): String? = runBlocking {
        val steps = due.indices.flatMap { m -> listOf(m to false) + listOfNotNull((m - 1 to true).takeIf { row.getOrNull(m - 1)?.late == true }, (m to true).takeIf { row[m]?.late == false }) } + listOfNotNull((due.lastIndex to true).takeIf { row.last()?.late == true })
        val dao = FakeFolders(); var at = Instant.parse("2026-12-10T10:00:00Z").toEpochMilli(); val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { at }, zone = zone); val id = w.bills()
        val month = HashMap<Long, Int>(); val receipts = HashSet<Long>(); var name = ""
        for ((m, receipt) in steps) {
            at += 3_600_000; name += "${if (receipt) "receipt" else "bill"} ${m + 1}, "
            val i = FolderBill.Info(payee = "Muster Netz", amount = "30.00", currency = "EUR", number = "C-7").let { if (receipt) it.copy(paper = BillPaper.RECEIPT, kind = BillPaper.RECEIPT, paid = "${due[m].plusDays(row[m]!!.days)}") else it.copy(paper = "invoice", due = "${due[m]}", account = "DE89370400440532013000") }
            val mail = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan", at, "Bill"))
            val step = dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = mail, at = at, plan = FolderBill.write(i)))).single()
            month[step] = m; if (receipt) receipts += step
            w.joinBills(id)
            for (n in 0..6) {
                val cases = BillCases.of(FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone, today), zone, today)
                /** The month that a bill is about now: that of its newest invoice. */
                fun now(c: BillCase) = c.papers.filter { it.step !in receipts }.maxOfOrNull { month.getValue(it.step) }
                val shut = cases.filter { !it.open }.mapNotNull(::now)
                shut.firstOrNull { m2 -> receipts.none { month[it] == m2 } }?.let { return@runBlocking "$name$row: bill ${it + 1} is paid by the receipt of another month" }
                val asked = cases.firstNotNullOfOrNull { it.compare }
                if (asked == null) {
                    val known = month.filterKeys { it !in receipts }.values.toSet().let { if (together) setOf(it.max()) else it }
                    val left = known - shut.toSet(); val want = known.filter { k -> receipts.none { month[it] == k } }.toSet()
                    if (left != want) return@runBlocking "$name$row: open ${left.map { it + 1 }}, and it should be ${want.map { it + 1 }}"
                    break
                }
                if (n == 6) return@runBlocking "$name$row: the questions do not end"
                questions++
                val a = cases.first { c -> c.papers.any { it.step == asked.here.step } }; val b = cases.first { c -> c.papers.any { it.step == asked.there.step } }
                val bills = now(a) != null && now(b) != null
                at += 1000; w.joinBill(id, asked.step, if (together && bills) true else (now(a) ?: a.papers.maxOf { month.getValue(it.step) }) == (now(b) ?: b.papers.maxOf { month.getValue(it.step) }), asked.there.step)
            }
        }
        null
    }

    @Test fun `no receipt pays the bill of another month without a question, and true answers end in what is true`() {
        val rows = paid.flatMap { a -> paid.flatMap { b -> paid.map { c -> listOf(a, b, c) } } }; assertTrue(rows.size > 500)
        for (together in listOf(false, true)) {
            questions = 0; val wrong = rows.mapNotNull { wrong(it, together) }
            println("together $together: ${rows.size} rows, $questions questions, ${wrong.size} wrong")
            assertEquals("together $together, ${wrong.size} of ${rows.size}", "", wrong.take(12).joinToString("\n"))
        }
    }
}
