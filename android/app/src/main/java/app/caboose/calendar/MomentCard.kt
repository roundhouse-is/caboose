package app.caboose.calendar

import app.caboose.folders.AgreementTerms
import app.caboose.folders.BookingTerms
import app.caboose.folders.FolderTrip
import app.caboose.folders.Leg
import app.caboose.folders.Moment
import app.caboose.folders.RentalBranch
import app.caboose.folders.Spot
import app.caboose.folders.Stop
import app.caboose.folders.TripPlace
import app.caboose.folders.Zones
import java.time.Instant
import java.time.LocalDate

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
        for (line in lines.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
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
    data class Card(
        val day: LocalDate, val time: String? = null, val times: List<String> = emptyList(), val conflict: Boolean = false,
        val title: String, /** The flight or the train, when the title says only what happens with it. */ val way: String = "",
        /** Whose clocks the time is on. */ val zone: String = "", /** The company or the house. */ val company: String = "",
        /** The branch, the town or the station, as the trip names it. */ val place: String = "", val address: String = "",
        val lat: Double = 0.0, val lon: Double = 0.0, /** Where the address was found when no mail gives it. */ val found: String = "",
        val booking: String = "", val phone: String = "", val hours: String = "", val deposit: String = "", val bring: List<String> = emptyList(),
        val gateLine: String = "", val coverLine: String = "",
        val after: String = "", val afterDoubtful: Boolean = false, val doubtful: Boolean = false,
        val entryId: Long = 0, val folderId: Long = 0, val legType: String = "",
        /** The entries that the card shows as one. */ val sources: List<Long> = emptyList(),
        /** Every mail and paper that they come from, for the tickets. */ val mails: Set<Long> = emptySet(),
    ) {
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
            address.isNotBlank() || place.isBlank() -> ""
            company.isBlank() -> place
            // A company has many branches, so its name alone finds none of them.
            plain(place) == plain(company) -> if (legType == Leg.CAR) "" else place
            else -> "$company, $place"
        }
    }

    private fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()

    private fun sameMoment(a: Moment, b: Moment): Boolean =
        a.role == b.role && BookingTerms.sameMoment(a.stop.leg, a.day, a.time, a.stop.entry.words, b.stop.leg, b.day, b.time, b.stop.entry.words)

    private fun score(s: Stop): Int = listOf(
        s.entry.words.isNotBlank(), s.leg.name.isNotBlank(), s.leg.booking.isNotBlank(),
        s.leg.number.isNotBlank(), s.leg.from.name.isNotBlank(), s.leg.from.address.isNotBlank(),
        s.leg.from.phone.isNotBlank(), s.leg.from.hours.isNotBlank(), s.leg.to.name.isNotBlank(),
        s.leg.from.zone.isNotBlank(), s.start.contains('T'), s.leg.end.isNotBlank(),
    ).count { it }

    /** Where the person has to be for [m], or where they arrive. */
    private fun spot(m: Moment): Spot {
        val l = m.stop.leg
        return when {
            l.type == Leg.CAR -> l.branch(m.ends)
            m.role == "arrival" -> l.to
            m.ends -> if (l.last.address.isEmpty() && l.from.address.isNotEmpty()) l.from else l.last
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
        val times = moments.mapNotNull { it.time }.distinct().sorted()
        /** A mail without the time stands at noon in the trip and lasts all day, and says nothing of the order or the end when another has the time. */
        private val open = moments.filter { it.time != null }.ifEmpty { moments }.filter { it.until > now }
        val over = open.isEmpty()
        val at: Instant? = open.minOfOrNull { it.at }
        val doubtful = moments.any { it.stop.doubtful }
    }

    /** One line about [g]: the words of the trip for a room or a car, which name the house and say from when, else its title and times. */
    private fun said(g: Group): String {
        val leg = g.first.stop.leg
        if (g.times.size < 2 && (leg.type == Leg.STAY || leg.type == Leg.CAR)) return (g.moments.firstOrNull { it.time != null } ?: g.first).words
        return title(g.first) + if (g.times.isEmpty()) "" else " at " + g.times.joinToString(" or ")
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
        fun hours(m: Moment) = spot(m).hours.takeUnless { at?.site == "" && spot(m).site.isNotEmpty() && it == TripPlace.of(m.stop.entry.place)?.hours }.orEmpty()
        val title = title(g.first)
        val (bring, deposit) = BookingTerms.termsFor(stops, trip, terms.agreements)
        return Card(
            day = g.first.day, time = g.times.singleOrNull(), times = if (g.times.size > 1) g.times else emptyList(), conflict = g.times.size > 1,
            title = title, way = if (leg.moves) leg.title(stop.entry.words).takeIf { it != title }.orEmpty() else "",
            zone = Zones.shown(if (g.first.role == "arrival" || g.first.ends) leg.last.zone else leg.from.zone).replaceFirstChar(Char::uppercase),
            company = company, place = places.firstOrNull { plain(it) != plain(company) } ?: places.firstOrNull().orEmpty(), address = at?.address.orEmpty(),
            lat = at?.lat ?: 0.0, lon = at?.lon ?: 0.0, found = at?.let(RentalBranch::found).orEmpty(),
            booking = g.moments.pick { it.stop.leg.booking }, phone = desk.pick { spot(it).phone }, hours = desk.pick(::hours), deposit = deposit,
            // What to bring is for the desk where the car is picked up.
            bring = if (leg.type == Leg.CAR && g.first.ends) emptyList() else bring,
            gateLine = if (leg.moves) details(spot(g.first), leg.type == Leg.FLIGHT) else "", coverLine = if (g.first.role == "departure") stop.coverLine else "",
            doubtful = g.doubtful, entryId = stop.entry.id, folderId = stop.entry.folderId, legType = leg.type,
            sources = stops.map { it.entry.id }, mails = stops.flatMap(trip::mails).toSet(),
        )
    }

    fun of(trip: FolderTrip, terms: AgreementTerms.Result, now: Instant, today: LocalDate, same: (String, String) -> Boolean? = { _, _ -> null }): Card? {
        val joined = ArrayList<ArrayList<Moment>>()
        for (m in trip.moments().sortedBy { it.at }) {
            val hit = joined.firstOrNull { g -> g.any { sameMoment(it, m) } }
            if (hit != null) hit += m else joined += arrayListOf(m)
        }
        val open = joined.map { Group(it, now) }.filter { !it.over }.sortedBy { it.at }
        val group = open.firstOrNull() ?: return null
        val card = cardOf(trip, terms, group)
        // As FolderTrip.next: another booking with another number, and not one that stands on the same line.
        val stops = group.moments.map { it.stop }; val number = group.first.stop.leg.number; val lines = trip.lines(now)
        val next = open.firstOrNull { g ->
            g.moments.none { it.stop in stops } && g.moments.any { m -> lines.any { it.stop === m.stop && it.role == m.role } } && g.first.stop.leg.number.let { it.isEmpty() || it != number }
        } ?: return card.copy(bring = BringLines.shown(card.bring, same))
        val day = when (next.first.day) { card.day -> ""; today -> ", today"; today.plusDays(1) -> ", tomorrow"; else -> ", " + FolderTrip.on(next.first.day) }
        return card.copy(
            bring = BringLines.shown(card.bring, same), afterDoubtful = next.doubtful,
            after = day + ": " + said(next),
        )
    }
}
