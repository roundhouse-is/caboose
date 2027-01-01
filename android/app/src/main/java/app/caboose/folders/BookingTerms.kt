package app.caboose.folders

import java.time.LocalDate

/** Which terms belong to a booking of the trip, and when that booking is over: one rule for the card and the terms view. */
object BookingTerms {
    private fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()

    /** True when two comma separated booking numbers name at least one of the same bookings. */
    fun sameBooking(a: String, b: String): Boolean {
        val x = a.split(", ").map(::plain).filter { it.isNotEmpty() }
        val y = b.split(", ").map(::plain).filter { it.isNotEmpty() }
        return x.isNotEmpty() && x.any { it in y }
    }

    private fun sameSpot(a: app.caboose.folders.Spot, b: app.caboose.folders.Spot): Boolean {
        val ac = plain(a.code); val bc = plain(b.code)
        if (ac.isNotEmpty() && bc.isNotEmpty() && ac == bc) return true
        val an = plain(a.name); val bn = plain(b.name)
        if (an.isNotEmpty() && bn.isNotEmpty()) {
            if (an == bn) return true
            if (an.length >= 3 && bn.contains(an)) return true
            if (bn.length >= 3 && an.contains(bn)) return true
        }
        val aa = plain(a.address); val ba = plain(b.address)
        if (aa.isNotEmpty() && ba.isNotEmpty()) {
            if (aa == ba) return true
            if (an.length >= 3 && ba.contains(an)) return true
            if (bn.length >= 3 && aa.contains(bn)) return true
        }
        return false
    }

    /** True when [a] and [b] can be one place, also when one names only the town of the other. */
    fun near(a: Spot, b: Spot): Boolean = sameSpot(a, b)

    /**
     * True when [b] is written as the place [a]. Where [a] has an address only an address says so, "4 Harbour Road" and "4 Harbour Road,
     * Selvhaven": branches of one company or in one town have one name. The name counts for an [a] without an address.
     */
    fun onePlace(a: Spot, b: Spot): Boolean {
        val x = parts(a); val y = parts(b); val s = street(a); val t = street(b)
        fun one(p: String, q: String) = onePart(p, q, town = p.trim() != s && q.trim() != t)
        if (x.isNotEmpty()) return y.isNotEmpty() && (y.all { q -> x.any { one(it, q) } } || x.all { p -> y.any { one(p, it) } })
        return a.name.isNotBlank() && plain(a.name) == plain(b.name)
    }

    /** True when [a] and [b] are two places for sure: two addresses, each with its house. A town, a station or a desk without one can be the same place in other words. */
    fun twoPlaces(a: Spot, b: Spot): Boolean {
        fun house(s: Spot) = parts(s).any { p -> p.any(Char::isDigit) && words(p).any { it.length >= 3 && it.all(Char::isLetter) } && words(p).none(::postcode) }
        return house(a) && house(b) && !onePart(street(a), street(b)) && !onePlace(a, b) && !onePlace(b, a)
    }

    /** True when [o] moves the place away from [old], including a town-only change without street addresses. */
    fun movedPlace(old: Spot, o: Spot, company: String = ""): Boolean {
        if (twoPlaces(old, o)) return true
        if (!old.known || !o.known || onePlace(old, o) || onePlace(o, old)) return false
        val oc = plain(old.code); val nc = plain(o.code)
        if (oc.isNotEmpty() && nc.isNotEmpty()) return oc != nc
        val firm = plain(company)
        // A rental reminder may put the company name in the place field without repeating the town.
        if (old.address.isBlank() && firm.isNotEmpty() && plain(old.name) == firm) return false
        if (o.address.isBlank() && firm.isNotEmpty() && plain(o.name) == firm) return false
        if (o.address.isBlank() && plain(o.name) == plain(old.name)) return false
        val ot = TripFrame.town(old); val nt = TripFrame.town(o)
        if (firm.isNotEmpty() && (plain(ot) == firm || plain(nt) == firm)) return false
        if (old.address.isNotBlank() && o.address.isNotBlank() && ',' !in o.address && TripFrame.same(ot, o.address)) return false
        return ot.isNotEmpty() && nt.isNotEmpty() && !TripFrame.same(ot, nt)
    }

    /** True when [b] has the address [a], with the street too: "Selvhaven" is only the town of "9 Station Square, Selvhaven". */
    fun oneDesk(a: Spot, b: Spot): Boolean = b.address.isNotBlank() && onePlace(a, b) && onePart(street(a), street(b))

    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    private fun parts(s: Spot) = s.address.split(',').filter { plain(it).isNotEmpty() }
    private fun postcode(w: String) = w.length >= 4 && w.all(Char::isDigit)
    /** The street of [s]. The company can stand in front of it: "Kestrel Cars, 4 Harbour Road". */
    private fun street(s: Spot): String {
        val p = parts(s)
        fun house(i: Int) = p.getOrNull(i)?.let(::words).orEmpty().let { l -> l.none(::postcode) && l.any { it.length >= 3 && it.all(Char::isLetter) } && l.any { it.first().isDigit() } }
        return if (p.isNotEmpty() && p[0].none(Char::isDigit) && house(1)) p[1].trim() else s.street
    }
    /**
     * One part of an address written two ways, only where that is sure: the same letters, or the street word of a street with its number in its short form,
     * "4 Harbour Rd" and "4 Harbour Road" or "Hafenstr. 4" and "Hafenstraße 4". A [town] can stand with its postcode or without.
     */
    private fun onePart(a: String, b: String, town: Boolean = false): Boolean {
        if (plain(a) == plain(b)) return true
        val x = words(a); val y = words(b)
        if (town && x.any(::postcode) != y.any(::postcode)) return x.filterNot(::postcode).let { it.isNotEmpty() && it == y.filterNot(::postcode) }
        val i = x.indices.singleOrNull { x[it] != y.getOrNull(it) } ?: return false
        if (x.size != y.size || x.none { w -> w.any(Char::isDigit) } || !(x[i] + y[i]).all(Char::isLetter)) return false
        val (short, long) = listOf(x[i], y[i]).sortedBy { it.length }
        // "Hafenstr." has the word in it, and "4 Harbour Rd" ends with it, after a number and a name.
        if (short.endsWith("str") && long.removePrefix(short).let { it == "aße" || it == "asse" }) return true
        return i == x.lastIndex && i >= 2 && streets[short] == long
    }
    /** The short forms of a street word, as the post writes them. Any other two words are two streets: "Park" is not short for "Parkway". */
    private val streets = mapOf("rd" to "road", "st" to "street", "ave" to "avenue", "av" to "avenue", "blvd" to "boulevard", "ln" to "lane", "dr" to "drive", "sq" to "square",
        "ct" to "court", "pl" to "place", "ter" to "terrace", "hwy" to "highway", "pkwy" to "parkway", "cres" to "crescent", "cl" to "close", "gdns" to "gardens")

    /** One name inside the other is the same name: "Harbour museum" and "Harbour museum, Selvhaven". */
    private fun differ(a: String, b: String): Boolean {
        val x = plain(a); val y = plain(b)
        return x.isNotEmpty() && y.isNotEmpty() && !x.contains(y) && !y.contains(x)
    }

    /** The visits [a] and [b] when they are two entries of one mail. */
    private fun ofOneMail(a: FolderEntry, b: FolderEntry): Pair<Leg, Leg>? {
        if (a.id == b.id || a.sourceId == 0L || a.source != b.source || a.sourceId != b.sourceId || a.kind != Leg.KIND || b.kind != Leg.KIND) return null
        fun visit(e: FolderEntry) = Leg.of(e)?.takeIf { it.type in Leg.visits }
        return visit(a)?.let { x -> visit(b)?.let { x to it } }
    }

    /**
     * True when one mail was read twice for one visit, in whatever words: "Dinner" and "Table for two" at one time, in one place or with none
     * told. Another seller or another number makes them two.
     */
    fun oneVisit(a: FolderEntry, b: FolderEntry): Boolean {
        val (x, y) = ofOneMail(a, b) ?: return false
        val time = FolderCheck.time(a.value)
        if (time == null || time != FolderCheck.time(b.value) || FolderCheck.date(a.value) != FolderCheck.date(b.value)) return false
        if (x.from.known && y.from.known && !sameSpot(x.from, y.from)) return false
        fun other(p: String, q: String) = plain(p).isNotEmpty() && plain(q).isNotEmpty() && !sameBooking(p, q)
        return !differ(x.name, y.name) && !other(x.number, y.number) && !other(x.booking, y.booking)
    }

    /** True when one mail tells of two visits in different words. Then they are two, also with one name, see [oneVisit] for one that it tells twice. */
    fun apart(a: FolderEntry, b: FolderEntry): Boolean = ofOneMail(a, b) != null && differ(a.words, b.words) && !oneVisit(a, b)

    /**
     * True when two entries name the same moment: same day and kind with no contradiction; a different kind, number, name, from or to is
     * another moment. An order number alone does not make two visits one. A mail and its paper can word one visit differently, so the words
     * count only when a name is missing, or when the times differ too, as for two visits of one seller. A different time alone is not
     * another moment; the card shows both as a conflict. [FolderTrip.next] joins only what has the same time, so two mails of one pick-up would stand as two.
     */
    fun sameMoment(x: Leg, xDay: LocalDate, xTime: String?, xWords: String, y: Leg, yDay: LocalDate, yTime: String?, yWords: String): Boolean {
        if (xDay != yDay || x.kin != y.kin) return false
        val xn = plain(x.number); val yn = plain(y.number)
        if (xn.isNotEmpty() && yn.isNotEmpty() && xn != yn) return false
        if (x.from.known && y.from.known && !sameSpot(x.from, y.from)) return false
        if (x.to.known && y.to.known && !sameSpot(x.to, y.to)) return false
        if (!x.moves && differ(x.name, y.name)) return false
        val worded = x.name.isBlank() || y.name.isBlank() || xTime != null && yTime != null && xTime != yTime
        if (x.type in Leg.visits && worded && differ(xWords, yWords)) return false
        if (x.booking.isNotBlank() && y.booking.isNotBlank()) return sameBooking(x.booking, y.booking)
        if (x.from.known && y.from.known) return sameSpot(x.from, y.from)
        if (x.to.known && y.to.known) return sameSpot(x.to, y.to)
        return xWords == yWords
    }

    private fun uniqueKindIn(mail: Long, stop: Stop, trip: FolderTrip): Boolean {
        val keys = trip.stops.filter { it.leg.type == stop.leg.type && !it.leg.cancelled && mail in trip.mails(it) }.map { s -> plain(s.leg.booking).ifEmpty { "id:${s.entry.id}" } }.toSet()
        return keys.size == 1
    }

    /**
     * True when [a] is a term of [stop]'s booking: the same booking number; or, when no different numbers stand between them, one of
     * the mails that the booking comes from and the same kind, with no other booking of that kind in that mail.
     */
    fun matches(a: AgreementTerms.Agreement, stop: Stop, trip: FolderTrip): Boolean {
        if (a.id.isNotBlank() && stop.leg.booking.isNotBlank()) return sameBooking(a.id, stop.leg.booking)
        if (a.kind != stop.leg.type) return false
        val from = a.sources.map { it.id } + a.effective.map { it.source.id }
        return trip.mails(stop).any { it != 0L && it in from && uniqueKindIn(it, stop, trip) }
    }

    /** True when the last day of [stop]'s booking or stay is before [today]. */
    fun over(stop: Stop, today: LocalDate): Boolean = today > maxOf(stop.day, stop.endDay ?: stop.day)

    /** How the car of the booking that [stops] tell of has to come back, from the newest mail that says it. */
    fun fuel(stops: List<Stop>, trip: FolderTrip, agreements: List<AgreementTerms.Agreement>): String =
        agreements.filter { a -> stops.any { matches(a, it, trip) } }.flatMap { a -> a.effective.filter { it.fact.topic == "allowance.fuel" } }
            .maxWithOrNull(compareBy({ it.entry.at }, { it.entry.id }))?.fact?.summary?.trim().orEmpty()

    /** What else was agreed for the desk where a car is picked up, or for the door of an event: one line for each topic, the newest word on it. */
    fun agreed(stops: List<Stop>, trip: FolderTrip, agreements: List<AgreementTerms.Agreement>): List<String> {
        val topics = when (stops.first().leg.type) { Leg.CAR -> listOf("allowance.mileage", "included.excess", "excluded.excess"); Leg.EVENT -> listOf("deadlines.doors", "item_rules.bags"); else -> return emptyList() }
        val lines = agreements.filter { a -> stops.any { matches(a, it, trip) } }.flatMap { it.effective }
        return topics.mapNotNull { t -> lines.filter { it.fact.topic == t }.maxWithOrNull(compareBy({ it.entry.at }, { it.entry.id }))?.fact?.summary?.trim()?.ifEmpty { null } }.distinct()
    }

    /** The bring lines and deposit of the booking that [stops] tell of, newest first, and nothing from another booking. */
    fun termsFor(stops: List<Stop>, trip: FolderTrip, agreements: List<AgreementTerms.Agreement>): Pair<List<String>, String> {
        val matched = agreements.filter { a -> stops.any { matches(a, it, trip) } }
        val bring = matched.flatMap { a ->
            val all = ArrayList<AgreementTerms.TermLine>()
            all += a.effective.filter { it.fact.topic == "bring" }
            for (c in a.conflicts) if (c.topic == "bring") { all += c.first; all += c.second }
            all
        }.sortedWith(compareByDescending<AgreementTerms.TermLine> { it.entry.at }.thenByDescending { it.entry.id })
            .map { it.fact.summary.trim() }.filter { it.isNotEmpty() }.distinct()
        val deposit = matched.flatMap { a -> a.effective.filter { it.fact.topic == "price.deposit" || it.fact.topic == "deposit" } }
            .sortedWith(compareByDescending<AgreementTerms.TermLine> { it.entry.at }.thenByDescending { it.entry.id })
            .map { it.fact.summary.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return bring to deposit
    }
}
