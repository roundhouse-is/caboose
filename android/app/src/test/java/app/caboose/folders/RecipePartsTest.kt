package app.caboose.folders

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** What a page drawn by a recipe shows, block by block: Your bills of slice 2, and what no recipe may break. */
class RecipePartsTest {
    private val today = LocalDate.parse("2026-12-19")
    private fun case(id: Long, due: String, paid: String? = null) =
        BillCases.case(id, FolderBill.Info("Payee $id", "10.00", "EUR", due), paid?.let(LocalDate::parse), today)
    private val bills = Recipes.builtin(Folder.BILLS)!!

    @Test fun `Your bills draws to pay next, the month and one row for all bills`() {
        val cases = listOf(case(1, "2026-12-30"), case(2, "2026-12-21"), case(3, "2026-12-15"), case(4, "2026-12-01", "2026-12-18"), case(5, "2026-12-24"), case(6, "2027-01-04"), case(7, ""))
        val parts = RecipeParts.of(bills, cases, today)!!
        assertEquals(listOf(RecipeParts.Due::class, RecipeParts.Look::class, RecipeParts.Totals::class, RecipeParts.All::class), parts.map { it::class })
        val due = parts[0] as RecipeParts.Due
        assertEquals("every bill to pay, soonest first", listOf(3L, 2L, 5L, 1L, 6L), due.cases.map { it.id }); assertEquals(3, due.show); assertTrue(due.card)
        assertEquals("a bill without a day needs a look", listOf(7L), (parts[1] as RecipeParts.Look).cases.map { it.id })
    }

    @Test fun `while the first look goes on there is no month and no question about old bills`() {
        val old = case(4, "2026-01-30").copy(state = BillCases.UNKNOWN); val cases = listOf(case(1, "2026-12-30"), old)
        assertEquals(listOf(RecipeParts.Due::class, RecipeParts.All::class), RecipeParts.of(bills, cases, today, first = true)!!.map { it::class })
        val after = RecipeParts.of(bills, cases, today)!!
        assertEquals(listOf(RecipeParts.Old::class, RecipeParts.Due::class, RecipeParts.Totals::class, RecipeParts.All::class), after.map { it::class })
        assertFalse("one card stands out, not two", (after[1] as RecipeParts.Due).card)
    }

    @Test fun `no bill with a pay-by day leaves out To pay next`() {
        val parts = RecipeParts.of(bills, listOf(case(1, ""), case(2, "2026-12-01", "2026-12-18")), today)!!
        assertEquals(listOf(RecipeParts.Look::class, RecipeParts.Totals::class, RecipeParts.All::class), parts.map { it::class })
    }

    @Test fun `an empty Your bills says so once`() {
        assertEquals(listOf(RecipeParts.Empty), RecipeParts.of(bills, emptyList(), today))
    }

    @Test fun `senders that may have sent bills are asked about, also before there is a bill`() {
        assertEquals(listOf(RecipeParts.Look(emptyList(), 2)), RecipeParts.of(bills, emptyList(), today, senders = 2))
    }

    @Test fun `the month is drawn only when it has something to say`() {
        val parts = RecipeParts.of(bills, listOf(case(1, "2027-02-01")), today)!!
        assertEquals(listOf(RecipeParts.Due::class, RecipeParts.All::class), parts.map { it::class })
    }

    @Test fun `blocks that cannot be drawn yet are left out`() {
        val r = Recipe(blocks = listOf(Block("summary"), Block("turn"), Block("steps"), Block("section", of = "subscriptions", rows = "subscription"), Block("papers")))
        assertEquals(listOf(RecipeParts.Papers), RecipeParts.of(r, listOf(case(1, "2026-12-30")), today))
    }

    @Test fun `a recipe with nothing the app can draw is the general folder`() {
        assertNull(RecipeParts.of(Recipe(blocks = listOf(Block("summary"), Block("timeline"))), emptyList(), today))
    }

    @Test fun `Your people draws what comes up and everybody, and the first visit alone`() {
        val r = Recipes.builtin(Folder.PEOPLE)!!; val day = LocalDate.parse("2026-12-26")
        fun book(vararg l: FolderEntry) = People.Book(l.toList(), day, java.time.ZoneOffset.UTC)
        val sam = FolderEntry(id = 1, kind = "person", value = "Sam", quote = ""); val birthday = FolderEntry(id = 2, kind = "date", label = "birthday", value = "--12-28", about = 1, quote = "")
        assertEquals(listOf(RecipeParts.Empty), RecipeParts.people(r, book()))
        assertEquals(listOf(RecipeParts.Everybody::class), RecipeParts.people(r, book(sam)).map { it::class })
        assertEquals(listOf(RecipeParts.Coming::class, RecipeParts.Everybody::class), RecipeParts.people(r, book(sam, birthday)).map { it::class })
        assertEquals("somebody put away is not nobody", 1, (RecipeParts.people(r, book(sam.copy(label = "away"))).single() as RecipeParts.Everybody).away)
    }
}
