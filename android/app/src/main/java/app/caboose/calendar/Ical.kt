package app.caboose.calendar

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek

/**
 * The iCalendar reader shared by CalDAV calendars and Proton share links. It reads VCALENDAR text as RFC 5545 writes it:
 * folded lines, escaped text, DATE and DATE-TIME values, VTIMEZONE, RRULE, RDATE, EXDATE, RECURRENCE-ID and overrides.
 */
object Ical {
    private val dateTime = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val dateOnly = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val maxGenerated = 20_000

    private data class Prop(val name: String, val params: Map<String, String>, val value: String)
    private data class Comp(val name: String, val props: MutableList<Prop> = mutableListOf(), val children: MutableList<Comp> = mutableListOf()) {
        operator fun get(name: String): Prop? = props.firstOrNull { it.name == name }
        fun all(name: String): List<Prop> = props.filter { it.name == name }
        fun child(name: String): Comp? = children.firstOrNull { it.name == name }
    }

    private sealed interface Zone {
        fun instant(at: LocalDateTime): Instant
        fun offset(at: LocalDateTime): ZoneOffset
    }
    private class Iana(val id: ZoneId) : Zone {
        override fun instant(at: LocalDateTime): Instant = at.atZone(id).toInstant()
        override fun offset(at: LocalDateTime): ZoneOffset = id.rules.getOffset(instant(at))
    }
    private data class TzRule(val daylight: Boolean, val start: LocalDateTime, val from: ZoneOffset, val to: ZoneOffset, val rrule: Map<String, String>?)
    private class Rules(val id: String, val rules: List<TzRule>, val fallback: ZoneId) : Zone {
        private fun transitions(fromYear: Int, toYear: Int): List<Pair<LocalDateTime, ZoneOffset>> {
            val out = ArrayList<Pair<LocalDateTime, ZoneOffset>>()
            for (r in rules) {
                if (r.rrule == null) { if (r.start.year in fromYear..toYear) out += r.start to r.to; continue }
                val byMonth = r.rrule["BYMONTH"]?.split(',')?.firstOrNull()?.toIntOrNull() ?: r.start.monthValue
                val byDay = r.rrule["BYDAY"]?.split(',')?.firstOrNull()
                for (year in fromYear..toYear) {
                    val date = if (byDay != null) {
                        val m = Regex("^([+-]?\\d+)?([A-Z]{2})$").matchEntire(byDay)
                        if (m != null) {
                            val ord = m.groupValues[1].toIntOrNull()
                            val dow = weekday(m.groupValues[2])
                            val first = LocalDate.of(year, byMonth, 1)
                            val day = if (ord == null) first.with(TemporalAdjusters.nextOrSame(dow))
                            else if (ord > 0) first.with(TemporalAdjusters.dayOfWeekInMonth(ord, dow))
                            else first.with(TemporalAdjusters.lastInMonth(dow)).minusWeeks((-ord - 1).toLong())
                            day
                        } else LocalDate.of(year, byMonth, r.start.dayOfMonth)
                    } else LocalDate.of(year, byMonth, minOf(r.start.dayOfMonth, LocalDate.of(year, byMonth, 1).lengthOfMonth()))
                    out += LocalDateTime.of(date, r.start.toLocalTime()) to r.to
                }
            }
            return out.sortedBy { it.first }
        }
        override fun offset(at: LocalDateTime): ZoneOffset {
            val all = transitions(at.year - 2, at.year + 2)
            if (all.isEmpty()) return fallback.rules.getOffset(Instant.from(at.atZone(fallback)))
            val before = all.filter { !it.first.isAfter(at) }
            if (before.isNotEmpty()) return before.last().second
            val first = all.first()
            return rules.firstOrNull { it.to == first.second }?.from ?: first.second
        }
        override fun instant(at: LocalDateTime): Instant = at.toInstant(offset(at))
    }

    private class ParsedTime(val allDay: Boolean, val local: LocalDateTime, val zone: Zone)
    private data class IcalEvent(
        val uid: String,
        val title: String,
        val place: String,
        val notes: String,
        val allDay: Boolean,
        val start: LocalDateTime,
        val end: LocalDateTime?,
        val duration: Duration?,
        val zone: Zone,
        val endZone: Zone?,
        val rrule: String,
        val rdates: List<ParsedTime>,
        val exdates: List<ParsedTime>,
        val recurrenceId: ParsedTime?,
        val cancelled: Boolean,
        val transparent: Boolean,
        val sequence: Int,
    )

    fun occurrences(ics: String, from: Instant, to: Instant, calendar: String, here: ZoneId = ZoneId.systemDefault()): List<Occurrence> {
        val root = parseRoot(ics) ?: return emptyList()
        val zones = readZones(root, here)
        val events = root.children.filter { it.name == "VEVENT" }.mapNotNull { readEvent(it, zones, here) }
        if (events.isEmpty()) return emptyList()
        val out = ArrayList<Occurrence>()
        val groups = events.groupBy { it.uid.ifEmpty { "${it.title}|${it.start}" } }
        for ((_, group) in groups) {
            val master = group.filter { it.recurrenceId == null }.maxByOrNull { it.sequence }
            val overrides = group.filter { it.recurrenceId != null }.sortedBy { it.sequence }.associateBy { key(it.recurrenceId!!) }
            if (master != null && !master.cancelled) {
                val skip = overrides.keys
                for (c in expand(master, from, to, here, skip)) {
                    out += occurrence(master, c, calendar, here)
                }
            }
            for ((_, o) in overrides) {
                if (o.cancelled) continue
                val c = Candidate(o.start, o.allDay, zone = o.zone)
                if (overlaps(o, c, from, to, here)) out += occurrence(o, c, calendar, here)
            }
        }
        return out.sortedWith(compareBy<Occurrence>({ it.begin }, { it.end }, { it.title }))
    }

    private data class Candidate(val start: LocalDateTime, val allDay: Boolean, val zone: Zone)

    private fun key(t: ParsedTime): String = (if (t.allDay) t.local.toLocalDate().toString() else t.local.toString()) + (if (t.zone is Iana) "@${t.zone.id}" else "")

    private fun overlaps(e: IcalEvent, c: Candidate, from: Instant, to: Instant, here: ZoneId): Boolean {
        val (b, n) = bounds(e, c, here)
        return b < to && (n > from || (b == n && b == from))
    }

    private fun bounds(e: IcalEvent, c: Candidate, here: ZoneId): Pair<Instant, Instant> {
        if (c.allDay) {
            val d0 = c.start.toLocalDate()
            val d1 = (e.end?.toLocalDate() ?: d0.plusDays(1)).let { if (it <= d0) d0.plusDays(1) else it }
            val b = d0.atStartOfDay(here).toInstant()
            val n = d1.atStartOfDay(here).toInstant()
            return b to n
        }
        val start = c.zone.instant(c.start)
        val end = e.duration?.let { start.plus(it) } ?: e.end?.let { e.endZone?.instant(it) ?: c.zone.instant(it) } ?: start
        return start to (if (end < start) start else end)
    }

    private fun occurrence(e: IcalEvent, c: Candidate, calendar: String, here: ZoneId): Occurrence {
        if (c.allDay) {
            val d0 = c.start.toLocalDate()
            val d1 = (e.end?.toLocalDate() ?: d0.plusDays(1)).let { if (it <= d0) d0.plusDays(1) else it }
            return Occurrence(e.title, utc(d0), utc(d1), true, e.place, e.notes, calendar, e.transparent, 0, e.uid)
        }
        val (b, n) = bounds(e, c, here)
        return Occurrence(e.title, b.toEpochMilli(), n.toEpochMilli(), false, e.place, e.notes, calendar, e.transparent, 0, e.uid)
    }

    private fun utc(d: LocalDate): Long = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun expand(e: IcalEvent, from: Instant, to: Instant, here: ZoneId, skip: Set<String>): List<Candidate> {
        val rule = parseRule(e.rrule)
        val out = ArrayList<Candidate>()
        val ex = e.exdates.map { key(it) }.toSet()
        val endLimit = to.toEpochMilli() + maxOf(86_400_000L, e.duration?.toMillis() ?: 0L) + 86_400_000L
        val toDate = to.atZone(here).toLocalDate().plusDays(2)
        fun wanted(c: Candidate): Boolean {
            val k = key(ParsedTime(c.allDay, c.start, c.zone))
            if (k in ex || k in skip) return false
            return overlaps(e, c, from, to, here)
        }
        fun add(c: Candidate, count: Int, untilOk: (Candidate) -> Boolean): Int {
            var n = count
            if (!c.start.isBefore(e.start) && untilOk(c)) {
                if (wanted(c)) out += c
                n += 1
            }
            return n
        }
        if (rule.isEmpty()) {
            val c = Candidate(e.start, e.allDay, if (e.allDay) Iana(ZoneOffset.UTC) else e.zone)
            if (wanted(c)) out += c
        } else {
            val freq = rule["FREQ"].orEmpty().uppercase()
            val interval = (rule["INTERVAL"]?.toIntOrNull() ?: 1).coerceAtLeast(1)
            val countLimit = rule["COUNT"]?.toIntOrNull()
            val until = rule["UNTIL"]?.let { parseTimeValue(it, e.zone, e.allDay) }
            val untilOk: (Candidate) -> Boolean = { c ->
                if (until == null) true else if (e.allDay) !c.start.toLocalDate().isAfter(until.local.toLocalDate())
                else !c.zone.instant(c.start).isAfter(until.zone.instant(until.local))
            }
            val byDay = rule["BYDAY"]?.split(',')?.mapNotNull { parseByDay(it) }.orEmpty()
            val byMonthDay = rule["BYMONTHDAY"]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()
            val byMonth = rule["BYMONTH"]?.split(',')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()
            val wkst = rule["WKST"]?.let { weekday(it) } ?: DayOfWeek.MONDAY
            val time = e.start.toLocalTime()
            val zone = e.zone
            var count = 0
            var steps = 0
            fun stop(c: Candidate): Boolean {
                if (countLimit != null && count >= countLimit) return true
                if (steps > maxGenerated || out.size > 2_000) return true
                if (c.allDay) return c.start.toLocalDate().isAfter(toDate.plusDays(2)) && until == null
                val ms = c.zone.instant(c.start).toEpochMilli()
                return ms > endLimit && until == null
            }
            fun emit(d: LocalDate, at: LocalTime = time): Boolean {
                val c = Candidate(LocalDateTime.of(d, at), e.allDay, if (e.allDay) Iana(ZoneOffset.UTC) else zone)
                count = add(c, count, untilOk)
                return stop(c)
            }
            steps += 1
            when (freq) {
                "WEEKLY" -> {
                    val startDate = e.start.toLocalDate()
                    val weekStart = startDate.with(TemporalAdjusters.previousOrSame(wkst))
                    val days = if (byDay.isEmpty()) listOf(DayOfWeek.from(startDate)) else byDay.map { it.second }.distinct().sortedBy { ((it.value - wkst.value + 7) % 7) }
                    var week = weekStart
                    outer@ while (steps <= maxGenerated) {
                        for (dow in days) {
                            val d = week.plusDays(((dow.value - wkst.value + 7) % 7).toLong())
                            if (d < startDate) continue
                            if (emit(d)) break@outer
                        }
                        week = week.plusWeeks(interval.toLong()); steps++
                    }
                }
                "DAILY" -> {
                    var d = e.start.toLocalDate()
                    while (steps <= maxGenerated) {
                        val dayOk = byDay.isEmpty() || byDay.any { it.second == d.dayOfWeek }
                        if (dayOk && emit(d)) break
                        d = d.plusDays(interval.toLong()); steps++
                    }
                }
                "MONTHLY" -> {
                    var cursor = e.start.toLocalDate().withDayOfMonth(1)
                    val startDate = e.start.toLocalDate()
                    outer@ while (steps <= maxGenerated) {
                        val days = monthDays(cursor.year, cursor.monthValue, byDay, byMonthDay, e.start.dayOfMonth)
                        for (d in days) {
                            if (d < startDate) continue
                            if (emit(d)) break@outer
                        }
                        cursor = cursor.plusMonths(interval.toLong()); steps++
                    }
                }
                "YEARLY" -> {
                    var year = e.start.year
                    val months = byMonth.ifEmpty { listOf(e.start.monthValue) }
                    outer@ while (steps <= maxGenerated) {
                        for (m in months.sorted()) {
                            val days = monthDays(year, m, byDay, byMonthDay, e.start.dayOfMonth)
                            for (d in days) {
                                if (d < e.start.toLocalDate()) continue
                                if (emit(d)) break@outer
                            }
                        }
                        year += interval; steps++
                    }
                }
                else -> {
                    val c = Candidate(e.start, e.allDay, if (e.allDay) Iana(ZoneOffset.UTC) else zone)
                    add(c, 0, untilOk)
                }
            }
        }
        // RDATE additions.
        for (t in e.rdates) {
            val c = Candidate(t.local, t.allDay, t.zone)
            if (key(t) !in ex && key(t) !in skip && overlaps(e, c, from, to, here)) out += c
        }
        return out.distinctBy { key(ParsedTime(it.allDay, it.start, it.zone)) }.sortedBy { it.start }
    }

    private fun parseByDay(s: String): Pair<Int?, DayOfWeek>? {
        val m = Regex("^([+-]?\\d+)?([A-Z]{2})$").matchEntire(s.trim().uppercase()) ?: return null
        return m.groupValues[1].toIntOrNull() to weekday(m.groupValues[2])
    }

    private fun weekday(s: String): DayOfWeek = when (s.uppercase().take(2)) {
        "MO" -> DayOfWeek.MONDAY; "TU" -> DayOfWeek.TUESDAY; "WE" -> DayOfWeek.WEDNESDAY; "TH" -> DayOfWeek.THURSDAY
        "FR" -> DayOfWeek.FRIDAY; "SA" -> DayOfWeek.SATURDAY; else -> DayOfWeek.SUNDAY
    }

    private fun monthDays(year: Int, month: Int, byDay: List<Pair<Int?, DayOfWeek>>, byMonthDay: List<Int>, defaultDay: Int): List<LocalDate> {
        val first = LocalDate.of(year, month, 1)
        val len = first.lengthOfMonth()
        val out = LinkedHashSet<LocalDate>()
        if (byDay.isNotEmpty()) {
            for ((ord, dow) in byDay) {
                if (ord == null) {
                    var d = first.with(TemporalAdjusters.nextOrSame(dow))
                    while (d.monthValue == month) { out += d; d = d.plusWeeks(1) }
                } else if (ord > 0) {
                    val d = first.with(TemporalAdjusters.dayOfWeekInMonth(ord, dow)); if (d.monthValue == month) out += d
                } else {
                    val d = first.with(TemporalAdjusters.lastInMonth(dow)).minusWeeks((-ord - 1).toLong()); if (d.monthValue == month) out += d
                }
            }
        } else if (byMonthDay.isNotEmpty()) {
            for (n in byMonthDay) {
                val day = if (n > 0) n else len + n + 1
                if (day in 1..len) out += LocalDate.of(year, month, day)
            }
        } else if (defaultDay in 1..len) out += LocalDate.of(year, month, defaultDay)
        return out.sorted()
    }

    private fun parseRule(s: String): Map<String, String> {
        if (s.isBlank()) return emptyMap()
        return s.split(';').mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) null else part.substring(0, i).trim().uppercase() to part.substring(i + 1).trim()
        }.toMap()
    }

    private fun parseRoot(ics: String): Comp? {
        val lines = ics.replace("\r\n", "\n").replace('\r', '\n').replace(Regex("\n[ \t]"), "").split('\n')
        val stack = ArrayDeque<Comp>()
        var root: Comp? = null
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon < 0) continue
            val head = line.substring(0, colon)
            val value = line.substring(colon + 1)
            val pieces = head.split(';')
            val name = pieces.first().substringAfterLast('.').uppercase()
            val params = HashMap<String, String>()
            for (p in pieces.drop(1)) {
                val e = p.indexOf('=')
                if (e > 0) params[p.substring(0, e).uppercase()] = p.substring(e + 1).trim('"')
            }
            if (name == "BEGIN") {
                val c = Comp(value.trim().uppercase())
                if (stack.isEmpty()) { if (root == null) root = c } else stack.last().children += c
                stack.addLast(c)
            } else if (name == "END") {
                if (stack.isNotEmpty()) stack.removeLast()
            } else if (stack.isNotEmpty()) {
                stack.last().props += Prop(name, params, value)
            }
        }
        return root
    }

    private fun readZones(root: Comp, here: ZoneId): Map<String, Zone> {
        val out = HashMap<String, Zone>()
        for (tz in root.children.filter { it.name == "VTIMEZONE" }) {
            val id = tz["TZID"]?.value?.trim() ?: continue
            val rules = tz.children.filter { it.name == "STANDARD" || it.name == "DAYLIGHT" }.mapNotNull { c ->
                val dt = c["DTSTART"]?.value?.let { parseLocal(it) } ?: return@mapNotNull null
                val from = parseOffset(c["TZOFFSETFROM"]?.value) ?: return@mapNotNull null
                val to = parseOffset(c["TZOFFSETTO"]?.value) ?: from
                TzRule(c.name == "DAYLIGHT", dt, from, to, c["RRULE"]?.value?.let(::parseRule))
            }
            if (rules.isNotEmpty()) out[id] = Rules(id, rules, here)
        }
        return out
    }

    private fun parseOffset(s: String?): ZoneOffset? {
        if (s == null) return null
        val m = Regex("^([+-])(\\d{2})(\\d{2})(\\d{2})?$").matchEntire(s.trim()) ?: return null
        val sign = if (m.groupValues[1] == "-") -1 else 1
        val h = m.groupValues[2].toInt(); val min = m.groupValues[3].toInt(); val sec = m.groupValues[4].toIntOrNull() ?: 0
        return ZoneOffset.ofTotalSeconds(sign * (h * 3600 + min * 60 + sec))
    }

    private fun parseLocal(v: String): LocalDateTime? {
        val s = v.trim()
        return runCatching {
            if (s.contains('T')) LocalDateTime.parse(s.take(15), dateTime)
            else LocalDate.parse(s.take(8), dateOnly).atStartOfDay()
        }.getOrNull()
    }

    private fun parseTimeValue(value: String, fallback: Zone, allDay: Boolean): ParsedTime {
        val s = value.trim()
        if (s.endsWith("Z") && s.contains('T')) {
            val ldt = LocalDateTime.parse(s.dropLast(1), dateTime)
            return ParsedTime(false, ldt, Iana(ZoneOffset.UTC))
        }
        if (s.contains('T')) return ParsedTime(false, LocalDateTime.parse(s, dateTime), fallback)
        return ParsedTime(allDay, LocalDate.parse(s, dateOnly).atStartOfDay(), if (allDay) Iana(ZoneOffset.UTC) else fallback)
    }

    private fun zoneFor(tzid: String?, zones: Map<String, Zone>, here: ZoneId): Zone {
        if (tzid.isNullOrBlank()) return Iana(here)
        val cleaned = tzid.trim().removePrefix("/")
        zones[tzid]?.let { return it }
        zones[cleaned]?.let { return it }
        runCatching { return Iana(ZoneId.of(tzid.trim())) }
        runCatching { return Iana(ZoneId.of(cleaned)) }
        val known = Regex("(Africa|America|Antarctica|Asia|Atlantic|Australia|Europe|Indian|Pacific|Etc)/[A-Za-z0-9_+\\-]+/[A-Za-z0-9_+\\-]+|(Africa|America|Antarctica|Asia|Atlantic|Australia|Europe|Indian|Pacific|Etc)/[A-Za-z0-9_+\\-]+").find(cleaned)?.value
        if (known != null) runCatching { return Iana(ZoneId.of(known)) }
        return Iana(here)
    }

    private fun readTime(p: Prop, zones: Map<String, Zone>, here: ZoneId, forceAllDay: Boolean = false): ParsedTime? {
        val value = p.value.trim()
        if (value.isEmpty()) return null
        val allDay = forceAllDay || p.params["VALUE"]?.equals("DATE", true) == true || (value.length == 8 && !value.contains('T'))
        if (allDay) {
            val d = runCatching { LocalDate.parse(value.take(8), dateOnly) }.getOrNull() ?: return null
            return ParsedTime(true, d.atStartOfDay(), Iana(ZoneOffset.UTC))
        }
        if (value.endsWith("Z")) {
            val ldt = runCatching { LocalDateTime.parse(value.dropLast(1), dateTime) }.getOrNull() ?: return null
            return ParsedTime(false, ldt, Iana(ZoneOffset.UTC))
        }
        val ldt = runCatching { LocalDateTime.parse(value.take(15), dateTime) }.getOrNull() ?: return null
        return ParsedTime(false, ldt, zoneFor(p.params["TZID"], zones, here))
    }

    private fun readEvent(c: Comp, zones: Map<String, Zone>, here: ZoneId): IcalEvent? {
        val startProp = c["DTSTART"] ?: return null
        val start = readTime(startProp, zones, here) ?: return null
        val end = c["DTEND"]?.let { readTime(it, zones, here, start.allDay) }
        val dur = c["DURATION"]?.value?.let { parseDuration(it) }
        val endLocal: LocalDateTime? = end?.local ?: dur?.let { start.local.plus(it) } ?: if (start.allDay) start.local.plusDays(1) else null
        val duration = if (start.allDay) null else {
            val s = start.zone.instant(start.local)
            val e = end?.let { end.zone.instant(it.local) }
            if (e != null && !e.isBefore(s)) Duration.between(s, e) else dur?.takeIf { !it.isNegative && !it.isZero }
        }
        val title = unescape(c["SUMMARY"]?.value.orEmpty())
        val place = unescape(c["LOCATION"]?.value.orEmpty())
        val notes = unescape(c["DESCRIPTION"]?.value.orEmpty())
        val rdates = c.all("RDATE").flatMap { p -> p.value.split(',').mapNotNull { v -> readTime(p.copy(value = v), zones, here, start.allDay) } }
        val exdates = c.all("EXDATE").flatMap { p -> p.value.split(',').mapNotNull { v -> readTime(p.copy(value = v), zones, here, start.allDay) } }
        val recId = c["RECURRENCE-ID"]?.let { readTime(it, zones, here, start.allDay) }
        val rrule = c["RRULE"]?.value.orEmpty()
        val cancelled = c["STATUS"]?.value.equals("CANCELLED", true)
        val transparent = c["TRANSP"]?.value.equals("TRANSPARENT", true)
        return IcalEvent(
            uid = unescape(c["UID"]?.value.orEmpty()).trim(),
            title = title, place = place, notes = notes,
            allDay = start.allDay, start = start.local, end = endLocal, duration = duration,
            zone = start.zone, endZone = end?.zone, rrule = rrule, rdates = rdates, exdates = exdates,
            recurrenceId = recId, cancelled = cancelled, transparent = transparent,
            sequence = c["SEQUENCE"]?.value?.trim()?.toIntOrNull() ?: 0,
        )
    }

    private fun parseDuration(s: String): Duration? {
        val m = Regex("^([+-])?P(?:([0-9]+)W)?(?:([0-9]+)D)?(?:T(?:([0-9]+)H)?(?:([0-9]+)M)?(?:([0-9]+)S)?)?$").matchEntire(s.trim().uppercase()) ?: return null
        val sign = if (m.groupValues[1] == "-") -1L else 1L
        val days = (m.groupValues[2].toLongOrNull() ?: 0L) * 7 + (m.groupValues[3].toLongOrNull() ?: 0L)
        val secs = days * 86_400 + (m.groupValues[4].toLongOrNull() ?: 0L) * 3600 + (m.groupValues[5].toLongOrNull() ?: 0L) * 60 + (m.groupValues[6].toLongOrNull() ?: 0L)
        return Duration.ofSeconds(sign * secs)
    }

    /** The UID of the first VEVENT in [ics], unescaped, or empty. */
    fun uidOf(ics: String): String {
        val root = parseRoot(ics) ?: return ""
        val c = root.children.firstOrNull { it.name == "VEVENT" } ?: return ""
        return unescape(c["UID"]?.value.orEmpty()).trim()
    }

    fun unescape(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n', 'N' -> append('\n'); 't' -> append('\t'); ',', ';', '\\' -> append(n)
                    else -> { append(ch); append(n) }
                }
                i += 2
            } else { append(ch); i++ }
        }
    }
}
