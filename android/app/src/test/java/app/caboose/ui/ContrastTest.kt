package app.caboose.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

/** The colours of the theme, measured on every ground that text stands on. The numbers are those of WCAG 2.2, 1.4.3 and 1.4.11. */
class ContrastTest {
    private fun lum(c: Color): Double {
        fun f(v: Float) = if (v <= 0.04045f) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        return 0.2126 * f(c.red) + 0.7152 * f(c.green) + 0.0722 * f(c.blue)
    }
    private fun ratio(a: Color, b: Color): Double {
        assertEquals("a colour that lets something through has no fixed contrast", 2f, a.alpha + b.alpha, 0f)
        return (maxOf(lum(a), lum(b)) + 0.05) / (minOf(lum(a), lum(b)) + 0.05)
    }

    private fun CabooseColors.grounds() = mapOf("bg" to bg, "surface" to surface, "surface2" to surface2, "amberBg" to amberBg, "redBg" to redBg, "greenBg" to greenBg)
    private fun tooWeak(least: Double, pairs: CabooseColors.() -> Map<String, Pair<Color, Color>>) =
        listOf("dark" to DarkC, "light" to LightC).flatMap { (t, c) -> c.pairs().mapNotNull { (n, p) -> ratio(p.first, p.second).takeIf { it < least }?.let { "$t $n %.2f".format(it) } } }
    private fun CabooseColors.onAll(vararg inks: Pair<String, Color>) = inks.flatMap { (n, i) -> grounds().map { (g, b) -> "$n on $g" to (i to b) } }.toMap()

    @Test fun textIsReadOnEveryGround() = assertEquals(emptyList<String>(), tooWeak(4.5) { onAll("text" to text, "text2" to text2, "text3" to text3, "accentText" to accentText, "amberText" to amberText) })
    @Test fun textIsReadOnAFill() = assertEquals(emptyList<String>(), tooWeak(4.5) { mapOf("onAccent on accentFill" to (onAccent to accentFill), "onInv on inv" to (onInv to inv), "bg on text" to (bg to text), "text3 on off" to (text3 to surface2)) })
    @Test fun marksAndEdgesAreSeenOnEveryGround() = assertEquals(emptyList<String>(), tooWeak(3.0) { onAll("accent" to accent, "amber" to amber, "green" to green, "edge" to edge) + mapOf("fill on bg" to (accentFill to bg), "fill on surface" to (accentFill to surface)) })
    /** A card is told from the page by its line, which is only a hint beside the words in it. The dark line is no fainter than the light one. */
    @Test fun theCardLineIsAsSeenInDarkAsInLight() {
        fun hint(t: CabooseColors) = ratio(t.line, t.surface)
        assertTrue("dark %.2f, light %.2f".format(hint(DarkC), hint(LightC)), hint(DarkC) >= hint(LightC))
    }
    /** A chip of an answer at rest, copied and held, see docs/design/tap-to-copy.md. */
    @Test fun chipsAreReadAndSeen() {
        assertEquals(emptyList<String>(), tooWeak(4.5) { mapOf("chip" to (text to surface2), "copied" to (text to greenBg), "held" to (text to redBg)) })
        assertEquals(emptyList<String>(), tooWeak(3.0) { mapOf("edge on chip" to (edge to surface2), "edge on bg" to (edge to bg), "edge on surface" to (edge to surface), "copied edge" to (green to greenBg), "held edge" to (accent to redBg)) })
    }
    /** Live is always dark, on a ground of its own. */
    @Test fun liveIsReadToo() = DarkC.run {
        for (c in listOf(text, text2, text3, accentText, amberText)) assertTrue("$c", ratio(c, Coal950) >= 4.5)
        for (c in listOf(accent, amber, green, edge)) assertTrue("$c", ratio(c, Coal950) >= 3.0)
    }
    /** A change in a folder's receipt: the old value in red text and the new one in green text, on the card and on the page. */
    @Test fun theBeforeAndAfterOfAChangeAreRead() = assertEquals(emptyList<String>(), tooWeak(4.5) {
        mapOf("after on card" to (green to surface), "after on page" to (green to bg), "before on card" to (accentText to surface))
    })
    /** The lamp beside a folder's status line is a mark, so it is seen beside the words on every ground. */
    @Test fun theReadLampIsSeenOnEveryGround() = assertEquals(emptyList<String>(), tooWeak(3.0) { onAll("amber lamp" to amber, "green lamp" to green) })
    /** The mail page: labels and values on the card and the page, the sentence marked on amber, and the lamp of the note on the card. */
    @Test fun theMailPageIsRead() = assertEquals(emptyList<String>(), tooWeak(4.5) {
        mapOf("label on card" to (text2 to surface), "value on card" to (text to surface), "label on page" to (text2 to bg), "marked sentence" to (text to amberBg), "marked label" to (text2 to amberBg), "compare mark" to (amberText to surface))
    } + tooWeak(3.0) { mapOf("note lamp" to (amber to surface)) })
    @Test fun theMeasureIsRight() {
        assertEquals(21.0, ratio(Color.Black, Color.White), 0.01)
        assertEquals(4.54, ratio(Color(0xFF767676), Color.White), 0.01)
    }
}
