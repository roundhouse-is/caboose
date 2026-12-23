package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * From the model's shared answers in bills.json through the reading, FolderBill.merge, BillJoin.match and the month line:
 * what a paper gives, how a receipt joins its invoice, and that a paper that settles a case leaves no open step or reminder.
 */
class BillPaperFlowTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject.getValue("join").jsonObject
    private val papers = doc.getValue("papers").jsonArray.associateBy { it.jsonObject.getValue("id").jsonPrimitive.content }
    private val zone = ZoneOffset.UTC

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.text() = getValue("text").jsonArray.joinToString("\n") { it.jsonPrimitive.content }
    private fun JsonObject.answer() = (this["answer"] as? JsonObject)?.toString().orEmpty()
    private fun paper(id: Long, at: Long, text: String) = FolderMail(id = id, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Paper",
        at = at, text = text, place = FolderMail.IN, readAt = 1, paper = FolderMail.CAMERA, filesAt = 1)
    private fun parsed(vector: JsonObject, p: FolderMail): List<FolderEntry> =
        FolderRead.parsed(vector.answer(), listOf(FolderRead.Piece(p, p.text)), zone).orEmpty().map { it.copy(sourceId = p.id) }

    @Test fun `the model's checked reading gives the paper's fields in the folder`() = papers.values.forEach { v ->
        val o = v.jsonObject; val id = o.str("id"); val e = o.getValue("expect").jsonObject
        val p = paper(1, 1_700_000_000_000L, o.text())
        val read = parsed(o, p)
        val said = BillPaper.read(read, p.id)
        val bill = FolderBill.read(p.text, LocalDate.parse("2026-12-22"), said)
        val want = e["bill"]?.jsonPrimitive?.boolean ?: (e.str("kind") != BillPaper.OTHER)
        assertEquals(id, want, bill != null)
        if (!want) { assertNull(id, FolderBill.merge(p, read, bill, said).mapNotNull(FolderBill::of).singleOrNull()); return@forEach }
        val info = FolderBill.merge(p, read, bill, said).mapNotNull(FolderBill::of).single()
        val (amount, currency) = BillMail.splitMoney(e.str("amount"))
        val day = when (e.str("kind")) { BillPaper.DEBIT, BillPaper.RECEIPT, BillPaper.PAID -> info.paid else -> info.due }
        assertEquals(id, listOf(e.str("payee"), amount, currency, e.str("day"), e.str("kind"), e.str("word")), listOf(info.payee, info.amount, info.currency, day, info.paper, info.paperWord))
        e["account"]?.takeIf { it !is JsonNull }?.let { assertEquals(id, it.jsonPrimitive.content, info.account) }
        e["number"]?.takeIf { it !is JsonNull }?.let { assertEquals(id, it.jsonPrimitive.content, info.number) }
    }

    @Test fun `a receipt from the model's answer joins its invoice and the month counts it once`() = runBlocking {
        val dao = FakeFolders()
        val now = Instant.parse("2026-12-22T12:00:00Z").toEpochMilli()
        val today = LocalDate.parse("2026-12-22")
        val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone)
        val id = w.bills()
        suspend fun add(vectorId: String, at: Long): FolderMail {
            val o = papers.getValue(vectorId).jsonObject; val text = o.text()
            val p = dao.mailsOnce(id).firstOrNull { it.subject == vectorId } ?: run {
                val pid = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, vectorId, at, text).copy(at = at))
                dao.mailsOnce(id).first { it.id == pid }
            }
            val read = parsed(o, p)
            val said = BillPaper.read(read, p.id)
            val bill = FolderBill.read(text, today, said)!!
            dao.insertEntries(FolderBill.merge(p, read, bill, said))
            return p
        }
        val invoice = add("invoice-with-fields", now - 3_000)
        val receipt = add("receipt-with-day", now - 2_000)
        w.joinBills(id)
        val infos = dao.entriesOnce(id).sortedWith(compareBy({ it.at }, { it.id })).mapNotNull { FolderBill.of(it) }
        val invoiceStep = dao.entriesOnce(id).single { it.sourceId == invoice.id && FolderBill.of(it) != null }
        val invoiceInfo = infos.first { it.payee == "Stromwerk Beispiel" }
        val receiptInfo = infos.first { it.paper == BillPaper.RECEIPT }
        assertEquals("Stromwerk Beispiel", invoiceInfo.payee); assertEquals("84.00", invoiceInfo.amount); assertEquals("EUR", invoiceInfo.currency)
        assertEquals("2026-12-30", invoiceInfo.due); assertEquals("DE89370400440532013000", invoiceInfo.account); assertEquals("R-100", invoiceInfo.number)
        assertEquals(BillPaper.PAY, invoiceInfo.paper); assertEquals("", invoiceInfo.paid)
        assertEquals("", receiptInfo.payee); assertEquals("84.00", receiptInfo.amount); assertEquals("2026-12-21", receiptInfo.paid)
        assertEquals("R-100", receiptInfo.number); assertEquals(BillPaper.RECEIPT, receiptInfo.paper)
        assertEquals(BillJoin.SAME, receiptInfo.join); assertEquals(invoiceStep.id, receiptInfo.into); assertEquals(1, receiptInfo.rule)
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone)
        val cases = BillCases.of(state, zone, today)
        assertEquals(1, cases.size)
        assertEquals("Paid 21 Dec, by mail", cases.single().state)
        assertEquals("84.00 EUR", cases.single().amount)
        assertFalse(cases.single().open); assertEquals(BillPaper.RECEIPT, cases.single().info.paper)
        assertEquals(listOf("Invoice", "Receipt"), cases.single().papers.map { it.label })
        assertEquals("December: 84.00 EUR paid.", BillTotals.line(BillTotals.month(cases, today)))
        assertEquals("receipt-with-day", receipt.subject)
    }

    @Test fun `a paper with no kind from the model keeps the bill rule and a credit note stays no bill`() {
        val today = LocalDate.parse("2026-12-22")
        val credit = "Musterstrom GmbH\nGutschrift\nGesamtbetrag 30,00 EUR\nIBAN der Musterstrom GmbH: DE71 1102 2033 0123 4567 89"
        assertNull(FolderBill.read(credit, today, BillPaper.Read()))
        val invoice = "Stromwerk Beispiel\nRechnung R-100\nGesamtbetrag 84,00 EUR\nIBAN: DE89 3704 0044 0532 0130 00"
        assertNotNull(FolderBill.read(invoice, today, BillPaper.Read()))
    }

    @Test fun `a settled paper takes no account or payee from the bill rules`() {
        val text = "Telefon Beispiel GmbH\nRechnungsbetrag 19,99 EUR\nIBAN: DE89 3704 0044 0532 0130 00"
        val said = BillPaper.Read(kind = BillPaper.DEBIT, amount = BillPaper.Field("19.99", "Rechnungsbetrag 19,99 EUR"))
        val bill = FolderBill.read(text, LocalDate.parse("2026-12-22"), said)
        assertNotNull(bill)
        assertNull("a direct debit keeps no account to pay into", bill!!.account)
    }

    /** The cases of bill-differ.json, which the iPhone app runs too. */
    @Test fun `an amount that the model and the rules read otherwise is one to check`() {
        val d = Json.parseToJsonElement(javaClass.getResource("/bill-differ.json")!!.readText()).jsonObject
        val today = LocalDate.parse(d.str("today")); val p = paper(1, 1_700_000_000_000L, d.text())
        for (c in d.getValue("cases").jsonArray.map { it.jsonObject }) {
            val said = BillPaper.Read(kind = BillPaper.PAY, amount = BillPaper.Field(c.str("amount"), "x"), currency = BillPaper.Field(c.str("money"), "x"), due = BillPaper.Field(c.str("due"), "x"))
            val i = FolderBill.merge(p, emptyList(), FolderBill.read(p.text, today, said), said).mapNotNull(FolderBill::of).single()
            val want = c.getValue("want").jsonObject
            assertEquals(c.str("name"), listOf("amount", "currency", "check", "due", "counted").map { want.str(it) }, listOf(i.amount, i.currency, "${i.check}", i.due, "${i.counted}"))
        }
    }

    private data class Settled(val kind: String, val payee: String, val amount: String, val paid: String, val line: String, val state: String)

    @Test fun `a paper that settles a case leaves no open step, reminder or pay by line`() {
        val today = LocalDate.parse("2026-12-22")
        val zone = ZoneOffset.UTC
        val cases = listOf(
            Settled(BillPaper.RECEIPT, "StreamBox", "12.99", "2026-12-21", "A bill from StreamBox, 12.99 EUR, paid 21 Dec, by mail.", "Paid 21 Dec, by mail"),
            Settled(BillPaper.DEBIT, "Telefon Beispiel GmbH", "19.99", "2026-12-22", "A bill from Telefon Beispiel GmbH, 19.99 EUR, collected on 22 Dec.", "Collected on 22 Dec"),
            Settled(BillPaper.PAID, "Stromwerk Beispiel", "84.00", "2026-12-20", "A bill from Stromwerk Beispiel, 84.00 EUR, paid 20 Dec, by mail.", "Paid 20 Dec, by mail"),
            Settled(BillPaper.PAID, "Stromwerk Beispiel", "84.00", "", "A bill from Stromwerk Beispiel, 84.00 EUR, paid, by mail.", "Paid, by mail"),
        )
        for ((kind, payee, amount, paid, line, stateWord) in cases) {
            val info = FolderBill.Info(payee = payee, amount = amount, currency = "EUR", due = "2026-12-26", paper = kind, paid = paid)
            val p = paper(1, 1_000, "Paper")
            val step = FolderEntry(id = 1, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info), due = info.due, quote = "Paper",
                source = FolderEntry.MAIL, sourceId = p.id, at = p.at, plan = FolderBill.write(info))
            val state = FolderState(listOf(p), listOf(step), zone)
            assertTrue("$kind has no open step", state.stepCards.isEmpty()); assertTrue("$kind has no action row", state.openSteps.isEmpty())
            val remind = FolderRemind(state, FolderTold(), Long.MAX_VALUE, LocalDateTime.parse("2026-12-23T09:00").atZone(zone))
            assertEquals("$kind has no reminder", emptyList<String>(), remind.lines(remind.notice))
            val folder = Folder(id = 1, name = "Scan", state = Folder.KEPT, createdAt = 0)
            assertEquals(line, FolderBill.line(folder, state, today))
            assertEquals(stateWord, BillCases.of(state, zone, today).single().state)
        }
    }
}
