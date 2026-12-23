package app.caboose.docs

import org.junit.Assert.assertEquals
import org.junit.Test

/** Table cells written in column order are put back into their rows by where they stand on the page. */
class PdfRowsTest {
    private fun run(text: String, left: Float, top: Float, right: Float, bottom: Float) =
        PdfRows.Run(text, listOf(PdfRows.Box(left, top, right, bottom)))

    @Test fun aTableKeepsItsRowsInLineOrder() {
        val runs = listOf(
            run("Harrowmere Hbf", 30f, 70f, 110f, 82f), run("Berlin Hbf", 30f, 96f, 100f, 108f),
            run("17.12.", 140f, 70f, 175f, 82f), run("18.12.", 140f, 96f, 175f, 108f),
            run("ab 23:17", 200f, 70f, 250f, 82f), run("an 00:31", 200f, 96f, 250f, 108f),
            run("14", 290f, 70f, 305f, 82f), run("5", 290f, 96f, 298f, 108f),
            run("ICE 592", 330f, 70f, 390f, 82f),
        )
        assertEquals("Harrowmere Hbf 17.12. ab 23:17 14 ICE 592\nBerlin Hbf 18.12. an 00:31 5", PdfRows.text(runs))
    }

    @Test fun ordinaryLinesStayAsTheyWere() {
        val runs = listOf(run("First line", 30f, 50f, 100f, 62f), run("Second line", 30f, 74f, 105f, 86f))
        assertEquals("First line\nSecond line", PdfRows.text(runs))
    }
}
