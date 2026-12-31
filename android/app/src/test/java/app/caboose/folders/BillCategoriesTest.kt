package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** Plain category shelves, confidence gates, delicate lock, payment masking, and auto-pay bounce from bills-categories.json. */
class BillCategoriesTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val doc = json.parseToJsonElement(javaClass.classLoader!!.getResource("bills-categories.json")!!.readText()).jsonObject
    private val today = LocalDate.parse("2026-12-30")
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    @Test fun `plain shelves resolve with confidence thresholds and delicate lock`() {
        for (o in doc.getValue("categories").jsonArray.map { it.jsonObject }) {
            val id = o.str("id")
            val info = FolderBill.Info(
                payee = o.str("payee"),
                amount = "19.00",
                currency = "EUR",
                section = o.str("section"),
                how = BillSections.MODEL,
                sub = BillSubs.Data(kind = o.str("subKind")),
            )
            val c = BillCases.case(1, info, null, today)
            val cache = (o["cached"] as? JsonObject)?.let { co ->
                mapOf(BillSections.merchantKey(c.read) to json.decodeFromJsonElement(BillCategories.CachedCategory.serializer(), co))
            }.orEmpty()
            val got = BillCategories.resolve(c, cache = cache)
            assertEquals("$id key", o.str("expectKey"), got.key)
            assertEquals("$id source", o.str("expectSource"), got.source)
        }
    }

    @Test fun `owner override wins over bill kind and web cache`() {
        val c = BillCases.case(1, FolderBill.Info("Korsak Systems", "29.00", "EUR", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "software")), null, today)
        val got = BillCategories.resolve(c, overrides = mapOf("korsaksystems" to BillCategories.PHONE_INTERNET))
        assertEquals(BillCategories.PHONE_INTERNET, got.key)
        assertEquals(BillCategories.SRC_YOU, got.source)
    }

    @Test fun `delicate merchants never resolve from web cache`() {
        val c = BillCases.case(1, FolderBill.Info("Praxis Dr. Muster", "80.00", "EUR", section = BillSections.ONE_OFF), null, today)
        val got = BillCategories.resolve(c, cache = mapOf("praxisdrmuster" to BillCategories.CachedCategory(BillCategories.ONE_OFF, BillCategories.SRC_WEB, 0.99)))
        assertTrue(got.delicate)
        assertEquals(BillCategories.UNCATEGORISED, got.key)
    }

    @Test fun `failed auto-pay bounces to red open To pay next while unchecked past debit stays calm`() {
        val failed = BillCases.case(1, FolderBill.Info("Nordtel GmbH", "69.95", "EUR", due = "2026-12-28", paper = BillPaper.DEBIT, paid = "2026-12-28", autoPay = true, autoPayFailed = true), null, today)
        assertTrue(failed.open)
        assertEquals("Auto-pay failed", failed.state)
        assertEquals(Lamp.red, failed.lamp)

        val unchecked = BillCases.case(2, FolderBill.Info("Stadtwerk Auenfeld", "74.00", "EUR", due = "2026-12-10", autoPay = true), null, today)
        assertTrue(unchecked.state.startsWith("Collected"))
        assertEquals(Lamp.none, unchecked.lamp)
    }

    @Test fun `payment method extraction masks full card numbers`() {
        assertEquals("Card ··4417", BillCategories.extractMethod("Paid with Visa 4111 2222 3333 4417"))
        assertEquals("Google Pay", BillCategories.extractMethod("Receipt settled via Google Pay"))
        assertEquals("SEPA debit", BillCategories.extractMethod("Will be collected by SEPA Lastschrift"))
        assertEquals("", BillCategories.extractMethod("Thank you for your invoice"))
    }

    @Test fun `delicate regex matches medical and political German and English stems`() {
        val delicateNames = listOf(
            "Dr. Muster",
            "Zahnarzt Weber",
            "Physiotherapie Nord",
            "Therapie Zentrum",
            "Auenfeld Medical",
            "Gesundheit Plus",
            "Ärztin Klein",
            "Politiker Büro",
        )
        for (name in delicateNames) {
            val c = BillCases.case(1, FolderBill.Info(name, "80.00", "EUR", section = BillSections.ONE_OFF), null, today)
            assertTrue("$name must be delicate", BillCategories.isDelicate(c))
        }
        for (safe in listOf("Korsak Systems", "Nordtel GmbH", "Nameyard", "Stadtwerk Auenfeld")) {
            val c = BillCases.case(1, FolderBill.Info(safe, "29.00", "EUR", section = BillSections.SUBSCRIPTIONS), null, today)
            assertFalse("$safe must not be delicate", BillCategories.isDelicate(c))
        }
    }

    @Test fun `auto-pay overrides keep bills out of To pay next and explicit off re-opens DEBIT`() {
        val zone = java.time.ZoneOffset.UTC
        val mailUp = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Inv", at = 1_000L, text = "Bill", place = FolderMail.IN, readAt = 1, paper = FolderMail.CAMERA)
        val mailPast = mailUp.copy(id = 2, at = 2_000L)
        val mailDebit = mailUp.copy(id = 3, at = 3_000L)
        val upInfo = FolderBill.Info("Stadtwerk Auenfeld", "84.00", "EUR", due = "2027-01-02", paper = BillPaper.PAY)
        val pastInfo = FolderBill.Info("Kite Mobile", "29.00", "EUR", due = "2026-12-10", paper = BillPaper.PAY)
        val debitInfo = FolderBill.Info("Nordtel GmbH", "69.95", "EUR", paid = "2026-12-27", paper = BillPaper.DEBIT)
        val steps = listOf(
            FolderEntry(id = 1, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(upInfo), due = upInfo.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = 1, at = 1_000L, plan = FolderBill.write(upInfo)),
            FolderEntry(id = 2, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(pastInfo), due = pastInfo.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = 2, at = 2_000L, plan = FolderBill.write(pastInfo)),
            FolderEntry(id = 3, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(debitInfo), due = debitInfo.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = 3, at = 3_000L, plan = FolderBill.write(debitInfo)),
        )
        val state = FolderState(listOf(mailUp, mailPast, mailDebit), steps, zone, today)
        val cases = BillCases.of(
            state,
            zone,
            today,
            autoPayMerchants = setOf("stadtwerkauenfeld"),
            autoPayBills = setOf(2L),
            autoPayOffBills = setOf(3L),
        ).associateBy { it.id }

        val up = cases.getValue(1L)
        assertTrue(up.autoPay)
        assertEquals("Auto-pay on 2 Jan 2027", up.state)
        assertEquals(Lamp.none, up.lamp)
        assertEquals("", up.payBy)

        val past = cases.getValue(2L)
        assertTrue(past.autoPay)
        assertEquals("Collected 10 Dec, not checked", past.state)
        assertEquals(Lamp.none, past.lamp)
        assertFalse(BillCases.unknown(past, today.plusMonths(3)))

        val debitOff = cases.getValue(3L)
        assertFalse(debitOff.autoPay)
        assertFalse(debitOff.settledByPaper)
        assertTrue(debitOff.open)
        assertFalse(BillSeries.isAutoPay(debitOff, autoPayOffBills = setOf(3L)))
        val debitOffMerchant = BillCases.of(state, zone, today, autoPayOffMerchants = setOf("nordtel")).first { it.id == 3L }
        assertFalse(debitOffMerchant.autoPay)
        assertFalse(debitOffMerchant.settledByPaper)
        assertTrue(debitOffMerchant.open)

        val next = BillsPage.next(cases.values.toList())
        assertEquals(listOf(3L), next.map { it.id })

        // Marking an auto-pay bill paid ("I paid it") works and Undo returns it to auto-pay.
        val doneEntry = FolderEntry(id = 9, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(steps[0].words), quote = "Done", source = FolderEntry.SAID, sourceId = -9L, at = 9_000L, fix = FolderEntry.MINE, fixedAt = 9_000L, plan = BillMail.writePaid(BillMail.PaidProof(step = 1L, day = "2026-12-30")))
        val paidCases = BillCases.of(FolderState(listOf(mailUp, mailPast, mailDebit), steps + doneEntry, zone, today), zone, today, autoPayMerchants = setOf("stadtwerkauenfeld")).associateBy { it.id }
        assertFalse(paidCases.getValue(1L).open)
        assertEquals("Paid 30 Dec, you said", paidCases.getValue(1L).state)
        assertEquals(Lamp.green, paidCases.getValue(1L).lamp)
    }

    @Test fun `sourceLine shows short bill-line evidence and falls back safely`() {
        val phone = BillCases.case(
            1,
            FolderBill.Info("Nordtel GmbH", "49.90", "EUR", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "phone", what = "Mobilfunk, DSL")),
            null,
            today,
        )
        val resPhone = BillCategories.resolve(phone)
        assertEquals("Category from bill lines (\"Mobilfunk, DSL\")", BillCategories.sourceLine(resPhone, phone))
        assertEquals(BillCategories.SRC_BILL, BillCategories.sourceLine(resPhone, phone, hidden = true))

        val noWhat = BillCases.case(
            2,
            FolderBill.Info("Nordtel GmbH", "49.90", "EUR", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "phone")),
            null,
            today,
        )
        assertEquals(BillCategories.SRC_BILL, BillCategories.sourceLine(BillCategories.resolve(noWhat), noWhat))
        assertEquals("Category from bill lines (\"Mobilfunk, DSL\")", BillCategories.sourceLine(BillCategories.resolve(noWhat), noWhat, fallbackEvidence = "Mobilfunk, DSL"))

        val override = BillCategories.resolve(phone, overrides = mapOf("nordtel" to BillCategories.MEDIA))
        assertEquals(BillCategories.SRC_YOU, BillCategories.sourceLine(override, phone))

        val medical = BillCases.case(
            3,
            FolderBill.Info("Praxis Dr. Muster", "80.00", "EUR", section = BillSections.MEDICAL, sub = BillSubs.Data(what = "Checkup")),
            null,
            today,
        )
        assertEquals(BillCategories.SRC_BILL, BillCategories.sourceLine(BillCategories.resolve(medical), medical))

        val longWhat = BillCases.case(
            4,
            FolderBill.Info("Stadtwerk Auenfeld", "74.00", "EUR", section = BillSections.SUBSCRIPTIONS, sub = BillSubs.Data(kind = "power", what = "Electricity advance payment apartment north wing")),
            null,
            today,
        )
        val shownLong = BillCategories.sourceLine(BillCategories.resolve(longWhat), longWhat)
        assertTrue(shownLong.startsWith("Category from bill lines (\""))
        assertTrue(shownLong.endsWith("\u2026\")"))
        assertTrue(BillCategories.lineEvidence(longWhat).length <= 41)
    }
}
