package app.caboose.scan

import org.junit.Assert.*
import org.junit.Test

class PaperPoorTest {
    private fun page(text: String, by: String, poor: Boolean = false) =
        PaperPage(text.lines().map { Piece(it, PaperPages.NOWHERE) }, listOf("code"), by.isNotEmpty(), if (poor) ReadQuality(10, 0f) else ReadQuality.NONE, by) { null }
    @Test fun aPoorPhonePageGivesNoWordsButKeepsItsCodes() {
        val shown = PaperRead.shown(listOf(page("yr er des", Reader.PHONE, poor = true), page("Summe", Reader.PHONE), page("Summe", Reader.SERVER)))
        assertEquals(listOf("", "Summe", "Summe"), shown.map { it.text }); assertEquals(listOf("code", "code", "code"), shown.map { it.codes.single() })
        assertTrue(shown[0].poor)
    }
}
