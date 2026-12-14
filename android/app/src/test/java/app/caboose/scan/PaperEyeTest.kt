package app.caboose.scan

import app.caboose.bills.BillCode
import org.junit.Assert.*
import org.junit.Test

class PaperEyeTest {
    private val epc = BillCode.make("Musterstrom GmbH", "DE71110220330123456789", "84.30", "EUR", "RF18539007547034")!!

    /** A page with the code of [text] at [x], [y], each module [size] points wide. */
    private fun page(size: Int, w: Int, h: Int, vararg codes: Triple<String, Int, Int>): Grey {
        val g = Grey(w, h, ByteArray(w * h) { -1 })
        codes.forEach { (t, x, y) -> val m = CodeEye.draw(t); for (j in 0 until m.height * size) for (i in 0 until m.width * size) if (m[i / size, j / size]) g.at[(y + j) * w + x + i] = 0 }
        return g
    }
    /** Darker to one side, as with a hand over the paper. */
    private fun shade(g: Grey) = Grey(g.width, g.height, ByteArray(g.at.size) { i -> ((g.at[i].toInt() and 255) * (100 - 45 * (i % g.width) / g.width) / 100).toByte() })

    @Test fun `a drawn code reads back the same`() = assertEquals(listOf(epc), CodeEye.find(page(6, 800, 800, Triple(epc, 60, 60))))

    @Test fun `a small turned code on a large page in bad light is found`() =
        assertEquals(listOf(epc), CodeEye.find(shade(PageLight.turn(page(5, 1800, 2400, Triple(epc, 900, 1500)), 3.5))))

    @Test fun `all codes of a page are found`() {
        val other = epc.replace("84.30", "41.00")
        assertEquals(setOf(epc, other), CodeEye.find(page(5, 1500, 1200, Triple(epc, 80, 300), Triple(other, 800, 300))).toSet())
    }

    @Test fun `a page without a code has none`() = assertEquals(emptyList<String>(), CodeEye.find(page(1, 600, 600)))

    @Test fun `a leaning page is made level and a shadow goes`() {
        val g = Grey(1200, 1600, ByteArray(1200 * 1600) { i -> val x = i % 1200; val y = i / 1200; if (x in 150..1050 && y in 200..1400 && y % 40 < 12 && x % 9 < 6) 0 else -1 })
        val bent = shade(PageLight.turn(g, 2.5))
        val clean = PageLight.clean(bent)
        assertEquals(0.0, PageLight.lean(clean), 0.26)
        assertTrue("the shaded side is white again", (clean.at[100 * 1200 + 1150].toInt() and 255) > 235)
    }

    @Test fun `an amount at the right edge belongs to the words beside it`() {
        fun p(t: String, l: Double, top: Double, r: Double) = Piece(t, Spot(l.toFloat(), top.toFloat(), r.toFloat(), (top + .02).toFloat()))
        val lines = PageLines.of(listOf(p("Netto", .1, .30, .2), p("Gesamtbetrag", .1, .34, .3), p("165,50 €", .8, .302, .9), p("196,95 €", .8, .337, .9)))
        assertEquals(listOf("Netto 165,50 €", "Gesamtbetrag 196,95 €"), lines.map { it.text })
        assertEquals(Spot(.1f, .30f, .9f, .322f), lines[0].spot)
    }
}
