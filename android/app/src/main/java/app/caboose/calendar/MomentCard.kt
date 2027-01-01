package app.caboose.calendar

import app.caboose.folders.BoardingCode
import app.caboose.folders.BringSame
import app.caboose.folders.AgreementTerms
import app.caboose.folders.BookingTerms
import app.caboose.folders.Closing
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderTrip
import app.caboose.folders.Leg
import app.caboose.folders.MissingTime
import app.caboose.folders.Moment
import app.caboose.folders.RentalBranch
import app.caboose.folders.Rider
import app.caboose.folders.Riders
import app.caboose.folders.Spot
import app.caboose.folders.Stop
import app.caboose.folders.TripFrame
import app.caboose.folders.Zones
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The bring lines of one booking as a compact card shows them: same-meaning lines join, a missing answer keeps only the newest. */
object BringLines {
    /** Stable key for an answer whether the pair is asked either way round. */
    fun key(a: String, b: String): String = if (a <= b) "$a\u0000$b" else "$b\u0000$a"

    /**
     * [lines] newest first. [same] answers whether two lines mean the same thing; true joins, false keeps both, null (no answer) keeps
     * the newest and leaves the rest for All terms.
     */
    fun shown(lines: List<String>, same: (String, String) -> Boolean?): List<String> {
        val kept = ArrayList<String>()
        for (line in BringSame.joined(lines.map { it.trim() }.filter { it.isNotEmpty() }.distinct())) {
            if (kept.isEmpty()) { kept += line; continue }
            val answers = kept.map { same(it, line) }
            if (answers.any { it == true }) continue
            if (answers.any { it == null }) continue
            kept += line
        }
        return kept
    }
}

/**
 * The next booking of a trip as the top card shows it. Which moments there are, their order and when one is over come from [FolderTrip],
 * so the card names what the trip names. It adds the number, the hours, what to bring, the deposit and the phone, and joins the mails
 * about one booking: the fuller entry wins and takes what it lacks from the other. Two times for one moment stay a conflict until the
 * last of them.
 */
object MomentCard {
    data class Arrival(val name: String, val address: String, val lat: Double, val lon: Double, val at: Instant, /** The name of its zone, blank when it is not known. */ val zoneId: String = "")

    data class Card(
        val day: LocalDate, val time: String? = null, val times: List<String> = emptyList(), val conflict: Boolean = false,
        val title: String, /** The flight or the train, when the title says only what happens with it. */ val way: String = "",
        /** Whose clocks the time is on. */ val zone: String = "", /** The company or the house. */ val company: String = "",
        /** The branch, the town or the station, as the trip names it. */ val place: String = "", val address: String = "",
        val lat: Double = 0.0, val lon: Double = 0.0, /** Where the address was found when no mail gives it. */ val found: String = "",
        val booking: String = "", val phone: String = "", val hours: String = "", val deposit: String = "", val bring: List<String> = emptyList(),
        val gateLine: String = "", val coverLine: String = "",
        val after: String = "", val afterDoubtful: Boolean = false, /** The entries of what comes after. */ val afterSources: List<Long> = emptyList(), val doubtful: Boolean = false,
        val entryId: Long = 0, val folderId: Long = 0, val legType: String = "",
        /** The entries that the card shows as one. */ val sources: List<Long> = emptyList(),
        /** Every mail and paper that they come from, for the tickets. */ val mails: Set<Long> = emptySet(),
        /** The fuel rule of a rental, for its return. */ val fuel: String = "",
        /** The [Moment.role]. */ val role: String = "start",
        /** The instant it begins, the earliest that a mail names, and when it is past for one who said nothing. */ val at: Instant = Instant.EPOCH, val past: Instant = Instant.EPOCH,
        /** The name of the zone that [time] is in, blank when it is not known. */ val zoneId: String = "", val gateCloses: String = "",
        /** The person said that it is done. */ val closed: Boolean = false,
        /** Where and when a journey ends, which is where the person is after it. */ val arrives: Arrival? = null,
        /** In a notice: nobody knows yet whether the car goes back then or another one starts, see [app.caboose.folders.RentalEnd]. */ val asks: Boolean = false,
        /** In a notice: the times that the mails tell for it, when they are not one. */ val told: List<String> = emptyList(),
        /** The places that the mails of one booking tell, when they are not one. */ val places: List<String> = emptyList(),
        /** The time that a later mail changed, with its day when that is another one. */ val before: String = "",
        /** The booking was cancelled and nothing took its place. */ val cancelled: Boolean = false,
        /** Who goes, with the seats, when that says more than that the person goes. */ val people: List<String> = emptyList(),
        /** What was agreed for the desk or the door, besides the deposit and the fuel. */ val agreed: List<String> = emptyList(),
        /** "Return it at Tindvik, not at Selvhaven". */ val elsewhere: String = "",
        /** "7 minutes to change in Kornmark", and whether that is [short]. */ val change: String = "", val short: Boolean = false,
        /** What a chat can be asked when it is cancelled. */ val question: String = "",
        /** The town that a journey goes to. */ val goes: String = "",
        /** [time] is that of boarding, since nothing says when it leaves. */ val boarding: Boolean = false,
        /** When boarding is, where [time] is that of the departure. */ val boards: Instant? = null, /** When it leaves, where [time] is that of boarding or of the gate. */ val leaves: Instant? = null,
        /** The other time of a flight: "Leaves 11:30" beside boarding, "Boarding 11:00" beside the departure. */ val both: String = "", /** What the person has to check about the day. */ val check: String = "",
        /** What is asked while the time is missing. */ val ask: MissingTime.Ask? = null,
        /** What the map looks for of a journey: the airport or the station that it leaves from. */ val stop: String = "",
    ) {
        /** The word that closes it, blank when there is none. */
        val closing: String get() = if (cancelled) "Done" else if (asks) "" else Closing.word(legType, role)
        val timed: Boolean get() = time != null || times.isNotEmpty()
        /** The time in large: "From 15:00" for a room, "By 17:00" for what has to be back. */
        val clock: String get() = (time ?: times.joinToString(" or ")).let { if (it.isEmpty()) "" else if (boarding) "Boarding $it" else if (role == "end" && !asks) "By $it" else if (legType == Leg.STAY) "From $it" else it }
        /** The button that asks for another one in place of what was cancelled. */
        val others: String get() = if (question.isEmpty()) "" else "Other " + others(legType)
        /** From when on it stands on top: 18:00 on the day before for a flight, a return and a check-out, else 07:00 of its day, and midnight
         *  before an early start. */
        fun comes(zone: ZoneId): Instant {
            val z = Zones.of(zoneId) ?: zone
            return when {
                legType == Leg.FLIGHT || role == "end" -> day.minusDays(1).atTime(18, 0).atZone(z)
                timed && at < day.atTime(9, 0).atZone(z).toInstant() -> day.atStartOfDay(z)
                else -> day.atTime(7, 0).atZone(z)
            }.toInstant()
        }
        /** How long before it the notice of the day comes. */
        val lead: Duration get() = FolderTrip.lead(legType)
        /** True from the day of the moment on, or from its notice: before that there is nothing to close. */
        fun closable(now: Instant, today: LocalDate): Boolean = closing.isNotEmpty() && (cancelled || day <= today || timed && now >= at.minus(lead))
        /** "Kestrel Cars, 4 Harbour Road": the place and address once, with no town alone claim. */
        val placeLine: String get() {
            val a = address.trim(); val p = company.ifBlank { place }.trim()
            return when {
                a.isEmpty() -> p
                p.isEmpty() || plain(a).contains(plain(p)) -> a
                else -> "$p, $a"
            }
        }
        /** The company, when the title does not say it. */
        val companyShown: String get() = company.takeUnless { plain(title).contains(plain(it)) }.orEmpty()
        /** The place, when no other line of the card says it. */
        val placeShown: String get() = place.takeUnless { p -> plain(p) == plain(company) || listOf(title, address).any { plain(it).contains(plain(p)) } }.orEmpty()
        /** Directions only when an address or a found position is known, never to a town alone. */
        val directions: String get() = when {
            address.isBlank() -> ""
            lat != 0.0 || lon != 0.0 -> "$lat,$lon"
            else -> address
        }
        /** What the map can look for where no address is known: the airport or the station, or the house or company with its town or branch. */
        val map: String get() = when {
            address.isNotBlank() || stop.isBlank() && place.isBlank() -> ""
            stop.isNotBlank() -> stop
            company.isBlank() -> place
            // A company has many branches, so its name alone finds none of them.
            plain(place) == plain(company) -> if (legType == Leg.CAR) "" else place
            else -> "$company, $place"
        }
    }

    private fun others(type: String) = when (type) { Leg.FLIGHT -> "flights"; Leg.TRAIN -> "trains"; Leg.BUS -> "buses"; Leg.BOAT -> "boats"; Leg.STAY -> "places to stay"; Leg.CAR -> "rental cars"; Leg.TABLE -> "tables"; else -> "" }

    private fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()

    private fun sameMoment(a: Moment, b: Moment): Boolean =
        a.role == b.role && (BookingTerms.oneVisit(a.stop.entry, b.stop.entry) || !BookingTerms.apart(a.stop.entry, b.stop.entry) &&
            BookingTerms.sameMoment(a.stop.leg, a.day, a.time, a.stop.entry.words, b.stop.leg, b.day, b.time, b.stop.entry.words) || twoPlaces(a, b))

    /** One booking for which two mails tell two places: only its number says that it is one, so nothing else may differ. */
    private fun twoPlaces(a: Moment, b: Moment): Boolean {
        val x = a.stop.leg; val y = b.stop.leg
        return !x.moves && x.type == y.type && a.day == b.day && (a.time == null || b.time == null || a.time == b.time) && (a.stop.entry.source != b.stop.entry.source || a.stop.entry.sourceId != b.stop.entry.sourceId) &&
            x.booking.isNotBlank() && y.booking.isNotBlank() && BookingTerms.sameBooking(x.booking, y.booking) && (plain(x.name).isEmpty() || plain(y.name).isEmpty() || plain(x.name) == plain(y.name)) && BookingTerms.twoPlaces(spot(a), spot(b))
    }
    /** A place in one line: its street, or its name. */
    fun desk(s: Spot): String = s.street.ifEmpty { s.shown }
    /** The places of [l] that contradict each other, in their order. */
    private fun places(l: List<Moment>): List<String> = l.sortedBy { it.stop.entry.id }.map(::spot).filter { it.address.isNotBlank() }.fold(ArrayList<Spot>()) { out, s -> out.apply { if (isEmpty() || any { BookingTerms.twoPlaces(it, s) } && none { BookingTerms.onePlace(it, s) }) add(s) } }.map(::desk).distinct().takeIf { it.size > 1 }.orEmpty()

    private fun score(s: Stop): Int = listOf(
        s.entry.words.isNotBlank(), s.leg.name.isNotBlank(), s.leg.booking.isNotBlank(),
        s.leg.number.isNotBlank(), s.leg.from.name.isNotBlank(), s.leg.from.address.isNotBlank(),
        s.leg.from.phone.isNotBlank(), s.leg.from.hours.isNotBlank(), s.leg.to.name.isNotBlank(),
        s.leg.from.zone.isNotBlank(), s.start.contains('T'), s.leg.end.isNotBlank(),
    ).count { it }

    /** Where the person has to be for [m], or where they arrive. */
    private fun spot(m: Moment): Spot = if (m.role == "arrival" && m.stop.leg.type != Leg.CAR) m.stop.leg.to else spot(m.stop.leg, m.ends)
    fun spot(l: Leg, ends: Boolean): Spot {
        return when {
            l.type == Leg.CAR -> l.branch(ends)
            ends -> if (l.last.address.isEmpty() && l.from.address.isNotEmpty()) l.from else l.last
            else -> l.from
        }
    }

    /** True when [l] says that a car goes back at another place than where any of [stops] picks it up. */
    private fun elsewhere(l: Leg, stops: List<Stop>): Boolean =
        l.type == Leg.CAR && l.branch(true).let { it == l.to && it != l.from } && stops.none { BookingTerms.onePlace(l.to, it.leg.from) }

    private fun details(spot: Spot, flight: Boolean): String = listOf(
        spot.terminal.takeIf { it.isNotBlank() }?.let { "Terminal $it" },
        spot.gate.takeIf { it.isNotBlank() }?.let { if (flight) "Gate $it" else "Platform $it" },
    ).filterNotNull().joinToString(", ")

    private fun title(m: Moment): String {
        val l = m.stop.leg
        return when {
            l.type == Leg.CAR -> if (m.ends) "Return the car" else "Pick up the car"
            l.type == Leg.STAY -> if (m.ends) "Check out" else "Check in"
            m.role == "boarding" -> "Boarding"
            m.role == "gate" -> "Gate closes"
            m.role == "arrival" -> if (l.type == Leg.FLIGHT) "Lands" else "Arrives"
            else -> l.title(m.stop.entry.words)
        }
    }

    /** What the mails say about one moment of one booking, the fullest first. */
    private class Group(moments: List<Moment>, now: Instant) {
        val moments = moments.distinctBy { it.stop.entry.id }.sortedWith(compareByDescending<Moment> { score(it.stop) }.thenByDescending { it.stop.entry.at }.thenByDescending { it.stop.entry.id })
        val first = this.moments.first()
        /** When it leaves goes before when boarding is. */
        private val timed = moments.filter { it.time != null && !it.boards }.ifEmpty { moments.filter { it.time != null } }
        val boarding = timed.isNotEmpty() && timed.all { it.boards }
        val times = timed.mapNotNull { it.time }.distinct().sorted()
        /** A mail without the time stands at noon in the trip and lasts all day, and says nothing of the order or the end when another has the time. */
        private val open = timed.ifEmpty { moments }.filter { it.until > now }
        val over = open.isEmpty()
        val at: Instant? = open.minOfOrNull { it.at }
        /** When it begins, whatever time it is now. */
        val begins: Instant = timed.ifEmpty { moments }.minOf { it.at }
        val ends: Instant = timed.ifEmpty { moments }.maxOf { it.until }
        val doubtful = moments.any { it.stop.doubtful }
    }

    /** One line about [g]: the words of the trip for a room or a car, which name the house and say from when, else its title and times. */
    private fun said(g: Group): String {
        val leg = g.first.stop.leg
        if (g.times.size < 2 && (leg.type == Leg.STAY || leg.type == Leg.CAR)) return (g.moments.firstOrNull { it.time != null } ?: g.first).words
        return title(g.first) + if (g.times.isEmpty()) "" else (if (g.boarding) ", boarding " else " at ") + g.times.joinToString(" or ")
    }

    private fun cardOf(trip: FolderTrip, terms: AgreementTerms.Result, g: Group): Card {
        val stop = g.first.stop; val leg = stop.leg; val stops = g.moments.map { it.stop }
        // Where a mail names another place for the return, only such mails give the place.
        val there = g.moments.filter { it.ends && elsewhere(it.stop.leg, stops) }.ifEmpty { g.moments }
        // The address, its position and where it was found belong together: first one that a mail names for the return of the car, then any
        // from a mail or a paper, else from a lookup.
        val at = there.sortedByDescending { leg.type == Leg.CAR && it.ends && spot(it) == it.stop.leg.to }.map(::spot).let { all -> all.firstOrNull { it.address.isNotBlank() && it.site.isEmpty() } ?: all.firstOrNull { it.address.isNotBlank() } }
        val near = there.sortedByDescending { spot(it) == at }
        fun List<Moment>.pick(select: (Moment) -> String): String = firstNotNullOfOrNull { m -> select(m).ifBlank { null } }.orEmpty()
        // The telephone and the hours are of the desk at the address on the card. A mail without an address, or with one that was only looked
        // up, speaks of that desk too, but for the return of a car only when the car was picked up there.
        val same = at == null || leg.type != Leg.CAR || !g.first.ends || stops.any { BookingTerms.oneDesk(at, it.leg.from) }
        val desk = near.filter { m -> val s = spot(m); if (at == null || s.address.isBlank() || at.site.isEmpty() && s.site.isNotEmpty()) same else BookingTerms.oneDesk(at, s) }
        val company = if (leg.moves) "" else near.pick { m -> m.stop.leg.name.ifBlank { if (leg.type == Leg.STAY || leg.type == Leg.CAR) spot(m).name else "" } }
        val places = near.map { spot(it).shown }.filter { it.isNotBlank() }
        // Opening hours that were looked up belong to the address that was looked up.
        fun hours(m: Moment) = spot(m).hours.takeUnless { at?.site == "" && spot(m).site.isNotEmpty() && it == trip.state.place(m.stop.entry)?.hours }.orEmpty()
        val title = title(g.first)
        val change = if (g.first.role == "departure") trip.change(stop) else null
        val (bring, deposit) = BookingTerms.termsFor(stops, trip, terms.agreements)
        return Card(
            day = g.first.day, time = g.times.singleOrNull(), times = if (g.times.size > 1) g.times else emptyList(), conflict = g.times.size > 1,
            title = title, way = if (leg.moves) leg.title(stop.entry.words).takeIf { it != title }.orEmpty() else "",
            zone = (if (g.first.role == "arrival" || g.first.ends) Zones.shown(leg.last.zone) else MissingTime.zone(stop)).replaceFirstChar(Char::uppercase),
            company = company, place = places.firstOrNull { plain(it) != plain(company) } ?: places.firstOrNull().orEmpty(), address = at?.address.orEmpty(),
            lat = at?.lat ?: 0.0, lon = at?.lon ?: 0.0, found = at?.let(RentalBranch::found).orEmpty(),
            booking = g.moments.pick { it.stop.leg.booking }, phone = desk.pick { spot(it).phone }, hours = desk.pick(::hours), deposit = deposit,
            // What to bring is for the desk where the car is picked up.
            bring = if (leg.type == Leg.CAR && g.first.ends) emptyList() else bring,
            gateLine = if (leg.moves) details(spot(g.first), leg.type == Leg.FLIGHT) else "", coverLine = if (g.first.role == "departure") stop.coverLine else "",
            doubtful = g.doubtful, entryId = stop.entry.id, folderId = stop.entry.folderId, legType = leg.type,
            sources = stops.flatMap { s -> listOf(s.entry.id) + trip.state.parts(s.entry).sorted() + if (s.leg.type == Leg.CAR) trip.state.chain(s.entry).map { it.id } else emptyList() }.distinct(), mails = stops.flatMap(trip::mails).toSet(),
            fuel = if (leg.type == Leg.CAR && g.first.ends) BookingTerms.fuel(stops, trip, terms.agreements) else "",
            role = g.first.role, at = g.begins, past = past(trip, g),
            zoneId = if (g.first.role == "arrival" || g.first.ends) leg.last.zone else leg.from.zone, gateCloses = if (g.first.role == "departure") near.pick { it.stop.leg.closes }.removePrefix("T") else "",
            places = if (leg.moves) emptyList() else places(g.moments), closed = g.moments.any(trip::closed), arrives = if (leg.moves) arrival(trip, stops) else null,
            before = before(g.first), people = people(leg.type, stops), agreed = if (g.first.ends) emptyList() else BookingTerms.agreed(stops, trip, terms.agreements),
            elsewhere = there.firstOrNull { it.ends && elsewhere(it.stop.leg, stops) }?.let { m -> val from = named(m.stop.leg.from); if (from.isEmpty()) "" else "Return it at ${named(m.stop.leg.to)}, not at $from" }.orEmpty(),
            change = change?.second.orEmpty(), short = change != null && change.first < SHORT, cancelled = leg.cancelled, question = if (leg.cancelled) question(leg, title, g) else "", boarding = g.boarding,
            ask = if (g.first.ends || g.first.role != "departure" && g.first.role != "start" || g.times.isNotEmpty() && !g.boarding) null else MissingTime.of(stop, trip.state),
            goes = if (leg.moves) near.pick { m -> m.stop.leg.to.takeIf { it.known }?.let(TripFrame::town).orEmpty() } else "",
            stop = if (leg.moves) near.map { TripFrame.stop(leg.type, spot(it)) }.maxByOrNull { it.length }.orEmpty() else "",
            boards = if (g.first.role == "departure" && !g.boarding) stops.firstNotNullOfOrNull(trip::boarded) else null,
            leaves = if (g.first.role == "boarding" || g.first.role == "gate") stops.firstNotNullOfOrNull(trip::leaves) else null,
            both = if (!leg.moves || leg.cancelled) "" else when (g.first.role) {
                "boarding", "gate" -> stops.firstNotNullOfOrNull { it.time }?.let { "Leaves $it" }.orEmpty()
                "departure" -> if (g.boarding) "" else stops.firstNotNullOfOrNull { FolderTrip.clock(it.leg.boards) }?.let { "Boarding $it" }.orEmpty()
                else -> ""
            },
            check = if (g.first.role !in setOf("departure", "boarding", "gate") || leg.cancelled) "" else (if (g.first.role != "departure") null else if (g.boarding) stops.map { it.lateLine }.firstOrNull { it.isNotEmpty() } else stops.map { it.clash }.firstOrNull { it.isNotEmpty() })
                ?: stops.firstNotNullOfOrNull { s -> trip.state.mail(s.entry)?.let { BoardingCode.differs(it, s.leg.number, s.day, trip.home) }?.takeIf { it.isNotEmpty() } }.orEmpty(),
        )
    }

    /** Less than this between two trains is little. */
    private const val SHORT = 10
    private fun named(s: Spot) = s.name.ifEmpty { s.street }
    /** The time that a later mail changed, only for the moment that it was given for. */
    private fun before(m: Moment): String {
        val old = if (m.ends) m.stop.endBefore else if (m.role == "departure" || m.role == "start") m.stop.before else ""
        val day = FolderCheck.date(old); val time = FolderCheck.time(old) ?: FolderTrip.clock(old)
        return listOfNotNull(day?.takeIf { it != m.day }?.let(FolderTrip::short), time?.toString()).joinToString(", ")
    }
    /** Who goes and where they sit. That one person goes says nothing new, so then only the seat stands. */
    private fun people(type: String, stops: List<Stop>): List<String> {
        val all = stops.flatMap { it.leg.people }.fold(ArrayList<Rider>()) { out, r ->
            val i = out.indexOfFirst { if (r.name.isBlank() || it.name.isBlank()) r.name.isBlank() && it.name.isBlank() && it.seat == r.seat else Riders.same(it.name, r.name) }
            out.apply { if (i < 0) add(r) else this[i] = this[i].copy(seat = this[i].seat.ifEmpty { r.seat }) }
        }
        fun seat(p: Rider) = if (p.seat.isEmpty()) "" else "seat ${p.seat}"
        return if (all.size < 2) all.map(::seat).filter { it.isNotEmpty() }.map { it.replaceFirstChar(Char::uppercase) } else all.map { p -> listOf(p.name, seat(p)).filter { it.isNotEmpty() }.joinToString(", ") }
    }
    /** What a chat is asked in place of a booking that was cancelled. */
    private fun question(l: Leg, title: String, g: Group): String {
        val others = others(l.type); if (others.isEmpty()) return ""
        val what = if (l.moves) l.type + (if (l.number.isEmpty()) "" else " ${l.number}") + (if (l.from.known) " from ${l.from.name.ifEmpty { l.from.code }}" else "") + (if (l.to.known) " to ${l.to.name.ifEmpty { l.to.code }}" else "")
            else "booking" + (if (l.name.isEmpty()) "" else " at ${l.name}") + listOf(l.from.address, l.from.name).firstOrNull { it.isNotEmpty() && it != l.name }?.let { ", $it," }.orEmpty()
        return "My $what on ${FolderTrip.short(g.first.day)}${g.times.firstOrNull()?.let { " at $it" }.orEmpty()} is cancelled. What other $others are there?"
    }

    private fun arrival(trip: FolderTrip, stops: List<Stop>): Arrival? = trip.moments().filter { it.role == "arrival" && it.stop in stops }.maxWithOrNull(compareBy({ it.at }, { it.stop.leg.to.address.isNotBlank() }))
        ?.let { m -> val to = m.stop.leg.to; Arrival(to.name.ifEmpty { to.code }, to.address, to.lat, to.lon, m.at, to.zone) }

    /** When a moment is past for one who said nothing about it. */
    private fun past(trip: FolderTrip, g: Group): Instant {
        val leg = g.first.stop.leg; val stops = g.moments.map { it.stop }
        fun midnight(): Instant { val z = (Zones.of(if (g.first.ends) leg.last.zone else leg.from.zone) ?: trip.home); return g.first.day.plusDays(1).atStartOfDay(z).toInstant() }
        return when {
            leg.cancelled -> if (g.times.isEmpty()) g.ends else g.begins
            leg.moves -> trip.moments().filter { it.role == "arrival" && it.stop in stops }.maxOfOrNull { it.at }?.plus(Duration.ofHours(2)) ?: maxOf(midnight(), g.ends)
            g.times.isEmpty() -> g.ends
            leg.type == Leg.CAR -> if (g.first.ends) midnight() else g.ends
            leg.type == Leg.STAY -> if (g.first.ends) g.ends.plus(Duration.ofHours(1)) else g.ends
            else -> g.ends
        }
    }

    private fun joined(moments: List<Moment>): List<List<Moment>> {
        val joined = ArrayList<ArrayList<Moment>>()
        for (m in moments.sortedBy { it.at }) {
            val hit = joined.firstOrNull { g -> g.any { sameMoment(it, m) } }
            if (hit != null) hit += m else joined += arrayListOf(m)
        }
        return joined
    }

    /** Every moment of the trip at which the person has to be somewhere, in its order, also those that are past or closed: what the notices speak of. */
    fun all(trip: FolderTrip, terms: AgreementTerms.Result): List<Card> =
        joined((trip.moments() + trip.timeless()).filter { it.role == "departure" || it.role == "start" || it.role == "end" }).map { cardOf(trip, terms, Group(it, Instant.MIN)) }.sortedBy { it.at }

    /** What of [today] is no longer on the card and was not closed: the rows under Earlier today. A journey waits there until it has arrived. */
    fun earlier(trip: FolderTrip, terms: AgreementTerms.Result, now: Instant, today: LocalDate): List<Card> {
        val next = of(trip, terms, now, today)
        return joined(trip.moments().filter { it.role == "departure" || it.role == "start" || it.role == "end" }).filter { l -> l.none(trip::closed) }.map { Group(it, now) }
            .filter { g -> g.over && g.first.day == today && Closing.word(g.first.stop.leg.type, g.first.role).isNotEmpty() && trip.moments().none { it.role == "arrival" && it.until > now && g.moments.any { m -> m.stop === it.stop } } }
            .map { cardOf(trip, terms, it) }.filter { c -> next == null || c.role != next.role || c.sources.none { it in next.sources } }.sortedBy { it.at }
    }

    /** What was cancelled and has nothing in its place, from the mail that says so until its old time or the word of the person. It stands over the card and never in place of it: what is next still has its ticket. */
    fun cancelled(trip: FolderTrip, terms: AgreementTerms.Result, now: Instant): List<Card> =
        lost(trip, terms).filter { !it.closed && now < it.past }

    /** Everything that was cancelled, also when it is past or closed: what a card under an answer says of it. */
    fun lost(trip: FolderTrip, terms: AgreementTerms.Result): List<Card> = joined(trip.lost()).map { cardOf(trip, terms, Group(it, Instant.MIN)) }.sortedBy { it.at }

    /** What ends on a later day and is looked for before that. */
    private val lasting = setOf(Leg.CAR, Leg.STAY)

    /** The return of a car and the check-out of a stay come up on the day before, by the clock of the place. Until then they stand only on their
     *  own day in the list of days. A rental of a day and a stay of one night have it at once. */
    private fun waits(trip: FolderTrip, m: Moment, now: Instant): Boolean {
        val leg = m.stop.leg; if (leg.type !in lasting || !m.ends) return false
        return m.day > m.stop.day.plusDays(1) && m.day > now.atZone(Zones.of(leg.last.zone) ?: trip.home).toLocalDate().plusDays(1)
    }

    /** The return of the car or the check-out that [entry] books, for its row in the list of days. */
    fun returns(trip: FolderTrip, terms: AgreementTerms.Result, entry: Long): Card? = all(trip, terms).firstOrNull { it.legType in lasting && it.role == "end" && entry in it.sources }

    fun of(trip: FolderTrip, terms: AgreementTerms.Result, now: Instant, today: LocalDate, same: (String, String) -> Boolean? = { _, _ -> null }): Card? {
        val all = trip.moments().filter { it.until > now && !trip.closed(it) }
        val open = joined(trip.moments()).filter { l -> l.none(trip::closed) }.map { Group(it, now) }.filter { !it.over && !waits(trip, it.first, now) && !trip.gives(it.first, all, now) }.sortedBy { it.at }
        val group = open.firstOrNull() ?: return null
        val card = cardOf(trip, terms, group)
        // As FolderTrip.next: another booking with another number, and not one that stands on the same line.
        val stops = group.moments.map { it.stop }; val number = group.first.stop.leg.number; val lines = trip.lines(now)
        val next = open.firstOrNull { g ->
            g.moments.none { it.stop in stops } && g.moments.any { m -> lines.any { it.stop === m.stop && it.role == m.role } } && g.first.stop.leg.number.let { it.isEmpty() || it != number }
        } ?: return card.copy(bring = BringLines.shown(card.bring, same))
        val day = when (next.first.day) { card.day -> ""; today -> ", today"; today.plusDays(1) -> ", tomorrow"; else -> ", " + FolderTrip.on(next.first.day) }
        return card.copy(
            bring = BringLines.shown(card.bring, same), afterDoubtful = next.doubtful, afterSources = next.moments.map { it.stop.entry.id },
            after = day + ": " + said(next),
        )
    }
}
