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
 * A time that the person said in words, against the time of the call that is to set it. "Halb acht" is 7:30, and models read it as 8:30. In
 * English also the minutes before and after the hour: "twenty to seven" is 6:40, and models read it as 7:40. A call that says another time goes back to the model once, before anybody is asked. The iPhone app does the same, and both read `clock-words.json`.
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
    private val minutes = mapOf("five" to 5, "ten" to 10, "quarter" to 15, "twenty" to 20, "twenty-five" to 25, "half" to 30)
    /** What stands before the time tells "at ten to twelve" from the hours from ten to twelve. In digits only what is no hour is taken before "to". */
    private val beside = Regex("(?<!\\p{L})(at |by |about |around |for )?(five|ten|(?:a )?quarter|twenty(?:[ -]five)?|half|[12]?[05])(?:\\s+minutes?)?\\s+(past|after|to|till|before|of)\\s+(${english.keys.joinToString("|")}|\\d{1,2})(?![\\p{L}\\d]|[:.]\\d)", RegexOption.IGNORE_CASE)
    private val clock = Regex("(?<![\\d:.])(\\d{1,2})(?:[:.](\\d{2})(?!\\d)|\\s?(?:uhr|h|am|pm|a\\.m|p\\.m|o'clock|uur)\\b)", RegexOption.IGNORE_CASE)
    /** Another time in words, or a span such as an hour before. */
    private val other = Regex("(?<!\\p{L})(?:(?:um|gegen|ab|bis|auf|vor|nach|und|oder|at|to|by|until|till|about|around|past|and|or|om|tegen|tot|naar|voor|na|en|of|kl\\.?|klokken|klockan|klokka|til|og|och|eller|o)\\s+(?:\\d{1,2}|" +
        (hours.values.flatMap { it.keys } + english.keys).distinct().joinToString("|") + ")|mittags?|mitternacht|noon|midday|midnight|middag|middernacht|midnatt|midnat|południe|północ|vor|vorher|before|earlier|voor|zeit|ortszeit|time|tijd|" +
        "\\p{L}*stunden?|\\p{L}*minuten?|hours?|minutes?|minuter|minutter|timmar?|timme|timer|godzin\\p{L}*|minut\\p{L}*)(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
    private val iso = Regex("^\\d{4}-\\d{2}-\\d{2}[T ](\\d{2}):(\\d{2})")

    /** The words of a time with the minutes after 12 o'clock that they can mean, and [also] those of an hour that they can begin with. Such words can
     * count things too, "ten to twelve eggs", so they are held only against a call in the [hour] they name. */
    private class Said(val words: String, val at: List<Int>, val also: Int? = null, val hour: Int = 0)

    private fun besides(text: String): List<Said> = beside.findAll(text).mapNotNull { m ->
        val (at, w, way, h) = m.destructured; val word = w.lowercase().removePrefix("a ").replace(' ', '-')
        val n = minutes[word] ?: word.toIntOrNull()?.takeIf { it in 5..25 } ?: return@mapNotNull null
        val hour = (english[h.lowercase()] ?: h.toInt().takeIf { it in 1..12 } ?: return@mapNotNull null) * 60
        val after = way.lowercase() in setOf("past", "after"); val digits = word[0].isDigit()
        if (way.equals("of", true) && word != "quarter" || !after && digits && n <= 12 && at.lowercase() !in setOf("at ", "by ", "about ", "around ")) return@mapNotNull null
        Said(m.value.removePrefix(at).trim(), listOf((hour + if (after) n else -n).mod(HALF_DAY)), if (after || at.isNotEmpty() || n > 12 || n >= hour / 60 || "minute" in m.value.lowercase()) null else n * 60, hour / 60 % 12)
    }.toList()

    private fun said(text: String, dutch: Boolean): List<Said> = half.findAll(text.nfc()).mapNotNull { m ->
        val w = m.groupValues[1].lowercase(); val n = m.groupValues[2].lowercase(); val digit = n.toIntOrNull()?.takeIf { it in 1..12 }
        val coming = (hours.getValue(w)[n] ?: digit?.takeIf { w != "half" || dutch })?.let { it * 60 - if (w == "dreiviertel") 15 else 30 }
        // English begins the word as Dutch does. Written numbers tell them apart; digits follow the message language (English by default).
        val began = if (w == "half") (english[n] ?: digit?.takeIf { !dutch })?.let { it * 60 + 30 } else null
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
    fun doubt(text: String, at: Int, language: String? = null): String? {
        val dutch = language?.lowercase()?.let { it == "nl" || it.startsWith("nl-") || it.startsWith("nl_") } == true
        val here = text.nfc(); val beside = besides(here); val l = said(text, dutch) + beside; val now = at % HALF_DAY
        if (l.isEmpty() || l.any { now in it.at || now == it.also || it.also != null && now / 60 != it.hour }) return null
        val rest = this.beside.replace(here) { m -> if (besides(m.value).isEmpty()) m.value else " " }
        // With another time in the message, nobody but the person knows which of the two is for the call. Models that were right took the wrong one when told.
        if (clock.containsMatchIn(rest) || other.containsMatchIn(rest)) return null
        val s = l.first(); val call = shown(at); val meant = s.at.joinToString(" or ") { shown(near(it, at)) }
        return "Not set yet: the user wrote \"${s.words}\". On a clock that is $meant, and this call says $call. Call the tool again now with $meant. " +
            "Keep $call only when the user asked for another time than the one they wrote, such as an hour after it."
    }
}
