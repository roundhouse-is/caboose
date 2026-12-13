package app.caboose.audio

import android.content.Context
import android.icu.text.MeasureFormat
import android.icu.text.MessageFormat
import android.icu.text.PluralRules
import android.icu.util.Currency
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import android.os.Build
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import app.caboose.speech.PhoneVoice
import java.math.BigDecimal
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Number words from the phone's own language data. */
class IcuNumbers(override val locale: Locale) : NumberWords {
    private val u = ULocale.forLocale(locale)
    /** The spell-out rules themselves are not public, and a message may name one. A language without that rule uses its usual one. */
    private fun rule(name: String = "") = MessageFormat("{0,spellout${if (name.isEmpty()) "" else ",%spellout-$name"}}", u)
    private val usual = rule(); private val years = rule("numbering-year"); private val nths = rule("ordinal")
    private val german = locale.language == "de"
    private val nthsTo by lazy { rule("ordinal-n") }
    private val nthsAlone by lazy { rule("ordinal-r") }
    private fun MessageFormat.say(n: Number) = format(arrayOf<Any>(n)).replace("\u00AD", "")
    private val wide = MeasureFormat.getInstance(u, MeasureFormat.FormatWidth.WIDE)
    private fun form(n: BigDecimal) = PluralRules.forLocale(u).select(n.toDouble())

    override fun cardinal(n: BigDecimal): String {
        if (n.scale() <= 0) return usual.say(n.toLong())
        // The formatter drops the zeros at the end, and 1.50 has one.
        val short = n.stripTrailingZeros()
        val zeros = n.scale() - maxOf(short.scale(), 0)
        return usual.say(if (short.scale() > 0) short.toDouble() else short.toLong()) + (if (short.scale() > 0) "" else " $point") + (" " + usual.say(0L)).repeat(zeros)
    }
    /** From the way 1.5 is said. */
    override val point by lazy { usual.say(1.5).removePrefix(usual.say(1L)).removeSuffix(usual.say(5L)).trim() }
    /** A language the phone has no words for is answered in those of another one. */
    val knows get() = locale.language == "en" || usual.say(1234L).let { w -> w.none { it.isDigit() } && w != MessageFormat("{0,spellout}", ULocale.ENGLISH).say(1234L) && w != MessageFormat("{0,spellout}", ULocale.getDefault()).say(1234L).takeIf { locale.language != Locale.getDefault().language } }

    override fun year(n: Int) = years.say(n.toLong())
    override fun ordinal(n: Int) = nths.say(n.toLong()).takeIf { it != usual.say(n.toLong()) }
    override fun day(n: Int, before: String) = when {
        !german || before.lowercase() in setOf("der", "die", "das") -> ordinal(n)
        before.lowercase() in TO -> nthsTo.say(n.toLong())
        else -> nthsAlone.say(n.toLong())
    }
    override val to get() = when (locale.language) { "en" -> "to"; "de" -> "bis"; else -> null }
    override val large = listOf(1_000L, 1_000_000L, 1_000_000_000L, 1_000_000_000_000L).map { usual.say(it).substringAfterLast(' ') }

    /** The word that two currencies with one sign share: a "$" need not be a US one. */
    override fun currency(sign: String, n: BigDecimal): String? {
        fun name(code: String) = Currency.getInstance(code).getName(u, Currency.PLURAL_LONG_NAME, form(n), BooleanArray(1)).split(' ', '-')
        return when (sign) {
            "$" -> name("USD") to name("CAD"); "\u00A3" -> name("GBP") to name("EGP"); "\u20B9" -> name("INR") to name("PKR")
            "\u20AC" -> return name("EUR").joinToString(" ")
            else -> return null
        }.let { (a, b) -> a.firstOrNull { it in b } }
    }

    override fun unit(symbol: String, n: BigDecimal): String? = units[symbol]?.let { m ->
        // The name is what is left of "5 kilometers" without its number.
        wide.formatMeasures(Measure(n, m)).replace(Regex("[\\d.,\\s\u00A0\u202F\u2019]*\\d[\\d.,]*"), "").trim().ifEmpty { null }
    }

    companion object {
        /** The German words that are followed by "fünften" and not by "fünfter". */
        private val TO = setOf("am", "vom", "zum", "beim", "dem", "den", "des", "ab", "bis", "seit", "von", "nach", "vor")
        // Android 10 has no percent. The sign then stays behind the words of its number.
        private val units = (if (Build.VERSION.SDK_INT >= 30) mapOf("%" to MeasureUnit.PERCENT) else emptyMap()) + mapOf(
            "\u00B0C" to MeasureUnit.CELSIUS, "\u00B0F" to MeasureUnit.FAHRENHEIT,
            "km" to MeasureUnit.KILOMETER, "cm" to MeasureUnit.CENTIMETER, "mm" to MeasureUnit.MILLIMETER, "km\u00B2" to MeasureUnit.SQUARE_KILOMETER, "m\u00B2" to MeasureUnit.SQUARE_METER, "m\u00B3" to MeasureUnit.CUBIC_METER,
            "kg" to MeasureUnit.KILOGRAM, "mg" to MeasureUnit.MILLIGRAM, "ml" to MeasureUnit.MILLILITER, "km/h" to MeasureUnit.KILOMETER_PER_HOUR, "mph" to MeasureUnit.MILE_PER_HOUR,
            "h" to MeasureUnit.HOUR, "min" to MeasureUnit.MINUTE, "s" to MeasureUnit.SECOND,
            "KB" to MeasureUnit.KILOBYTE, "MB" to MeasureUnit.MEGABYTE, "GB" to MeasureUnit.GIGABYTE, "TB" to MeasureUnit.TERABYTE,
            "kW" to MeasureUnit.KILOWATT, "MW" to MeasureUnit.MEGAWATT, "GW" to MeasureUnit.GIGAWATT, "kWh" to MeasureUnit.KILOWATT_HOUR, "kHz" to MeasureUnit.KILOHERTZ, "MHz" to MeasureUnit.MEGAHERTZ, "GHz" to MeasureUnit.GIGAHERTZ)

        private const val SURE = 0.7f
        private const val LIKELY = 0.4f

        /** The words for the language of [text], or null when the phone cannot tell it well enough. */
        suspend fun of(ctx: Context, text: String): NumberWords? = language(ctx, text)?.let { of(it) }
        suspend fun of(language: Locale): NumberWords? = withContext(Dispatchers.IO) { runCatching { IcuNumbers(language).takeIf { it.knows } }.getOrNull() }

        /** The language of [answer]. Few words can be too few to tell, and then the [question] helps. */
        suspend fun language(ctx: Context, answer: String, question: String): Locale? = language(ctx, answer) ?: language(ctx, "$question $answer")

        /** The language of [text], or null when the phone cannot tell it well enough. Its own languages are only a hint. */
        suspend fun language(ctx: Context, text: String): Locale? = withContext(Dispatchers.IO) {
            runCatching {
                val found = ctx.getSystemService(TextClassificationManager::class.java).textClassifier.detectLanguage(TextLanguage.Request.Builder(text.take(2_000)).build())
                if (found.localeHypothesisCount == 0) return@runCatching null
                val best = found.getLocale(0); val sure = found.getConfidenceScore(best)
                // A few English words look like Arabic in Latin letters to it, which nobody writes to a model.
                if (best.script.isNotEmpty() && best.toLocale().script == "Latn") return@runCatching null
                val own = PhoneVoice.own().firstOrNull { it.language == best.language }
                // The region decides how numbers are written, and the phone's own is the best guess for its own language.
                if (sure >= SURE || (sure >= LIKELY && own != null)) own ?: best.toLocale() else null
            }.getOrNull()
        }
    }
}
