package app.caboose.folders

import app.caboose.calendar.MomentCard
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * What of a booking does not agree with its paper, or with a ticket of it: both values, where each comes from, and the bookings that a tap
 * would keep. Pure, so both phones give the same from the same cases in `booking-compare.json`.
 */
object BookingCompare {
    /** [entry] is the booking as it then stands, or null when it stays as it is, and [also] are the others about it that change too. [part]: what a rental without a return is, see [FolderWork.rental]. */
    class Choice(val label: String, val entry: FolderEntry?, val also: List<FolderEntry> = emptyList(), val part: String = "")
    /** [lines] stand under one another, the first says what to compare. [line] says the same in one line, for a row without the choices. */
    class Note(val lines: List<String>, val line: String, val choices: List<Choice>)

    /** [read] is what the page has, [printed] what the source has as it stands there, and [uses] the bookings with the values of the source. */
    private class Point(val what: String, val read: String, val printed: String, val uses: List<Pair<String, (Leg, String) -> Pair<Leg, String>>>, val open: Boolean = false, /** The value stands nowhere in the source, so nobody can say that it is right. */ val guess: Boolean = false)

    const val OUT = "Leave it out"; const val OPEN = "Leave it open"; const val RIGHT = "This is right"
    const val KEEP_ALL = "Keep what Caboose read"; const val USE_ALL = "Use the other values"
    private const val MOST = 3

    /** "Mail from Nordbahn, 4 Feb", or the name of the paper with its day. */
    fun source(m: FolderMail, zone: ZoneId): String = (if (m.isPaper || SourceLabel.name(m) == SourceLabel.OWN) "" else "Mail from ") + SourceLabel.of(m, zone)

    /** The two times or places that two mails tell for the one booking of [c], with their mails. A choice puts right each entry that says otherwise. Null when they agree. */
    fun card(c: MomentCard.Card, s: FolderState): Note? {
        fun from(e: FolderEntry) = s.mail(e)?.let { source(it, s.zone) } ?: "The ${s.from(e)}"
        fun note(what: String, told: List<Pair<String, FolderEntry>>, put: (FolderEntry, Pair<String, FolderEntry>) -> FolderEntry): Note? {
            val l = told.distinctBy { it.first to from(it.second) }; val each = told.distinctBy { it.first }; if (each.size < 2) return null
            val choices = each.map { o -> told.filter { it.first != o.first }.map { put(it.second, o) }.distinctBy { it.id }.let { Choice(o.first, it.first(), it.drop(1)) } }
            return Note(listOf("Compare the $what") + l.map { (v, e) -> "${from(e)}: $v" }, "Compare the $what: ${each.joinToString(" or ") { it.first }}?", choices)
        }
        val ends = c.role == "end"; val all = s.given.filter { it.id in c.sources }
        val end = if (c.legType == Leg.CAR && ends) s.rentalEnds.firstOrNull { it.rental in c.sources && !it.asks } else null
        val rental = end?.let { r -> s.given.firstOrNull { it.id == r.rental } }
        // Only the rental itself is put right: what the person says of it counts more than a mail about its end.
        if (rental != null) note("time", end.by.sortedBy { it.first }.mapNotNull { (t, id) -> s.given.firstOrNull { it.id == id }?.let { "$t" to it } }) { _, o -> timed(rental, c, LocalTime.parse(o.first)) }
            ?.let { n -> return Note(n.lines, n.line, n.choices.map { Choice(it.label, it.entry) }) }
        fun at(e: FolderEntry) = if (ends) Leg.of(e)?.end?.let { FolderCheck.time(it) ?: FolderTrip.clock(it.removePrefix("T")) } else FolderCheck.time(e.value)
        if (c.times.size > 1) return note("time", all.mapNotNull { e -> at(e)?.let { "$it" to e } }.sortedBy { it.first }) { e, o -> timed(e, c, LocalTime.parse(o.first)) }
        if (c.places.size < 2) return null
        return note("place", all.mapNotNull { e -> Leg.of(e)?.let { MomentCard.spot(it, ends) }?.takeIf { it.address.isNotBlank() }?.let { MomentCard.desk(it) to e } }.sortedBy { c.places.indexOf(it.first) }) { e, o ->
            val leg = Leg.of(e)!!; val right = MomentCard.spot(Leg.of(o.second)!!, ends)
            e.copy(plan = (if (ends && leg.to.known) leg.copy(to = right) else leg.copy(from = right)).text)
        }
    }

    /** [e] with the time [t] for the moment of [c]. */
    fun timed(e: FolderEntry, c: MomentCard.Card, t: LocalTime): FolderEntry {
        val leg = Leg.of(e)
        return if (c.role == "end" && leg != null) e.copy(plan = leg.copy(end = "${c.day}T$t").text) else e.copy(value = at(e.value.ifEmpty { "${c.day}" }, t))
    }

    /** What of the doubtful [e] is not in its mail. */
    fun of(e: FolderEntry, state: FolderState): Note? {
        if (e.sure || e.kind != Leg.KIND) return null
        val leg = Leg.of(e) ?: return null; val m = state.mail(e)
        val from = m?.let { source(it, state.zone) } ?: "The ${state.from(e)}"
        val text = m?.let { FolderPapers.speaker(it, state.mails).text }?.ifBlank { null } ?: e.quote
        val sent = java.time.Instant.ofEpochMilli(e.at).atZone(state.zone).toLocalDate()
        return note(e, leg, points(e, leg, text, sent), "Caboose read", from)
            ?: Note(listOf("Compare it with its source", "$from: Caboose could not check this booking."), "Compare it: Caboose could not check this booking.", listOf(Choice(RIGHT, null)))
    }

    /** What the ticket with the ride [r] has otherwise than the page has it by now for [s]. */
    internal fun ticket(r: TicketMatch.Ride, s: Stop, state: FolderState): Note? {
        if (s.doubtful) return of(s.entry, state)
        val e = s.entry; val leg = Leg.of(e) ?: return null; val l = ArrayList<Point>()
        val day = FolderCheck.date(r.entry.value); val time = FolderCheck.time(r.entry.value)
        if (day != null && day != s.day) l += Point("day", TripFrame.short(s.day), TripFrame.short(day), listOf(TripFrame.short(day) to { x, v -> onDay(x, v, day) }))
        if (time != null && s.time != null && time != s.time) l += Point("time", "${s.time}", "$time", listOf("$time" to { x, v -> x to at(v, time) }))
        val n = r.leg.number
        if (n.isNotEmpty() && s.leg.number.isNotEmpty() && Leg.plain(n) != Leg.plain(s.leg.number)) l += Point("number", s.leg.number, n, listOf(n to { x, v -> x.copy(number = n) to v }))
        return note(e.copy(value = s.start), leg, l, state.mail(e)?.let { source(it, state.zone) } ?: "This page", "This ticket", keep = "Keep the other values")
    }

    /** The seat that a later mail has beside that of the ticket. Nobody can say for whom it is, so there is nothing to choose. */
    fun seat(ride: List<Rider>, later: List<Rider>, from: String): Note {
        fun seats(l: List<Rider>) = l.map { it.seat }.filter { it.isNotBlank() }.distinct().joinToString(" and ").ifEmpty { "no seat" }
        return Note(listOf("Compare the seat", "This ticket: ${seats(ride)}", "$from: ${seats(later)}"), "Compare the seat: ${seats(ride)} or ${seats(later)}?", emptyList())
    }

    private fun note(e: FolderEntry, leg: Leg, l: List<Point>, mine: String, theirs: String, keep: String = KEEP_ALL): Note? {
        if (l.isEmpty()) return null
        val lines = listOf("Compare the ${l.map { it.what }.distinct().let { w -> if (w.size == 1) w[0] else w.dropLast(1).joinToString(", ") + " and " + w.last() }}") +
            l.flatMap { p -> listOf("$mine: ${p.read}", "$theirs: ${p.printed}") }
        fun with(uses: List<(Leg, String) -> Pair<Leg, String>>): FolderEntry { val (x, v) = uses.fold(leg to e.value) { (x, v), f -> f(x, v) }; return e.copy(value = v, plan = x.text) }
        val one = l.singleOrNull()
        val stay = if (l.any { it.guess }) emptyList() else listOf(Choice(if (one == null) keep else if (one.open) OPEN else "Keep ${one.read}", null))
        val use = if (one != null) one.uses.map { (w, f) -> Choice(if (w == OUT) OUT else "Use $w", with(listOf(f))) } else if (l.all { it.uses.size == 1 }) listOf(Choice(USE_ALL, with(l.map { it.uses[0].second }))) else emptyList()
        fun missing(p: Point) = !p.open && (p.uses.isEmpty() || p.uses.any { it.first == OUT })
        fun say(p: Point) = if (p.open) "not sure of ${p.printed}" else if (missing(p)) "${p.read} is not in its source" else "${p.read} or ${p.printed}"
        val line = when {
            one != null -> "${lines[0]}: ${say(one)}${if (one.open || missing(one)) "." else "?"}"
            l.all(::missing) -> "${lines[0]}: ${l.joinToString(", ") { it.read }} are not in its source."
            else -> "${lines[0]}: ${l.joinToString(", ", transform = ::say)}."
        }
        return Note(lines, line, stay + use)
    }

    private fun at(v: String, t: LocalTime) = "${v.take(10)}T$t"
    /** The booking on [d]. A way ends as long after it as before, and an end that is over by then says nothing any more. */
    private fun onDay(l: Leg, v: String, d: LocalDate): Pair<Leg, String> {
        val old = FolderCheck.date(v); val end = FolderCheck.date(l.end)
        val next = if (end == null || old == null) l.end else if (l.moves) "${end.plusDays(d.toEpochDay() - old.toEpochDay())}${l.end.drop(10)}" else if (end < d) "" else l.end
        return l.copy(end = next) to "$d${v.drop(10)}"
    }

    private fun points(e: FolderEntry, l: Leg, text: String, sent: LocalDate): List<Point> {
        val quoted = FolderCheck.find(text, e.quote) != null; val near = if (quoted) e.quote else text; val out = ArrayList<Point>()
        val day = FolderCheck.date(e.value) ?: return out; val time = FolderCheck.time(e.value)
        // The day of a row of a table stands above it.
        val head = if (FolderDates.find(near, text).isEmpty() && quoted) text.substring(0, FolderCheck.find(text, e.quote)!!.first) else near
        val seen = FolderDates.find(head, text).let { s -> if (head === near) s else s.takeLast(1) }
        if (seen.isNotEmpty() && !(if (head === near) FolderCheck.day("$day", near, sent, paper = text) else seen.any { it.names(day) })) {
            val days = seen.flatMap { s -> listOfNotNull(dated(s.year ?: day.year, s.month, s.day), if (s.unsure) dated(s.year ?: day.year, s.day, s.month) else null) }.filter { it != day }.distinct().take(MOST)
            if (days.isNotEmpty()) out += Point("day", TripFrame.short(day), either(seen.map { head.substring(it.at.first, it.at.last + 1).trim() }), days.map { d -> TripFrame.short(d) to { x: Leg, v: String -> onDay(x, v, d) } }, guess = !PlanCheck.dayIn(e.value, text))
        }
        fun times(s: String) = s.lines().flatMap { PlanCheck.timesIn(it) }.map { it.first }.distinct()
        fun rows(s: Spot) = if (s.name.isEmpty() && s.code.isEmpty()) "" else text.lines().filter { r -> s.name.isNotEmpty() && r.contains(s.name, true) || s.code.isNotEmpty() && FolderCheck.has(r, s.code) }.joinToString("\n")
        val ends = FolderCheck.time(l.end) ?: runCatching { LocalTime.parse(l.end.removePrefix("T")) }.getOrNull()
        if (time == null || !FolderCheck.clock(near, time)) {
            val said = (times(near).ifEmpty { if (time == null && l.moves) times(rows(l.from)) else emptyList() } - setOfNotNull(time, ends)).take(MOST)
            if (said.isNotEmpty()) out += Point("time", time?.toString() ?: "no sure time", either(said.map { "$it" }), said.map { t -> "$t" to { x: Leg, v: String -> x to at(v, t) } }, open = time == null)
            else if (time != null) out += Point("time", "$time", "not there", listOf(OUT to { x: Leg, v: String -> x to v.take(10) }))
        }
        val small = Regex("\\s+").replace(text, " ")
        fun stands(s: String) = small.contains(Regex("\\s+").replace(s, " "), true)
        fun there(s: Spot) = !s.known || (if (s.code.isNotEmpty()) FolderCheck.has(text, s.code) || s.name.isNotEmpty() && stands(s.name) else s.name.isEmpty() || stands(s.name))
        // A booking that has no place and no name left would vanish from the trip.
        fun gone(what: String, read: String, x: Leg) { out += Point(what, read, "not there", if (x.from.known || x.to.known || x.name.isNotEmpty()) listOf(OUT to { y, v -> y.copy(number = if (what == "number") "" else y.number, name = if (x.name.isEmpty()) "" else y.name, from = if (x.from.known) y.from else Spot(), to = if (x.to.known) y.to else Spot()) to v }) else emptyList()) }
        if (l.number.isNotEmpty() && !Leg.plain(small).contains(Leg.plain(l.number))) gone("number", l.number, l.copy(number = ""))
        if (l.name.isNotEmpty() && !stands(l.name)) gone(if (l.type == Leg.CAR) "company" else "name", l.name, l.copy(name = ""))
        if (!there(l.from)) gone("place", l.from.shown, if (there(l.to)) l.copy(from = Spot()) else l.copy(from = Spot(), to = Spot()))
        if (!there(l.to) && l.to.shown != l.from.shown) gone("place", l.to.shown, l.copy(to = Spot()))
        if (out.isEmpty() && ends == null) {
            val last = FolderCheck.date(l.end)
            val said = (if (l.moves) times(rows(l.to)) else if (last != null) times(text.lines().filter { r -> FolderDates.find(r, text).any { it.names(last) } }.joinToString("\n")) else emptyList()).minus(setOfNotNull(time)).take(MOST)
            if (said.isNotEmpty()) out += Point(if (l.moves) "arrival" else "time of the end", "no sure time", either(said.map { "$it" }), said.map { t -> "$t" to { x: Leg, v: String -> x.copy(end = last?.let { "${it}T$t" } ?: if (time != null && t > time) "${v.take(10)}T$t" else "T$t") to v } }, open = true)
        }
        return out
    }

    private fun dated(y: Int, m: Int, d: Int): LocalDate? = runCatching { LocalDate.of(y, m, d) }.getOrNull()
    private fun either(l: List<String>) = l.distinct().take(MOST).joinToString(" or ")
}
