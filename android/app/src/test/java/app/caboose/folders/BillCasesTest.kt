package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Your bills, one case per bill: the rows, their states and To pay next, as the cases of bills.json say. The iPhone reads the same cases. */
class BillCasesTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    @Test fun `each bill is one case with its row, state and lamp`() = all.getValue("cases").jsonArray.forEach { c ->
        val o = c.jsonObject; val today = LocalDate.parse(o.str("today"))
        val cases = o.getValue("bills").jsonArray.map { b -> b.jsonObject.let { x ->
            BillCases.case(x.getValue("id").jsonPrimitive.long, FolderBill.Info(x.str("payee"), x.str("amount"), x.str("currency"), x.str("due"), x["counted"]?.jsonPrimitive?.boolean ?: false),
                x.str("paid").ifEmpty { null }?.let(LocalDate::parse), today)
        } }
        val rows = BillCases.order(cases).map { k -> buildJsonObject {
            put("id", k.id); put("name", k.name); put("amount", k.amount); put("payBy", k.payBy); put("state", k.state); put("lamp", k.lamp.word); put("spoken", k.spoken)
        } }
        assertEquals(o.str("id"), o.getValue("rows"), JsonArray(rows))
        assertEquals(o.str("id"), o.getValue("next").jsonArray.map { it.jsonPrimitive.long }, BillCases.next(cases, 3).map { it.id })
    }
}
