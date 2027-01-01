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
        keepCancelled(&now, all)
        func cars() -> [Car] { all.compactMap { e in now[e.id].flatMap { Car($0, mail($0)) } } }
        while let (id, by) = ended(cars(), now) { now[id]?.replaced = by }
        extendRentals(&now, all, zone)
        attachAfterCancel(&now, all, mail)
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
        extendRentals(&now, all, zone)
        return all.compactMap { now[$0.id] }
    }

    /// A later non-cancelled mail linked behind a cancelled rental keeps the rental cancelled instead of reviving it.
    private static func keepCancelled(_ now: inout [Int: FolderEntry], _ all: [FolderEntry]) {
        let entries = all.compactMap { now[$0.id] }
        let byHead = Dictionary(grouping: entries.filter { $0.kind == .plan && $0.sure && $0.replaced != nil }, by: { $0.replaced! })
        for head in entries where head.kind == .plan && head.sure && head.replaced == nil && !head.mine {
            guard var hLeg = Leg.of(head), hLeg.type == Leg.car, !hLeg.cancelled, hLeg.part.isEmpty else { continue }
            let hasCancel = (byHead[head.id] ?? []).contains { $0.id != head.id && Leg.of($0).map { $0.type == Leg.car && $0.cancelled } == true }
            if hasCancel { hLeg.cancelled = true; now[head.id]?.plan = hLeg.text }
        }
    }

    /// An unlinked non-cancelled reminder sent after a rental was cancelled joins that cancelled chain unless it fits an active rental.
    private static func attachAfterCancel(_ now: inout [Int: FolderEntry], _ all: [FolderEntry], _ mail: (FolderEntry) -> FolderMail?) {
        func carEntries(_ now: [Int: FolderEntry]) -> [FolderEntry] { all.compactMap { now[$0.id] }.filter { $0.kind == .plan && $0.sure && Leg.of($0)?.type == Leg.car } }
        func chainOf(_ head: FolderEntry, _ entries: [FolderEntry]) -> [FolderEntry] { entries.filter { $0.replaced == head.id && $0.id != head.id } + [head] }
        func folded(_ chain: [FolderEntry]) -> (String, Leg)? {
            var out: (String, Leg)?
            for e in chain.sorted(by: { ($0.at, $0.id) < ($1.at, $1.id) }) {
                guard let l = Leg.of(e) else { continue }
                guard let o = out else { out = (e.value, l); continue }
                let next = e.value.isEmpty ? o.0 : FolderState.held(o.0, e.value)
                out = (next, o.1.with(l, sameStart: e.value.isEmpty || Bookings.sameStart(next, o.0)))
            }
            return out
        }
        func matchesCancel(_ r: FolderEntry, _ rLeg: Leg, _ rDay: Day, _ rLast: Day?, _ rMail: FolderMail?, _ h: FolderEntry, _ entries: [FolderEntry], _ attached: Set<Int>) -> Bool {
            let chain = chainOf(h, entries)
            let base = chain.filter { !attached.contains($0.id) }
            guard let cancelAt = base.filter({ Leg.of($0)?.cancelled == true }).map(\.at).max(), r.at > cancelAt,
                  !chain.contains(where: { $0.mail == r.mail && $0.message == r.message }),
                  let (hStart, hLeg) = folded(base) else { return false }
            if !rLeg.booking.isEmpty, !hLeg.booking.isEmpty, !BookingTerms.sameBooking(hLeg.booking, rLeg.booking) { return false }
            if !rLeg.name.isEmpty, !hLeg.name.isEmpty, !Firm.alike(hLeg.name, rLeg.name) { return false }
            if BookingTerms.twoPlaces(hLeg.from, rLeg.from) || others(hLeg, rLeg) { return false }
            var hEntry = h; hEntry.value = hStart; hEntry.plan = hLeg.text
            if Leg.rank(hEntry, r) > 0 { return true }
            guard let hDay = FolderCheck.date(hStart) else { return false }
            let hLast = FolderCheck.date(hLeg.end).flatMap { $0 > hDay ? $0 : nil }
            let hMails = chain.compactMap(mail)
            let sameSender = rMail.map { rm in hMails.contains { Firm.oneSender($0, rm) } } ?? false
            let named = (!hLeg.name.isEmpty && !rLeg.name.isEmpty && Firm.alike(hLeg.name, rLeg.name))
                || (rMail.map { !hLeg.name.isEmpty && (Firm.sent($0, hLeg.name) || Firm.named($0.text, hLeg.name)) } ?? false)
                || (!rLeg.name.isEmpty && hMails.contains { Firm.sent($0, rLeg.name) || Firm.named($0.text, rLeg.name) })
            let sameSide = sameSender || named
            let returnReminder = rLast == nil && hLast != nil && rDay == hLast && (!hLeg.last.known || !rLeg.from.known || BookingTerms.near(hLeg.last, rLeg.from)) && sameSide
            let bareReminder = rLast == nil && (rLeg.booking.isEmpty || hLeg.booking.isEmpty) && (rLeg.name.isEmpty || hLeg.name.isEmpty) && meet(hDay, hLast, rDay, rLast) && sameSide
            return returnReminder || bareReminder
        }
        var attached: Set<Int> = []
        while true {
            var changed = false
            let pending = carEntries(now).filter { $0.replaced == nil && !$0.mine && Leg.of($0).map { !$0.cancelled && $0.part.isEmpty } == true }
                .sorted { ($0.at, $0.id) < ($1.at, $1.id) }
            for r in pending {
                guard let rawLeg = Leg.of(r) else { continue }
                let entries = carEntries(now)
                let rChain = chainOf(r, entries)
                if rChain.contains(where: { $0.mine }) { continue }
                guard let (rStart, rLeg) = folded(rChain) else { continue }
                var rEntry = r; rEntry.value = rStart; rEntry.plan = rLeg.text
                let rMail = mail(r)
                guard let rCar = Car(rEntry, rMail) else { continue }
                let rDay = rCar.day, rLast = rCar.last
                let matches = entries.filter { $0.replaced == nil && Leg.of($0).map { $0.cancelled && $0.part.isEmpty } == true }
                    .filter { matchesCancel(rEntry, rLeg, rDay, rLast, rMail, $0, entries, attached) }
                guard matches.count == 1, let match = matches.first else { continue }
                let active = entries.filter { $0.replaced == nil && $0.id != r.id && Leg.of($0).map { !$0.cancelled && $0.part.isEmpty } == true }.compactMap { h -> Car? in
                    guard let (s, l) = folded(chainOf(h, entries)), !l.cancelled, l.part.isEmpty else { return nil }
                    var copy = h; copy.value = s; copy.plan = l.text
                    return Car(copy, mail(h))
                }
                let fitsActive = active.contains { u in
                    let substantive = u.last != nil || !u.numbers.isEmpty || u.e.mine
                    if !substantive && matchesCancel(u.e, u.leg, u.day, u.last, u.mail, match, entries, attached) { return false }
                    let returnConflict = (!rLeg.booking.isEmpty && !u.leg.booking.isEmpty && !BookingTerms.sameBooking(u.leg.booking, rLeg.booking))
                        || (!rLeg.name.isEmpty && !u.leg.name.isEmpty && !Firm.alike(u.leg.name, rLeg.name))
                        || (u.leg.last.known && rLeg.from.known && !BookingTerms.near(u.leg.last, rLeg.from))
                        || others(u.leg, rLeg)
                    let returnFits = rLast == nil && u.last != nil && rDay == u.last && !returnConflict && told(u, rCar)
                    return Leg.rank(u.e, rEntry) > 0 || (u.e.mail == r.mail && u.e.message == r.message) || (!apart(u, rCar, active) && told(u, rCar)) || returnFits
                }
                if fitsActive { continue }
                let hStart = folded(chainOf(match, entries).filter { !attached.contains($0.id) })?.0
                let value: String
                if rLast == nil, let hStart, let hDay = FolderCheck.date(hStart) {
                    value = rDay == hDay ? FolderState.held(hStart, r.value) : hStart
                } else {
                    value = r.value
                }
                var cancelledLeg = rawLeg; cancelledLeg.cancelled = true
                now[r.id]?.value = value; now[r.id]?.plan = cancelledLeg.text; now[r.id]?.replaced = nil
                now[match.id]?.replaced = r.id
                for e in all { if now[e.id]?.replaced == match.id { now[e.id]?.replaced = r.id } }
                attached.insert(r.id)
                changed = true
            }
            if !changed { break }
        }
    }

    /// A same-rental extension keeps the earlier pick-up start and extends the return end instead of replacing the whole rental.
    private static func extendRentals(_ now: inout [Int: FolderEntry], _ all: [FolderEntry], _ zone: TimeZone) {
        let entries = all.compactMap { now[$0.id] }
        let byHead = Dictionary(grouping: entries.filter { $0.kind == .plan && $0.sure && $0.replaced != nil }, by: { $0.replaced! })
        for head in entries where head.kind == .plan && head.sure && head.replaced == nil {
            guard let hLeg = Leg.of(head), hLeg.type == Leg.car, !hLeg.cancelled, hLeg.part.isEmpty else { continue }
            let parts = (byHead[head.id] ?? []).filter { $0.id != head.id && Leg.of($0)?.type == Leg.car }
            if parts.isEmpty { continue }
            let chain = (parts + [head]).sorted { ($0.at, $0.id) < ($1.at, $1.id) }
            if chain.contains(where: { Leg.of($0)?.cancelled == true }) { continue }
            var baseStart = "", baseEnd = ""
            for e in chain {
                guard var l = Leg.of(e), l.part.isEmpty, let day = FolderCheck.date(e.value) else { continue }
                if baseStart.isEmpty { baseStart = e.value; baseEnd = l.end; continue }
                let baseDay = FolderCheck.date(baseStart)!, baseEndDay = FolderCheck.date(baseEnd), mailDay = Day(e.at, zone)
                let extEnd = (!e.mine && baseEndDay != nil && day > baseDay) ? extensionEnd(baseDay, baseEnd, baseEndDay!, e.value, day, l.end, mailDay) : nil
                if let extEnd {
                    now[e.id]?.value = baseStart
                    if l.end.isEmpty { l.end = extEnd; now[e.id]?.plan = l.text }
                    baseEnd = FolderState.held(baseEnd, extEnd)
                } else {
                    let nextStart = FolderState.held(baseStart, e.value)
                    let sameStart = Bookings.sameStart(nextStart, baseStart)
                    baseEnd = !sameStart ? l.end : (l.end.isEmpty ? baseEnd : FolderState.held(baseEnd, l.end))
                    baseStart = nextStart
                }
            }
        }
    }

    private static func extensionEnd(_ baseDay: Day, _ baseEnd: String, _ baseEndDay: Day, _ newStart: String, _ newDay: Day, _ newEnd: String, _ mailDay: Day) -> String? {
        if let newEndDay = FolderCheck.date(newEnd) {
            if newEndDay < newDay || !laterEnd(newEnd, baseEnd) { return nil }
            let atEnd = newDay == baseEndDay || newDay == baseEndDay.plus(days: 1)
            let midRental = mailDay >= baseDay && newDay < baseEndDay
            let afterReturn = mailDay > baseEndDay && newDay > baseEndDay
            return atEnd || midRental || afterReturn ? newEnd : nil
        }
        if !newEnd.isEmpty { return nil }
        return newDay > baseEndDay && mailDay >= baseDay && newDay > mailDay ? newStart : nil
    }

    private static func laterEnd(_ newEnd: String, _ oldEnd: String) -> Bool {
        guard let nd = FolderCheck.date(newEnd), let od = FolderCheck.date(oldEnd) else { return false }
        if nd != od { return nd > od }
        let nt = clock(newEnd), ot = clock(oldEnd)
        guard let nt else { return false }
        return ot.map { nt > $0 } ?? true
    }

    private static func clock(_ s: String) -> Int? { FolderCheck.time(s).map { $0.hour * 60 + $0.minute } ?? FolderTrip.clock(s) }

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
