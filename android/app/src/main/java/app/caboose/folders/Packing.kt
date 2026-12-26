package app.caboose.folders

import app.caboose.weather.Units
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A thing that the person put on the list of one trip. */
@Serializable
data class PackOwn(val id: Int, val text: String)

/** What the person did on the packing list of a trip, kept in [TripData]. All else on the list is worked out by [Packing] each time. */
@Serializable
data class PackData(
    /** [YES] when the person added the list, [NO] when they took it away, blank while the day decides. */
    val on: String = "",
    /** For each ticked line the number it was ticked with: days for clothes, how many of a medicine, else 1. */
    val ticks: Map<String, Int> = emptyMap(),
    /** What a line was called when it was ticked, for when its reason goes. Never of a medicine: nothing outside Your health names one. */
    val words: Map<String, String> = emptyMap(),
    /** Lines that the person took out of this trip. */
    val out: List<String> = emptyList(),
    val own: List<PackOwn> = emptyList(),
) {
    val used get() = on == YES || ticks.isNotEmpty() || out.isNotEmpty() || own.isNotEmpty()

    /** Ticks [l], or takes its tick away. */
    fun tick(l: Packing.Line): PackData = if (l.ticked) (ticks.keys.filter { it == l.key || Packing.same(it, l.key) && words[it] == l.title }).toSet().let { copy(ticks = ticks - it, words = words - it) }
        else copy(ticks = ticks + (l.key to l.number), words = if (l.key.startsWith(Packing.MED)) words else words + (l.key to l.title))
    fun takeOut(key: String) = copy(out = (out + key).distinct())
    fun bringBack(key: String) = copy(out = out - key)
    /** Each line of [text] is a thing of its own. */
    fun add(text: String): PackData = lines(text).fold(this) { d, t -> d.copy(own = d.own + PackOwn((d.own.maxOfOrNull { it.id } ?: 0) + 1, t)) }
    fun change(id: Int, text: String): PackData = lines(text).firstOrNull()?.let { t -> copy(own = own.map { if (it.id == id) it.copy(text = t) else it }, words = if (Packing.OWN + id in words) words + (Packing.OWN + id to t) else words) } ?: this
    /** The own thing [id] is the thing [memory] of About me from now on, and keeps its tick. */
    fun always(id: Int, memory: String): PackData {
        val from = Packing.OWN + id; val to = Packing.ME + memory
        fun <V> Map<String, V>.moved() = this[from]?.let { this - from + (to to it) } ?: this
        return copy(own = own.filter { it.id != id }, ticks = ticks.moved(), words = words.moved(), out = out - from - to)
    }

    /** Takes back the step from [old] to [new]. What was done since then, such as more ticks while Undo stood there, stays. */
    fun undo(old: PackData, new: PackData): PackData {
        val gone = old.own.filter { o -> new.own.none { it.id == o.id } }; val came = new.own.filter { n -> old.own.none { it.id == n.id } }.map { it.id }
        var kept = own.filter { it.id !in came }.map { now -> old.own.firstOrNull { it.id == now.id && it !in new.own && now in new.own } ?: now }
        // A thing that comes back gets another number when a newer one has its own by now.
        val numbers = HashMap<String, String>()
        for (o in gone) { val id = if (kept.none { it.id == o.id }) o.id else kept.maxOf { it.id } + 1; numbers[Packing.OWN + o.id] = Packing.OWN + id; kept = kept + o.copy(id = id) }
        fun <V> Map<String, V>.back(was: Map<String, V>, then: Map<String, V>) = (was.keys + then.keys).filter { was[it] != then[it] }.fold(this) { m, k -> val to = numbers[k] ?: k; was[k]?.let { m + (to to it) } ?: (m - to) }
        return PackData(if (old.on == new.on) on else old.on, ticks.back(old.ticks, new.ticks), words.back(old.words, new.words), (out - (new.out - old.out.toSet()).toSet() + (old.out - new.out.toSet())).distinct(), kept.sortedBy { it.id })
    }
    /** The same with other numbers for the entries of folders and the things of About me. What has none there goes: a tick never stands on another thing. */
    fun renumbered(entry: (Long) -> Long?, thing: (Long) -> Long?): PackData {
        fun key(k: String): String? { val front = k.substringBefore(':') + ":"; val id = k.substringAfter(':').toLongOrNull()
            return when (front) { Packing.MED, Packing.BRING -> id?.let(entry)?.let { front + it }; Packing.ME -> id?.let(thing)?.let { front + it }; else -> k } }
        fun <V> Map<String, V>.moved() = entries.mapNotNull { (k, v) -> key(k)?.let { it to v } }.toMap()
        return copy(ticks = ticks.moved(), words = words.moved(), out = out.mapNotNull(::key))
    }

    companion object {
        const val YES = "yes"; const val NO = "no"; private const val LONG = 200
        fun lines(text: String): List<String> = text.lines().map { it.trim().take(LONG).trim() }.filter { it.isNotEmpty() }
    }
}

/**
 * The packing list of a trip. Pure, so both phones give the same list from the same cases in `packing.json`. No model writes a line of it.
 * See docs/design/packing-list.md.
 */
object Packing {
    const val MED = "med:"; const val ME = "me:"; const val OWN = "own:"; private const val WEAR = "wear:"; private const val ID = "paper:id"; const val BRING = "bring:"
    /** The forecast reaches this many days ahead, and so long before the first day the list comes by itself. */
    const val REACH = 9L
    const val ASK = "What to take on this trip"
    private const val NO_DOSE = "How many a day is not in Your health"
    /** Days of medicine beyond the trip, in case the person gets home late. */
    const val EXTRA = 2
    private const val COLD = 0; private const val MILD = 12; private const val LIGHT = 22
    /** With light clothes alone, an evening below this asks for something warm. */
    private const val EVENING = 14
    private const val RAIN_CHANCE = 50; private const val RAIN_MM = 1.0
    /** Changed days that are said of clothes in the bag. */
    private const val OTHER_DAYS = 2
    private const val NAMED = 3

    // ---- what it is worked out from ----

    class Land(val code: String, val name: String)
    /** What the terms of [booking] say to bring. [entry] is the term. [what]: "the car", "Flight NV 210". [from]: "Kestrel Cars' mail". */
    class Bring(val entry: Long, val booking: Long, val text: String, val what: String, val day: LocalDate, val from: String)
    class Car(val entry: Long, val day: LocalDate)
    /** A journey that is still to come. [ticket]: its code is on the phone. */
    class Way(val name: String, val flight: Boolean, val ticket: Boolean)
    class Med(val id: Long, val name: String, val strength: String, val info: MedicineInfo)
    /** A thing of Always pack. [always]: on every list. */
    class Thing(val id: String, val text: String, val always: Boolean)
    /** One day of a forecast, in degrees Celsius. [chance] in percent where the service gives one, else [mm]. */
    @Serializable data class Day(val high: Double, val low: Double, val chance: Int? = null, val mm: Double = 0.0, val snow: Boolean = false) {
        internal val band get() = Units.up(high).let { if (it < COLD) FROST else if (it < MILD) WARM else if (it < LIGHT) MILDER else LIGHTER }
        internal val wet get() = if (chance != null) chance >= RAIN_CHANCE else mm >= RAIN_MM
    }
    /** What is known of a place. [found] is null while nobody looked, and [at] while there is no forecast. */
    class Sky(val found: Boolean?, val at: Instant? = null, val days: Map<LocalDate, Day> = emptyMap())
    enum class Net { FINE, ASKING, FAILED, OFFLINE }

    class Input(
        val today: LocalDate, val first: LocalDate?, val last: LocalDate?, val data: PackData = PackData(), val home: String = "",
        val lands: List<Land> = emptyList(), val flight: Boolean = false, val cars: List<Car> = emptyList(), val brings: List<Bring> = emptyList(), val ways: List<Way> = emptyList(),
        val meds: List<Med> = emptyList(), val closed: List<HealthOrders.Closed> = emptyList(), /** Your health is behind its lock. */ val locked: Boolean = false,
        /** Where the person is on each day, see [days]. */ val days: List<Pair<LocalDate, String>> = emptyList(), val skies: Map<String, Sky> = emptyMap(),
        val net: Net = Net.FINE, val units: Units = Units.METRIC, val zone: ZoneId = ZoneId.of("UTC"),
        /** Those of About me, none while it is off. */ val things: List<Thing> = emptyList(),
    )

    // ---- the list ----

    /** A line to tick. [number] is what a tick keeps, and [spoken] what a screen reader says of it. */
    class Line(val key: String, val title: String, val note: String, val number: Int = 1, val ticked: Boolean = false, val spoken: String = listOf(title, note).filter { it.isNotEmpty() }.joinToString(". ")) {
        /** The number or name of what it stands for. */
        val of: String get() = key.substringAfter(':')
        /** A medicine of which Your health does not hold how many a day: its words lead there. */
        val asks get() = note == NO_DOSE
        internal fun with(note: String = this.note, ticked: Boolean = this.ticked) = Line(key, title, note, number, ticked, if (note == this.note) spoken else spoken + note.removePrefix(this.note))
    }
    enum class Kind(val title: String) { PAPERS("Papers"), MEDICINES("Medicines"), CLOTHES("Clothes"), THINGS("Your things"), MAYBE("Maybe for this trip") }
    class Group(val kind: Kind, val title: String, val lines: List<Line>, /** Small, under it. */ val foot: String = "")
    /** What stands in a group and is not to tick. */
    class Info(val title: String, val note: String)
    /** A pack that does not last until two days after the trip. */
    class RunsOut(val entry: Long, val title: String, val text: String, val collect: Boolean)

    class Sheet(
        val groups: List<Group>, /** The tickets that are on the phone or not. */ val tickets: Info?, val early: Info?, val runsOut: List<RunsOut>,
        /** The official page about taking medicine abroad. */ val abroad: Info?, val abroadUrl: String, /** Medicines are there and behind the lock. */ val locked: Boolean,
        val out: List<Line>, private val medicines: Boolean?, /** Clothes will come: nobody has read the forecast of the trip yet. */ private val clothes: Boolean,
    ) {
        fun group(k: Kind) = groups.firstOrNull { it.kind == k }
        fun title(k: Kind) = group(k)?.title ?: k.title
        private val counted = groups.filter { it.kind != Kind.MAYBE }.flatMap { it.lines }
        /** The lines that can be seen. With the lock shut the medicines are one, as on the list, so the number does not say how many there are. */
        val total = counted.size + if (locked) 1 else 0
        val open = counted.count { !it.ticked } + if (locked && medicines == false) 1 else 0
        /** The words of the row on the trip. */
        val row get() = if (total == 0) ASK else if (open == 0) "All packed" + (if (clothes) " but the clothes" else "") else (if (open == total) "$total to pack" else "$open of $total still to pack") + if (clothes) ", and clothes" else ""
        /** The line in the notice of the evening before, blank when nothing is open. */
        val still get() = if (open == 0) "" else "Still to pack: ${things(open)}"
    }
    fun things(n: Int) = "$n ${if (n == 1) "thing" else "things"}"

    fun of(i: Input): Sheet {
        val d = i.data
        val meds = medicines(i); val clothes = clothes(i)
        val lines = listOf(
            Group(Kind.PAPERS, Kind.PAPERS.title, papers(i)),
            Group(Kind.MEDICINES, if (i.flight) "Medicines, in the hand luggage" else Kind.MEDICINES.title, meds.map { medicine(it, i) }),
            Group(Kind.CLOTHES, Kind.CLOTHES.title, clothes.first, clothes.second),
            Group(Kind.THINGS, Kind.THINGS.title, i.things.filter { it.always }.map { Line("$ME${it.id}", it.text, "Every trip") } + d.own.map { Line("$OWN${it.id}", it.text, "You added this") }),
            Group(Kind.MAYBE, Kind.MAYBE.title, i.things.filter { !it.always }.map { Line("$ME${it.id}", it.text, "When it fits") }),
        )
        val there = lines.flatMap { it.lines }.map { it.key }.toSet()
        // A paper that is read again gives its line another number, and the same words are the same thing.
        fun again(l: Line) = d.ticks.keys.filter { it !in there && same(it, l.key) && d.words[it] == l.title }
        val all = lines.map { g -> Group(g.kind, g.title, g.lines.map { l -> if (g.kind == Kind.MEDICINES || l.key !in d.ticks && again(l).isEmpty()) l else l.with(ticked = true) }, g.foot) }
        // What was packed stays on the list when its reason goes: it is in the bag.
        val left = (d.ticks.keys - there - d.out.toSet() - lines.flatMap { it.lines }.flatMap(::again).toSet()).filter { !it.startsWith(MED) }.mapNotNull { k -> d.words[k]?.let { Line(k, it, "", d.ticks.getValue(k), true) } }
        val groups = all.map { g -> Group(g.kind, if (i.locked && g.kind == Kind.MEDICINES) g.kind.title else g.title, (if (i.locked && g.kind == Kind.MEDICINES) emptyList() else g.lines.filter { it.key !in d.out }) + left.filter { kind(it.key) == g.kind }, g.foot) }
        val taken = all.filter { !i.locked || it.kind != Kind.MEDICINES }.flatMap { it.lines }.filter { it.key in d.out }
        val pills = all.first { it.kind == Kind.MEDICINES }.lines.filter { it.key !in d.out }
        val rules = abroad[i.home.uppercase()]?.takeIf { pills.isNotEmpty() && !i.locked && i.lands.any { l -> !l.code.equals(i.home, true) } }
        return Sheet(groups.filter { it.lines.isNotEmpty() || it.foot.isNotEmpty() }, tickets(i.ways), early(i), if (i.locked) emptyList() else meds.filter { "$MED${it.id}" !in d.out }.mapNotNull { runsOut(it, i) },
            rules?.let { Info("Taking medicine abroad", "${it.first}, for some strong medicines") }, rules?.second.orEmpty(), i.locked && pills.isNotEmpty(), taken, if (pills.isEmpty()) null else pills.all { it.ticked },
            i.days.isNotEmpty() && early(i) == null && i.today <= i.days.last().first && i.days.map { it.second }.distinct().let { l -> l.all { i.skies[it]?.at == null } && l.any { i.skies[it]?.found != false } })
    }

    internal fun same(a: String, b: String) = a.substringBefore(':') == b.substringBefore(':')
    private fun kind(key: String) = when { key.startsWith(WEAR) -> Kind.CLOTHES; key.startsWith(ME) || key.startsWith(OWN) -> Kind.THINGS; else -> Kind.PAPERS }

    // ---- where it stands ----

    enum class At { NOWHERE, ABOVE, BELOW }
    /** Where the row is on the page of the trip. [dead]: the trip is cancelled or its folder closed. */
    fun at(data: PackData, first: LocalDate?, last: LocalDate?, today: LocalDate, dead: Boolean): At = when {
        data.on == PackData.NO -> At.NOWHERE
        // What was packed stays readable after the trip, out of the way.
        dead || last != null && today > last -> if (data.used) At.BELOW else At.NOWHERE
        first == null -> if (data.on == PackData.YES) At.ABOVE else At.NOWHERE
        data.on != PackData.YES && today < first.minusDays(REACH) -> At.NOWHERE
        else -> if (today <= first) At.ABOVE else At.BELOW
    }

    // ---- papers ----

    private fun papers(i: Input): List<Line> {
        val far = i.lands.filter { it.code.isNotEmpty() && !it.code.equals(i.home, true) && i.home.isNotEmpty() }.map { it.name }.distinct()
        val id = if (far.isEmpty() && !i.flight) null else Line(ID, "Passport or ID card", if (far.isEmpty()) "For the flight" else if (far.size == 1) "${far[0]} is another country" else "${and(far)} are other countries")
        val brings = i.brings.distinctBy { plain(it.text) }.map { b -> Line("$BRING${b.entry}", b.text.trim().trimEnd('.'), "For ${b.what} on ${TripFrame.short(b.day)}" + if (b.from.isEmpty()) "" else ", from ${b.from}") }
        val car = i.cars.firstOrNull { c -> i.brings.none { it.booking == c.entry } }?.takeIf { i.cars.none { c -> i.brings.any { it.booking == c.entry } } }
        return listOfNotNull(id, car?.let { Line("$BRING${it.entry}", "Driving licence", "For the car on ${TripFrame.short(it.day)}") }) + brings
    }

    private fun tickets(ways: List<Way>): Info? {
        if (ways.isEmpty()) return null
        val here = ways.count { it.ticket }
        val off = ways.filter { !it.ticket }.map { (if (it.flight) "boarding pass" else "ticket") + " for ${it.name}" }.let { l -> l.take(NAMED).joinToString(", ") + if (l.size > NAMED) " and ${l.size - NAMED} more" else "" }
        return if (here == 0) Info("Not here yet", off.replaceFirstChar(Char::uppercase)) else Info(if (here == 1) "1 ticket is on this phone" else "$here tickets are on this phone", if (off.isEmpty()) "" else "Not here yet: $off")
    }

    // ---- medicines ----

    private val abroad = mapOf(
        "GB" to ("gov.uk" to "https://www.gov.uk/take-medicine-in-or-out-uk"),
        "DE" to ("bfarm.de" to "https://www.bfarm.de/DE/Bundesopiumstelle/Betaeubungsmittel/Reisen-mit-Betaeubungsmitteln/_node.html"),
        "US" to ("cdc.gov" to "https://wwwnc.cdc.gov/travel/page/travel-abroad-with-medicine"),
    )

    private fun medicines(i: Input): List<Med> = if (i.first == null || i.last == null) emptyList() else i.meds.sortedBy { it.id }

    /** How many to pack: for each day of the trip, the first and the last too, and for [EXTRA] days more. Always a whole number. */
    fun count(days: Int, perDay: BigDecimal): Int = BigDecimal(days + EXTRA).multiply(perDay).setScale(0, RoundingMode.CEILING).toInt()
    private fun days(i: Input) = (i.last!!.toEpochDay() - i.first!!.toEpochDay() + 1).toInt()
    private fun name(m: Med) = listOf(m.name, m.strength).filter { it.isNotBlank() }.joinToString(" ")

    private fun medicine(m: Med, i: Input): Line {
        val key = "$MED${m.id}"; val had = i.data.ticks[key]; val per = if (m.info.as_needed) null else HealthOrders.perDay(m.info); val said = HealthOrders.spokenName(m.name, m.strength)
        if (per == null) (if (m.info.as_needed) "Only when needed, so not counted" else NO_DOSE).let { return Line(key, name(m), it, 0, had != null, "$said. $it") }
        val n = count(days(i), per); val packed = had != null && n <= had
        val time = " for ${days(days(i))}, and $EXTRA days extra"
        val before = if (had != null && had in 1 until n) "You packed $had" else ""
        return Line(key, "${name(m)}: $n", listOf(HealthOrders.dosePerDay(m.info) + time, before).filter { it.isNotEmpty() }.joinToString(". "), n, packed,
            listOf("$said, pack $n", HealthOrders.spokenDose(m.info).replaceFirstChar(Char::uppercase) + time, before).filter { it.isNotEmpty() }.joinToString(". "))
    }

    private fun runsOut(m: Med, i: Input): RunsOut? {
        val first = i.first!!; val last = i.last!!
        if (i.today >= first) return null
        val out = HealthOrders.runsOut(m.info)?.takeIf { it < last.plusDays(EXTRA.toLong()) } ?: return null
        val title = name(m) + if (out < i.today) " has run out" else if (out < first) " runs out before the trip" else if (out <= last) " runs out on the trip" else " runs out right after the trip"
        val on = "On ${TripFrame.short(out)}. "
        if (m.info.stage == "collect") return RunsOut(m.id, title, "${on}Collect it before ${TripFrame.short(first)}.", true)
        val by = HealthOrders.order(m.name, m.info, i.home, i.closed, trips = listOf(HealthOrders.Away(first, last))).orderBy ?: return null
        val order = if (by < i.today) "Order today. It may not be there before you leave." else (if (by == i.today) "Order today" else "Order by ${TripFrame.short(by)}") + ", then the new pack is there before you leave."
        return RunsOut(m.id, title, on + order, false)
    }

    // ---- clothes ----

    private const val FROST = "frost"; private const val WARM = "warm"; private const val MILDER = "mild"; private const val LIGHTER = "light"

    /** Where the person is on each day of the trip: where they spend the night, and on the last day where they were. None while it cannot be said. */
    fun days(f: TripFrame): List<Pair<LocalDate, String>> {
        val a = f.first ?: return emptyList(); val b = f.last ?: a; if (f.month || b < a) return emptyList()
        val held = f.stops.filter { !it.cancelled }; val dated = held.filter { it.from != null }.sortedWith(compareBy({ it.from }, { it.to ?: it.from }))
        val stops = dated.ifEmpty { held.takeIf { it.size == 1 }.orEmpty() }.ifEmpty { return emptyList() }
        return generateSequence(a) { it.plusDays(1) }.takeWhile { it <= b }.map { d -> d to (stops.lastOrNull { it.from != null && it.from <= d } ?: stops.first()).place }.toList()
    }

    /** True when a day of [place] is near enough for a forecast to be asked for. */
    fun near(days: List<Pair<LocalDate, String>>, place: String, today: LocalDate) = days.any { it.second == place && it.first >= today && it.first <= today.plusDays(REACH) }

    private fun early(i: Input): Info? = i.first?.takeIf { i.days.isNotEmpty() && i.today < it.minusDays(REACH) }?.let { Info("No forecast yet", "It reaches your trip from ${TripFrame.short(it.minusDays(REACH))}.") }

    private fun clothes(i: Input): Pair<List<Line>, String> {
        if (i.days.isEmpty() || early(i) != null) return emptyList<Line>() to ""
        val known = i.days.mapNotNull { (d, p) -> i.skies[p]?.days?.get(d)?.let { Triple(d, p, it) } }; val by = known.groupBy { it.third.band }
        fun low(l: List<Triple<LocalDate, String, Day>>) = "${i.units.temp(l.minOf { it.third.low })}°"
        fun places(l: List<Triple<LocalDate, String, Day>>) = and(l.map { it.second }.distinct())
        fun band(b: String, title: (Int) -> String) = by[b]?.let { l -> clothing("$WEAR$b", title(l.size), "${places(l)}, " + if (b == FROST) "frost all day, down to ${low(l)}" else "up to ${i.units.temp(l.maxOf { it.third.high })}°", l.size, i.data) }
        val cool = known.filter { Units.up(it.third.low) < EVENING }; val wet = known.filter { it.third.wet }
        val rain = wet.filter { !it.third.snow }.map { it.first }; val snow = wet.filter { it.third.snow }.map { it.first }
        val lines = listOfNotNull(
            band(FROST) { "Very warm clothes for ${days(it)}" }, band(WARM) { "Warm clothes for ${days(it)}" }, band(MILDER) { "Clothes for $it mild ${if (it == 1) "day" else "days"}" }, band(LIGHTER) { "Light clothes for ${days(it)}" },
            // With warm or mild days on the list there is something warm in the bag.
            if (by.keys == setOf(LIGHTER) && cool.isNotEmpty()) Line("${WEAR}evening", "Something warm for the evenings", "${places(cool)}, down to ${low(cool)}") else null,
            // A tick of the rain jacket says nothing of shoes for the snow, so it is another line.
            if (wet.isEmpty()) null else Line(WEAR + if (snow.isEmpty()) "rain" else "snow", if (snow.isEmpty()) "Rain jacket" else "Waterproof jacket and shoes", listOfNotNull(on("rain", rain), on("snow", snow)).joinToString(", ").replaceFirstChar(Char::uppercase), wet.size),
        )
        return lines to foot(i)
    }
    private fun on(what: String, l: List<LocalDate>) = if (l.isEmpty()) null else "$what on " + if (l.size > NAMED) days(l.size) else dates(l)

    private fun clothing(key: String, title: String, note: String, n: Int, d: PackData): Line {
        val had = d.ticks[key]
        return Line(key, title, if (had != null && n - had >= OTHER_DAYS) "$note. It was ${days(had)} when you packed them." else note, n)
    }

    /** What the forecast lacks, whose it is and of when. */
    private fun foot(i: Input): String {
        val places = i.days.map { it.second }.distinct()
        val lost = places.filter { i.skies[it]?.found == false }; val read = places.mapNotNull { i.skies[it]?.at }.minOrNull()
        val open = i.days.filter { (d, p) -> d >= i.today && p !in lost && i.skies[p]?.days?.containsKey(d) != true }.map { it.first }
        val none = if (lost.isEmpty()) null else "No forecast for ${and(lost)}."
        if (read == null) return listOfNotNull(none, if (lost.size == places.size) null else if (i.net == Net.ASKING) "Asking for the forecast" else if (i.net == Net.FINE) null else "The forecast cannot be had now.").joinToString(" ")
        val yet = if (open.isEmpty()) null else "No forecast yet " + (if (open.size <= NAMED) "for ${dates(open)}." else if (open.last().toEpochDay() - open.first().toEpochDay() == open.size - 1L && open.last() == i.last) "from ${TripFrame.short(open.first())} on." else "for ${days(open.size)}.")
        val at = read.atZone(i.zone); val day = at.toLocalDate().let { if (it == i.today) "today" else TripFrame.short(it) }
        val whose = when (i.net) {
            Net.OFFLINE -> "You are offline. This is the forecast of $day, from MET Norway."
            Net.FAILED -> "The forecast cannot be had now. This is the one of $day, from MET Norway."
            else -> "Data from MET Norway, $day ${at.format(clock)}"
        }
        return listOfNotNull(none, yet, whose).joinToString(" ")
    }
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    private fun days(n: Int) = "$n ${if (n == 1) "day" else "days"}"
    /** "Tue 13, Fri 16 Apr": the month once for the days in it. */
    internal fun dates(l: List<LocalDate>): String = l.mapIndexed { n, d -> TripFrame.short(d).let { s -> if (l.getOrNull(n + 1)?.let { it.month == d.month && it.year == d.year } == true) s.substringBeforeLast(' ') else s } }.joinToString(", ")

    private fun plain(s: String) = Leg.plain(s)
    internal fun and(l: List<String>) = if (l.size < 2) l.joinToString("") else l.dropLast(1).joinToString(", ") + " and " + l.last()
}
