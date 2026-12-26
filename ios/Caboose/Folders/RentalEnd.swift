import Foundation

/// A mail or paper that only says when a rented car goes back. A reading gives it as a rental that starts then, so the folder would hold two
/// cars and the page would say "Pick up" at the return. Worked out each time from the entries, so folders that hold both are put right without
/// a new reading. Shared cases are in `rental-end.json`.
nonisolated enum RentalEnd {
    static let which = "Is this the return of your car?", isReturn = "It is the return", otherCar = "Another car"

    /// `entry` may be the return of `rental`, or the start of another car: the page asks.
    struct Ask: Sendable, Identifiable {
        let entry: FolderEntry, rental: FolderEntry
        var id: Int { entry.id }
        /// "Kornmark, Tue 9 Feb, 23:00".
        var line: String {
            let place = Leg.of(entry).map { desk($0, Leg.of(rental)) }.map { $0.name.isEmpty ? $0.street : $0.name }
            return [place, FolderCheck.date(entry.value).map(TripFrame.short), FolderCheck.time(entry.value).map(Leg.clock)].compactMap(\.self).filter { !$0.isEmpty }.joined(separator: ", ")
        }
    }
    /// The return of `rental` that another, sure mail tells, for the notices: they come also when the rental is in doubt, and at the first of
    /// `times`. `asks`: nobody knows yet whether it is the return. `by`: each time with the entry that tells it.
    struct End: Sendable { let rental: Int, asks: Bool, times: [String]; var by: [(time: String, entry: Int)] = [] }
    struct Read: Sendable { let entries: [FolderEntry], asks: [Ask]; var ends: [End] = [] }

    private enum Fit { case join, ask }
    private struct Car { let e: FolderEntry, leg: Leg }
    private struct Hit { let end: Car, rental: FolderEntry, fit: Fit }
    private typealias Folded = (start: String, leg: Leg)

    /// `all` with each such end on its rental, which takes the time from whichever has it, and without those that the page has to ask about.
    static func of(_ all: [FolderEntry], _ mails: [FolderMail], _ zone: TimeZone) -> Read {
        let cars = all.compactMap { e -> Car? in
            guard e.kind == .plan, !e.gone, let l = Leg.of(e), l.type == Leg.car, !l.cancelled, FolderCheck.date(e.value) != nil else { return nil }
            return Car(e: e, leg: l)
        }
        let ends = cars.filter { c in
            (c.e.sure || c.e.doubt == .compare) && (c.leg.part == Leg.partEnd || c.leg.part != Leg.partOwn && !c.e.mine && (c.leg.end.isEmpty || c.leg.end == c.e.value))
        }
        if ends.isEmpty { return Read(entries: all, asks: []) }
        let endIds = Set(ends.map(\.e.id)), rentals = heads(cars.map(\.e).filter { !endIds.contains($0.id) }, endIds)
        let hits = ends.compactMap { b -> Hit? in
            let l = rentals.filter { $0.replaced == nil && ($0.sure || $0.doubt == .compare) }.compactMap { a in fit(a, folded(a, rentals), b).map { Hit(end: b, rental: a, fit: $0) } }
            return l.first { sameNumber(Leg.of($0.rental)!, b.leg) } ?? l.first { FolderCheck.date(folded($0.rental, rentals).leg.end) == FolderCheck.date(b.e.value) } ?? l.max { $0.rental.value < $1.rental.value }
        }
        let lone = Set(ends.filter { b in b.leg.part == Leg.partEnd && !hits.contains { $0.end.e.id == b.e.id } }.map(\.e.id))
        if hits.isEmpty && lone.isEmpty { return Read(entries: all, asks: []) }
        let taken = Set(hits.map(\.end.e.id))
        // What such an end had taken the place of holds again.
        let linked = Dictionary(heads(cars.map(\.e).filter { !taken.contains($0.id) }, taken).map { ($0.id, $0) }) { a, _ in a }
        func head(_ e: FolderEntry) -> FolderEntry { let own = linked[e.id] ?? e; return own.replaced.flatMap { linked[$0] }.map(head) ?? own }
        var now = Dictionary(all.map { ($0.id, linked[$0.id] ?? $0) }) { a, _ in a }
        let first = Array(now.values)
        let told = Dictionary(grouping: hits.filter(\.end.e.sure)) { head($0.rental).id }.sorted { $0.key < $1.key }.compactMap { id, l -> End? in
            guard let a = now[id] else { return nil }
            let end = folded(a, first).leg.end, asks = l.contains { $0.fit == .ask }
            // What the person wrote is the one time.
            if a.mine && !end.isEmpty && !asks { return nil }
            let day = FolderCheck.date(asks ? end : l[l.count - 1].end.e.value)
            var seen = Set<String>()
            let by = (l.map { ($0.end.e.value, $0.end.e.id) } + [(end, id)]).filter { FolderCheck.date($0.0) == day }.compactMap { v, from in FolderCheck.time(v).map { (time: Leg.clock($0), entry: from) } }.filter { seen.insert($0.time).inserted }
            return End(rental: id, asks: asks, times: seen.sorted(), by: by)
        }
        for h in hits {
            let b = h.end
            if h.fit == .ask { now[b.e.id] = nil; continue }
            let id = head(h.rental).id
            guard var a = now[id], var leg = Leg.of(a) else { continue }
            let whole = folded(a, Array(now.values)).leg
            let ours = FolderCheck.date(whole.end) == FolderCheck.date(b.e.value) && FolderCheck.time(whole.end) != nil && (a.at > b.e.at || FolderCheck.time(b.e.value) == nil) || a.mine && !whole.end.isEmpty
            let told = ours ? whole.end : b.e.value, place = desk(b.leg, whole)
            let to = place.known ? back(whole, place, newer: b.e.at > a.at) : whole.to
            leg.end = told; leg.to = to; a.plan = leg.text
            now[id] = settled(a, told != whole.end, mails, zone)
            var end = b.e, l = b.leg
            l.name = company(b.leg, whole); l.from = TripSpot(); l.to = to; l.end = told
            end.value = a.value; end.replaced = id; end.plan = l.text
            now[end.id] = end
        }
        for b in ends where lone.contains(b.e.id) { var l = b.leg; l.end = b.e.value; now[b.e.id]?.plan = l.text }
        return Read(entries: all.compactMap { now[$0.id] }, asks: hits.filter { $0.fit == .ask }.compactMap { h in now[head(h.rental).id].map { Ask(entry: h.end.e, rental: $0) } }, ends: told)
    }

    private static func aged(_ l: [FolderEntry]) -> [FolderEntry] { l.sorted { ($0.at, $0.id) < ($1.at, $1.id) } }
    /// `l` linked anew where the link went to one of `out`.
    private static func heads(_ l: [FolderEntry], _ out: Set<Int>) -> [FolderEntry] {
        func lost(_ e: FolderEntry) -> Bool { e.replaced.map(out.contains) ?? false }
        if !l.contains(where: lost) { return l }
        let next = Leg.follow(aged(l)) { $0.sure }
        return l.map { e in var o = e; if lost(e) { o.replaced = next[e.id] }; return o }
    }

    /// When `e` starts and what it is after all entries of `l` that it took the place of.
    private static func folded(_ e: FolderEntry, _ l: [FolderEntry]) -> Folded {
        let steps = (aged(l.filter { $0.replaced == e.id && $0.sure && $0.id != e.id }) + [e]).compactMap { n in Leg.of(n).map { (start: n.value, leg: $0) } }
        return steps.dropFirst().reduce(steps[0]) { old, n in
            let start = FolderState.held(old.start, n.start)
            return (start: start, leg: old.leg.with(n.leg, sameStart: start == old.start))
        }
    }

    private static func numbers(_ l: Leg) -> Set<String> { Set((l.booking.components(separatedBy: ", ") + [l.number]).map(Leg.plain).filter { !$0.isEmpty }) }
    private static func sameNumber(_ a: Leg, _ b: Leg) -> Bool { !numbers(a).isDisjoint(with: numbers(b)) }
    /// The company of `l`. A reading that finds none can write the town in its place, also that of `rental`.
    private static func company(_ l: Leg, _ rental: Leg?) -> String {
        let town = [l.from, l.to, rental?.last].compactMap(\.self).contains { s in [s.name, s.address, TripFrame.town(s)].contains { Leg.plain($0) == Leg.plain(l.name) } }
        return town ? "" : l.name
    }
    private static func desk(_ l: Leg, _ rental: Leg?) -> TripSpot { l.to.known ? l.to : l.from.known ? l.from : company(l, rental).isEmpty ? TripSpot(name: l.name) : TripSpot() }
    /// Where the car of `a` goes back when another mail names `place`: that place when it is another one and `newer`, else with what it adds.
    private static func back(_ a: Leg, _ place: TripSpot, newer: Bool) -> TripSpot {
        let old = a.last, other = !BookingTerms.near(old, place) || !old.address.isEmpty && !place.address.isEmpty && !BookingTerms.onePlace(old, place)
        if !old.known || other && newer { return place }
        return other || !a.to.known && (!old.address.isEmpty || place.address.isEmpty) ? a.to : place.with(old)
    }

    /// Whether `b` is the end of `rental`, which is `r` by now, or nil when it is another car.
    private static func fit(_ rental: FolderEntry, _ r: Folded, _ b: Car) -> Fit? {
        guard let start = FolderCheck.date(r.start), let day = FolderCheck.date(b.e.value) else { return nil }
        let a = r.leg, x = numbers(a), y = numbers(b.leg), same = sameNumber(a, b.leg)
        if day < start || !x.isEmpty && !y.isEmpty && !same { return nil }
        if b.leg.part == Leg.partEnd { return .join }
        if day == start || FolderCheck.date(a.end) != day { return nil }
        let firm = company(b.leg, a), place = desk(b.leg, a), p = Leg.plain(firm), q = Leg.plain(a.name)
        if !firm.isEmpty, !a.name.isEmpty, !p.contains(q), !q.contains(p) { return nil }
        if place.known, a.last.known, !BookingTerms.near(a.last, place) { return nil }
        // Only the number says that it is the same car, and a mail that lists both can mean two under one number.
        return b.e.sure && same && (b.e.mail != rental.mail || b.e.message != rental.message) ? .join : .ask
    }

    /// `a` without its doubt when that was only about the time of the return, which another mail `gave`, see `PlanCheck`.
    private static func settled(_ a: FolderEntry, _ gave: Bool, _ mails: [FolderMail], _ zone: TimeZone) -> FolderEntry {
        guard gave, a.doubt == .compare, !a.sure, !a.said, FolderCheck.time(a.value) != nil, let m = mails.first(where: { $0.id == a.mail }), var leg = Leg.of(a) else { return a }
        var own = a, out = a
        leg.end = String(leg.end.prefix(10)); own.plan = leg.text; out.doubt = nil
        guard let held = FolderCheck.of(own, in: FolderPapers.speaker(m, mails).text, zone: zone), held.doubt == nil else { return a }
        return out
    }
}
