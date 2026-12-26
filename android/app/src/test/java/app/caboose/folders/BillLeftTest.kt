package app.caboose.folders

import app.caboose.bills.BillNote
import app.caboose.bills.Way
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What is left of a bill, whatever was paid of it and however that became known: rows made from `left` in bills-pairs.json, which the iPhone makes too. */
class BillLeftTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.parse("2026-12-31")
    private val data = Json.parseToJsonElement(javaClass.getResource("/bills-pairs.json")!!.readText()).jsonObject
    private val rule = data.getValue("left").jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private fun paper(k: String) = json.decodeFromJsonElement(FolderBill.Info.serializer(), data.getValue("papers").jsonObject.getValue(k))
    private fun cents(k: String) = rule.getValue(k).jsonPrimitive.long
    private fun names(k: String) = rule.getValue(k).jsonArray.map { it.jsonPrimitive.content }

    /** A reminder before the payment [at], or after the last one, that knows the payments [knows] and adds [fee]. */
    private data class Asks(val at: Int, val knows: Set<Int>, val fee: Long)
    private val whole = cents("bill")
    private val papers = mapOf("receipt" to "part", "debit" to "debit of 50", "paid invoice" to "invoice paid for 50", "credit" to "credit for 20", "dollars" to "part of 20 in dollars")

    /** What is wrong in the row of the payments [sums], each known in its way of [ways]. */
    private fun wrong(sums: List<Long>, ways: List<String>, asks: Asks?): String? = runBlocking {
        val dao = FakeFolders(); var at = Instant.parse("2026-12-15T10:00:00Z").toEpochMilli(); val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { at }, zone = zone); val id = w.bills()
        val name = StringBuilder(); val known = HashSet<Int>(); /** What a reminder asks for again: the debit failed, or the credit note is not taken off. */ var again = emptySet<Int>(); var fee = 0L; var bill = 0L
        fun cases() = BillCases.of(FolderState(dao.mails.values.toList(), dao.entries.values.toList(), zone, today), zone, today)
        fun case() = cases().first { c -> c.papers.any { it.step == bill } }
        suspend fun put(i: FolderBill.Info): Long {
            at += 86_400_000; val mail = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan", at, "Bill"))
            return dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = mail, at = at, plan = FolderBill.write(i)))).single().also { w.joinBills(id) }
        }
        /** True when nothing is asked any more. */
        suspend fun answer(): Boolean { repeat(4) { val q = cases().firstNotNullOfOrNull { it.compare } ?: return true; at += 60_000; w.joinBill(id, q.step, true, q.there.step) }; return cases().none { it.compare != null } }
        /** The day on which the payment [n] went: before the reminder came, or long after it. */
        fun day(n: Int) = if (asks == null || n < asks.at) "2026-12-0${n + 1}" else "2026-12-2${n + 7}"
        suspend fun pay(n: Int, way: String) { name.append(", ${way} ${sums[n]}"); val p = paper(papers.getValue(way)); put(p.copy(amount = BillJoin.money(sums[n]), paid = if (p.paid.isEmpty()) "" else day(n))); if (way != "dollars") known += n }
        /** Whether the word took: the whole of what is left is no part. */
        suspend fun tell(n: Int): Boolean { name.append(", told ${sums[n]}"); at += 86_400_000; return (w.partBill(id, case().id, BillJoin.money(sums[n])) != null).also { if (it) known += n } }
        /** The row so far is as it should be. What only the reminder knows, and what a paper of the same sum may be of, may leave more open and never less. */
        fun check(): String? {
            val c = case(); val sure = known + asks?.knows.orEmpty().takeIf { fee >= 0 && "reminder" in name }.orEmpty(); val total = whole + fee; val want = maxOf(0, total - (sure - again).sumOf { sums[it] })
            val left = if (c.open) BillTotals.cents(c.info.amount)!! else 0
            val twin = sums.distinct().size < sums.size && ways.toSet().let { it != setOf("receipt") && it != setOf("paid invoice") } || (sure - known).isNotEmpty()
            return if (left == want || twin && left in want..total) null else "bill $whole$name: $left is left, and it should be $want\n    ${cases().joinToString(" + ") { "${it.info.amount} ${it.state} (${it.partly})" }}"
        }
        suspend fun reminder(): String? {
            val a = asks!!; val sum = whole + a.fee - a.knows.sumOf { sums[it] }; if (sum <= 0) return ""
            name.append(", reminder $sum that knows ${a.knows.map { sums[it] }}${if (a.fee == 0L) "" else " with a fee"}")
            again = known.filter { it !in a.knows && ways[it] in setOf("debit", "credit") }.toSet()
            val r = paper("reminder"); put(r.copy(amount = BillJoin.money(sum), lines = if (a.fee == 0L) emptyList() else r.lines)); fee = a.fee
            return if (answer()) check() else "bill $whole$name: the questions do not end"
        }
        bill = put(paper("invoice").copy(amount = BillJoin.money(whole)))
        for (n in 0..sums.size) {
            if (asks?.at == n) reminder()?.let { return@runBlocking it.ifEmpty { null } }
            if (n == sums.size) break
            val way = ways[n]
            // A credit note for all that is left says it itself, and is asked about as one.
            if (way == "credit" && sums[n] >= BillTotals.cents(case().papers.last { it.info.paper !in BillPaper.settled && it.info.noPay.isEmpty() }.info.amount)!!) return@runBlocking null
            when {
                way == "at the end" -> {}
                way == "receipt, told" -> { pay(n, "receipt"); if (!tell(n)) return@runBlocking null }
                way.startsWith("told") -> { if (!tell(n)) return@runBlocking null; if (way == "told, receipt") pay(n, "receipt") }
                else -> pay(n, way)
            }
            if (!answer()) return@runBlocking "bill $whole$name: the questions do not end"
            check()?.let { return@runBlocking it }
        }
        for (n in sums.indices) if (ways[n].endsWith("at the end")) { pay(n, "receipt"); if (!answer()) return@runBlocking "bill $whole$name: the questions do not end"; check()?.let { return@runBlocking it } }
        null
    }

    @Test fun `the card of a bill takes the sum that is to pay now, and nobody is said to have typed it`() {
        val info = paper("invoice"); fun case(sum: String, rest: BillJoin.Rest?) = BillCases.case(1, info.copy(amount = sum), null, today, true).copy(rest = rest)
        val part = case("34.00", BillJoin.Rest(listOf(BillJoin.Paid(5000, "2026-12-02", 1, 0)), 8400)); val whole = case("84.00", null)
        val card = BillNote(BillsPage.details(info), way = Way.link)
        assertEquals(null, BillsPage.changed(whole, "84.00", false)); assertEquals(null, BillsPage.changed(null, "34.00", true))
        val left = BillsPage.changed(part, card.bill.amount, card.rest)!!; assertEquals("50.00 of 84.00 paid, 34.00 EUR left." to true, left.line to left.left)
        val less = card.left(BillsPage.details(part.info), left.left); assertEquals(listOf("34.00", true, emptySet<String>(), null), listOf(less.bill.amount, less.rest, less.typed, less.way))
        assertEquals(null, BillsPage.changed(part, less.bill.amount, less.rest))
        // The part was taken back, so who pays the sum of this card does not pay the bill.
        val back = BillsPage.changed(whole, less.bill.amount, less.rest)!!; assertEquals("The part you paid was taken back, so 84.00 EUR is to pay." to false, back.line to back.left)
        assertEquals(listOf("84.00", false), less.left(BillsPage.details(whole.info), back.left).let { listOf(it.bill.amount, it.rest) })
        assertEquals("a card made on the page", true, BillNote(BillsPage.details(info)).with(BillsPage.said(part), emptyList()).rest)
        assertEquals("a sum that the person typed", null, BillsPage.changed(whole, "34.00", less.type("amount", "34.00").rest))
    }

    private fun <T> List<T>.rows(n: Int): List<List<T>> = if (n == 0) listOf(emptyList()) else rows(n - 1).flatMap { r -> map { r + it } }
    private fun knows(n: Int) = (0 until (1 shl n)).map { bits -> (0 until n).filter { bits shr it and 1 == 1 }.toSet() }

    @Test fun `each part of a bill counts once, and nothing is paid while something is left`() {
        var count = 0; val wrong = ArrayList<String>()
        for (l in rule.getValue("sums").jsonArray) {
            val sums = l.jsonArray.map { it.jsonPrimitive.long }
            for (ways in names(if (sums.size < 3) "ways" else "few").rows(sums.size)) {
                val asks = listOf(null) + (0..sums.size).flatMap { at -> knows(at).filter { k -> k.none { ways[it] == "dollars" } }.flatMap { k -> listOf(0L, cents("fee")).map { Asks(at, k, it) } } }
                for (a in asks) { count++; runCatching { wrong(sums, ways, a) }.getOrElse { "$sums $ways $a: $it" }?.let { wrong += it } }
            }
        }
        assertEquals("", if (wrong.isEmpty()) "" else "${wrong.size} of $count rows\n" + wrong.sortedBy { it.length }.take(40).joinToString("\n"))
        assertEquals(rule.getValue("rows").jsonPrimitive.int, count)
    }
}
