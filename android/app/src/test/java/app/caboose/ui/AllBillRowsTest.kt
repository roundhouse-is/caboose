package app.caboose.ui

import app.caboose.folders.BillCases
import app.caboose.folders.BillCategories
import app.caboose.folders.BillJoin
import app.caboose.folders.BillPaper
import app.caboose.folders.BillSections
import app.caboose.folders.BillSeries
import app.caboose.folders.BillSubs
import app.caboose.folders.BillsPage
import app.caboose.folders.CasePaper
import app.caboose.folders.Compare
import app.caboose.folders.FolderBill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AllBillRowsTest {
    private val today = LocalDate.of(2026, 12, 30)

    private fun bill(id: Long, payee: String, amount: String, day: LocalDate, kind: String = "", billing: String = "", paper: String = BillPaper.DEBIT) =
        BillCases.case(
            id = id,
            info = FolderBill.Info(
                payee = payee,
                amount = amount,
                currency = "EUR",
                paper = paper,
                paid = day.toString(),
                section = BillSections.SUBSCRIPTIONS,
                sub = BillSubs.Data(kind = kind, billing = billing),
            ),
            paid = day,
            today = today,
        )

    private fun seriesMap(series: List<BillSeries.Series>): Map<Long, BillSeries.Series> =
        buildMap { for (s in series) for (c in s.cases) put(c.id, s) }

    @Test fun collapsesSeriesAndUsesSeriesSubtitle() {
        val cases = listOf(
            bill(1L, "Nordtel GmbH", "69.90", LocalDate.of(2026, 10, 27), kind = "phone", billing = BillSubs.MONTH),
            bill(2L, "Nordtel GmbH", "69.90", LocalDate.of(2026, 11, 27), kind = "phone", billing = BillSubs.MONTH),
            bill(3L, "Nordtel GmbH", "69.95", LocalDate.of(2026, 12, 27), kind = "phone", billing = BillSubs.MONTH),
            bill(4L, "Nordtel GmbH", "69.90", LocalDate.of(2026, 12, 28), kind = "phone", billing = BillSubs.MONTH),
        )
        val series = BillSeries.of(cases, today)
        val shelf = BillCategories.Shelf(BillCategories.PHONE_INTERNET, "Phone & internet", cases, folded = false, locked = false)
        val built = allBillRows(shelf, seriesMap(series))
        assertEquals(1, built.rows.size)
        assertTrue(built.rows.single() is AllBillRow.Series)
        assertEquals("1 series", built.subtitle())
        assertEquals("2", built.subtitle(extras = 1))
    }

    @Test fun mixedShelfShowsRowCountAndKeepsSeriesAtFirstPosition() {
        val single = bill(10L, "Stadtwerk Auenfeld", "74.00", LocalDate.of(2026, 12, 20), kind = "power")
        val n1 = bill(1L, "Nordtel GmbH", "69.90", LocalDate.of(2026, 11, 27), kind = "phone", billing = BillSubs.MONTH)
        val n2 = bill(2L, "Nordtel GmbH", "69.90", LocalDate.of(2026, 12, 27), kind = "phone", billing = BillSubs.MONTH)
        val cases = listOf(single, n1, n2)
        val series = BillSeries.of(cases, today)
        val shelf = BillCategories.Shelf(BillCategories.PHONE_INTERNET, "Phone & internet", cases, folded = false, locked = false)
        val built = allBillRows(shelf, seriesMap(series))
        assertEquals(2, built.rows.size)
        assertTrue(built.rows[0] is AllBillRow.Bill)
        assertTrue(built.rows[1] is AllBillRow.Series)
        assertEquals("2", built.subtitle())
    }

    @Test fun collapsesSameShelfComparePairToOwner() {
        val other = bill(5L, "Looma AI Limited", "170.00", LocalDate.of(2026, 12, 28), kind = "software", paper = BillPaper.RECEIPT)
        val ownerBase = bill(6L, "Looma AI Ltd.", "170.00", LocalDate.of(2026, 12, 28), kind = "software", paper = BillPaper.RECEIPT)
        val compare = Compare(
            rule = BillJoin.TWICE,
            why = "Same day and amount",
            here = CasePaper(6L, 6L, "Receipt", LocalDate.of(2026, 12, 28), ownerBase.info),
            there = CasePaper(5L, 5L, "Receipt", LocalDate.of(2026, 12, 28), other.info),
            other = 5L,
        )
        val owner = ownerBase.copy(compare = compare)
        val shelf = BillCategories.Shelf(BillCategories.SOFTWARE_CLOUD, "Software & cloud", listOf(other, owner), folded = false, locked = false)
        val built = allBillRows(shelf, emptyMap())
        assertEquals(1, built.rows.size)
        assertEquals(owner.id, (built.rows.single() as AllBillRow.Bill).bill.id)
        assertEquals("1", built.subtitle())
    }

    @Test fun splitAndNotRecurringFollowToldSets() {
        val cases = listOf(
            bill(1L, "Nordtel GmbH", "69.90", LocalDate.of(2026, 11, 27), kind = "phone", billing = BillSubs.MONTH),
            bill(2L, "Nordtel GmbH", "69.90", LocalDate.of(2026, 12, 27), kind = "phone", billing = BillSubs.MONTH),
        )
        val shelf = BillCategories.Shelf(BillCategories.PHONE_INTERNET, "Phone & internet", cases, folded = false, locked = false)
        val off = allBillRows(shelf, seriesMap(BillSeries.of(cases, today, notRecurring = setOf("nordtel"))))
        assertEquals(2, off.rows.size)
        assertEquals(0, off.seriesCount)
        assertEquals("2", off.subtitle())
    }

    @Test fun billCountWordingHandlesSingularPluralAndThousands() {
        assertEquals("1 bill", BillsPage.bills(1))
        assertEquals("2 bills", BillsPage.bills(2))
        assertEquals("1,234 bills", BillsPage.bills(1234))
    }
}
