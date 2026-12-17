package app.caboose.folders

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Holds a booking that a model read against its mail. The day, the time, the number and the places have to stand there. The rest is left out when it does not. */
object PlanCheck {
    private const val LONGEST = 20 * 60L

    /** [e] with its checked [Leg]. [at] is where its sentence stands in [text], and [sent] the day of the mail. */
    fun of(e: FolderEntry, text: String, at: IntRange, sent: LocalDate, said: Boolean = false): FolderEntry {
        val l = Leg.of(e) ?: return e.copy(doubt = FolderEntry.COMPARE)
        fun doubtful() = e.copy(doubt = FolderEntry.COMPARE)
        val day = FolderCheck.date(e.value) ?: return doubtful(); val time = FolderCheck.time(e.value)
        val small = Regex("\\s+").replace(text, " ")
        fun stands(s: String) = s.isNotEmpty() && small.contains(Regex("\\s+").replace(s, " "), true)
        /** Longer ones are found by themselves. A short one could be anything, so it has to be in the sentence or follow its name, like "Terminal 1" or "T1". */
        val near = FolderCheck.around(text, at, 3)
        fun found(s: String) = s.isNotEmpty() && if (s.length > 2) FolderCheck.has(text, s) else FolderCheck.has(e.quote, s) || Regex("(?<!\\p{L})(?:\\p{L}{4,}[ .:]{1,3}|\\p{Lu})${Regex.escape(s)}(?![\\p{L}\\p{N}])").containsMatchIn(near)
        fun kept(s: String) = if (found(s)) s else ""
        fun spot(s: Spot) = s.copy(terminal = kept(s.terminal), gate = kept(s.gate), address = if (stands(s.address)) s.address else "", phone = if (FolderCheck.has(text, s.phone)) s.phone else "")
        fun there(s: Spot) = !s.known || (if (s.code.isNotEmpty()) FolderCheck.has(text, s.code) || stands(s.name) else s.name.isEmpty() || stands(s.name))
        val right = named(day, e.quote, text, at, sent, said) && (time == null || FolderCheck.clock(e.quote, time)) &&
            (l.number.isEmpty() || Leg.plain(small).contains(Leg.plain(l.number))) && there(l.from) && there(l.to) && (l.name.isEmpty() || stands(l.name)) &&
            (time == null || Zones.real(day.atTime(time), l.from.zone))
        if (!right) return doubtful()
        val end = end(l, day, time, text, at, sent) ?: return doubtful()
        val shut = runCatching { LocalTime.parse(l.closes) }.getOrNull()?.takeIf { c -> FolderCheck.clock(text, c) && time != null && Duration.between(c, time).let { if (it.isNegative) it.plusDays(1) else it } <= Duration.ofHours(3) }
        val checked = l.copy(from = spot(l.from), to = spot(l.to), booking = kept(l.booking), end = end, closes = shut?.toString().orEmpty(),
            people = l.people.filter { stands(it.name) }.map { it.copy(seat = kept(it.seat)) })
        return e.copy(doubt = "", words = e.words.takeIf { w -> w.none(Char::isDigit) } ?: "", plan = checked.text)
    }

    /** True when the sentence names [d], or when it names no day and [d] is the one that stands nearest above it, as in a table. */
    private fun named(d: LocalDate, quote: String, text: String, at: IntRange, sent: LocalDate, said: Boolean = false): Boolean {
        if (FolderDates.find(quote).isNotEmpty() || FolderDates.weekdays(quote).isNotEmpty() || (said && FolderDates.near(quote).isNotEmpty())) return FolderCheck.day(d.toString(), quote, sent, said)
        val above = text.substring(0, at.first); val last = FolderDates.find(above).lastOrNull() ?: return false
        val line = above.substring(above.lastIndexOf('\n', last.at.first) + 1, above.indexOf('\n', last.at.last).let { if (it < 0) above.length else it })
        return FolderCheck.day(d.toString(), line, sent, said)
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
