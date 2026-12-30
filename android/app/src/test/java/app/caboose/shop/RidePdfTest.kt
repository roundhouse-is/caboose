package app.caboose.shop

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Multi-invoice ride PDF splitting, Tour ID linking, cent verification, and payment masking from ride-pdf.json. */
class RidePdfTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val doc = json.parseToJsonElement(javaClass.classLoader!!.getResource("ride-pdf.json")!!.readText()).jsonObject
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    @Test fun `hopride two-page PDF splits and reconciles to the cent`() {
        val h = doc.getValue("hopride").jsonObject
        val pages = h.getValue("pages").jsonArray.map { it.jsonPrimitive.content }
        val invoices = RidePdf.splitPages(pages)
        assertEquals(h.getValue("expectInvoices").jsonPrimitive.int, invoices.size)
        assertEquals("2026-88412-A", invoices[0].invoiceNumber)
        assertEquals(RidePdf.Role.CARRIER, invoices[0].role)
        assertEquals("7%", invoices[0].vatRate)
        assertEquals("", invoices[0].paymentMethod)
        assertEquals("2026-88412-F", invoices[1].invoiceNumber)
        assertEquals(RidePdf.Role.INTERMEDIARY, invoices[1].role)
        assertEquals("19%", invoices[1].vatRate)
        assertEquals("Google Pay", invoices[1].paymentMethod)

        val linked = RidePdf.link(
            invoices,
            h.getValue("mailTotalCents").jsonPrimitive.long,
            h.str("mailCurrency"),
            h.str("mailMethod"),
        )
        assertEquals(h.getValue("expectSumCents").jsonPrimitive.long, linked.sumCents)
        assertEquals(h.str("expectTourId"), linked.tourId)
        assertEquals(h.str("expectProof"), linked.paymentProof)
        assertEquals(h.getValue("expectNeedsCheck").jsonPrimitive.boolean, linked.needsCheck)
        assertEquals(h.str("expectVatSummary"), linked.vatSummary)
    }

    @Test fun `page one alone without mail total stays in Check state`() {
        val p1 = doc.getValue("hopride").jsonObject.getValue("pages").jsonArray.first().jsonPrimitive.content
        val invoices = RidePdf.splitPages(listOf(p1))
        assertEquals("", invoices.single().paymentMethod)
        val linked = RidePdf.link(invoices, mailTotalCents = null, mailCurrency = "EUR", mailMethod = "")
        assertEquals("", linked.paymentProof)
        assertTrue(linked.needsCheck)
        assertTrue(linked.checkReason.contains("1 ride invoice"))
    }

    @Test fun `routeEntries persists missing from and to without duplicating existing`() {
        val pages = doc.getValue("hopride").jsonObject.getValue("pages").jsonArray.map { it.jsonPrimitive.content }
        val invoices = RidePdf.splitPages(pages)
        val added = RidePdf.routeEntries(invoices, emptyList(), folderId = 7L, sourceId = 3L, at = 1_000L)
        assertEquals(2, added.size)
        assertEquals("Birkenallee 18, 10249 Auenfeld", added.first { it.label == "from" }.value)
        assertEquals("Uferweg 7, 10557 Auenfeld", added.first { it.label == "to" }.value)
        val deduped = RidePdf.routeEntries(invoices, added, folderId = 7L, sourceId = 4L, at = 2_000L)
        assertTrue(deduped.isEmpty())
    }

    @Test fun `sum mismatch against receipt mail flags Check`() {
        val pages = doc.getValue("hopride").jsonObject.getValue("pages").jsonArray.map { it.jsonPrimitive.content }
        val linked = RidePdf.link(RidePdf.splitPages(pages), mailTotalCents = 3050L, mailCurrency = "EUR", mailMethod = "Google Pay")
        assertTrue(linked.needsCheck)
        assertTrue(linked.checkReason.contains("29.50 EUR"))
    }

    @Test fun `payment methods mask full card numbers to last 4 digits`() {
        for (o in doc.getValue("maskCases").jsonArray.map { it.jsonObject }) {
            assertEquals(o.str("raw"), o.str("expect"), RidePdf.maskMethod(o.str("raw")))
        }
    }

    @Test fun `OrderRead accept verifies tip, service fee, and tour id against mail text`() {
        val text = "HopRide\nTour ID: T4M9R-2\nFare 25.00 EUR\nTip 3.00 EUR\nService fee 1.50 EUR\nTotal 29.50 EUR\nPaid via Google Pay"
        val answer = buildJsonObject {
            put("kind", "payment")
            put("booking", "ride")
            put("shop", "HopRide")
            put("tip", "3.00 EUR")
            put("service_fee", "1.50 EUR")
            put("tour_id", "T4M9R-2")
            put("vat_rate", "7%")
            putJsonObject("paid") { put("amount", "29.50 EUR"); put("method", "Google Pay") }
        }
        val accepted = OrderRead.accept(text, "receipts@hopride.example", "2026-12-28T10:00", answer)
        assertTrue(accepted.entries.any { it.kind == "money" && it.label == "tip" && it.value == "3.00 EUR" })
        assertTrue(accepted.entries.any { it.kind == "money" && it.label == "service_fee" && it.value == "1.50 EUR" })
        assertTrue(accepted.entries.any { it.kind == "number" && it.label == "tour" && it.value == "T4M9R-2" })
        assertTrue("unprinted vat_rate must be dropped", accepted.dropped.contains("vat_rate"))
    }
}
