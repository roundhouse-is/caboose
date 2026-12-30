package app.caboose.folders

import app.caboose.shop.FoodRides
import app.caboose.shop.ShopText
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Merchant keys, INR parsing and speech, non-EUR fallback, and receipt dedupe from bills-hygiene.json. */
class BillHygieneTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val doc = json.parseToJsonElement(javaClass.classLoader!!.getResource("bills-hygiene.json")!!.readText()).jsonObject
    private val today = LocalDate.parse("2026-12-30")
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    @Test fun `merchantKey strips legal suffixes while payeeKey stays strict`() {
        for (o in doc.getValue("merchantKeys").jsonArray.map { it.jsonObject }) {
            val name = o.str("name")
            assertEquals(name, o.str("key"), BillSections.merchantKey(name))
        }
        assertNotEquals(BillSections.payeeKey("Vanta Telecom Limited"), BillSections.payeeKey("Vanta Telecom Ltd."))
        assertEquals(BillSections.merchantKey("Vanta Telecom Limited"), BillSections.merchantKey("Vanta Telecom Ltd."))
        assertEquals(BillSections.merchantKey("Looma AI Limited"), BillSections.merchantKey("Looma AI Ltd."))
    }

    @Test fun `amount lines recognize INR and leading currency symbols`() {
        for (o in doc.getValue("amountLines").jsonArray.map { it.jsonObject }) {
            val line = o.str("line")
            val want = o.getValue("expect").jsonPrimitive.boolean
            val facts = BillSections.facts("Vanta Telecom", line)
            assertEquals(line, want, facts.lines.isNotEmpty())
        }
    }

    @Test fun `spoken amounts read INR in rupees and never guess EUR`() {
        for (o in doc.getValue("spokenInr").jsonArray.map { it.jsonObject }) {
            val info = FolderBill.Info(amount = o.str("amount"), currency = o.str("currency"))
            assertEquals(o.str("expect"), BillCases.spokenAmount(info))
        }
        assertEquals("1768 rupees 82", BillCases.spokenCents(176882L, "INR"))
        assertEquals("11.40, currency not read", BillCases.spokenCents(1140L, ""))
    }

    @Test fun `FoodRides total never silently assumes EUR`() {
        for (o in doc.getValue("foodRidesTotals").jsonArray.map { it.jsonObject }) {
            val items = o.getValue("items").jsonArray.map { el ->
                val x = el.jsonObject
                FoodRides.Item(x.str("kind"), x.str("day"), x.getValue("cents").jsonPrimitive.long, x.str("currency"))
            }
            assertEquals(o.str("id"), o.str("expect"), FoodRides.total(items))
        }
        assertEquals("EUR", BillMail.splitMoney("19.13 EUR").second)
        assertEquals("INR", BillMail.splitMoney("Rs. 1,768.82").second)
        assertEquals("INR", BillMail.splitMoney("₹ 1,768.82").second)
        assertEquals("", BillMail.splitMoney("19.13").second)
    }

    @Test fun `exact receipt duplicates merge silently and ambiguous pairs offer Compare`() {
        val zone = ZoneOffset.UTC
        for (o in doc.getValue("duplicates").jsonArray.map { it.jsonObject }) {
            val id = o.str("id")
            val a = json.decodeFromJsonElement(FolderBill.Info.serializer(), o.getValue("a"))
            val b = json.decodeFromJsonElement(FolderBill.Info.serializer(), o.getValue("b"))
            val mails = listOf(1L, 2L).map { n ->
                FolderMail(id = n, folderId = 1, account = "", box = "", uid = n, sender = "", subject = "Receipt $n", at = n * 1000L, text = "Receipt", place = FolderMail.IN, readAt = 1)
            }
            val steps = listOf(a, b).mapIndexed { idx, info ->
                val n = (idx + 1).toLong()
                FolderEntry(id = n, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info), quote = "Receipt", source = FolderEntry.MAIL, sourceId = n, at = n * 1000L, plan = FolderBill.write(info.copy(join = BillJoin.NEW)))
            }
            val cases = BillCases.of(FolderState(mails, steps, zone), zone, today)
            assertEquals("$id cases", o.getValue("expectCases").jsonPrimitive.int, cases.size)
            assertEquals("$id papers", o.getValue("expectPapers").jsonPrimitive.int, cases.first().papers.size)
            assertEquals("$id compare", o.getValue("expectCompare").jsonPrimitive.boolean, cases.any { it.compare != null })
        }
    }

    @Test fun `exactDuplicate guards C-7 contract numbers and requires compatible paid dates`() {
        val q1 = FolderBill.Info(payee = "Muster Netz", amount = "30.00", currency = "EUR", number = "C-7", paper = BillPaper.RECEIPT, paid = "2026-06-28")
        val q2 = q1.copy(paid = "2026-09-28")
        assertFalse(BillJoin.exactDuplicate(q1, q2))
        assertFalse("contract receipts on adjacent days must not dedupe", BillJoin.exactDuplicate(q1, q1.copy(paid = "2026-06-29")))
        assertEquals(BillJoin.Verdict.Ask(1L, 1), BillJoin.match(q2, listOf(BillJoin.Group(listOf(BillJoin.Item(1L, q1, 1000L))))))
        assertEquals(BillJoin.Verdict.Same(1L, 1), BillJoin.match(q2.copy(paid = ""), listOf(BillJoin.Group(listOf(BillJoin.Item(1L, q1, 1000L))))))

        val debit = FolderBill.Info(payee = "Stromwerk Beispiel", amount = "84.00", currency = "EUR", number = "R-100", paper = BillPaper.DEBIT, paid = "2026-12-01")
        val receipt = debit.copy(paper = BillPaper.RECEIPT, paid = "2026-11-28")
        assertEquals(BillJoin.Verdict.Same(1L, 1), BillJoin.match(receipt, listOf(BillJoin.Group(listOf(BillJoin.Item(1L, debit, 1000L))))))
        assertEquals(BillJoin.Verdict.Same(1L, 1), BillJoin.match(debit, listOf(BillJoin.Group(listOf(BillJoin.Item(1L, receipt, 1000L))))))

        val dOct = FolderBill.Info(payee = "Muster Netz", amount = "30.00", currency = "EUR", number = "C-7", paper = BillPaper.DEBIT, paid = "2026-10-02")
        val dNov = dOct.copy(paid = "2026-11-02")
        assertFalse(BillJoin.exactDuplicate(dOct, dNov))
        assertFalse(BillJoin.exactDuplicate(dOct, dOct))

        val txnA = FolderBill.Info(payee = "Looma AI Ltd.", amount = "170.00", currency = "EUR", paper = BillPaper.RECEIPT, paid = "2026-12-28", txnId = "TXN-991")
        assertFalse("empty paid date must not dedupe by txnId", BillJoin.exactDuplicate(txnA, txnA.copy(paid = "")))
        assertFalse("distant paid dates must not dedupe by txnId", BillJoin.exactDuplicate(txnA, txnA.copy(paid = "2027-01-28")))
        assertTrue("compatible paid dates dedupe by txnId", BillJoin.exactDuplicate(txnA, txnA.copy(paid = "2026-12-29")))
        assertEquals(BillJoin.Verdict.Same(1L, 1), BillJoin.match(txnA.copy(paid = "2026-12-29"), listOf(BillJoin.Group(listOf(BillJoin.Item(1L, txnA, 1000L))))))

        val hashA = FolderBill.Info(payee = "Looma AI Ltd.", amount = "170.00", currency = "EUR", paper = BillPaper.RECEIPT, paid = "", pdfHash = "deadbeef")
        assertTrue("pdfHash dedupes even when paid date is blank", BillJoin.exactDuplicate(hashA, hashA.copy(payee = "Looma AI Limited")))
    }

    @Test fun `FolderBill merge extracts transaction id from settled receipts only`() {
        val text = "Looma AI Ltd.\nReceipt\nTransaction ID: TXN-991\nTotal 170.00 EUR\nPaid 2026-12-28"
        assertEquals("TXN-991", BillPaper.extractTxnId(text))
        assertEquals("", BillPaper.extractTxnId("Invoice 2026-01\nPayment due 2026-12-30\nTotal 170.00 EUR"))
        val p = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Receipt", at = 1_000L, text = text, place = FolderMail.IN, readAt = 1, paper = FolderMail.CAMERA)
        val bill = FolderBill.read(text, today, BillPaper.Read(kind = BillPaper.RECEIPT, payee = BillPaper.Field("Looma AI Ltd."), amount = BillPaper.Field("170.00 EUR"), paid = BillPaper.Field("2026-12-28")))
        val receiptInfo = FolderBill.merge(p, emptyList(), bill, BillPaper.Read(kind = BillPaper.RECEIPT, paid = BillPaper.Field("2026-12-28"))).mapNotNull(FolderBill::of).single()
        assertEquals("TXN-991", receiptInfo.txnId)
        val invoiceInfo = FolderBill.merge(p, emptyList(), bill, BillPaper.Read(kind = BillPaper.PAY)).mapNotNull(FolderBill::of).single()
        assertEquals("", invoiceInfo.txnId)
    }

    @Test fun `ShopText money parses INR and reports blank currency without defaulting to EUR`() {
        val nbsp = "\u00a0"
        assertEquals("1768.82${nbsp}INR", ShopText.money("₹ 1,768.82"))
        assertEquals("1768.82${nbsp}INR", ShopText.money("Rs. 1,768.82"))
        assertEquals("19.13, currency not read", ShopText.money("19.13"))
    }
}
