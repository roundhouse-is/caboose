package app.caboose.folders

import app.caboose.place.Located
import app.caboose.place.PlaceText
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan
import app.caboose.place.Spot as Point

/**
 * What makes an address of the folder a planned stop, kept in [FolderEntry.plan]: the day it is [on], the time it is [about] or blank, and
 * [turn], the second of the day at which the person put one without a time. A stop of a plan that Caboose [made] also holds the minutes to
 * [stay] and what the checks of [DayMaker] need when a booking moves. Version 0.20.0 and older read none of it and show the address
 * in Numbers. An entry of the kind [Leg.KIND] with one more mark would ring there like a booking.
 */
@Serializable
data class StopMark(val on: String = "", val about: String = "", val turn: Int? = null, val made: Boolean = false, val stay: Int? = null,
    /** The opening hours as the page of the place gives them, word by word, the host of that page and the day it was read. */
    val hours: String = "", val site: String = "", val seen: String = "", val outside: Boolean = false, val meal: Boolean = false, /** As in [DayPlace.holiday]. */ val holiday: Int = 0) {
    val text: String get() = json.encodeToString(this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun of(e: FolderEntry): StopMark? = if (e.kind != "number" || "\"on\"" !in e.plan) null else runCatching { json.decodeFromString<StopMark>(e.plan) }.getOrNull()?.takeIf { FolderCheck.date(it.on) != null }
    }
}

/** A place that the person wants to go to on a day of the trip. It is no booking: nothing rings for it, and nothing of the trip follows from it. */
class PlannedStop(val entry: FolderEntry, val mark: StopMark) {
    val day: LocalDate = FolderCheck.date(mark.on)!!
    val about: LocalTime? = FolderTrip.clock(mark.about)
    val name get() = entry.words
    /** Blank when the person gave the name alone. */
    val address get() = entry.value.takeIf { it != entry.words }.orEmpty()
}

/**
 * The planned stops of a trip among its bookings: their order, the ways between them, the sunset and what goes to the maps app. Pure: it asks
 * nobody. The iPhone app has the same rules, and both read stops.json. See docs/design/day-plan.md.
 */
object TripStops {
    /** How to get to a stop from the one before. [from] is the stay where the day begins, or blank. */
    data class Way(val minutes: Int, val by: Leave.By, val from: String = "", /** A travel service said it. */ val said: Boolean = false) {
        val words get() = (if (said) "" else "About ") + "${Leave.span(minutes)} ${by.words}" + if (from.isEmpty()) "" else " from $from"
    }
    /** A line of the day: a booking or a planned stop. [at] is the second of the day that puts it in order. */
    class Item(val row: TripRow?, val stop: PlannedStop?, val at: Int, val way: Way? = null) {
        val holds get() = row?.stop?.leg?.cancelled != true
        /** As the menu of a stop beside it names it. */
        val name: String get() = stop?.name ?: row!!.stop.let { s -> if (row.ends && s.leg.type == Leg.STAY) "the check-out" else if (row.ends) "the return of the car" else if (s.leg.type == Leg.STAY && s.leg.name.isNotEmpty()) s.leg.name else s.leg.title(s.entry.words) }
    }
    /** Where a flight, a train or a boat of an earlier day comes in, called [name], and at which minute of the day. The whole day is gone while it is still under way. */
    class Landed(val leg: Leg, val at: Int, val spot: Point?) { val name get() = leg.to.name.ifEmpty { leg.to.code }.ifEmpty { "where you arrive" } }
    /** A way for the maps app over [places]. The first of them is number [first] of the day. [from] is the place before it, or blank for where the person is. */
    data class Route(val first: Int, val places: List<String>, val from: String, val by: String) {
        /** The words on its button. [only]: the whole day is in it. */
        fun label(only: Boolean) = if (only) "Open the day in Maps" else if (places.size == 1) "Open place $first in Maps" else "Open places $first to ${first + places.size - 1} in Maps"
    }

    /** A day with its lines in order. [zone] is the one of the place, or blank. [car]: the person has a rental car for a part of the day. */
    class DayPlan(val day: LocalDate, val items: List<Item>, val zone: String, private val spot: Point?, private val car: Boolean, internal val last: Leave.By?,
        /** Where the day begins, and for each line where one comes to and where one leaves it. [driven]: whether the car is there on the way to a line, with one more for after the last. */
        val begin: Point? = null, /** The journey over night that ends on the day. */ val landed: Landed? = null, /** No stay and no journey is before the day, so it begins at home. */ val home: Boolean = false, val places: List<Pair<Point?, Point?>> = emptyList(), val driven: List<Boolean> = emptyList()) {
        val planned get() = items.any { it.stop != null }
        private fun clocks(phone: ZoneId) = Zones.of(zone) ?: phone

        /** What the menu of a stop does one step [later] or earlier: the marks that change, by the id of the entry. Empty where there is no step left. */
        fun moved(id: Long, later: Boolean): Map<Long, StopMark> {
            val i = items.indexOfFirst { it.stop?.entry?.id == id }; val s = items.getOrNull(i)?.stop ?: return emptyMap()
            if (s.about != null) {
                val m = s.about.toSecondOfDay() / 60 + if (later) STEP else -STEP
                return if (m in 0 until DAY / 60) mapOf(id to s.mark.copy(about = clock(m))) else emptyMap()
            }
            val rest = items.filterIndexed { n, _ -> n != i }
            // Between two at the same time there is no room, so it goes on past both.
            for (n in if (later) i + 1..rest.size else i - 1 downTo 0) {
                val low = rest.getOrNull(n - 1)?.at ?: -1; val high = rest.getOrNull(n)?.at ?: DAY
                if (high - low < 2) continue
                // The others without a time keep the place that they have now.
                return items.filter { it.stop != null && it.stop.about == null && it.stop.mark.turn == null }.associate { it.stop!!.entry.id to it.stop.mark.copy(turn = it.at) } + (id to s.mark.copy(turn = (low + high) / 2))
            }
            return emptyMap()
        }
        /** What the menu says of that step: "About 10:40", or "Before Hotel Brygga". Blank where there is none. */
        fun step(id: Long, later: Boolean): String {
            val mark = moved(id, later)[id] ?: return ""; if (mark.about.isNotEmpty()) return "About ${mark.about}"
            val rest = items.filter { it.stop?.entry?.id != id }; val turn = mark.turn!!
            return if (later) "After ${rest.last { it.at < turn }.name}" else "Before ${rest.first { it.at > turn }.name}"
        }

        /** True when the time of a line has passed. "About" gives it an hour, and one without a time has the whole day. */
        fun past(i: Item, now: Instant, phone: ZoneId): Boolean {
            val t = if (i.stop != null) i.stop.about else if (i.row!!.ends) i.row.stop.endTime else i.row.stop.time; val z = clocks(phone)
            return now > (if (t != null) day.atTime(t).atZone(z).toInstant().plus(LEEWAY) else day.plusDays(1).atStartOfDay(z).toInstant())
        }

        /** What is left of the day for the maps app, which takes [most] places between the start and the end. A train or a flight ends one way, and the next begins after it. */
        fun routes(now: Instant, phone: ZoneId, most: Int, town: String): List<Route> {
            if (!planned) return emptyList()
            val legs = arrayListOf(ArrayList<String>())
            items.filter { it.holds && !past(it, now, phone) }.forEachIndexed { n, i ->
                val r = i.row; val l = r?.stop?.leg
                if (l?.moves == true) { legs += ArrayList<String>(); return@forEachIndexed }
                // The day begins at the stay that it leaves.
                if (n == 0 && r?.ends == true && l?.type == Leg.STAY) return@forEachIndexed
                val to = if (i.stop != null) where(i.stop, town) else if (l!!.type == Leg.CAR) l.directions(r.ends) else (if (r.ends) l.last.address else "").ifEmpty { l.from.address }
                if (to.isNotBlank() && legs.last().lastOrNull() != to) legs.last() += to
            }
            if (legs.sumOf { it.size } < 2) return emptyList()
            val ways = items.mapNotNull { it.way }; var n = 1
            val by = if (car || last == Leave.By.CAR) "driving" else if (ways.isNotEmpty() && ways.all { it.by == Leave.By.FOOT }) "walking" else ""
            return legs.flatMap { leg -> leg.chunked(most + 1).mapIndexed { k, places -> Route(n, places, if (k == 0) "" else leg[k * (most + 1) - 1], by).also { n += places.size } } }
        }

        /** When the sun sets at the place where the day ends. Null where no place or its zone is known, or where it does not set. */
        fun sunset(): LocalTime? = spot?.let { p -> Zones.of(zone)?.let { sunset(day, p, it) } }
    }

    private const val DAY = 24 * 60 * 60
    /** Minutes that Earlier and Later move a time. */
    private const val STEP = 30
    private val LEEWAY: Duration = Duration.ofHours(1)
    /** Nearer than this there is no way to speak of, and a way of more minutes is a journey of its own. */
    private const val CLOSE_M = 300.0; private const val WALK_M = 1_500.0; private const val LONG_WALK = 60; private const val MOST = 4 * 60
    fun clock(m: Int) = "%02d:%02d".format(m / 60, m % 60)

    /** The planned stops in [entries], in the order they were added. */
    fun of(entries: List<FolderEntry>): List<PlannedStop> = entries.filter { !it.gone }.sortedWith(compareBy({ it.at }, { it.id })).mapNotNull { e -> StopMark.of(e)?.let { PlannedStop(e, it) } }
    /** A new stop, as **Add** on a day makes it. [address] can be blank. */
    fun entry(folder: Long, name: String, address: String, day: LocalDate, about: String, at: Long) = FolderEntry(folderId = folder, kind = "number", label = "address", words = name, value = address.ifBlank { name },
        quote = "", source = FolderEntry.ADDED, sourceId = 0L, at = at, plan = StopMark("$day", about).text)
    /** [s] with what the form of the person says. [stands] is the second of its day at which it stands: there it stays without its time, and on another day it finds its place anew. */
    fun changed(s: PlannedStop, name: String, address: String, day: LocalDate, about: String, stands: Int): FolderEntry {
        val turn = if (day != s.day || about.isNotEmpty()) null else if (s.mark.about.isNotEmpty()) stands else s.mark.turn
        return s.entry.copy(words = name.trim(), value = address.trim().ifEmpty { name.trim() }, plan = StopMark("$day", about, turn).text)
    }
    /** What the page says of the change from [s] to [new]. Blank where nothing changed. */
    fun said(s: PlannedStop, new: FolderEntry): String {
        val day = FolderCheck.date(StopMark.of(new)!!.on)!!
        return if (day != s.day) "Moved to ${FolderTrip.on(day)}" else if (new == s.entry) "" else "Saved"
    }
    /** What the lookup and the maps app are asked for. A name alone is looked for in the town of that day. */
    fun where(s: PlannedStop, town: String) = if (s.address.isEmpty() && town.isNotEmpty() && !s.name.contains(town, true)) "${s.name}, $town" else s.entry.value
    /** True when [leg], booked as [words], is the place that the person planned as [s]. Then it stands once, as the booking, and comes back when that is cancelled. */
    fun same(s: PlannedStop, leg: Leg, words: String, known: Leave.Known = Leave.Known(), town: String = ""): Boolean {
        val b = booking(leg, words, known); val says = b.says(s.name, s.address, known.spots[where(s, town)])
        // The person put it there and booked it later under another name. Of two places in one house that a plan has, both stay.
        return says >= PlaceAlike.Says.LIKELY || says == PlaceAlike.Says.MAYBE && !s.mark.made && s.address.isNotEmpty() && Leg.plain(leg.from.address) == Leg.plain(s.address)
    }
    fun booking(leg: Leg, words: String, known: Leave.Known) = PlaceAlike.Booking(leg, words, Leave.point(leg.from.address, leg.from.lat, leg.from.lon, known))
    /** How one gets about over [metres]: by the rental car while it is there, else the way chosen [last], else on foot when it is near. Nobody drives to the [desk] where the car waits. */
    fun by(metres: Double, driven: Boolean, last: Leave.By?, desk: Boolean = false): Leave.By =
        if (driven) Leave.By.CAR else last?.takeIf { !(desk && it == Leave.By.CAR) && (it != Leave.By.FOOT || Leave.estimate(metres, it) <= LONG_WALK) } ?: if (metres <= WALK_M) Leave.By.FOOT else Leave.By.TRANSIT

    /** The addresses of a day whose places and zones the ways and the sunset need. */
    fun addresses(day: LocalDate, rows: List<TripRow>, stops: List<PlannedStop>, trip: FolderTrip?, town: String): List<String> {
        val (a, z) = stays(day, trip); val l = listOfNotNull(a, z).map { it.leg } + rows.map { it.stop.leg }
        return (stops.filter { it.day == day }.map { where(it, town) } + (l + listOfNotNull(landing(day, trip)?.first?.leg)).flatMap { listOf(it.from, it.to) }.filter { it.lat == 0.0 && it.lon == 0.0 || it.zone.isEmpty() }.map { it.address } + town).filter { it.isNotBlank() }.distinct()
    }

    /** The stays of the night before [day] and of the night after it. */
    private fun stays(day: LocalDate, trip: FolderTrip?): Pair<Stop?, Stop?> {
        val l = trip?.stops.orEmpty().filter { it.leg.type == Leg.STAY && !it.leg.cancelled }; fun end(s: Stop) = s.endDay ?: s.day.plusDays(1)
        return l.lastOrNull { it.day < day && end(it) >= day } to l.lastOrNull { it.day <= day && end(it) > day }
    }

    /** The journey of an earlier day that comes in on [day], and at which minute, or is under way all through it. An arrival without its day is the first such time after the start. */
    private fun landing(day: LocalDate, trip: FolderTrip?): Pair<Stop, Int>? = trip?.stops.orEmpty().filter { it.leg.moves && !it.leg.cancelled && it.day < day }.mapNotNull { s ->
        val on = s.endDay ?: s.endTime?.let { e -> s.time?.let { if (e < it) s.day.plusDays(1) else s.day } } ?: return@mapNotNull null
        if (on < day) null else s to if (on > day) DAY / 60 else (s.endTime?.toSecondOfDay() ?: (DAY / 2)) / 60
    }.maxByOrNull { it.second }

    /**
     * The [rows] of [day] with its planned [stops]. A stop with a time stands at that time, and one that the person moved where they put it. One
     * without either goes where it makes the way of the day the shortest, or to the end while its place is not known.
     */
    fun day(day: LocalDate, rows: List<TripRow>, stops: List<PlannedStop>, trip: FolderTrip?, known: Leave.Known, town: String): DayPlan {
        val last = known.last; val (morning, night) = stays(day, trip)
        fun looked(address: String) = known.spots[address]?.let { Located(it, known.zones[address].orEmpty()) }
        fun at(s: Spot) = Leave.point(s.address, s.lat, s.lon, known)?.let { Located(it, s.zone.ifEmpty { known.zones[s.address].orEmpty() }) }
        fun stay(s: Stop?) = s?.let { at(it.leg.from) ?: at(it.leg.last) }
        /** Where the person is when they come to [i], or with [out] when they leave it. */
        fun spot(i: Item, out: Boolean): Located? {
            if (i.stop != null) return looked(where(i.stop, town))
            val l = i.row!!.stop.leg
            return if (l.moves) at(if (out) l.to else l.from) else if (l.type == Leg.CAR) at(l.branch(i.row.ends)) else (if (i.row.ends) at(l.last) else null) ?: at(l.from)
        }
        val landed = landing(day, trip)?.let { (s, t) -> Landed(s.leg, t, at(s.leg.to)?.spot) }
        /** Where the day begins: where a journey over night comes in, else at the stay. */
        val first = if (landed != null) landed.spot else stay(morning)?.spot
        val items = ArrayList<Item>(); var top = 0
        // A booking without a time is at noon, as in the days of the trip, and a check-out begins the day.
        for (r in rows) { val t = if (r.ends) r.stop.endTime else r.stop.time; top = maxOf(top, t?.toSecondOfDay() ?: if (r.ends && r.stop.leg.type == Leg.STAY) 0 else DAY / 2); items += Item(r, null, top) }
        val mine = stops.filter { s -> s.day == day && rows.none { same(s, it.stop.leg, it.stop.entry.words, known, town) } }
        mine.mapNotNull { s -> (s.about?.toSecondOfDay() ?: s.mark.turn?.coerceIn(0, DAY - 1))?.let { Item(null, s, it) } }.sortedBy { it.at }.forEach { i -> items.add(items.indexOfFirst { it.at > i.at }.let { if (it < 0) items.size else it }, i) }
        for (s in mine.filter { it.about == null && it.mark.turn == null }) {
            val p = looked(where(s, town))?.spot; var best = items.size; var least = Double.MAX_VALUE
            if (p != null) for (n in items.size downTo 0) {
                val a = if (n == 0) first else spot(items[n - 1], true)?.spot; val b = (if (n == items.size) stay(night) else spot(items[n], false))?.spot
                val more = if (a != null && b != null) PlaceText.distance(a, p) + PlaceText.distance(p, b) - PlaceText.distance(a, b) else PlaceText.distance(a ?: b ?: continue, p)
                if (more < least - 1) { least = more; best = n }
            }
            items.add(best, Item(null, s, ((items.getOrNull(best - 1)?.at ?: 0) + (items.getOrNull(best)?.at ?: (DAY - 1))) / 2))
        }
        val cars = trip?.stops.orEmpty().filter { it.leg.type == Leg.CAR && !it.leg.cancelled }
        /** Whether the person has a rental car on the way to line [n]. */
        fun driven(n: Int) = cars.any { c ->
            val end = c.endDay ?: c.day; val got = items.indexOfFirst { it.row?.stop === c && !it.row.ends }; val back = items.indexOfFirst { it.row?.stop === c && it.row.ends }
            (c.day < day || c.day == day && got in 0 until n) && (end > day || end == day && (back < 0 || back >= n))
        }
        fun way(n: Int): Way? {
            val i = items[n]; if (!i.holds) return null
            val before = items.take(n).lastOrNull { it.holds }; val a = (if (before != null) spot(before, true)?.spot else first) ?: return null; val b = spot(i, false)?.spot ?: return null
            val metres = PlaceText.distance(a, b); if (metres <= CLOSE_M) return null
            // Nobody drives to the desk where the car waits.
            val desk = i.row?.let { it.stop.leg.type == Leg.CAR && !it.ends } == true
            val by = by(metres, driven(n), last, desk)
            val go = known.ways[Leave.way(a, b, by)]
            return Way(go?.minutes ?: Leave.estimate(metres, by), by, if (before != null) "" else landed?.name ?: morning!!.leg.name.ifEmpty { "where you stay" }, go != null).takeIf { it.minutes <= MOST }
        }
        val shown = if (items.none { it.stop != null }) items else items.mapIndexed { n, i -> Item(i.row, i.stop, i.at, way(n)) }
        val held = shown.filter { it.holds }; val journey = held.indexOfLast { it.row?.stop?.leg?.moves == true }
        // After a flight nothing from before it says where the evening is, and a stay that was left says nothing of the next one.
        val here = held.drop(maxOf(journey, 0)); val stayed = journey < 0 && (night == null || night === morning)
        val end = here.reversed().firstNotNullOfOrNull { spot(it, true) } ?: stay(night) ?: (if (journey < 0) stay(morning) else null) ?: looked(town)
        val booked = here.mapNotNull { i -> i.row?.takeIf { !(it.ends && it.stop.leg.type == Leg.STAY) }?.stop?.leg }.map { l -> if (l.moves) l.to.zone else l.from.zone.ifEmpty { l.last.zone } }
        val zone = sequenceOf(booked.lastOrNull(), night?.leg?.from?.zone, end?.zone, booked.lastOrNull { it.isNotEmpty() }, morning?.takeIf { stayed }?.leg?.from?.zone, trip?.zoneOn(day)).firstOrNull { !it.isNullOrEmpty() }.orEmpty()
        return DayPlan(day, shown, zone, end?.spot, items.indices.any(::driven), last, first, landed, morning == null && landed == null && trip?.stops.orEmpty().none { it.leg.moves && !it.leg.cancelled && it.day < day },
            items.map { spot(it, false)?.spot to spot(it, true)?.spot }, (0..items.size).map(::driven))
    }

    /**
     * When the sun sets on [day] at [p], on the clocks of [zone], by the equations of the NOAA solar calculator. Null where it does not set, and
     * where [zone] cannot be the one of the place.
     */
    fun sunset(day: LocalDate, p: Point, zone: ZoneId): LocalTime? {
        fun rad(x: Double) = Math.toRadians(x)
        fun deg(x: Double) = Math.toDegrees(x)
        val days = ChronoUnit.DAYS.between(LocalDate.of(2000, 1, 1), day) - 0.5
        /** In minutes after midnight UTC, with the sun as it stands at the minute [t]. */
        fun set(t: Double): Double? {
            val c = (days + t / 1440) / 36_525
            val long = 280.46646 + c * (36_000.76983 + c * 0.0003032); val m = rad(357.52911 + c * (35_999.05029 - 0.0001537 * c)); val e = 0.016708634 - c * (0.000042037 + 0.0000001267 * c)
            val centre = sin(m) * (1.914602 - c * (0.004817 + 0.000014 * c)) + sin(2 * m) * (0.019993 - 0.000101 * c) + sin(3 * m) * 0.000289
            val node = rad(125.04 - 1934.136 * c); val seen = rad(long + centre - 0.00569 - 0.00478 * sin(node))
            val tilt = rad(23 + (26 + (21.448 - c * (46.815 + c * (0.00059 - c * 0.001813))) / 60) / 60 + 0.00256 * cos(node))
            val high = asin(sin(tilt) * sin(seen)); val y = tan(tilt / 2).let { it * it }; val l = rad(long)
            val equation = 4 * deg(y * sin(2 * l) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * l) - 0.5 * y * y * sin(4 * l) - 1.25 * e * e * sin(2 * m))
            val angle = cos(rad(90.833)) / (cos(rad(p.lat)) * cos(high)) - tan(rad(p.lat)) * tan(high)
            return if (angle < -1 || angle > 1) null else 720 - 4 * p.lon - equation + 4 * deg(acos(angle))
        }
        val at = set(set(1080 - 4 * p.lon) ?: return null) ?: return null
        val then = day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(floor(at + 0.5).toLong() * 60)
        if (abs(zone.rules.getOffset(then).totalSeconds / 3600.0 - p.lon / 15) > 3.5) return null
        return then.atZone(zone).toLocalTime()
    }
}
