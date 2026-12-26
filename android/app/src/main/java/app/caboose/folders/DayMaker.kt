package app.caboose.folders

import app.caboose.place.PlaceText
import kotlinx.serialization.Serializable
import java.time.LocalDate
import app.caboose.place.Spot as Point

/** What the person wants of a day. Times are "09:30" or blank, [by] is a [Leave.By] or blank, and [most] is how many places, 0 for the usual. */
@Serializable data class DayWish(val words: String = "", val start: String = "", val end: String = "", val by: String = "", val most: Int = 0)

/**
 * A place that can go into a plan. [stay] is in minutes. [hours] stand word by word on the page [url] of [site], read on [seen]. [must]: the
 * person named it. [own] is the entry of a stop that they put on the day without a time. [wish]: the search that brought it, one for each
 * thing that the person wants. [holiday]: 2 when the day is one in that country, 1 when it is next to one.
 */
@Serializable data class DayPlace(val name: String, val address: String = "", val lat: Double, val lon: Double, val stay: Int = 60, val meal: Boolean = false, val outside: Boolean = false,
    val hours: String = "", val site: String = "", val url: String = "", val seen: String = "", val must: Boolean = false, val own: Long = 0, val wish: String = "", val holiday: Int = 0) {
    val spot get() = Point(lat, lon)
    fun open(on: LocalDate) = OpenHours.of(hours, on, holiday == 2)
}

/**
 * Makes the plan of a day out of places that were looked up: which of them fit, in which order and when. No model has a say in it, and
 * [faults] checks every plan again by other steps before anybody sees it. Pure. The iPhone app has the same rules, and both read
 * day-maker.json. See docs/design/day-plan.md.
 */
object DayMaker {
    /**
     * Something of the day that stays: a booking, or a stop with a time that the person put there. One has to be there at [at] and is free again
     * at [until], both in minutes of the day. [margin] is how long before it one is there. Not [hard]: one can come later, as to a check-in.
     */
    class Fixed(val name: String, val at: Int, val until: Int, val into: Point?, val out: Point?, val hard: Boolean, val margin: Int, /** The rental car is there on the way to it, and on the way on from it. */ val carTo: Boolean = false, val carOn: Boolean = false, val table: Boolean = false, val booked: Boolean = true, /** The booking says when. */ val timed: Boolean = true, val moves: Boolean = false)
    /** The day as code sees it. [notes] say what of it is not known. */
    class Frame(val day: LocalDate, val start: Int, val end: Int, val begin: Point?, val fixed: List<Fixed>, val sunset: Int?, val last: Leave.By?, /** The car is there before anything else. */ val car: Boolean, val notes: List<String> = emptyList(), /** The hours in which it rains. */ val wet: Set<Int> = emptySet(), /** What a travel service said, by [Leave.way]. */ val ways: Map<String, Leave.Go> = emptyMap(), /** Why the day begins no earlier: "You land at 13:00". */ val since: String = "")
    /** [place] is the index in the pool, and [about] and [way] are minutes. */
    class Placed(val place: Int, val about: Int, val way: Int, val by: Leave.By)
    class Left(val place: Int, val why: String)
    class Made(val stops: List<Placed>, val left: List<Left>)
    /** A stop as it stands on the day, for [faults]. */
    class Stand(val name: String, val about: Int, val stay: Int, val spot: Point?, val hours: String, val outside: Boolean, val holiday: Int = 0)
    class Fault(val stop: Int, val words: String)

    private const val STEP = 5
    /** Between two stops, before a booking, and as long as one waits for a door to open. */
    private const val SLACK = 15; private const val BEFORE = 30; private const val WAIT = 45
    /** A way that is not known, since a booking has no address that the phone finds. */
    private const val UNKNOWN = 30
    private const val DAY = 24 * 60
    /** From the landing to the street, with the bags, and from a boat or a train. */
    private fun off(l: Leg) = when (l.type) { Leg.FLIGHT -> 60; Leg.BOAT -> 30; else -> 15 }
    private const val START = 9 * 60 + 30; private const val END = 18 * 60 + 30
    private val meals = listOf(11 * 60 + 30..14 * 60, 17 * 60 + 30..20 * 60 + 30)
    /** Places that are looked at together, and those that go into a plan where the person says no number. */
    const val POOL = 8; const val MOST = 4
    private const val CLOSE_M = 300.0

    fun minutes(clock: String): Int? = FolderTrip.clock(clock)?.let { it.toSecondOfDay() / 60 }

    // ---- the frame ----

    /** The day [d] with its bookings and the stops that stay. [now] are the minutes of today, or null for another day. */
    fun frame(d: TripStops.DayPlan, wish: DayWish, now: Int?, wet: Set<Int> = emptySet(), ways: Map<String, Leave.Go> = emptyMap(), /** Stops of the plan that stay where they are. */ kept: Set<Long> = emptySet()): Frame {
        val fixed = ArrayList<Fixed>(); val notes = ArrayList<String>(); var begin = d.begin; var first: Int? = null; var car = d.driven.firstOrNull() == true
        d.items.forEachIndexed { i, x ->
            if (!x.holds) return@forEachIndexed
            val (into, out) = d.places.getOrNull(i) ?: (null to null); val at = x.at / 60; val on = d.driven.getOrNull(i + 1) == true; val to = d.driven.getOrNull(i) == true
            // A plan that Caboose made is made anew, and a stop without a time goes into it.
            if (x.stop != null) { if (x.stop.about != null && (!x.stop.mark.made || x.stop.entry.id in kept)) fixed += Fixed(x.name, at, at + (x.stop.mark.stay ?: 60), into, out, true, SLACK, to, on, booked = false); return@forEachIndexed }
            val s = x.row!!.stop; val l = s.leg; val time = if (x.row.ends) s.endTime else s.time
            // Who leaves a stay begins the day there, when they have to be out.
            if (l.type == Leg.STAY && x.row.ends) { if (fixed.isEmpty()) { begin = out ?: begin; first = time?.let { at }; car = on }; return@forEachIndexed }
            if (l.type == Leg.STAY) { fixed += Fixed(x.name, at, at + 20, into, out, false, 0, to, on); return@forEachIndexed }
            if (time == null) { notes += "The time of ${called(x)} is not known."; fixed += Fixed(called(x), at, at + 60, into, out, false, 0, to, on, timed = false); return@forEachIndexed }
            val end = if (x.row.ends || l.type == Leg.CAR) null else s.endTime?.let { e -> if ((s.endDay ?: s.day) > d.day) DAY else (e.toSecondOfDay() / 60).takeIf { it > at } }
            if (l.moves && end == null && !x.row.ends && s.endTime == null) notes += "When ${called(x)} arrives is not known, so the times after it are a guess."
            val until = end ?: (at + when { l.type == Leg.CAR -> 30; l.moves -> 4 * 60; else -> 90 })
            fixed += Fixed(called(x), at, minOf(if (l.moves) until + off(l) else until, DAY), into, out, true, when (l.type) { Leg.FLIGHT -> 120; else -> BEFORE }, to, on, l.type == Leg.TABLE, moves = l.moves)
        }
        var start = minutes(wish.start) ?: first?.takeIf { it in 7 * 60..13 * 60 } ?: START
        // Nobody is there before the journey of the night comes in, or before the first journey of a trip.
        var since = ""
        fun comes(words: String, from: Int) { if (from > start) { start = from; since = words; notes += "$words, so the day begins after that." } }
        fun lands(l: Leg, at: Int) = "You ${if (l.type == Leg.FLIGHT) "land" else "arrive"} at ${TripStops.clock(at)}"
        d.landed?.let { if (it.at >= DAY) { start = DAY; since = "You are still on the way" } else comes(lands(it.leg, it.at), up(it.at + off(it.leg))) }
        if (d.home) fixed.firstOrNull { it.hard }?.takeIf { it.moves }?.let { x -> d.items.first { it.holds && it.row?.stop?.leg?.moves == true }.row!!.stop.let { s -> comes(if (s.endTime == null || x.until >= DAY) "You leave at ${TripStops.clock(x.at)}" else lands(s.leg, x.until - off(s.leg)), up(x.until)) } }
        if (now != null && now + SLACK > start) start = up(now + SLACK, 10)
        // What is over by then only says where the person is.
        while (fixed.isNotEmpty() && fixed[0].at < start) { val f = fixed.removeAt(0); begin = f.out; car = f.carOn; if (f.hard) start = maxOf(start, f.until) }
        val end = minutes(wish.end)?.takeIf { it > start } ?: END
        return Frame(d.day, start, end, begin, fixed, d.sunset()?.let { it.toSecondOfDay() / 60 }, Leave.By.entries.firstOrNull { it.name == wish.by } ?: d.last, car, notes, wet, ways, since)
    }
    private fun called(x: TripStops.Item): String = x.row!!.stop.let { s -> if (s.leg.type == Leg.TABLE && s.leg.name.isNotEmpty()) s.leg.name else x.name }
    /** Minutes of the day that nothing is booked in, at most, between the start and the end of [f]. **Plan this day** stands on a day with three hours of them. */
    fun free(f: Frame): Int = rooms(f).max()
    /** The free minutes before each fixed booking, without the way to it and its margin, and those after the last one. */
    private fun rooms(f: Frame): List<Int> {
        var t = f.start; var at = f.begin; var car = f.car
        return f.fixed.filter { it.hard }.map { x -> (minOf(x.at - x.margin - way(f, at, x.into, x.carTo).minutes, f.end) - t).also { t = maxOf(t, x.until); at = x.out; car = x.carOn } } + (f.end - t)
    }

    private fun up(m: Int, step: Int = STEP) = (m + step - 1) / step * step
    /** A way. [metres] is 0 where it is not known. [words] are blank where there is nothing to say of it. */
    class To(val minutes: Int, val by: Leave.By, val metres: Double = 0.0, /** A travel service said it, in so many minutes. */ val said: Int? = null) { val words get() = if (metres <= CLOSE_M) "" else (if (said == null) "About " else "") + "${Leave.span(said ?: minutes)} ${by.words}" }
    private fun way(f: Frame, a: Point?, b: Point?, car: Boolean): To {
        if (a == null || b == null) return To(UNKNOWN, if (car) Leave.By.CAR else f.last ?: Leave.By.TRANSIT)
        val m = PlaceText.distance(a, b); if (m <= CLOSE_M) return To(STEP, Leave.By.FOOT, m)
        val by = TripStops.by(m, car, f.last); val go = f.ways[Leave.way(a, b, by)]
        // A bus that goes early takes as long as its place in the timetable makes one wait.
        return if (go != null) To(maxOf(go.minutes, go.before), by, m, go.minutes) else To(Leave.estimate(m, by), by, m)
    }

    // ---- the plan ----

    /**
     * The best plan of [f] out of [pool], where an earlier place counts for more. Every order is tried, since there are few. [was] is the order
     * that the person knows, by the index in the pool: a change of the plan keeps to it where it can. The places after the first [core] were left
     * out before, and come in only where there is room beside the others.
     */
    fun make(f: Frame, pool: List<DayPlace>, most: Int = MOST, was: List<Int> = emptyList(), core: Int = pool.size): Made {
        val use = pool.take(POOL); val head = (0 until minOf(core, use.size)).toList(); var best = best(f, use, head, most, was); var all = head
        if (head.size < use.size && best.size < most) best(f, use, use.indices.toList(), most, was).let { d -> if (d.size > best.size && best.all { b -> d.any { it.place == b.place } }) { best = d; all = use.indices.toList() } }
        // Nobody stands in the rain where another order of as many places is dry.
        if (f.wet.isNotEmpty() && rain(stands(Made(best, emptyList()), use), f.wet) != null) best(f, use, all, most, was, true).let { d -> if (d.size >= best.size && best.all { !use[it.place].must || d.any { x -> x.place == it.place } }) best = d }
        val got = best.map { it.place }.toSet()
        return Made(best, use.indices.filter { it !in got }.map { Left(it, why(f, use, it, best.map { s -> use[s.place] }, most)) })
    }

    private fun best(f: Frame, pool: List<DayPlace>, from: List<Int>, most: Int, was: List<Int>, /** No place outside in the rain. */ dry: Boolean = false): List<Placed> {
        val opens = pool.map { it.open(f.day) }; var best = emptyList<Placed>(); var top = Int.MIN_VALUE
        val path = ArrayList<Placed>(); val used = BooleanArray(pool.size)
        /** [t] is when the person is free at [at]. [moved]: a stop came since the last booking. [eaten]: a meal is in it. */
        fun go(t: Int, at: Point?, car: Boolean, next: Int, moved: Boolean, fresh: Boolean, worth: Int, eaten: Boolean) {
            val fix = f.fixed.getOrNull(next)
            // Of two that are about as good, the one that is done earlier.
            if (fix == null) { val all = worth - (path.lastOrNull()?.let { (it.about + pool[it.place].stay - f.start) / 8 } ?: 0); if (all > top) { top = all; best = path.toList() } }
            else {
                val w = way(f, at, fix.into, fix.carTo).minutes
                if (!moved || !fix.hard || t + w + fix.margin <= fix.at) go(if (fix.hard) maxOf(fix.until, t) else maxOf(t + w, fix.at) + 20, fix.out, fix.carOn, next + 1, false, false, worth - w, eaten)
            }
            if (path.size >= most) return
            for (i in from) {
                if (used[i]) continue
                val p = pool[i]; val o = opens[i]; if (o.closed || o.shuts && !p.must || p.meal && eaten) continue
                val w = way(f, at, p.spot, car); val come = up(t + w.minutes + if (fresh) 0 else SLACK)
                var s = come
                if (p.meal) s = maxOf(s, meals.firstOrNull { m -> come <= m.last && f.fixed.none { it.table && it.at in m.first - 120..m.last + 120 } }?.first ?: continue)
                s = o.first(s, p.stay) ?: continue
                // In the rain one can also go there when it is over.
                val after = if (p.outside && f.wet.isNotEmpty()) (s until f.end step STEP).firstOrNull { x -> (x / 60..(x + p.stay - 1) / 60).none { it in f.wet } } else null
                for (s in listOfNotNull(s, after).distinct()) {
                // Before the first stop nobody waits: one leaves later.
                val idle = s - come; if (!(fresh && next == 0) && idle > WAIT || !o.holds(s, p.stay) || s + p.stay > f.end || fix != null && s >= fix.at) continue
                if (p.outside && f.sunset != null && s + p.stay > f.sunset) continue
                val wet = if (p.outside) (s / 60..(s + p.stay - 1) / 60).count { it in f.wet } else 0; if (dry && wet > 0) continue
                // One of each thing that they want counts before a second one of the same.
                val first = i in was || p.wish.isNotEmpty() && path.none { pool[it.place].wish == p.wish }
                val turned = was.indexOf(i).let { n -> if (n < 0) 0 else path.count { was.indexOf(it.place) > n } }
                used[i] = true; path += Placed(i, s, w.minutes, w.by)
                go(s + p.stay, p.spot, car, next, true, false, worth + (if (p.must) 2_000 else 260 - 12 * i) + (if (first) 150 else 0) - w.minutes - idle / (if (fresh && next == 0) 8 else 2) - 40 * wet - 15 * turned, eaten || p.meal)
                path.removeAt(path.size - 1); used[i] = false
                }
            }
        }
        go(f.start, f.begin, f.car, 0, false, true, 0, false)
        return best
    }

    /** Why the place [i] is not in the plan. */
    private fun why(f: Frame, pool: List<DayPlace>, i: Int, others: List<DayPlace>, most: Int): String {
        val p = pool[i]; val o = p.open(f.day); val day = FolderTrip.on(f.day).substringBefore(' ')
        if (o.closed) return "Closed on $day"
        if (o.shuts && !p.must) return "Its page speaks of $day as a closed day"
        fun fits(q: DayPlace, g: Frame = f) = best(g, listOf(q), listOf(0), 1, emptyList()).isNotEmpty()
        if (fits(p)) return if (others.isEmpty()) "No time for it" else if (p.meal && others.any { it.meal }) "One place to eat is in the plan already" else if (others.size >= most) "The plan has ${if (others.size == 1) "a place" else "${others.size} places"} already" else "No room for it beside the others"
        if (p.hours.isNotEmpty() && fits(p.copy(hours = ""))) return if (o.known) "Open ${o.words}, which does not fit" else "Its hours do not fit"
        if (p.outside && fits(p.copy(outside = false))) return "It is dark before you can be there"
        if (p.meal && fits(p.copy(meal = false))) return "No time to eat there that fits"
        val next = f.fixed.firstOrNull { it.hard }
        return if (next == null) "No time for it" else "Not enough time before ${next.name} at ${TripStops.clock(next.at)}"
    }

    // ---- the check ----

    /**
     * What does not hold of [stops], in the order of their times, on the day [f]. It goes along the clock and knows nothing of how the plan was
     * made. [strict]: with the margins of a new plan. Without it only what cannot work any more counts, as after a booking moved.
     */
    fun faults(f: Frame, stops: List<Stand>, strict: Boolean): List<Fault> {
        val out = ArrayList<Fault>(); val sorted = stops.withIndex().sortedBy { it.value.about }
        for ((n, x) in sorted.withIndex()) {
            val s = x.value; val end = s.about + s.stay; fun no(words: String) { if (out.none { it.stop == x.index }) out += Fault(x.index, words) }
            // Along the clock from the stop before, or from where the day begins, over what is booked between.
            val prior = sorted.getOrNull(n - 1)?.value; val between = f.fixed.filter { it.at <= s.about && (prior == null || it.at >= prior.about) }
            var t = prior?.let { it.about + it.stay } ?: if (strict || f.since.isNotEmpty()) f.start else 0; var at = if (prior != null) prior.spot else f.begin; var car = f.fixed.lastOrNull { it.at <= (prior?.about ?: -1) }?.carOn ?: f.car; var name = prior?.name
            for (x in between) { if (!x.hard && !strict) continue; t = if (x.hard) maxOf(t, x.until) else maxOf(t + way(f, at, x.into, x.carTo).minutes, x.at) + 20; at = x.out; car = x.carOn; name = "${x.name} at ${TripStops.clock(x.at)}" }
            if ((name != null || strict || f.since.isNotEmpty()) && s.about < t + way(f, at, s.spot, car).minutes + if (strict && name != null) SLACK else 0) no(if (name == null) f.since.ifEmpty { "Earlier than the day begins" } else "Too soon after $name")
            val next = f.fixed.firstOrNull { it.at >= s.about && it !in between }; val after = sorted.getOrNull(n + 1)?.value
            if (next != null && next.hard && (after == null || after.about >= next.at) && end + way(f, s.spot, next.into, next.carTo).minutes + (if (strict) next.margin else 0) > next.at) no("Not enough time before ${next.name} at ${TripStops.clock(next.at)}")
            f.fixed.firstOrNull { it.hard && it.at < end && it.until > s.about }?.let { no("${it.name} is at ${TripStops.clock(it.at)}") }
            if (!OpenHours.of(s.hours, f.day, s.holiday == 2).holds(s.about, s.stay)) no("Not open then")
            if (strict && s.outside && f.sunset != null && end > f.sunset) no("Dark by then")
            if (strict && end > f.end) no("Later than the day ends")
        }
        return out
    }
    fun stands(made: Made, pool: List<DayPlace>) = made.stops.map { s -> pool[s.place].let { Stand(it.name, s.about, it.stay, it.spot, it.hours, it.outside, it.holiday) } }

    /** Hours of rain as a stop of [stops] outside meets them: its index and the hour. */
    fun rain(stops: List<Stand>, wet: Set<Int>): Pair<Int, Int>? = stops.withIndex().firstNotNullOfOrNull { (i, s) -> if (!s.outside) null else (s.about / 60..(s.about + s.stay - 1) / 60).firstOrNull { it in wet }?.let { i to it } }

    /** A line of the day in its order: the index of a booking or of a stop of the plan, and the way to it. */
    class Step(val fixed: Int, val stop: Int, val to: To, val from: Point?, val into: Point?)
    fun steps(f: Frame, made: Made, pool: List<DayPlace>): List<Step> {
        val out = ArrayList<Step>(); var at = f.begin; var car = f.car; var n = 0
        fun fixed() { val x = f.fixed[n]; out += Step(n++, -1, way(f, at, x.into, x.carTo), at, x.into); at = x.out; car = x.carOn }
        made.stops.forEachIndexed { i, s -> while (n < f.fixed.size && f.fixed[n].at <= s.about) fixed(); val p = pool[s.place].spot; out += Step(-1, i, way(f, at, p, car), at, p); at = p }
        while (n < f.fixed.size) fixed()
        return out
    }

    // ---- a plan in use ----

    /** The stops of the day [d] that Caboose planned, with where they are. */
    fun held(d: TripStops.DayPlan): List<Pair<PlannedStop, Stand>> = d.items.mapIndexedNotNull { i, x -> x.stop?.takeIf { it.mark.made && it.about != null }?.let { s -> s to Stand(s.name, x.at / 60, s.mark.stay ?: 60, d.places.getOrNull(i)?.first, s.mark.hours, s.mark.outside, s.mark.holiday) } }
    /** What of the plan of [d] cannot work any more, as after a booking moved. */
    fun broken(d: TripStops.DayPlan): List<Pair<PlannedStop, String>> = held(d).let { l -> faults(frame(d, DayWish(start = "00:00"), null), l.map { it.second }, false).map { l[it.stop].first to it.words } }

    /** The rain that a stop outside of the plan of [d] meets, and the times that keep all of its stops and miss the rain. [times] is empty where there are none. */
    class Rain(val stop: PlannedStop, val hour: Int, val times: Map<Long, String>)
    fun rain(d: TripStops.DayPlan, wet: Set<Int>, now: Int?): Rain? {
        val all = held(d); val ahead = all.filter { now == null || it.second.about > now }; val (i, hour) = rain(ahead.map { it.second }, wet) ?: return null
        val pool = ahead.map { (s, x) -> x.spot?.let { p -> DayPlace(s.name, s.address, p.lat, p.lon, x.stay, s.mark.meal, x.outside, x.hours, holiday = x.holiday) } ?: return Rain(ahead[i].first, hour, emptyMap()) }
        // The day goes on from where one is before the first of them, in time to be there as planned.
        val n = d.items.indexOfFirst { it.stop === ahead[0].first }; val from = (0 until n).lastOrNull { d.items[it].holds }?.let { d.places[it].second } ?: d.begin
        val start = ahead[0].second.let { it.about - way(frame(d, DayWish(), null), from, it.spot, d.driven[n]).minutes }.coerceAtLeast(0)
        val f = frame(d, DayWish(start = TripStops.clock(start)), now, wet, kept = (all - ahead.toSet()).map { it.first.entry.id }.toSet())
        val made = make(f, pool, pool.size)
        val good = made.stops.size == pool.size && rain(stands(made, pool), wet) == null && faults(f, stands(made, pool), true).isEmpty()
        return Rain(ahead[i].first, hour, if (good) made.stops.associate { ahead[it.place].first.entry.id to TripStops.clock(it.about) } else emptyMap())
    }

    /** The planned stop that is next on the day [d] at [now], when it comes before the [booked] thing, which takes over an hour before its time. */
    fun next(d: TripStops.DayPlan, now: Int, booked: Int?): TripStops.Item? = d.items.firstOrNull { it.stop?.about != null && it.at / 60 > now - SLACK }?.takeIf { booked == null || it.at / 60 < booked && now < booked - 60 }

    /** When a person sets off to the first place of the plan on the day [d], for "an hour later". Empty without a plan. */
    fun begun(d: TripStops.DayPlan): String = d.items.firstOrNull { it.stop?.mark?.made == true }?.let { i -> minutes(i.stop!!.mark.about)?.let { TripStops.clock(maxOf(it - (i.way?.minutes ?: 0), 0)) } }.orEmpty()
    /** The long drives of [d]: the name of where each leads, and about how many km. By the distance, since the estimate of the time is a careful one. */
    fun drives(d: TripStops.DayPlan): List<Pair<String, Int>> {
        var at = d.begin; val out = ArrayList<Pair<String, Int>>()
        d.items.forEachIndexed { i, x ->
            if (!x.holds) return@forEachIndexed; val (into, leave) = d.places.getOrNull(i) ?: (null to null); val a = at
            if (d.driven.getOrNull(i) == true && a != null && into != null) PlaceText.distance(a, into).let { if (it >= LONG_M) out += x.name to ((it * 1.4 / 10_000 + 0.5).toInt() * 10) }
            if (leave != null) at = leave
        }
        return out
    }
    private const val LONG_M = 100_000.0
    /** True when the person has a car on [d] and its booking calls it electric. A hybrid is not: it goes on without a plug. */
    fun electric(d: TripStops.DayPlan, stops: List<Stop>): Boolean = d.driven.any { it } && stops.any { s -> s.leg.let { l -> l.type == Leg.CAR && !l.cancelled && d.day >= s.day && d.day <= (s.endDay ?: s.day) && "${s.entry.words} ${l.name} ${l.number} ${s.entry.quote}".let { electric.containsMatchIn(it) && !hybrid.containsMatchIn(it) } } }
    private val electric = Regex("(?i)(?<!\\p{L})(electric|elektro\\p{L}*|elektrisch\\p{L}*|elbil|el-bil|électrique|eléctrico|elettric[ao]|elétrico|EV|BEV)(?!\\p{L})")
    private val hybrid = Regex("(?i)hybrid|híbrid|ibrid")

    /** What stands over **Plan this day**: "Nothing planned until 19:00". Blank where the day has no three hours in a row left, so nothing is offered. */
    fun gap(f: Frame, booked: Boolean = false): String {
        val rooms = rooms(f); if (rooms.max() < ROOM) return ""
        val hard = f.fixed.filter { it.hard }; val first = hard.firstOrNull() ?: return if (booked || f.fixed.isNotEmpty()) "Nothing planned besides what is booked" else "Nothing planned yet"
        return if (rooms.first() >= ROOM) "Nothing planned until ${TripStops.clock(first.at)}" else hard.last().let { if (rooms.last() >= ROOM) "Nothing planned after ${TripStops.clock(it.until)}" else "Hours are free between the bookings" }
    }
    private const val ROOM = 180
}
