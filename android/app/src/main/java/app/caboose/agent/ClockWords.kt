package app.caboose.agent

import app.caboose.data.nfc
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.abs

/**
 * A time that the person wrote as a half hour, against the time of the call that is to set it. "Halb acht" is 7:30, and models read it as 8:30.
 * A call that says another time goes back to the model once, before anybody is asked. The iPhone app does the same, and both read `clock-words.json`.
 */
object ClockWords {
    private const val HALF_DAY = 720
    /** The hours after the word that says half, by that word. */
    private val hours: Map<String, Map<String, Int>> = listOf(
        "halb" to "eins zwei drei vier fünf sechs sieben acht neun zehn elf zwölf", "dreiviertel" to "eins zwei drei vier fünf sechs sieben acht neun zehn elf zwölf",
        "half" to "een twee drie vier vijf zes zeven acht negen tien elf twaalf", "half" to "één",
        "halv" to "ett två tre fyra fem sex sju åtta nio tio elva tolv", "halv" to "et to tre fire fem seks syv otte ni ti elleve tolv", "halv" to "ett to tre fire fem seks sju åtte ni ti elleve tolv",
        "wpół do" to "pierwszej drugiej trzeciej czwartej piątej szóstej siódmej ósmej dziewiątej dziesiątej jedenastej dwunastej",
    ).groupBy({ it.first }) { (_, l) -> l.split(' ').mapIndexed { i, w -> w to i + 1 } }.mapValues { it.value.flatten().toMap() }
    private val english = "one two three four five six seven eight nine ten eleven twelve".split(' ').mapIndexed { i, w -> w to i + 1 }.toMap()
    private val half = Regex("(?<!\\p{L})(halb|half|halv|wpół do|dreiviertel)\\s+(\\p{L}+|\\d{1,2})(?![\\p{L}\\d:.]\\d|\\p{L})", RegexOption.IGNORE_CASE)
    private val clock = Regex("(?<![\\d:.])(\\d{1,2})(?:[:.](\\d{2})(?!\\d)|\\s?(?:uhr|h|am|pm|a\\.m|p\\.m|o'clock|uur)\\b)", RegexOption.IGNORE_CASE)
    /** Another time in words, or a span such as an hour before. */
    private val other = Regex("(?<!\\p{L})(?:(?:um|gegen|ab|bis|auf|vor|nach|und|oder|at|to|by|until|till|about|around|past|and|or|om|tegen|tot|naar|voor|na|en|of|kl\\.?|klokken|klockan|klokka|til|og|och|eller|o)\\s+(?:\\d{1,2}|" +
        (hours.values.flatMap { it.keys } + english.keys).distinct().joinToString("|") + ")|mittags?|mitternacht|noon|midday|midnight|middag|middernacht|midnatt|midnat|południe|północ|vor|vorher|before|earlier|voor|zeit|ortszeit|time|tijd|" +
        "\\p{L}*stunden?|\\p{L}*minuten?|hours?|minutes?|minuter|minutter|timmar?|timme|timer|godzin\\p{L}*|minut\\p{L}*)(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
    private val iso = Regex("^\\d{4}-\\d{2}-\\d{2}[T ](\\d{2}):(\\d{2})")

    /** The words of a half hour with the minutes after 12 o'clock that they can mean. */
    private class Said(val words: String, val at: List<Int>)

    private fun said(text: String): List<Said> = half.findAll(text.nfc()).mapNotNull { m ->
        val w = m.groupValues[1].lowercase(); val n = m.groupValues[2].lowercase(); val digit = n.toIntOrNull()?.takeIf { it in 1..12 }
        val coming = (hours.getValue(w)[n] ?: digit)?.let { it * 60 - if (w == "dreiviertel") 15 else 30 }
        // English begins the word as Dutch does. The hour tells them apart, and a digit does not.
        val began = if (w == "half") (english[n] ?: digit)?.let { it * 60 + 30 } else null
        listOfNotNull(coming, began).map { it % HALF_DAY }.ifEmpty { null }?.let { Said(m.value, it) }
    }.toList()

    /** The first time of day in the arguments of a call, in minutes, or null. */
    fun at(args: JsonObject): Int? {
        (args["hour_n"] as? JsonPrimitive)?.intOrNull?.let { h -> return h * 60 + ((args["minute_n"] as? JsonPrimitive)?.intOrNull ?: 0) }
        fun first(e: JsonElement): Int? = when (e) {
            is JsonPrimitive -> if (e.isString) e.contentOrNull?.let { iso.find(it) }?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() } else null
            is JsonArray -> e.firstNotNullOfOrNull(::first)
            is JsonObject -> e.values.firstNotNullOfOrNull(::first)
        }
        return first(args)
    }

    private fun shown(m: Int) = "%02d:%02d".format(m / 60, m % 60)
    /** [m] in the morning or in the evening, whichever is nearer to [at]. */
    private fun near(m: Int, at: Int) = listOf(m, m + HALF_DAY).minBy { x -> abs(x - at).let { minOf(it, 2 * HALF_DAY - it) } }

    /** What the model is told when the person wrote [text] and the call says [at], or null when nothing speaks against it. */
    fun doubt(text: String, at: Int): String? {
        val l = said(text); val half = at % HALF_DAY
        if (l.isEmpty() || l.any { half in it.at }) return null
        // With another time in the message, nobody but the person knows which of the two is for the call. Models that were right took the wrong one when told.
        if (clock.containsMatchIn(text) || other.containsMatchIn(text.nfc())) return null
        val s = l.first(); val call = shown(at); val meant = s.at.joinToString(" or ") { shown(near(it, at)) }
        return "Not set yet: the user wrote \"${s.words}\". On a clock that is $meant, and this call says $call. Call the tool again now with $meant. " +
            "Keep $call only when the user asked for another time than the one they wrote, such as an hour after it."
    }
}
