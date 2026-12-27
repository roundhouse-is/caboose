package app.caboose.folders

import app.caboose.calendar.MomentCard
import app.caboose.place.Fix
import app.caboose.place.PlaceText
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import app.caboose.place.Spot as Point

/**
 * When to leave for a booking: from a start that is known and always named, with the travel time of a service or an estimate from the
 * distance. Without a start that can be trusted there is no word of it. Pure: it asks nobody. The iPhone app has the same rules, and both
 * read leave.json. See docs/design/on-the-ball.md.
 */
object Leave {
    /** How the person travels: the words on the card, and the name that the maps app has for it. */
    enum class By(val words: String, val label: String, val maps: String) { FOOT("on foot", "On foot", "walk"), CAR("by car", "By car", "drive"), TRANSIT("by public transport", "Public transport", "transit") }
    enum class Kind { HERE, BOOKING, STAY }
    /** [read]: when the position was read, for [Kind.HERE]. */
    data class Start(val kind: Kind, val name: String, /** Null when only the distance to the booking was kept. */ val spot: Point?, val metres: Double, val read: Instant? = null)
    /** A position that was read with the app open. In memory only. */
    data class Here(val spot: Point, val within: Double, val read: Instant) { constructor(f: Fix, now: Instant) : this(f.spot, f.within.toDouble(), now.minusMillis(f.ageMs)) }

    /** What a service said: [minutes] on the way, and [before] the time to be there the person has to go. [from] is the place it began at, or blank for a position, and [read] is then
     *  when that was read: the answer is for that one and for no later one. */
    @Serializable data class Answer(val by: By, val minutes: Int, val before: Int, val from: String = "", val asked: Long = 0, val read: Long = 0)
    /**
     * What is kept for one booking. Of a position there is only when it was [read] and how [far] it was, to 100 m: enough for the notice, and
     * nobody can read from it where the person was. [by] is the way that the person chose for this one.
     */
    @Serializable data class Kept(val until: Long, val answer: Answer? = null, val read: Long = 0, val far: Int = 0, val by: By? = null)
    /** Everything the rules look at beside the bookings. [spots]: where the addresses are. [last]: the way the person chose last. [asked]: the
     *  position that the answer of a way is for, in memory only like [here]. */
    data class Known(val spots: Map<String, Point> = emptyMap(), val kept: Map<String, Kept> = emptyMap(), val last: By? = null, val here: Here? = null, val asked: Map<String, Point> = emptyMap(),
        /** The time zones of [spots], where the lookup says them. */ val zones: Map<String, String> = emptyMap(), /** What a service said of the ways of a day, by [way]. */ val ways: Map<String, Go> = emptyMap())
    /** An answer for a way of a day: the [minutes] on it, and how long [before] the time to be there one has to go. */
    @Serializable data class Go(val minutes: Int, val before: Int, val at: Long = 0)
    /** The name of the way from [a] to [b]. */
    fun way(a: Point, b: Point, by: By) = "${place(a)}>${place(b)} $by"
    /** [leave] is when to go, on the clocks of [zone], the place of the booking, or of the phone when that is null. [far]: the trip changes its
     *  clocks, so the place is named. With [there] the person is at the place, and nothing else counts. [answered]: a service said it, also when it is [about]. */
    data class Plan(val start: Start, val by: By, val minutes: Int, val about: Boolean, val leave: Instant, val there: Boolean = false, /** The next booking close behind: "Then 17:40: Train to Nordhafen." */ val then: String = "",
        val answered: Boolean = false, val zone: String = "", val far: Boolean = false)

    /** So long after it was read a position is where the person is. */
    val FRESH: Duration = Duration.ofMinutes(30)
    /** And so long the way from there counts where no other start is known, with "about" and "from where you were at 09:12". The same as [FRESH] takes that away. */
    private val HOLDS = Duration.ofHours(4)
    /** So long after a booking the person is taken to come from there. */
    private val AFTER = Duration.ofHours(4)
    /** A way that takes longer is a journey of its own, or the start is wrong. */
    private const val MOST = 4 * 60
    /** The notice comes so long before it is time to go. */
    val READY: Duration = Duration.ofMinutes(10)
    private const val CLOSE_M = 300.0
    /** A position no sharper than this can be a wrong start for a service, and makes the estimate longer. */
    const val SHARP_M = 500.0
    private const val WALK_M = 1_500.0
    /** What it takes at a desk between two bookings. */
    private const val DESK = 15L
    private val THEN = Duration.ofHours(3)

    /** The name under which the way to [c] is kept: another time or another place is another way. */
    fun id(o: Ahead.One, to: Point) = "${o.key}${o.card.gateCloses.let { if (it.isEmpty()) "" else "/$it" }}@${place(to)}"
    /** Three decimals, about 100 m, as they go to the travel service. */
    fun place(p: Point) = "${three(p.lat)},${three(p.lon)}"
    private fun three(x: Double) = String.format(Locale.ROOT, "%.3f", floor(x * 1000 + 0.5) / 1000).let { if (it == "-0.000") "0.000" else it }

    fun point(address: String, lat: Double, lon: Double, k: Known): Point? = if (address.isBlank()) null else if (lat != 0.0 || lon != 0.0) Point(lat, lon) else k.spots[address]
    fun to(c: MomentCard.Card, k: Known): Point? = point(c.address, c.lat, c.lon, k)

    // ---- the parts ----

    /** Minutes at the airport before boarding, and before a flight leaves. */
    private const val BOARD = 90L; private const val FLY = 120L
    /** When the person has to be there: a margin before the booking, or null where there is nothing to hurry for. */
    fun due(c: MomentCard.Card, zone: ZoneId): Instant? {
        if (!c.timed) return null
        val margin = when (c.legType) {
            Leg.STAY -> return null
            // Boarding begins about half an hour before a flight leaves.
            Leg.FLIGHT -> if (c.boarding || c.role == "boarding") BOARD else FLY; Leg.BOAT -> 30L; Leg.TABLE -> 5L; Leg.EVENT -> 15L
            Leg.CAR -> if (c.role == "end") 30L else 10L
            else -> 10L
        }
        // Of boarding and the departure the one that needs the person sooner counts.
        val due = listOfNotNull(c.at.minus(Duration.ofMinutes(margin)), c.boards?.takeIf { c.legType == Leg.FLIGHT }?.minus(Duration.ofMinutes(BOARD)), c.leaves?.takeIf { c.legType == Leg.FLIGHT }?.minus(Duration.ofMinutes(FLY))).min()
        val gate = c.gateCloses.takeIf { it.isNotEmpty() }?.let(FolderTrip::clock) ?: return due
        val z = Zones.of(c.zoneId) ?: zone; val day = c.at.atZone(z).toLocalDate()
        val shut = day.atTime(gate).atZone(z).toInstant().let { if (it <= c.at) it else day.minusDays(1).atTime(gate).atZone(z).toInstant().takeIf { x -> Duration.between(x, c.at) <= Duration.ofHours(3) } ?: return due }
        return minOf(due, shut.minus(Duration.ofMinutes(45)))
    }

    /** The estimate in minutes, a quarter longer than the sum says and up to the next five, so that it does not make anybody late. */
    fun estimate(metres: Double, by: By): Int {
        val km = metres / 1000 * 1.4; val car = minOf(km, 10.0) / 25 * 60 + maxOf(km - 10, 0.0) / 60 * 60
        val m = when (by) { By.FOOT -> km / 4.5 * 60; By.CAR -> car; By.TRANSIT -> car + 10 } * 1.25
        return maxOf(1, ceil(m / 5 - 1e-9).toInt()) * 5
    }

    /** The ways that make sense for [c]. Nobody drives to the desk where the car waits. */
    fun ways(c: MomentCard.Card) = By.entries.filter { it != By.CAR || !(c.legType == Leg.CAR && c.role != "end") }

    private fun by(c: MomentCard.Card, all: List<MomentCard.Card>, metres: Double, k: Known, own: By?): By {
        val can = ways(c); if (own != null && own in can) return own
        if (By.CAR in can && all.any { a -> a.legType == Leg.CAR && a.role != "end" && a.at < c.at && all.any { it.legType == Leg.CAR && it.role == "end" && it.folderId == a.folderId && it.at >= c.at && it.sources.any(a.sources::contains) } }) return By.CAR
        k.last?.takeIf { it in can && (it != By.FOOT || estimate(metres, it) <= 60) }?.let { return it }
        return if (metres <= WALK_M) By.FOOT else By.TRANSIT
    }

    private fun MomentCard.Card.over() = arrives?.at ?: at
    /** The place that the person comes from after [o], by the name on its card. Nothing of a locked health folder is named in another one. */
    private fun named(o: Ahead.One): String { val c = o.card; return if (o.hidden) "your appointment" else (c.arrives?.name ?: c.company.ifBlank { c.place }).ifBlank { "the booking before" } }

    /** Where the person starts for [one], or null when that would be a guess. */
    fun start(one: Ahead.One, all: List<Ahead.One>, to: Point, k: Known, kept: Kept?, now: Instant, zone: ZoneId): Start? {
        val c = one.card; val timed = all.filter { it.card.timed && it.key != one.key }.sortedBy { it.card.at }
        fun free(from: Instant, closed: Boolean) = c.at.atZone(zone).toLocalDate() == from.atZone(zone).toLocalDate() && timed.none { val o = it.card; o.at < c.at && o.over() > from && (closed || !o.closed) }
        val known = booked(one, all, timed, to, k)
        val here = k.here?.takeIf { it.read <= now.plusSeconds(60) && Duration.between(it.read, now) <= FRESH && free(it.read, false) }
        if (here != null) {
            // At a place that has a name, the name says more.
            if (known?.spot != null && here.within <= CLOSE_M && PlaceText.distance(known.spot, here.spot) <= CLOSE_M) return known
            return Start(Kind.HERE, "", here.spot, PlaceText.distance(here.spot, to) + (if (here.within > SHARP_M) here.within else 0.0), here.read)
        }
        val was = kept?.read?.takeIf { it > 0 }?.let(Instant::ofEpochMilli)?.takeIf { it <= now && Duration.between(it, now) <= HOLDS && free(it, true) }?.let { Start(Kind.HERE, "", null, kept.far.toDouble(), it) }
        return if (was != null && was.fresh(now)) was else known ?: was
    }

    private fun Start.fresh(now: Instant) = read == null || Duration.between(read, now) <= FRESH
    /** Whether [a] is for the way from [s]. A position is the one it was asked from, or one that is read at the same place. */
    fun fits(a: Answer, s: Start, asked: Point?) = if (s.kind != Kind.HERE) a.from == place(s.spot!!) else a.from.isEmpty() && (a.read == s.read!!.toEpochMilli() || asked != null && s.spot != null && PlaceText.distance(asked, s.spot) <= CLOSE_M)

    private fun booked(one: Ahead.One, all: List<Ahead.One>, timed: List<Ahead.One>, to: Point, k: Known): Start? {
        val c = one.card
        fun at(kind: Kind, name: String, p: Point?) = p?.let { Start(kind, name, it, PlaceText.distance(it, to)) }?.takeIf { it.metres > CLOSE_M }
        val before = timed.lastOrNull { it.card.at < c.at }
        if (before != null && Duration.between(before.card.over(), c.at) <= AFTER) {
            val b = before.card
            if (b.over() > c.at) return null
            val a = b.arrives
            return at(Kind.BOOKING, named(before), if (b.legType in Leg.ways) a?.let { point(it.address, it.lat, it.lon, k) } else to(b, k))
        }
        val cards = all.map { it.card }
        val stay = cards.filter { s -> s.legType == Leg.STAY && s.role == "start" && (if (s.timed) s.at <= c.at else s.day < c.day) }.lastOrNull { s ->
            cards.any { e -> e.legType == Leg.STAY && e.role == "end" && e.folderId == s.folderId && e.sources.any(s.sources::contains) && (if (e.timed) e.at >= c.at else e.day >= c.day) }
        } ?: return null
        // Who went on a journey that day is not at the hotel any more.
        if (timed.any { it.card.legType in Leg.ways && it.card.at > stay.at && it.card.at < c.at && it.card.day == c.day }) return null
        return at(Kind.STAY, stay.company.ifBlank { stay.place }.ifBlank { "where you stay" }, to(stay, k))
    }

    // ---- all of it ----

    /** Whether a start is known for [one], also when nothing can be said of the way. */
    fun starts(one: Ahead.One, all: List<Ahead.One>, k: Known, now: Instant, zone: ZoneId): Boolean = to(one.card, k)?.let { start(one, all, it, k, k.kept[id(one, it)], now, zone) } != null

    /** The clocks of the phone and those of the booking are not the same, or they will not be by then: the trip goes from one to the other. */
    private fun changes(one: Ahead.One, all: List<Ahead.One>, now: Instant): Boolean {
        val c = one.card; val own = Zones.of(c.zoneId)?.rules?.getOffset(c.at) ?: return false
        return all.map { it.card }.filter { it.folderId == c.folderId || it.at > now && it.at <= c.at }.any { o -> listOf(o.zoneId, o.arrives?.zoneId.orEmpty()).mapNotNull(Zones::of).any { it.rules.getOffset(c.at) != own } }
    }

    /** When to leave for [one], or null when nothing true can be said. */
    fun plan(one: Ahead.One, all: List<Ahead.One>, k: Known, now: Instant, zone: ZoneId): Plan? {
        val c = one.card; val due = due(c, zone) ?: return null; val to = to(c, k) ?: return null; val kept = k.kept[id(one, to)]
        val start = start(one, all, to, k, kept, now, zone) ?: return null; val cards = all.map { it.card }
        val by = by(c, cards, start.metres, k, kept?.by)
        if (start.kind == Kind.HERE && start.spot != null && start.metres <= CLOSE_M && (k.here?.within ?: 0.0) <= CLOSE_M) return Plan(start, by, 0, false, due, there = true)
        val said = kept?.answer?.takeIf { a -> a.by == by && a.before >= 0 && fits(a, start, k.asked[id(one, to)]) }
        // The last bus goes so long before that an estimate would send the person to one that does not go.
        if (said != null && said.before > MOST) return null
        val minutes = said?.minutes ?: estimate(start.metres, by); if (minutes > MOST) return null
        val leave = due.minus(Duration.ofMinutes((said?.before ?: minutes).toLong()))
        val next = all.filter { !it.card.closed && it.card.timed && it.card.at > c.at && it.key != one.key }.minByOrNull { it.card.at }?.takeIf { Duration.between(c.at, it.card.at) <= THEN }
        // A return can be done before its time, so what comes close behind can ask for that. A booking at a fixed time cannot move.
        val sooner = next?.takeIf { c.legType == Leg.CAR && c.role == "end" }?.let { n -> due(n.card, zone)?.let { d -> to(n.card, k)?.let { p -> val m = PlaceText.distance(to, p); d.minus(Duration.ofMinutes(DESK + estimate(m, by(n.card, cards, m, k, null)) + (said?.minutes ?: minutes))) } } }
        val then = next?.let { "Then ${it.card.time ?: it.card.times.first()}: ${if (it.hidden) "an appointment." else it.card.title + if (it.card.asks) "" else "."}" }.orEmpty()
        return Plan(start, by, minutes, said == null || !start.fresh(now), if (sooner != null && sooner < leave) sooner else leave, then = then, answered = said != null, zone = c.zoneId, far = changes(one, all, now))
    }

    /** A way to go that takes too long to say when to leave, or whose last bus goes too long before. [words] are for the card, where another one can be chosen. */
    data class Stuck(val by: By, val words: String, val answered: Boolean)
    /** Null when there is a plan, or when nobody chose the way and no answer is there: then the place is far off, and the card says nothing of it. */
    fun stuck(one: Ahead.One, all: List<Ahead.One>, k: Known, now: Instant, zone: ZoneId): Stuck? {
        val c = one.card; if (c.closed || !c.timed || c.at <= now || c.at > now.plus(NEAR) || due(c, zone) == null || plan(one, all, k, now, zone) != null) return null
        val to = to(c, k) ?: return null; val kept = k.kept[id(one, to)]; val start = start(one, all, to, k, kept, now, zone) ?: return null; val by = by(c, all.map { it.card }, start.metres, k, kept?.by)
        val said = kept?.answer?.takeIf { it.by == by && it.before >= 0 && fits(it, start, k.asked[id(one, to)]) }
        return if (said != null && said.minutes <= MOST) Stuck(by, "No good connection ${by.words}", true) else if (said != null || kept?.by == by) Stuck(by, "Over ${MOST / 60} h ${by.words}", said != null) else null
    }

    /** Each moment with its plan. [near]: how far ahead it is worked out. */
    fun fill(all: List<Ahead.One>, k: Known, now: Instant, zone: ZoneId, near: Duration = NEAR): List<Ahead.One> =
        all.map { o -> if (o.card.closed || !o.card.timed || o.card.at <= now || o.card.at > now.plus(near)) o else o.copy(plan = plan(o, all, k, now, zone)) }
    val NEAR: Duration = Duration.ofHours(30)

    // ---- the words ----

    /** What the time is counted from when nothing says when it leaves, else blank. */
    fun counted(c: MomentCard.Card): String = if (c.boarding && c.time != null) "Counted from boarding at ${c.time}. The pass does not say when it leaves." else ""

    private val clock = DateTimeFormatter.ofPattern("HH:mm")
    /** "24 min by public transport from Hotel Brygga", with "about" before an estimate. [now]: null in a notice, which is read later than it is written. */
    fun way(p: Plan, zone: ZoneId, now: Instant? = null): String = if (p.there) "You are there" else (if (p.about) "About " else "") + "${span(p.minutes)} ${p.by.words} from ${from(p.start, zone, now)}"
    internal fun span(m: Int) = if (m < 60) "$m min" else "${m / 60} h" + (if (m % 60 == 0) "" else " ${m % 60} min")
    private fun from(s: Start, zone: ZoneId, now: Instant?) = when {
        s.kind != Kind.HERE -> s.name
        now != null && s.fresh(now) -> "where you are"
        else -> "where you were at ${s.read!!.atZone(zone).format(clock)}"
    }
    /** "Leave by 10:55", or "Leave by 10:55 Lisbon time" where the phone, which is in [zone] now, shows another hour or can show one by then. */
    fun leave(p: Plan, zone: ZoneId): String {
        if (p.there) return ""
        val z = Zones.of(p.zone) ?: zone; val named = p.far || z.rules.getOffset(p.leave) != zone.rules.getOffset(p.leave)
        return "Leave by ${p.leave.atZone(z).format(clock)}${if (named) " ${Zones.shown(p.zone)}" else ""}"
    }

    /** How far a position was, as it is kept: up to the next 100 m. */
    fun far(metres: Double): Int = ceil(metres / 100).toInt() * 100
}
