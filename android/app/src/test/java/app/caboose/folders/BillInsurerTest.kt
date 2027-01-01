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
            val wantSection = want.str("section")
            if (wantSection == BillSections.MEDICAL) {
                val p = paper(1L, o.text())
                val lockedInfo = info.copy(section = wantSection, how = BillSections.MODEL)
                val step = FolderEntry(id = 10L, folderId = 1L, kind = "step", label = FolderBill.PAY, words = FolderBill.pay(lockedInfo), quote = o.text().lines().first(), source = FolderEntry.MAIL, sourceId = p.id, at = sentAt, plan = FolderBill.write(lockedInfo))
                val state = FolderState(listOf(p), listOf(step), zone)
                val cases = BillCases.of(state, zone, today)
                val c = cases.single()
                assertEquals("$id section", wantSection, c.section)
                assertTrue("$id case is medical", c.medical)
                val locked = BillCases.medical(state, emptyList(), zone, today, cases = cases)
                assertTrue("$id paper under medical lock", p.id in locked)
                assertTrue("$id hidden under shut lock", BillCases.hidden(c, locked.keys))
                assertEquals("$id quote hidden via BillCases.hidden", "", c.info.visibleShareQuote(BillCases.hidden(c, locked.keys)))
                assertEquals("$id refund quote hidden via BillCases.hidden", "", c.info.visibleRefundQuote(BillCases.hidden(c, locked.keys)))
                val opened = BillCases.medical(state, emptyList(), zone, today, said = mapOf(p.id to false), cases = cases)
                assertFalse("$id paper released when marked not private", p.id in opened)
                assertEquals("$id quote visible once unlocked", info.shareQuote, c.info.visibleShareQuote(BillCases.hidden(c, opened.keys)))
            }
        }
    }

    @Test fun `verifyMoneyInQuote rejects percentages, computed math, negatives and contradicting currencies`() {
        assertTrue(BillPaper.verifyMoneyInQuote("150.00 EUR", "Your deductible is 150.00 EUR."))
        assertTrue(BillPaper.verifyMoneyInQuote("300,00 EUR", "Ihre Selbstbeteiligung beträgt 300,00 EUR."))
        assertTrue(BillPaper.verifyMoneyInQuote("300.00 EUR", "Ihre Selbstbeteiligung beträgt 300,00 €.", allowZero = true))
        assertTrue(BillPaper.verifyMoneyInQuote("0.00 EUR", "Your excess is 0.00 EUR.", allowZero = true))
        assertFalse(BillPaper.verifyMoneyInQuote("0.00 EUR", "Your excess is 0.00 EUR.", allowZero = false))
        assertFalse(BillPaper.verifyMoneyInQuote("-150.00 EUR", "Your deductible is 150.00 EUR."))
        assertFalse(BillPaper.verifyMoneyInQuote("\u2212150.00 EUR", "Your deductible is 150.00 EUR."))
        assertFalse(BillPaper.verifyMoneyInQuote("EUR -150.00", "Your deductible is 150.00 EUR."))
        assertFalse(BillPaper.verifyMoneyInQuote("20%", "ClearGuard Legal covers 80%, you pay 20%."))
        assertFalse(BillPaper.verifyMoneyInQuote("20.00 EUR", "ClearGuard Legal covers 80%, you pay 20%."))
        assertFalse(BillPaper.verifyMoneyInQuote("80.00 EUR", "ClearGuard Legal covers 80%, you pay 20%."))
        assertFalse(BillPaper.verifyMoneyInQuote("368.00 EUR", "ClearGuard Legal covers 80% of this 1,840.00 EUR bill."))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00 USD", "Your deductible is 150.00 EUR."))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00 EUR", "Your deductible is 150.00 EUR.", currencyHint = "USD"))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00", "Your deductible is 150.00 EUR.", currencyHint = "BTC"))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00", "Your deductible is 150.00 EUR.", currencyHint = "for"))
        assertFalse(BillPaper.verifyMoneyInQuote("20 pourcent", "Vous payez 20 pourcent."))
        assertFalse(BillPaper.verifyMoneyInQuote("20.00 EUR", "Vous payez 20 pourcent."))
        assertFalse(BillPaper.verifyMoneyInQuote("20 vom Hundert", "Sie zahlen 20 vom Hundert."))
        assertFalse(BillPaper.verifyMoneyInQuote("20.00 EUR", "Sie zahlen 20 vom Hundert."))
        assertTrue(BillPaper.verifyMoneyInQuote("150.00 USD", "Your deductible is 150.00 USD on this 1,840.00 EUR bill."))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00 EUR", "On this 1,840.00 EUR bill, your deductible in CHF is 150.00."))
        assertTrue(BillPaper.verifyMoneyInQuote("150.00 EUR", "All sums in EUR. Your deductible is 150.00."))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00 EUR", "Your deductible is 150.00."))
        assertTrue(BillPaper.verifyMoneyInQuote("150.00", "Your deductible is 150.00."))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00 TRY", "We will try to settle 150.00."))
        assertTrue(BillPaper.verifyMoneyInQuote("150.00 TRY", "Your deductible is 150.00 TRY."))
        assertFalse(BillPaper.verifyMoneyInQuote("150.00 CHF", "Please pay 150.00 Fr 12 Jan."))
        assertTrue(BillPaper.verifyMoneyInQuote("150.00 CHF", "Please pay 150.00 Fr."))
        assertTrue(BillPaper.verifyMoneyInQuote("150.00 CHF", "Please pay SFr. 150.00."))
        assertEquals("", BillPaper.currencyCode("for"))
        assertEquals("", BillPaper.currencyCode("and"))
        assertEquals("", BillPaper.currencyCode("try"))
        assertEquals("TRY", BillPaper.currencyCode("TRY"))
        assertEquals("", BillPaper.currencyCode("Fr"))
        assertEquals("", BillPaper.currencyCode("FR"))
        assertEquals("CHF", BillPaper.currencyCode("Fr."))
        assertEquals("CHF", BillPaper.currencyCode("SFr."))
        assertEquals("", BillPaper.currencyCode("Rs"))
        assertEquals("", BillPaper.currencyCode("RS"))
        assertEquals("EUR", BillPaper.currencyCode("€"))
        assertEquals("INR", BillPaper.currencyCode("Rs."))
    }

    @Test fun `unpaid invoice never enters refund flow and insurerRest rejects refund state`() {
        val text = "Harbour Clinic\nInvoice HC-99\nTotal due: 420.00 EUR\nDue date: 2027-01-20\nMediSafe Health reimburses 336.00 EUR after you pay."
        val p = paper(1L, text)
        val raw = """{"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 420.00 EUR","payee":"Harbour Clinic","amount":"420.00 EUR","currency":"EUR","due":"2027-01-20","insurer_involved":"true","insurer_name":"MediSafe Health","refund_expected":"336.00 EUR","refund_insurer":"MediSafe Health","refund_quote":"MediSafe Health reimburses 336.00 EUR after you pay.","refund_state":"expected"}]}"""
        val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(p, text)), zone).orEmpty()
        val said = BillPaper.read(read, p.id, text)
        val bill = FolderBill.read(text, today, said)!!
        val info = FolderBill.merge(p, read, bill, said).mapNotNull(FolderBill::of).single()
        assertFalse(info.paidFull)
        assertEquals("", info.cashPaid)
        assertEquals("", info.refundExpected)
        assertEquals("", info.refundCurrency)
        assertEquals("", info.refundInsurer)
        assertEquals("", info.refundState)
        assertTrue(info.insurerInvolved)
        assertTrue(info.unstatedShare)

        val directRefund = listOf(
            FolderEntry(folderId = 1, kind = BillPaper.KIND, label = BillPaper.PAY, value = "Invoice", quote = "Total due: 420.00 EUR", source = FolderEntry.MAIL, sourceId = p.id, at = sentAt),
            FolderEntry(folderId = 1, kind = BillPaper.KIND, label = "refund_expected", value = "336.00 EUR", quote = "MediSafe Health reimburses 336.00 EUR after you pay.", source = FolderEntry.MAIL, sourceId = p.id, at = sentAt),
            FolderEntry(folderId = 1, kind = BillPaper.KIND, label = "refund_state", value = "expected", quote = "MediSafe Health reimburses 336.00 EUR after you pay.", source = FolderEntry.MAIL, sourceId = p.id, at = sentAt),
        )
        val directRead = BillPaper.read(directRefund, p.id, text)
        assertFalse(directRead.paidFull)
        assertEquals("", directRead.refundExpected.value)
        assertEquals("", directRead.refundState)

        val mixed = FolderBill.Info(amount = "420.00", currency = "EUR", shareStated = true, ownerShare = "40.00", ownerShareCurrency = "EUR", paidFull = true)
        assertEquals("", mixed.insurerRest)
        assertEquals("", mixed.copy(paidFull = false, refundState = FolderBill.REFUND_EXPECTED).insurerRest)
    }

    @Test fun `hallucinated share_quote does not fall back to mainQuote and right checks containment`() {
        val text = "Lantern Law\nInvoice LL-500\nTotal due: 1,840.00 EUR\nDue date: 2027-01-15"
        val p = paper(1L, text)
        val raw = """{"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 1,840.00 EUR","payee":"Lantern Law","amount":"1840.00 EUR","currency":"EUR","due":"2027-01-15","insurer_involved":"true","share_quote":"ClearGuard covers this"}]}"""
        val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(p, text)), zone).orEmpty()
        val said = BillPaper.read(read, p.id, text)
        val bill = FolderBill.read(text, today, said)!!
        val info = FolderBill.merge(p, read, bill, said).mapNotNull(FolderBill::of).single()
        assertFalse(info.insurerInvolved)
        assertEquals("", info.shareQuote)

        val fakeQuote = FolderEntry(folderId = 1, kind = BillPaper.KIND, label = "share_quote", value = "ClearGuard covers this", quote = "Total due: 1,840.00 EUR", source = FolderEntry.MAIL, sourceId = p.id, at = sentAt)
        val realQuote = fakeQuote.copy(value = "Total due: 1,840.00 EUR")
        assertFalse(BillPaper.right(fakeQuote, today))
        assertTrue(BillPaper.right(realQuote, today))
        assertFalse(BillPaper.right(fakeQuote.copy(label = "refund_quote"), today))
        assertTrue(BillPaper.right(realQuote.copy(label = "refund_quote"), today))
    }

    @Test fun `parent mail bill attributes shareSourceMail and refundSourceMail to attached paper`() {
        val attQuote = "Your deductible for this matter is 150.00 EUR."
        val mail = FolderMail(
            id = 10L, folderId = 1, account = "a", box = "INBOX", uid = 10L,
            sender = "billing@lantern.example", subject = "Invoice LL-408-B", at = sentAt,
            text = "Lantern Law\nInvoice LL-408-B\nTotal due: 1,840.00 EUR\nDue date: 2027-01-15\nIBAN: DE89 3704 0044 0532 0130 00",
            place = FolderMail.IN, readAt = 1,
        )
        val pdf = paper(11L, "ClearGuard Legal coverage note\n$attQuote", part = 10L)
        val raw = """{"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 1,840.00 EUR","payee":"Lantern Law","amount":"1840.00 EUR","currency":"EUR","due":"2027-01-15","number":"LL-408-B","account":"DE89 3704 0044 0532 0130 00","total_amount":"1840.00 EUR","insurer_involved":"true","insurer_name":"ClearGuard Legal","owner_share":"150.00 EUR","share_quote":"$attQuote"}]}"""
        val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(mail, mail.text), FolderRead.Piece(pdf, pdf.text)), zone).orEmpty()
        val said = BillPaper.read(read, mail.id, mail.text)
        val bill = FolderBill.read(mail.text, today, said)!!
        val info = FolderBill.merge(mail, read, bill, said, mails = listOf(mail, pdf)).mapNotNull(FolderBill::of).single()
        assertTrue(info.shareStated)
        assertEquals(11L, info.shareSourceMail)

        val refundQuote = "You paid 420.00 EUR in full. Expected refund from MediSafe Health: 336.00 EUR."
        val paidMail = mail.copy(id = 20L, text = "Cedar Physio\nPaid invoice CP-20\nTotal paid: 420.00 EUR\nPaid on 2026-12-28")
        val refundPdf = paper(21L, refundQuote, part = 20L)
        val refundRaw = """{"entries":[{"mail":"1","kind":"bill","label":"paid_invoice","value":"Paid invoice","quote":"Total paid: 420.00 EUR","payee":"Cedar Physio","amount":"420.00 EUR","currency":"EUR","paid_day":"2026-12-28","paid_full":"true","cash_paid":"420.00 EUR","refund_expected":"336.00 EUR","refund_insurer":"MediSafe Health","refund_quote":"$refundQuote","refund_state":"expected"}]}"""
        val refundRead = FolderRead.parsed(refundRaw, listOf(FolderRead.Piece(paidMail, paidMail.text), FolderRead.Piece(refundPdf, refundPdf.text)), zone).orEmpty()
        val refundSaid = BillPaper.read(refundRead, paidMail.id, paidMail.text)
        val refundBill = FolderBill.read(paidMail.text, today, refundSaid)!!
        val refundInfo = FolderBill.merge(paidMail, refundRead, refundBill, refundSaid, mails = listOf(paidMail, refundPdf)).mapNotNull(FolderBill::of).single()
        assertTrue(refundInfo.paidFull)
        assertEquals(21L, refundInfo.refundSourceMail)
    }

    @Test fun `carried preserves insurer share and settled refund fields without mixing states`() {
        val mailShare = FolderBill.Info(
            payee = "Lantern Law", amount = "1840.00", currency = "EUR",
            totalAmount = "1840.00", ownerShare = "150.00", ownerShareCurrency = "EUR",
            shareQuote = "Your deductible is 150.00 EUR.", shareSourceMail = 10L,
            insurerInvolved = true, shareStated = true, insurerName = "ClearGuard Legal",
        )
        val pdfUnpaid = FolderBill.Info(payee = "Lantern Law", amount = "1840.00", currency = "EUR", paper = BillPaper.PAY)
        val carriedShare = FolderBill.carried(pdfUnpaid, mailShare)
        assertTrue(carriedShare.shareStated)
        assertEquals("150.00", carriedShare.ownerShare)
        assertEquals("EUR", carriedShare.ownerShareCurrency)
        assertEquals(10L, carriedShare.shareSourceMail)
        assertEquals("ClearGuard Legal", carriedShare.insurerName)
        assertEquals("1840.00", carriedShare.totalAmount)
        assertFalse(carriedShare.paidFull)
        assertEquals("", carriedShare.refundState)

        val mailRefund = FolderBill.Info(
            payee = "Cedar Physio", amount = "420.00", currency = "EUR",
            totalAmount = "420.00", insurerInvolved = true, paidFull = true,
            cashPaid = "420.00", cashPaidCurrency = "EUR", refundExpected = "336.00",
            refundCurrency = "EUR", refundInsurer = "MediSafe Health",
            refundQuote = "Expected refund: 336.00 EUR.", refundSourceMail = 20L,
            refundState = FolderBill.REFUND_EXPECTED,
        )
        val pdfSettled = FolderBill.Info(payee = "Cedar Physio", amount = "420.00", currency = "EUR", paper = BillPaper.PAID, paid = "2026-12-28")
        val carriedRefund = FolderBill.carried(pdfSettled, mailRefund)
        assertTrue(carriedRefund.paidFull)
        assertEquals("420.00", carriedRefund.cashPaid)
        assertEquals("336.00", carriedRefund.refundExpected)
        assertEquals("EUR", carriedRefund.refundCurrency)
        assertEquals("MediSafe Health", carriedRefund.refundInsurer)
        assertEquals(20L, carriedRefund.refundSourceMail)
        assertEquals(FolderBill.REFUND_EXPECTED, carriedRefund.refundState)
        assertFalse(carriedRefund.shareStated)

        val noMixShare = FolderBill.carried(pdfUnpaid.copy(shareStated = true, ownerShare = "40.00", ownerShareCurrency = "EUR"), mailRefund)
        assertTrue(noMixShare.shareStated)
        assertFalse(noMixShare.paidFull)
        assertEquals("", noMixShare.refundState)

        val noUnpaidRefund = FolderBill.carried(pdfUnpaid, mailRefund.copy(paidFull = false))
        assertFalse(noUnpaidRefund.paidFull)
        assertEquals("", noUnpaidRefund.refundState)
        assertEquals("", noUnpaidRefund.refundExpected)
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

    @Test fun `prompt contract places insurer reading once after BillSubs and names all 14 keys`() {
        val prompt = FolderRead.entries("English")
        val combined = BillPaper.READING + "\n" + BillPaper.INSURER_READING
        assertFalse(BillPaper.READING.contains(BillPaper.INSURER_READING))
        assertTrue(prompt.contains(BillSubs.READING + "\n" + BillPaper.INSURER_READING + "\n"))
        assertEquals(prompt.indexOf(BillPaper.INSURER_READING), prompt.lastIndexOf(BillPaper.INSURER_READING))
        assertEquals(14, BillPaper.INSURER_FIELDS.size)
        for (k in BillPaper.INSURER_FIELDS) {
            assertTrue("missing $k in BillPaper.INSURER_READING", BillPaper.INSURER_READING.contains(k))
            assertTrue("label $k exceeds 20 chars", k.length <= 20)
        }
        for (k in BillPaper.FIELDS) {
            assertTrue("missing $k in combined bill reading", combined.contains(k))
        }
        assertFalse(BillPaper.INSURER_READING.contains('\u2014'))
        assertFalse(BillPaper.INSURER_READING.contains('\u2013'))
    }

    @Test fun `merge normalizes dot-terminated currency amounts without 100x inflation`() {
        assertEquals("150.00", BillPaper.normalizeMoney("150.00 Fr."))
        assertEquals("150.00", BillPaper.normalizeMoney("150.00 EUR."))
        assertEquals("150.00", BillPaper.normalizeMoney("150.00 Rs."))
        assertEquals("150.00", BillPaper.normalizeMoney("150.00 SFr."))
        assertEquals("150.00", BillPaper.normalizeMoney("150.00."))
        assertEquals("1840.00", BillPaper.normalizeMoney("1'840.00 Fr."))
        assertEquals("", BillPaper.normalizeMoney("-150.00 Fr."))
        assertEquals("", BillPaper.normalizeMoney("150.00 or 200.00 EUR."))

        fun mergeShare(cur: String, suffix: String): FolderBill.Info {
            val text = "Lantern Law\nInvoice LL-9\nTotal due: 1840.00 $cur\nDue date: 2027-01-15\nPlease pay 150.00 $suffix"
            val p = paper(1L, text)
            val raw = """{"entries":[{"mail":"1","kind":"bill","label":"invoice","value":"Invoice","quote":"Total due: 1840.00 $cur","payee":"Lantern Law","amount":"1840.00 $cur","currency":"$cur","due":"2027-01-15","total_amount":"1840.00 $suffix","insurer_involved":"true","owner_share":"150.00 $suffix","share_quote":"Please pay 150.00 $suffix"}]}"""
            val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(p, text)), zone).orEmpty()
            val said = BillPaper.read(read, p.id, text)
            val bill = FolderBill.read(text, today, said)!!
            return FolderBill.merge(p, read, bill, said).mapNotNull(FolderBill::of).single()
        }

        val chf = mergeShare("CHF", "Fr.")
        assertEquals("1840.00", chf.totalAmount)
        assertEquals("150.00", chf.ownerShare)
        assertEquals("CHF", chf.ownerShareCurrency)
        assertEquals("1690.00", chf.insurerRest)

        val eur = mergeShare("EUR", "EUR.")
        assertEquals("1840.00", eur.totalAmount)
        assertEquals("150.00", eur.ownerShare)
        assertEquals("EUR", eur.ownerShareCurrency)
        assertEquals("1690.00", eur.insurerRest)

        val inr = mergeShare("INR", "Rs.")
        assertEquals("1840.00", inr.totalAmount)
        assertEquals("150.00", inr.ownerShare)
        assertEquals("INR", inr.ownerShareCurrency)
        assertEquals("1690.00", inr.insurerRest)

        val refundText = "Cedar Physio\nPaid invoice CP-9\nTotal paid: 420.00 CHF\nPaid on 2026-12-28\nYou paid 420.00 Fr. Expected refund: 336.00 Fr."
        val refundPaper = paper(2L, refundText)
        val refundRaw = """{"entries":[{"mail":"1","kind":"bill","label":"paid_invoice","value":"Paid invoice","quote":"Total paid: 420.00 CHF","payee":"Cedar Physio","amount":"420.00 CHF","currency":"CHF","paid_day":"2026-12-28","paid_full":"true","cash_paid":"420.00 Fr.","refund_expected":"336.00 Fr.","refund_quote":"You paid 420.00 Fr. Expected refund: 336.00 Fr.","refund_state":"expected"}]}"""
        val refundRead = FolderRead.parsed(refundRaw, listOf(FolderRead.Piece(refundPaper, refundText)), zone).orEmpty()
        val refundSaid = BillPaper.read(refundRead, refundPaper.id, refundText)
        val refundBill = FolderBill.read(refundText, today, refundSaid)!!
        val refundInfo = FolderBill.merge(refundPaper, refundRead, refundBill, refundSaid).mapNotNull(FolderBill::of).single()
        assertEquals("420.00", refundInfo.cashPaid)
        assertEquals("CHF", refundInfo.cashPaidCurrency)
        assertEquals("336.00", refundInfo.refundExpected)
        assertEquals("CHF", refundInfo.refundCurrency)
    }
}
