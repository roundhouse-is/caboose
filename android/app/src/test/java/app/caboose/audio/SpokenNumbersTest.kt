package app.caboose.audio

import java.math.BigDecimal
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** The forms are told apart here. The words come from the phone, so marks stand in for them: <1.6> for a number, y1962 for a year. */
class SpokenNumbersTest {
    private class Marks(tag: String) : NumberWords {
        override val locale: Locale = Locale.forLanguageTag(tag)
        override val point = "point"
        override fun cardinal(n: BigDecimal) = "<${n.toPlainString()}>"
        override fun year(n: Int) = "y$n"
        override fun ordinal(n: Int) = "nth$n"
        override fun currency(sign: String, n: BigDecimal) = if (sign == "$") "dollars" else "euros"
        override fun unit(symbol: String, n: BigDecimal) = "u($symbol)"
        override val large = listOf("thousand", "million")
    }
    private val en = Marks("en-US"); private val de = Marks("de-DE"); private val fr = Marks("fr-FR")
    private fun check(w: NumberWords?, vararg pairs: Pair<String, String>) = pairs.forEach { (a, b) -> assertEquals(b, SpokenNumbers.of(a, w)) }

    @Test fun eachFormIsReadForWhatItIs() = check(en,
        "1.6 million, 694,000 and 12,345,678." to "<1.6> million, <694000> and <12345678>.",
        "42 of 250 and 100." to "<42> of <250> and <100>.", "In 1962 and 2005." to "In y1962 and y2005.", "The 1980s, the 90s, the 21st." to "The y1980s, the <90>s, the nth21.",
        "At 7:40, 8:00, 9:05 and 0:00." to "At <7> <40>, <8>, <9> <0> <5> and <0> <0> <0>.", "It was 3:2 in 16:9." to "It was <3> <2> in <16> <9>.",
        "$2.50, $5, \u20AC1,250, $1.6 million and 3 \u20AC." to "<2> dollars <50>, <5> dollars, <1250> euros, <1.6> million dollars and <3> euros.", "$2.05 now" to "<2> dollars <0> <5> now",
        "12.5%, 42 km, 16GB, -5 \u00B0C." to "<12.5> u(%), <42> u(km), <16> u(GB), <-5> u(\u00B0C).",
        "10-15 or 1939\u20131945, 10-15 cm" to "<10> \u2013 <15> or y1939 \u2013 y1945, <10> \u2013 <15> u(cm)",
        "On 2026-12-05 or 12/05/2026" to "On nth5 December y2026 or <12>, <5>, y2026")

    @Test fun whatIsNotAnAmountIsReadDigitByDigit() = check(en,
        "Code 0042." to "Code <0> <0> <4> <2>.", "Order 48217933." to "Order <4> <8> <2>, <1> <7> <9>, <3> <3>.",
        "Call 030 1234567 or +49 170 5551234." to "Call <0> <3> <0>, <1> <2> <3>, <4> <5> <6> <7> or +<4> <9>, <1> <7> <0>, <5> <5> <5>, <1> <2> <3> <4>.",
        "An RTX4090 at 1080p" to "An RTX <4> <0> <9> <0> at <1> <0> <8> <0> p", "Version 1.2.3" to "Version <1> point <2> point <3>")

    @Test fun whatIsHeardRightOrIsNoNumberStays() {
        for (t in listOf("1. Pack 3 cats and 2 dogs.", "12. Go.", "It ran 24/7.", "MP3, H2O, B12 and covid-19", "a1962@example.org, a_2024.txt", "No numbers.", "Half is 1/2.")) check(en, t to t)
    }
    @Test fun theMarksFollowTheLanguage() {
        check(de, "1.600 und 1,6 und 1.6" to "<1600> und <1.6> und <1.6>", "am 12. Dezember, 42 Leute" to "am 12. Dezember, <42> Leute", "am 12.05.2026 um 7:40 Uhr" to "am nth12 Mai y2026 um <7> Uhr <40>", "1.234,50" to "<1234.50>")
        check(en, "1,600 and 1.600 and 1,6" to "<1600> and <1.600> and <1.6>")
        check(fr, "694 000 et 1,6" to "<694000> et <1.6>"); check(en, "694 000 or 12 345" to "<694000> or <12> <345>")
    }
    @Test fun withoutALanguageOnlyLongRunsChangeAndKeepTheirDigits() = check(null, "1962, 694000, 1.6 and 250" to "1 9 6 2, 6 9 4, 0 0 0, 1.6 and 250")

    @Test fun anAnswerInPiecesKnowsItsLanguageFromAllOfIt() = runBlocking {
        val asked = mutableListOf<String>()
        val s = Speakable.Stream("How old is it?") { t -> asked += t; en.takeIf { t.length > 30 } }
        assertEquals("It is old.", s.of("It is **old**. ")); assertEquals(0, asked.size)
        assertEquals("Built in y1962.", s.of("Built in 1962.")); assertEquals("Not y1963.", s.of("Not 1963."))
        assertEquals(1, asked.size); assertTrue(asked[0].startsWith("How old is it?"))
    }
    @Test fun aListKeepsItsNumbersAndATableItsRows() = assertEquals("1. Go at <7> <40>.\nMonday, <9> <0> <5>, y1962.", Speakable.of("1. Go at **7:40**\n\n| Monday | 9:05 | 1962 |\n", en).replace("| ", ""))
}
