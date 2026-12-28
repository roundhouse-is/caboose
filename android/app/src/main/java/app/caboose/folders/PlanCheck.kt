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
        val told = PassRows.told(text); return check(rowed(e, told), told, text, at, sent, said, fixedDay)
    }

    /** [e] with the times that its pass has, where a model took one for another or left boarding out. A time that it does not have stays, and one that nobody read stays out: the text can speak of a second flight. */
    private fun rowed(e: FolderEntry, told: PassRows.Told?): FolderEntry {
        val l = Leg.raw(e)?.takeIf { told != null && it.moves } ?: return e; val day = FolderCheck.date(e.value) ?: return e; val time = FolderCheck.time(e.value) ?: return e
        if (time != told!!.leaves && !told.other(time)) return e
        val end = endClock(l.end)
        return e.copy(value = day.atTime(told!!.leaves).toString(), plan = l.copy(boards = told.boards?.toString() ?: l.boards, closes = told.closes?.toString() ?: l.closes,
            end = if (told.lands == null || end == told.lands) l.end else "${told.lands}").text)
    }

    private fun check(e: FolderEntry, told: PassRows.Told?, text: String, at: IntRange, sent: LocalDate, said: Boolean, fixedDay: LocalDate?): FolderEntry {
        val l = Leg.raw(e) ?: return e.copy(doubt = FolderEntry.COMPARE)
        fun doubtful() = e.copy(doubt = FolderEntry.COMPARE)
        val day = FolderCheck.date(e.value) ?: return doubtful(); val time = FolderCheck.time(e.value)
        // A boarding pass often has only the time of boarding, which a model takes for the departure.
        if (l.moves && time != null && !departs(text, time) && (l.boards == "$time" || boards(text, time)))
            // With two times of boarding it has to stand in the sentence, or it can be that of the other flight.
            return if (boardings(text).size > 1 && !FolderCheck.clock(e.quote, time)) doubtful() else check(e.copy(value = "$day", plan = l.copy(boards = "$time").text), told, text, at, sent, said, fixedDay)
        if (l.moves && time != null && shuts(text, time) && !departs(text, time)) return doubtful()
        val small = Regex("\\s+").replace(text, " ")
        fun stands(s: String) = s.isNotEmpty() && small.contains(Regex("\\s+").replace(s, " "), true)
        /** Longer ones are found by themselves. A short one could be anything, so it has to be in the sentence or follow its name, like "Terminal 1" or "T1". */
        val near = (listOf(FolderCheck.around(text, at, 3)) + if (l.moves) PassRows.lines(text) else emptyList()).joinToString("\n")
        fun found(s: String) = s.isNotEmpty() && if (s.length > 2) FolderCheck.has(text, s) else FolderCheck.has(e.quote, s) || Regex("(?<!\\p{L})(?:\\p{L}{4,}[ .:]{1,3}|\\p{Lu})${Regex.escape(s)}(?![\\p{L}\\p{N}])").containsMatchIn(near)
        fun kept(s: String) = if (found(s)) s else ""
        /** A pass prints it in capitals. */
        fun printed(s: String) = kept(s).ifEmpty { if (s.length > 2 && FolderCheck.has(text.uppercase(), s.uppercase())) s else "" }
        fun spot(s: Spot) = s.copy(terminal = printed(s.terminal).takeUnless { l.moves && PassRows.otherTerminal(text, it) }.orEmpty(), gate = printed(s.gate).takeUnless { l.moves && PassRows.otherGate(text, it) }.orEmpty(), address = if (stands(s.address)) s.address else "", phone = if (FolderCheck.has(text, s.phone)) s.phone else "", hours = if (stands(s.hours)) s.hours else "")
        fun there(s: Spot) = !s.known || (if (s.code.isNotEmpty()) FolderCheck.has(text, s.code) || stands(s.name) else s.name.isEmpty() || stands(s.name))
        val right = named(day, e.quote, text, at, sent, said, fixedDay) && (time == null || FolderCheck.clock(e.quote, time) || l.moves && time == told?.leaves) && !(l.moves && time != null && PassRows.loose(text, time)) &&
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
        if (startBad || endBad) return askWithTimesOut(e, l, day, startBad, endBad, text)
        val boarding = endClock(l.boards)?.takeIf { FolderCheck.clock(text, it) }
        val shut = runCatching { LocalTime.parse(l.closes) }.getOrNull()?.takeIf { c -> FolderCheck.clock(text, c) && (if (time != null) soon(c, time) else boarding != null && soon(boarding, c)) }
        val checked = l.copy(from = spot(l.from), to = spot(l.to), booking = kept(l.booking), end = end, boards = boarding?.toString().orEmpty(), closes = shut?.toString().orEmpty(),
            people = l.people.filter { stands(it.name) }.map { it.copy(seat = kept(it.seat)) })
        return e.copy(doubt = "", words = e.words.takeIf { w -> w.none(Char::isDigit) } ?: "", plan = checked.text)
    }

    /** True when the day of [value] stands in [text]. A booking whose day stands nowhere in its source can only be a guess, and nobody can say that it is right. */
    fun dayIn(value: String, text: String): Boolean = FolderCheck.date(value)?.let { d -> FolderDates.find(text).any { it.names(d) } } == true

    /** True when [b] is at most three hours after [a], also over midnight. */
    internal fun soon(a: LocalTime, b: LocalTime) = Duration.between(a, b).let { if (it.isNegative) it.plusDays(1) else it } <= Duration.ofHours(3)

    /** True when the text says that something leaves at [t]. */
    internal fun departs(text: String, t: LocalTime): Boolean = rolePrinted(text, t, Role.DEPART) && !boards(text, t) && !shuts(text, t)
    /** True when the text says only that something closes at [t], as "Departure gate closes 13:55". */
    internal fun shuts(text: String, t: LocalTime): Boolean = said(text, t).let { l -> l.isNotEmpty() && l.all(::ends) }
    /** What stands before each [t] on its line, from the time before it on. */
    private fun said(text: String, t: LocalTime): List<String> = rows(text).flatMap { line -> val l = timesIn(line); l.mapIndexedNotNull { i, (x, at) -> if (x == t) line.substring(if (i == 0) 0 else l[i - 1].second.last + 1, at.first) else null } }
    private val closeWord = Regex("(?i)(?<!\\p{L})(?:clos(?:es?|ed|ing)|schlie(?:ß|ss)\\p{L}*|cierra|cierre|ferme|fermeture|chiude|chiusura|sluit\\p{L}*|encerra\\p{L}*|lukke\\p{L}*)(?!\\p{L})")
    /** Beside boarding these are its end too. Elsewhere they can be a place, as in "Berlin bis Wien". */
    private val endWord = Regex("(?i)(?<!\\p{L})(?:ends?|until|last|endet|ende|bis|fin|hasta|jusqu|fine|fino|tot|einde|fim|slutter)(?!\\p{L})")

    private fun ends(s: String) = closeWord.containsMatchIn(s) || endWord.containsMatchIn(s) && boardWord.containsMatchIn(s)

    /** "2:10P", or "2:10 1:30 3:25 PM": which half of the day a time is in is a guess. */
    internal fun halves(text: String): Boolean = Regex("(?i)\\d[ap](?![\\p{L}.])").let { short -> text.lines().any { l -> timesIn(l).any { (_, r) -> l.substring(r.first, minOf(l.length, r.last + 2)).let(short::containsMatchIn) } } } ||
        text.lines().flatMap { l -> timesIn(l).map { (t, r) -> t to l.substring(r.first, r.last + 1).any(Char::isLetter) } }.let { l -> l.any { it.second } && l.any { !it.second && it.first.hour <= 12 } }
    /** True when the text says that boarding is at [t]. */
    internal fun boards(text: String, t: LocalTime): Boolean = rows(text).any { line -> timesIn(line).any { (x, at) -> x == t && boardWord.findAll(line.substring(0, at.first)).lastOrNull()?.let { at.first - it.range.last <= 30 && timesIn(line.substring(it.range.last + 1, at.first)).isEmpty() } == true } } &&
        said(text, t).any { !ends(it) }
    /** The time of boarding in [text], when it has one and no other. */
    internal fun boarding(text: String): LocalTime? = if (halves(text)) null else boardings(text).singleOrNull()
    private fun boardings(text: String) = rows(text).flatMap { l -> timesIn(l).map { it.first } }.distinct().filter { boards(text, it) }
    /** True when the text says that something arrives at [t]. */
    internal fun arrives(text: String, t: LocalTime): Boolean = rolePrinted(text, t, Role.ARRIVE) && !beThere(text, t)
    /** True when [t] is when the person has to be there: "Please arrive at the gate by 13:20". */
    internal fun beThere(text: String, t: LocalTime): Boolean = said(text, t).let { l -> l.isNotEmpty() && l.all(there::containsMatchIn) }
    private val there = Regex("(?i)\\b(?:arrive|be)\\b.*\\b(?:gate|airport|check-in|security|station|platform)\\b")
    /** The words for boarding, but not the pass or the group of it. */
    private val boardWord = Regex("\\b(?:boarding(?! ?(?:pass|card|group|zone))(?: time| starts| from| at)?|board by|einstieg|einsteigen|embarque|embarquement|imbarco|instappen|ombordstig\\w*)\\b", RegexOption.IGNORE_CASE)

    /** The lines of [text], and those of its columns. */
    private fun rows(text: String) = text.lines() + PassRows.lines(text)

    private enum class Role { DEPART, ARRIVE }
    private sealed class RowTime {
        object None : RowTime()
        object Ambiguous : RowTime()
        class One(val time: LocalTime) : RowTime()
    }
    private class Rows(val fromLine: String, val toLine: String)

    private fun endClock(s: String): LocalTime? = FolderCheck.time(s) ?: runCatching { LocalTime.parse(s.removePrefix("T")) }.getOrNull()

    private fun askWithTimesOut(e: FolderEntry, l: Leg, day: LocalDate, startBad: Boolean, endBad: Boolean, text: String): FolderEntry {
        val end = if (endBad) FolderCheck.date(l.end)?.toString().orEmpty() else l.end
        val leg = l.copy(end = end, boards = l.boards.takeIf { b -> endClock(b)?.let { boards(text, it) } == true }.orEmpty(), closes = "")
        return e.copy(doubt = FolderEntry.COMPARE, value = if (startBad) day.toString() else e.value, plan = leg.text)
    }

    private val markerWord = Regex("\\p{L}+")
    private val departWords = setOf("ab", "abflug", "abfahrt", "dep", "depart", "departs", "departure", "vertrek", "vertrekt", "partenza", "partida", "salida", "avgang", "afgang", "lahtee", "odjazd", "wyjazd", "vyjezd", "odjezd", "出发")
    private val arriveWords = setOf("an", "arr", "arrive", "arrives", "arrival", "arriva", "arrivee", "aankomst", "landt", "arrivo", "llegada", "ankomst", "ankunft", "per", "przyjazd", "dojazd", "prijezd", "到达")

    internal fun plainWord(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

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
        val roles = rows(text).flatMap { line -> timesIn(line).filter { it.first == time }.map { roleNear(line, it.second) } }
        return roles.any { it == opposite } && roles.none { it == wanted }
    }

    /** True when a role word stands beside [time] somewhere in the text, as "ab 23:17" in a column table. */
    private fun rolePrinted(text: String, time: LocalTime, wanted: Role): Boolean =
        rows(text).flatMap { line -> timesIn(line).filter { it.first == time }.map { roleNear(line, it.second) } }.any { it == wanted }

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
        return landing(l, day, time, d, t, text, FolderCheck.around(text, at, 6), named)
    }

    /** When a way that begins on [day] at [time] ends at the clock [t]. [d] is the day that a model read for it, and [named] says that the text has it. */
    internal fun landing(l: Leg, day: LocalDate, time: LocalTime?, d: LocalDate?, t: LocalTime, text: String, near: String = "", named: Boolean = false): String? {
        val alone = "T$t"; if (time == null) return alone
        val fits = { x: LocalDateTime -> Zones.minutes(day.atTime(time), l.from.zone, x, l.to.zone)?.let { it in 1..LONGEST } }
        val days = listOf(-1L, 0L, 1L, 2L).map { day.plusDays(it).atTime(t) }
        if (fits(days[0]) != null) {
            if (d != null && d != day && FolderDates.find(near).any { it.names(d) } && fits(d.atTime(t)) == false) return null
            // Both clocks are known, so only one day leaves a journey of less than a day.
            return days.singleOrNull { fits(it) == true }?.toString() ?: alone
        }
        return if (d == null) (if (t > time && !text.contains("+1")) day.atTime(t).toString() else alone) else if (d == day) (if (t > time) d.atTime(t).toString() else alone) else if (named) d.atTime(t).toString() else alone
    }
}
