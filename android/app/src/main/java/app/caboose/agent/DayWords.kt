package app.caboose.agent

import app.caboose.data.nfc
import app.caboose.folders.FolderDates
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * The day that the person named in words, against the day of a reminder: "tomorrow", "übermorgen", "next Monday", "in three days". Models get it
 * wrong at the end of a month and beside a weekend. Only English and German words count, and only when the message names one day. The iPhone app
 * does the same, and both read `day-words.json`.
 */
object DayWords {
    /** What the words can mean. More than one day where people do not agree, such as "next Monday" on a Friday. */
    class Said(val words: String, val days: List<LocalDate>)

    private val week = listOf("monday|montag", "tuesday|dienstag", "wednesday|mittwoch", "thursday|donnerstag", "friday|freitag", "saturday|samstag|sonnabend", "sunday|sonntag")
    private val numbers = listOf("one|a|an|einem|einer|ein|eine", "two|zwei", "three|drei", "four|vier", "five|fünf", "six|sechs", "seven|sieben", "eight|acht", "nine|neun", "ten|zehn")
    private val number = numbers.flatMapIndexed { i, l -> l.split('|').map { it to i + 1L } }.toMap() + mapOf("fourteen" to 14L, "vierzehn" to 14L)
    private const val B = "(?<![\\p{L}\\d'’-])"
    private const val E = "(?![\\p{L}\\d]|['’-]\\p{L})"
    private fun any(s: String) = Regex("$B(?:$s)$E", RegexOption.IGNORE_CASE)

    private val quoted = Regex("\"[^\"]*\"|„[^“”\"]*[“”\"]|“[^”]*”|«[^»]*»|»[^«]*«")
    private val asks = Regex("remind|erinner|reminder|sag mir|tell me|weck|wake", RegexOption.IGNORE_CASE)
    private val sentence = Regex("(?<=[!?\\n])\\s*|(?<=\\p{L}{2}\\.)\\s+")
    /** Words that make the day of the reminder another one than the day that is named, or more than one day. */
    private val open = any("(?:day|days|night|evening|morning|week|weeks|tag|tage|abend|woche|wochen) (?:before|vor|vorher|earlier|früher|after|nach|danach|später|later)|vorabend|vorher|davor|zuvor|beforehand|danach|" +
        "daily|weekly|täglich|wöchentlich|übernächste[nrsm]?|after next|next (?:month|year)|nächste[ns]? (?:monat|jahr)|(?:today|tomorrow|${week.joinToString("|")}) week|(?:a week|one week|fortnight) on|week (?:from|today|tomorrow)|ortszeit|utc|gmt")
    private val elsewhere = Regex("\\p{Lu}\\p{L}+ time$E|\\p{Lu}\\p{L}+er Zeit$E")
    private val ordinal = Regex("$B(?:am|den|dem|the|on)\\s+\\d{1,2}(?:\\.|st|nd|rd|th)(?![\\p{L}\\d])", RegexOption.IGNORE_CASE)
    private val inMonth = Regex("$B(?:in|im|of)\\s+(\\p{L}{3,})", RegexOption.IGNORE_CASE)
    /** In front of a day it names what the reminder is about, an end, or a day that comes again: "about Monday", "bis Freitag", "every Monday". */
    private const val ABOUT = "of|about|by|before|until|till|after|since|from|bis|vor|nach|ab|seit|vom|zum|über|not|nicht|every|each|jede[nmrs]?|last|past|letzte[nrsm]?|first|second|third|fourth|erste[nrsm]?|zweite[nrsm]?|dritte[nrsm]?|black|good|ash|easter|cyber|herrn?|frau"
    private val about = Regex("$B(?:$ABOUT)\\s+(?:the |dem |den |der )?$", RegexOption.IGNORE_CASE)
    /** What comes after it is told of the thing: "remind me that the bins go out on Monday". */
    private val clause = any("that|dass|because|weil")

    private const val PART = "(?:\\s*(?:morgen|früh|vormittag|mittag|nachmittag|abend|nacht))?"
    private val nextWeek = "next week|(?:in der |die )?(?:nächste[nr]?|kommende[nr]?) woche"
    private val restOfWeek = any(nextWeek)
    private val dayOf = Regex("$B(?:($nextWeek)\\s+(?:on |am )?)?(?:(this|coming|next|diese[nm]?|kommende[nm]?|nächste[nm]?)\\s+)?(${week.joinToString("|")})$PART(?:\\s+($nextWeek))?$E", RegexOption.IGNORE_CASE)
    private val inDays = Regex("${B}in\\s+(\\d{1,3}|${number.keys.joinToString("|")})\\s+(days?|tag(?:en)?|weeks?|wochen?)(?:['’]s? time)?$E", RegexOption.IGNORE_CASE)
    private val afterTomorrow = any("(?:the )?day after tomorrow|übermorgen")
    private val tomorrow = any("tomorrow|morgen")
    private val today = any("today|tonight|this (?:morning|afternoon|evening)|heute")
    /** "Heute Morgen", "am Morgen", "guten Morgen" and "every morning" name no day after this one. */
    private val noTomorrow = Regex("(?:$B(?:guten|goede|am|heute|gestern|diesen|den|der|dem|de|in|${week.joinToString("|")}))\\s+$", RegexOption.IGNORE_CASE)

    /** The one day that [text] names, said on [today], or null when it names none, several, or one that could be about something else. */
    fun of(text: String, today: LocalDate): Said? {
        val all = quoted.replace(text.nfc(), " ")
        // "Bins go out on Monday. Remind me." does not say when to remind.
        val parts = sentence.split(all); val here = parts.filter { asks.containsMatchIn(it) }.ifEmpty { parts }.joinToString(" ")
        if (FolderDates.find(all).isNotEmpty() || ordinal.containsMatchIn(all) || elsewhere.containsMatchIn(all) || inMonth.findAll(all).any { FolderDates.month(it.groupValues[1]) != null }) return null
        val out = ArrayList<Said>(); var left = here; var sure = true
        fun take(r: Regex, skip: (MatchResult, String) -> Boolean = { _, _ -> false }, days: (MatchResult) -> List<LocalDate>) {
            left = r.replace(left) { m ->
                val before = left.substring(0, m.range.first)
                if (skip(m, before)) return@replace m.value
                if (about.containsMatchIn(before) || clause.containsMatchIn(before)) sure = false
                out += Said(m.value.trim(), days(m)); " ".repeat(m.value.length)
            }
        }
        take(afterTomorrow) { listOf(today.plusDays(2)) }
        if (open.containsMatchIn(left)) return null
        take(inDays) { m ->
            val n = m.groupValues[1].lowercase().let { it.toLongOrNull() ?: number.getValue(it) }; val unit = m.groupValues[2].lowercase()
            // "In acht Tagen" is a week from now.
            if (unit.startsWith("w")) listOf(today.plusDays(7 * n)) else if (n == 8L && unit.startsWith("tag")) listOf(today.plusDays(7), today.plusDays(8)) else listOf(today.plusDays(n))
        }
        take(dayOf) { m ->
            val name = m.groupValues[3].lowercase(); val d = DayOfWeek.of(week.indexOfFirst { name in it.split('|') } + 1); val how = m.groupValues[2].lowercase()
            val soon = today.with(TemporalAdjusters.nextOrSame(d)); val coming = today.with(TemporalAdjusters.next(d))
            when {
                // A week begins on Monday or on Sunday.
                m.groupValues[1].isNotEmpty() || m.groupValues[4].isNotEmpty() -> listOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY).map { today.with(TemporalAdjusters.previousOrSame(it)).plusWeeks(1).with(TemporalAdjusters.nextOrSame(d)) }.distinct()
                how.startsWith("this") || how.startsWith("diese") -> listOf(soon)
                how == "next" || how.startsWith("nächst") -> listOf(coming, coming.plusWeeks(1))
                how.isNotEmpty() -> listOf(coming)
                else -> listOf(soon, coming).distinct()
            }
        }
        take(tomorrow, { m, before -> m.value.startsWith("morgen", true) && (noTomorrow.containsMatchIn(before) || before.isBlank() && left.drop(m.range.last + 1).trimStart().firstOrNull() in setOf(',', '!', '.') || before.isNotBlank() && m.value[0] == 'M') }) { listOf(today.plusDays(1)) }
        take(this.today) { listOf(today) }
        return out.singleOrNull()?.takeIf { sure && !restOfWeek.containsMatchIn(left) }
    }

    private val shown = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    /** The day that [text] names, when a reminder [at] is not on it. "Tonight at one" is the next date. */
    fun doubt(text: String, at: LocalDateTime, today: LocalDate): Said? =
        of(text, today)?.takeUnless { val day = at.toLocalDate(); day in it.days || at.hour < 5 && day.minusDays(1) in it.days }

    /** What the model is told when the call is for [day] and the words say another. */
    fun told(said: Said, day: LocalDate, today: LocalDate): String {
        return "Not set yet: the user wrote \"${said.words}\". Today is ${shown.format(today)}, so that is ${meant(said)}, and this call says ${shown.format(day)}. Call the tool again now with that day and the same time. " +
            "Keep $day only when the user asked for another day than the one they wrote, such as the day before it."
    }
    /** The day that [text] names, when a look at the calendar from [from] to [to] leaves it out. Up to noon of the next day it can be the night after. */
    fun missed(text: String, from: LocalDateTime, to: LocalDateTime, today: LocalDate): Said? = of(text, today)?.takeUnless { s ->
        s.days.any { d -> val next = d.plusDays(1); from < next.atStartOfDay() && to > d.atStartOfDay() || from.toLocalDate() == next && from.hour < 5 && to <= next.atTime(12, 0) }
    }
    fun toldRead(said: Said, from: LocalDateTime, to: LocalDateTime, today: LocalDate): String {
        val first = from.toLocalDate(); val last = to.minusNanos(1).toLocalDate()
        return "Not read yet: the user wrote \"${said.words}\". Today is ${shown.format(today)}, so that is ${meant(said)}, and this call reads ${shown.format(first)}${if (last > first) " to ${shown.format(last)}" else ""}. Call the tool again now for that day, with the same time if it has one. " +
            "Keep $first only when the user asked for another day than the one they wrote, such as the day before it."
    }
    private fun meant(said: Said) = said.days.joinToString(" or ") { "${shown.format(it)} ($it)" }
    /** The line on the card when the model stays with its day. */
    fun card(said: Said): String = "You wrote \"${said.words}\", which is ${said.days.joinToString(" or ") { shown.format(it) }}."
}
