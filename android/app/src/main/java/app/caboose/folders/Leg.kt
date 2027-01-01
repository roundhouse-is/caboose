package app.caboose.folders

import app.caboose.mail.MailText
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** A place of a trip. [zone] is the name of its time zone, or an offset like +01:00. Blank is "local time", and nothing is converted. */
@Serializable
data class Spot(val name: String = "", /** The three letters of an airport. */ val code: String = "", val terminal: String = "", /** The gate, or the platform of a train. */ val gate: String = "",
    val address: String = "", val phone: String = "", val zone: String = "",
    /** The opening hours of a branch or desk, as written. */ val hours: String = "",
    /** Where [address] was found when no mail gave it, such as the company's own site, and on which day. Blank: from the mail. */ val site: String = "", val seen: String = "",
    /** Where the phone's place lookup put [address], 0 when it did not. */ val lat: Double = 0.0, val lon: Double = 0.0) {
    /** [o], with what it leaves open from here. A newer word about the place itself counts for all of it. */
    fun with(o: Spot, company: String = ""): Spot {
        // The address, telephone and hours are those of the desk at the old town or place.
        val moved = BookingTerms.movedPlace(this, o, company)
        return Spot(o.name.ifEmpty { name }, o.code.ifEmpty { code }, o.terminal.ifEmpty { terminal }, o.gate.ifEmpty { gate }, o.address.ifEmpty { if (moved) "" else address }, o.phone.ifEmpty { if (moved) "" else phone }, o.zone.ifEmpty { zone }, o.hours.ifEmpty { if (moved) "" else hours })
    }
    val known get() = name.isNotEmpty() || code.isNotEmpty() || address.isNotEmpty()
    /** The first line of [address], which is the street in most of them. */
    val street get() = address.substringBefore(',').trim()
    val shown get() = if (code.isEmpty() || code == name) name.ifEmpty { code } else "$name ($code)"

    companion object {
        private val word = Regex("^terminal\\b[\\s:.-]*", RegexOption.IGNORE_CASE)
        /** [s] without a leading word terminal, which a model copies from "Terminal 1" and every line puts in front itself. */
        fun terminal(s: String) = s.replaceFirst(word, "").ifEmpty { s }
    }
}

@Serializable data class Rider(val name: String, val seat: String = "")

/** The part of a ticket that another ticket has to cover, kept on the open step of an uncovered train. */
@Serializable data class CoverPart(val start: String, val from: String = "", val to: String = "") {
    fun text(): String = Json.encodeToString(serializer(), this)
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun of(s: String): CoverPart? = s.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString<CoverPart>(it) }.getOrNull() }

        /** The [FolderEntry.label] of the step for a train that the ticket does not cover, and the word that closes it. */
        const val LABEL = "cover"
        const val HAVE = "I have one"
        /** The word on the button that closes the step [e]. */
        fun button(e: FolderEntry): String = if (e.kind == "step" && e.label == LABEL) HAVE else "Done"
    }
}

/**
 * One thing that is booked for a time at a place: a flight, a stay, a table. It stands in [FolderEntry.plan], and [FolderEntry.value] is
 * when it starts. All times are those of the place they are about.
 */
@Serializable
data class Leg(
    val type: String = OTHER, val number: String = "", /** The airline, the hotel, the restaurant. */ val name: String = "", val booking: String = "",
    /** Where it is, or where it leaves. */ val from: Spot = Spot(), val to: Spot = Spot(),
    /** When it ends, like the start. Only a time, as T06:15, when nothing says on which day. */ val end: String = "",
    /** The times at which boarding begins and the gate closes. */ val boards: String = "", val closes: String = "",
    val people: List<Rider> = emptyList(), val cancelled: Boolean = false, /** It was in the booking data of the mail and was read by code. */ val data: Boolean = false,
    /** The ticket that names this part says that it is not valid for it, and the sentence that says so. */
    val notCovered: Boolean = false, val coverQuote: String = "",
    /** What the person said a rental without a return is: only the [END] of another one, or a car of its [OWN], see [RentalEnd]. */ val part: String = "",
) {
    val moves get() = type in ways
    /** [type], but one mail can call the same evening an event and another only a booking. */
    val kin get() = if (type == EVENT) OTHER else type
    val text get() = Json.encodeToString(this)

    /** "This ticket does not cover the 18:09 train to Tindvik. You need another one." */
    fun coverLine(start: String): String {
        val t = FolderCheck.time(start) ?: FolderTrip.clock(start)
        val noun = when (type) { FLIGHT -> "flight"; TRAIN -> "train"; BUS -> "bus"; BOAT -> "boat"; else -> "train" }
        val where = to.name.ifEmpty { to.code }
        return "This ticket does not cover the ${t?.toString() ?: "next"} $noun" + (if (where.isNotEmpty()) " to $where" else "") + ". You need another one."
    }

    /** The open step before the trip: "Get a ticket for the 18:09 train to Tindvik". */
    fun coverStep(start: String): String {
        val t = FolderCheck.time(start) ?: FolderTrip.clock(start)
        val noun = when (type) { FLIGHT -> "flight"; TRAIN -> "train"; BUS -> "bus"; BOAT -> "boat"; else -> "ticket" }
        val where = to.name.ifEmpty { to.code }
        return "Get a ticket for the " + (t?.let { "$it " } ?: "") + noun + (if (where.isNotEmpty()) " to $where" else "")
    }
    /** Where it ends: a flight in another place, the rest where they began. */
    val last get() = if (moves || to.known) to else from

    /** This, with what the newer [n] says in its place. When it starts at another time, the other times of before say nothing any more. */
    fun with(n: Leg, sameStart: Boolean): Leg {
        // Two travellers who booked by themselves, and a mail about their flight that names neither booking.
        val both = booking.isNotEmpty() && n.booking.isNotEmpty() && booking.split(", ").none { plain(it) == plain(n.booking) }
        val sameOrder = booking.isNotEmpty() && n.booking.isNotEmpty() && match(booking, n.booking)
        val distinct = n.booking.isNotEmpty() && (booking.isEmpty() || !match(booking, n.booking))
        // A mail of the same order never clears the uncovered note; a ticket with a booking number of its own does.
        val keepCover = when {
            sameOrder -> notCovered || n.notCovered
            distinct -> notCovered && n.notCovered
            else -> notCovered || n.notCovered
        }
        val quote = when {
            !keepCover -> ""
            n.notCovered -> n.coverQuote
            else -> coverQuote
        }
        val company = name.ifEmpty { n.name }
        return n.copy(number = n.number.ifEmpty { number }, name = n.name.ifEmpty { name }, booking = if (both) "$booking, ${n.booking}" else n.booking.ifEmpty { booking }, from = from.with(n.from, company), to = to.with(n.to, company),
            end = if (!sameStart && type != STAY) n.end else if (n.end.isEmpty()) end else FolderState.held(end, n.end), boards = n.boards.ifEmpty { if (sameStart) boards else "" }, closes = n.closes.ifEmpty { if (sameStart) closes else "" },
            people = if (both) Riders.once(people + n.people) else if (n.people.isEmpty()) people else n.people.map { p -> if (p.seat.isNotEmpty()) p else p.copy(seat = people.firstOrNull { plain(it.name) == plain(p.name) || Riders.same(it.name, p.name) }?.seat.orEmpty()) },
            cancelled = n.cancelled || (type == CAR && cancelled),
            notCovered = keepCover, coverQuote = quote)
    }

    /** What it is, in a few words. */
    fun title(words: String = ""): String = when (type) {
        FLIGHT -> "Flight"; TRAIN -> "Train"; BUS -> "Bus"; BOAT -> "Boat"
        STAY -> if (name.isEmpty()) words.ifEmpty { "Stay" } else "Stay at $name"
        CAR -> words.ifEmpty { if (name.isEmpty()) "Rental car" else "Car from $name" }
        TABLE -> if (name.isEmpty()) words.ifEmpty { "Table" } else "Table at $name"
        else -> words.ifEmpty { name.ifEmpty { "Booked" } }
    }.let { if (!moves) it else listOf(it, number, if (to.known) "to ${to.name.ifEmpty { to.code }}" else "").filter(String::isNotEmpty).joinToString(" ") }

    /** The branch of a rental where it is picked up, or with [end] where it goes back: a return branch of its own, else the same one. */
    fun branch(end: Boolean = false): Spot = if (end && (to.address.isNotEmpty() || to.name.isNotEmpty() && !match(to.name, from.name))) to else from

    /** "Kestrel Cars, 4 Harbour Road": the company and the street of the branch, or its name when no address is known. */
    fun desk(end: Boolean = false): String { val b = branch(end); return listOf(name, b.street.ifEmpty { b.name.takeIf { !match(it, name) }.orEmpty() }).filter { it.isNotEmpty() }.joinToString(", ") }

    /** What the person does at the desk of a rental, without the time. */
    fun pickUp(): String = desk().let { if (it.isEmpty()) "Pick up the rental car" else if (name.isEmpty()) "Pick up the rental car at $it" else "Pick up the car at $it" }
    fun giveBack(): String = desk(true).let { if (it.isEmpty()) "Return the rental car" else if (name.isEmpty()) "Return the rental car at $it" else "Return the car to $it" }

    /** Where Directions goes for a rental: the place found for the address, or the address itself. Blank when only a town or a name is known. */
    fun directions(end: Boolean = false): String = branch(end).let { b -> if (b.address.isEmpty()) "" else if (b.lat != 0.0 || b.lon != 0.0) "${b.lat},${b.lon}" else b.address }

    /** When and what, on one line, for a booking that starts at [start]. */
    fun line(start: String): String {
        val day = FolderCheck.date(start)?.let(FolderState::on) ?: return start
        return listOfNotNull(day + (FolderCheck.time(start)?.let { " at $it" } ?: ""), Zones.shown(from.zone).takeIf { FolderCheck.time(start) != null }, from.shown.takeIf { it.isNotEmpty() && (moves || it != name) }?.let { if (moves) "from $it" else it },
            from.terminal.ifEmpty { null }?.let { "terminal $it" }, from.gate.ifEmpty { null }?.let { if (type == FLIGHT) "gate $it" else "platform $it" }, closes.ifEmpty { null }?.let { "gate closes $it" },
            end.ifEmpty { null }?.let { (if (moves) "arrives " else "until ") + listOfNotNull(FolderCheck.date(it)?.let(FolderState::on), FolderCheck.time(it)?.toString()).joinToString(" at ") + if (moves && FolderCheck.time(it) != null) " ${Zones.shown(to.zone)}" else "" },
            booking.ifEmpty { null }?.let { "booking $it" }, if (cancelled) "cancelled" else null).joinToString(", ")
    }

    companion object {
        /** The [FolderEntry.kind] of an entry that has one of these. */
        const val KIND = "plan"
        const val END = "end"; const val OWN = "own"
        const val FLIGHT = "flight"; const val TRAIN = "train"; const val BUS = "bus"; const val BOAT = "boat"; const val STAY = "stay"; const val CAR = "car"; const val TABLE = "table"; const val EVENT = "event"; const val OTHER = "other"
        val ways = setOf(FLIGHT, TRAIN, BUS, BOAT)
        /** What one goes to for some hours. */
        val visits = setOf(TABLE, EVENT, OTHER)
        val types = ways + setOf(STAY, CAR) + visits

        private val json = Json { ignoreUnknownKeys = true }
        fun of(e: FolderEntry): Leg? = raw(e)?.let { l -> l.copy(from = shown(l.from), to = shown(l.to), people = Riders.once(l.people)) }
        /** The same as its source has it, to hold it against the words of that. */
        internal fun raw(e: FolderEntry): Leg? = if (e.kind != KIND) null else runCatching { json.decodeFromString<Leg>(e.plan) }.getOrNull()
        private fun shown(s: Spot) = s.copy(name = Riders.town(s.name), terminal = Spot.terminal(s.terminal))

        fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()
        private fun day(e: FolderEntry): LocalDate? = FolderCheck.date(e.value)
        private fun place(s: Spot) = s.code.ifEmpty { plain(s.name) }
        private fun match(a: String, b: String) = a.isNotEmpty() && plain(a) == plain(b)
        private fun route(a: Leg, b: Leg) = a.from.known && a.to.known && place(a.from) == place(b.from) && place(a.to) == place(b.to)

        /**
         * True when one begins where the other ends: the way back, or the next train after a change. All trains of a line have one number, "RE 5",
         * so the number alone does not make them one, and the way out would vanish behind the way back.
         */
        private fun onward(a: Leg, b: Leg): Boolean {
            if (!a.from.known || !a.to.known || !b.from.known || !b.to.known || BookingTerms.near(a.from, b.from) && BookingTerms.near(a.to, b.to)) return false
            return BookingTerms.near(a.to, b.from) || BookingTerms.near(a.from, b.to)
        }

        /** True when both legs know both endpoints and share no station: two separate rides that happen to use the same line number. */
        private fun disjoint(a: Leg, b: Leg): Boolean =
            a.from.known && a.to.known && b.from.known && b.to.known &&
                !BookingTerms.near(a.from, b.from) && !BookingTerms.near(a.to, b.to) &&
                !BookingTerms.near(a.to, b.from) && !BookingTerms.near(a.from, b.to)

        /**
         * How surely two entries are about the same booking, 0 for not at all. Two different booking numbers are two bookings. A flight keeps
         * its number when it is moved by a day, and within one booking another number on the same way at about the same time stands in for it.
         */
        fun rank(x: FolderEntry, y: FolderEntry): Int {
            val a = of(x) ?: return 0; val b = of(y) ?: return 0
            if (a.kin != b.kin || a.booking.isNotEmpty() && b.booking.isNotEmpty() && !match(a.booking, b.booking)) return 0
            if (a.notCovered != b.notCovered && !(a.booking.isNotEmpty() && b.booking.isNotEmpty() && match(a.booking, b.booking))) return 0
            val booked = match(a.booking, b.booking); val apart = day(x)?.let { d -> day(y)?.let { abs(ChronoUnit.DAYS.between(d, it)) } }
            if (a.moves) return if (onward(a, b) || disjoint(a, b)) 0 else when {
                match(a.number, b.number) -> if (apart == null) 2 else if (apart == 0L) 4 else if (apart == 1L) 3 else if (booked && (route(a, b) || !a.to.known || !b.to.known)) 1 else 0
                a.number.isNotEmpty() && b.number.isNotEmpty() -> if (booked && route(a, b) && apart != null && apart <= 1) 1 else 0
                apart == 0L && route(a, b) -> 2
                else -> if (booked && apart == null) 1 else 0
            }
            val named = match(a.name, b.name)
            // Two stays in one hotel are two, unless their nights overlap.
            fun over(e: FolderEntry, l: Leg) = day(e)?.let { d -> FolderCheck.date(l.end)?.let { d..it } }
            val nights = over(x, a)?.let { m -> over(y, b)?.let { n -> m.start < n.endInclusive && n.start < m.endInclusive } } == true
            return if (named && (booked || apart == 0L)) 4 else if (booked) 3 else if (named && (apart == null || apart == 1L || nights)) 2 else 0
        }

        /** For each of [all], oldest first, the later one that took its place. Entries of one mail stand side by side, also two that look alike. Only one that [holds] can take a place. */
        fun follow(all: List<FolderEntry>, holds: (FolderEntry) -> Boolean): Map<Long, Long> {
            val next = HashMap<Long, Long>(); val bySource = all.groupBy { it.sourceId }
            for (e in all) for (later in bySource.values.map { it.filter { n -> n.at > e.at && holds(n) } }.filter { it.isNotEmpty() }.sortedBy { it.first().at }) {
                val n = later.maxByOrNull { rank(e, it) } ?: continue; val r = rank(e, n)
                // The other flight of the same mail may be the one that is meant.
                if (r > 0 && bySource.getValue(e.sourceId).none { it.id != e.id && rank(it, n) > r }) { next[e.id] = n.id; break }
            }
            fun end(id: Long): Long = next[id]?.let(::end) ?: id
            return next.keys.associateWith(::end)
        }

        /**
         * [all] without a doubtful booking of a source that also gave a sure one for the same booking or flight. A model that reads one
         * paper twice guesses the second time, often with the day the paper came, and that guess would stand beside the booking as another.
         */
        fun once(all: List<FolderEntry>): List<FolderEntry> {
            val sure = all.filter { it.kind == KIND && it.doubt.isEmpty() }
            fun same(d: FolderEntry, s: FolderEntry) = s.source == d.source && s.sourceId == d.sourceId && (rank(d, s) > 0 || of(d)?.let { a -> of(s)?.let { b -> a.moves && a.type == b.type && match(a.number, b.number) && !onward(a, b) && !disjoint(a, b) } } == true)
            return all.filter { d -> d.kind != KIND || d.doubt.isEmpty() || sure.none { same(d, it) } }
        }

        fun clean(s: String, most: Int = 120) = MailText.header(s).take(most).trim()
    }
}
