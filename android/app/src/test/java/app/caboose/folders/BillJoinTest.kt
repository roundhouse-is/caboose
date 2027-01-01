package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Reminders join their invoice as the cases under `join` in bills.json say: the reading of a paper, the matching table, the cases and row 5. The iPhone reads the same cases. */
class BillJoinTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject.getValue("join").jsonObject
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.lines() = (this["lines"] as? JsonArray).orEmpty().map { it.jsonObject.let { l -> BillJoin.Line(l.str("label"), l.str("amount")) } }
    private fun info(o: JsonObject) = FolderBill.Info(o.str("payee"), o.str("amount"), o.str("currency"), o.str("due"), account = o.str("account"), doctor = o.str("doctor"), treated = o.str("treated"),
        kind = o.str("kind"), number = o.str("number"), names = o.str("names"), collector = o.str("collector"), lines = o.lines(),
        join = o.str("join"), into = o["into"]?.jsonPrimitive?.long ?: 0, ask = o["ask"]?.jsonPrimitive?.long ?: 0, rule = o["rule"]?.jsonPrimitive?.int ?: 0,
        paper = o.str("paper"), paid = o.str("paid"))

    @Test fun `the model says what a paper is, and the checks of the reading keep what the paper says`() = all.getValue("read").jsonArray.forEach { c ->
        val o = c.jsonObject; val e = o.getValue("expect").jsonObject
        val text = o.getValue("text").jsonArray.joinToString("\n") { it.jsonPrimitive.content }
        val paper = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Bill.pdf", at = 1_700_000_000_000L, text = text,
            place = FolderMail.IN, readAt = 1, paper = FolderMail.SHARED, byPerson = true, filesAt = 1)
        val raw = (o["answer"] as? JsonObject)?.toString().orEmpty()
        val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(paper, text)), ZoneOffset.UTC).orEmpty().map { it.copy(sourceId = paper.id) }
        assertEquals(o.str("id"), BillJoin.Said(e.str("kind"), e.str("word"), e.str("number"), e.str("names"), e.str("collector"), e.lines()), BillJoin.read(read, paper.id))
    }

    @Test fun `the model says what a paper is, and code keeps only what the paper says`() = all.getValue("papers").jsonArray.forEach { c ->
        val o = c.jsonObject; val e = o.getValue("expect").jsonObject
        val text = o.getValue("text").jsonArray.joinToString("\n") { it.jsonPrimitive.content }
        val paper = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Bill.pdf", at = 1_700_000_000_000L, text = text,
            place = FolderMail.IN, readAt = 1, paper = FolderMail.SHARED, byPerson = true, filesAt = 1)
        val raw = (o["answer"] as? JsonObject)?.toString().orEmpty()
        val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(paper, text)), ZoneOffset.UTC).orEmpty().map { it.copy(sourceId = paper.id) }
        val said = BillPaper.read(read, paper.id)
        assertEquals(o.str("id"), listOf(e.str("kind"), e.str("word"), e.str("day"), e.str("payee"), e.str("amount")), listOf(said.kind, said.word, said.day, said.payee.value, said.amount.value))
        val bill = FolderBill.read(text, LocalDate.parse("2026-12-22"), said)
        // A paper that the model called no bill gives no case; any other kind may, by what the paper says. A paper with no kind at all is
        // still read by the bill's own rules, as before the model had a word for it.
        val wantBill = e["bill"]?.jsonPrimitive?.boolean ?: (e.str("kind") != BillPaper.OTHER)
        assertEquals(o.str("id"), wantBill, bill != null)
        if (!wantBill) return@forEach
        val info = FolderBill.merge(paper, read, bill, said).mapNotNull(FolderBill::of).single()
        val (amount, currency) = BillMail.splitMoney(e.str("amount"))
        val day = when (e.str("kind")) { BillPaper.DEBIT, BillPaper.RECEIPT, BillPaper.PAID -> info.paid else -> info.due }
        assertEquals(o.str("id"), listOf(e.str("payee"), amount, currency, e.str("day"), e.str("kind"), e.str("word")), listOf(info.payee, info.amount, info.currency, day, info.paper, info.paperWord))
        e["account"]?.takeIf { it !is JsonNull }?.let { assertEquals(o.str("id"), it.jsonPrimitive.content, info.account) }
        e["number"]?.takeIf { it !is JsonNull }?.let { assertEquals(o.str("id"), it.jsonPrimitive.content, info.number) }
    }

    @Test fun `the table says which papers are one case, and Compare is offered where code is not sure`() = all.getValue("match").jsonArray.forEach { c ->
        val o = c.jsonObject; val e = o.getValue("expect").jsonObject
        val earlier = o.getValue("earlier").jsonArray.map { it.jsonObject }
        val steps = earlier.map { x -> FolderEntry(id = x.getValue("id").jsonPrimitive.long, folderId = 1, kind = "step", quote = "", at = x.getValue("id").jsonPrimitive.long) to info(x) }
        val groups = BillJoin.groups(steps)
        val paper = info(o.getValue("paper").jsonObject)
        val want = when (e.str("verdict")) {
            "same" -> BillJoin.Verdict.Same(e.getValue("head").jsonPrimitive.long, e.getValue("rule").jsonPrimitive.int)
            "ask" -> BillJoin.Verdict.Ask(e.getValue("head").jsonPrimitive.long, e.getValue("rule").jsonPrimitive.int)
            else -> BillJoin.Verdict.None
        }
        assertEquals(o.str("id"), want, BillJoin.match(paper, groups))
        val message = o.str("message")
        if (message.isNotEmpty()) assertEquals(o.str("id"), message, BillJoin.sum(paper, groups.first { g -> g.head.id == (want as BillJoin.Verdict.Ask).head }.newest.info)!!.message)
    }

    @Test fun `the papers of a case are one row with the state of the newest, its steps, the sum and Compare`() = all.getValue("cases").jsonArray.forEach { c ->
        val o = c.jsonObject; val today = LocalDate.parse(o.str("today")); val zone = ZoneOffset.UTC
        val papers = o.getValue("papers").jsonArray.map { it.jsonObject }
        val mails = papers.map { p -> FolderMail(id = p.getValue("id").jsonPrimitive.long, folderId = 1, account = "", box = "", uid = 0, sender = "", subject = "Scan", at = p.getValue("at").jsonPrimitive.long, text = "Bill", place = FolderMail.IN, paper = FolderMail.CAMERA, readAt = 1) }
        val steps = papers.map { p -> info(p).let { i -> FolderEntry(id = p.getValue("id").jsonPrimitive.long, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill",
            source = FolderEntry.MAIL, sourceId = p.getValue("id").jsonPrimitive.long, at = p.getValue("at").jsonPrimitive.long, plan = FolderBill.write(i)) } }
        val done = o.getValue("done").jsonArray.map { it.jsonObject }.map { d -> val s = steps.first { it.id == d.getValue("step").jsonPrimitive.long }
            FolderEntry(id = 100 + s.id, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(s.words), quote = "Done", source = FolderEntry.SAID, sourceId = -1,
                at = LocalDate.parse(d.str("day")).atTime(12, 0).toInstant(zone).toEpochMilli(), fix = FolderEntry.MINE, fixedAt = 1) }
        val same = { _: FolderEntry, _: FolderEntry -> true }
        val state = FolderState(mails, FolderState.settle(steps + done, mails, zone, same), zone)
        val got = BillCases.order(BillCases.of(state, zone, today)).map { k -> buildJsonObject {
            put("id", k.id); put("name", k.name); put("amount", k.amount); put("payBy", k.payBy); put("state", k.state); put("lamp", k.lamp.word)
            put("papers", JsonArray(k.papers.map { JsonPrimitive(it.label) })); put("sums", k.sums); put("again", k.again)
            put("compare", k.compare?.let { x -> buildJsonObject { put("rule", x.rule); put("why", x.why); put("other", x.other) } } ?: JsonNull)
        } }
        val want = o.getValue("expect").jsonArray.map { it.jsonObject }.sortedBy { it.getValue("id").jsonPrimitive.long }.let { w -> got.sortedBy { it.getValue("id").jsonPrimitive.long }.also { g -> assertEquals(o.str("id"), JsonArray(w), JsonArray(g)) } }
        assertTrue(o.str("id"), want.isNotEmpty())
    }

    @Test fun `the decision model only offers Compare, and from 0 point 6 for one case`() = all.getValue("follows").jsonArray.forEach { c ->
        val o = c.jsonObject
        val odds = (o["odds"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.double }
        assertEquals(o.str("id"), o["expect"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.long, BillJoin.follows(odds))
    }

    @Test fun `the question holds the facts of the open cases and the paper, never the picture`() {
        val a = FolderBill.Info("Abrechnungsstelle Nord GmbH", "187.40", "EUR", "2026-12-30", number = "2026-118")
        val g = BillJoin.groups(listOf(FolderEntry(id = 1, folderId = 1, kind = "step", quote = "") to a))
        val q = app.caboose.net.Decide.choice(BillJoin.QUESTION, BillJoin.options(BillJoin.candidates(g))!!)
        assertEquals(listOf("case_1", "none"), q.getValue("criteria").jsonObject.keys.toList())
        assertEquals(setOf("payee", "amount", "kind", "invoice_number", "names_the_earlier_number", "lines"), BillJoin.state(a).keys)
        assertEquals(null, BillJoin.options(emptyList()))
    }

    @Test fun `the prompts name every kind of paper and every field`() {
        for (k in listOf("invoice", "reminder", "final", "collector", "debit", "receipt", "paid_invoice", "not_bill")) assertTrue("missing $k", BillJoin.READING.contains(k))
        val prompt = BillPaper.READING + "\n" + BillPaper.INSURER_READING
        for (k in BillPaper.FIELDS) assertTrue("missing $k", prompt.contains(k))
    }

    @Test fun `a monthly debit or the receipt of the month before starts a new case, a receipt that may be of this bill asks`() {
        val earlier = FolderBill.Info("StreamBox", "12.99", "EUR", "2026-11-15", number = "SB-1")
        val groups = BillJoin.groups(listOf(FolderEntry(id = 1, folderId = 1, kind = "step", quote = "", at = 1) to earlier))
        fun verdict(kind: String, paid: String) = BillJoin.match(FolderBill.Info("StreamBox", "12.99", "EUR", "", kind = kind, paper = kind, paid = paid), groups)
        for (day in listOf("", "2026-10-14", "2026-11-14")) assertEquals(day, BillJoin.Verdict.None, verdict(BillPaper.DEBIT, day))
        // 28 days before the day to pay by it is of the month before.
        for ((day, want) in listOf("2026-10-18" to BillJoin.Verdict.None, "2026-10-19" to BillJoin.Verdict.Ask(1, 7), "2026-12-01" to BillJoin.Verdict.Ask(1, 7), "" to BillJoin.Verdict.Ask(1, 7)))
            assertEquals(day, want, verdict(BillPaper.RECEIPT, day))
        val reminder = FolderBill.Info("StreamBox", "12.99", "EUR", "", kind = BillJoin.REMINDER)
        assertEquals(BillJoin.Verdict.Ask(1, 4), BillJoin.match(reminder, groups))
    }

    @Test fun `a step of an older paper is taken over by the newest of its case`() {
        val i = FolderBill.Info("A", "1.00", "EUR")
        val g = BillJoin.groups(listOf(FolderEntry(id = 1, folderId = 1, kind = "step", quote = "") to i, FolderEntry(id = 2, folderId = 1, kind = "step", quote = "") to i.copy(kind = BillJoin.REMINDER, join = BillJoin.SAME, into = 1), FolderEntry(id = 3, folderId = 1, kind = "step", quote = "") to i))
        assertEquals(setOf(1L), BillJoin.superseded(g)); assertEquals(listOf(2L, 3L), g.map { it.newest.id })
    }
}
