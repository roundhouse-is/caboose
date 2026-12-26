package app.caboose.agent

import app.caboose.data.Memory
import app.caboose.folders.BillSide
import app.caboose.folders.BillSubs
import app.caboose.folders.BillTotals
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderExpenses
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Currency
import java.util.Locale

/**
 * What repeats in the trips and bills of the person, counted by code on the phone. Each kind is written here: what it reads, how often it has
 * to be there and its sentence. A model adds none and writes none. Pure, so both phones run the cases of `insights.json`, among them those
 * that must not become a thing. See "What Caboose counts" in docs/design/about-me.md.
 */
object Insights {
    /** One ride of a trip folder. [mail] is the mail it was booked with, [booked] the day of it, and [cents] what that mail says was paid, for all of its rides. */
    data class Ride(val trip: Long, val type: String, val from: String, val to: String, val start: String, val mail: Long = 0, val booked: String = "", val cents: Long? = null, val currency: String = "", val people: List<String> = emptyList(), val entry: Long = 0) {
        val day: LocalDate? get() = FolderCheck.date(start)
        val minute: Int? get() = FolderCheck.time(start)?.let { it.hour * 60 + it.minute }
    }
    /** One bill of something that is charged again and again. [kind] is what its paper was read as, see [BillSubs.harmless], and [every] is month, year or blank when no paper says it. */
    data class Charge(val folder: Long, val payee: String, val kind: String, val every: String, val day: String, val cents: Long, val currency: String, val entry: Long = 0)

    /** A line that sums up a part of what was counted. */
    @Serializable data class Group(val name: String, val sum: String)
    /** One ticket or bill that was counted. [entry] is its place in the [folder]. */
    @Serializable data class From(val day: String, val name: String, val sum: String = "", val note: String = "", val folder: Long = 0, val entry: Long = 0)
    /**
     * What a thing was counted from. [line] says it in numbers and goes along with its words, [proof] names it in a row. [until] is the last day it was
     * counted from, for a thing that counts always and holds no more, or is not counted any more.
     */
    @Serializable data class Counted(val line: String, val proof: String, val groups: List<Group> = emptyList(), val from: List<From> = emptyList(), val until: String = "") {
        val day get() = date(until).let { "${it.dayOfMonth} ${it.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${it.year}" }
        val text get() = json.encodeToString(this)
    }
    data class Finding(val key: String, val topic: String, val text: String, val counted: Counted) { val kind get() = kind(key) }

    private val json = Json { ignoreUnknownKeys = true }
    fun counted(m: Memory): Counted? = m.counted.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<Counted>(it) }.getOrNull() }
    fun kind(key: String) = key.substringBefore(':')

    /** The [Memory.source] of a thing that was counted. */
    const val FOUND = "found"
    const val PRICE = "sub_price"; const val TICKET = "ticket_price"; const val TIME = "train_time"; const val START = "trip_start"

    private const val MONTHS = 12L
    /** A habit and a way count while the newest are at most half a year old: a job ends and people move. */
    private const val RECENT = 6L; private const val NEWEST = 3
    private const val EARLY = 14L; private const val LATE = 3L; private const val SIDE = 3; private const val SEASON = 90L
    /** A subscription counts from 12 a year in its currency, and only while it runs. */
    private const val DEARER = 1_200L; private const val NEAR = 20L; private const val RUNS = 45L
    private const val TRAINS = 5; private const val STARTS = 3
    private const val DAY_MS = 86_400_000L; private const val WEEK = 7 * DAY_MS
    private const val IN_A_WEEK = 3; private const val NEW_FOR = 14 * DAY_MS

    /**
     * All that holds today, what helps most first. [gone] are the things that the person deleted, with the day: such a one has to hold from
     * what came after that, so that the same tickets do not bring it back. [own] are names of the person, empty when nobody knows one.
     */
    fun find(rides: List<Ride>, charges: List<Charge>, today: LocalDate, gone: Map<String, LocalDate> = emptyMap(), own: List<String> = emptyList()): List<Finding> =
        (all(rides, charges, today, own).filter { it.key !in gone } + gone.flatMap { (key, day) ->
            all(rides.filter { r -> r.day?.let { it > day } == true }, charges.filter { c -> FolderCheck.date(c.day)?.let { it > day } == true }, today, own).filter { it.key == key }
        }).sortedBy { listOf(PRICE, TICKET, TIME, START).indexOf(it.kind) }

    private fun all(rides: List<Ride>, charges: List<Charge>, today: LocalDate, names: List<String>): List<Finding> {
        val since = today.minusMonths(MONTHS)
        val some = rides.filter { r -> r.day.let { it != null && it > since && it <= today } }; val me = names.map(::name).filter { it.isNotEmpty() }; val own = mine(some, me).sortedBy { it.start }; val homes = homes(own); val trips = firsts(own, homes); val recent = today.minusMonths(RECENT)
        return dearer(charges.filter { c -> FolderCheck.date(c.day).let { it != null && it <= today } }, since, today) + early(own, recent) + if (several(if (me.isEmpty()) some else own)) emptyList() else listOfNotNull(trainTime(trips, recent), tripStart(trips, homes, recent))
    }

    private fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()
    private val titles = setOf("mrs", "miss", "herr", "frau")
    /** "LIND/MARA MS", "Mara Lind" and "Mara Anna Lind" are one person. */
    private fun name(s: String): Set<String> = s.lowercase().replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss").split(Regex("[^\\p{L}]+")).filter { it.length > 2 && it !in titles }.toSet()
    private fun one(a: Set<String>, b: Set<String>) = a.containsAll(b) || b.containsAll(a)
    /** The names of the person as their mail addresses show them: mara.lind@ is Mara Lind. One word alone, or a word any mailbox may have, is no name. */
    fun own(addresses: List<String>): List<String> = addresses.map { a -> a.substringBefore('@').substringBefore('+').lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() } }
        .filter { l -> l.size >= 2 && l.all { it.length >= 3 && it !in BillSide.GENERIC } }.map { it.joinToString(" ") }.distinct()
    /** How a ticket marks that somebody is a child. The person who has the phone is none. */
    private val young = setOf("child", "chd", "kind", "infant", "baby")
    private fun names(r: Ride) = r.people.map(::name).filter { n -> n.isNotEmpty() && n.none { it in young } }
    /** On how many trips each name is, or is the only one with [alone]. */
    private fun trips(rides: List<Ride>, alone: Boolean): Map<Set<String>, Int> {
        val by = rides.groupBy { it.trip }.values.map { l -> l.flatMap(::names).distinct() }
        return by.flatten().distinct().associateWith { n -> by.count { l -> if (alone) l.isNotEmpty() && l.all { one(it, n) } else l.any { one(it, n) } } }
    }
    /** Without the tickets that name only somebody else, or only children. The person is one of [own], or who most of the trips name when no name of theirs is known. */
    private fun mine(rides: List<Ride>, own: List<Set<String>>): List<Ride> {
        val most = trips(rides, false); val me = own.ifEmpty { most.filter { it.value == most.values.max() }.keys }
        return rides.filter { r -> names(r).let { l -> r.people.all { name(it).isEmpty() } || l.any { n -> me.any { one(it, n) } } } }
    }
    /** Two people travel alone, each on two trips or more. Nobody can tell which of them the person is, so nothing is said of a habit. */
    private fun several(rides: List<Ride>) = trips(rides, true).filter { it.value >= 2 }.keys.toList().let { l -> l.indices.any { i -> (0 until i).any { !one(l[i], l[it]) } } }
    /** What was paid, in cents. Null for points, for nothing and for more than one sum. */
    fun paid(value: String): Pair<Long, String>? {
        val sum = FolderCheck.amounts(value).singleOrNull() ?: return null; val coin = FolderExpenses.currency(value)
        if (!real(coin) || coin !in value.uppercase() && value.none { it in "€£$" }) return null
        return (sum.multiply(java.math.BigDecimal(100)).toLong() to coin).takeIf { it.first > 0 }
    }
    private fun real(coin: String) = runCatching { Currency.getInstance(coin) }.isSuccess
    private fun money(cents: Long, currency: String) = BillTotals.text(BillTotals.Money(currency, cents))
    private fun mean(l: List<Ticket>) = l.sumOf { it.cents }.let { (it + l.size / 2) / l.size }
    private fun date(s: String) = FolderCheck.date(s)!!

    // ---- a subscription that got dearer ----

    /**
     * Only a provider whose papers were read as [BillSubs.harmless] is counted, see [harmless]. A bill that stays without a kind says no more than what was
     * paid before.
     */
    private fun dearer(charges: List<Charge>, since: LocalDate, today: LocalDate): List<Finding> = charges.groupBy { plain(it.payee) to it.currency }.filter { it.key.first.isNotEmpty() }.mapNotNull { (k, some) ->
        val all = harmless(some.sortedBy { it.day }) ?: return@mapNotNull null; val l = all.filter { it.kind in BillSubs.harmless && date(it.day) > since }; val newest = l.lastOrNull() ?: return@mapNotNull null
        if (l.any { it.every == BillSubs.YEAR } || ChronoUnit.DAYS.between(date(newest.day), today) > RUNS) return@mapNotNull null
        fun gaps(l: List<Charge>) = l.zipWithNext { a, b -> ChronoUnit.DAYS.between(date(a.day), date(b.day)) }
        val now = l.takeLastWhile { it.cents == newest.cents }; val rest = l.dropLast(now.size); val old = rest.lastOrNull()?.let { o -> rest.takeLastWhile { it.cents == o.cents } }.orEmpty()
        if (now.size < 2 || old.size < 2 || old[0].cents <= 0) return@mapNotNull null
        // Closer together they are two plans, and further apart it is not a month. What a paper says of the month is not enough: a bill for a quarter was read so.
        if (gaps(l).any { it < NEAR } || gaps(old + now).any { it > RUNS }) return@mapNotNull null
        // Back at a price that it had before is no rise.
        if ((all - now.toSet()).any { it.cents >= newest.cents }) return@mapNotNull null
        val more = newest.cents - old[0].cents; if (more * 12 < DEARER) return@mapNotNull null
        fun month(d: String) = date(d).let { it.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + if (it.year == today.year) "" else " ${it.year}" }
        fun bills(n: Int) = "$n bills"
        // The person may have taken a bigger plan or flat, so it says what is paid and not what it costs.
        Finding("$PRICE:${k.first}:${k.second}:${newest.cents}", AboutMe.OTHER, "You pay ${newest.payee} ${money(more, k.second)} more a month since ${month(now[0].day)}", Counted(
            "${money(newest.cents, k.second)} instead of ${money(old[0].cents, k.second)}. That is ${money(more * 12, k.second)} a year.", "${bills(old.size + now.size)} in Your bills",
            listOf(Group("Until ${month(old.last().day)}, ${bills(old.size)}", money(old[0].cents, k.second)), Group("Since ${month(now[0].day)}, ${bills(now.size)}", money(newest.cents, k.second))),
            (old + now).reversed().map { From(it.day, it.payee, money(it.cents, it.currency), folder = it.folder, entry = it.entry) }))
    }.sortedBy { it.key }

    /**
     * The bills of one provider, oldest first, with the kind that the others have on those without one, or null when nothing may be said of it. One that
     * was read as something else is a slip among two harmless ones that came after it or before, as long as the newest is harmless.
     */
    private fun harmless(all: List<Charge>): List<Charge>? {
        val known = all.filter { it.kind.isNotEmpty() }; val (fine, other) = known.partition { it.kind in BillSubs.harmless }
        if (known.isEmpty() || known.last().kind !in BillSubs.harmless || other.size > 1 || other.size == 1 && fine.size < 2) return null
        val one = fine.map { it.kind }.distinct().singleOrNull() ?: return all.filter { it !in other }
        return all.map { it.copy(kind = one) }
    }

    // ---- tickets that cost less when they are booked early ----

    private class Ticket(val ride: Ride, val from: String, val to: String, val back: Boolean, val cents: Long, val ahead: Long)

    /** The way that the rides of one mail go, with the changes on it left out. Null when it is neither one way nor there and back. */
    private fun ticket(all: List<Ride>): Ticket? {
        val first = all[0]; val cents = first.cents?.takeIf { it > 0 && real(first.currency) } ?: return null; val ways = ArrayList<Pair<Ride, Ride>>()
        for (r in all) {
            val last = ways.lastOrNull()
            if (last != null && last.second.day == r.day && plain(last.second.to) == plain(r.from) && plain(last.first.from) != plain(r.to)) ways[ways.lastIndex] = last.first to r else ways += r to r
        }
        val (a, b) = ways[0].let { it.first.from to it.second.to }; val back = ways.size == 2 && plain(ways[1].first.from) == plain(b) && plain(ways[1].second.to) == plain(a)
        if (ways.size > 1 && !back || plain(a).isEmpty() || plain(b).isEmpty() || all.any { it.type != first.type }) return null
        val ahead = FolderCheck.date(first.booked)?.let { ChronoUnit.DAYS.between(it, first.day) }?.takeIf { it >= 0 } ?: return null
        return Ticket(first, a, b, back, cents, ahead)
    }
    private val nouns = mapOf("train" to "Trains", "bus" to "Buses", "flight" to "Flights", "boat" to "Boats")
    /** The ways there and back, in every currency and for every number of people, are one thing to the person. The one with the newest ticket speaks for them. */
    private fun early(rides: List<Ride>, recent: LocalDate): List<Finding> =
        rides.filter { it.mail != 0L }.groupBy { it.mail }.values.mapNotNull(::ticket).groupBy { t -> listOf(t.ride.type, plain(t.from), plain(t.to), if (t.back) "back" else "", t.ride.currency, "${maxOf(1, t.ride.people.size)}") }.mapNotNull { (k, l) ->
            val (type, a, b) = k; val noun = nouns[type] ?: return@mapNotNull null
            val soon = l.filter { it.ahead >= EARLY }; val late = l.filter { it.ahead <= LATE }
            if (listOf(soon, late).any { s -> s.distinctBy { it.ride.day }.size < SIDE }) return@mapNotNull null
            // Cheap tickets of one season say that it was a cheap season: the early ones are spread over the year, with late ones among them.
            fun days(l: List<Ticket>) = l.map { it.ride.day!! }.let { it.min() to it.max() }
            val (a1, a2) = days(soon); val (b1, b2) = days(late)
            if (ChronoUnit.DAYS.between(a1, a2) < SEASON || maxOf(a1, b1) > minOf(a2, b2)) return@mapNotNull null
            val x = mean(soon); val y = mean(late); if (x * 4 > y * 3) return@mapNotNull null
            val cur = l[0].ride.currency; val used = (soon + late).sortedByDescending { it.ride.start }; if (used[0].ride.day!! < recent) return@mapNotNull null
            Finding("$TICKET:$type:${listOf(a, b).sorted().joinToString(":")}", "travel", "$noun to ${l.last().to}${if (l[0].back) " and back" else ""} cost less when you book early", Counted(
                "${money(x, cur)} on average two weeks ahead or more, ${money(y, cur)} in the last three days.", "${used.size} tickets in your trips",
                listOf(Group("Two weeks ahead or more, ${soon.size} tickets", money(x, cur)), Group("In the last three days, ${late.size} tickets", money(y, cur))),
                used.map { From(it.ride.start.take(10), "${it.from} to ${it.to}", money(it.cents, cur), if (it.ahead == 0L) "Booked on the day" else "Booked ${it.ahead} ${if (it.ahead == 1L) "day" else "days"} ahead", it.ride.trip, it.ride.entry) }))
        }.groupBy { it.key }.map { (_, l) -> l.maxBy { it.counted.from[0].day } }

    // ---- when and where trips begin ----

    /** The places that trips begin at and that are not only where one of them came back from: a trip ends there again, or two lead to different places. */
    private fun homes(rides: List<Ride>): Set<String> {
        val ways = rides.groupBy { it.trip }.values.map { plain(it.first().from) to plain(it.last().to) }
        return ways.filter { (a, b) -> a.isNotEmpty() && (a == b || ways.any { it.first == a && it.second != b }) }.map { it.first }.toSet()
    }
    /** The ride each trip begins with. A change on the way says nothing about what the person likes, and neither does a folder that has only the way home. */
    private fun firsts(rides: List<Ride>, homes: Set<String>) = rides.groupBy { it.trip }.values.filter { l -> plain(l.first().from) in homes || plain(l.last().to) !in homes }.map { it.first() }.sortedByDescending { it.start }

    /** The newest ones have to fit, and not be old, or it says what was and not what is. */
    private fun holds(l: List<Ride>, recent: LocalDate, fits: (Ride) -> Boolean) = l.take(NEWEST).all { fits(it) && it.day!! >= recent }

    private fun trainTime(trips: List<Ride>, recent: LocalDate): Finding? {
        val l = trips.filter { it.type == "train" && it.minute != null }; if (l.distinctBy { it.day }.size < TRAINS) return null
        val times = l.map { it.minute!! }.sorted(); val spare = l.size > TRAINS
        // A whole hour that all leave after, or all but one. Past noon it is about when work ends.
        val after = listOfNotNull(times[0], times[1].takeIf { spare }).map { (it - 1) / 60 }.firstOrNull { it in 8..11 }
        val before = listOfNotNull(times.last(), times[times.size - 2].takeIf { spare }).map { it / 60 + 1 }.firstOrNull { it in 5..9 }
        val hour = after ?: before ?: return null; val words = "${if (after != null) "after" else "before"} $hour:00"
        fun fit(r: Ride) = if (after != null) r.minute!! > hour * 60 else r.minute!! < hour * 60
        if (!holds(l, recent, ::fit)) return null
        val fits = l.count(::fit)
        return Finding(TIME, "travel", "Trains $words", Counted(if (fits == l.size) "The first train of your last $fits trips left $words." else "The first train of $fits of your last ${l.size} trips left $words.", "Your last ${l.size} trips",
            from = l.map { r -> From(r.start.take(10), "${r.from} to ${r.to}", note = "Left at %d:%02d".format(Locale.ROOT, r.minute!! / 60, r.minute!! % 60), folder = r.trip, entry = r.entry) }))
    }

    private fun tripStart(trips: List<Ride>, homes: Set<String>, recent: LocalDate): Finding? {
        val l = trips.filter { (it.type == "train" || it.type == "bus") && plain(it.from).isNotEmpty() }
        val most = l.groupBy { plain(it.from) }.values.maxByOrNull { it.size } ?: return null
        if (most.size < STARTS || most.size * 4 < l.size * 3 || plain(most[0].from) !in homes || !holds(l, recent) { plain(it.from) == plain(most[0].from) }) return null
        return Finding(START, "travel", "Trips start at ${most[0].from}", Counted(if (most.size == l.size) "Your last ${l.size} trips all began there." else "${most.size} of your last ${l.size} trips began there.", "Your last ${l.size} trips",
            from = l.map { r -> From(r.start.take(10), "${r.from} to ${r.to}", folder = r.trip, entry = r.entry) }))
    }

    // ---- what of it becomes a thing ----

    /** What the person said of it already: each of these stands in a thing of theirs, kept or turned down. */
    private fun told(f: Finding): List<Regex> = when (f.kind) {
        TIME -> listOf("\\b(trains?|zug|züge|bahn)\\b", "\\b(early|late|mornings?|before|after|früh|spät|morgens?|vor|nach)\\b|\\d:\\d\\d")
        START -> listOf(Regex.escape(f.text.removePrefix("Trips start at ")))
        TICKET -> listOf(Regex.escape(f.text.substringAfter(" to ").substringBefore(" cost less").removeSuffix(" and back")), "\\b(early|ahead|früh|voraus)\\b")
        else -> emptyList()
    }.map { Regex(it, RegexOption.IGNORE_CASE) }
    private fun told(f: Finding, rows: List<Memory>) = told(f).let { t -> t.isNotEmpty() && rows.any { m -> m.source != FOUND && t.all { it.containsMatchIn(m.text) } } }

    /** What changes among the things of the person: rows with new numbers, rows that hold no more, and at most one new row. */
    class Next(val update: List<Memory>, val drop: List<Memory>, val add: Memory?)

    /**
     * A new one comes only when the last was answered or is a week old, and at most three in a week. What the person turned down, changed or
     * wrote over keeps its [Memory.key], so it does not come again, and after two of a kind turned down that kind brings nothing new. Prices do: each
     * rise is one of its own. What counts always stays as the person set it, with its day when it holds no more. [gone] is when things were deleted.
     */
    fun next(found: List<Finding>, rows: List<Memory>, gone: Map<String, Long>, now: Long): Next {
        val by = found.associateBy { it.key }; val live = rows.filter { it.source == FOUND && !it.never }
        val update = live.mapNotNull { m -> by[m.key]?.let { f -> m.copy(text = f.text, counted = f.counted.text).takeIf { it != m } } } +
            live.filter { it.key !in by && it.pinned }.mapNotNull { m -> ended(m).takeIf { it != m } }
        val drop = live.filter { it.key !in by && !it.pinned }
        val left = live - drop.toSet(); val shut = rows.filter { it.never && it.key.isNotEmpty() }.groupBy { kind(it.key) }.filter { (k, l) -> k != PRICE && l.size >= 2 && left.none { kind(it.key) == k } }.keys
        val lately = rows.count { it.source == FOUND && now - it.createdAt < WEEK } + gone.values.count { now - it < WEEK }
        if (lately >= IN_A_WEEK || left.any { it.fresh && now - it.createdAt < WEEK }) return Next(update, drop, null)
        val taken = rows.map { it.key }.toSet()
        val f = found.firstOrNull { it.key !in taken && it.kind !in shut && !told(it, rows) } ?: return Next(update, drop, null)
        return Next(update, drop, Memory(text = f.text, source = FOUND, createdAt = now, topic = f.topic, key = f.key, counted = f.counted.text, fresh = true))
    }

    /** [m] with the last day that it was counted from. */
    fun ended(m: Memory): Memory { val c = counted(m) ?: return m; return if (c.until.isNotEmpty()) m else m.copy(counted = c.copy(until = c.from.maxOfOrNull { it.day } ?: day(m.createdAt).toString()).text) }

    /** The one on top of the page: the newest that waits for an answer, for two weeks. After that it is a row like any other. */
    fun top(all: List<Memory>, now: Long): Memory? = all.filter { it.fresh && it.source == FOUND && !it.never && !it.pinned && now - it.createdAt < NEW_FOR }.maxByOrNull { it.createdAt }

    /** What goes into a backup. One that is not locked has no trips and no bills, so it has no list of tickets or bills: only what counts always, with its day, and the words of what was turned down. Folders have other numbers on another phone, so the way to them is found again there. */
    fun carried(all: List<Memory>, locked: Boolean): List<Memory> = (if (locked) all else all.filter { it.source != FOUND || it.never || it.pinned }).map { m ->
        m.copy(counted = if (locked) counted(m)?.let { c -> c.copy(from = c.from.map { it.copy(folder = 0, entry = 0) }).text }.orEmpty() else if (m.never) "" else counted(ended(m))?.copy(groups = emptyList(), from = emptyList())?.text.orEmpty())
    }

    fun day(at: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    /** Under the list of what was counted. */
    fun note(key: String) = when (kind(key)) {
        PRICE -> "Counted on this phone from Your bills."
        TICKET -> "Counted on this phone from the tickets in your trips. An average of what you paid, not a promise for the next one."
        else -> "Counted on this phone from the first ticket of each trip."
    }
}
