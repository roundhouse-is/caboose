import Foundation

/// When to leave for a booking: from a start that is known and always named, with the travel time of a service or an estimate from the distance.
/// Without a start that can be trusted there is no word of it. Pure: it asks nobody. The Android app has the same rules, and both read
/// leave.json. See docs/design/on-the-ball.md.
nonisolated enum Leave {
    /// How the person travels. The names are those of the Android app.
    enum By: String, Codable, CaseIterable, Sendable {
        case foot = "FOOT", car = "CAR", transit = "TRANSIT"
        var words: String { switch self { case .foot: "on foot"; case .car: "by car"; case .transit: "by public transport" } }
        var label: String { switch self { case .foot: "On foot"; case .car: "By car"; case .transit: "Public transport" } }
        /// The name that Apple Maps has for it.
        var maps: String { switch self { case .foot: "walk"; case .car: "drive"; case .transit: "transit" } }
    }
    enum Kind { case here, booking, stay }
    /// `spot` is nil when only the distance to the booking was kept. `read`: when the position was read, for `Kind.here`.
    struct Start: Equatable, Sendable { let kind: Kind, name: String, spot: Spot?, metres: Double; var read: Date? }
    /// A position that was read with the app open. In memory only.
    struct Here: Equatable, Sendable { let spot: Spot, within: Double, read: Date }

    /// What a service said: `minutes` on the way, and `before` the time to be there the person has to go. `from` is the place it began at, or
    /// blank for a position, and `read` is then when that was read: the answer is for that one and for no later one.
    struct Answer: Codable, Equatable, Sendable { var by: By, minutes: Int, before: Int, from = "", asked = Date.distantPast; var read: Date? = nil }
    /// What is kept for one booking. Of a position there is only when it was `read` and how `far` it was, to 100 m: enough for the notice, and
    /// nobody can read from it where the person was. `by` is the way that the person chose for this one.
    struct Kept: Codable, Equatable, Sendable { var until: Date, answer: Answer? = nil, read: Date? = nil, far = 0, by: By? = nil }
    /// Everything the rules look at beside the bookings. `spots`: where the addresses are. `last`: the way the person chose last.
    /// `asked`: the position that the answer of a way is for, in memory only like `here`.
    struct Known: Sendable {
        var spots: [String: Spot] = [:], kept: [String: Kept] = [:], last: By?, here: Here?, asked: [String: Spot] = [:]
        /// The time zones of `spots`, where the lookup says them.
        var zones: [String: String] = [:]
        /// What a service said of the ways of a day, by `way`.
        var ways: [String: Go] = [:]
    }
    /// An answer for a way of a day: the `minutes` on it, and how long `before` the time to be there one has to go.
    struct Go: Codable, Equatable, Sendable { let minutes: Int, before: Int; var at = 0.0 }
    /// The name of the way from `a` to `b`.
    static func way(_ a: Spot, _ b: Spot, _ by: By) -> String { "\(place(a))>\(place(b)) \(by.rawValue)" }
    /// `leave` is when to go, on the clocks of `zone`, the place of the booking, or of the phone when that is blank. `far`: the trip changes its
    /// clocks, so the place is named. With `there` the person is at the place, and nothing else counts. `then` is the next booking close behind.
    /// `answered`: a service said it, also when it is `about`.
    struct Plan: Equatable, Sendable { let start: Start, by: By, minutes: Int; var about: Bool; let leave: Date; var there = false, then = "", answered = false, zone = "", far = false }

    /// So long after it was read a position is where the person is.
    static let fresh: TimeInterval = 30 * 60
    /// And so long the way from there counts where no other start is known, with "about" and "from where you were at 09:12". The same as `fresh` takes
    /// that away.
    static let holds: TimeInterval = 4 * 3_600
    /// So long after a booking the person is taken to come from there.
    private static let after: TimeInterval = 4 * 3_600
    /// A way that takes longer is a journey of its own, or the start is wrong.
    private static let most = 4 * 60
    /// The notice comes so long before it is time to go.
    static let ready: TimeInterval = 10 * 60
    static let close = 300.0
    /// A position no sharper than this can be a wrong start for a service, and makes the estimate longer.
    static let sharp = 500.0
    private static let walk = 1_500.0
    /// What it takes at a desk between two bookings.
    private static let desk: TimeInterval = 15 * 60
    private static let then: TimeInterval = 3 * 3_600

    /// The name under which the way to a booking is kept: another time or another place is another way.
    static func id(_ o: Ahead.One, _ to: Spot) -> String { "\(o.key)\(o.card.gateCloses.isEmpty ? "" : "/\(o.card.gateCloses)")@\(place(to))" }
    /// Three decimals, about 100 m.
    static func place(_ p: Spot) -> String { "\(three(p.lat)),\(three(p.lon))" }
    private static func three(_ x: Double) -> String { let s = String(format: "%.3f", locale: Locale(identifier: "en_US_POSIX"), ((x * 1_000 + 0.5).rounded(.down)) / 1_000); return s == "-0.000" ? "0.000" : s }

    /// `p` as it goes to the travel service.
    static func rounded(_ p: Spot) -> Spot { let l = place(p).split(separator: ",").compactMap { Double($0) }; return Spot(lat: l[0], lon: l[1]) }

    static func point(_ address: String, _ lat: Double, _ lon: Double, _ k: Known) -> Spot? { address.isBlank ? nil : lat != 0 || lon != 0 ? Spot(lat: lat, lon: lon) : k.spots[address] }
    static func to(_ c: MomentCard.Card, _ k: Known) -> Spot? { point(c.address, c.lat, c.lon, k) }

    // MARK: The parts

    /// Minutes at the airport before boarding, and before a flight leaves.
    private static let board = 90, fly = 120
    /// When the person has to be there: a margin before the booking, or nil where there is nothing to hurry for.
    static func due(_ c: MomentCard.Card, _ zone: TimeZone) -> Date? {
        guard c.timed, c.legType != Leg.stay else { return nil }
        let margin = switch c.legType { case Leg.flight: c.boarding || c.role == "boarding" ? board : fly; case Leg.boat: 30; case Leg.table: 5; case Leg.event: 15; case Leg.car: c.role == "end" ? 30 : 10; default: 10 }
        // Of boarding and the departure the one that needs the person sooner counts.
        let flies = c.legType == Leg.flight, due = [c.at - Double(margin * 60), flies ? c.boards.map { $0 - Double(board * 60) } : nil, flies ? c.leaves.map { $0 - Double(fly * 60) } : nil].compactMap(\.self).min()!
        guard let gate = FolderTrip.clock(c.gateCloses) else { return due }
        let z = Zones.of(c.zoneId) ?? zone, day = Day(c.at, z), on = Moment(day, gate).date(z), shut = on > c.at ? Moment(day.plus(days: -1), gate).date(z) : on
        return c.at.timeIntervalSince(shut) > 3 * 3_600 && on > c.at ? due : min(due, shut - 45 * 60)
    }

    /// The estimate in minutes, a quarter longer than the sum says and up to the next five, so that it does not make anybody late.
    static func estimate(_ metres: Double, _ by: By) -> Int {
        let km = metres / 1_000 * 1.4, car = min(km, 10) / 25 * 60 + max(km - 10, 0) / 60 * 60
        let m = switch by { case .foot: km / 4.5 * 60; case .car: car; case .transit: car + 10 }
        return max(1, Int((m * 1.25 / 5 - 1e-9).rounded(.up))) * 5
    }

    /// The ways that make sense for `c`. Nobody drives to the desk where the car waits.
    static func ways(_ c: MomentCard.Card) -> [By] { By.allCases.filter { $0 != .car || !(c.legType == Leg.car && c.role != "end") } }

    private static func by(_ c: MomentCard.Card, _ all: [Ahead.One], _ metres: Double, _ k: Known, _ own: By?) -> By {
        let can = ways(c)
        if let own, can.contains(own) { return own }
        // From the pick-up to the return the person has the car.
        if can.contains(.car), all.contains(where: { a in
            a.card.legType == Leg.car && a.card.role != "end" && a.card.at < c.at && all.contains { $0.card.legType == Leg.car && $0.card.role == "end" && $0.folder == a.folder && $0.card.at >= c.at && $0.card.sources.contains(where: a.card.sources.contains) }
        }) { return .car }
        if let last = k.last, can.contains(last), last != .foot || estimate(metres, last) <= 60 { return last }
        return metres <= walk ? .foot : .transit
    }

    private static func over(_ c: MomentCard.Card) -> Date { c.arrives?.at ?? c.at }
    /// The place that the person comes from after `o`, by the name on its card. Nothing of a locked health folder is named in another one.
    private static func named(_ o: Ahead.One) -> String {
        if o.hidden { return "your appointment" }
        let c = o.card, name = c.arrives?.name ?? (c.company.isBlank ? c.place : c.company)
        return name.isBlank ? "the booking before" : name
    }

    /// Where the person starts for `one`, or nil when that would be a guess.
    static func start(_ one: Ahead.One, _ all: [Ahead.One], _ to: Spot, _ k: Known, _ kept: Kept?, _ now: Date, _ zone: TimeZone) -> Start? {
        let c = one.card, timed = sorted(all.filter { $0.card.timed && $0.key != one.key })
        func free(_ from: Date, _ closed: Bool) -> Bool {
            Day(c.at, zone) == Day(from, zone) && !timed.contains { $0.card.at < c.at && over($0.card) > from && (closed || !$0.card.closed) }
        }
        let known = booked(one, all, timed, to, k)
        if let h = k.here, h.read <= now + 60, now.timeIntervalSince(h.read) <= fresh, free(h.read, false) {
            // At a place that has a name, the name says more.
            if let s = known?.spot, h.within <= close, PlaceText.distance(s, h.spot) <= close { return known }
            return Start(kind: .here, name: "", spot: h.spot, metres: PlaceText.distance(h.spot, to) + (h.within > sharp ? h.within : 0), read: h.read)
        }
        guard let kept, let read = kept.read, read <= now, now.timeIntervalSince(read) <= holds, free(read, true) else { return known }
        let was = Start(kind: .here, name: "", spot: nil, metres: Double(kept.far), read: read)
        return isFresh(was, now) ? was : known ?? was
    }
    private static func isFresh(_ s: Start, _ now: Date) -> Bool { s.read.map { now.timeIntervalSince($0) <= fresh } ?? true }
    /// Whether `a` is for the way from `s`. A position is the one it was asked from, or one that is read at the same place.
    static func fits(_ a: Answer, _ s: Start, _ asked: Spot?) -> Bool {
        guard s.kind == .here else { return s.spot.map(place) == a.from }
        return a.from.isEmpty && (a.read == s.read || asked.flatMap { at in s.spot.map { PlaceText.distance(at, $0) <= close } } == true)
    }
    /// By time, and what is equal in the order it had.
    private static func sorted(_ l: [Ahead.One]) -> [Ahead.One] { l.enumerated().sorted { ($0.element.card.at, $0.offset) < ($1.element.card.at, $1.offset) }.map(\.element) }

    private static func booked(_ one: Ahead.One, _ all: [Ahead.One], _ timed: [Ahead.One], _ to: Spot, _ k: Known) -> Start? {
        let c = one.card
        func at(_ kind: Kind, _ name: String, _ p: Spot?) -> Start? { p.map { Start(kind: kind, name: name, spot: $0, metres: PlaceText.distance($0, to)) }.flatMap { $0.metres > close ? $0 : nil } }
        if let before = timed.last(where: { $0.card.at < c.at }), c.at.timeIntervalSince(over(before.card)) <= after {
            let b = before.card
            guard over(b) <= c.at else { return nil }
            return at(.booking, named(before), Leg.ways.contains(b.legType) ? b.arrives.flatMap { point($0.address, $0.lat, $0.lon, k) } : self.to(b, k))
        }
        let stays = all.filter { s in
            s.card.legType == Leg.stay && s.card.role == "start" && (s.card.timed ? s.card.at <= c.at : s.card.day < c.day) && all.contains { e in
                e.card.legType == Leg.stay && e.card.role == "end" && e.folder == s.folder && e.card.sources.contains(where: s.card.sources.contains) && (e.card.timed ? e.card.at >= c.at : e.card.day >= c.day)
            }
        }
        guard let stay = stays.last?.card else { return nil }
        // Who went on a journey that day is not at the hotel any more.
        if timed.contains(where: { Leg.ways.contains($0.card.legType) && $0.card.at > stay.at && $0.card.at < c.at && $0.card.day == c.day }) { return nil }
        let name = stay.company.isBlank ? stay.place : stay.company
        return at(.stay, name.isBlank ? "where you stay" : name, self.to(stay, k))
    }

    // MARK: All of it

    /// Whether a start is known for `one`, also when nothing can be said of the way.
    static func starts(_ one: Ahead.One, _ all: [Ahead.One], _ k: Known, _ now: Date, _ zone: TimeZone) -> Bool {
        guard let to = to(one.card, k) else { return false }
        return start(one, all, to, k, k.kept[id(one, to)], now, zone) != nil
    }

    /// The clocks of the phone and those of the booking are not the same, or they will not be by then: the trip goes from one to the other.
    private static func changes(_ one: Ahead.One, _ all: [Ahead.One], _ now: Date) -> Bool {
        let c = one.card
        guard let own = Zones.of(c.zoneId)?.secondsFromGMT(for: c.at) else { return false }
        return all.filter { $0.folder == one.folder || $0.card.at > now && $0.card.at <= c.at }.contains { o in
            [o.card.zoneId, o.card.arrives?.zoneId ?? ""].compactMap(Zones.of).contains { $0.secondsFromGMT(for: c.at) != own }
        }
    }

    /// When to leave for `one`, or nil when nothing true can be said.
    static func plan(_ one: Ahead.One, _ all: [Ahead.One], _ k: Known, _ now: Date, _ zone: TimeZone) -> Plan? {
        let c = one.card
        guard let due = due(c, zone), let to = to(c, k) else { return nil }
        let kept = k.kept[id(one, to)]
        guard let start = start(one, all, to, k, kept, now, zone) else { return nil }
        let by = by(c, all, start.metres, k, kept?.by)
        if start.kind == .here, start.spot != nil, start.metres <= close, k.here?.within ?? 0 <= close { return Plan(start: start, by: by, minutes: 0, about: false, leave: due, there: true) }
        let said = kept?.answer.flatMap { a in a.by == by && a.before >= 0 && fits(a, start, k.asked[id(one, to)]) ? a : nil }
        // The last bus goes so long before that an estimate would send the person to one that does not go.
        if let said, said.before > most { return nil }
        let minutes = said?.minutes ?? estimate(start.metres, by)
        guard minutes <= most else { return nil }
        let leave = due - Double((said?.before ?? minutes) * 60)
        let next = sorted(all.filter { !$0.card.closed && $0.card.timed && $0.card.at > c.at && $0.key != one.key }).first.flatMap { $0.card.at.timeIntervalSince(c.at) <= then ? $0 : nil }
        // A return can be done before its time, so what comes close behind can ask for that. A booking at a fixed time cannot move.
        var sooner: Date?
        if c.legType == Leg.car, c.role == "end", let next, let d = Leave.due(next.card, zone), let p = self.to(next.card, k) {
            let m = PlaceText.distance(to, p)
            sooner = d - desk - Double((estimate(m, self.by(next.card, all, m, k, nil)) + minutes) * 60)
        }
        let then = next.map { "Then \($0.card.time ?? $0.card.times.first ?? ""): \($0.hidden ? "an appointment." : $0.card.title + ($0.card.asks ? "" : "."))" } ?? ""
        return Plan(start: start, by: by, minutes: minutes, about: said == nil || !isFresh(start, now), leave: min(leave, sooner ?? leave), then: then, answered: said != nil, zone: c.zoneId, far: changes(one, all, now))
    }

    /// A way to go that takes too long to say when to leave, or whose last bus goes too long before. `words` are for the card, where another
    /// one can be chosen.
    struct Stuck: Equatable, Sendable { let by: By, words: String }
    /// Nil when there is a plan, or when nobody chose the way and no answer is there: then the place is far off, and the card says nothing of it.
    static func stuck(_ one: Ahead.One, _ all: [Ahead.One], _ k: Known, _ now: Date, _ zone: TimeZone) -> Stuck? {
        let c = one.card
        guard !c.closed, c.timed, c.at > now, c.at <= now + near, due(c, zone) != nil, plan(one, all, k, now, zone) == nil, let to = to(c, k) else { return nil }
        let id = id(one, to), kept = k.kept[id]
        guard let start = start(one, all, to, k, kept, now, zone) else { return nil }
        let by = by(c, all, start.metres, k, kept?.by)
        let said = kept?.answer.flatMap { a in a.by == by && a.before >= 0 && fits(a, start, k.asked[id]) ? a : nil }
        if let said, said.minutes <= most { return Stuck(by: by, words: "No good connection \(by.words)") }
        return said != nil || kept?.by == by ? Stuck(by: by, words: "Over \(most / 60) h \(by.words)") : nil
    }

    /// Each moment with its plan. `near`: how far ahead it is worked out. `later`: for notices, which iOS shows without Caboose. By then a
    /// position can be too old, so what is said at that time is worked out for that time.
    static func fill(_ all: [Ahead.One], _ k: Known, _ now: Date, _ zone: TimeZone, near: TimeInterval = near, later: Bool = false) -> [Ahead.One] {
        all.map { o in
            guard !o.card.closed, o.card.timed, o.card.at > now, o.card.at <= now + near else { return o }
            var o = o
            o.plan = plan(o, all, k, now, zone)
            guard later, let read = o.plan?.start.read, o.alert > read + fresh, o.alert > now else { return o }
            // By its time that position is old. The start of then can ask for more time, and then the notice comes sooner.
            let first = o.plan
            o.plan = plan(o, all, k, o.alert, zone)
            // That time is over already: it stays as it is, and is not certain.
            if o.plan != nil, o.alert <= now { o.plan = first; o.plan?.about = true }
            return o
        }
    }
    static let near: TimeInterval = 30 * 3_600

    // MARK: The words

    /// "24 min by public transport from Hotel Brygga", with "about" before an estimate. `now`: nil in a notice, which is read later than it is
    /// written.
    static func way(_ p: Plan, _ zone: TimeZone, _ now: Date? = nil) -> String {
        p.there ? "You are there" : "\(p.about ? "About " : "")\(span(p.minutes)) \(p.by.words) from \(from(p.start, zone, now))"
    }
    static func span(_ m: Int) -> String { m < 60 ? "\(m) min" : "\(m / 60) h" + (m % 60 == 0 ? "" : " \(m % 60) min") }
    private static func from(_ s: Start, _ zone: TimeZone, _ now: Date?) -> String {
        guard s.kind == .here, let read = s.read else { return s.name }
        if let now, now.timeIntervalSince(read) <= fresh { return "where you are" }
        return "where you were at \(FolderTrip.shown(Moment(read, zone).minute))"
    }
    /// What the time is counted from when nothing says when it leaves, else blank.
    static func counted(_ c: MomentCard.Card) -> String { c.boarding ? c.time.map { "Counted from boarding at \($0). The pass does not say when it leaves." } ?? "" : "" }
    /// "Leave by 10:55", or "Leave by 10:55 Lisbon time" where the phone, which is in `zone` now, shows another hour or can show one by then.
    static func leave(_ p: Plan, _ zone: TimeZone) -> String {
        if p.there { return "" }
        let z = Zones.of(p.zone) ?? zone, named = p.far || z.secondsFromGMT(for: p.leave) != zone.secondsFromGMT(for: p.leave)
        return "Leave by \(FolderTrip.shown(Moment(p.leave, z).minute))\(named ? " \(Zones.shown(p.zone))" : "")"
    }

    /// How far a position was, as it is kept: up to the next 100 m.
    static func far(_ metres: Double) -> Int { Int((metres / 100).rounded(.up)) * 100 }
}
