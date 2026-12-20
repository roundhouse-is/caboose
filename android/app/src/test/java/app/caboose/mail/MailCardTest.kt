package app.caboose.mail

import app.caboose.folders.FolderEntry
import app.caboose.folders.Leg
import app.caboose.folders.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MailCardTest {
    private fun e(kind: String, value: String, quote: String, label: String = "", plan: String = "", words: String = "") =
        FolderEntry(kind = kind, label = label, value = value, quote = quote, plan = plan, words = words)

    private val car = Leg(Leg.CAR, name = "Rentacar Example", booking = "4400112233", from = Spot("Example Airport Station", address = "Flughafenallee 1, 12345 Exampletown", phone = "+49 30 5550100"), end = "2027-01-03T09:00", data = true)
    private val carEntries = listOf(e(Leg.KIND, "2026-12-27T10:00", "Pick-up: Sun 27 Dec 2026, 11:00", plan = car.text), e("money", "312.40 EUR", "Total price: 312.40 EUR, paid", label = "Price"))

    @Test fun aCarRentalHasItsRowsInOrder() {
        val c = MailCard.of(carEntries)
        assertEquals(listOf("Booking", "Pick-up", "Return", "Where", "Price"), c.rows.map { it.label })
        assertEquals(listOf("4400112233", "Sun 27 Dec 2026, 10:00", "Sun 3 Jan 2027, 09:00", "Flughafenallee 1, 12345 Exampletown", "312.40 EUR, paid"), c.rows.map { it.value })
        assertEquals("Copy booking number", c.copyLabel); assertEquals("4400112233", c.copy)
        assertEquals("Flughafenallee 1, 12345 Exampletown", c.map); assertEquals("+49 30 5550100", c.call)
    }

    @Test fun theTimeThatDiffersGetsItsNoteOnTheRow() {
        val r = MailCard.of(carEntries).rows.first { it.label == "Pick-up" }
        assertEquals("The text of the mail says 11:00. The booking details sent with it say 10:00, which Caboose uses.", r.note)
        assertEquals("", MailCard.of(carEntries).rows.first { it.label == "Return" }.note)
    }

    @Test fun aHotelAddsTheCancellationDay() {
        val stay = Leg(Leg.STAY, name = "Hotel Example", booking = "HX-5521-88", from = Spot("Hotel Example", address = "Beispielweg 5, 54321 Sampletown"), end = "2027-01-10T11:00", data = true)
        val c = MailCard.of(listOf(e(Leg.KIND, "2027-01-08T15:00", "Check-in: Fri 8 Jan 2027, from 15:00", plan = stay.text), e("deadline", "2027-01-06T18:00", "Free cancellation until 6 January 2027, 18:00", label = "Free cancellation")))
        assertEquals(listOf("Booking", "Check-in", "Check-out", "Where", "Free cancellation until"), c.rows.map { it.label })
        assertEquals("Wed 6 Jan 2027, 18:00", c.rows.last().value)
    }

    @Test fun otherFoldersShowTheirEntries() {
        val c = MailCard.of(listOf(e("money", "89.00 EUR", "Amount due 89.00 EUR", label = "Amount"), e("deadline", "2027-01-11", "Pay by 11 January 2027", label = "Pay by"), e("number", "RE-2201", "Reference RE-2201", label = "Reference")))
        assertEquals(listOf("Amount" to "89.00 EUR", "Pay by" to "Mon 11 Jan 2027", "Reference" to "RE-2201"), c.rows.map { it.label to it.value })
        assertEquals("Copy reference", c.copyLabel)
    }

    @Test fun nothingTakenMeansNoCard() {
        assertTrue(MailCard.of(emptyList()).empty)
        assertTrue(MailCard.of(listOf(e("money", "9.00 EUR", "x").copy(fix = FolderEntry.GONE))).empty)
    }

    @Test fun atMostSixRows() = assertEquals(6, MailCard.of((1..9).map { e("number", "A$it", "q", label = "N$it") }).rows.size)
}
