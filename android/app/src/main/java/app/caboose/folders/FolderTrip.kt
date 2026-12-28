package app.caboose.folders

import app.caboose.mail.Mime
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One booking of a journey, as it stands after all mails. [before] and [endBefore] are the times that a later mail changed, else blank. */
class Stop(val entry: FolderEntry, val leg: Leg, val start: String, val before: String = "", val endBefore: String = "", /** As it was booked at first. */ val firstStart: String = start, val firstEnd: String = leg.end) {
    val day: LocalDate = FolderCheck.date(start)!!
    val time: LocalTime? = FolderCheck.time(start)
    /** When boarding begins, while nothing says when it leaves. */
    val boards: LocalTime? get() = if (time == null && leg.moves) FolderTrip.clock(leg.boards) else null
    /** The day of [boards]. A pass has the day of the flight, and what boards just before midnight leaves after it: a day too late would miss it. */
    val boardsDay: LocalDate get() = if (boards?.let { it >= EVE } == true) day.minusDays(1) else day
    /** True when [t] can be before the start of the same journey: on its day, or just before midnight for one that leaves just after it. */
    private fun ahead(t: LocalTime): Boolean = time?.let { t <= it || Duration.between(t, it).plusDays(1) <= Duration.ofHours(3) } ?: true
    private val shuts: LocalTime? get() = FolderTrip.clock(leg.closes)
    /** What the person has to check when boarding or the gate is after the start. No line of the trip stands for such a time. */
    val clash: String get() = if (!leg.moves) "" else boardsLate?.let { "Boarding is at $it and the ${if (leg.type == Leg.FLIGHT) "flight" else "journey"} leaves at $time. Check the times." }
        ?: shuts?.takeIf { !ahead(it) }?.let { "The gate closes at $it and the ${if (leg.type == Leg.FLIGHT) "flight" else "journey"} leaves at $time. Check the times." }.orEmpty()
    private val boardsLate: LocalTime? get() = FolderTrip.clock(leg.boards)?.takeIf { !ahead(it) }
    /** What the person has to check when [boards] is so late that the flight can leave after midnight, else blank. */
    val lateLine: String get() = boards?.takeIf { it >= LATE }?.let { "The flight is on ${TripFrame.short(day)}" + (if (it >= EVE) ", so boarding is the evening before." else ". When it leaves after midnight, boarding is the evening before.") + " Check the day on your pass." }.orEmpty()
    val endDay: LocalDate? get() = FolderCheck.date(leg.end)
    val endTime: LocalTime? get() = FolderCheck.time(leg.end) ?: FolderTrip.clock(leg.end)
    /** Two lines on the page: a stay on the day it begins and on the day it ends. */
    val returns get() = (leg.type == Leg.STAY || leg.type == Leg.CAR) && endDay != null
    val doubtful get() = !entry.sure
    /** "This ticket does not cover the 18:09 train to Tindvik. You need another one." */
    val coverLine get() = if (leg.notCovered) leg.coverLine(start) else ""
    /** This with what stands on the page of **Edit** and is not saved yet. */
    fun with(e: FolderEntry): Stop { val n = Leg.of(e) ?: return this; return if (FolderCheck.date(e.value) == null) this else Stop(e, leg.with(n, Bookings.sameStart(e.value, start)), e.value) }
    private companion object { val LATE: LocalTime = LocalTime.of(22, 30); val EVE: LocalTime = LocalTime.of(23, 30) }
}

/** A line of a day. [ends]: the stay or the rental ends here. */
class TripRow(val stop: Stop, val ends: Boolean, internal val at: Instant)
class TripDay(val day: LocalDate, val rows: List<TripRow>)

/** Something that the person has to be in time for. [at] puts it in order, and after [until] it is over. */
class Moment(val stop: Stop, val words: String, val day: LocalDate, val at: Instant, val until: Instant, /** The stay or the rental ends with it. */ val ends: Boolean = false, val role: String = "start", val time: String? = null, /** [time] is that of boarding, since nothing says when it leaves. */ val boards: Boolean = false)

/** A change that leaves less time between two parts of the journey. */
class Tight(val words: String, val arrives: Stop, val leaves: Stop, /** Minutes between the two, below zero when the second leaves first. */ val gap: Long = 0)

/**
 * The journey in the bookings of a folder. Every time is the one on the clocks of its place and is shown as the mail has it. Where the zone is
 * not known it says "local time". Then the zone of the last place that is known serves to put things in order, and for nothing else.
 */
class FolderTrip private constructor(internal val state: FolderState, val stops: List<Stop>, internal val home: ZoneId) {
    private val legs = stops.filter { !it.leg.cancelled }.ifEmpty { stops }

    private fun guess(d: LocalDate): ZoneId = stops.filter { it.leg.moves && !it.leg.cancelled && it.leg.to.zone.isNotEmpty() && (it.endDay ?: it.day) <= d }.maxByOrNull { it.endDay ?: it.day }?.let { Zones.of(it.leg.to.zone) } ?: home
    /** The zone of the place on [d], or blank while no booking says it. A stay that was left says nothing, and of two on one day the one that says a zone counts. */
    internal fun zoneOn(d: LocalDate): String = stops.filter { s -> s.day <= d && !s.leg.cancelled && !(s.leg.type == Leg.STAY && s.endDay?.let { it <= d } == true) }
        .map { s -> (s.endDay?.takeIf { it <= d } ?: s.day) to if (s.leg.moves) s.leg.to.zone else s.leg.from.zone }.maxWithOrNull(compareBy({ it.first }, { it.second.isNotEmpty() }))?.second.orEmpty()
    private fun at(t: LocalDateTime, zone: String) = t.atZone(Zones.of(zone) ?: guess(t.toLocalDate())).toInstant()

    internal fun begins(s: Stop): Instant {
        val t = at(s.boardsDay.atTime(s.time ?: s.boards ?: NOON), s.leg.from.zone)
        if (s.leg.type != Leg.STAY) return t
        // "From 15:00" does not mean before the landing of that day.
        return (legs.filter { it.leg.moves && it.endDay == s.day }.mapNotNull(::lands) + t).max()
    }
    private fun lands(s: Stop): Instant? = s.endDay?.let { d -> at(d.atTime(s.endTime ?: NOON), s.leg.last.zone) }
    /** When the ticket of [s] is over: two hours after it arrives, or without that time at the end of the day at the place. */
    internal fun ticketOver(s: Stop): Instant {
        val zone = s.leg.last.zone; val end = s.endTime
        // An arrival without its day is the first such time after the start.
        val arrives = if (end == null) null else if (s.endDay != null) lands(s) else if (s.time == null) null else at(s.day.atTime(end), zone).let { if (it < begins(s)) at(s.day.plusDays(1).atTime(end), zone) else it }
        return arrives?.plus(TICKET) ?: at((s.endDay ?: s.day).plusDays(1).atStartOfDay(), zone)
    }

    /** In the order of the journey. Who flies across the date line can have the same day twice. */
    val days: List<TripDay> = stops.flatMap { s -> listOfNotNull(if (s.leg.part == Leg.END) null else TripRow(s, false, begins(s)), if (s.returns) TripRow(s, true, lands(s)!!) else null) }
        .sortedWith(compareBy({ it.at }, { it.ends }, { it.stop.entry.id })).fold(ArrayList<Pair<LocalDate, ArrayList<TripRow>>>()) { out, r ->
            val d = if (r.ends) r.stop.endDay!! else r.stop.day
            out.apply { if (lastOrNull()?.first == d) last().second += r else add(d to arrayListOf(r)) }
        }.map { (d, r) -> TripDay(d, r) }

    private fun place(s: Spot, way: Boolean) = listOf(s.terminal.takeIf { it.isNotEmpty() }?.let { "terminal $it" }, s.gate.takeIf { it.isNotEmpty() }?.let { if (way) "gate $it" else "platform $it" }).filterNotNull().joinToString("") { ", $it" }

    private fun moments(s: Stop): List<Moment> {
        val l = s.leg; val end = { d: LocalDate, zone: String -> at(d.plusDays(1).atStartOfDay(), zone) }; val where = place(l.from, l.type == Leg.FLIGHT); val start = begins(s)
        val from = l.from.zone; val stop = s.time?.toString()?.let { " $it" }.orEmpty()
        fun clockText(t: LocalTime?) = t?.let { "%02d:%02d".format(it.hour, it.minute) }
        return when {
            l.moves -> listOfNotNull(
                clock(l.boards)?.let { t -> early(s, t)?.let { Moment(s, "Boarding $t$where", it.toLocalDate(), at(it, from), at(it, from), role = "boarding", time = t.toString()) } },
                clock(l.closes)?.let { t -> early(s, t)?.let { Moment(s, "Gate closes $t$where", it.toLocalDate(), at(it, from), at(it, from), role = "gate", time = t.toString()) } },
                Moment(s, listOf(l.title(s.entry.words) + (s.time?.let { " leaves $it" } ?: s.boards?.let { ", boarding $it" } ?: "") + where, if (l.notCovered) l.coverLine(s.start) else "").filter { it.isNotEmpty() }.joinToString(". "), s.boardsDay, start, if (s.time == null) end(s.day, from) else start, role = "departure", time = clockText(s.time ?: s.boards), boards = s.boards != null),
                lands(s)?.takeIf { s.endTime != null }?.let { Moment(s, (if (l.type == Leg.FLIGHT) "Lands " else "Arrives ") + s.endTime + (l.to.name.ifEmpty { l.to.code }.let { if (it.isEmpty()) "" else " in $it" }), s.endDay!!, it, it, role = "arrival", time = clockText(s.endTime)) },
            )
            l.type == Leg.STAY || l.type == Leg.CAR -> listOfNotNull(
                Moment(s, if (l.type == Leg.CAR) l.pickUp() + (s.time?.let { ", $it" } ?: "") else "Check in at ${l.name.ifEmpty { "your hotel" }}" + (s.time?.let { " from $it" } ?: ""), s.day, start,
                    // Nobody picks a car up hours after the time without a word, so the return comes up by itself.
                    if (l.type == Leg.CAR && s.time != null) minOf(end(s.day, from), start.plus(LATE)) else end(s.day, from), role = "start", time = clockText(s.time)),
                s.endDay?.let { d -> val t = s.endTime; Moment(s, (if (l.type == Leg.CAR) l.giveBack() else "Check out of ${l.name.ifEmpty { "your hotel" }}") + (t?.let { " by $it" } ?: ""), d, lands(s)!!, if (t == null) end(d, l.last.zone) else lands(s)!!, ends = true, role = "end", time = clockText(t)) },
            ).filter { it.ends || l.part != Leg.END }
            // Untimed other events stay on their day without appearing in Next.
            s.time == null -> emptyList()
            else -> listOf(Moment(s, l.title(s.entry.words) + stop, s.day, start, visited(s, start), role = "start", time = clockText(s.time)))
        }
    }

    /** When a visit is over: a table and most else two hours after it began, an event at its end or four hours later. */
    private fun visited(s: Stop, start: Instant): Instant =
        if (s.leg.type != Leg.EVENT) start.plus(VISIT) else lands(s)?.takeIf { s.endTime != null && it > start } ?: start.plus(VISIT).plus(VISIT)
    /** True when a visit that has begun gives way: the next booking of [others] is so near that it is time to go. */
    internal fun gives(m: Moment, others: List<Moment>, now: Instant): Boolean = m.stop.leg.type in Leg.visits && m.at <= now && others.any { it.stop !== m.stop && it.at > m.at && now >= it.at.minus(lead(it.stop.leg.type)) }

    /** The bookings that were cancelled, at the time at which they were booked. */
    internal fun lost(): List<Moment> = stops.filter { it.leg.cancelled && it.leg.part != Leg.END && !replaced(it) }.flatMap { s -> moments(s).filter { it.role == "departure" || it.role == "start" }.ifEmpty { listOf(untimed(s)) } }
    /** Another booking of that kind on about that day stands for the one that was cancelled, unless it goes elsewhere. */
    private fun replaced(s: Stop): Boolean = stops.any { o -> !o.leg.cancelled && o.leg.kin == s.leg.kin && kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(o.day, s.day)) <= 1 &&
        !(s.leg.moves && (s.leg.from.known && o.leg.from.known && !BookingTerms.near(s.leg.from, o.leg.from) || s.leg.to.known && o.leg.to.known && !BookingTerms.near(s.leg.to, o.leg.to))) }
    private fun untimed(s: Stop) = Moment(s, s.leg.title(s.entry.words), s.day, begins(s), at(s.day.plusDays(1).atStartOfDay(), s.leg.from.zone))

    /** "7 minutes to change in Kornmark" with the minutes, when the next journey leaves from where [s] arrives. */
    internal fun change(s: Stop): Pair<Long, String>? {
        if (!s.leg.moves || s.leg.cancelled) return null
        val then = legs.filter { it.leg.moves && it !== s && begins(it) > begins(s) && here(s.leg.to, it.leg.from) && together(s.leg, it.leg) }.minByOrNull(::begins) ?: return null
        val gap = gap(s.leg.end, then.start)?.takeIf { it in 0..CHANGE } ?: return null
        return gap to "${spoken(gap)} to change in ${s.leg.to.name.ifEmpty { s.leg.to.code }}"
    }

    /** The moments of every booking that holds, also those that are over. */
    internal fun moments(): List<Moment> = stops.filter { !it.leg.cancelled }.flatMap(::moments)
    /** True when the person said that [m] is done. */
    internal fun closed(m: Moment): Boolean {
        val role = Closing.role(m.role); if (role.isEmpty() || state.closings.isEmpty()) return false; val s = m.stop
        val day = if (m.ends) s.endDay ?: s.day else s.day; val time = (if (m.ends) s.endTime else s.time)?.toString()
        return state.closings.any { it.holds(role, s.leg, day, time, s.entry.words, state.chain(s.entry).map { e -> e.id }) }
    }
    /** The bookings of the kinds without a [Moment] when no mail gives a time: they still have a day. */
    internal fun timeless(): List<Moment> = stops.filter { !it.leg.cancelled && it.time == null && !it.leg.moves && it.leg.type != Leg.STAY && it.leg.type != Leg.CAR }
        .map(::untimed)
    /** When boarding of [s] begins, where it is also known when it leaves. */
    internal fun boarded(s: Stop): Instant? = clock(s.leg.boards)?.let { b -> early(s, b) ?: s.time?.let { s.day.atTime(b) } }?.let { at(it, s.leg.from.zone) }
    /** When [s] leaves, where that is known. */
    internal fun leaves(s: Stop): Instant? = s.time?.let { begins(s) }
    /** The last time the clocks show [t] before it leaves. */
    private fun early(s: Stop, t: LocalTime): LocalDateTime? = s.time?.let { if (t <= it) s.day.atTime(t) else s.day.minusDays(1).atTime(t).takeIf { _ -> Duration.between(t, it).plusDays(1) <= Duration.ofHours(3) } }

    /** What comes next, and what comes after that for another booking. Two with the same day, time and place are one line. */
    fun next(now: Instant): List<Moment> {
        val l = lines(now)
        val first = l.firstOrNull() ?: return emptyList()
        return listOfNotNull(first, l.firstOrNull { it.stop !== first.stop && it.stop.leg.let { a -> a.number.isEmpty() || a.number != first.stop.leg.number } })
    }

    /** All that is still to come, in its order. Two with the same day, time and place are one line. */
    internal fun lines(now: Instant): List<Moment> {
        val sorted = moments().filter { it.until > now && !closed(it) }.let { l -> l.filter { !gives(it, l, now) } }.sortedBy { it.at }
        fun placeOf(m: Moment): Spot { val l = m.stop.leg; val s = if (l.type == Leg.CAR && !m.ends) l.branch(false) else l.from; return if (s.known) s else s.copy(name = l.name) }
        fun samePlace(a: Spot, b: Spot) = (a.address.isNotEmpty() && b.address.isNotEmpty() && Leg.plain(a.address) == Leg.plain(b.address)) ||
            (a.name.isNotEmpty() && b.name.isNotEmpty() && Leg.plain(a.name) == Leg.plain(b.name))
        fun same(m: Moment, o: Moment) = m.day == o.day && m.at == o.at && (BookingTerms.oneVisit(m.stop.entry, o.stop.entry) || !BookingTerms.apart(m.stop.entry, o.stop.entry) &&
            (samePlace(placeOf(m), placeOf(o)) || samePlace(m.stop.leg.to, o.stop.leg.to)))
        return sorted.filterIndexed { i, m -> sorted.take(i).none { same(it, m) } }
    }

    /** The first of [days] that is not over yet. */
    fun current(now: Instant): Int = days.indexOfFirst { d -> d.rows.any { r -> val s = r.stop; val z = if (r.ends) s.leg.last.zone else s.leg.from.zone; now.atZone(Zones.of(z) ?: guess(d.day)).toLocalDate() <= (if (r.ends || s.returns) d.day else maxOf(d.day, s.endDay ?: d.day)) } }.let { if (it < 0) days.size else it }

    /** True from the day after the last one. */
    fun over(now: Instant): Boolean = legs.all { s -> val d = maxOf(s.day, s.endDay ?: s.day); now.atZone(Zones.of(s.leg.last.zone) ?: guess(d)).toLocalDate() > d }

    /** Two things that travel on from the same place, with less time between them than there was. */
    fun tight(now: Instant): List<Tight> {
        val ways = legs.filter { it.leg.moves && !it.leg.cancelled }.sortedBy(::begins)
        return ways.mapNotNull { a ->
            val b = ways.firstOrNull { b -> b !== a && begins(b) > begins(a) && here(a.leg.to, b.leg.from) && together(a.leg, b.leg) } ?: return@mapNotNull null
            val gap = gap(a.leg.end, b.start) ?: return@mapNotNull null; val first = gap(a.firstEnd, b.firstStart)
            if (begins(b) <= now || gap > DAY || !(gap < 0 || first != null && gap < first && gap < TIGHT)) return@mapNotNull null
            val t = "Your ${noun(a.leg)} arrives${b.leg.from.name.let { if (it.isEmpty()) "" else " in $it" }} at ${a.endTime}, and the ${if (b.leg.type == a.leg.type) "next ${noun(b.leg)}" else noun(b.leg)} leaves at ${b.time}."
            Tight(t + if (gap < 0) " That is before you arrive." else " That leaves ${spoken(gap)}." + first?.takeIf { it > 0 }?.let { " It was ${spoken(it)} before the change." }.orEmpty(), a, b, gap)
        }
    }
    private fun noun(l: Leg) = l.type
    private fun here(a: Spot, b: Spot) = if (a.code.isNotEmpty() && b.code.isNotEmpty()) a.code == b.code else a.name.isNotEmpty() && Leg.plain(a.name) == Leg.plain(b.name)
    private fun together(a: Leg, b: Leg): Boolean { val x = a.people.map { it.name }.filter { it.isNotBlank() }; val y = b.people.map { it.name }.filter { it.isNotBlank() }; return x.isEmpty() || y.isEmpty() || x.any { n -> y.any { Riders.same(n, it) } } }
    /** Both are times of one place, so no zone is needed. */
    private fun gap(end: String, start: String): Long? { val a = full(end) ?: return null; val b = full(start) ?: return null; return Duration.between(a, b).toMinutes() }
    private fun full(s: String) = FolderCheck.date(s)?.let { d -> FolderCheck.time(s)?.let(d::atTime) }

    /** Whose word it is, and that nobody looks at the board of the airport. */
    fun from(s: Stop): String {
        val board = if (s.leg.moves) " Check the board." else ""
        if (s.entry.added) return "You added this." + board
        if (s.entry.said) return "You said this in a chat on ${short(state.day(s.entry.at))}." + board
        if (s.entry.mine && !MissingTime.wrote(s.entry)) return "You wrote this." + board
        val m = state.mail(s.entry) ?: return ""
        if (m.isPaper) return (FolderPapers.title(m)?.let { "From the paper \"$it\"." } ?: "From a paper you added on ${state.day(m.at).format(monthDay)}.") + board
        // A rental's mail often comes from a team name, so the company the booking names says better whose it is.
        val who = if (s.leg.type == Leg.CAR && s.leg.name.isNotEmpty()) s.leg.name else m.senderName.ifBlank { Mime.domain(m.sender) }
        return "From ${if (m.own) "your own" else whose(who)} mail of ${short(state.day(m.at))}." + board
    }

    fun paper(s: Stop) = state.mail(s.entry)?.isPaper == true
    /** The bookings as [TripFrame] reads them, with the day of the mail each comes from. */
    fun booked(): List<TripBooking> = stops.map { s -> TripBooking(s.entry.id, s.leg, s.start, if (s.entry.added || s.entry.said || s.entry.mine) null else state.mail(s.entry)?.let { state.day(it.at) }) }
    /** The mails and papers that [s] comes from. */
    fun mails(s: Stop): Set<Long> = state.chain(s.entry).filter { it.source == FolderEntry.MAIL }.flatMap { e -> listOfNotNull(e.sourceId, state.mail(e)?.part?.takeIf { it != 0L }) }.toSet()

    fun said(now: Instant): String = next(now).firstOrNull()?.let { "Next: ${it.words}, on ${FolderState.on(it.day)}." }
        ?: if (stops.all { it.leg.cancelled }) "All bookings of this trip are cancelled." else if (over(now)) "This trip is over." else "Nothing more is booked for this trip."

    /**
     * Only appointments that the person wrote in: days at home, not a journey. One that a mail or a letter confirms counts, and so does one
     * over several days. They make no trip of a folder by themselves, see [FolderState.journey].
     */
    val ownDays: Boolean get() = stops.all { it.leg.type in Leg.visits && (it.leg.end.isEmpty() || it.leg.end.take(10) == it.start.take(10)) } && stops.count { !it.entry.added && !it.entry.said } < 2

    companion object {
        private val NOON = LocalTime.NOON
        private const val TIGHT = 120L
        /** How long after its time a rental can still be picked up. */
        private val LATE = Duration.ofHours(3)
        /** How long a ticket is still at hand after the arrival. */
        private val TICKET = Duration.ofHours(2)
        private const val DAY = 1_440L
        /** A longer stop between two journeys is no change. */
        private const val CHANGE = 180L
        private val VISIT = Duration.ofHours(2)
        /** How long before a booking the notice of the day comes, and when it is time to look at it. */
        internal fun lead(type: String): Duration = Duration.ofHours(if (type == Leg.FLIGHT) 3 else 1)
        private val brief = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH)
        private val monthDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        private val named = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
        fun short(d: LocalDate): String = d.format(brief)
        /** "Kestrel Cars' mail", "Casa Azulina's mail". */
        fun whose(name: String): String = if (name.endsWith("s") || name.endsWith("S")) "$name'" else "$name's"
        fun dayShort(d: LocalDate): String = d.format(monthDay)
        fun on(d: LocalDate): String = d.format(named)
        fun clock(s: String): LocalTime? = s.removePrefix("T").takeIf { it.length == 5 }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
        fun spoken(minutes: Long): String { val h = minutes / 60; val m = minutes % 60; return listOf(if (h == 0L) "" else if (h == 1L) "1 hour" else "$h hours", if (m == 0L && h > 0) "" else if (m == 1L) "1 minute" else "$m minutes").filter { it.isNotEmpty() }.joinToString(" ") }

        /** True when the booking [o] covers the part that [s]'s ticket says it does not. */
        private fun covers(o: Stop, oLeg: Leg, s: Stop, sLeg: Leg): Boolean {
            if (!o.entry.sure || oLeg.cancelled || !oLeg.moves || oLeg.notCovered || !sLeg.notCovered || o.day != s.day) return false
            if (oLeg.booking.isNotEmpty() && sLeg.booking.isNotEmpty() && Leg.plain(oLeg.booking) == Leg.plain(sLeg.booking)) return false
            fun place(l: Leg, from: Boolean): String { val p = if (from) l.from else l.to; return Leg.plain(p.name.ifEmpty { p.code }) }
            val of = place(oLeg, true); val ot = place(oLeg, false); val sf = place(sLeg, true); val st = place(sLeg, false)
            return of.isNotEmpty() && ot.isNotEmpty() && of == sf && ot == st
        }
        private fun coverPart(part: CoverPart, start: String, l: Leg): Boolean {
            if (FolderCheck.date(part.start) != FolderCheck.date(start)) return false
            fun same(a: String, b: String) = a.isNotBlank() && b.isNotBlank() && Leg.plain(a) == Leg.plain(b)
            return same(part.from, l.from.name.ifEmpty { l.from.code }) && same(part.to, l.to.name.ifEmpty { l.to.code })
        }

        /** True when [old] names another day or another time than [new]. The same day that only got its time did not move. [day] stands for a [new] without one. */
        private fun moved(old: String, new: String, day: LocalDate? = null): Boolean {
            fun time(s: String) = FolderCheck.time(s) ?: clock(s)
            val on = FolderCheck.date(new) ?: day
            return FolderCheck.date(old)?.let { on != null && it != on } == true || time(old)?.let { it != time(new) } == true
        }

        /** The journey, when at least two bookings that hold have a day and a place. With [least] 1 also a single one, to know when it is. */
        fun of(state: FolderState, home: ZoneId, least: Int = 2, doubts: Boolean = true): FolderTrip? {
            val stops = (if (doubts) state.planEntries else state.plans).mapNotNull { e ->
                val steps = state.chain(e).runningFold(null as Pair<String, Leg>?) { old, n -> val l = Leg.of(n) ?: return@runningFold old; if (old == null) n.value to l else FolderState.held(old.first, n.value).let { it to old.second.with(l, Bookings.sameStart(it, old.first)) } }.filterNotNull()
                val (start, leg) = steps.lastOrNull() ?: return@mapNotNull null
                if (FolderCheck.date(start) == null || !leg.from.known && !leg.to.known && leg.name.isEmpty()) return@mapNotNull null
                val before = steps.lastOrNull { moved(it.first, start) }?.first ?: e.was.takeIf { e.mine && FolderCheck.date(it) != null && moved(it, start) }.orEmpty()
                Stop(e, leg, start, before, steps.lastOrNull { moved(it.second.end, leg.end, FolderCheck.date(start)) }?.second?.end.orEmpty(), steps.first().first, steps.firstOrNull { it.second.end.isNotEmpty() }?.second?.end.orEmpty())
            }
            if (stops.size < least) return null
            val known = stops.flatMap { listOf(it.leg.from, it.leg.to) }.filter { it.zone.isNotEmpty() && it.name.isNotEmpty() }
            fun zoned(s: Spot, more: String): Spot = if (s.zone.isNotEmpty() || !s.known && more.isEmpty()) s else s.copy(zone = known.filter { k -> names(k.name).any { n -> holds("${s.name} ${s.address} $more", n) } }.map { it.zone }.distinct().singleOrNull().orEmpty())
            val paths = stops.map { s -> returned(found(state, s.entry, s.leg)).let { l -> l.copy(from = zoned(l.from, if (l.moves) "" else l.name), to = zoned(l.to, "")) } }
            return FolderTrip(state, stops.mapIndexed { i, s ->
                val l = paths[i]
                val done = state.coverSteps.any { e -> state.stepDone(e) && CoverPart.of(e.plan)?.let { coverPart(it, s.start, l) } == true }
                val covered = l.notCovered && (done || stops.indices.any { j -> j != i && state.leg(stops[j].entry)?.cancelled != true && covers(stops[j], paths[j], s, l) })
                val fixed = (if (covered) l.copy(notCovered = false, coverQuote = "") else l).let { if (state.leg(s.entry)?.cancelled == true) it.copy(cancelled = true) else it }
                Stop(s.entry, fixed, s.start, s.before, s.endBefore, s.firstStart, s.firstEnd)
            }, home)
        }
        /** A rental's branch with the address that [RentalBranch] found, while no mail gives one. */
        private fun found(state: FolderState, e: FolderEntry, l: Leg): Leg {
            if (l.type != Leg.CAR || l.from.address.isNotEmpty()) return l
            val p = state.place(e)?.takeIf { it.address.isNotEmpty() } ?: return l
            return l.copy(from = l.from.copy(name = l.from.name.ifEmpty { p.at }, address = p.address, hours = l.from.hours.ifEmpty { p.hours }, site = p.site, seen = p.on, lat = p.lat, lon = p.lon))
        }
        /** A rental that goes back to the desk where it began: what is known of that desk counts for the return too. Hours that were looked up stay with the address that was looked up. */
        private fun returned(l: Leg): Leg = if (l.type != Leg.CAR || !BookingTerms.oneDesk(l.to, l.from)) l else
            l.copy(to = l.to.copy(phone = l.to.phone.ifEmpty { l.from.phone }, hours = l.to.hours.ifEmpty { if (l.from.site.isEmpty()) l.from.hours else "" }, zone = l.to.zone.ifEmpty { l.from.zone }))
        /** "Lisbon Airport" is in Lisbon, so a hotel with that town in its address has the same clocks. */
        private fun names(s: String): List<String> = generateSequence(s.split(' ', '-', '/').filter { it.isNotEmpty() }) { it.dropLast(1) }.takeWhile { it.isNotEmpty() }.map { it.joinToString(" ") }.filter { it.length >= 4 }.toList()
        private fun holds(text: String, name: String) = Regex("(?<!\\p{L})${Regex.escape(name)}(?!\\p{L})", RegexOption.IGNORE_CASE).containsMatchIn(text)
    }
}
