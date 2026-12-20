package app.caboose.bills

import app.caboose.folders.BillCases
import app.caboose.folders.FolderState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** `seed_bill=yours`: five invented bills around today, one of each state, as the folder page reads them. */
class BillBuildTest {
    @Test fun `the seed has one bill of each state and three more, relative to today`() {
        val zone = ZoneId.of("Europe/Berlin"); val today = LocalDate.parse("2026-12-19")
        val made = BillBuild.yours(today).mapIndexed { i, s -> BillBuild.paper(7, s, today, zone).copy(id = i + 1L).let { p -> p to BillBuild.entries(p, s, zone) } }
        val state = FolderState(made.map { it.first }, made.flatMap { it.second }.mapIndexed { i, e -> e.copy(id = 100L + i) }, zone)
        val rows = BillCases.order(BillCases.of(state, zone, today))
        assertEquals(listOf("Funkwelle Mobil", "Stromwerk Beispiel", "Stadt Beispielstadt", "Labor Beispiel", "Abrechnungsstelle Nord GmbH", "Finanzamt Beispiel", "Malerbetrieb Lindner", "Kraftraum Studio"), rows.map { it.name })
        assertEquals(listOf("Late, 4 days", "Due Mon 21 Dec", "To pay", "To pay", "To pay", "To pay", "To pay", "Paid 18 Dec, you said"), rows.map { it.state })
        assertEquals(listOf("44.99 EUR", "84.00 EUR", "25.00 EUR", "31.00 EUR", "189.90 EUR", "310.00 EUR", "1,250.00 EUR", "29.00 EUR"), rows.map { it.amount })
        assertEquals("Pay by Wed 30 Dec", rows[4].payBy); assertEquals("No pay-by day", rows[6].payBy)
        assertEquals(listOf("subscriptions", "subscriptions", "fines", "medical", "medical", "taxes", "one_off", "subscriptions"), rows.map { it.section })
    }
}
