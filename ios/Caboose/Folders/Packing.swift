import Foundation

/// A thing that the person put on the list of one trip.
nonisolated struct PackOwn: Codable, Hashable, Identifiable, Sendable { let id: Int; var text: String }

/// What the person did on the packing list of a trip, kept in `TripData`. All else on the list is worked out by `Packing` each time. The keys are
/// those of Android, so a backup carries it to either.
nonisolated struct PackData: Codable, Hashable, Sendable {
    static let yes = "yes", no = "no"
    private static let long = 200
    /// `yes` when the person added the list, `no` when they took it away, empty while the day decides.
    var on = ""
    /// For each ticked line the number it was ticked with: days for clothes, how many of a medicine, else 1.
    var ticks: [String: Int] = [:]
    /// What a line was called when it was ticked, for when its reason goes. Never of a medicine: nothing outside Your health names one.
    var words: [String: String] = [:]
    /// Lines that the person took out of this trip.
    var out: [String] = []
    var own: [PackOwn] = []

    init() {}
    init(from d: Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        on = try c.decodeIfPresent(String.self, forKey: .on) ?? ""; ticks = try c.decodeIfPresent([String: Int].self, forKey: .ticks) ?? [:]
        words = try c.decodeIfPresent([String: String].self, forKey: .words) ?? [:]; out = try c.decodeIfPresent([String].self, forKey: .out) ?? []
        own = try c.decodeIfPresent([PackOwn].self, forKey: .own) ?? []
    }
    var used: Bool { on == Self.yes || !ticks.isEmpty || !out.isEmpty || !own.isEmpty }

    /// Ticks `l`, or takes its tick away.
    func tick(_ l: Packing.Line) -> PackData {
        var d = self
        if l.ticked { for k in ticks.keys where k == l.key || Packing.same(k, l.key) && words[k] == l.title { d.ticks[k] = nil; d.words[k] = nil } }
        else { d.ticks[l.key] = l.number; if !l.key.hasPrefix(Packing.med) { d.words[l.key] = l.title } }
        return d
    }
    func takeOut(_ key: String) -> PackData { var d = self; if !out.contains(key) { d.out.append(key) }; return d }
    func bringBack(_ key: String) -> PackData { var d = self; d.out.removeAll { $0 == key }; return d }
    /// Each line of `text` is a thing of its own.
    func add(_ text: String) -> PackData {
        Self.lines(text).reduce(self) { d, t in var d = d; d.own.append(PackOwn(id: (d.own.map(\.id).max() ?? 0) + 1, text: t)); return d }
    }
    func change(_ id: Int, _ text: String) -> PackData {
        guard let t = Self.lines(text).first else { return self }
        var d = self
        d.own = own.map { $0.id == id ? PackOwn(id: id, text: t) : $0 }
        if words[Packing.own + "\(id)"] != nil { d.words[Packing.own + "\(id)"] = t }
        return d
    }
    /// The own thing `id` is the thing `memory` of About me from now on, and keeps its tick.
    func always(_ id: Int, _ memory: String) -> PackData {
        let from = Packing.own + "\(id)", to = Packing.me + memory
        var d = self
        d.own.removeAll { $0.id == id }; d.out.removeAll { $0 == from || $0 == to }
        if let n = d.ticks.removeValue(forKey: from) { d.ticks[to] = n }
        if let w = d.words.removeValue(forKey: from) { d.words[to] = w }
        return d
    }
    /// Takes back the step from `old` to `new`. What was done since then, such as more ticks while Undo stood there, stays.
    func undo(_ old: PackData, _ new: PackData) -> PackData {
        let gone = old.own.filter { o in !new.own.contains { $0.id == o.id } }, came = Set(new.own.map(\.id)).subtracting(old.own.map(\.id))
        var d = self, numbers: [String: String] = [:]
        d.own = own.filter { !came.contains($0.id) }.map { now in new.own.contains(now) ? old.own.first { $0.id == now.id } ?? now : now }
        // A thing that comes back gets another number when a newer one has its own by now.
        for o in gone {
            let id = d.own.contains { $0.id == o.id } ? d.own.map(\.id).max()! + 1 : o.id
            numbers[Packing.own + "\(o.id)"] = Packing.own + "\(id)"; d.own.append(PackOwn(id: id, text: o.text))
        }
        d.own.sort { $0.id < $1.id }
        func back<V: Equatable>(_ l: inout [String: V], _ was: [String: V], _ then: [String: V]) { for k in Set(was.keys).union(then.keys) where was[k] != then[k] { l[numbers[k] ?? k] = was[k] } }
        back(&d.ticks, old.ticks, new.ticks); back(&d.words, old.words, new.words)
        if old.on != new.on { d.on = old.on }
        d.out.removeAll { new.out.contains($0) && !old.out.contains($0) }
        d.out += old.out.filter { !new.out.contains($0) && !d.out.contains($0) }
        return d
    }
    static func lines(_ text: String) -> [String] {
        text.split(whereSeparator: \.isNewline).map { String($0.trimmingCharacters(in: .whitespaces).prefix(long)).trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }

    /// The same with other numbers for the entries of the trip, for those of Your health and for the things of About me. What has none there goes:
    /// a tick never stands on another thing.
    func renumbered(entry: (Int) -> Int?, medicine: (Int) -> Int?, thing: (String) -> String?) -> PackData {
        func key(_ k: String) -> String? {
            let id = String(k.drop { $0 != ":" }.dropFirst())
            if k.hasPrefix(Packing.med) { return Int(id).flatMap(medicine).map { Packing.med + "\($0)" } }
            if k.hasPrefix(Packing.bring) { return Int(id).flatMap(entry).map { Packing.bring + "\($0)" } }
            return k.hasPrefix(Packing.me) ? thing(id).map { Packing.me + $0 } : k
        }
        func moved<V>(_ l: [String: V]) -> [String: V] { Dictionary(l.compactMap { k, v in key(k).map { ($0, v) } }) { a, _ in a } }
        var d = self
        d.ticks = moved(ticks); d.words = moved(words); d.out = out.compactMap(key)
        return d
    }
}

/// The packing list of a trip. Pure, so both phones give the same list from the same cases in `packing.json`. No model writes a line of it.
/// See docs/design/packing-list.md.
nonisolated enum Packing {
    static let ask = "What to take on this trip"
    private static let noDose = "How many a day is not in Your health"
    static let med = "med:", me = "me:", own = "own:", bring = "bring:"
    private static let wear = "wear:", id = "paper:id"
    /// The forecast reaches this many days ahead, and so long before the first day the list comes by itself.
    static let reach = 9
    /// Days of medicine beyond the trip, in case the person gets home late.
    static let extra = 2
    private static let cold = 0, mild = 12, light = 22
    /// With light clothes alone, an evening below this asks for something warm.
    private static let evening = 14
    private static let rainChance = 50, rainMM = 1.0
    /// Changed days that are said of clothes in the bag.
    private static let otherDays = 2
    private static let named = 3

    // MARK: What it is worked out from

    struct Land: Sendable { let code: String, name: String }
    /// What the terms of `booking` say to bring. `entry` is the term. `what`: "the car", "Flight NV 210". `from`: "Kestrel Cars' mail".
    struct Bring: Sendable { let entry: Int, booking: Int, text: String, what: String, day: Day, from: String }
    struct Car: Sendable { let entry: Int, day: Day }
    /// A journey that is still to come. `ticket`: its code is on the phone.
    struct Way: Sendable { let name: String, flight: Bool, ticket: Bool }
    struct Med: Sendable { let id: Int, name: String, strength: String, info: MedicineInfo }
    /// A thing of Always pack. `always`: on every list.
    struct Thing: Sendable { let id: String, text: String, always: Bool }
    /// One day of a forecast, in degrees Celsius. `chance` in percent where the service gives one, else `mm`.
    struct Air: Codable, Hashable, Sendable {
        var high: Double, low: Double, chance: Int?, mm = 0.0, snow = false
        fileprivate var band: Band { let t = Weather.halfUp(high); return t < cold ? .frost : t < mild ? .warm : t < light ? .mild : .light }
        fileprivate var wet: Bool { chance.map { $0 >= rainChance } ?? (mm >= rainMM) }
    }
    /// What is known of a place. `found` is nil while nobody looked, and `at` while there is no forecast.
    struct Sky: Sendable {
        let found: Bool?, at: Date?, days: [Day: Air]
        init(found: Bool?, at: Date? = nil, days: [Day: Air] = [:]) { self.found = found; self.at = at; self.days = days }
    }
    enum Net: String, Sendable { case fine, asking, failed, offline }

    struct Input: Sendable {
        var today: Day, first: Day?, last: Day?, data = PackData(), home = ""
        var lands: [Land] = [], flight = false, cars: [Car] = [], brings: [Bring] = [], ways: [Way] = []
        /// `locked`: Your health is behind its lock.
        var meds: [Med] = [], closed: [HealthOrders.Closed] = [], locked = false
        /// Where the person is on each day, see `days`.
        var days: [(day: Day, place: String)] = [], skies: [String: Sky] = [:], net = Net.fine, units = WeatherCard.Units.metric, zone = TimeZone.gmt
        /// Those of About me, none while it is off.
        var things: [Thing] = []
    }

    // MARK: The list

    /// A line to tick. `number` is what a tick keeps, and `spoken` what a screen reader says of it.
    struct Line: Identifiable, Hashable, Sendable {
        let key: String, title: String, note: String
        var number = 1, ticked = false, spoken = ""
        var id: String { key }
        /// The number or name of what it stands for.
        var of: String { String(key.drop { $0 != ":" }.dropFirst()) }
        /// A medicine of which Your health does not hold how many a day: its words lead there.
        var asks: Bool { note == noDose }
        init(_ key: String, _ title: String, _ note: String, number: Int = 1, ticked: Bool = false, spoken: String? = nil) {
            self.key = key; self.title = title; self.note = note; self.number = number; self.ticked = ticked; self.spoken = spoken ?? sentences([title, note])
        }
        fileprivate func done() -> Line { var l = self; l.ticked = true; return l }
    }
    enum Kind: String, CaseIterable, Sendable { case papers = "Papers", medicines = "Medicines", clothes = "Clothes", things = "Your things", maybe = "Maybe for this trip" }
    /// `foot` stands small under it.
    struct Group: Sendable { let kind: Kind, title: String; var lines: [Line], foot = "" }
    /// What stands in a group and is not to tick.
    struct Info: Hashable, Sendable { let title: String, note: String }
    /// A pack that does not last until two days after the trip.
    struct RunsOut: Hashable, Sendable { let entry: Int, title: String, text: String, collect: Bool }

    struct Sheet: Sendable {
        var groups: [Group] = []
        /// The tickets that are on the phone or not.
        var tickets: Info?, early: Info?, runsOut: [RunsOut] = []
        /// The official page about taking medicine abroad.
        var abroad: Info?, abroadURL = ""
        /// Medicines are there and behind the lock.
        var locked = false
        var out: [Line] = []
        /// Whether all medicines are packed, nil when there are none.
        fileprivate var medicines: Bool?
        /// Clothes will come: nobody has read the forecast of the trip yet.
        fileprivate var clothes = false

        func group(_ k: Kind) -> Group? { groups.first { $0.kind == k } }
        func title(_ k: Kind) -> String { group(k)?.title ?? k.rawValue }
        private var counted: [Line] { groups.filter { $0.kind != .maybe }.flatMap(\.lines) }
        /// The lines that can be seen. With the lock shut the medicines are one, as on the list, so the number does not say how many there are.
        var total: Int { counted.count + (locked ? 1 : 0) }
        var open: Int { counted.count { !$0.ticked } + (locked && medicines == false ? 1 : 0) }
        /// The words of the row on the trip.
        var row: String {
            if total == 0 { return Packing.ask }
            if open == 0 { return "All packed" + (clothes ? " but the clothes" : "") }
            return (open == total ? "\(total) to pack" : "\(open) of \(total) still to pack") + (clothes ? ", and clothes" : "")
        }
        /// The line in the notice of the evening before, empty when nothing is open.
        var still: String { open == 0 ? "" : "Still to pack: \(open) \(open == 1 ? "thing" : "things")" }
    }

    static func of(_ i: Input) -> Sheet {
        let d = i.data, meds = medicines(i), clothes = clothes(i)
        let lines = [
            Group(kind: .papers, title: Kind.papers.rawValue, lines: papers(i)),
            Group(kind: .medicines, title: i.flight ? "Medicines, in the hand luggage" : Kind.medicines.rawValue, lines: meds.map { medicine($0, i) }),
            Group(kind: .clothes, title: Kind.clothes.rawValue, lines: clothes.lines, foot: clothes.foot),
            Group(kind: .things, title: Kind.things.rawValue, lines: i.things.filter(\.always).map { Line(me + $0.id, $0.text, "Every trip") } + d.own.map { Line(own + "\($0.id)", $0.text, "You added this") }),
            Group(kind: .maybe, title: Kind.maybe.rawValue, lines: i.things.filter { !$0.always }.map { Line(me + $0.id, $0.text, "When it fits") }),
        ]
        let there = Set(lines.flatMap(\.lines).map(\.key))
        // A paper that is read again gives its line another number, and the same words are the same thing.
        func again(_ l: Line) -> [String] { d.ticks.keys.filter { !there.contains($0) && same($0, l.key) && d.words[$0] == l.title } }
        let all = lines.map { g in var g = g; if g.kind != .medicines { g.lines = g.lines.map { d.ticks[$0.key] != nil || !again($0).isEmpty ? $0.done() : $0 } }; return g }
        // What was packed stays on the list when its reason goes: it is in the bag.
        let gone = Set(d.ticks.keys).subtracting(there).subtracting(d.out).subtracting(lines.flatMap(\.lines).flatMap(again)).filter { !$0.hasPrefix(med) }.sorted()
        let left = gone.compactMap { k in d.words[k].map { Line(k, $0, "", number: d.ticks[k] ?? 1, ticked: true) } }
        let groups = all.map { g in
            let shut = i.locked && g.kind == .medicines
            return Group(kind: g.kind, title: shut ? g.kind.rawValue : g.title, lines: (shut ? [] : g.lines.filter { !d.out.contains($0.key) }) + left.filter { kind($0.key) == g.kind }, foot: g.foot)
        }
        let pills = all.first { $0.kind == .medicines }!.lines.filter { !d.out.contains($0.key) }
        let rules = pills.isEmpty || i.locked || !i.lands.contains { !alike($0.code, i.home) } ? nil : abroad[i.home.uppercased()]
        return Sheet(groups: groups.filter { !$0.lines.isEmpty || !$0.foot.isEmpty }, tickets: tickets(i.ways), early: early(i), runsOut: i.locked ? [] : meds.filter { !d.out.contains(med + "\($0.id)") }.compactMap { runsOut($0, i) },
            abroad: rules.map { Info(title: "Taking medicine abroad", note: "\($0.site), for some strong medicines") }, abroadURL: rules?.url ?? "", locked: i.locked && !pills.isEmpty,
            out: all.filter { !i.locked || $0.kind != .medicines }.flatMap(\.lines).filter { d.out.contains($0.key) }, medicines: pills.isEmpty ? nil : pills.allSatisfy(\.ticked), clothes: awaited(i))
    }
    private static func awaited(_ i: Input) -> Bool {
        guard let last = i.days.last?.day, i.today <= last, early(i) == nil else { return false }
        let skies = i.days.map { i.skies[$0.place] }
        return skies.allSatisfy { $0?.at == nil } && skies.contains { $0?.found != false }
    }

    private static func unique(_ l: [String]) -> [String] { l.reduce(into: []) { if !$0.contains($1) { $0.append($1) } } }
    static func same(_ a: String, _ b: String) -> Bool { a.prefix { $0 != ":" } == b.prefix { $0 != ":" } }
    private static func alike(_ a: String, _ b: String) -> Bool { a.uppercased() == b.uppercased() }
    private static func kind(_ key: String) -> Kind { key.hasPrefix(wear) ? .clothes : key.hasPrefix(me) || key.hasPrefix(own) ? .things : .papers }

    // MARK: Where it stands

    enum At: String, Sendable { case nowhere, above, below }
    /// Where the row is on the page of the trip. `dead`: the trip is cancelled or its folder closed.
    static func at(_ data: PackData, first: Day?, last: Day?, today: Day, dead: Bool) -> At {
        if data.on == PackData.no { return .nowhere }
        // What was packed stays readable after the trip, out of the way.
        if dead || last.map({ today > $0 }) == true { return data.used ? .below : .nowhere }
        guard let first else { return data.on == PackData.yes ? .above : .nowhere }
        if data.on != PackData.yes, today < first.plus(days: -reach) { return .nowhere }
        return today <= first ? .above : .below
    }

    // MARK: Papers

    private static func papers(_ i: Input) -> [Line] {
        let far = unique(i.lands.filter { !$0.code.isEmpty && !i.home.isEmpty && !alike($0.code, i.home) }.map(\.name))
        let card = far.isEmpty && !i.flight ? nil : Line(id, "Passport or ID card", far.isEmpty ? "For the flight" : far.count == 1 ? "\(far[0]) is another country" : "\(and(far)) are other countries")
        var seen = Set<String>()
        let brings = i.brings.filter { seen.insert(Leg.plain($0.text)).inserted }.map { b in
            Line(bring + "\(b.entry)", b.text.trimmingCharacters(in: .whitespacesAndNewlines).replacing(/\.+$/, with: ""), "For \(b.what) on \(TripFrame.short(b.day))" + (b.from.isEmpty ? "" : ", from \(b.from)"))
        }
        let car = i.cars.contains { c in i.brings.contains { $0.booking == c.entry } } ? nil : i.cars.first
        return [card, car.map { Line(bring + "\($0.entry)", "Driving licence", "For the car on \(TripFrame.short($0.day))") }].compactMap(\.self) + brings
    }

    private static func tickets(_ ways: [Way]) -> Info? {
        if ways.isEmpty { return nil }
        let here = ways.count(where: \.ticket), off = ways.filter { !$0.ticket }.map { ($0.flight ? "boarding pass" : "ticket") + " for \($0.name)" }
        let list = off.prefix(named).joined(separator: ", ") + (off.count > named ? " and \(off.count - named) more" : "")
        if here == 0 { return Info(title: "Not here yet", note: list.prefix(1).uppercased() + list.dropFirst()) }
        return Info(title: here == 1 ? "1 ticket is on this phone" : "\(here) tickets are on this phone", note: off.isEmpty ? "" : "Not here yet: \(list)")
    }

    // MARK: Medicines

    private static let abroad = [
        "GB": (site: "gov.uk", url: "https://www.gov.uk/take-medicine-in-or-out-uk"),
        "DE": (site: "bfarm.de", url: "https://www.bfarm.de/DE/Bundesopiumstelle/Betaeubungsmittel/Reisen-mit-Betaeubungsmitteln/_node.html"),
        "US": (site: "cdc.gov", url: "https://wwwnc.cdc.gov/travel/page/travel-abroad-with-medicine"),
    ]

    private static func medicines(_ i: Input) -> [Med] { i.first == nil || i.last == nil ? [] : i.meds.sorted { $0.id < $1.id } }
    /// How many to pack: for each day of the trip, the first and the last too, and for `extra` days more. Always a whole number.
    static func count(days: Int, perDay: Double) -> Int { Int((Double(days + extra) * perDay - 1e-9).rounded(.up)) }
    private static func name(_ m: Med) -> String { [m.name, m.strength].filter { !$0.isBlank }.joined(separator: " ") }

    private static func medicine(_ m: Med, _ i: Input) -> Line {
        let key = med + "\(m.id)", had = i.data.ticks[key], said = [m.name, HealthOrders.spokenUnit(m.strength)].filter { !$0.isEmpty }.joined(separator: " ")
        guard !m.info.asNeeded, let per = m.info.perDay, per > 0 else {
            let why = m.info.asNeeded ? "Only when needed, so not counted" : noDose
            return Line(key, name(m), why, number: 0, ticked: had != nil, spoken: "\(said). \(why)")
        }
        let length = i.first!.days(to: i.last!) + 1, n = count(days: length, perDay: per), time = " for \(days(length)), and \(extra) days extra"
        let before = had.map { (1..<max(n, 1)).contains($0) ? "You packed \($0)" : "" } ?? "", dose = HealthOrders.spokenDose(per)
        return Line(key, "\(name(m)): \(n)", sentences([HealthOrders.formatDose(per) + time, before]), number: n, ticked: had.map { n <= $0 } ?? false,
            spoken: sentences(["\(said), pack \(n)", dose.prefix(1).uppercased() + dose.dropFirst() + time, before]))
    }

    private static func runsOut(_ m: Med, _ i: Input) -> RunsOut? {
        guard let first = i.first, let last = i.last, i.today < first, let out = HealthOrders.runsOut(m.info), out < last.plus(days: extra) else { return nil }
        let title = name(m) + (out < i.today ? " has run out" : out < first ? " runs out before the trip" : out <= last ? " runs out on the trip" : " runs out right after the trip"), on = "On \(TripFrame.short(out)). "
        if m.info.stage == "collect" { return RunsOut(entry: m.id, title: title, text: "\(on)Collect it before \(TripFrame.short(first)).", collect: true) }
        guard let by = HealthOrders.plan(name: m.name, info: m.info, region: i.home, closed: i.closed, trips: [.init(first: first, last: last)]).orderBy else { return nil }
        let order = by < i.today ? "Order today. It may not be there before you leave." : (by == i.today ? "Order today" : "Order by \(TripFrame.short(by))") + ", then the new pack is there before you leave."
        return RunsOut(entry: m.id, title: title, text: on + order, collect: false)
    }

    // MARK: Clothes

    fileprivate enum Band: String { case frost, warm, mild, light }

    /// Where the person is on each day of the trip: where they spend the night, and on the last day where they were. None while it cannot be said.
    static func days(_ f: TripFrame) -> [(day: Day, place: String)] {
        guard let a = f.first, !f.month else { return [] }
        let b = f.last ?? a, held = f.stops.filter { !$0.cancelled }
        let dated = held.filter { $0.from != nil }.sorted { ($0.from!, $0.to ?? $0.from!) < ($1.from!, $1.to ?? $1.from!) }, stops = dated.isEmpty ? held.count == 1 ? held : [] : dated
        guard let start = stops.first, a <= b else { return [] }
        return (0...a.days(to: b)).map { n in
            let d = a.plus(days: n)
            return (d, (stops.last { $0.from.map { $0 <= d } == true } ?? start).place)
        }
    }
    /// True when a day of `place` is near enough for a forecast to be asked for.
    static func near(_ days: [(day: Day, place: String)], _ place: String, _ today: Day) -> Bool { days.contains { $0.place == place && $0.day >= today && $0.day <= today.plus(days: reach) } }

    private static func early(_ i: Input) -> Info? {
        guard let from = i.first?.plus(days: -reach), !i.days.isEmpty, i.today < from else { return nil }
        return Info(title: "No forecast yet", note: "It reaches your trip from \(TripFrame.short(from)).")
    }

    private static func clothes(_ i: Input) -> (lines: [Line], foot: String) {
        if i.days.isEmpty || early(i) != nil { return ([], "") }
        typealias Known = (day: Day, place: String, sky: Air)
        let known: [Known] = i.days.compactMap { d in i.skies[d.place]?.days[d.day].map { (d.day, d.place, $0) } }, by = Dictionary(grouping: known, by: \.sky.band)
        func low(_ l: [Known]) -> String { "\(Weather.degrees(l.map(\.sky.low).min() ?? 0, i.units))°" }
        func places(_ l: [Known]) -> String { and(unique(l.map(\.place))) }
        func band(_ b: Band, _ title: (Int) -> String) -> Line? {
            by[b].map { l in clothing(wear + b.rawValue, title(l.count), "\(places(l)), " + (b == .frost ? "frost all day, down to \(low(l))" : "up to \(Weather.degrees(l.map(\.sky.high).max() ?? 0, i.units))°"), l.count, i.data) }
        }
        let cool = known.filter { Weather.halfUp($0.sky.low) < evening }, wet = known.filter(\.sky.wet), rain = wet.filter { !$0.sky.snow }.map(\.day), snow = wet.filter(\.sky.snow).map(\.day)
        let said = [on("rain", rain), on("snow", snow)].compactMap(\.self).joined(separator: ", ")
        let lines = [
            band(.frost) { "Very warm clothes for \(days($0))" }, band(.warm) { "Warm clothes for \(days($0))" }, band(.mild) { "Clothes for \($0) mild \($0 == 1 ? "day" : "days")" }, band(.light) { "Light clothes for \(days($0))" },
            // With warm or mild days on the list there is something warm in the bag.
            Set(by.keys) == [.light] && !cool.isEmpty ? Line(wear + "evening", "Something warm for the evenings", "\(places(cool)), down to \(low(cool))") : nil,
            // A tick of the rain jacket says nothing of shoes for the snow, so it is another line.
            wet.isEmpty ? nil : Line(wear + (snow.isEmpty ? "rain" : "snow"), snow.isEmpty ? "Rain jacket" : "Waterproof jacket and shoes", said.prefix(1).uppercased() + said.dropFirst(), number: wet.count),
        ]
        return (lines.compactMap(\.self), foot(i))
    }
    private static func on(_ what: String, _ l: [Day]) -> String? { l.isEmpty ? nil : "\(what) on " + (l.count > named ? days(l.count) : dates(l)) }

    private static func clothing(_ key: String, _ title: String, _ note: String, _ n: Int, _ d: PackData) -> Line {
        Line(key, title, d.ticks[key].map { n - $0 >= otherDays ? "\(note). It was \(days($0)) when you packed them." : note } ?? note, number: n)
    }

    /// What the forecast lacks, whose it is and of when.
    private static func foot(_ i: Input) -> String {
        let places = unique(i.days.map(\.place)), lost = places.filter { i.skies[$0]?.found == false }, none = lost.isEmpty ? nil : "No forecast for \(and(lost))."
        guard let read = places.compactMap({ i.skies[$0]?.at }).min() else {
            return [none, lost.count == places.count || i.net == .fine ? nil : i.net == .asking ? "Asking for the forecast" : "The forecast cannot be had now."].compactMap(\.self).joined(separator: " ")
        }
        let open = i.days.filter { d in d.day >= i.today && !lost.contains(d.place) && i.skies[d.place]?.days[d.day] == nil }.map(\.day)
        let yet = open.isEmpty ? nil : "No forecast yet " + (open.count <= named ? "for \(dates(open))." : open.first!.days(to: open.last!) == open.count - 1 && open.last == i.last ? "from \(TripFrame.short(open[0])) on." : "for \(days(open.count)).")
        let at = Moment(read, i.zone), day = at.day == i.today ? "today" : TripFrame.short(at.day)
        let whose = switch i.net {
        case .offline: "You are offline. This is the forecast of \(day), from MET Norway."
        case .failed: "The forecast cannot be had now. This is the one of \(day), from MET Norway."
        default: "Data from MET Norway, \(day) \(at.iso.suffix(5))"
        }
        return [none, yet, whose].compactMap(\.self).joined(separator: " ")
    }

    private static func days(_ n: Int) -> String { "\(n) \(n == 1 ? "day" : "days")" }
    /// "Tue 13, Fri 16 Apr": the month once for the days in it.
    static func dates(_ l: [Day]) -> String {
        l.enumerated().map { n, d in
            let s = TripFrame.short(d), next = n + 1 < l.count ? l[n + 1] : nil
            return next.map { ($0.year, $0.month) == (d.year, d.month) } == true ? s.split(separator: " ").dropLast().joined(separator: " ") : s
        }.joined(separator: ", ")
    }
    static func and(_ l: [String]) -> String { l.count < 2 ? l.joined() : l.dropLast().joined(separator: ", ") + " and " + l.last! }
    fileprivate static func sentences(_ l: [String]) -> String { l.filter { !$0.isEmpty }.joined(separator: ". ") }
}
private nonisolated func sentences(_ l: [String]) -> String { Packing.sentences(l) }
