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
}
