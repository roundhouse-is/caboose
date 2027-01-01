import Foundation

/// One rental that several mails tell in parts: the confirmation has the company and the days, the contract or the invoice the number. A
/// reading gives each as a rental, and one without its company or its number has nothing in common with the other, see `Leg.rank`. Worked out
/// each time from the entries, like `RentalEnd`, so folders that hold both are put right without a new reading. The cases are in
/// `trip-numbers.json`.
nonisolated enum RentalSame {
    private struct Car {
        let e: FolderEntry, leg: Leg, mail: FolderMail?, day: Day, last: Day?, numbers: [String]
        /// The day before the person wrote another one, by which the other parts still know it.
        let was: Day?
        init?(_ e: FolderEntry, _ mail: FolderMail?) {
            guard e.kind == .plan, e.sure, let l = Leg.of(e), l.type == Leg.car, !l.cancelled, l.part.isEmpty, let d = FolderCheck.date(e.value) else { return nil }
            self.e = e; leg = l; self.mail = mail; day = d
            last = FolderCheck.date(l.end).flatMap { $0 > d ? $0 : nil }
            was = e.mine ? e.was.flatMap { FolderCheck.date($0) }.flatMap { $0 == d ? nil : $0 } : nil
            numbers = l.booking.components(separatedBy: ", ").filter { !Leg.plain($0).isEmpty }
        }
        /// Of one mail, or of one message of the person.
        func beside(_ o: Car) -> Bool { e.mail == o.e.mail && e.message == o.e.message }
        func before(_ o: Car) -> Bool { (e.at, e.id) < (o.e.at, o.e.id) }
    }

    /// `all` with the parts of each rental behind the newest of them, and without a town that stands in the place of a company.
    static func of(_ all: [FolderEntry], _ mails: [FolderMail], _ zone: TimeZone) -> [FolderEntry] {
        if !all.contains(where: { $0.kind == .plan && Leg.of($0)?.type == Leg.car }) { return all }
        let byId = Dictionary(mails.map { ($0.id, $0) }) { a, _ in a }
        func mail(_ e: FolderEntry) -> FolderMail? { e.said || e.mail <= 0 ? nil : byId[e.mail] }
        let towns = towns(all.filter { $0.kind == .plan && !$0.gone }.compactMap(Leg.of))
        var now = Dictionary(all.map { ($0.id, $0) }) { a, _ in a }
        for e in all where e.kind == .plan && !e.mine {
            guard var l = Leg.of(e), l.type == Leg.car, towns.contains(Leg.plain(l.name)) else { continue }
            if let m = mail(e), Firm.sent(m, l.name) { continue }
            if !l.from.known { l.from = TripSpot(name: l.name) }
            l.name = ""; now[e.id]?.plan = l.text
        }
        func cars() -> [Car] { all.compactMap { e in now[e.id].flatMap { Car($0, mail($0)) } } }
        while let (id, by) = ended(cars(), now) { now[id]?.replaced = by }
        let cars = cars()
        var left = cars.filter { $0.e.replaced == nil }.sorted { $0.before($1) }
        while !left.isEmpty {
            var group = [left.removeFirst()]
            while true {
                let more = left.filter { o in group.contains { !apart($0, o, cars) && told($0, o) } }
                if more.isEmpty { break }
                let ids = Set(more.map(\.e.id))
                group += more; left.removeAll { ids.contains($0.e.id) }
            }
            // A part that fits two rentals says of neither that it is that one, so all of them stay.
            if group.count < 2 || group.indices.contains(where: { i in group[(i + 1)...].contains { apart(group[i], $0, cars) } }) { continue }
            let mine = group.filter(\.e.mine)
            guard mine.count < 2, let head = mine.first ?? group.max(by: { $0.before($1) }) else { continue }
            let whole = group.filter { $0.last != nil }.max { $0.before($1) }
            // The one with the return can have the day alone, and another part the time of that day.
            let timed = whole.flatMap { w in FolderCheck.time(w.e.value) != nil ? w : group.filter { $0.day == w.day && !$0.e.mine && FolderCheck.time($0.e.value) != nil }.max { $0.before($1) } }
            // The newest return can be the day alone, and an older part the time of that day.
            let back = whole.flatMap { w in FolderCheck.time(w.leg.end) != nil ? w : group.filter { $0.last == w.last && FolderCheck.time($0.leg.end) != nil }.max { $0.before($1) } ?? w }
            var begins = (timed ?? whole)?.e.value
            for c in group.sorted(by: { $0.before($1) }) {
                if let whole, let back, let last = whole.last {
                    let base = begins ?? whole.e.value, mailDay = Day(c.e.at, zone)
                    // A future start, or a new pick-up time sent on the pick-up day itself, moves the start; any other day without a return is the day of the paper.
                    let moves = c.last == nil && !c.e.mine && c.e.at > whole.e.at &&
                        (c.day > mailDay || c.day == mailDay && c.day == FolderCheck.date(base) && FolderCheck.time(c.e.value) != nil) &&
                        FolderState.held(base, c.e.value) != base
                    if moves { begins = c.e.value }
                    if let begins, c.last == nil || c.e.id == whole.e.id, !c.e.mine { now[c.e.id]?.value = begins }
                    // Another start takes the return away that only another part has, see `Leg.with`.
                    if moves || c.e.id == whole.e.id || c.e.mine && c.leg.end.isEmpty && last > c.day { var l = c.leg; l.end = back.leg.end; now[c.e.id]?.plan = l.text }
                }
                now[c.e.id]?.replaced = c.e.id == head.e.id ? nil : head.e.id
            }
            let moved = Set(group.map(\.e.id)).subtracting([head.e.id])
            for e in all { if let r = now[e.id]?.replaced, moved.contains(r) { now[e.id]?.replaced = head.e.id } }
        }
        return all.compactMap { now[$0.id] }
    }

    /// A rental of `cars` whose other part was cancelled or moved so far that the two share nothing any more, with what took its place, or nil.
    /// That mail knew one number or one company and speaks of the whole rental.
    private static func ended(_ cars: [Car], _ now: [Int: FolderEntry]) -> (Int, Int)? {
        let heads = cars.filter { $0.e.replaced == nil }
        func one(_ a: Car, _ b: Car) -> Bool { !apart(a, b, cars) && told(a, b) }
        for q in heads where !q.e.mine {
            let parts = cars.filter { $0.e.replaced != nil && one($0, q) }
            let by = Set(parts.compactMap { p in p.e.replaced.flatMap { now[$0]?.id } })
            guard by.count == 1, let id = by.first, let n = now[id], n.at > q.e.at, let l = Leg.of(n), l.type == Leg.car, l.part.isEmpty else { continue }
            if !l.cancelled {
                guard let c = cars.first(where: { $0.e.id == id }) else { continue }
                // One that starts as this one ends can be its return, see `RentalEnd`.
                if !apart(q, c, cars) || c.last == nil && c.day == q.last { continue }
            }
            // It fits another rental as well.
            if heads.contains(where: { r in r.e.id != q.e.id && r.e.id != id && one(q, r) && !parts.contains { one($0, r) } }) { continue }
            return (q.e.id, id)
        }
        return nil
    }

    /// The towns that the bookings name: those of their addresses, those of a journey, and the place of a rental that has a company beside it.
    private static func towns(_ legs: [Leg]) -> Set<String> {
        Set(legs.flatMap { l in
            [l.from, l.to].filter { s in s.address.split(separator: ",").count { !String($0).isBlank } > 1 || l.moves || l.type == Leg.car && !l.name.isEmpty && Leg.plain(l.name) != Leg.plain(s.name) }
        }.map { Leg.plain(TripFrame.town($0)) }.filter { !$0.isEmpty })
    }

    /// True when `a` and `b` cannot be one rental: other days, another company, another number, or two that one mail tells of.
    private static func apart(_ a: Car, _ b: Car, _ cars: [Car]) -> Bool {
        let near = meet(a.day, a.last, b.day, b.last) || a.was.map { meet($0, nil, b.day, b.last) } == true || b.was.map { meet(a.day, a.last, $0, nil) } == true
        if !near { return true }
        // A mail and its paper came at one time, so neither is the newer word: what they tell differently is asked, see `Ahead`.
        if a.e.at == b.e.at {
            if otherTime(a.e.value, b.e.value) { return true }
            if let x = a.last, let y = b.last, x != y || otherTime(a.leg.end, b.leg.end) { return true }
            if BookingTerms.twoPlaces(a.leg.from, b.leg.from) || BookingTerms.twoPlaces(a.leg.to, b.leg.to) { return true }
        } else if Leg.rank(a.e, b.e) > 0 { return true }
        if !BookingTerms.sameBooking(a.leg.booking, b.leg.booking), BookingTerms.twoPlaces(a.leg.from, b.leg.from) || others(a.leg, b.leg) { return true }
        if !a.leg.name.isEmpty, !b.leg.name.isEmpty, !Firm.alike(a.leg.name, b.leg.name) { return true }
        // One mail read twice: what the one has, the other lacks. Two cars of one mail are both told in full.
        if a.beside(b) { return a.day != b.day || a.leg.name.isEmpty == b.leg.name.isEmpty || a.numbers.isEmpty == b.numbers.isEmpty }
        return !a.numbers.isEmpty && !b.numbers.isEmpty && !BookingTerms.sameBooking(a.leg.booking, b.leg.booking) && !names(a, b, cars) && !names(b, a, cars)
    }

    private static func otherTime(_ a: String, _ b: String) -> Bool {
        guard let x = FolderCheck.time(a), let y = FolderCheck.time(b) else { return false }
        return x != y
    }

    /// True when a rental from `a` to `x` and one from `b` to `y` share days. One without a return has only its start.
    private static func meet(_ a: Day, _ x: Day?, _ b: Day, _ y: Day?) -> Bool {
        if a == b { return true }
        if let x, let y { return a < y && b < x }
        if let x { return b > a && b < x }
        return y.map { a > b && a < $0 } ?? false
    }

    /// True when both name who drives and no name of the one is in the other.
    private static func others(_ a: Leg, _ b: Leg) -> Bool {
        func names(_ l: Leg) -> Set<String> { Set(l.people.flatMap { $0.name.lowercased().split { !$0.isLetter }.map(String.init) }.filter { $0.count > 2 }) }
        let x = names(a), y = names(b)
        return !x.isEmpty && !y.isEmpty && x.isDisjoint(with: y)
    }

    /// True when the mail of `a` names the number of `b`, which is no other rental of that mail: a contract for a booking.
    private static func names(_ a: Car, _ b: Car, _ cars: [Car]) -> Bool {
        guard let m = a.mail, b.numbers.contains(where: { FolderFit.has(m, $0) }) else { return false }
        return !cars.contains { $0.beside(a) && BookingTerms.sameBooking($0.leg.booking, b.leg.booking) }
    }

    /// True when something says that `a` and `b`, which can be one rental, are with one company.
    private static func told(_ a: Car, _ b: Car) -> Bool {
        if a.beside(b) || !a.leg.name.isEmpty && !b.leg.name.isEmpty || BookingTerms.sameBooking(a.leg.booking, b.leg.booking) { return true }
        if let x = a.mail, let y = b.mail, Firm.oneSender(x, y) { return true }
        func by(_ m: FolderMail?, _ name: String) -> Bool { m.map { !name.isEmpty && (Firm.sent($0, name) || Firm.named($0.text, name)) } ?? false }
        return by(a.mail, b.leg.name) || by(b.mail, a.leg.name)
    }
}
