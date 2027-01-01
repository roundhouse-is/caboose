package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Insurer partial share, unstated share, rejected percentage/math, currency mismatch,
 * full-pay-then-refund, companion mail quote, medical lock gating, and legacy bill
 * compatibility from bills-insurer.json (#452, #486).
 */
class BillInsurerTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val doc = json.parseToJsonElement(javaClass.getResource("/bills-insurer.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(doc.getValue("today").jsonPrimitive.content)
    private val zone = ZoneOffset.UTC

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.bool(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private fun JsonObject.num(k: String) = this[k]?.jsonPrimitive?.longOrNull ?: 0L
    private fun JsonObject.text() = getValue("text").jsonArray.joinToString("\n") { it.jsonPrimitive.content }

    private val sentAt = today.atTime(12, 0).toInstant(zone).toEpochMilli()

    private fun paper(id: Long, text: String, part: Long = 0L) = FolderMail(
        id = id, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "",
        subject = "Paper $id", at = sentAt, text = text, place = FolderMail.IN,
        readAt = 1, paper = FolderMail.CAMERA, part = part, filesAt = 1,
    )

    private fun parsedInfo(o: JsonObject): FolderBill.Info {
        val text = o.text()
        val p = paper(1L, text)
        val raw = o.getValue("answer").jsonObject.toString()
        val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(p, text)), zone).orEmpty().map { it.copy(sourceId = p.id) }
        val said = BillPaper.read(read, p.id, text)
        val bill = FolderBill.read(text, today, said)!!
        return FolderBill.merge(p, read, bill, said).mapNotNull(FolderBill::of).single()
    }

    @Test fun `insurer extraction vectors parse stated shares, reject math, isolate refunds and keep mismatches`() {
        for (el in doc.getValue("extractions").jsonArray) {
            val o = el.jsonObject
            val id = o.str("id")
            val want = o.getValue("expect").jsonObject
            val info = parsedInfo(o)
            assertEquals("$id payee", want.str("payee"), info.payee)
            assertEquals("$id amount", want.str("amount"), info.amount)
            assertEquals("$id currency", want.str("currency"), info.currency)
            assertEquals("$id totalAmount", want.str("totalAmount"), info.totalAmount)
            assertEquals("$id insurerInvolved", want.bool("insurerInvolved"), info.insurerInvolved)
            assertEquals("$id insurerName", want.str("insurerName"), info.insurerName)
            assertEquals("$id shareStated", want.bool("shareStated"), info.shareStated)
            assertEquals("$id ownerShare", want.str("ownerShare"), info.ownerShare)
            assertEquals("$id ownerShareCurrency", want.str("ownerShareCurrency"), info.ownerShareCurrency)
            assertEquals("$id shareQuote", want.str("shareQuote"), info.shareQuote)
            assertEquals("$id unstatedShare", want.bool("unstatedShare"), info.unstatedShare)
            assertEquals("$id shareCurrencyMismatch", want.bool("shareCurrencyMismatch"), info.shareCurrencyMismatch)
            assertEquals("$id insurerRest", want.str("insurerRest"), info.insurerRest)
            assertEquals("$id paidFull", want.bool("paidFull"), info.paidFull)
            assertEquals("$id cashPaid", want.str("cashPaid"), info.cashPaid)
            assertEquals("$id cashPaidCurrency", want.str("cashPaidCurrency"), info.cashPaidCurrency)
            assertEquals("$id refundExpected", want.str("refundExpected"), info.refundExpected)
            assertEquals("$id refundCurrency", want.str("refundCurrency"), info.refundCurrency)
            assertEquals("$id refundInsurer", want.str("refundInsurer"), info.refundInsurer)
            assertEquals("$id refundState", want.str("refundState"), info.refundState)
            if (info.paidFull) assertEquals("$id paid_invoice paper", BillPaper.PAID, info.paper)
            if (info.shareStated) assertEquals("$id shareSourceMail", 1L, info.shareSourceMail)
            if (info.refundState.isNotEmpty()) assertEquals("$id refundSourceMail", 1L, info.refundSourceMail)
            if (want.bool("lock")) {
                assertEquals("$id hidden share quote when locked", "", info.visibleShareQuote(locked = true))
                assertEquals("$id hidden refund quote when locked", "", info.visibleRefundQuote(locked = true))
                assertEquals("$id visible share quote when unlocked", info.shareQuote, info.visibleShareQuote(locked = false))
                assertEquals("$id visible refund quote when unlocked", info.refundQuote, info.visibleRefundQuote(locked = false))
            }
        }
    }

    @Test fun `verifyMoneyInQuote rejects percentages, computed math and contradicting currencies`() {
        assertTrue(BillPaper.verifyMoneyInQuote("150.00 EUR", "Your deductible is 150.00 EUR."))
        assertTrue(BillPaper.verifyMoneyInQuote("300,00 EUR", "Ihre Selbstbeteiligung beträgt 300,00 EUR."))
        assertTrue(BillPaper.verifyMoneyInQuote("300.00 EUR", "Ihre Selbstbeteiligung beträgt 300,00 €.", allowZero = true))
        assertTrue(BillPaper.verifyMoneyInQuote("0.00 EUR", "Your excess is 0.00 EUR.", allowZero = true))
        assertFalse(BillPaper.verifyMoneyInQuote("0.00 EUR", "Your excess is 0.00 EUR.", allowZero = false))
        assertFalse(BillPaper.verifyMoneyInQuote("20%", "ClearGuard Legal covers 80%, you pay 20%."))
        assertFalse(BillPaper.verifyMoneyInQuote("20.00 EUR", "ClearGuard Legal covers 80%, you pay 20%."))
        assertFalse(BillPaper.verifyMoneyInQuote("80.00 EUR", "ClearGuard Legal covers 80%, you pay 20%."))
        assertFalse(BillPaper.verifyMoneyInQuote("368.00 EUR", "ClearGuard Legal covers 80% of this 1,840.00 EUR bill."))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00 USD", "Your deductible is 150.00 EUR."))
        assertTrue(BillPaper.verifyMoneyInQuote("150.00 USD", "Your deductible is 150.00 USD on this 1,840.00 EUR bill."))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00 EUR", "Your deductible is 150.00."))
        assertTrue(BillPaper.verifyMoneyInQuote("150.00", "Your deductible is 150.00."))
        assertEquals("", BillPaper.currencyCode("for"))
        assertEquals("", BillPaper.currencyCode("and"))
        assertEquals("EUR", BillPaper.currencyCode("€"))
        assertEquals("INR", BillPaper.currencyCode("Rs."))
    }

    @Test fun `companion mail share quote is verified and tracks the mail id`() {
        val mailQuote = "Your deductible for this matter is 150.00 EUR. We pay the remaining sum directly to Lantern Law."
        val mail = FolderMail(
            id = 10L, folderId = 1, account = "a", box = "INBOX", uid = 10L,
            sender = "claims@clearguard.example", subject = "Claim 408-B", at = sentAt,
            text = "ClearGuard Legal: $mailQuote", place = FolderMail.IN, readAt = 1,
        )
        val pdf = paper(11L, "Lantern Law\nInvoice LL-408-B\nTotal due: 1,840.00 EUR\nDue date: 2027-01-15\nIBAN: DE89 3704 0044 0532 0130 00", part = 10L)
        val raw = """{"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 1,840.00 EUR","payee":"Lantern Law","amount":"1840.00 EUR","currency":"EUR","due":"2027-01-15","number":"LL-408-B","account":"DE89 3704 0044 0532 0130 00","total_amount":"1840.00 EUR","insurer_involved":"true","insurer_name":"ClearGuard Legal","owner_share":"150.00 EUR","share_quote":"$mailQuote"}]}"""
        val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(mail, mail.text), FolderRead.Piece(pdf, pdf.text)), zone).orEmpty()
        val said = BillPaper.read(read, pdf.id, pdf.text, mail = true)
        val bill = FolderBill.read(pdf.text, today, said)!!
        val info = FolderBill.merge(pdf, read, bill, said).mapNotNull(FolderBill::of).single()
        assertTrue(info.shareStated)
        assertEquals("ClearGuard Legal", info.insurerName)
        assertEquals("150.00", info.ownerShare)
        assertEquals("EUR", info.ownerShareCurrency)
        assertEquals("1690.00", info.insurerRest)
        assertEquals(mailQuote, info.shareQuote)
        assertEquals(10L, info.shareSourceMail)
    }

    @Test fun `legacy bill payloads decode cleanly and omit new insurer keys when re-encoded`() {
        for (el in doc.getValue("legacy").jsonArray) {
            val o = el.jsonObject
            val id = o.str("id")
            val want = o.getValue("expect").jsonObject
            val info = json.decodeFromJsonElement(FolderBill.Info.serializer(), o.getValue("json"))
            assertEquals("$id wholeBill", want.str("wholeBill"), info.wholeBill)
            assertEquals("$id totalAmount", want.str("totalAmount"), info.totalAmount)
            assertEquals("$id ownerShare", want.str("ownerShare"), info.ownerShare)
            assertEquals("$id ownerShareCurrency", want.str("ownerShareCurrency"), info.ownerShareCurrency)
            assertEquals("$id shareQuote", want.str("shareQuote"), info.shareQuote)
            assertEquals("$id shareSourceMail", want.num("shareSourceMail"), info.shareSourceMail)
            assertEquals("$id insurerInvolved", want.bool("insurerInvolved"), info.insurerInvolved)
            assertEquals("$id shareStated", want.bool("shareStated"), info.shareStated)
            assertEquals("$id insurerName", want.str("insurerName"), info.insurerName)
            assertEquals("$id unstatedShare", want.bool("unstatedShare"), info.unstatedShare)
            assertEquals("$id shareCurrencyMismatch", want.bool("shareCurrencyMismatch"), info.shareCurrencyMismatch)
            assertEquals("$id insurerRest", want.str("insurerRest"), info.insurerRest)
            assertEquals("$id paidFull", want.bool("paidFull"), info.paidFull)
            assertEquals("$id cashPaid", want.str("cashPaid"), info.cashPaid)
            assertEquals("$id cashPaidCurrency", want.str("cashPaidCurrency"), info.cashPaidCurrency)
            assertEquals("$id refundExpected", want.str("refundExpected"), info.refundExpected)
            assertEquals("$id refundCurrency", want.str("refundCurrency"), info.refundCurrency)
            assertEquals("$id refundInsurer", want.str("refundInsurer"), info.refundInsurer)
            assertEquals("$id refundQuote", want.str("refundQuote"), info.refundQuote)
            assertEquals("$id refundSourceMail", want.num("refundSourceMail"), info.refundSourceMail)
            assertEquals("$id refundState", want.str("refundState"), info.refundState)
            val reencoded = json.parseToJsonElement(FolderBill.write(info)).jsonObject
            for (k in listOf("totalAmount", "ownerShare", "ownerShareCurrency", "shareQuote", "shareSourceMail", "insurerInvolved", "shareStated", "insurerName", "paidFull", "cashPaid", "cashPaidCurrency", "refundExpected", "refundCurrency", "refundInsurer", "refundQuote", "refundSourceMail", "refundState")) {
                assertFalse("$id unexpected legacy key $k", k in reencoded)
            }
        }
    }

    @Test fun `filled merges twin share or refund fields atomically without mixing states`() {
        val base = FolderBill.Info(payee = "Lantern Law", amount = "1840.00", currency = "EUR")
        val withShare = base.copy(totalAmount = "1840.00", ownerShare = "150.00", ownerShareCurrency = "EUR", shareQuote = "Your deductible is 150.00 EUR.", shareSourceMail = 2L, insurerInvolved = true, shareStated = true, insurerName = "ClearGuard Legal")
        val mergedShare = FolderBill.filled(base, withShare)
        assertTrue(mergedShare.shareStated)
        assertEquals("150.00", mergedShare.ownerShare)
        assertEquals(2L, mergedShare.shareSourceMail)
        assertFalse(mergedShare.paidFull)
        assertEquals("", mergedShare.refundState)

        val withRefund = base.copy(paidFull = true, cashPaid = "420.00", cashPaidCurrency = "EUR", refundExpected = "336.00", refundCurrency = "EUR", refundInsurer = "MediSafe Health", refundQuote = "Expected refund: 336.00 EUR.", refundSourceMail = 3L, refundState = FolderBill.REFUND_EXPECTED)
        val noMix = FolderBill.filled(withShare, withRefund)
        assertTrue(noMix.shareStated)
        assertEquals("150.00", noMix.ownerShare)
        assertFalse(noMix.paidFull)
        assertEquals("", noMix.refundExpected)
        assertEquals("", noMix.refundState)
    }

    @Test fun `prompt contract names every insurer field within the 20 char label limit`() {
        val prompt = FolderRead.entries("English")
        assertTrue(BillPaper.READING.contains(BillPaper.INSURER_READING))
        assertTrue(prompt.contains(BillPaper.INSURER_READING))
        for (k in BillPaper.FIELDS) {
            assertTrue("missing $k in BillPaper.READING", BillPaper.READING.contains(k))
            assertTrue("label $k exceeds 20 chars", k.length <= 20)
        }
        assertFalse(BillPaper.INSURER_READING.contains('\u2014'))
        assertFalse(BillPaper.INSURER_READING.contains('\u2013'))
    }
}
