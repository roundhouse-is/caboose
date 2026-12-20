package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** Shared vectors for bank statement parsing and matching (bills-mail.json). */
class BillStatementTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills-mail.json")!!.readText()).jsonObject

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull ?: 0L

    private fun caseFrom(o: JsonObject): BillCase {
        val info = FolderBill.Info(
            payee = o.str("payee"),
            amount = o.str("amount"),
            currency = o.str("currency"),
            number = o.str("number"),
            reference = o.str("reference"),
        )
        return BillCases.case(o.long("id"), info, paid = if (o.bool("open")) null else LocalDate.of(2026, 12, 10), today = LocalDate.of(2026, 12, 19), open = o.bool("open"))
    }

    @Test fun statementReadMatchesVectors() {
        for (e in all.getValue("statementRead").jsonArray) {
            val o = e.jsonObject
            val got = BillStatement.parse(o.str("raw"), o.str("text"))
            val want = o.getValue("expect").jsonArray
            assertEquals(o.str("id"), want.size, got.size)
            for (i in want.indices) {
                val w = want[i].jsonObject
                val g = got[i]
                assertEquals(o.str("id"), w.str("day"), g.day)
                assertEquals(o.str("id"), w.str("amount"), g.amount)
                assertEquals(o.str("id"), w.str("currency"), g.currency)
                assertEquals(o.str("id"), w.str("payee"), g.payee)
                assertEquals(o.str("id"), w.str("reference"), g.reference)
            }
        }
    }

    @Test fun statementMatchMatchesVectors() {
        for (e in all.getValue("statementMatch").jsonArray) {
            val o = e.jsonObject
            val payments = o.getValue("payments").jsonArray.map { p ->
                val po = p.jsonObject
                BillStatement.Payment(po.str("day"), po.str("amount"), po.str("currency"), po.str("payee"), po.str("reference"), po.str("quote"))
            }
            val cases = o.getValue("cases").jsonArray.map { caseFrom(it.jsonObject) }
            val want = o.getValue("expect").jsonArray.map { it.jsonPrimitive.long }
            val got = BillStatement.match(payments, cases).map { it.caseId }
            assertEquals(o.str("id"), want, got)
        }
    }

    @Test fun inputSplitsLongStatementsWithinRoom() {
        val text = (1..200).joinToString("\n") { "21.12.2026 SEPA Stromwerk Beispiel Ref KD-$it -84,00 EUR" }
        val chunks = BillStatement.input(text, 2_000)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.size <= 6)
        assertTrue(chunks.all { it.contains("<email_data") && it.contains("</email_data>") })
    }
}
