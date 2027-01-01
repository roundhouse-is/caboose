import Foundation

/// Which terms belong to a booking of the trip, and when that booking is over: one rule for the card and the terms view.
nonisolated enum BookingTerms {
    private static func plain(_ s: String) -> String { String(s.filter { $0.isLetter || $0.isNumber }.lowercased()) }

    /// True when two comma separated booking numbers name at least one of the same bookings.
    static func sameBooking(_ a: String, _ b: String) -> Bool {
        let x = a.components(separatedBy: ", ").map(plain).filter { !$0.isEmpty }
        let y = b.components(separatedBy: ", ").map(plain).filter { !$0.isEmpty }
        return !x.isEmpty && x.contains(where: y.contains)
    }

    private static func sameSpot(_ a: TripSpot, _ b: TripSpot) -> Bool {
        let ac = plain(a.code), bc = plain(b.code)
        if !ac.isEmpty, !bc.isEmpty, ac == bc { return true }
        let an = plain(a.name), bn = plain(b.name)
        if !an.isEmpty, !bn.isEmpty {
            if an == bn { return true }
            if an.count >= 3, bn.contains(an) { return true }
            if bn.count >= 3, an.contains(bn) { return true }
        }
        let aa = plain(a.address), ba = plain(b.address)
        if !aa.isEmpty, !ba.isEmpty {
            if aa == ba { return true }
            if an.count >= 3, ba.contains(an) { return true }
            if bn.count >= 3, aa.contains(bn) { return true }
        }
        return false
    }

    /// True when `a` and `b` can be one place, also when one names only the town of the other.
    static func near(_ a: TripSpot, _ b: TripSpot) -> Bool { sameSpot(a, b) }

    /// True when `a` and `b` are two places for sure: two addresses, each with its house. A town, a station or a desk without one can be the
    /// same place in other words.
    static func twoPlaces(_ a: TripSpot, _ b: TripSpot) -> Bool {
        func house(_ s: TripSpot) -> Bool { parts(s).contains { p in let w = words(p); return p.contains(where: \.isNumber) && w.contains { $0.count >= 3 && $0.allSatisfy(\.isLetter) } && !w.contains(where: postcode) } }
        return house(a) && house(b) && !onePart(street(a), street(b)) && !onePlace(a, b) && !onePlace(b, a)
    }

    /// True when `o` moves the place away from `old`, including a town-only change without street addresses.
    static func movedPlace(_ old: TripSpot, _ o: TripSpot, company: String = "") -> Bool {
        if twoPlaces(old, o) { return true }
        guard old.known, o.known, !onePlace(old, o), !onePlace(o, old) else { return false }
        let oc = plain(old.code), nc = plain(o.code)
        if !oc.isEmpty, !nc.isEmpty { return oc != nc }
        let firm = plain(company)
        // A rental reminder may put the company name in the place field without repeating the town.
        if old.address.isBlank, !firm.isEmpty, plain(old.name) == firm { return false }
        if o.address.isBlank, !firm.isEmpty, plain(o.name) == firm { return false }
        if o.address.isBlank, plain(o.name) == plain(old.name) { return false }
        let ot = TripFrame.town(old), nt = TripFrame.town(o)
        if !firm.isEmpty && (plain(ot) == firm || plain(nt) == firm) { return false }
        if !old.address.isBlank, !o.address.isBlank, !o.address.contains(","), TripFrame.same(ot, o.address) { return false }
        return !ot.isEmpty && !nt.isEmpty && !TripFrame.same(ot, nt)
    }

    /// True when `b` is written as the place `a`. Where `a` has an address only an address says so, "4 Harbour Road" and "4 Harbour Road,
    /// Selvhaven": branches of one company or in one town have one name. The name counts for an `a` without an address.
    static func onePlace(_ a: TripSpot, _ b: TripSpot) -> Bool {
        let x = parts(a), y = parts(b), s = street(a), t = street(b)
        func one(_ p: String, _ q: String) -> Bool { onePart(p, q, town: p != s && q != t) }
        if !x.isEmpty { return !y.isEmpty && (y.allSatisfy { q in x.contains { one($0, q) } } || x.allSatisfy { p in y.contains { one(p, $0) } }) }
        return !a.name.isBlank && plain(a.name) == plain(b.name)
    }

    /// True when `b` has the address `a`, with the street too: "Selvhaven" is only the town of "9 Station Square, Selvhaven".
    static func oneDesk(_ a: TripSpot, _ b: TripSpot) -> Bool { !b.address.isBlank && onePlace(a, b) && onePart(street(a), street(b)) }

    private static func words(_ s: String) -> [String] { s.lowercased().split { !$0.isLetter && !$0.isNumber }.map(String.init) }
    private static func parts(_ s: TripSpot) -> [String] {
        s.address.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !plain($0).isEmpty }
    }
    private static func postcode(_ w: String) -> Bool { w.count >= 4 && w.allSatisfy(\.isNumber) }
    /// The street of `s`. The company can stand in front of it: "Kestrel Cars, 4 Harbour Road".
    private static func street(_ s: TripSpot) -> String {
        let p = parts(s)
        guard p.count > 1, !p[0].contains(where: \.isNumber) else { return s.street }
        let l = words(p[1])
        return !l.contains(where: postcode) && l.contains { $0.count >= 3 && $0.allSatisfy(\.isLetter) } && l.contains { $0.first?.isNumber == true } ? p[1] : s.street
    }
    /// One part of an address written two ways, only where that is sure: the same letters, or the street word of a street with its number in its short form,
    /// "4 Harbour Rd" and "4 Harbour Road" or "Hafenstr. 4" and "Hafenstraße 4". A `town` can stand with its postcode or without.
    private static func onePart(_ a: String, _ b: String, town: Bool = false) -> Bool {
        if plain(a) == plain(b) { return true }
        let x = words(a), y = words(b)
        if town, x.contains(where: postcode) != y.contains(where: postcode) {
            let bare = x.filter { !postcode($0) }
            return !bare.isEmpty && bare == y.filter { !postcode($0) }
        }
        guard x.count == y.count, x.contains(where: { $0.contains(where: \.isNumber) }) else { return false }
        let other = x.indices.filter { x[$0] != y[$0] }
        guard other.count == 1, let i = other.first, (x[i] + y[i]).allSatisfy(\.isLetter), x[i].count != y[i].count else { return false }
        let short = x[i].count < y[i].count ? x[i] : y[i], long = x[i].count < y[i].count ? y[i] : x[i]
        // "Hafenstr." has the word in it, and "4 Harbour Rd" ends with it, after a number and a name.
        if short.hasSuffix("str"), long == short + "aße" || long == short + "asse" { return true }
        return i == x.count - 1 && i >= 2 && streets[short] == long
    }
    /// The short forms of a street word, as the post writes them. Any other two words are two streets: "Park" is not short for "Parkway".
    private static let streets = [
        "rd": "road", "st": "street", "ave": "avenue", "av": "avenue", "blvd": "boulevard", "ln": "lane", "dr": "drive", "sq": "square",
        "ct": "court", "pl": "place", "ter": "terrace", "hwy": "highway", "pkwy": "parkway", "cres": "crescent", "cl": "close", "gdns": "gardens",
    ]

    /// One name inside the other is the same name: "Harbour museum" and "Harbour museum, Selvhaven".
    private static func differ(_ a: String, _ b: String) -> Bool {
        let x = plain(a), y = plain(b)
        return !x.isEmpty && !y.isEmpty && !x.contains(y) && !y.contains(x)
    }

    /// The visits `a` and `b` when they are two entries of one mail.
    private static func ofOneMail(_ a: FolderEntry, _ b: FolderEntry) -> (Leg, Leg)? {
        guard a.id != b.id, a.mail != 0, a.mail == b.mail, a.kind == .plan, b.kind == .plan, let x = Leg.of(a), let y = Leg.of(b),
              [x, y].allSatisfy({ Leg.visits.contains($0.type) }) else { return nil }
        return (x, y)
    }

    /// True when one mail was read twice for one visit, in whatever words: "Dinner" and "Table for two" at one time, in one place or with none
    /// told. Another seller or another number makes them two.
    static func oneVisit(_ a: FolderEntry, _ b: FolderEntry) -> Bool {
        guard let (x, y) = ofOneMail(a, b), let time = FolderCheck.time(a.value).map(Leg.clock), time == FolderCheck.time(b.value).map(Leg.clock),
              FolderCheck.date(a.value) == FolderCheck.date(b.value) else { return false }
        if x.from.known, y.from.known, !sameSpot(x.from, y.from) { return false }
        func other(_ p: String, _ q: String) -> Bool { !plain(p).isEmpty && !plain(q).isEmpty && !sameBooking(p, q) }
        return !differ(x.name, y.name) && !other(x.number, y.number) && !other(x.booking, y.booking)
    }

    /// True when one mail tells of two visits in different words. Then they are two, also with one name, see `oneVisit` for one that it tells twice.
    static func apart(_ a: FolderEntry, _ b: FolderEntry) -> Bool { ofOneMail(a, b) != nil && differ(a.words, b.words) && !oneVisit(a, b) }

    /// True when two entries name the same moment: same day and kind with no contradiction; a different kind, number, name, from or to
    /// is another moment. An order number alone does not make two visits one. A mail and its paper can word one visit differently, so the
    /// words count only when a name is missing, or when the times differ too, as for two visits of one seller. A different time alone is not
    /// another moment; the card shows both as a conflict. `FolderTrip.next` joins only what has the same time, so two mails of one pick-up would stand as two.
    static func sameMoment(_ x: Leg, _ xDay: Day, _ xTime: String?, _ xWords: String, _ y: Leg, _ yDay: Day, _ yTime: String?, _ yWords: String) -> Bool {
        guard xDay == yDay, x.kin == y.kin else { return false }
        let xn = plain(x.number), yn = plain(y.number)
        if !xn.isEmpty, !yn.isEmpty, xn != yn { return false }
        if x.from.known, y.from.known, !sameSpot(x.from, y.from) { return false }
        if x.to.known, y.to.known, !sameSpot(x.to, y.to) { return false }
        if !x.moves, differ(x.name, y.name) { return false }
        let worded = x.name.isBlank || y.name.isBlank || xTime != nil && yTime != nil && xTime != yTime
        if Leg.visits.contains(x.type), worded, differ(xWords, yWords) { return false }
        if !x.booking.isEmpty, !y.booking.isEmpty { return sameBooking(x.booking, y.booking) }
        if x.from.known, y.from.known { return sameSpot(x.from, y.from) }
        if x.to.known, y.to.known { return sameSpot(x.to, y.to) }
        return xWords == yWords
    }

    private static func uniqueKind(in mail: Int, _ stop: Stop, _ trip: FolderTrip) -> Bool {
        let keys = trip.stops.filter { $0.leg.type == stop.leg.type && !$0.leg.cancelled && trip.mails($0).contains(mail) }
            .map { s -> String in let p = plain(s.leg.booking); return p.isEmpty ? "id:\(s.entry.id)" : p }
        return Set(keys).count == 1
    }

    /// True when `a` is a term of `stop`'s booking: the same booking number; or, when no different numbers stand between them, one of
    /// the mails that the booking comes from and the same kind, with no other booking of that kind in that mail.
    static func matches(_ a: AgreementTerms.Agreement, _ stop: Stop, _ trip: FolderTrip) -> Bool {
        if !a.id.isEmpty, !stop.leg.booking.isEmpty { return sameBooking(a.id, stop.leg.booking) }
        guard a.kind == stop.leg.type else { return false }
        let from = Set(a.sources.map(\.id) + a.effective.map(\.source.id))
        return trip.mails(stop).contains { from.contains($0) && uniqueKind(in: $0, stop, trip) }
    }

    /// True when the last day of `stop`'s booking or stay is before `today`.
    static func over(_ stop: Stop, _ today: Day) -> Bool { today > max(stop.day, stop.endDay ?? stop.day) }

    /// How the car of the booking that `stops` tell of has to come back, from the newest mail that says it.
    static func fuel(_ stops: [Stop], _ trip: FolderTrip, _ agreements: [AgreementTerms.Agreement]) -> String {
        agreements.filter { a in stops.contains { matches(a, $0, trip) } }.flatMap { a in a.effective.filter { $0.fact.topic == "allowance.fuel" } }
            .max { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) }?.fact.summary.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    /// What else was agreed for the desk where a car is picked up, or for the door of an event: one line for each topic, the newest word on it.
    static func agreed(_ stops: [Stop], _ trip: FolderTrip, _ agreements: [AgreementTerms.Agreement]) -> [String] {
        let topics: [String] = switch stops.first?.leg.type {
        case Leg.car: ["allowance.mileage", "included.excess", "excluded.excess"]
        case Leg.event: ["deadlines.doors", "item_rules.bags"]
        default: []
        }
        let lines = topics.isEmpty ? [] : agreements.filter { a in stops.contains { matches(a, $0, trip) } }.flatMap(\.effective)
        return topics.reduce(into: []) { out, t in
            let line = lines.filter { $0.fact.topic == t }.max { ($0.entry.at, $0.entry.id) < ($1.entry.at, $1.entry.id) }
            if let s = line?.fact.summary.trimmingCharacters(in: .whitespacesAndNewlines), !s.isEmpty, !out.contains(s) { out.append(s) }
        }
    }

    /// The bring lines and deposit of the booking that `stops` tell of, newest first, and nothing from another booking.
    static func termsFor(_ stops: [Stop], _ trip: FolderTrip, _ agreements: [AgreementTerms.Agreement]) -> ([String], String) {
        let matched = agreements.filter { a in stops.contains { matches(a, $0, trip) } }
        var all: [AgreementTerms.TermLine] = []
        for a in matched {
            all += a.effective.filter { $0.fact.topic == "bring" }
            for c in a.conflicts where c.topic == "bring" { all.append(c.first); all.append(c.second) }
        }
        let bring = all.sorted { ($0.entry.at, $0.entry.id) > ($1.entry.at, $1.entry.id) }
            .map { $0.fact.summary.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        var seen = Set<String>(), lines: [String] = []
        for l in bring where seen.insert(l).inserted { lines.append(l) }
        let deposit = matched.flatMap { $0.effective.filter { $0.fact.topic == "price.deposit" || $0.fact.topic == "deposit" } }
            .sorted { ($0.entry.at, $0.entry.id) > ($1.entry.at, $1.entry.id) }
            .map { $0.fact.summary.trimmingCharacters(in: .whitespacesAndNewlines) }.first { !$0.isEmpty } ?? ""
        return (lines, deposit)
    }
}
