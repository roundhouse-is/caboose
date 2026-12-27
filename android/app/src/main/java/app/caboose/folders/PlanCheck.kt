package app.caboose.folders

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Holds a booking that a model read against its mail. The day, the time, the number and the places have to stand there. The rest is left out when it does not. */
object PlanCheck {
    private const val LONGEST = 20 * 60L

    /** [e] with its checked [Leg]. [at] is where its sentence stands in [text], and [sent] the day of the mail. [fixedDay] is a day already settled from the folder's known days. */
    fun of(e: FolderEntry, text: String, at: IntRange, sent: LocalDate, said: Boolean = false, fixedDay: LocalDate? = null): FolderEntry {
        val l = Leg.raw(e) ?: return e.copy(doubt = FolderEntry.COMPARE)
        fun doubtful() = e.copy(doubt = FolderEntry.COMPARE)
        val day = FolderCheck.date(e.value) ?: return doubtful(); val time = FolderCheck.time(e.value)
        // A boarding pass often has only the time of boarding, which a model takes for the departure.
        if (l.moves && time != null && !departs(text, time) && (l.boards == "$time" || boards(text, time)))
            return of(e.copy(value = "$day", plan = l.copy(boards = "$time").text), text, at, sent, said, fixedDay)
        val small = Regex("\\s+").replace(text, " ")
        fun stands(s: String) = s.isNotEmpty() && small.contains(Regex("\\s+").replace(s, " "), true)
        /** Longer ones are found by themselves. A short one could be anything, so it has to be in the sentence or follow its name, like "Terminal 1" or "T1". */
        val near = FolderCheck.around(text, at, 3)
        fun found(s: String) = s.isNotEmpty() && if (s.length > 2) FolderCheck.has(text, s) else FolderCheck.has(e.quote, s) || Regex("(?<!\\p{L})(?:\\p{L}{4,}[ .:]{1,3}|\\p{Lu})${Regex.escape(s)}(?![\\p{L}\\p{N}])").containsMatchIn(near)
        fun kept(s: String) = if (found(s)) s else ""
        /** A pass prints it in capitals. */
        fun printed(s: String) = kept(s).ifEmpty { if (s.length > 2 && FolderCheck.has(text.uppercase(), s.uppercase())) s else "" }
        fun spot(s: Spot) = s.copy(terminal = printed(s.terminal), gate = printed(s.gate), address = if (stands(s.address)) s.address else "", phone = if (FolderCheck.has(text, s.phone)) s.phone else "", hours = if (stands(s.hours)) s.hours else "")
        fun there(s: Spot) = !s.known || (if (s.code.isNotEmpty()) FolderCheck.has(text, s.code) || stands(s.name) else s.name.isEmpty() || stands(s.name))
        val right = named(day, e.quote, text, at, sent, said, fixedDay) && (time == null || FolderCheck.clock(e.quote, time)) &&
            (l.number.isEmpty() || Leg.plain(small).contains(Leg.plain(l.number))) && there(l.from) && there(l.to) && (l.name.isEmpty() || stands(l.name)) &&
            (time == null || Zones.real(day.atTime(time), l.from.zone))
        if (!right) return doubtful()
        val end = end(l, day, time, text, at, sent) ?: return doubtful()
        val endTime = endClock(l.end)
        val rows = tableRows(l, text)
        // The words are those of a timetable. In the mail of a rental or a room "an" and "ab" stand beside any time: "Abholung an der Station um 10:00".
        var startBad = l.moves && time != null && wrongRole(text, time, Role.DEPART)
        var endBad = l.moves && endTime != null && wrongRole(text, endTime, Role.ARRIVE)
        if (rows != null) {
            val dep = rowTime(rows.fromLine, Role.DEPART)
            val arr = rowTime(rows.toLine, Role.ARRIVE)
            val fromDates = FolderDates.find(rows.fromLine)
            val toDates = FolderDates.find(rows.toLine)
            if (dep is RowTime.Ambiguous) startBad = true else if (time != null && dep is RowTime.One && dep.time != time) startBad = true
                else if (time != null && dep is RowTime.None && !rolePrinted(text, time, Role.DEPART)) startBad = true
            if (time != null && fromDates.isNotEmpty() && !FolderCheck.day(e.value, rows.fromLine, sent, said, fixedDay, text)) startBad = true
            if (arr is RowTime.Ambiguous) endBad = true else if (endTime != null && arr is RowTime.One && arr.time != endTime) endBad = true
                else if (endTime != null && arr is RowTime.None && !rolePrinted(text, endTime, Role.ARRIVE)) endBad = true
            val endDay = FolderCheck.date(l.end) ?: FolderCheck.date(end)
            if (endTime != null && endDay != null && toDates.isNotEmpty() && !FolderDates.find(rows.toLine, text).any { it.names(endDay) && !it.unsure }) endBad = true
        }
        if (startBad || endBad) return askWithTimesOut(e, l, day, startBad, endBad)
        val boarding = endClock(l.boards)?.takeIf { FolderCheck.clock(text, it) }
        fun soon(a: LocalTime, b: LocalTime) = Duration.between(a, b).let { if (it.isNegative) it.plusDays(1) else it } <= Duration.ofHours(3)
        val shut = runCatching { LocalTime.parse(l.closes) }.getOrNull()?.takeIf { c -> FolderCheck.clock(text, c) && (if (time != null) soon(c, time) else boarding != null && soon(boarding, c)) }
        val checked = l.copy(from = spot(l.from), to = spot(l.to), booking = kept(l.booking), end = end, boards = boarding?.toString().orEmpty(), closes = shut?.toString().orEmpty(),
            people = l.people.filter { stands(it.name) }.map { it.copy(seat = kept(it.seat)) })
        return e.copy(doubt = "", words = e.words.takeIf { w -> w.none(Char::isDigit) } ?: "", plan = checked.text)
    }

    /** True when the day of [value] stands in [text]. A booking whose day stands nowhere in its source can only be a guess, and nobody can say that it is right. */
    fun dayIn(value: String, text: String): Boolean = FolderCheck.date(value)?.let { d -> FolderDates.find(text).any { it.names(d) } } == true

    /** True when the text says that something leaves at [t]. */
    internal fun departs(text: String, t: LocalTime): Boolean = rolePrinted(text, t, Role.DEPART)
    /** True when the text says that boarding is at [t]. */
    internal fun boards(text: String, t: LocalTime): Boolean = text.lines().any { line -> timesIn(line).any { (x, at) -> x == t && boardWord.findAll(line.substring(0, at.first)).lastOrNull()?.let { at.first - it.range.last <= 30 && timesIn(line.substring(it.range.last + 1, at.first)).isEmpty() } == true } }
    /** The time of boarding in [text], when it has one and no other. */
    internal fun boarding(text: String): LocalTime? = text.lines().flatMap { l -> timesIn(l).map { it.first } }.distinct().filter { boards(text, it) }.singleOrNull()
    /** True when the text says that something arrives at [t]. */
    internal fun arrives(text: String, t: LocalTime): Boolean = rolePrinted(text, t, Role.ARRIVE)
    /** The words for boarding, but not the pass or the group of it. */
    private val boardWord = Regex("\\b(?:boarding(?! ?(?:pass|card|group|zone))(?: time| starts| from| at)?|board by|einstieg|einsteigen|embarque|embarquement|imbarco|instappen|ombordstig\\w*)\\b", RegexOption.IGNORE_CASE)

    private enum class Role { DEPART, ARRIVE }
    private sealed class RowTime {
        object None : RowTime()
        object Ambiguous : RowTime()
        class One(val time: LocalTime) : RowTime()
    }
    private class Rows(val fromLine: String, val toLine: String)

    private fun endClock(s: String): LocalTime? = FolderCheck.time(s) ?: runCatching { LocalTime.parse(s.removePrefix("T")) }.getOrNull()

    private fun askWithTimesOut(e: FolderEntry, l: Leg, day: LocalDate, startBad: Boolean, endBad: Boolean): FolderEntry {
        val end = if (endBad) FolderCheck.date(l.end)?.toString().orEmpty() else l.end
        val leg = l.copy(end = end, boards = "", closes = "")
        return e.copy(doubt = FolderEntry.COMPARE, value = if (startBad) day.toString() else e.value, plan = leg.text)
    }

    private val markerWord = Regex("\\p{L}+")
    private val departWords = setOf("ab", "dep", "depart", "departs", "departure", "vertrek", "vertrekt", "partenza", "partida", "salida", "avgang", "afgang", "lahtee", "odjazd", "wyjazd", "vyjezd", "odjezd", "出发")
    private val arriveWords = setOf("an", "arr", "arrive", "arrives", "arrival", "arriva", "arrivee", "aankomst", "landt", "arrivo", "llegada", "ankomst", "ankunft", "per", "przyjazd", "dojazd", "prijezd", "到达")

    private fun plainWord(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    /** Which end of a stop a time stands by, from the word beside it (ab, an, departs, arrives and their kin), or null when it cannot say. */
    private fun roleNear(line: String, at: IntRange): Role? {
        val markers = markerWord.findAll(line).mapNotNull { m ->
            val role = when (plainWord(m.value)) { in departWords -> Role.DEPART; in arriveWords -> Role.ARRIVE; else -> null }
            role?.let { it to m.range }
        }.toList()
        if (markers.isEmpty()) return null
        val before = markers.filter { it.second.last < at.first }.maxByOrNull { it.second.last }
        if (before != null && at.first - before.second.last <= 30) return before.first
        val after = markers.filter { it.second.first > at.last }.minByOrNull { it.second.first }
        return after?.takeIf { it.second.first - at.last <= 16 }?.first
    }

    // Never a set that begins with a colon: ICU, on both phones, reads it up to the next `:]` as a named class and refuses the pattern.
    private val clockAt = Regex("(?<![\\d.,:])(\\d{1,2})(?:[.:h](\\d{2}))?\\s*(am|pm|a\\.m|p\\.m)?(?![\\d:])", RegexOption.IGNORE_CASE)

    /** The times on one line, with dates masked out so 17.12. is no time. */
    internal fun timesIn(line: String): List<Pair<LocalTime, IntRange>> {
        val mask = line.toCharArray()
        for (d in FolderDates.find(line)) for (i in d.at.first..d.at.last) if (i in mask.indices) mask[i] = ' '
        val clean = String(mask)
        return clockAt.findAll(clean).mapNotNull { m ->
            val mins = m.groupValues[2]
            val half = m.groupValues[3].lowercase().take(1)
            if (mins.isEmpty() && half.isEmpty()) return@mapNotNull null
            val h = m.groupValues[1].toInt(); val min = mins.ifEmpty { "0" }.toInt()
            val hour = when (half) { "p" -> if (h < 12) h + 12 else h; "a" -> if (h == 12) 0 else h; else -> h }
            if (hour !in 0..23 || min !in 0..59) return@mapNotNull null
            LocalTime.of(hour, min) to m.range
        }.toList()
    }

    /** A line with two stop names kept apart, one stop per row. */
    private fun tableRows(l: Leg, text: String): Rows? {
        if (!l.moves) return null
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        fun spaced(s: String) = Regex("\\s+").replace(s, " ")
        fun has(line: String, s: Spot) = (s.code.isNotEmpty() && FolderCheck.has(line, s.code)) || (s.name.isNotEmpty() && spaced(line).contains(spaced(s.name), true))
        fun rowsOf(stop: Spot, other: Spot) = lines.filter { has(it, stop) && !has(it, other) }
        val from = rowsOf(l.from, l.to); val to = rowsOf(l.to, l.from)
        if (from.isEmpty() || to.isEmpty()) return null
        val fromTimed = from.filter { timesIn(it).isNotEmpty() }; val toTimed = to.filter { timesIn(it).isNotEmpty() }
        val a = when { fromTimed.size == 1 -> fromTimed[0]; from.size == 1 -> from[0]; else -> return null }
        val b = when { toTimed.size == 1 -> toTimed[0]; to.size == 1 -> to[0]; else -> return null }
        return if (a != b) Rows(a, b) else null
    }

    private fun rowTime(line: String, wanted: Role): RowTime {
        val times = timesIn(line)
        if (times.isEmpty()) return RowTime.None
        val opposite = if (wanted == Role.DEPART) Role.ARRIVE else Role.DEPART
        if (times.size == 1) return if (roleNear(line, times[0].second) == opposite) RowTime.Ambiguous else RowTime.One(times[0].first)
        val marked = times.filter { roleNear(line, it.second) == wanted }
        return if (marked.size == 1) RowTime.One(marked[0].first) else RowTime.Ambiguous
    }

    /** True when the time stands only beside the opposite end at any place in the text. */
    private fun wrongRole(text: String, time: LocalTime, wanted: Role): Boolean {
        val opposite = if (wanted == Role.DEPART) Role.ARRIVE else Role.DEPART
        val roles = text.lines().flatMap { line -> timesIn(line).filter { it.first == time }.map { roleNear(line, it.second) } }
        return roles.any { it == opposite } && roles.none { it == wanted }
    }

    /** True when a role word stands beside [time] somewhere in the text, as "ab 23:17" in a column table. */
    private fun rolePrinted(text: String, time: LocalTime, wanted: Role): Boolean =
        text.lines().flatMap { line -> timesIn(line).filter { it.first == time }.map { roleNear(line, it.second) } }.any { it == wanted }

    /** True when the sentence names [d], or when it names no day and [d] is the one that stands nearest above it, as in a table. */
    private fun named(d: LocalDate, quote: String, text: String, at: IntRange, sent: LocalDate, said: Boolean = false, fixedDay: LocalDate? = null): Boolean {
        if (fixedDay != null) return d == fixedDay
        if (FolderDates.find(quote, text).isNotEmpty() || FolderDates.weekdays(quote).isNotEmpty() || (said && FolderDates.near(quote).isNotEmpty())) return FolderCheck.day(d.toString(), quote, sent, said, paper = text)
        val above = text.substring(0, at.first); val last = FolderDates.find(above, text).lastOrNull() ?: return false
        val line = above.substring(above.lastIndexOf('\n', last.at.first) + 1, above.indexOf('\n', last.at.last).let { if (it < 0) above.length else it })
        return FolderCheck.day(d.toString(), line, sent, said, paper = text)
    }

    /**
     * When it ends, as far as the mail says so. "" when it does not, and a time without a day when the day is not clear. Null when the mail
     * names a day on which it cannot end.
     */
    private fun end(l: Leg, day: LocalDate, time: LocalTime?, text: String, at: IntRange, sent: LocalDate): String? {
        val t = FolderCheck.time(l.end) ?: runCatching { LocalTime.parse(l.end) }.getOrNull(); val d = FolderCheck.date(l.end)
        if (t != null && !FolderCheck.clock(text, t)) return ""
        // A mail with the way out and the way back names more days than the one that is meant, so being named is needed but not enough.
        val named = d != null && (d == day && t != null || FolderDates.find(text).any { it.names(d) && !it.unsure })
        if (!l.moves) return if (d == null || !named || d < day) "" else if (t == null) d.toString() else d.atTime(t).takeIf { time == null || it > day.atTime(time) }?.toString().orEmpty()
        if (t == null) return ""
        val alone = "T$t"; if (time == null) return alone
        val fits = { x: LocalDateTime -> Zones.minutes(day.atTime(time), l.from.zone, x, l.to.zone)?.let { it in 1..LONGEST } }
        val days = listOf(-1L, 0L, 1L, 2L).map { day.plusDays(it).atTime(t) }
        if (fits(days[0]) != null) {
            if (d != null && d != day && FolderDates.find(FolderCheck.around(text, at, 6)).any { it.names(d) } && fits(d.atTime(t)) == false) return null
            // Both clocks are known, so only one day leaves a journey of less than a day.
            return days.singleOrNull { fits(it) == true }?.toString() ?: alone
        }
        return if (d == null) (if (t > time && !text.contains("+1")) day.atTime(t).toString() else alone) else if (d == day) (if (t > time) d.atTime(t).toString() else alone) else if (named) d.atTime(t).toString() else alone
    }
}
