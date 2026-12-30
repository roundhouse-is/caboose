package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** Recurring series grouping, multi-charge months, variable ranges, and overrides from bills-series.json. */
class BillSeriesTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val doc = json.parseToJsonElement(javaClass.classLoader!!.getResource("bills-series.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(doc.getValue("today").jsonPrimitive.content)
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun caseOf(o: JsonObject): BillCase {
        val id = o.getValue("id").jsonPrimitive.long
        val info = FolderBill.Info(
            payee = o.str("payee"),
            amount = o.str("amount"),
            currency = o.str("currency"),
            due = o.str("due"),
            paper = o.str("paper"),
            paid = o.str("paid"),
            number = o.str("number"),
        )
        return BillCases.case(id, info, o.str("paid").ifEmpty { null }?.let(LocalDate::parse), today)
    }

    @Test fun `recurring series match bills-series vectors`() {
        for (o in doc.getValue("series").jsonArray.map { it.jsonObject }) {
            val id = o.str("id")
            val cases = o.getValue("bills").jsonArray.map { caseOf(it.jsonObject) }
            val result = BillSeries.of(cases, today)
            assertEquals("$id count", o.getValue("expectSeries").jsonPrimitive.int, result.size)
            if (result.size == 1 && "expectCount" in o) {
                val s = result.single()
                assertEquals("$id cases", o.getValue("expectCount").jsonPrimitive.int, s.cases.size)
                assertEquals("$id monthCount", o.getValue("expectMonthCount").jsonPrimitive.int, s.monthCount)
                assertEquals("$id cadence", o.str("expectCadence"), s.cadence.name)
                assertEquals("$id largeJump", o.getValue("expectLargeJump").jsonPrimitive.boolean, s.largeJump)
                assertEquals("$id next", o.str("expectNext"), s.nextEstimated.toString())
                assertEquals("$id range", o.str("expectRange"), s.rangeLine)
            }
        }
    }

    @Test fun `splitFromSeries and notRecurring remove items cleanly`() {
        val cases = listOf(
            BillCases.case(1, FolderBill.Info("Nordtel GmbH", "69.90", "EUR", paid = "2026-11-27", paper = BillPaper.DEBIT), LocalDate.parse("2026-11-27"), today),
            BillCases.case(2, FolderBill.Info("Nordtel GmbH", "69.95", "EUR", paid = "2026-12-27", paper = BillPaper.DEBIT), LocalDate.parse("2026-12-27"), today),
            BillCases.case(3, FolderBill.Info("Nordtel GmbH", "69.90", "EUR", paid = "2026-12-28", paper = BillPaper.DEBIT), LocalDate.parse("2026-12-28"), today),
        )
        val split = BillSeries.of(cases, today, splitIds = setOf(3L))
        assertEquals(2, split.single().cases.size)
        val off = BillSeries.of(cases, today, notRecurring = setOf("nordtel"))
        assertTrue(off.isEmpty())
    }

    @Test fun `deltaLine shows cent differences in same currency`() {
        val a = BillCases.case(1, FolderBill.Info("Nordtel GmbH", "69.95", "EUR", paid = "2026-12-28"), LocalDate.parse("2026-12-28"), today)
        val b = BillCases.case(2, FolderBill.Info("Nordtel GmbH", "69.90", "EUR", paid = "2026-12-27"), LocalDate.parse("2026-12-27"), today)
        assertEquals("+0.05 EUR", BillSeries.deltaLine(a, b))
        assertEquals("-0.05 EUR", BillSeries.deltaLine(b, a))
    }
}
