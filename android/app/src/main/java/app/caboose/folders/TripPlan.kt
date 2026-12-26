package app.caboose.folders

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A night or a hop that nothing in the folder covers. The app names what is missing, never what to book. */
class TripGap(val kind: String, val day: LocalDate, val place: String, val words: String) {
    /** What **I have a place** keeps in [TripData.hidden]. */
    val key get() = "$kind:$place|$day"
    /** Only a night can be hidden by the person; a hop waits for Plan the way there. */
    val canHide get() = kind == NIGHT
    companion object { const val NIGHT = "night"; const val HOP = "hop" }
}

/** A day of the page. [bookings] are the ids with a row that day, [hop] the way that makes it a hop day, when there is one. */
class TripPlanDay(val day: LocalDate, val bookings: List<Long>, val hop: Long?, val gaps: List<TripGap>) {
    val free get() = bookings.isEmpty()
}

/** One stop with its days: "Selvhaven, Wed 23 to Sat 26 Dec". */
class TripSection(val stop: TripTown, val title: String, val days: List<TripPlanDay>)

/** Where in the trip a day is: [name] is before, during or after, and [line] and [where] are what the page says. */
class TripPhase(val name: String, val line: String, val where: String) {
    companion object { const val BEFORE = "before"; const val DURING = "during"; const val AFTER = "after" }
}

/**
 * The days of a trip by stop, with free days, hop days and gaps. Pure, so both phones give the same from the same cases in
 * `trips.json`. See "The day plan" and "Stops" in `docs/design/trip-folder.md`. Distances are not known to the app yet: two stops with
 * other names are far apart, and a way is near a stop when it names that town. No home town is set, so the way there and back is not
 * asked about.
 */
class TripPlan(val sections: List<TripSection>, val gaps: List<TripGap>) {
    /** The section that holds [day], or null. */
    fun section(day: LocalDate) = sections.firstOrNull { s -> s.days.any { it.day == day } }

    companion object {
        /** What the phase line says before the trip, during it and after. [today] is the date at the place of the trip. */
        fun phase(frame: TripFrame, plan: TripPlan, today: LocalDate): TripPhase {
            val a = frame.first ?: return TripPhase("", "", ""); val b = frame.last ?: a
            if (frame.month) return TripPhase("", "", "")
            if (today < a) { val off = ChronoUnit.DAYS.between(today, a); return TripPhase(TripPhase.BEFORE, if (off == 1L) "Starts tomorrow" else "Starts in $off days", "") }
            if (today > b) return TripPhase(TripPhase.AFTER, "", "")
            val n = ChronoUnit.DAYS.between(a, today) + 1; val all = ChronoUnit.DAYS.between(a, b) + 1
            val i = plan.sections.indexOfFirst { sec -> sec.days.any { it.day == today } }
            val at = plan.sections.getOrNull(i)?.stop; val left = plan.sections.getOrNull(i - 1)?.stop?.place.orEmpty()
            val where = if (at != null && left.isNotEmpty() && at.from == today && Leg.plain(left) != Leg.plain(at.place)) "$left to ${at.place} today" else at?.place.orEmpty()
            return TripPhase(TripPhase.DURING, "Day $n of $all, ${TripFrame.short(today)}", where)
        }

        /** The days of [frame] while nothing is booked, so that they can be planned. Empty while its days are not known. */
        fun bare(frame: TripFrame): TripPlan {
            val a = frame.first; val b = frame.last
            if (frame.month || a == null || b == null || b < a) return TripPlan(emptyList(), emptyList())
            val town = frame.stops.singleOrNull { !it.cancelled } ?: TripTown("", a, b, "", emptyList(), false)
            val days = generateSequence(a) { it.plusDays(1) }.takeWhile { it <= b }.map { TripPlanDay(it, emptyList(), null, emptyList()) }.toList()
            return TripPlan(listOf(TripSection(town, listOf(town.place, TripFrame.span(a, b, a)).filter { it.isNotEmpty() }.joinToString(", "), days)), emptyList())
        }

        /** [bookings] of the folder under the stops of [frame]. [hidden] are the keys of gaps the person hid. */
        fun of(frame: TripFrame, bookings: List<TripBooking>, hidden: List<String>): TripPlan {
            val held = frame.stops.filter { !it.cancelled && it.from != null }.sortedWith(compareBy({ it.from }, { it.to ?: it.from }))
            if (held.isEmpty()) return TripPlan(emptyList(), emptyList())
            val dated = bookings.filter { b ->
                val a = b.day ?: return@filter false
                val z = b.endDay?.takeIf { it >= a } ?: a
                !TripSearch.apart(frame, a, z)
            }
            val by = dated.associateBy { it.id }
            fun rows(b: TripBooking) = listOfNotNull(b.day, b.endDay?.takeIf { (b.leg.type == Leg.STAY || b.leg.type == Leg.CAR) && it > b.day!! })
            val days = (listOfNotNull(frame.first.takeIf { !frame.month }, frame.last.takeIf { !frame.month }).let { r -> if (r.size == 2) generateSequence(r[0]) { it.plusDays(1) }.takeWhile { it <= r[1] }.toList() else emptyList() } +
                dated.flatMap(::rows) + held.flatMap { s -> listOfNotNull(s.from, s.to) }).distinct().sorted()
            fun stopOf(d: LocalDate) = held.lastOrNull { it.from!! <= d } ?: held.first()
            fun covers(b: TripBooking, d: LocalDate) = b.day!! <= d && d < (b.endDay?.takeIf { it > b.day } ?: b.day.plusDays(1))
            val ways = dated.filter { !it.leg.cancelled && it.leg.moves }.sortedWith(compareBy({ it.day }, { it.time }, { it.id }))
            val cars = dated.filter { !it.leg.cancelled && it.leg.type == Leg.CAR }

            /** The way from [a] to [b] on the hop day [d]: it leaves near the one and arrives near the other, on that day or the day [a] is left. */
            fun hopWay(a: TripTown, b: TripTown, d: LocalDate) = ways.firstOrNull { w -> (w.day == d || w.day == a.to) && TripFrame.same(TripFrame.town(w.leg.from), a.place) && TripFrame.same(TripFrame.town(w.leg.to), b.place) }
            val out = ArrayList<TripGap>()
            fun gapsOf(i: Int, d: LocalDate): List<TripGap> {
                val s = held[i]; val l = ArrayList<TripGap>()
                if (s.to != null && d >= s.from!! && d < s.to && s.bookings.none { id -> by[id]?.let { b -> !b.leg.cancelled && b.leg.type == Leg.STAY && covers(b, d) } == true })
                    l += TripGap(TripGap.NIGHT, d, s.place, "No stay booked for ${TripFrame.short(d)} in ${s.place}")
                if (i > 0 && d == s.from && !TripFrame.same(held[i - 1].place, s.place)) {
                    val a = held[i - 1]
                    if (hopWay(a, s, d) == null && cars.none { c -> c.day!! <= d && d <= (c.endDay ?: c.day) })
                        l += TripGap(TripGap.HOP, d, "${a.place}>${s.place}", "No way from ${a.place} to ${s.place} yet, ${TripFrame.short(d)}")
                }
                return l.filter { !it.canHide || it.key !in hidden }.also { out += it }
            }
            val sections = held.mapIndexed { i, s -> i to s }.map { (i, s) ->
                val mine = days.filter { stopOf(it) === s }
                val plan = mine.map { d ->
                    val hop = if (i > 0 && d == s.from) hopWay(held[i - 1], s, d)?.id else null
                    TripPlanDay(d, dated.filter { d in rows(it) }.map { it.id }.sorted(), hop, gapsOf(i, d))
                }
                val title = listOf(s.place, s.from?.let { f -> TripFrame.span(f, s.to ?: f, frame.first ?: f) }.orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")
                TripSection(s, title, plan)
            }
            return TripPlan(sections, out.sortedBy { it.day })
        }
    }
}

/** When a trip folder closes by itself. See "How it ends" in `docs/design/trip-folder.md`. */
object TripClose {
    /** Days after the last day, with nothing open. */
    const val AFTER = 14L
    /** Days after the day of something still open, such as a refund or a promise. */
    const val OPEN = 30L

    /**
     * The day the folder closes: 14 days after [last], or 30 days after the latest day of what is still open, whichever is later. [open]
     * are the days of what is open, null for one that has no day: it stays open until it is answered, so there is no day. Null too when
     * [receipts] wait to be added or set aside.
     */
    fun day(last: LocalDate?, open: List<LocalDate?>, receipts: Boolean): LocalDate? {
        if (last == null || receipts || open.any { it == null }) return null
        return (listOf(last.plusDays(AFTER)) + open.filterNotNull().map { it.plusDays(OPEN) }).max()
    }

    /** True when the folder closes by [today]. */
    fun due(last: LocalDate?, today: LocalDate, open: List<LocalDate?>, receipts: Boolean): Boolean = day(last, open, receipts)?.let { !today.isBefore(it) } == true
}

/** What the reminders of a trip folder know of the trip: its frame, and how many receipts wait. */
class Journey(val frame: TripFrame, val receipts: Int) {
    /** The trip as a notice names it: "Selvhaven", or "Selvhaven to Tindvik" with several stops. */
    val name: String get() = frame.towns.let { if (it.size > 1) "${it.first()} to ${it.last()}" else frame.places }
}
