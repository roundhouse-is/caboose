package app.caboose.folders

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * One rental that several mails tell in parts: the confirmation has the company and the days, the contract or the invoice the number. A
 * reading gives each as a rental, and one without its company or its number has nothing in common with the other, see [Leg.rank]. Worked out
 * each time from the entries, like [RentalEnd], so folders that hold both are put right without a new reading. The cases are in
 * `trip-numbers.json`.
 */
object RentalSame {
    private class Car(val e: FolderEntry, val leg: Leg, val mail: FolderMail?) {
        val day: LocalDate = FolderCheck.date(e.value)!!
        val last: LocalDate? = FolderCheck.date(leg.end)?.takeIf { it > day }
        /** The day before the person wrote another one, by which the other parts still know it. */
        val was: LocalDate? = if (e.mine) FolderCheck.date(e.was)?.takeIf { it != day } else null
        val numbers = leg.booking.split(", ").filter { Leg.plain(it).isNotEmpty() }
    }

    /** [all] with the parts of each rental behind the newest of them, and without a town that stands in the place of a company. */
    fun of(all: List<FolderEntry>, mails: List<FolderMail>, zone: ZoneId): List<FolderEntry> {
        if (all.none { it.kind == Leg.KIND && Leg.of(it)?.type == Leg.CAR }) return all
        val byId = mails.associateBy { it.id }
        fun mail(e: FolderEntry) = if (e.source == FolderEntry.MAIL) byId[e.sourceId] else null
        val towns = towns(all.filter { it.kind == Leg.KIND && !it.gone }.mapNotNull(Leg::of))
        val now = LinkedHashMap(all.associate { it.id to it })
        for (e in all) {
            val l = Leg.of(e)?.takeIf { it.type == Leg.CAR && !e.mine && Leg.plain(it.name) in towns } ?: continue
            if (mail(e)?.let { Firm.sent(it, l.name) } == true) continue
            now[e.id] = e.copy(plan = l.copy(name = "", from = if (l.from.known) l.from else Spot(l.name)).text)
        }
        keepCancelled(now)
        fun cars() = now.values.filter { it.kind == Leg.KIND && it.sure }.mapNotNull { e -> Leg.of(e)?.takeIf { it.type == Leg.CAR && !it.cancelled && it.part.isEmpty() && FolderCheck.date(e.value) != null }?.let { Car(e, it, mail(e)) } }
        while (true) { val (id, by) = ended(cars(), now) ?: break; now[id] = now.getValue(id).copy(replacedBy = by) }
        extendRentals(now, zone)
        attachAfterCancel(now, ::mail)
        val cars = cars()
        val heads = cars.filter { it.e.replacedBy == null }.sortedWith(compareBy({ it.e.at }, { it.e.id }))
        val left = heads.toMutableList()
        while (left.isNotEmpty()) {
            val group = arrayListOf(left.removeAt(0))
            while (true) { val more = left.filter { o -> group.any { !apart(it, o, cars) && told(it, o) } }.ifEmpty { break }; group += more; left -= more.toSet() }
            // A part that fits two rentals says of neither that it is that one, so all of them stay.
            if (group.size < 2 || group.indices.any { i -> (i + 1 until group.size).any { apart(group[i], group[it], cars) } }) continue
            val head = group.filter { it.e.mine }.let { m -> if (m.size > 1) null else m.singleOrNull() ?: group.maxWith(compareBy({ it.e.at }, { it.e.id })) } ?: continue
            val whole = group.filter { it.last != null }.maxWithOrNull(compareBy({ it.e.at }, { it.e.id }))
            // The one with the return can have the day alone, and another part the time of that day.
            val start = if (whole == null || FolderCheck.time(whole.e.value) != null) whole?.e?.value else group.filter { it.day == whole.day && !it.e.mine && FolderCheck.time(it.e.value) != null }.maxWithOrNull(compareBy({ it.e.at }, { it.e.id }))?.e?.value ?: whole.e.value
            // The newest return can be the day alone, and an older part the time of that day.
            val end = if (whole == null || FolderCheck.time(whole.leg.end) != null) whole?.leg?.end else group.filter { it.last == whole.last && FolderCheck.time(it.leg.end) != null }.maxWithOrNull(compareBy({ it.e.at }, { it.e.id }))?.leg?.end ?: whole.leg.end
            var begins = start
            for (c in group.sortedWith(compareBy({ it.e.at }, { it.e.id }))) {
                val base = begins ?: whole?.e?.value
                val mailDay = Instant.ofEpochMilli(c.e.at).atZone(zone).toLocalDate()
                // A future start, or a new pick-up time sent on the pick-up day itself, moves the start; any other day without a return is the day of the paper.
                val moves = whole != null && base != null && c.last == null && !c.e.mine && c.e.at > whole.e.at &&
                    (c.day > mailDay || c.day == mailDay && c.day == FolderCheck.date(base) && FolderCheck.time(c.e.value) != null) &&
                    FolderState.held(base, c.e.value) != base
                if (moves) begins = c.e.value
                val value = if (begins != null && (c.last == null || c === whole) && !c.e.mine) begins else c.e.value
                // Another start takes the return away that only another part has, see [Leg.with].
                val plan = if (whole != null && end != null && (moves || c === whole || c.e.mine && c.leg.end.isEmpty() && whole.last!! > c.day)) c.leg.copy(end = end).text else now.getValue(c.e.id).plan
                now[c.e.id] = now.getValue(c.e.id).copy(value = value, plan = plan, replacedBy = head.e.id.takeIf { c !== head })
            }
            val moved = group.filter { it !== head }.map { it.e.id }.toSet()
            for (e in now.values.toList()) if (e.replacedBy in moved) now[e.id] = e.copy(replacedBy = head.e.id)
        }
        extendRentals(now, zone)
        return now.values.toList()
    }

    /** A later non-cancelled mail linked behind a cancelled rental keeps the rental cancelled instead of reviving it. */
    private fun keepCancelled(now: LinkedHashMap<Long, FolderEntry>) {
        val byHead = now.values.filter { it.kind == Leg.KIND && it.sure && it.replacedBy != null }.groupBy { it.replacedBy!! }
        for (head in now.values.toList()) {
            if (head.kind != Leg.KIND || !head.sure || head.replacedBy != null || head.mine) continue
            val hLeg = Leg.of(head)?.takeIf { it.type == Leg.CAR && !it.cancelled && it.part.isEmpty() } ?: continue
            val hasCancel = byHead[head.id].orEmpty().any { it.id != head.id && Leg.of(it)?.let { l -> l.type == Leg.CAR && l.cancelled } == true }
            if (hasCancel) now[head.id] = head.copy(plan = hLeg.copy(cancelled = true).text)
        }
    }

    /** An unlinked non-cancelled reminder sent after a rental was cancelled joins that cancelled chain unless it fits an active rental. */
    private fun attachAfterCancel(now: LinkedHashMap<Long, FolderEntry>, mail: (FolderEntry) -> FolderMail?) {
        fun carEntries() = now.values.filter { it.kind == Leg.KIND && it.sure && Leg.of(it)?.type == Leg.CAR }
        fun chainOf(head: FolderEntry, all: List<FolderEntry>) = all.filter { it.replacedBy == head.id && it.id != head.id } + head
        fun folded(chain: List<FolderEntry>): Pair<String, Leg>? {
            var out: Pair<String, Leg>? = null
            for (e in chain.sortedWith(compareBy({ it.at }, { it.id }))) {
                val l = Leg.of(e) ?: continue
                if (out == null) { out = e.value to l; continue }
                val next = if (e.value.isEmpty()) out.first else FolderState.held(out.first, e.value)
                out = next to out.second.with(l, e.value.isEmpty() || Bookings.sameStart(next, out.first))
            }
            return out
        }
        val attached = HashSet<Long>()
        fun matchesCancel(r: FolderEntry, rLeg: Leg, rDay: LocalDate, rLast: LocalDate?, rMail: FolderMail?, h: FolderEntry, all: List<FolderEntry>): Boolean {
            val chain = chainOf(h, all)
            val base = chain.filter { it.id !in attached }
            val cancelAt = base.filter { Leg.of(it)?.cancelled == true }.maxOfOrNull { it.at } ?: return false
            if (r.at <= cancelAt || chain.any { it.source == r.source && it.sourceId == r.sourceId }) return false
            val (hStart, hLeg) = folded(base) ?: return false
            if (rLeg.booking.isNotEmpty() && hLeg.booking.isNotEmpty() && !BookingTerms.sameBooking(hLeg.booking, rLeg.booking)) return false
            if (rLeg.name.isNotEmpty() && hLeg.name.isNotEmpty() && !Firm.alike(hLeg.name, rLeg.name)) return false
            if (BookingTerms.twoPlaces(hLeg.from, rLeg.from) || others(hLeg, rLeg)) return false
            val hEntry = h.copy(value = hStart, plan = hLeg.text)
            if (Leg.rank(hEntry, r) > 0) return true
            val hDay = FolderCheck.date(hStart) ?: return false
            val hLast = FolderCheck.date(hLeg.end)?.takeIf { it > hDay }
            val hMails = chain.mapNotNull(mail)
            val sameSide = (hLeg.name.isNotEmpty() && rLeg.name.isNotEmpty() && Firm.alike(hLeg.name, rLeg.name)) ||
                (rMail != null && hMails.any { Firm.oneSender(it, rMail) }) ||
                (rMail != null && hLeg.name.isNotEmpty() && (Firm.sent(rMail, hLeg.name) || Firm.named(rMail.text, hLeg.name))) ||
                (rLeg.name.isNotEmpty() && hMails.any { Firm.sent(it, rLeg.name) || Firm.named(it.text, rLeg.name) })
            val returnReminder = rLast == null && hLast != null && rDay == hLast && (!hLeg.last.known || !rLeg.from.known || BookingTerms.near(hLeg.last, rLeg.from)) && sameSide
            val bareReminder = rLast == null && (rLeg.booking.isEmpty() || hLeg.booking.isEmpty()) && (rLeg.name.isEmpty() || hLeg.name.isEmpty()) && meet(hDay, hLast, rDay, rLast) && sameSide
            return returnReminder || bareReminder
        }
        while (true) {
            var changed = false
            val pending = carEntries().filter { it.replacedBy == null && !it.mine && Leg.of(it)?.let { l -> !l.cancelled && l.part.isEmpty() } == true }
                .sortedWith(compareBy({ it.at }, { it.id }))
            for (r in pending) {
                val rawLeg = Leg.of(r) ?: continue
                val all = carEntries()
                val rChain = chainOf(r, all)
                if (rChain.any { it.mine }) continue
                val (rStart, rLeg) = folded(rChain) ?: continue
                if (rLeg.cancelled || rLeg.part.isNotEmpty()) continue
                val rDay = FolderCheck.date(rStart) ?: continue
                val rLast = FolderCheck.date(rLeg.end)?.takeIf { it > rDay }
                val rMail = mail(r)
                val rEntry = r.copy(value = rStart, plan = rLeg.text)
                val rCar = Car(rEntry, rLeg, rMail)
                val match = all.filter { it.replacedBy == null && Leg.of(it)?.let { l -> l.cancelled && l.part.isEmpty() } == true }
                    .filter { matchesCancel(rEntry, rLeg, rDay, rLast, rMail, it, all) }
                    .singleOrNull() ?: continue
                val active = all.filter { it.replacedBy == null && it.id != r.id && Leg.of(it)?.let { l -> !l.cancelled && l.part.isEmpty() } == true }
                    .mapNotNull { h -> folded(chainOf(h, all))?.let { (s, l) -> if (!l.cancelled && l.part.isEmpty() && FolderCheck.date(s) != null) Car(h.copy(value = s, plan = l.text), l, mail(h)) else null } }
                val fitsActive = active.any { u ->
                    val substantive = u.last != null || u.numbers.isNotEmpty() || u.e.mine
                    if (!substantive && matchesCancel(u.e, u.leg, u.day, u.last, u.mail, match, all)) return@any false
                    val returnConflict = (rLeg.booking.isNotEmpty() && u.leg.booking.isNotEmpty() && !BookingTerms.sameBooking(u.leg.booking, rLeg.booking)) ||
                        (rLeg.name.isNotEmpty() && u.leg.name.isNotEmpty() && !Firm.alike(u.leg.name, rLeg.name)) ||
                        (u.leg.last.known && rLeg.from.known && !BookingTerms.near(u.leg.last, rLeg.from)) ||
                        others(u.leg, rLeg)
                    val returnFits = rLast == null && u.last != null && rDay == u.last && !returnConflict && told(u, rCar)
                    Leg.rank(u.e, rEntry) > 0 || (u.e.source == r.source && u.e.sourceId == r.sourceId) || (!apart(u, rCar, active) && told(u, rCar)) || returnFits
                }
                if (fitsActive) continue
                val hStart = folded(chainOf(match, all).filter { it.id !in attached })?.first
                val hDay = hStart?.let(FolderCheck::date)
                val value = if (rLast == null && hStart != null && hDay != null) {
                    if (rDay == hDay) FolderState.held(hStart, r.value) else hStart
                } else r.value
                now[r.id] = r.copy(value = value, plan = rawLeg.copy(cancelled = true).text, replacedBy = null)
                now[match.id] = match.copy(replacedBy = r.id)
                for (x in now.values.toList()) if (x.replacedBy == match.id) now[x.id] = x.copy(replacedBy = r.id)
                attached += r.id
                changed = true
            }
            if (!changed) break
        }
    }

    /** A same-rental extension keeps the earlier pick-up start and extends the return end instead of replacing the whole rental. */
    private fun extendRentals(now: LinkedHashMap<Long, FolderEntry>, zone: ZoneId) {
        val byHead = now.values.filter { it.kind == Leg.KIND && it.sure && it.replacedBy != null }.groupBy { it.replacedBy!! }
        for (head in now.values.toList()) {
            if (head.kind != Leg.KIND || !head.sure || head.replacedBy != null) continue
            Leg.of(head)?.takeIf { it.type == Leg.CAR && !it.cancelled && it.part.isEmpty() } ?: continue
            val parts = byHead[head.id]?.filter { it.id != head.id && Leg.of(it)?.type == Leg.CAR }.orEmpty()
            if (parts.isEmpty()) continue
            val chain = (parts + head).sortedWith(compareBy({ it.at }, { it.id }))
            if (chain.any { Leg.of(it)?.cancelled == true }) continue
            var baseStart = ""
            var baseEnd = ""
            for (e in chain) {
                val l = Leg.of(e) ?: continue
                if (l.part.isNotEmpty()) continue
                val day = FolderCheck.date(e.value) ?: continue
                if (baseStart.isEmpty()) { baseStart = e.value; baseEnd = l.end; continue }
                val baseDay = FolderCheck.date(baseStart)!!
                val baseEndDay = FolderCheck.date(baseEnd)
                val mailDay = Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate()
                val extEnd = if (!e.mine && baseEndDay != null && day > baseDay) extensionEnd(baseDay, baseEnd, baseEndDay, e.value, day, l.end, mailDay) else null
                if (extEnd != null) {
                    val plan = if (l.end.isEmpty()) l.copy(end = extEnd).text else e.plan
                    now[e.id] = e.copy(value = baseStart, plan = plan)
                    baseEnd = FolderState.held(baseEnd, extEnd)
                } else {
                    val nextStart = FolderState.held(baseStart, e.value)
                    val sameStart = Bookings.sameStart(nextStart, baseStart)
                    baseEnd = if (!sameStart) l.end else if (l.end.isEmpty()) baseEnd else FolderState.held(baseEnd, l.end)
                    baseStart = nextStart
                }
            }
        }
    }

    private fun extensionEnd(baseDay: LocalDate, baseEnd: String, baseEndDay: LocalDate, newStart: String, newDay: LocalDate, newEnd: String, mailDay: LocalDate): String? {
        val newEndDay = FolderCheck.date(newEnd)
        if (newEndDay != null) {
            if (newEndDay < newDay || !laterEnd(newEnd, baseEnd)) return null
            val atEnd = newDay == baseEndDay || newDay == baseEndDay.plusDays(1)
            val midRental = mailDay >= baseDay && newDay < baseEndDay
            val afterReturn = mailDay > baseEndDay && newDay > baseEndDay
            return if (atEnd || midRental || afterReturn) newEnd else null
        }
        if (newEnd.isNotEmpty()) return null
        return if (newDay > baseEndDay && mailDay >= baseDay && newDay > mailDay) newStart else null
    }

    private fun laterEnd(newEnd: String, oldEnd: String): Boolean {
        val nd = FolderCheck.date(newEnd) ?: return false
        val od = FolderCheck.date(oldEnd) ?: return false
        if (nd != od) return nd > od
        val nt = FolderCheck.time(newEnd) ?: FolderTrip.clock(newEnd)
        val ot = FolderCheck.time(oldEnd) ?: FolderTrip.clock(oldEnd)
        return nt != null && (ot == null || nt > ot)
    }

    /**
     * A rental of [cars] whose other part was cancelled or moved so far that the two share nothing any more, with what took its place, or null.
     * That mail knew one number or one company and speaks of the whole rental.
     */
    private fun ended(cars: List<Car>, now: Map<Long, FolderEntry>): Pair<Long, Long>? {
        val heads = cars.filter { it.e.replacedBy == null }
        fun one(a: Car, b: Car) = !apart(a, b, cars) && told(a, b)
        for (q in heads) if (!q.e.mine) {
            val parts = cars.filter { it.e.replacedBy != null && one(it, q) }
            val n = parts.mapNotNull { now[it.e.replacedBy] }.distinctBy { it.id }.singleOrNull()?.takeIf { it.at > q.e.at } ?: continue
            val l = Leg.of(n)?.takeIf { it.type == Leg.CAR && it.part.isEmpty() } ?: continue
            if (!l.cancelled) {
                val c = cars.firstOrNull { it.e.id == n.id } ?: continue
                // One that starts as this one ends can be its return, see [RentalEnd].
                if (!apart(q, c, cars) || c.last == null && c.day == q.last) continue
            }
            // It fits another rental as well.
            if (heads.any { r -> r !== q && r.e.id != n.id && one(q, r) && parts.none { one(it, r) } }) continue
            return q.e.id to n.id
        }
        return null
    }

    /** The towns that the bookings name: those of their addresses, those of a journey, and the place of a rental that has a company beside it. */
    private fun towns(legs: List<Leg>): Set<String> = legs.flatMap { l -> listOf(l.from, l.to).filter { s -> s.address.split(',').count { it.isNotBlank() } > 1 || l.moves || l.type == Leg.CAR && l.name.isNotEmpty() && Leg.plain(l.name) != Leg.plain(s.name) } }
        .map { Leg.plain(TripFrame.town(it)) }.filter { it.isNotEmpty() }.toSet()

    /** True when [a] and [b] cannot be one rental: other days, another company, another number, or two that one mail tells of. */
    private fun apart(a: Car, b: Car, cars: List<Car>): Boolean {
        if (!meet(a.day, a.last, b.day, b.last) && !(a.was != null && meet(a.was, null, b.day, b.last)) && !(b.was != null && meet(a.day, a.last, b.was, null))) return true
        // A mail and its paper came at one time, so neither is the newer word: what they tell differently is asked, see [Ahead].
        if (a.e.at == b.e.at) { if (otherTime(a.e.value, b.e.value) || a.last != null && b.last != null && (a.last != b.last || otherTime(a.leg.end, b.leg.end)) || BookingTerms.twoPlaces(a.leg.from, b.leg.from) || BookingTerms.twoPlaces(a.leg.to, b.leg.to)) return true }
        else if (Leg.rank(a.e, b.e) > 0) return true
        if (!BookingTerms.sameBooking(a.leg.booking, b.leg.booking) && (BookingTerms.twoPlaces(a.leg.from, b.leg.from) || others(a.leg, b.leg))) return true
        if (a.leg.name.isNotEmpty() && b.leg.name.isNotEmpty() && !Firm.alike(a.leg.name, b.leg.name)) return true
        // One mail read twice: what the one has, the other lacks. Two cars of one mail are both told in full.
        if (a.e.source == b.e.source && a.e.sourceId == b.e.sourceId) return a.day != b.day || a.leg.name.isEmpty() == b.leg.name.isEmpty() || a.numbers.isEmpty() == b.numbers.isEmpty()
        return a.numbers.isNotEmpty() && b.numbers.isNotEmpty() && !BookingTerms.sameBooking(a.leg.booking, b.leg.booking) && !names(a, b, cars) && !names(b, a, cars)
    }

    private fun otherTime(a: String, b: String): Boolean { val x = FolderCheck.time(a); val y = FolderCheck.time(b); return x != null && y != null && x != y }

    /** True when a rental from [a] to [x] and one from [b] to [y] share days. One without a return has only its start. */
    private fun meet(a: LocalDate, x: LocalDate?, b: LocalDate, y: LocalDate?): Boolean =
        a == b || if (x != null && y != null) a < y && b < x else if (x != null) b > a && b < x else y != null && a > b && a < y

    /** True when both name who drives and no name of the one is in the other. */
    private fun others(a: Leg, b: Leg): Boolean {
        fun names(l: Leg) = l.people.flatMap { it.name.lowercase().split(gap) }.filter { it.length > 2 }.toSet()
        val x = names(a); val y = names(b)
        return x.isNotEmpty() && y.isNotEmpty() && x.none { it in y }
    }
    private val gap = Regex("[^\\p{L}]+")

    /** True when the mail of [a] names the number of [b], which is no other rental of that mail: a contract for a booking. */
    private fun names(a: Car, b: Car, cars: List<Car>): Boolean = a.mail != null && b.numbers.any { n -> FolderFit.has(a.mail, n) } &&
        cars.none { it.e.source == a.e.source && it.e.sourceId == a.e.sourceId && BookingTerms.sameBooking(it.leg.booking, b.leg.booking) }

    /** True when something says that [a] and [b], which can be one rental, are with one company. */
    private fun told(a: Car, b: Car): Boolean {
        if (a.e.source == b.e.source && a.e.sourceId == b.e.sourceId || a.leg.name.isNotEmpty() && b.leg.name.isNotEmpty() || BookingTerms.sameBooking(a.leg.booking, b.leg.booking)) return true
        val x = a.mail; val y = b.mail
        if (x != null && y != null && Firm.oneSender(x, y)) return true
        fun by(m: FolderMail?, name: String) = m != null && name.isNotEmpty() && (Firm.sent(m, name) || Firm.named(m.text, name))
        return by(x, b.leg.name) || by(y, a.leg.name)
    }
}
