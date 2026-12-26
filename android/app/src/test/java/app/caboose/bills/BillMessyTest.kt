package app.caboose.bills

import app.caboose.scan.Amounts
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** Layouts that PDFs and photos bring, beyond the shared bills. All names are invented, the accounts are the examples of the standards. */
class BillMessyTest {
    private val today = LocalDate.of(2026, 12, 14)
    private fun read(vararg pages: String) = BillRead.read(pages.map { it.trimIndent() }, emptyList(), today)

    @Test fun `labels in one column and values in the next`() {
        val b = read("""
            Rechnungsnummer: 5001
            Rechnungsdatum: 01.12.2026
            Zu zahlen: 1.234,50 €
            Zahlungsempfänger
            IBAN
            BIC
            Druckerei Muster GmbH
            DE71 1102 2033 0123 4567 89
            COBADEFFXXX""")
        assertEquals("Druckerei Muster GmbH", b.payee); assertEquals("DE71110220330123456789", b.account); assertEquals("1234.50", b.amount); assertEquals("5001", b.reference)
    }

    @Test fun `an account over two lines and with a bank code behind it`() {
        assertEquals("DE71110220330123456789", read("Summe 10,00 EUR\nIBAN DE71 1102 2033\n0123 4567 89 BIC COBADEFFXXX").account)
        assertEquals("DE71110220330123456789", read("Summe 10,00 EUR\nIBAN DE71 1102 2033 0123 4567 89 BIC COBADEFFXXX").account)
    }

    @Test fun `the time without a discount counts`() {
        val b = read("Rechnungsdatum: 01.12.2026\nGesamtbetrag 100,00 €\nZahlbar innerhalb von 10 Tagen mit 2 % Skonto oder 30 Tagen netto.\nIBAN DE71 1102 2033 0123 4567 89")
        assertEquals("2026-12-31", b.due); assertEquals(Mark.counted, b.marks.due)
    }

    @Test fun `the time for an objection is not the time to pay`() {
        val b = read("Bescheid-Nr. 88-1\nDatum: 01.12.2026\nGesamtbetrag 100,00 €\nFällig am 20.12.2026\nSie können innerhalb von vier Wochen Widerspruch einlegen.\nIBAN DE71 1102 2033 0123 4567 89")
        assertEquals("2026-12-20", b.due)
        assertNull(read("Datum: 01.12.2026\nGesamtbetrag 100,00 €\nSie können innerhalb von vier Wochen Widerspruch einlegen.\nIBAN DE71 1102 2033 0123 4567 89").due)
    }

    @Test fun `the payer on a slip is not the payee`() =
        assertEquals("Muster Versicherung AG", read("Angaben zum Zahlungsempfänger\nMuster Versicherung AG\nIBAN\nDE71 1102 2033 0123 4567 89\nBetrag 12,00 EUR\nKontoinhaber/Zahler: Erika Muster").payee)

    @Test fun `a day and month in either order is not read`() {
        assertEquals(emptyList<LocalDate>(), BillCheck.dates("Due 04/05/2026"))
        assertEquals(listOf(LocalDate.of(2026, 5, 24)), BillCheck.dates("Due 24/05/2026"))
        assertEquals(emptyList<LocalDate>(), BillCheck.dates("31.02.2026"))
        assertEquals(listOf("2027-01-10", "2027-08-01", "2027-01-03", "2026-12-04").map(LocalDate::parse), BillCheck.dates("À payer avant le 10 janvier 2027, puis le 1er août 2027, 3 de enero de 2027, 4 dicembre 2026"))
        assertEquals(LocalDate.of(2026, 12, 10), BillCheck.dates("Rechnung 12 Positionen 2026, 3 Marken 2026-12-10").first())
    }

    @Test fun `days, percents and numbers are no amounts`() {
        assertEquals(listOf("1949.75"), Amounts.of("CHF 1'949.75").map { it.text })
        assertEquals(listOf("84.00"), Amounts.of("84,- €").map { it.text })
        assertEquals(emptyList<String>(), Amounts.of("am 28.12.2026, 19,00 % und am 10.12. um 14 Uhr, Version 2.10.3").map { it.text })
        assertEquals(listOf("240.00"), Amounts.of("240 Euro").map { it.text })
    }

    @Test fun `two totals that differ have to be compared`() = assertEquals(Mark.compare, read("Gesamtbetrag 100,00 €\nGesamtbetrag 110,00 €\nIBAN DE71 1102 2033 0123 4567 89").marks.amount)

    @Test fun `a tax number and the words behind it are no misread account`() =
        assertEquals(emptyList<String>(), read("USt-IdNr. DE123456789 HRB 12345 Musterstadt\nSumme 10,00 EUR\nIBAN DE71 1102 2033 0123 4567 89").wrong)

    @Test fun `a missing digit is seen and nothing is filled in`() {
        val b = read("Gesamtbetrag 10,00 €\nIBAN: DE71 1102 2033 0123 4567 8")
        assertNull(b.account); assertEquals(listOf("DE7111022033012345678"), b.wrong)
    }

    @Test fun `a code for a part of the bill is no contradiction`() {
        val code = BillCode.make("Kasse", "DE71110220330123456789", "40.00", "EUR", null)!!
        val page = "Gesamtbetrag 160,00 €\n1. Rate 40,00 €\nIBAN DE71 1102 2033 0123 4567 89"
        assertEquals(emptyList<Differ>(), BillRead.read(listOf(page), listOf(Found(1, code)), today).differs)
    }

    @Test fun `a model fills only the gaps`() {
        val page = "Offener Posten 240 Euro\nÜberweisen an Beispiel Seminare, DE89 3704 0044 0532 0130 00"
        val b = read(page); assertEquals("Beispiel Seminare", b.payee); assertNull(b.amount); assertTrue(BillAnswer.useful(b))
        val f = BillAnswer.fill(b, page, BillAnswer.fields("Sure: {\"payee\":\"Somebody else\",\"amount\":\"240 Euro\",\"reference\":\"X1\",\"iban\":\"DE71110220330123456789\"}"), today)
        assertEquals("Beispiel Seminare", f.payee); assertEquals("240.00", f.amount); assertEquals("EUR", f.currency); assertEquals(Mark.compare, f.marks.amount); assertNull(f.reference); assertEquals("DE89370400440532013000", f.account)
    }
}
