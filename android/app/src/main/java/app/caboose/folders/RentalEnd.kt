package app.caboose.folders

import java.time.LocalTime
import java.time.ZoneId

/**
 * A mail or paper that only says when a rented car goes back. A reading gives it as a rental that starts then, so the folder would hold two
 * cars and the page would say "Pick up" at the return. Worked out each time from the entries, so folders that hold both are put right without
 * a new reading. Shared cases are in `rental-end.json`.
 */
object RentalEnd {
    const val WHICH = "Is this the return of your car?"
    const val IS_RETURN = "It is the return"; const val OTHER_CAR = "Another car"

    /** [entry] may be the return of [rental], or the start of another car: the page asks. */
    class Ask(val entry: FolderEntry, val rental: FolderEntry) {
        /** "Kornmark, Tue 9 Feb, 23:00". */
        val line: String get() = listOfNotNull(Leg.of(entry)?.let { desk(it, Leg.of(rental)) }?.let { it.name.ifEmpty { it.street } }, FolderCheck.date(entry.value)?.let(TripFrame::short), FolderCheck.time(entry.value)?.toString()).filter { it.isNotEmpty() }.joinToString(", ")
    }
    /** The return of [rental] that another, sure mail tells, for the notices: they come also when the rental is in doubt, and at the first of [times]. [asks]: nobody knows yet whether it is the return. */
    class End(val rental: Long, val asks: Boolean, val times: List<LocalTime>, /** Each time with the entry that tells it. */ val by: List<Pair<LocalTime, Long>> = emptyList())
    class Read(val entries: List<FolderEntry>, val asks: List<Ask>, val ends: List<End> = emptyList())

    private enum class Fit { JOIN, ASK }
    private class Car(val e: FolderEntry, val leg: Leg)
    private class Hit(val end: Car, val rental: FolderEntry, val fit: Fit)

    /** [all] with each such end on its rental, which takes the time from whichever has it, and without those that the page has to ask about. */
    fun of(all: List<FolderEntry>, mails: List<FolderMail>, zone: ZoneId): Read {
        val cars = all.filter { it.kind == Leg.KIND && !it.gone }.mapNotNull { e -> Leg.of(e)?.takeIf { it.type == Leg.CAR && !it.cancelled && FolderCheck.date(e.value) != null }?.let { Car(e, it) } }
        val ends = cars.filter { c -> (c.e.sure || c.e.doubt == FolderEntry.COMPARE) && (c.leg.part == Leg.END || c.leg.part != Leg.OWN && !c.e.mine && (c.leg.end.isEmpty() || c.leg.end == c.e.value)) }
        if (ends.isEmpty()) return Read(all, emptyList())
        val rentals = heads(cars.filter { it !in ends }.map { it.e }, ends.map { it.e.id }.toSet())
        val hits = ends.mapNotNull { b ->
            val l = rentals.filter { it.replacedBy == null && (it.sure || it.doubt == FolderEntry.COMPARE) }.mapNotNull { a -> fit(a, folded(a, rentals), b)?.let { Hit(b, a, it) } }
            l.firstOrNull { sameNumber(Leg.of(it.rental)!!, b.leg) } ?: l.firstOrNull { FolderCheck.date(folded(it.rental, rentals).second.end) == FolderCheck.date(b.e.value) } ?: l.maxByOrNull { it.rental.value }
        }
        val lone = ends.filter { b -> b.leg.part == Leg.END && hits.none { it.end === b } }.map { it.e.id }.toSet()
        if (hits.isEmpty() && lone.isEmpty()) return Read(all, emptyList())
        val taken = hits.map { it.end.e.id }.toSet()
        // What such an end had taken the place of holds again.
        val linked = heads(cars.filter { it.e.id !in taken }.map { it.e }, taken).associateBy { it.id }
        fun head(e: FolderEntry): FolderEntry = linked[linked[e.id]?.replacedBy]?.let(::head) ?: linked[e.id] ?: e
        val now = LinkedHashMap(all.associate { it.id to (linked[it.id] ?: it) })
        val first = now.values.toList()
        val told = hits.filter { it.end.e.sure }.groupBy { head(it.rental).id }.mapNotNull { (id, l) ->
            val a = now.getValue(id); val end = folded(a, first).second.end; val asks = l.any { it.fit == Fit.ASK }
            // What the person wrote is the one time.
            if (a.mine && end.isNotEmpty() && !asks) return@mapNotNull null
            val day = FolderCheck.date(if (asks) end else l.last().end.e.value)
            val by = (l.map { it.end.e.value to it.end.e.id } + (end to id)).filter { FolderCheck.date(it.first) == day }.mapNotNull { (v, from) -> FolderCheck.time(v)?.let { it to from } }.distinctBy { it.first }
            End(id, asks, by.map { it.first }.sorted(), by)
        }
        for (h in hits) {
            val b = h.end
            if (h.fit == Fit.ASK) { now -= b.e.id; continue }
            val id = head(h.rental).id; val a = now.getValue(id); val leg = Leg.of(a)!!; val whole = folded(a, now.values.toList()).second
            val told = whole.end.takeIf { FolderCheck.date(it) == FolderCheck.date(b.e.value) && FolderCheck.time(it) != null && (a.at > b.e.at || FolderCheck.time(b.e.value) == null) || a.mine && it.isNotEmpty() } ?: b.e.value
            val place = desk(b.leg, whole); val to = if (place.known) back(whole, place, b.e.at > a.at) else whole.to
            now[id] = settled(a.copy(plan = leg.copy(end = told, to = to).text), told != whole.end, mails, zone)
            now[b.e.id] = b.e.copy(value = a.value, replacedBy = id, plan = b.leg.copy(name = company(b.leg, whole), from = Spot(), to = to, end = told).text)
        }
        for (b in ends) if (b.e.id in lone) now[b.e.id] = now.getValue(b.e.id).copy(plan = b.leg.copy(end = b.e.value).text)
        return Read(now.values.toList(), hits.filter { it.fit == Fit.ASK }.map { Ask(it.end.e, now.getValue(head(it.rental).id)) }, told)
    }

    /** [l] linked anew where the link went to one of [out]. */
    private fun heads(l: List<FolderEntry>, out: Set<Long>): List<FolderEntry> {
        if (l.none { it.replacedBy in out }) return l
        val next = Leg.follow(l.sortedWith(compareBy({ it.at }, { it.id }))) { it.sure }
        return l.map { if (it.replacedBy in out) it.copy(replacedBy = next[it.id]) else it }
    }

    /** When [e] starts and what it is after all entries of [l] that it took the place of. */
    private fun folded(e: FolderEntry, l: List<FolderEntry>): Pair<String, Leg> =
        (l.filter { it.replacedBy == e.id && it.sure && it.id != e.id }.sortedWith(compareBy({ it.at }, { it.id })) + e).mapNotNull { n -> Leg.of(n)?.let { n.value to it } }
            .reduce { old, n -> FolderState.held(old.first, n.first).let { it to old.second.with(n.second, it == old.first) } }

    private fun numbers(l: Leg) = (l.booking.split(", ") + l.number).map(Leg::plain).filter { it.isNotEmpty() }.toSet()
    private fun sameNumber(a: Leg, b: Leg) = numbers(a).any { it in numbers(b) }
    /** The company of [l]. A reading that finds none can write the town in its place, also that of [rental]. */
    private fun company(l: Leg, rental: Leg? = null) = l.name.takeUnless { n -> listOfNotNull(l.from, l.to, rental?.last).any { s -> listOf(s.name, s.address, TripFrame.town(s)).any { Leg.plain(it) == Leg.plain(n) } } }.orEmpty()
    private fun desk(l: Leg, rental: Leg? = null) = if (l.to.known) l.to else if (l.from.known) l.from else if (company(l, rental).isEmpty()) Spot(l.name) else Spot()
    /** Where the car of [a] goes back when another mail names [place]: that place when it is another one and [newer], else with what it adds. */
    private fun back(a: Leg, place: Spot, newer: Boolean): Spot {
        val old = a.last; val other = !BookingTerms.near(old, place) || old.address.isNotEmpty() && place.address.isNotEmpty() && !BookingTerms.onePlace(old, place)
        return if (!old.known || other && newer) place else if (other || !a.to.known && (old.address.isNotEmpty() || place.address.isEmpty())) a.to else place.with(old)
    }

    /** Whether [b] is the end of the rental [rental], which is [r] by now, or null when it is another car. */
    private fun fit(rental: FolderEntry, r: Pair<String, Leg>, b: Car): Fit? {
        val start = FolderCheck.date(r.first) ?: return null; val a = r.second; val day = FolderCheck.date(b.e.value)!!; val told = b.leg.part == Leg.END
        val x = numbers(a); val y = numbers(b.leg); val same = sameNumber(a, b.leg)
        if (day < start || x.isNotEmpty() && y.isNotEmpty() && !same) return null
        if (told) return Fit.JOIN
        if (day == start || FolderCheck.date(a.end) != day) return null
        val firm = company(b.leg, a); val place = desk(b.leg, a)
        if (firm.isNotEmpty() && a.name.isNotEmpty() && Leg.plain(firm).let { p -> val q = Leg.plain(a.name); !p.contains(q) && !q.contains(p) }) return null
        if (place.known && a.last.known && !BookingTerms.near(a.last, place)) return null
        // Only the number says that it is the same car, and a mail that lists both can mean two under one number.
        return if (b.e.sure && same && (b.e.source != rental.source || b.e.sourceId != rental.sourceId)) Fit.JOIN else Fit.ASK
    }

    /** [a] without its doubt when that was only about the time of the return, which another mail [gave], see [PlanCheck]. */
    private fun settled(a: FolderEntry, gave: Boolean, mails: List<FolderMail>, zone: ZoneId): FolderEntry {
        if (!gave || a.doubt != FolderEntry.COMPARE || a.sure || a.source != FolderEntry.MAIL) return a
        val m = mails.firstOrNull { it.id == a.sourceId } ?: return a; val leg = Leg.of(a)!!
        val own = a.copy(plan = leg.copy(end = leg.end.take(10)).text)
        return if (FolderCheck.time(a.value) != null && FolderCheck.of(own, FolderPapers.speaker(m, mails).text, zone)?.doubt == "") a.copy(doubt = "") else a
    }
}
