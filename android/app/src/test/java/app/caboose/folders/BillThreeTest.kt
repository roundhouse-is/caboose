package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Every three papers of one bill in every order, with and without its number, and what the person says after each of them: rows made from `three` in
 * bills-pairs.json, which the iPhone makes too. No row names its outcome. The same things hold in all of them, see [broken].
 */
class BillThreeTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.parse("2026-12-22")
    private val data = Json.parseToJsonElement(javaClass.getResource("/bills-pairs.json")!!.readText()).jsonObject
    private val three = data.getValue("three").jsonObject
    private val json = Json { ignoreUnknownKeys = true }
    private fun papers(k: String) = three.getValue(k).jsonArray.map { p -> p.jsonPrimitive.content to json.decodeFromJsonElement(FolderBill.Info.serializer(), data.getValue("papers").jsonObject.getValue(p.jsonPrimitive.content)) }
    private val rows = HashMap<String, Int>()
    private val wrong = LinkedHashMap<String, MutableList<String>>()

    /** The person said that the bill of the step [step] is paid. */
    private data class Word(val step: Long, val at: Long)

    /** A folder after some steps, with what the person said in it. [apart] are the papers that they said are not one bill, [answered] those that a question they answered was about. */
    private inner class Row(val dao: FakeFolders, val id: Long, val time: Long, val name: String, val words: List<Word> = emptyList(), val apart: Set<Set<Long>> = emptySet(), val answered: Set<Long> = emptySet(), val said: Int = 0) {
        val state = FolderState(dao.mails.values.toList(), dao.entries.values.toList(), zone, today)
        val cases = BillCases.of(state, zone, today)
        val asking = state.bills.filter { (_, i) -> i.join == BillJoin.ASK && state.bills.any { it.first.id == i.ask } }.associate { it.first.id to it.second.ask }
        val shown = cases.mapNotNull { it.compare }.map { setOf(holder(it.here.step), holder(it.there.step)) }
        fun holder(step: Long) = cases.first { c -> c.papers.any { it.step == step } }.id

        fun next(name: String, words: List<Word> = this.words, apart: Set<Set<Long>> = this.apart, answered: Set<Long> = this.answered, said: Int = this.said, change: suspend (FolderWork) -> Unit): Row = runBlocking {
            val copy = FakeFolders(); dao.allOnce().forEach { copy.insert(it) }; copy.insertMails(dao.allMails()); copy.insertEntries(dao.allEntries())
            val at = time + 86_400_000; change(FolderWork(copy, { emptyList() }, { error("no model here") }, clock = { at }, zone = zone))
            Row(copy, id, at, if (this@Row.name.isEmpty()) name else "${this@Row.name} > $name", words, apart, answered, said)
        }

        fun put(what: String, paper: FolderBill.Info, numbered: Boolean, before: Boolean): Row {
            val i = paper.copy(number = if (numbered) paper.number else "").let { x -> state.bills.firstOrNull()?.takeIf { before }?.let { x.copy(join = BillJoin.SAME, into = it.first.id, rule = 1) } ?: x }
            return next(what + if (numbered) "" else " without a number") { w ->
                val dao = w.dao as FakeFolders; val at = w.clock(); val mail = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Scan", at, "Bill"))
                dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = mail, at = at, plan = FolderBill.write(i))))
                w.joinBills(id)
            }
        }

        /** What the person can say now, each as the row after it. */
        fun says(before: Boolean): List<Row> {
            val asked = cases.firstNotNullOfOrNull { it.compare }
            val answers = if (asked == null) emptyList() else listOf(true, false).map { same ->
                val a = cases.first { c -> c.papers.any { it.step == asked.here.step } }.papers.map { it.step }; val b = cases.first { c -> c.papers.any { it.step == asked.there.step } }.papers.map { it.step }
                var kept = false
                next(if (same) "same bill" else "not the same", apart = if (same) apart else apart + a.flatMap { x -> b.map { setOf(x, it) } }, answered = answered + a + b, said = said + 1) { w -> kept = w.joinBill(id, asked.step, same, asked.there.step).isNotEmpty() }
                    .also { if (!kept) bad("an answer is kept", it) }
            }
            // An earlier version named the paper that came last, and let the person mark an older one too.
            val open = (if (before) state.bills.map { it.first.id }.takeIf { cases.any { c -> c.open } }.orEmpty() else cases.filter { it.open }.map { it.id }.sorted()).let { listOfNotNull(it.lastOrNull(), it.firstOrNull()).distinct() }
            return answers + open.mapIndexed { n, step -> next(if (n == 0) "I paid it" else "I paid the first", words = words + Word(step, time + 86_400_000), said = said + 1) { w ->
                val e = state.bills.first { it.first.id == step }.first; val at = w.clock()
                w.dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(e.words), quote = "Done", source = FolderEntry.SAID, sourceId = -at, at = at, fix = FolderEntry.MINE, fixedAt = at, plan = BillMail.writePaid(BillMail.PaidProof(step = step)))))
            } }
        }
        override fun toString() = cases.sortedBy { it.id }.joinToString(" + ") { c -> c.info.amount + (if (c.info.account == OTHER) " to the other account " else " ") + c.state + (if (c.compare != null) ", asked" else "") + (if (c.again.isNotEmpty()) ", again" else "") }
    }

    private fun bad(rule: String, r: Row) { wrong.getOrPut(rule) { ArrayList() } += "${r.name}\n    $r" }
    private fun covers(a: FolderBill.Info, b: FolderBill.Info) = BillTotals.cents(a.amount)!! >= BillTotals.cents(b.amount)!!
    /** Days from the day [a] to the day [b], 0 when one is not known. */
    private fun days(a: String, b: String) = if (a.isEmpty() || b.isEmpty()) 0 else ChronoUnit.DAYS.between(LocalDate.parse(a), LocalDate.parse(b))

    /**
     * Notes each rule that [r] breaks, which came after [last]. A paid bill never asks for its money without a question. Two papers with one number never
     * both stand to pay without one. A question goes away only by an answer. No bill is to be paid into an account that differs from that of another paper with its number, before
     * the person was asked, and then the page says that it is new.
     */
    private fun broken(r: Row, last: Row?, before: Boolean) {
        val open = r.cases.filter { it.open && !it.unknown }
        fun steps(c: BillCase) = c.papers.map { it.step }
        fun said(a: BillCase, b: BillCase) = steps(a).any { x -> steps(b).any { setOf(x, it) in r.apart } }
        fun month(a: BillCase, b: BillCase) = Math.abs(days(a.info.due, b.info.due)) < 21
        // Who said that the number stands on the bills of two months said it of the others too.
        fun apart(a: BillCase, b: BillCase) = said(a, b) || !month(a, b) && open.any { o -> said(a, o) && !month(a, o) || said(b, o) && !month(b, o) }
        fun number(a: FolderBill.Info, b: FolderBill.Info) = a.number.isNotEmpty() && a.number == b.number
        fun asked(c: BillCase) = r.shown.any { c.id in it } || c.again.isNotEmpty()
        for (c in open.filter { !asked(it) }) {
            // What its paper asks for, whatever was paid of it.
            val now = c.papers.first { it.step == c.id }.info
            val proof = r.cases.flatMap { from -> from.papers.map { from to it } }.any { (from, p) ->
                val i = p.info
                fun next() = from.id == c.id && from.papers.any { it.info.paper !in BillPaper.settled && days(it.info.due, now.due) >= 21 }
                i.paper in BillPaper.settled && !apart(from, c) && days(i.paid, now.due) < 28 && !next() && (from.id == c.id || !asked(from)) && if (number(i, now)) covers(i, now) else
                    (i.number.isEmpty() || now.number.isEmpty()) && i.amount == now.amount && now.due < "$today" && !now.apart && (from.id == c.id || from.papers.all { it.info.paper in BillPaper.settled })
            }
            val word = r.words.any { w -> val from = r.cases.first { x -> w.step in steps(x) }; val i = from.papers.first { it.step == w.step }.info
                (from.id == c.id || number(i, now) && !apart(from, c) && !asked(from)) && covers(i, now) && days(i.due, now.due) < 28 }
            if (proof || word) bad("a paid bill asks for no money without a question", r)
        }
        for ((n, a) in open.withIndex()) for (b in open.drop(n + 1)) if (!apart(a, b) && !asked(a) && !asked(b) && a.papers.any { x -> x.info.paper !in BillPaper.settled && b.papers.any { it.info.paper !in BillPaper.settled && number(x.info, it.info) } }) bad("two papers of one number do not both stand to pay without a question", r)
        for (c in r.cases.filter { !it.open && !it.settledByPaper }) if (r.words.none { w -> c.papers.firstOrNull { it.step == w.step }?.info?.let { covers(it, c.info) && Math.abs(days(it.due, c.info.due)) < 28 } == true } &&
            c.papers.map { it.info }.filter { it.paper == BillPaper.RECEIPT && days(it.paid, c.info.due) < 28 }.distinctBy { it.amount to it.paid }.sumOf { BillTotals.cents(it.amount)!! } < BillTotals.cents(c.info.amount)!!) bad("what paid one bill pays none for more or of another month", r)
        if (r.asking.any { (from, to) -> setOf(r.holder(from), r.holder(to)).let { it.size == 2 && it !in r.shown } } || last != null && last.said == r.said && last.asking.keys.any { it !in r.asking }) bad("a question goes away only by an answer", r)
        // An account that another paper of the bill does not name is asked about, and said after the answer. The papers of a paid bill count too: its receipt names none.
        fun into(c: BillCase) = BillJoin.payInto(c.info)
        fun named(c: BillCase) = c.papers.map { BillJoin.payInto(it.info) }.filter { it.isNotEmpty() }
        fun other(c: BillCase, o: BillCase) = into(c).isNotEmpty() && named(o).let { it.isNotEmpty() && into(c) !in it }
        fun pays(c: BillCase) = BillsPage.ways(c).isNotEmpty()
        for ((from, to) in r.asking) for ((a, b) in listOf(from to to, to to from)) { val c = r.cases.first { r.holder(a) == it.id }; val o = r.cases.first { r.holder(b) == it.id }
            if (c.id != o.id && c.open && other(c, o) && pays(c)) bad("no way to pay while the account is asked about", r) }
        for (c in r.cases.filter { it.open && into(it).isNotEmpty() }) {
            if (named(c).any { it != into(c) } != c.newAccount.isNotEmpty()) bad("the bill says that its papers name two accounts", r)
            if (c.newAccount.startsWith("New account") && named(c).first() == into(c)) bad("the first account of a bill is not called new", r)
        }
        // Who answered about a bill with this account has seen it.
        val seen = r.cases.flatMap { it.papers }.filter { it.step in r.answered }.map { BillJoin.payInto(it.info) }
        if (!before) for (c in open.filter { pays(it) && into(it) !in seen }) if (r.cases.any { o -> o.id != c.id && other(c, o) && o.papers.any { number(it.info, c.info) } }) bad("no other account without a question", r)
        if (!before) for (c in open) if (into(c).isNotEmpty() && into(c) !in seen && named(c).any { it != into(c) }) bad("no paper with another account joins a bill without a question", r)
        // Two accounts that the person told apart are not held against each other once more.
        val told = r.apart.map { two -> two.map { step -> BillJoin.payInto(r.state.bills.first { it.first.id == step }.second) }.toSet() }
        for (c in r.cases.filter { it.held?.accounts == false }) if (r.cases.none { o -> o.id != c.id && o.papers.any { number(it.info, c.info) } && named(o).any { it != into(c) && setOf(it, into(c)) !in told } }) bad("no account waits for an answer that the person gave", r)
    }

    private fun grow(r: Row, kinds: List<Pair<String, FolderBill.Info>>, numbers: List<Boolean>, answers: Int, before: Boolean, mode: String) {
        val said = r.says(before).takeIf { r.said < answers }.orEmpty()
        for (s in said) { broken(s, r, before); rows.merge(mode, 1, Int::plus) }
        if (numbers.isEmpty()) return
        for (from in listOf(r) + said) for ((what, paper) in kinds) {
            val n = from.put(what, paper, numbers.first(), before); broken(n, from, before); rows.merge(mode, 1, Int::plus)
            grow(n, kinds, numbers.drop(1), answers, before, mode)
        }
    }

    private fun start(name: String = ""): Row = runBlocking { val dao = FakeFolders(); val at = Instant.parse("2026-12-15T10:00:00Z").toEpochMilli(); Row(dao, FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { at }, zone = zone).bills(), at, name) }

    @Test fun `whatever three papers of a bill come and whatever the person says of them, a paid bill asks for no money, and no question gets lost`() {
        val answers = three.getValue("answers").jsonArray.map { it.jsonPrimitive.int }
        three.getValue("numbers").jsonArray.forEachIndexed { n, l -> grow(start(), papers("papers"), l.jsonArray.map { it.jsonPrimitive.boolean }, answers[n], false, "now") }
        grow(start("joined before"), papers("papers"), listOf(true, true, true), 1, true, "joined before")
        val report = wrong.entries.joinToString("\n") { (rule, l) -> "$rule: ${l.size} rows\n" + l.sortedBy { it.length }.take(40).joinToString("\n") { "  $it" } }
        assertEquals("", report)
        assertEquals(three.getValue("rows").jsonPrimitive.int, rows.values.sum())
    }

    private companion object { const val OTHER = "DE02120300000000202051" }
}
