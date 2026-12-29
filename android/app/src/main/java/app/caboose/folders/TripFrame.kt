package app.caboose.folders

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A stop that the person or the folder's line named. Days are ISO days, blank when nothing gave them yet. */
@Serializable
data class TripStated(val place: String, val from: String = "", val to: String = "", val source: String = MINE) {
    companion object { const val LINE = "line"; const val MINE = "mine" }
}

/**
 * What is stored of a trip in `folders.trip`: what the person set and the stops of the line. The rest is worked out each time by
 * [TripFrame.of]. [hidden] are gaps the person hid, [dropped] stops of bookings the person took off the list, as `place|first day`.
 */
@Serializable
data class TripData(val stops: List<TripStated> = emptyList(), val from: String = "", val to: String = "", val who: List<String> = emptyList(),
    val hidden: List<String> = emptyList(), val dropped: List<String> = emptyList(),
    /** The towns of the stops the person had on the page, so a stop that a booking adds later gets a receipt. */
    val seen: List<String> = emptyList(),
    /** The person tapped Not a trip: no later reading makes it a trip again. */
    val not: Boolean = false,
    /** The person turned Your calendar on for this folder: its events inside the frame are read. */
    val calendar: Boolean = false,
    /** The person said Not sure yet to When?: the card asks no more. */
    val unsure: Boolean = false,
    /** The card came back once with the days a booking gave, and the person kept or changed them. */
    val returned: Boolean = false,
    /** The span the mail search last covered, as [TripSearch.Window.key]: a frame that changes it is searched once over the new span. */
    val searched: String = "",
    /** The folder closed by itself after the trip once. Open again is for good: it does not close by itself again. */
    val closed: Boolean = false,
    /** What the person did on the packing list. */
    val pack: PackData = PackData()) {
    val text: String get() = if (this == TripData()) "" else json.encodeToString(this)
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun of(s: String): TripData = if (s.isBlank()) TripData() else runCatching { json.decodeFromString<TripData>(s) }.getOrDefault(TripData())
    }
}

/** A booking as the frame needs it. [mail] is the day of the mail it comes from, null when the person put it in. */
class TripBooking(val id: Long, val leg: Leg, val start: String, val mail: LocalDate?) {
    val day: LocalDate? = FolderCheck.date(start)
    val time: LocalTime? = FolderCheck.time(start)
    val endDay: LocalDate? get() = FolderCheck.date(leg.end)
    val endTime: LocalTime? get() = FolderCheck.time(leg.end) ?: FolderTrip.clock(leg.end)
}

/** An event of the person's calendar. [whole]: it lasts a whole day or more. */
class TripEvent(val title: String, val from: LocalDate, val to: LocalDate, val place: String, val whole: Boolean = true)

/** A town of the trip with its days: the first night to the morning it is left. [bookings] are ids, those that hold first. */
class TripTown(val place: String, val from: LocalDate?, val to: LocalDate?, val source: String, val bookings: List<Long>, val cancelled: Boolean, /** Its index in [TripData.stops], -1 for one from the bookings. */ val stated: Int = -1) {
    val key get() = "$place|${from ?: ""}"
}

class TripClash(val day: LocalDate, val words: String)

/** A booking outside the days the person set: the question, and the day the trip would then start or end. */
class TripAsk(val words: String, val day: LocalDate, val end: Boolean) {
    val key get() = "ask:$words"
}

/**
 * Where and when a trip is, who travels, and where each part comes from. Pure, so both phones give the same from the same cases in
 * `trips.json`. See "Each part of the frame" and "Stops" in `docs/design/trip-folder.md`.
 */
class TripFrame(
    val stops: List<TripTown>, val first: LocalDate?, val last: LocalDate?,
    /** Only a month is known, from the line: [first] and [last] are its first and last day. */
    val month: Boolean,
    /** Where the days come from, as the page says it. */
    val days: String,
    val who: List<String>, val whoLine: String, val compare: List<TripClash>,
    /** Bookings that lie outside the days the person set, as a question for the card. */
    val asks: List<TripAsk>,
    private val today: LocalDate,
) {
    private val held get() = stops.filter { !it.cancelled }
    /** The places in their order. Two stops in a row in one place are one to the person, also where they set both. */
    val towns: List<String> get() = held.fold(emptyList()) { l, s -> if (l.lastOrNull()?.let { plain(it) == plain(s.place) } == true) l else l + s.place }
    val places: String get() = towns.joinToString(", ")
    /** The days as the page shows them: "Wed 23 to Wed 30 Dec", or "December 2026". */
    val spoken: String get() = first?.let { if (month) it.format(monthYear) else span(it, last ?: it, today) }.orEmpty()
    /** The line under the folder's name. Several stops show their names, and the days go under them. */
    val line: String get() = if (towns.size == 1) listOf(places, spoken).filter { it.isNotEmpty() }.joinToString(", ") else places.ifEmpty { spoken }
    val empty get() = stops.isEmpty() && first == null

    /** Stops that bookings brought in since the person last had the page, each with its receipt: "Kornmark added, from Pension Lind's mail". */
    fun added(data: TripData): List<Pair<TripTown, String>> = if (data.seen.isEmpty()) emptyList() else held.filter { s -> s.stated < 0 && data.seen.none { same(it, s.place) } }
        .map { it to "${it.place} added, ${it.source.replaceFirstChar(Char::lowercase)}" }

    /** How far off the trip is on [day]: "in 4 days", "tomorrow", "Day 2 of 8", or blank after it and for a month. */
    fun soon(day: LocalDate): String {
        val a = first ?: return ""; val b = last ?: a
        if (month) return ""
        val off = java.time.temporal.ChronoUnit.DAYS.between(day, a)
        return when {
            off > 1 -> "in $off days"; off == 1L -> "tomorrow"
            day <= b -> "Day ${-off + 1} of ${java.time.temporal.ChronoUnit.DAYS.between(a, b) + 1}"
            else -> ""
        }
    }

    /** The days as a screen reader says them: "Wednesday 23 to Wednesday 30 December". */
    val heard: String get() {
        val a = first ?: return ""; val b = last ?: a
        if (month) return spoken
        val long = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
        return if (a == b) a.format(long) else if (a.month == b.month && a.year == b.year) "${a.format(DateTimeFormatter.ofPattern("EEEE d", Locale.ENGLISH))} to ${b.format(long)}" else "${a.format(long)} to ${b.format(long)}"
    }

    companion object {
        const val SET = "You set this"
        const val LINE = "From the folder name"
        const val CALENDAR = "From your calendar"
        /** A stop whose bookings are all cancelled leaves the list this long after, unless someone named it. */
        private const val GONE_AFTER = 7L
        private val weekday = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
        private val monthName = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
        private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
        private val mailDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        /** "Wed 23 to Wed 30 Dec", with the year only when the whole span lies in another year than [today]. */
        fun span(a: LocalDate, b: LocalDate, today: LocalDate): String {
            val year = if (a.year != today.year && b.year != today.year) " ${b.year}" else ""
            return when {
                a == b -> short(a) + year
                a.month == b.month && a.year == b.year -> "${a.format(weekday)} ${a.dayOfMonth} to ${b.format(weekday)} ${b.dayOfMonth} ${b.format(monthName)}$year"
                else -> "${short(a)} to ${short(b)}$year"
            }
        }
        /** "Sat 26 Dec". */
        fun short(d: LocalDate): String = "${d.format(weekday)} ${d.dayOfMonth} ${d.format(monthName)}"

        /** Words that name the way and not the town, in the names of airports and stations. A last resort, when there is no address. */
        private val ways = Regex("(?i)[\\s,-]+(airport|international|lufthavn|flughafen|flygplats|lentoasema|aeroporto|aeropuerto|aéroport|luchthaven|lotnisko|letiště|station|hbf|hauptbahnhof|bahnhof|central|centraal|stasjon|gare|stazione|estación|terminal)$")
        private val way = Regex("(?i)(?<!\\p{L})(airport|international|intl|aerodrome|lufthavn|flughafen|flygplats|lentoasema|aeroporto|aeropuerto|aéroport|luchthaven|lotnisko|letiště|station|hbf|hauptbahnhof|bahnhof|bhf|central|centraal|stasjon|gare|stazione|estación|estação|terminal)(?!\\p{L})")
        /** What a map looks for to find where a journey leaves: the airport or the station itself, never only its town. */
        fun stop(type: String, s: Spot): String {
            if (s.address.isNotEmpty()) return s.address
            val name = s.name.takeIf { it != s.code }.orEmpty(); val known = way.containsMatchIn(name)
            return when {
                type == Leg.FLIGHT -> listOf(name, if (name.isEmpty()) s.code else "", if (known) "" else "airport", if (name.isEmpty()) "" else s.code).filter { it.isNotEmpty() }.takeIf { s.known }?.joinToString(" ").orEmpty() + (if (s.known && s.terminal.isNotEmpty()) " terminal ${s.terminal}" else "")
                type == Leg.TRAIN && name.isNotEmpty() && !known -> "$name station"
                else -> name.ifEmpty { s.code }
            }
        }
        private val postal = Regex("^[A-Za-z]{0,3}[- ]?\\d[\\dA-Za-z -]*?\\s+(\\p{L}[\\p{L} .'-]*)$")

        /** The town of a place: from its address when it has one, else its name without the words of an airport or station. */
        fun town(s: Spot): String {
            val parts = s.address.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                parts.drop(1).firstNotNullOfOrNull { postal.matchEntire(it)?.groupValues?.get(1)?.trim() }?.let { return it }
                return parts[1].trimStart { it.isDigit() || it == ' ' || it == '-' }
            }
            var n = s.name.trim()
            while (true) { val m = ways.find(n) ?: break; n = n.substring(0, m.range.first).trim() }
            return n.ifEmpty { s.code }
        }

        private fun plain(s: String) = Leg.plain(s)
        private fun holds(text: String, name: String) = name.isNotEmpty() && Regex("(?<!\\p{L})${Regex.escape(name)}(?!\\p{L})", RegexOption.IGNORE_CASE).containsMatchIn(text)
        /** The same town: the same name, or one that stands in the other as a whole word. */
        fun same(a: String, b: String) = a.isNotEmpty() && b.isNotEmpty() && (plain(a) == plain(b) || holds(a, b) || holds(b, a))

        private fun noun(l: Leg) = when (l.type) {
            Leg.CAR -> "the rental"; Leg.STAY -> l.name.ifEmpty { "the stay" }; Leg.FLIGHT -> "the flight"; Leg.TRAIN -> "the train"
            Leg.BUS -> "the bus"; Leg.BOAT -> "the boat"; Leg.TABLE -> l.name.ifEmpty { "the table" }; Leg.EVENT -> l.name.ifEmpty { "the event" }; else -> "the booking"
        }
        /** "From the rental's mail of 2 Dec". */
        fun from(b: TripBooking): String = b.mail?.let { "From ${noun(b.leg)}'s mail of ${it.format(mailDay)}" } ?: "You added this"

        private class Part(val town: String, var from: LocalDate, var to: LocalDate?, val books: MutableList<TripBooking>, val source: String, val cancelled: Boolean, val firstMail: LocalDate?)

        /**
         * The frame of a trip. [stated] is what the person set and the stops of the line, [bookings] those of the folder, [line] the folder's
         * line, [calendar] the person's events when the calendar is turned on for the folder, and [me] the person's own name when known.
         */
        fun of(stated: TripData, bookings: List<TripBooking>, line: String, calendar: List<TripEvent>, today: LocalDate, me: String = ""): TripFrame {
            // A last day before the first (a typed one, an old save or a backup) is the first day alone: no range is made from the two.
            val setFrom = FolderCheck.date(stated.from); val setTo = FolderCheck.date(stated.to)?.let { t -> if (setFrom != null && t < setFrom) setFrom else t }
            fun within(b: TripBooking): Boolean {
                if (setFrom == null) return true
                val a = b.day ?: return false
                val z = b.endDay?.takeIf { it >= a } ?: a
                return !TripSearch.apart(setFrom, setTo ?: setFrom, a, z)
            }
            val dated = bookings.filter { it.day != null && within(it) }
            val held = dated.filter { !it.leg.cancelled }
            val stays = dated.filter { it.leg.type == Leg.STAY }
            val heldStays = stays.filter { !it.leg.cancelled }
            val ways = held.filter { it.leg.moves }.sortedWith(compareBy({ it.day }, { it.time ?: LocalTime.NOON }, { it.id }))
            val origin = ways.firstOrNull()?.let { town(it.leg.from) }.orEmpty()
            fun nights(b: TripBooking) = b.day!! to (b.endDay?.takeIf { it > b.day } ?: b.day.plusDays(1))

            val parts = ArrayList<Part>()
            for (b in stays) { val (a, z) = nights(b); parts += Part(town(b.leg.from), a, z, mutableListOf(b), from(b), b.leg.cancelled, b.mail) }
            for (b in dated.filter { it.leg.type == Leg.CAR }) {
                val t = town(b.leg.from)
                if (t.isEmpty() || stays.any { same(town(it.leg.from), t) }) continue
                parts += Part(t, b.day!!, b.endDay ?: b.day, mutableListOf(b), from(b), b.leg.cancelled, b.mail)
            }
            // A way after which the night is spent where it arrives: a change of train has no night there.
            for (w in ways) {
                val t = town(w.leg.to); val d = w.endDay ?: w.day!!; val at = w.endTime ?: LocalTime.NOON
                if (t.isEmpty() || same(t, origin) || heldStays.any { nights(it).let { (a, z) -> d >= a && d < z } }) continue
                val on = ways.filter { it !== w && same(town(it.leg.from), t) && (it.day!! > d || it.day == d && (it.time ?: LocalTime.MAX) >= at) }
                if (on.any { it.day == d }) continue
                // The way home after a stay, whose way out is in no mail: it ends where the person lives, and nobody stays there.
                if (on.isEmpty() && w === ways.last() && ways.none { it.day!! < w.day } && heldStays.isNotEmpty() && heldStays.all { nights(it).second <= d }) continue
                parts += Part(t, d, on.firstOrNull()?.day, mutableListOf(w), from(w), false, w.mail)
            }

            // Bookings in one town whose nights touch are one stop, also a cancelled one and the booking that took its place.
            val joined = ArrayList<Part>()
            for (p in parts.sortedWith(compareBy({ it.from }, { it.books.first().id }))) {
                val q = joined.firstOrNull { q -> same(q.town, p.town) && p.from <= (q.to ?: q.from) && q.from <= (p.to ?: p.from) }
                if (q == null) { joined += p; continue }
                q.books += p.books
                val heldNow = q.books.filter { !it.leg.cancelled }
                if (heldNow.isNotEmpty()) {
                    val span = joined.indexOf(q)
                    val ps = (listOf(q) + p).filter { !it.cancelled }
                    joined[span] = Part(q.town, ps.minOf { it.from }, ps.mapNotNull { it.to }.maxOrNull(), q.books, listOf(q, p).minByOrNull { it.firstMail ?: LocalDate.MAX }!!.source, false, listOfNotNull(q.firstMail, p.firstMail).minOrNull())
                } else { q.from = minOf(q.from, p.from); q.to = listOfNotNull(q.to, p.to).maxOrNull() }
            }

            // What the line or the person named takes the bookings of its town.
            val claimed = HashSet<Part>()
            val named = stated.stops.mapIndexed { i, s ->
                val a = FolderCheck.date(s.from); val z = FolderCheck.date(s.to)
                val mine = if (a != null) joined.filter { it !in claimed && same(it.town, s.place) && it.from <= (z ?: a) && a <= (it.to ?: it.from) }
                    else listOfNotNull(joined.firstOrNull { it !in claimed && same(it.town, s.place) })
                claimed += mine
                val books = mine.flatMap { it.books }
                val cancelled = books.isNotEmpty() && books.all { it.leg.cancelled }
                val source = if (s.source == TripStated.LINE) LINE else SET
                if (a != null) TripTown(s.place, a, z, source, order(books), cancelled, i)
                else TripTown(s.place, mine.minOfOrNull { it.from }, mine.mapNotNull { it.to }.maxOrNull(), source, order(books), cancelled, i)
            }
            val fromBookings = joined.filter { it !in claimed }.mapNotNull { p ->
                val cancelled = p.books.all { it.leg.cancelled }
                if (cancelled && p.books.mapNotNull { it.mail }.maxOrNull()?.let { !today.isBefore(it.plusDays(GONE_AFTER)) } == true) return@mapNotNull null
                TripTown(p.town, p.from, p.to, p.source, order(p.books), cancelled).takeIf { it.key !in stated.dropped }
            }

            // Events of the calendar give days only to a stop that has none, at its town.
            val whole = calendar.filter { it.whole && !it.to.isBefore(it.from) }
            val withEvents = named.map { s -> if (s.from != null) s else whole.firstOrNull { e -> same(e.place, s.place) || holds(e.title, s.place) }?.let { e -> TripTown(s.place, e.from, e.to, s.source, s.bookings, s.cancelled, s.stated) } ?: s }

            val stops = place(withEvents.filter { it.from != null } + fromBookings, withEvents.filter { it.from == null })

            // The first and last day: the person's, the bookings', the calendar's, the line's.
            val spanned = held.filter { it.leg.moves || it.leg.type == Leg.STAY || it.leg.type == Leg.CAR }
                .sortedWith(compareBy({ it.day }, { it.time ?: LocalTime.NOON }, { it.id }))
            var month = false
            val (first, last, days) = when {
                setFrom != null -> Triple(setFrom, setTo ?: setFrom, SET)
                spanned.isNotEmpty() -> Triple(spanned.first().day!!, spanned.maxOf { it.endDay?.takeIf { e -> e > it.day } ?: it.day!! }, from(spanned.first()))
                else -> {
                    val events = whole.filter { e -> stops.any { s -> same(e.place, s.place) || holds(e.title, s.place) } }
                    if (events.isNotEmpty()) Triple(events.minOf { it.from }, events.maxOf { it.to }, CALENDAR)
                    else lineDays(line, today)?.let { (a, z, m) -> month = m; Triple(a, z, LINE) } ?: Triple(null, null, "")
                }
            }

            val asks = if (setFrom == null) emptyList() else spanned.mapNotNull { b ->
                val end = b.endDay ?: b.day!!
                when {
                    setTo != null && end > setTo -> TripAsk("The ${noun(b.leg).removePrefix("the ")} now ends ${short(end)}, after your trip. Make the trip end then?", end, true)
                    b.day!! < setFrom -> TripAsk("The ${noun(b.leg).removePrefix("the ")} now starts ${short(b.day)}, before your trip. Make the trip start then?", b.day, false)
                    else -> null
                }
            }.distinctBy { it.words }.filter { it.key !in stated.hidden }

            val who = stated.who.ifEmpty { held.sortedWith(compareBy({ it.day }, { it.time ?: LocalTime.NOON })).flatMap { it.leg.people.map { p -> p.name } }.let(Riders::names) }
            val compare = clashes(heldStays)
            return TripFrame(stops, first, last, month, days, who, whoLine(who, me), compare, asks, today)
        }

        private fun order(books: List<TripBooking>) = books.sortedWith(compareBy({ it.leg.cancelled }, { it.day }, { it.id })).map { it.id }.distinct()

        /** Stops with days in their order, and each named stop without days after the one named before it. */
        private fun place(dated: List<TripTown>, undated: List<TripTown>): List<TripTown> {
            val out = dated.sortedWith(compareBy<TripTown>({ it.from }, { if (it.stated < 0) Int.MAX_VALUE else it.stated }, { it.to })).toMutableList()
            for (s in undated.sortedBy { it.stated }) {
                val before = out.indexOfLast { it.stated in 0 until s.stated }
                out.add(before + 1, s)
            }
            return out
        }

        private fun clashes(stays: List<TripBooking>): List<TripClash> {
            val byNight = sortedMapOf<LocalDate, MutableList<TripBooking>>()
            for (b in stays) { var d = b.day!!; val end = b.endDay?.takeIf { it > d } ?: d.plusDays(1); while (d < end) { byNight.getOrPut(d) { mutableListOf() } += b; d = d.plusDays(1) } }
            return byNight.filterValues { it.size > 1 }.map { (d, l) -> TripClash(d, "Two stays on ${short(d)}: ${l.map { it.leg.name.ifEmpty { "a stay" } }.let { n -> n.dropLast(1).joinToString(", ") + " and " + n.last() }}.") }
        }

        /** "You and Mia Berg". */
        fun whoLine(who: List<String>, me: String): String {
            val names = who.sortedBy { me.isBlank() || !Riders.same(it, me) }.map { if (me.isNotBlank() && Riders.same(it, me)) "You" else it }
            return if (names.size <= 1) names.joinToString("") else names.dropLast(1).joinToString(", ") + " and " + names.last()
        }

        private val range = Regex("(?<![\\d.])(\\d{1,2})\\.?\\s*(?:-|–|to|till|til|bis|au|al|tot|do)\\s*(\\d{1,2})\\.?\\s+(\\p{L}{3,12})\\.?(?:\\s+(\\d{4}))?(?!\\p{L})", RegexOption.IGNORE_CASE)
        private val word = Regex("\\p{L}{3,12}")
        private val year = Regex("(?<!\\d)(\\d{4})(?!\\d)")

        /** The days that the line names: a range, one or two days, or a month. A day without a year is the next one from [today]. */
        fun lineDays(line: String, today: LocalDate): Triple<LocalDate, LocalDate, Boolean>? {
            fun next(m: Int, d: Int, y: Int?): LocalDate? = runCatching { y?.let { LocalDate.of(it, m, d) } ?: LocalDate.of(today.year, m, d).let { if (it < today) it.plusYears(1) else it } }.getOrNull()
            range.find(line)?.let { r ->
                val m = FolderDates.month(r.groupValues[3])
                if (m != null) { val y = r.groupValues[4].toIntOrNull(); val z = next(m, r.groupValues[2].toInt(), y); val a = z?.let { runCatching { it.withDayOfMonth(r.groupValues[1].toInt()) }.getOrNull() }
                    if (a != null && z != null && a <= z) return Triple(a, z, false) }
            }
            val seen = FolderDates.find(line).filter { !it.unsure }
            if (seen.isNotEmpty()) {
                val a = next(seen.first().month, seen.first().day, seen.first().year); val z = next(seen.last().month, seen.last().day, seen.last().year ?: seen.first().year)
                if (a != null && z != null) return Triple(a, if (z < a) a else z, false)
            }
            val m = word.findAll(line).firstNotNullOfOrNull { FolderDates.month(it.value)?.let { n -> n to it.range } } ?: return null
            val y = year.find(line.substring(m.second.last + 1))?.groupValues?.get(1)?.toInt()
            val ym = y?.let { YearMonth.of(it, m.first) } ?: YearMonth.of(today.year, m.first).let { if (it < YearMonth.from(today)) it.plusYears(1) else it }
            return Triple(ym.atDay(1), ym.atEndOfMonth(), true)
        }
    }
}
