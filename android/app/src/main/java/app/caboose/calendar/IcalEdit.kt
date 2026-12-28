package app.caboose.calendar

import app.caboose.net.RhException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Changes one event in the iCalendar text that a server holds. Everything that Caboose does not change stays as it was written: the repeat, the
 * people, the alarms and what other apps keep there.
 */
object IcalEdit {
    private val dateTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss"); private val day = DateTimeFormatter.ofPattern("yyyyMMdd")

    /** The lines of one event, each as the server has it, with its folds. Those of an alarm in it are not its own. */
    private class Block(val lines: MutableList<String>) {
        private fun own(): List<Int> {
            var deep = 0
            return lines.indices.filter { i ->
                if (lines[i].startsWith("END:", true)) { deep--; false } else if (lines[i].startsWith("BEGIN:", true)) { deep++; false } else deep == 1
            }
        }
        fun all(name: String) = own().map { flat(lines[it]) }.filter { it.substringBefore(':').substringBefore(';').equals(name, true) }
        fun one(name: String) = all(name).firstOrNull()
        fun drop(vararg names: String) { val gone = names.flatMap { all(it) }; val at = own().filter { flat(lines[it]) in gone }; at.reversed().forEach { lines.removeAt(it) } }
        fun set(name: String, line: String) {
            val at = own().firstOrNull { flat(lines[it]).substringBefore(':').substringBefore(';').equals(name, true) }
            if (at != null) lines[at] = fold(line) else lines.add(1, fold(line))
        }
    }

    private fun unfold(ics: String) = ics.replace("\r\n", "\n").split(Regex("\n(?![ \t])")).filter { it.isNotEmpty() }
    private fun flat(line: String) = line.replace("\n ", "").replace("\n\t", "")
    /** Lines of more than 75 bytes are folded, and never within a letter. */
    private fun fold(l: String): String {
        val out = StringBuilder(); var size = 0
        l.codePoints().forEach { c -> val s = String(Character.toChars(c)); val n = s.toByteArray().size; if (size + n > 74) { out.append("\n "); size = 1 }; out.append(s); size += n }
        return out.toString()
    }
    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;")
    /** Where the value begins: after the first colon that stands in no quotes. */
    private fun colon(line: String): Int { var quoted = false; line.forEachIndexed { i, c -> if (c == '"') quoted = !quoted else if (c == ':' && !quoted) return i }; return line.length }
    private fun head(line: String) = line.substring(0, colon(line))
    private fun value(line: String) = line.drop(colon(line) + 1)
    private fun param(line: String, name: String) = Regex(";$name=(\"[^\"]*\"|[^;]*)", RegexOption.IGNORE_CASE).find(head(line))?.groupValues?.get(1)?.trim('"').orEmpty()

    /** The events of [lines] with what stands between them, in order. */
    private fun parts(lines: List<String>): List<Any> {
        val out = ArrayList<Any>(); var open: MutableList<String>? = null
        for (l in lines) {
            if (l.equals("BEGIN:VEVENT", true)) open = ArrayList()
            if (open != null) open.add(l) else out += l
            if (l.equals("END:VEVENT", true)) { out += Block(open ?: throw RhException("The calendar has this event in a form that Caboose cannot change.")); open = null }
        }
        return out
    }

    /** The time zones of one text, by a line of it. */
    private class Zones(private val ics: String, private val here: ZoneId) { fun of(like: String) = if (value(like).endsWith("Z")) Ical.zone("", "UTC", here) else Ical.zone(ics, param(like, "TZID"), here) }
    /** A time in the form that [like] has, so that a repeat goes on in its own time zone. */
    private fun time(name: String, like: String, ms: Long, allDay: Boolean, zones: Zones): String {
        val at = Instant.ofEpochMilli(ms)
        if (allDay) return "$name;VALUE=DATE:" + day.format(at.atZone(ZoneOffset.UTC))
        if (value(like).endsWith("Z") || param(like, "VALUE").equals("DATE", true)) return "$name:" + dateTime.format(at.atZone(ZoneOffset.UTC)) + "Z"
        val t = param(like, "TZID")
        return name + (if (t.isEmpty()) "" else ";TZID=" + if (Regex("[:;,]").containsMatchIn(t)) "\"$t\"" else t) + ":" + dateTime.format(zones.of(like).local(at))
    }
    private fun read(line: String, zones: Zones): Long? = value(line).let { v -> runCatching {
        if (v.length == 8) java.time.LocalDate.parse(v, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        else zones.of(line).instant(LocalDateTime.parse(v.removeSuffix("Z"), dateTime)).toEpochMilli()
    }.getOrNull() }

    /** iCloud has a path as the value and the address beside it. */
    private fun person(line: String) = value(line).lowercase().let { v -> if ('@' in v) v.removePrefix("mailto:") else param(line, "EMAIL").lowercase().ifEmpty { v } }

    /** The end of a repeat, moved by [by] as its days are, or the last of them would be over the end. [local] and [instant] are the clocks of the series. */
    fun ended(rule: String, by: Duration, local: (Instant) -> LocalDateTime, instant: (LocalDateTime) -> Instant): String = Regex("UNTIL=(\\d{8}T\\d{6})(Z?)").replace(rule) { m ->
        val t = LocalDateTime.parse(m.groupValues[1], dateTime); val z = m.groupValues[2]
        "UNTIL=" + dateTime.format(if (z.isEmpty()) t.plus(by) else LocalDateTime.ofInstant(instant(local(t.toInstant(ZoneOffset.UTC)).plus(by)), ZoneOffset.UTC)) + z
    }
    /** Whether a rule names its hour, so that a new start says something else than the rule. */
    fun hourly(rule: String) = Regex("BY(HOUR|MINUTE|SECOND)=", RegexOption.IGNORE_CASE).containsMatchIn(rule)

    /** [own] are the addresses of the person. */
    fun facts(ics: String, own: Set<String>): EventFacts {
        val all = parts(unfold(ics)).filterIsInstance<Block>(); val main = all.firstOrNull { it.one("RECURRENCE-ID") == null } ?: all.firstOrNull() ?: return EventFacts()
        val me = own.map { it.lowercase() }.toSet(); val guests = main.all("ATTENDEE").map(::person).filter { it !in me }.toSet()
        val host = main.one("ORGANIZER")?.takeIf { guests.isNotEmpty() && person(it) !in me }
        return EventFacts(main.one("RRULE") != null || main.one("RDATE") != null, all.count { it !== main } + main.all("EXDATE").size, guests.size, host?.let { h -> param(h, "CN").ifEmpty { person(h) } }.orEmpty(),
            fixed = main.one("RDATE") != null || main.one("RRULE")?.let(::hourly) == true)
            .also { f -> f.people = main.all("ATTENDEE").filter { person(it) !in me }.distinctBy(::person).map { param(it, "CN").ifEmpty { person(it) } } }
    }

    /** [ics] with [was] as [now], or without it when that is null. Null when nothing of the event is left, so it is deleted whole. [all]: every day of a series. */
    fun change(ics: String, was: Occurrence, now: Occurrence?, all: Boolean, here: ZoneId, /** The new reminder in minutes, [EventCard.NONE], or null when it stays. */ remind: Int? = null): String? {
        val parts = parts(unfold(ics)).toMutableList(); val events = parts.filterIsInstance<Block>()
        val zones = Zones(ics, here); val timed = now != null && (was.begin != now.begin || was.end != now.end || was.allDay != now.allDay)
        val main = events.firstOrNull { it.one("RECURRENCE-ID") == null } ?: run {
            // The person was invited to single days of a series, and only those are here.
            val e = events.firstOrNull { it.one("DTSTART")?.let { s -> read(s, zones) } == was.begin } ?: events.singleOrNull() ?: throw RhException("That event is no longer in the calendar.")
            if (now == null) { parts.remove(e); return if (events.size == 1) null else text(parts) }
            words(e, was, now); if (timed) e.one("DTSTART")?.let { times(e, it, now.begin, now.end, now.allDay, zones) }; ring(e, remind, now)
            return text(parts)
        }
        val start = main.one("DTSTART") ?: throw RhException("The calendar has this event without a start, so Caboose cannot change it.")
        val repeats = main.one("RRULE") != null || main.one("RDATE") != null
        if (!repeats || all) {
            if (now == null) return null
            val z = zones.of(start); fun local(ms: Long) = z.local(Instant.ofEpochMilli(ms))
            if (repeats && !EventEdits.movable(was, now, facts(ics, emptySet())) { local(it).toLocalDate() }) throw RhException(EventEdits.FIXED)
            words(main, was, now); ring(main, remind, now)
            if (timed) {
                val by = Duration.between(local(was.begin), local(now.begin))
                val first = if (repeats) z.instant(local(read(start, zones) ?: was.begin).plus(by)).toEpochMilli() else now.begin
                if (repeats && !by.isZero) main.one("RRULE")?.let { main.set("RRULE", ended(it, by, z::local, z::instant)) }
                times(main, start, first, first + (now.end - now.begin), now.allDay, zones)
            }
            return text(parts)
        }
        // A day that was changed alone before has its own text.
        val alone = events.firstOrNull { it.one("RECURRENCE-ID") != null && it.one("DTSTART")?.let { s -> read(s, zones) } == was.begin }
        if (now == null) {
            val day = alone?.one("RECURRENCE-ID")?.let { value(it) to head(it) }
            if (alone != null) parts.remove(alone)
            main.lines.add(1, if (day != null) "EXDATE" + day.second.substringAfter("RECURRENCE-ID") + ":" + day.first else time("EXDATE", start, was.begin, was.allDay, zones))
            count(main); return text(parts)
        }
        val e = alone ?: Block(main.lines.toMutableList()).also { b ->
            b.drop("RRULE", "RDATE", "EXDATE", "EXRULE")
            b.set("RECURRENCE-ID", time("RECURRENCE-ID", start, was.begin, was.allDay, zones))
            parts.add(parts.indexOfLast { it is Block } + 1, b)
        }
        words(e, was, now); times(e, start, now.begin, now.end, now.allDay, zones); ring(e, remind, now)
        return text(parts)
    }

    private fun words(e: Block, was: Occurrence, now: Occurrence) {
        if (now.title != was.title) e.set("SUMMARY", "SUMMARY:" + escape(now.title))
        // The point on a map is that of the old place.
        if (now.place != was.place) { e.set("LOCATION", "LOCATION:" + escape(now.place)); e.drop("GEO", "X-APPLE-STRUCTURED-LOCATION") }
        if (now.notes != was.notes) e.set("DESCRIPTION", "DESCRIPTION:" + escape(EventEdits.below(e.one("DESCRIPTION")?.let { Ical.unescape(value(it)) }.orEmpty(), was, now)))
        count(e)
    }
    private fun times(e: Block, like: String, begin: Long, end: Long, allDay: Boolean, zones: Zones) {
        e.drop("DURATION"); e.set("DTSTART", time("DTSTART", like, begin, allDay, zones)); e.set("DTEND", time("DTEND", like, end, allDay, zones))
    }
    /** One reminder in the place of those that are there. */
    private fun ring(e: Block, minutes: Int?, now: Occurrence) {
        if (minutes == null) return
        while (true) {
            val a = e.lines.indexOfFirst { it.equals("BEGIN:VALARM", true) }; if (a < 0) break
            val z = (a until e.lines.size).firstOrNull { e.lines[it].equals("END:VALARM", true) } ?: break; repeat(z - a + 1) { e.lines.removeAt(a) }
        }
        if (minutes != EventCard.NONE) e.lines.addAll(e.lines.lastIndex, listOf("BEGIN:VALARM", "ACTION:DISPLAY", fold("DESCRIPTION:" + escape(now.title)), IcalWrite.trigger(minutes), "END:VALARM"))
    }
    /** The number of the version, by which another calendar knows that this one is newer. */
    private fun count(e: Block) = e.set("SEQUENCE", "SEQUENCE:${(e.one("SEQUENCE")?.let(::value)?.toIntOrNull() ?: 0) + 1}")
    private fun text(parts: List<Any>) = parts.flatMap { if (it is Block) it.lines else listOf(it as String) }.joinToString("") { it.replace("\n", "\r\n") + "\r\n" }
}
