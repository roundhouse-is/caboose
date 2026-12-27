package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** The month line of Your bills, as the cases under `totals` in bills.json say. The iPhone reads the same cases. */
class BillTotalsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject.getValue("totals").jsonArray
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.ids(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.long }

    @Test fun `what is due and what was paid this month, per currency, checked amounts only`() = all.forEach { c ->
        val o = c.jsonObject; val today = LocalDate.parse(o.str("today"))
        val cases = o.getValue("bills").jsonArray.map { it.jsonObject }.map { x ->
            BillCases.case(x.getValue("id").jsonPrimitive.long, FolderBill.Info(x.str("payee"), x.str("amount"), x.str("currency"), x.str("due"), check = x["check"]?.jsonPrimitive?.boolean ?: false,
                paper = x.str("paper"), paid = x.str("paidDay")),
                x.str("paid").ifEmpty { null }?.let(LocalDate::parse), today).let { k ->
                // A paper that waits for Compare has a question open against the case of the bill with the id in `asks`.
                val asks = x["asks"]?.jsonPrimitive?.longOrNull
                if (asks == null) k else { val p = CasePaper(k.id, 0, "Reminder 1", null, k.info); k.copy(compare = Compare(4, "", p, p, asks)) }
            }
        }
        val m = BillTotals.month(cases, today)
        val line = BillTotals.line(m)
        if (o["line"] is JsonNull) assertNull(o.str("id"), line) else assertEquals(o.str("id"), o.str("line"), line)
        // The month page has the month as its title, so its line says it no more.
        assertEquals(o.str("id"), line?.removePrefix(m.name + ": "), BillTotals.body(m))
        assertEquals(o.str("id"), o.ids("open"), m.open.map { it.id })
        assertEquals(o.str("id"), o.ids("paid"), m.paid.map { it.id })
        assertEquals(o.str("id"), o.ids("check"), m.check.map { it.id })
        assertEquals(o.str("id"), (o["waiting"] as? JsonArray)?.map { it.jsonPrimitive.long }.orEmpty(), m.waiting.map { it.id })
        assertEquals(o.str("id"), (o["coinless"] as? JsonArray)?.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }.orEmpty(), m.coinless.map { BillTotals.coinless(it).toList() })
    }

    @Test fun `an amount is read in cents or not at all`() {
        assertEquals(125_000L, BillTotals.cents("1,250.00")); assertEquals(8_450L, BillTotals.cents("84.5")); assertEquals(1_200L, BillTotals.cents("12"))
        assertNull(BillTotals.cents("12.345")); assertNull(BillTotals.cents("")); assertNull(BillTotals.cents("ca. 12"))
    }
}
