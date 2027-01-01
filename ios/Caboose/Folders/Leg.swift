import Foundation

/// A place of a trip. `zone` is the name of its time zone, or an offset like +01:00. Blank is "local time", and nothing is converted.
nonisolated struct TripSpot: Hashable, Sendable {
    var name = "", code = "", terminal = "", gate = "", address = "", phone = "", zone = ""
    /// The opening hours of a branch or desk, as written.
    var hours = ""
    /// Where `address` was found when no mail gave it, such as the company's own site, and on which day. Blank: from the mail. Never in the plan text.
    var site = "", seen = ""
    /// Where the phone's place lookup put `address`, 0 when it did not. Never in the plan text.
    var lat = 0.0, lon = 0.0
    /// `o`, with what it leaves open from here. A newer word about the place itself counts for all of it.
    func with(_ o: TripSpot, company: String = "") -> TripSpot {
        func or(_ a: String, _ b: String) -> String { a.isEmpty ? b : a }
        // The address, telephone and hours are those of the desk at the old town or place.
        let moved = BookingTerms.movedPlace(self, o, company: company)
        return TripSpot(name: or(o.name, name), code: or(o.code, code), terminal: or(o.terminal, terminal), gate: or(o.gate, gate), address: or(o.address, moved ? "" : address), phone: or(o.phone, moved ? "" : phone), zone: or(o.zone, zone), hours: or(o.hours, moved ? "" : hours))
    }
    var known: Bool { !name.isEmpty || !code.isEmpty || !address.isEmpty }
    /// The first line of `address`, which is the street in most of them.
    var street: String { (address.split(separator: ",", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? "").trimmingCharacters(in: .whitespaces) }
    /// `s` without a leading word terminal, which a model copies from "Terminal 1" and every line puts in front itself.
    static func terminal(_ s: String) -> String {
        guard s.lowercased().hasPrefix("terminal") else { return s }
        let rest = s.dropFirst(8)
        if let c = rest.first, c.isLetter || c.isNumber || c == "_" { return s }
        let out = rest.drop { $0.isWhitespace || ":.-".contains($0) }
        return out.isEmpty ? s : String(out)
    }
    var shown: String { code.isEmpty || code == name ? (name.isEmpty ? code : name) : "\(name) (\(code))" }

    fileprivate var json: JSON {
        .object([("name", name), ("code", code), ("terminal", terminal), ("gate", gate), ("address", address), ("phone", phone), ("zone", zone), ("hours", hours)].filter { !$0.1.isEmpty }.map { .init($0.0, .string($0.1)) })
    }
    init(name: String = "", code: String = "", terminal: String = "", gate: String = "", address: String = "", phone: String = "", zone: String = "", hours: String = "", site: String = "", seen: String = "", lat: Double = 0.0, lon: Double = 0.0) {
        self.name = name; self.code = code; self.terminal = terminal; self.gate = gate; self.address = address; self.phone = phone; self.zone = zone
        self.hours = hours; self.site = site; self.seen = seen; self.lat = lat; self.lon = lon
    }
    fileprivate init(_ j: JSON?) {
        func s(_ k: String) -> String { j?[k]?.text ?? "" }
        self.init(name: s("name"), code: s("code"), terminal: Self.terminal(s("terminal")), gate: s("gate"), address: s("address"), phone: s("phone"), zone: s("zone"), hours: s("hours"))
    }
}

nonisolated struct Rider: Hashable, Sendable { var name: String, seat = "" }

/// The part of a ticket that another ticket has to cover, kept on the open step of an uncovered train.
nonisolated struct CoverPart: Codable, Hashable, Sendable {
    var start = "", from = "", to = ""
    var text: String {
        guard let data = try? JSONEncoder().encode(self) else { return "" }
        return String(decoding: data, as: UTF8.self)
    }
    static func parse(_ s: String?) -> CoverPart? {
        guard let s, !s.isEmpty, let data = s.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(CoverPart.self, from: data)
    }
    /// The `label` of the step for a train that the ticket does not cover, and the word that closes it.
    static let label = "cover", have = "I have one"
    /// The word on the button that closes the step `e`.
    static func button(_ e: FolderEntry) -> String { e.kind == .step && e.label == label ? have : "Done" }
}

/// One thing that is booked for a time at a place: a flight, a stay, a table. It stands in `FolderEntry.plan`, and `FolderEntry.value` is when
/// it starts. All times are those of the place they are about. The text is the one of the Android app, so a backup carries it to either.
nonisolated struct Leg: Hashable, Sendable {
    static let flight = "flight", train = "train", bus = "bus", boat = "boat", stay = "stay", car = "car", table = "table", event = "event", other = "other"
    static let ways: Set = [flight, train, bus, boat]
    /// What one goes to for some hours.
    static let visits: Set = [table, event, other]
    static let types: Set = ways.union(visits).union([stay, car])

    var type = Leg.other, number = "", name = "", booking = ""
    /// Where it is, or where it leaves, and where it goes.
    var from = TripSpot(), to = TripSpot()
    /// When it ends, like the start. Only a time, as T06:15, when nothing says on which day.
    var end = ""
    /// The times at which boarding begins and the gate closes.
    var boards = "", closes = ""
    var people: [Rider] = []
    var cancelled = false
    /// It was in the booking data of the mail and was read by code.
    var data = false
    /// The ticket that names this part says that it is not valid for it, and the sentence that says so.
    var notCovered = false, coverQuote = ""
    /// What the person said a rental without a return is: only the `partEnd` of another one, or a car of its own, see `RentalEnd`.
    var part = ""
    static let partEnd = "end", partOwn = "own"

    var moves: Bool { Self.ways.contains(type) }
    /// `type`, but one mail can call the same evening an event and another only a booking.
    var kin: String { type == Self.event ? Self.other : type }
    /// Where it ends: a flight in another place, the rest where they began.
    var last: TripSpot { moves || to.known ? to : from }
    /// "This ticket does not cover the 18:09 train to Tindvik. You need another one."
    func coverLine(_ start: String) -> String {
        let t = FolderCheck.time(start).map(Self.clock) ?? FolderTrip.clock(start).map(FolderTrip.shown)
        let noun = type == Self.flight ? "flight" : type == Self.train ? "train" : type == Self.bus ? "bus" : type == Self.boat ? "boat" : "train"
        let where_ = to.name.isEmpty ? to.code : to.name
        return "This ticket does not cover the \(t ?? "next") \(noun)" + (where_.isEmpty ? "" : " to \(where_)") + ". You need another one."
    }
    /// The open step before the trip: "Get a ticket for the 18:09 train to Tindvik".
    func coverStep(_ start: String) -> String {
        let t = FolderCheck.time(start).map(Self.clock) ?? FolderTrip.clock(start).map(FolderTrip.shown)
        let noun = type == Self.flight ? "flight" : type == Self.train ? "train" : type == Self.bus ? "bus" : type == Self.boat ? "boat" : "ticket"
        let where_ = to.name.isEmpty ? to.code : to.name
        return "Get a ticket for the " + (t.map { "\($0) " } ?? "") + noun + (where_.isEmpty ? "" : " to \(where_)")
    }

    var text: String {
        var f: [JSON.Field] = []
        for (k, v) in [("type", type == Self.other ? "" : type), ("number", number), ("name", name), ("booking", booking)] where !v.isEmpty { f.append(.init(k, .string(v))) }
        if from != TripSpot() { f.append(.init("from", from.json)) }
        if to != TripSpot() { f.append(.init("to", to.json)) }
        for (k, v) in [("end", end), ("boards", boards), ("closes", closes)] where !v.isEmpty { f.append(.init(k, .string(v))) }
        if !people.isEmpty { f.append(.init("people", .array(people.map { p in .object([.init("name", .string(p.name))] + (p.seat.isEmpty ? [] : [.init("seat", .string(p.seat))])) }))) }
        if cancelled { f.append(.init("cancelled", .bool(true))) }
        if data { f.append(.init("data", .bool(true))) }
        if notCovered { f.append(.init("notCovered", .bool(true))) }
        if !coverQuote.isEmpty { f.append(.init("coverQuote", .string(coverQuote))) }
        if !part.isEmpty { f.append(.init("part", .string(part))) }
        return JSON.object(f).encoded
    }
    init(type: String = Leg.other, number: String = "", name: String = "", booking: String = "", from: TripSpot = TripSpot(), to: TripSpot = TripSpot(), end: String = "", boards: String = "", closes: String = "", people: [Rider] = [], cancelled: Bool = false, data: Bool = false, notCovered: Bool = false, coverQuote: String = "", part: String = "") {
        self.type = type; self.number = number; self.name = name; self.booking = booking; self.from = from; self.to = to; self.end = end; self.boards = boards; self.closes = closes; self.people = people; self.cancelled = cancelled; self.data = data
        self.notCovered = notCovered; self.coverQuote = coverQuote; self.part = part
    }
    init?(text: String) {
        guard let j = JSON.parse(text), j.fields != nil else { return nil }
        func s(_ k: String) -> String { j[k]?.text ?? "" }
        self.init(type: s("type").isEmpty ? Self.other : s("type"), number: s("number"), name: s("name"), booking: s("booking"), from: TripSpot(j["from"]), to: TripSpot(j["to"]), end: s("end"), boards: s("boards"), closes: s("closes"),
                  people: (j["people"]?.items ?? []).map { Rider(name: $0["name"]?.text ?? "", seat: $0["seat"]?.text ?? "") }, cancelled: j["cancelled"]?.flag ?? false, data: j["data"]?.flag ?? false,
                  notCovered: j["notCovered"]?.flag ?? false, coverQuote: s("coverQuote"), part: s("part"))
    }
    static func of(_ e: FolderEntry) -> Leg? {
        guard var l = raw(e) else { return nil }
        l.from.name = Riders.town(l.from.name); l.to.name = Riders.town(l.to.name); l.people = Riders.once(l.people)
        return l
    }
    /// The same as its source has it, to hold it against the words of that.
    static func raw(_ e: FolderEntry) -> Leg? { e.kind == .plan ? Leg(text: e.plan ?? "") : nil }

    /// This, with what the newer `n` says in its place. When it starts at another time, the other times of before say nothing any more.
    func with(_ n: Leg, sameStart: Bool) -> Leg {
        // Two travellers who booked by themselves, and a mail about their flight that names neither booking.
        let both = !booking.isEmpty && !n.booking.isEmpty && !booking.components(separatedBy: ", ").contains { Self.plain($0) == Self.plain(n.booking) }
        var out = n
        out.number = n.number.isEmpty ? number : n.number
        out.name = n.name.isEmpty ? name : n.name
        out.booking = both ? "\(booking), \(n.booking)" : n.booking.isEmpty ? booking : n.booking
        let company = name.isEmpty ? n.name : name
        out.from = from.with(n.from, company: company); out.to = to.with(n.to, company: company)
        out.end = !sameStart && type != Self.stay ? n.end : n.end.isEmpty ? end : FolderState.held(end, n.end)
        out.boards = n.boards.isEmpty ? (sameStart ? boards : "") : n.boards
        out.closes = n.closes.isEmpty ? (sameStart ? closes : "") : n.closes
        out.people = both ? Riders.once(people + n.people) : n.people.isEmpty ? people : n.people.map { p in
            p.seat.isEmpty ? Rider(name: p.name, seat: people.first { Self.plain($0.name) == Self.plain(p.name) || Riders.same($0.name, p.name) }?.seat ?? "") : p
        }
        out.cancelled = n.cancelled || (type == Self.car && cancelled)
        out.notCovered = keepCover(booking, n)
        out.coverQuote = out.notCovered ? (n.notCovered ? n.coverQuote : coverQuote) : ""
        return out
    }
    /// A mail of the same order never clears the uncovered note; a ticket with a booking number of its own does.
    private func keepCover(_ booking: String, _ n: Leg) -> Bool {
        let sameOrder = !booking.isEmpty && !n.booking.isEmpty && Self.match(booking, n.booking)
        let distinct = !n.booking.isEmpty && (booking.isEmpty || !Self.match(booking, n.booking))
        if sameOrder { return notCovered || n.notCovered }
        if distinct { return notCovered && n.notCovered }
        return notCovered || n.notCovered
    }

    /// What it is, in a few words.
    func title(_ words: String = "") -> String {
        func or(_ a: String, _ b: String) -> String { a.isEmpty ? b : a }
        let t = switch type {
        case Self.flight: "Flight"
        case Self.train: "Train"
        case Self.bus: "Bus"
        case Self.boat: "Boat"
        case Self.stay: name.isEmpty ? or(words, "Stay") : "Stay at \(name)"
        case Self.car: or(words, name.isEmpty ? "Rental car" : "Car from \(name)")
        case Self.table: name.isEmpty ? or(words, "Table") : "Table at \(name)"
        default: or(words, or(name, "Booked"))
        }
        guard moves else { return t }
        return [t, number, to.known ? "to \(or(to.name, to.code))" : ""].filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// The branch of a rental where it is picked up, or with `end` where it goes back: a return branch of its own, else the same one.
    func branch(_ end: Bool = false) -> TripSpot { end && (!to.address.isEmpty || !to.name.isEmpty && !Self.match(to.name, from.name)) ? to : from }

    /// "Kestrel Cars, 4 Harbour Road": the company and the street of the branch, or its name when no address is known.
    func desk(_ end: Bool = false) -> String {
        let b = branch(end), place = b.street.isEmpty ? (Self.match(b.name, name) ? "" : b.name) : b.street
        return [name, place].filter { !$0.isEmpty }.joined(separator: ", ")
    }

    /// What the person does at the desk of a rental, without the time.
    func pickUp() -> String { let d = desk(); return d.isEmpty ? "Pick up the rental car" : name.isEmpty ? "Pick up the rental car at \(d)" : "Pick up the car at \(d)" }
    func giveBack() -> String { let d = desk(true); return d.isEmpty ? "Return the rental car" : name.isEmpty ? "Return the rental car at \(d)" : "Return the car to \(d)" }

    /// Where Directions goes for a rental: the place found for the address, or the address itself. Blank when only a town or a name is known.
    func directions(_ end: Bool = false) -> String {
        let b = branch(end)
        return b.address.isEmpty ? "" : b.lat != 0 || b.lon != 0 ? "\(b.lat),\(b.lon)" : b.address
    }

    /// When and what, on one line, for a booking that starts at `start`.
    func line(_ start: String) -> String {
        guard let day = FolderCheck.date(start) else { return start }
        let time = FolderCheck.time(start).map(Self.clock), endDay = FolderCheck.date(end), endTime = FolderCheck.time(end).map(Self.clock)
        let parts: [String?] = [
            day.full + (time.map { " at \($0)" } ?? ""), time == nil ? nil : Zones.shown(from.zone),
            from.shown.isEmpty || !(moves || from.shown != name) ? nil : moves ? "from \(from.shown)" : from.shown,
            from.terminal.isEmpty ? nil : "terminal \(from.terminal)", from.gate.isEmpty ? nil : type == Self.flight ? "gate \(from.gate)" : "platform \(from.gate)",
            closes.isEmpty ? nil : "gate closes \(closes)",
            end.isEmpty ? nil : (moves ? "arrives " : "until ") + [endDay?.full, endTime].compactMap(\.self).joined(separator: " at ") + (moves && endTime != nil ? " \(Zones.shown(to.zone))" : ""),
            booking.isEmpty ? nil : "booking \(booking)", cancelled ? "cancelled" : nil,
        ]
        return parts.compactMap(\.self).joined(separator: ", ")
    }
    static func clock(_ t: (hour: Int, minute: Int)) -> String { String(format: "%02d:%02d", t.hour, t.minute) }

    static func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }
    static func clean(_ s: String, _ most: Int = 120) -> String { String(MailText.header(s).prefix(most)).trimmingCharacters(in: .whitespaces) }
    private static func day(_ e: FolderEntry) -> Day? { FolderCheck.date(e.value) }
    private static func place(_ s: TripSpot) -> String { s.code.isEmpty ? plain(s.name) : s.code }
    private static func match(_ a: String, _ b: String) -> Bool { !a.isEmpty && plain(a) == plain(b) }
    private static func route(_ a: Leg, _ b: Leg) -> Bool { a.from.known && a.to.known && place(a.from) == place(b.from) && place(a.to) == place(b.to) }

    /// True when one begins where the other ends: the way back, or the next train after a change. All trains of a line have one number, "RE 5",
    /// so the number alone does not make them one, and the way out would vanish behind the way back.
    private static func onward(_ a: Leg, _ b: Leg) -> Bool {
        if !a.from.known || !a.to.known || !b.from.known || !b.to.known || BookingTerms.near(a.from, b.from) && BookingTerms.near(a.to, b.to) { return false }
        return BookingTerms.near(a.to, b.from) || BookingTerms.near(a.from, b.to)
    }

    /// True when both legs know both endpoints and share no station: two separate rides that happen to use the same line number.
    private static func disjoint(_ a: Leg, _ b: Leg) -> Bool {
        a.from.known && a.to.known && b.from.known && b.to.known &&
            !BookingTerms.near(a.from, b.from) && !BookingTerms.near(a.to, b.to) &&
            !BookingTerms.near(a.to, b.from) && !BookingTerms.near(a.from, b.to)
    }

    /// How surely two entries are about the same booking, 0 for not at all. Two different booking numbers are two bookings. A flight keeps its
    /// number when it is moved by a day, and within one booking another number on the same way at about the same time stands in for it.
    static func rank(_ x: FolderEntry, _ y: FolderEntry) -> Int {
        guard let a = of(x), let b = of(y), a.kin == b.kin, a.booking.isEmpty || b.booking.isEmpty || match(a.booking, b.booking) else { return 0 }
        if a.notCovered != b.notCovered && !(!a.booking.isEmpty && !b.booking.isEmpty && match(a.booking, b.booking)) { return 0 }
        let booked = match(a.booking, b.booking), apart = day(x).flatMap { d in day(y).map { abs(d.days(to: $0)) } }
        if a.moves {
            if onward(a, b) || disjoint(a, b) { return 0 }
            if match(a.number, b.number) { return apart == nil ? 2 : apart == 0 ? 4 : apart == 1 ? 3 : booked && (route(a, b) || !a.to.known || !b.to.known) ? 1 : 0 }
            if !a.number.isEmpty, !b.number.isEmpty { return booked && route(a, b) && apart.map { $0 <= 1 } == true ? 1 : 0 }
            if apart == 0, route(a, b) { return 2 }
            return booked && apart == nil ? 1 : 0
        }
        let named = match(a.name, b.name)
        // Two stays in one hotel are two, unless their nights overlap.
        func over(_ e: FolderEntry, _ l: Leg) -> (Day, Day)? { day(e).flatMap { d in FolderCheck.date(l.end).map { (d, $0) } } }
        let nights = over(x, a).flatMap { m in over(y, b).map { n in m.0 < n.1 && n.0 < m.1 } } == true
        return named && (booked || apart == 0) ? 4 : booked ? 3 : named && (apart == nil || apart == 1 || nights) ? 2 : 0
    }

    /// For each of `all`, oldest first, the later one that took its place. Entries of one mail stand side by side, also two that look alike.
    /// Only one that `holds` can take a place.
    static func follow(_ all: [FolderEntry], _ holds: (FolderEntry) -> Bool) -> [Int: Int] {
        var next: [Int: Int] = [:]
        let bySource = Dictionary(grouping: all, by: Self.source)
        var sources: [String] = []
        for e in all where !sources.contains(source(e)) { sources.append(source(e)) }
        for e in all {
            let later = sources.map { k in bySource[k]!.filter { $0.at > e.at && holds($0) } }.filter { !$0.isEmpty }.sorted { $0[0].at < $1[0].at }
            for l in later {
                guard let n = l.max(by: { rank(e, $0) < rank(e, $1) }) else { continue }
                let r = rank(e, n)
                // The other flight of the same mail may be the one that is meant.
                if r > 0, !bySource[source(e)]!.contains(where: { $0.id != e.id && rank($0, n) > r }) { next[e.id] = n.id; break }
            }
        }
        func end(_ id: Int) -> Int { next[id].map(end) ?? id }
        return Dictionary(uniqueKeysWithValues: next.keys.map { ($0, end($0)) })
    }
    /// `all` without a doubtful booking of a source that also gave a sure one for the same booking or flight. A model that reads one paper
    /// twice guesses the second time, often with the day the paper came, and that guess would stand beside the booking as another.
    static func once(_ all: [FolderEntry]) -> [FolderEntry] {
        let sure = all.filter { $0.kind == .plan && $0.doubt == nil }
        func same(_ d: FolderEntry, _ s: FolderEntry) -> Bool {
            guard source(d) == source(s), d.letter == s.letter else { return false }
            if rank(d, s) > 0 { return true }
            guard let a = of(d), let b = of(s) else { return false }
            return a.moves && a.type == b.type && match(a.number, b.number) && !onward(a, b) && !disjoint(a, b)
        }
        return all.filter { d in d.kind != .plan || d.doubt == nil || !sure.contains { same(d, $0) } }
    }
    private static func source(_ e: FolderEntry) -> String { e.message.map { "s\($0)" } ?? "m\(e.mail)" }
}
