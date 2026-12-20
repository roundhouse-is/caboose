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
        val parts = RecipeParts.of(bills, cases)!!
        assertEquals(listOf(RecipeParts.Due::class, RecipeParts.Bills::class, RecipeParts.Papers::class, RecipeParts.Mails::class), parts.map { it::class })
        assertEquals(listOf(3L, 2L, 5L), (parts[0] as RecipeParts.Due).cases.map { it.id })
        val section = parts[1] as RecipeParts.Bills
        assertEquals("each case once on the page", listOf(1L, 6L, 7L, 4L), section.cases.map { it.id })
        assertEquals(5, section.show)
    }

    @Test fun `with every case under To pay next there is no Bills section`() {
        val parts = RecipeParts.of(bills, listOf(case(1, "2026-12-30"), case(2, "2026-12-21")))!!
        assertEquals(listOf(RecipeParts.Due::class, RecipeParts.Papers::class, RecipeParts.Mails::class), parts.map { it::class })
    }

    @Test fun `no bill with a pay-by day leaves out To pay next`() {
        val parts = RecipeParts.of(bills, listOf(case(1, ""), case(2, "2026-12-01", "2026-12-18")))!!
        assertEquals(listOf(RecipeParts.Bills::class, RecipeParts.Papers::class, RecipeParts.Mails::class), parts.map { it::class })
    }

    @Test fun `an empty Your bills says so once, in place of the bills`() {
        assertEquals(listOf(RecipeParts.Empty, RecipeParts.Papers, RecipeParts.Mails), RecipeParts.of(bills, emptyList()))
    }

    @Test fun `blocks that cannot be drawn yet are left out`() {
        val r = Recipe(blocks = listOf(Block("summary"), Block("turn"), Block("totals", period = "month"), Block("section", of = "subscriptions", rows = "subscription"), Block("papers")))
        assertEquals(listOf(RecipeParts.Papers), RecipeParts.of(r, listOf(case(1, "2026-12-30"))))
    }

    @Test fun `a recipe with nothing the app can draw is the general folder`() {
        assertNull(RecipeParts.of(Recipe(blocks = listOf(Block("summary"), Block("timeline"))), emptyList()))
    }
}
