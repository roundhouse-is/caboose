package app.caboose.audio

import java.math.BigDecimal
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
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
        override fun day(n: Int, before: String) = if (before.isEmpty()) ordinal(n) else "nth$n($before)"
        override val to = if (tag.startsWith("en")) "to" else null
        override fun currency(sign: String, n: BigDecimal) = if (sign == "$") (if (n == BigDecimal.ONE) "dollar" else "dollars") else "euros"
        override fun unit(symbol: String, n: BigDecimal) = "u($symbol)"
        override val large = listOf("thousand", "million")
    }
    private val en = Marks("en-US")

    /** The cases of `spoken-numbers.json`, which the iPhone app runs too. */
    @Test fun eachFormIsReadForWhatItIs() {
        val rules = Json.parseToJsonElement(javaClass.getResource("/spoken-numbers.json")!!.readText()).jsonArray.map { it.jsonObject }
        assertEquals(39, rules.sumOf { it["cases"]!!.jsonArray.size })
        for (r in rules) for (c in r["cases"]!!.jsonArray) {
            val (written, said) = c.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(r["rule"]!!.jsonPrimitive.content, said, SpokenNumbers.of(written, r["language"]!!.jsonPrimitive.contentOrNull?.let(::Marks)))
        }
    }

    @Test fun anAnswerInPiecesKnowsItsLanguageFromAllOfIt() = runBlocking {
        val asked = mutableListOf<String>()
        val s = Speakable.Stream("How old is it?") { t -> asked += t; en.takeIf { t.length > 40 } }
        assertEquals("It is old.", s.of("It is **old**. ")); assertEquals(0, asked.size)
        assertEquals("Built in y1962.", s.of("Built in 1962.")); assertEquals("Not y1963.", s.of("Not 1963."))
        assertEquals(2, asked.size); assertTrue(asked[1].startsWith("How old is it?"))
    }
    @Test fun anAnswerInAnotherLanguageThanTheQuestionReadsItsOwnNumbers() = runBlocking {
        val s = Speakable.Stream("Was kostet die Fahrt nach Graz am Montag?") { t -> en.takeUnless { "Fahrt" in t } }
        assertEquals("Built in y1962.", s.of("Built in 1962."))
    }
    @Test fun aListKeepsItsNumbersAndATableItsRows() = assertEquals("1. Go at <7> <40>.\nMonday, <9> <0> <5>, y1962.", Speakable.of("1. Go at **7:40**\n\n| Monday | 9:05 | 1962 |\n", en).replace("| ", ""))
}
