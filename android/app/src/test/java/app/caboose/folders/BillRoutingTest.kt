package app.caboose.folders

import app.caboose.shop.OrderRead
import app.caboose.shop.ShopOrders
import app.caboose.shop.ShopPage
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Folder boundaries and dual-purpose unpaid order link rules from bills-routing.json. */
class BillRoutingTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val doc = json.parseToJsonElement(javaClass.classLoader!!.getResource("bills-routing.json")!!.readText()).jsonObject
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    @Test fun `BillMail triage explicitly excludes food, rides, and same-day receipts`() {
        val other = BillMail.options.getValue(BillMail.TRIAGE_OTHER)
        assertTrue(other.contains("food delivery"))
        assertTrue(other.contains("ride or taxi"))
        assertTrue(other.contains("same-day retail or restaurant"))
    }

    @Test fun `OrderRead flags subscription mails for handoff to Your bills`() {
        for (o in doc.getValue("routing").jsonArray.map { it.jsonObject }) {
            val id = o.str("id")
            val answer = buildJsonObject {
                put("kind", o.str("kind"))
                put("booking", o.str("booking"))
            }
            val got = OrderRead.accept("Receipt", "shop@example.com", "2026-12-28T10:00", answer)
            assertEquals("$id rejected", o.getValue("expectRejected").jsonPrimitive.boolean, got.rejected)
            assertEquals("$id mark", o.str("expectMark"), got.mark)
            assertEquals("$id subscription", o.getValue("expectSubscription").jsonPrimitive.boolean, got.subscription)
        }
    }

    @Test fun `shipped order with unpaid invoice links quietly in Bills only while unpaid`() {
        val page = ShopPage(folderId = 42, role = ShopPage.ORDER, parentId = 1, number = "VW-100", kind = ShopPage.ORDER)
        val folder = Folder(id = 42, name = "Voltwerk: BoxMini N100 PC", state = Folder.KEPT, createdAt = 1L)
        val unpaidEntries = listOf(
            FolderEntry(folderId = 42, kind = "item", label = "1", words = "BoxMini N100 PC", quote = "BoxMini N100 PC"),
            FolderEntry(folderId = 42, kind = "invoice", label = "link", value = "https://voltwerk.example/inv", quote = "Invoice"),
        )
        val links = ShopOrders.unpaidOrderLinks(listOf(page), mapOf(42L to folder), mapOf(42L to unpaidEntries))
        assertEquals(1, links.size)
        assertEquals(42L, links.single().folderId)
        assertEquals("BoxMini N100 PC", links.single().title)

        val paidEntries = unpaidEntries + FolderEntry(folderId = 42, kind = "money", label = "paid", value = "499.00 EUR", quote = "Paid")
        assertTrue(ShopOrders.unpaidOrderLinks(listOf(page), mapOf(42L to folder), mapOf(42L to paidEntries)).isEmpty())
    }
}
