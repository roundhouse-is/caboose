package app.caboose.mail

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Order facts and carrier tracking links from invented mails, shared with the iPhone tests. */
class OrderMailTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/orders.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false

    @Test fun orderFactsLabelAddressAndKeepOnlyStatedStatus() {
        for (c in doc["orders"]!!.jsonArray.map { it.jsonObject }) {
            val f = OrderMail.of(c.s("text")); val name = c.s("name")
            assertEquals(name, c.s("status"), f.status); assertEquals(name, c.s("address"), f.address); assertEquals(name, c.b("delivered"), f.delivered)
            val text = f.lines.joinToString("\n")
            if (c.s("status").isNotEmpty()) assertTrue(name, "Status: ${c.s("status")}" in text)
            if (c.s("address").isNotEmpty()) assertTrue(name, (if (c.b("delivered")) "Delivered to: " else "Ships to: ") + c.s("address") in text)
            if (c.s("address").isNotEmpty() && !c.b("delivered")) assertFalse("$name: a delivery address is not delivered", "Delivered to:" in text)
            if (c.s("status").isEmpty()) assertFalse(name, "Status:" in text)
        }
    }

    @Test fun everyCarrierBuildsItsOwnTrackingLinkFromItsNumber() {
        for (c in doc["tracking"]!!.jsonArray.map { it.jsonObject }) {
            val l = Tracking.links(c.s("text"), c["links"]!!.jsonArray.map { it.jsonPrimitive.content }); val name = c.s("name")
            assertEquals("$name: $l", listOf(TrackingLink(c.s("carrier"), c.s("number"), c.s("url"))), l)
        }
    }

    @Test fun aShopLinkStaysBesideTheCarrierLinkInTheReadResult() {
        val c = doc["orders"]!!.jsonArray.map { it.jsonObject }.first()
        val mail = Full(Header(1, "shop@shop.example", "Shop", "Your order 2000", 1_800_000_000_000L), "me@example.test",
            Parsed(emptyMap(), c.s("text"), c["links"]!!.jsonArray.map { it.jsonPrimitive.content }, emptyList()))
        val out = MailOps({ listOf(linked(FakeBackend(listOf(mail)))) }).read(Json.parseToJsonElement("""{"id":"i1"}""").jsonObject)
        assertTrue(out, "order facts:\nStatus: Shipped\nShips to: Jane Example, 1 Sample Street, 12345 Exampletown" in out)
        assertFalse(out, "Delivered to:" in out)
        assertTrue(out, "links:\n- shop.example/orders/2000/track" in out)
        assertTrue(out, "tracking:\n- DPD 01234567890123: https://tracking.dpd.de/status/en_US/parcel/01234567890123" in out)
    }

    @Test fun carrierTableCoversTheSevenCarriers() {
        assertEquals(listOf("DPD", "DHL", "Hermes", "GLS", "UPS", "Deutsche Post", "FedEx"), Tracking.carriers.map { it.name })
    }
}
