package app.caboose.folders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** What a page drawn by a recipe shows, block by block: Your bills of slice 2, and what no recipe may break. */
class RecipePartsTest {
    private val today = LocalDate.parse("2026-12-19")
    private fun case(id: Long, due: String, paid: String? = null) =
        BillCases.case(id, FolderBill.Info("Payee $id", "10.00", "EUR", due), paid?.let(LocalDate::parse), today)
    private val bills = Recipes.builtin(Folder.BILLS)!!

    @Test fun `Your bills draws to pay next, the bills, the papers and the mails`() {
        val cases = listOf(case(1, "2026-12-30"), case(2, "2026-12-21"), case(3, "2026-12-15"), case(4, "2026-12-01", "2026-12-18"), case(5, "2026-12-24"), case(6, "2027-01-04"), case(7, ""))
        val parts = RecipeParts.of(bills, cases, today)!!
        assertEquals(listOf(RecipeParts.Due::class, RecipeParts.Totals::class, RecipeParts.Bills::class, RecipeParts.Papers::class, RecipeParts.Mails::class), parts.map { it::class })
        assertEquals(listOf(3L, 2L, 5L), (parts[0] as RecipeParts.Due).cases.map { it.id })
        val section = parts[2] as RecipeParts.Bills
        assertEquals("each case once on the page", listOf(1L, 6L, 7L, 4L), section.cases.map { it.id })
        assertEquals(5, section.show)
    }

    @Test fun `with every case under To pay next there is no Bills section`() {
        val parts = RecipeParts.of(bills, listOf(case(1, "2026-12-30"), case(2, "2026-12-21")), today)!!
        assertEquals(listOf(RecipeParts.Due::class, RecipeParts.Totals::class, RecipeParts.Papers::class, RecipeParts.Mails::class), parts.map { it::class })
    }

    @Test fun `no bill with a pay-by day leaves out To pay next`() {
        val parts = RecipeParts.of(bills, listOf(case(1, ""), case(2, "2026-12-01", "2026-12-18")), today)!!
        assertEquals(listOf(RecipeParts.Totals::class, RecipeParts.Bills::class, RecipeParts.Papers::class, RecipeParts.Mails::class), parts.map { it::class })
    }

    @Test fun `an empty Your bills says so once, in place of the bills`() {
        assertEquals(listOf(RecipeParts.Empty, RecipeParts.Papers, RecipeParts.Mails), RecipeParts.of(bills, emptyList(), today))
    }

    @Test fun `a folder with papers but no bill does not say No bills yet`() {
        // A paper was found, and gave no bill: the papers and the mails are shown, and no empty card says nothing was found.
        assertEquals(listOf(RecipeParts.Papers, RecipeParts.Mails), RecipeParts.of(bills, emptyList(), today, none = false))
    }

    @Test fun `the cases sit in their sections, in the order of the page, and a section with nothing in it is not drawn`() {
        fun in_(id: Long, due: String, section: String, paid: String? = null) =
            BillCases.case(id, FolderBill.Info("Payee $id", "10.00", "EUR", due), paid?.let(LocalDate::parse), today, pick = BillSections.Pick(section, "model"))
        val cases = listOf(in_(1, "", "taxes"), in_(2, "", "medical"), in_(3, "", "one_off"), in_(4, "", "medical"), in_(5, "2026-12-02", "one_off", "2026-12-18"))
        val sections = RecipeParts.of(bills, cases, today)!!.filterIsInstance<RecipeParts.Bills>()
        assertEquals(listOf("medical", "one_off", "taxes"), sections.map { it.section })
        assertEquals(listOf(listOf(2L, 4L), listOf(3L, 5L), listOf(1L)), sections.map { s -> s.cases.map { it.id } })
    }

    @Test fun `the month line is drawn only when it has something to say`() {
        val parts = RecipeParts.of(bills, listOf(case(1, "2027-02-01")), today)!!
        assertEquals(listOf(RecipeParts.Due::class, RecipeParts.Papers::class, RecipeParts.Mails::class), parts.map { it::class })
    }

    @Test fun `blocks that cannot be drawn yet are left out`() {
        val r = Recipe(blocks = listOf(Block("summary"), Block("turn"), Block("steps"), Block("section", of = "subscriptions", rows = "subscription"), Block("papers")))
        assertEquals(listOf(RecipeParts.Papers), RecipeParts.of(r, listOf(case(1, "2026-12-30")), today))
    }

    @Test fun `a recipe with nothing the app can draw is the general folder`() {
        assertNull(RecipeParts.of(Recipe(blocks = listOf(Block("summary"), Block("timeline"))), emptyList(), today))
    }
}
