import Foundation

/// What repeats in the trips and bills of the person, counted by code on the phone. Each kind is written here: what it reads, how often it has
/// to be there and its sentence. A model adds none and writes none. Pure, and the same as on Android: both run the cases of `insights.json`,
/// among them those that must not become a thing. See "What Caboose counts" in docs/design/about-me.md.
nonisolated enum Insights {
    /// One ride of a trip folder. `mail` is the mail it was booked with, `booked` the day of it, and `cents` what that mail says was paid, for all of its rides.
    struct Ride: Sendable, Equatable {
        var trip = UUID(), type = "", from = "", to = "", start = "", mail = 0, booked = "", cents: Int?, currency = "", people: [String] = [], entry = 0
        var day: Day? { FolderCheck.date(start) }
        var minute: Int? { FolderCheck.time(start).map { $0.hour * 60 + $0.minute } }
    }
    /// One bill of something that is charged again and again. `kind` is what its paper was read as, see `BillSubs.harmless`, and `every` is month, year or blank when no paper says it.
    struct Charge: Sendable, Equatable { var folder = UUID(), payee = "", kind = "", every = "", day = "", cents = 0, currency = "", entry = 0 }

    /// A line that sums up a part of what was counted.
    struct Group: Codable, Equatable, Hashable, Sendable { let name: String, sum: String }
    /// One ticket or bill that was counted. `entry` is its place in the `folder`, which a backup leaves out, as it has other numbers there.
    struct From: Codable, Equatable, Hashable, Sendable {
        var day: String, name: String, sum = "", note = "", folder: UUID?, entry = 0
        init(day: String, name: String, sum: String = "", note: String = "", folder: UUID? = nil, entry: Int = 0) { self.day = day; self.name = name; self.sum = sum; self.note = note; self.folder = folder; self.entry = entry }
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: CodingKeys.self)
            day = try c.decode(String.self, forKey: .day); name = try c.decode(String.self, forKey: .name)
            sum = try c.decodeIfPresent(String.self, forKey: .sum) ?? ""; note = try c.decodeIfPresent(String.self, forKey: .note) ?? ""
            folder = (try? c.decodeIfPresent(UUID.self, forKey: .folder)) ?? nil; entry = folder == nil ? 0 : (try? c.decodeIfPresent(Int.self, forKey: .entry)) ?? 0
        }
    }
    /// What a thing was counted from. `line` says it in numbers and goes along with its words, `proof` names it in a row. `until` is the last
    /// day it was counted from, for a thing that counts always and holds no more, or is not counted any more.
    struct Counted: Codable, Equatable, Sendable {
        var line: String, proof: String, groups: [Group] = [], from: [From] = [], until = ""
        init(line: String, proof: String, groups: [Group] = [], from: [From] = [], until: String = "") { self.line = line; self.proof = proof; self.groups = groups; self.from = from; self.until = until }
        var day: String { let d = Insights.date(until); return "\(d.day) \(d.short.split(separator: " ")[1].prefix(3)) \(d.year)" }
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: CodingKeys.self)
            line = try c.decode(String.self, forKey: .line); proof = try c.decode(String.self, forKey: .proof)
            groups = try c.decodeIfPresent([Group].self, forKey: .groups) ?? []; from = try c.decodeIfPresent([From].self, forKey: .from) ?? []
            until = try c.decodeIfPresent(String.self, forKey: .until) ?? ""
        }
        /// Always the same words for the same numbers, so that nothing is written when nothing changed.
        var text: String { let e = JSONEncoder(); e.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]; return (try? e.encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? "" }
    }
    struct Finding: Sendable { let key: String, topic: String, text: String, counted: Counted; var kind: String { Insights.kind(key) } }

    static func counted(_ m: AboutThing) -> Counted? { m.counted.isEmpty ? nil : try? JSONDecoder().decode(Counted.self, from: Data(m.counted.utf8)) }
    static func kind(_ key: String) -> String { String(key.prefix { $0 != ":" }) }

    /// The source of a thing that was counted, in a backup.
    static let found = "found"
    static let price = "sub_price", ticket = "ticket_price", time = "train_time", start = "trip_start"
    private static let order = [price, ticket, time, start]

    /// A habit and a way count while the newest are at most half a year old: a job ends and people move.
    private static let recent = 6, newest = 3
    private static let months = 12, early = 14, late = 3, side = 3, season = 90
    /// A subscription counts from 12 a year in its currency, and only while it runs.
    private static let dearer = 1_200, near = 20, runs = 45
    private static let trains = 5, starts = 3
    private static let week = 7 * 86_400.0, inAWeek = 3, newFor = 14 * 86_400.0

    /// All that holds today, what helps most first. `gone` are the things that the person deleted, with the day: such a one has to hold from
    /// what came after that, so that the same tickets do not bring it back. `own` are names of the person, empty when nobody knows one.
    static func find(_ rides: [Ride], _ charges: [Charge], today: Day, gone: [String: Day] = [:], own: [String] = []) -> [Finding] {
        let fresh = all(rides, charges, today, own).filter { gone[$0.key] == nil }
        let again = gone.sorted { $0.key < $1.key }.flatMap { key, day in all(rides.filter { $0.day.map { $0 > day } == true }, charges.filter { FolderCheck.date($0.day).map { $0 > day } == true }, today, own).filter { $0.key == key } }
        return order.flatMap { k in (fresh + again).filter { $0.kind == k } }
    }

    private static func all(_ rides: [Ride], _ charges: [Charge], _ today: Day, _ names: [String]) -> [Finding] {
        let since = today.plus(months: -months)
        func counts(_ d: Day?) -> Bool { d.map { $0 > since && $0 <= today } == true }
        let me = names.map(name).filter { !$0.isEmpty }, some = rides.filter { counts($0.day) }, own = sorted(mine(some, me), by: \.start), homes = homes(own), trips = firsts(own, homes), recent = today.plus(months: -recent)
        return dearer(charges.filter { FolderCheck.date($0.day).map { $0 <= today } == true }, since, today) + early(own, recent) + (several(me.isEmpty ? some : own) ? [] : [trainTime(trips, recent), tripStart(trips, homes, recent)].compactMap(\.self))
    }

    /// Equal ones keep their order, and so do groups.
    private static func sorted<T>(_ l: [T], by key: (T) -> String) -> [T] { l.enumerated().sorted { (key($0.element), $0.offset) < (key($1.element), $1.offset) }.map(\.element) }
    private static func grouped<T, K: Hashable>(_ l: [T], by key: (T) -> K) -> [(key: K, all: [T])] {
        var at: [K: Int] = [:], out: [(key: K, all: [T])] = []
        for x in l { let k = key(x); if let i = at[k] { out[i].all.append(x) } else { at[k] = out.count; out.append((k, [x])) } }
        return out
    }
    private static func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }
    private static let titles: Set<String> = ["mrs", "miss", "herr", "frau"]
    /// "LIND/MARA MS", "Mara Lind" and "Mara Anna Lind" are one person.
    private static func name(_ s: String) -> Set<String> { Set(["ä": "ae", "ö": "oe", "ü": "ue", "ß": "ss"].reduce(s.lowercased()) { $0.replacingOccurrences(of: $1.key, with: $1.value) }.split { !$0.isLetter }.map(String.init).filter { $0.count > 2 && !titles.contains($0) }) }
    private static func one(_ a: Set<String>, _ b: Set<String>) -> Bool { a.isSuperset(of: b) || b.isSuperset(of: a) }
    /// The names of the person as their mail addresses show them: mara.lind@ is Mara Lind. One word alone, or a word any mailbox may have, is no name.
    static func own(_ addresses: [String]) -> [String] {
        var seen = Set<String>()
        return addresses.map { $0.prefix { $0 != "@" && $0 != "+" }.lowercased().split { !$0.isLetter }.map(String.init) }
            .filter { l in l.count >= 2 && l.allSatisfy { $0.count >= 3 && !BillSide.generic.contains($0) } }.map { $0.joined(separator: " ") }.filter { seen.insert($0).inserted }
    }
    /// How a ticket marks that somebody is a child. The person who has the phone is none.
    private static let young: Set<String> = ["child", "chd", "kind", "infant", "baby"]
    private static func names(_ r: Ride) -> [Set<String>] { r.people.map(name).filter { !$0.isEmpty && $0.isDisjoint(with: young) } }
    /// On how many trips each name is, or is the only one with `alone`.
    private static func trips(_ rides: [Ride], alone: Bool) -> [Set<String>: Int] {
        let by = grouped(rides, by: \.trip).map { Set($0.all.flatMap(names)) }
        return by.reduce(into: Set()) { $0.formUnion($1) }.reduce(into: [:]) { all, n in all[n] = by.count { l in alone ? !l.isEmpty && l.allSatisfy { one($0, n) } : l.contains { one($0, n) } } }
    }
    /// Without the tickets that name only somebody else, or only children. The person is one of `own`, or who most of the trips name when no name of
    /// theirs is known.
    private static func mine(_ rides: [Ride], _ own: [Set<String>]) -> [Ride] {
        let all = trips(rides, alone: false), most = all.values.max() ?? 0, me = own.isEmpty ? all.filter { $0.value == most }.map(\.key) : own
        return rides.filter { r in let l = names(r); return r.people.allSatisfy { name($0).isEmpty } || l.contains { n in me.contains { one($0, n) } } }
    }
    /// Two people travel alone, each on two trips or more. Nobody can tell which of them the person is, so nothing is said of a habit.
    private static func several(_ rides: [Ride]) -> Bool {
        let l = trips(rides, alone: true).filter { $0.value >= 2 }.keys
        return l.contains { a in l.contains { !one(a, $0) } }
    }
    /// What was paid, in cents. Nil for points, for nothing and for more than one sum.
    static func paid(_ value: String) -> (cents: Int, currency: String)? {
        let sums = FolderCheck.amounts(value), coin = FolderExpenses.currency(value)
        guard sums.count == 1, real(coin), value.uppercased().contains(coin) || value.contains(where: { "€£$".contains($0) }) else { return nil }
        let cents = NSDecimalNumber(decimal: sums[0] * 100).intValue
        return cents > 0 ? (cents, coin) : nil
    }
    private static func real(_ coin: String) -> Bool { Locale.Currency(coin).isISOCurrency }
    private static func money(_ cents: Int, _ currency: String) -> String { BillTotals.text(.init(currency: currency, cents: cents)) }
    private static func mean(_ l: [Ticket]) -> Int { (l.reduce(0) { $0 + $1.cents } + l.count / 2) / l.count }
    private static func date(_ s: String) -> Day { FolderCheck.date(s)! }

    // MARK: A subscription that got dearer

    /// Only a provider whose papers were read as `BillSubs.harmless` is counted, see `harmless`. A bill that stays without a kind says no more than
    /// what was paid before.
    private static func dearer(_ charges: [Charge], _ since: Day, _ today: Day) -> [Finding] {
        struct Key: Hashable { let payee: String, currency: String }
        return grouped(charges, by: { Key(payee: plain($0.payee), currency: $0.currency) }).compactMap { k, some -> Finding? in
            guard let all = harmless(sorted(some, by: \.day)) else { return nil }
            let l = all.filter { BillSubs.harmless.contains($0.kind) && date($0.day) > since }
            guard !k.payee.isEmpty, let newest = l.last else { return nil }
            if l.contains(where: { $0.every == BillSubs.year }) || date(newest.day).days(to: today) > runs { return nil }
            func gaps(_ l: [Charge]) -> [Int] { zip(l, l.dropFirst()).map { date($0.day).days(to: date($1.day)) } }
            func run(_ l: [Charge]) -> [Charge] { guard let e = l.last else { return [] }; return Array(l.suffix(from: (l.lastIndex { $0.cents != e.cents }).map { $0 + 1 } ?? 0)) }
            let now = run(l), old = run(l.dropLast(now.count))
            guard now.count >= 2, old.count >= 2, let was = old.last?.cents, was > 0 else { return nil }
            // Closer together they are two plans, and further apart it is not a month. What a paper says of the month is not enough: a bill for a quarter was read so.
            if gaps(l).contains(where: { $0 < near }) || gaps(old + now).contains(where: { $0 > runs }) { return nil }
            // Back at a price that it had before is no rise.
            if all.contains(where: { $0.cents >= newest.cents && !now.contains($0) }) { return nil }
            let more = newest.cents - was
            if more * 12 < dearer { return nil }
            func month(_ d: String) -> String { let d = date(d); return d.short.split(separator: " ")[1] + (d.year == today.year ? "" : " \(d.year)") }
            func bills(_ n: Int) -> String { "\(n) bills" }
            // The person may have taken a bigger plan or flat, so it says what is paid and not what it costs.
            return Finding(key: "\(price):\(k.payee):\(k.currency):\(newest.cents)", topic: AboutMe.other, text: "You pay \(newest.payee) \(money(more, k.currency)) more a month since \(month(now.first!.day))", counted: Counted(
                line: "\(money(newest.cents, k.currency)) instead of \(money(was, k.currency)). That is \(money(more * 12, k.currency)) a year.", proof: "\(bills(old.count + now.count)) in Your bills",
                groups: [Group(name: "Until \(month(old.last!.day)), \(bills(old.count))", sum: money(was, k.currency)), Group(name: "Since \(month(now.first!.day)), \(bills(now.count))", sum: money(newest.cents, k.currency))],
                from: (old + now).reversed().map { From(day: $0.day, name: $0.payee, sum: money($0.cents, $0.currency), folder: $0.folder, entry: $0.entry) }))
        }.sorted { $0.key < $1.key }
    }

    /// The bills of one provider, oldest first, with the kind that the others have on those without one, or nil when nothing may be said of it. One
    /// that was read as something else is a slip among two harmless ones that came after it or before, as long as the newest is harmless.
    private static func harmless(_ all: [Charge]) -> [Charge]? {
        let known = all.filter { !$0.kind.isEmpty }, fine = known.filter { BillSubs.harmless.contains($0.kind) }, others = known.count - fine.count
        guard let last = known.last, BillSubs.harmless.contains(last.kind), others == 0 || others == 1 && fine.count >= 2 else { return nil }
        guard Set(fine.map(\.kind)).count == 1 else { return all.filter { $0.kind.isEmpty || BillSubs.harmless.contains($0.kind) } }
        return all.map { var c = $0; c.kind = last.kind; return c }
    }

    // MARK: Tickets that cost less when they are booked early

    private struct Ticket { let ride: Ride, from: String, to: String, back: Bool, cents: Int, ahead: Int }

    /// The way that the rides of one mail go, with the changes on it left out. Nil when it is neither one way nor there and back.
    private static func ticket(_ all: [Ride]) -> Ticket? {
        let first = all[0]
        guard let cents = first.cents, cents > 0, real(first.currency) else { return nil }
        var ways: [(Ride, Ride)] = []
        for r in all {
            if let last = ways.last, last.1.day == r.day, plain(last.1.to) == plain(r.from), plain(last.0.from) != plain(r.to) { ways[ways.count - 1] = (last.0, r) } else { ways.append((r, r)) }
        }
        let a = ways[0].0.from, b = ways[0].1.to, back = ways.count == 2 && plain(ways[1].0.from) == plain(b) && plain(ways[1].1.to) == plain(a)
        if ways.count > 1 && !back || plain(a).isEmpty || plain(b).isEmpty || all.contains(where: { $0.type != first.type }) { return nil }
        guard let ahead = FolderCheck.date(first.booked)?.days(to: first.day!), ahead >= 0 else { return nil }
        return Ticket(ride: first, from: a, to: b, back: back, cents: cents, ahead: ahead)
    }
    private static let nouns = ["train": "Trains", "bus": "Buses", "flight": "Flights", "boat": "Boats"]
    /// The ways there and back, in every currency and for every number of people, are one thing to the person. The one with the newest ticket
    /// speaks for them.
    private static func early(_ rides: [Ride], _ recent: Day) -> [Finding] {
        struct Mail: Hashable { let trip: UUID, mail: Int }
        let tickets = grouped(rides.filter { $0.mail != 0 }, by: { Mail(trip: $0.trip, mail: $0.mail) }).compactMap { ticket($0.all) }
        let all = grouped(tickets, by: { t in [t.ride.type, plain(t.from), plain(t.to), t.back ? "back" : "", t.ride.currency, "\(max(1, t.ride.people.count))"] }).compactMap { k, l -> Finding? in
            guard let noun = nouns[k[0]] else { return nil }
            let soon = l.filter { $0.ahead >= early }, late = l.filter { $0.ahead <= late }
            if [soon, late].contains(where: { Set($0.map { $0.ride.day }).count < side }) { return nil }
            // Cheap tickets of one season say that it was a cheap season: the early ones are spread over the year, with late ones among them.
            let a = soon.map { $0.ride.day! }, b = late.map { $0.ride.day! }
            if a.min()!.days(to: a.max()!) < season || max(a.min()!, b.min()!) > min(a.max()!, b.max()!) { return nil }
            let x = mean(soon), y = mean(late)
            if x * 4 > y * 3 { return nil }
            let cur = l[0].ride.currency, used = Array(sorted(soon + late, by: { $0.ride.start }).reversed())
            if used[0].ride.day! < recent { return nil }
            return Finding(key: "\(ticket):\(k[0]):\([k[1], k[2]].sorted().joined(separator: ":"))", topic: "travel", text: "\(noun) to \(l.last!.to)\(l[0].back ? " and back" : "") cost less when you book early", counted: Counted(
                line: "\(money(x, cur)) on average two weeks ahead or more, \(money(y, cur)) in the last three days.", proof: "\(used.count) tickets in your trips",
                groups: [Group(name: "Two weeks ahead or more, \(soon.count) tickets", sum: money(x, cur)), Group(name: "In the last three days, \(late.count) tickets", sum: money(y, cur))],
                from: used.map { From(day: String($0.ride.start.prefix(10)), name: "\($0.from) to \($0.to)", sum: money($0.cents, cur), note: $0.ahead == 0 ? "Booked on the day" : "Booked \($0.ahead) \($0.ahead == 1 ? "day" : "days") ahead", folder: $0.ride.trip, entry: $0.ride.entry) }))
        }
        // The first of two with the same day stays.
        return grouped(all, by: \.key).map { l in l.all.reduce(l.all[0]) { $1.counted.from[0].day > $0.counted.from[0].day ? $1 : $0 } }
    }

    // MARK: When and where trips begin

    /// The places that trips begin at and that are not only where one of them came back from: a trip ends there again, or two lead to different places.
    private static func homes(_ rides: [Ride]) -> Set<String> {
        let ways = grouped(rides, by: \.trip).map { (plain($0.all[0].from), plain($0.all.last!.to)) }
        return Set(ways.filter { a, b in !a.isEmpty && (a == b || ways.contains { $0.0 == a && $0.1 != b }) }.map(\.0))
    }
    /// The ride each trip begins with. A change on the way says nothing about what the person likes, and neither does a folder that has only the way home.
    private static func firsts(_ rides: [Ride], _ homes: Set<String>) -> [Ride] {
        sorted(grouped(rides, by: \.trip).map(\.all).filter { homes.contains(plain($0[0].from)) || !homes.contains(plain($0.last!.to)) }.map { $0[0] }, by: \.start).reversed()
    }

    /// The newest ones have to fit, and not be old, or it says what was and not what is.
    private static func holds(_ l: [Ride], _ recent: Day, _ fits: (Ride) -> Bool) -> Bool { l.prefix(newest).allSatisfy { fits($0) && $0.day! >= recent } }

    private static func trainTime(_ trips: [Ride], _ recent: Day) -> Finding? {
        let l = trips.filter { $0.type == "train" && $0.minute != nil }
        if Set(l.map(\.day)).count < trains { return nil }
        let times = l.compactMap(\.minute).sorted(), spare = l.count > trains
        // A whole hour that all leave after, or all but one. Past noon it is about when work ends.
        let after = ([times[0]] + (spare ? [times[1]] : [])).map { ($0 - 1) / 60 }.first { (8...11).contains($0) }
        let before = ([times.last!] + (spare ? [times[times.count - 2]] : [])).map { $0 / 60 + 1 }.first { (5...9).contains($0) }
        guard let hour = after ?? before else { return nil }
        func fit(_ r: Ride) -> Bool { after != nil ? r.minute! > hour * 60 : r.minute! < hour * 60 }
        if !holds(l, recent, fit) { return nil }
        let words = "\(after != nil ? "after" : "before") \(hour):00", fits = l.count(where: fit)
        return Finding(key: time, topic: "travel", text: "Trains \(words)", counted: Counted(line: fits == l.count ? "The first train of your last \(fits) trips left \(words)." : "The first train of \(fits) of your last \(l.count) trips left \(words).", proof: "Your last \(l.count) trips",
            from: l.map { From(day: String($0.start.prefix(10)), name: "\($0.from) to \($0.to)", note: String(format: "Left at %d:%02d", $0.minute! / 60, $0.minute! % 60), folder: $0.trip, entry: $0.entry) }))
    }

    private static func tripStart(_ trips: [Ride], _ homes: Set<String>, _ recent: Day) -> Finding? {
        let l = trips.filter { ($0.type == "train" || $0.type == "bus") && !plain($0.from).isEmpty }
        guard let most = grouped(l, by: { plain($0.from) }).map(\.all).first(where: { $0.count >= starts && $0.count * 4 >= l.count * 3 }), homes.contains(plain(most[0].from)), holds(l, recent, { plain($0.from) == plain(most[0].from) }) else { return nil }
        return Finding(key: start, topic: "travel", text: "Trips start at \(most[0].from)", counted: Counted(line: most.count == l.count ? "Your last \(l.count) trips all began there." : "\(most.count) of your last \(l.count) trips began there.", proof: "Your last \(l.count) trips",
            from: l.map { From(day: String($0.start.prefix(10)), name: "\($0.from) to \($0.to)", folder: $0.trip, entry: $0.entry) }))
    }

    // MARK: What of it becomes a thing

    /// What the person said of it already: each of these stands in a thing of theirs, kept or turned down.
    private static func told(_ f: Finding, _ rows: [AboutThing]) -> Bool {
        func place(_ s: String) -> String { NSRegularExpression.escapedPattern(for: s) }
        let t = switch f.kind {
        case time: [#"\b(trains?|zug|züge|bahn)\b"#, #"\b(early|late|mornings?|before|after|früh|spät|morgens?|vor|nach)\b|\d:\d\d"#]
        case start: [place(String(f.text.dropFirst("Trips start at ".count)))]
        case ticket: [f.text.range(of: " to ").map { from in let s = f.text[from.upperBound...]; let t = s.range(of: " cost less").map { String(s[..<$0.lowerBound]) } ?? String(s); return place(t.hasSuffix(" and back") ? String(t.dropLast(9)) : t) } ?? "", #"\b(early|ahead|früh|voraus)\b"#]
        default: [String]()
        }
        return !t.isEmpty && rows.contains { m in !m.found && t.allSatisfy { m.text.range(of: $0, options: [.regularExpression, .caseInsensitive]) != nil } }
    }

    /// What changes among the things of the person: things with new numbers, things that hold no more, and at most one new thing.
    struct Next { var update: [AboutThing] = [], drop: [AboutThing] = [], add: AboutThing? }

    /// A new one comes only when the last was answered or is a week old, and at most three in a week. What the person turned down, changed or
    /// wrote over keeps its `key`, so it does not come again, and after two of a kind turned down that kind brings nothing new. Prices do:
    /// each rise is one of its own. What counts always stays as the person set it, with its day when it holds no more. `gone` is when things were deleted.
    static func next(_ found: [Finding], _ rows: [AboutThing], gone: [String: Date], now: Date) -> Next {
        let by = Dictionary(found.map { ($0.key, $0) }, uniquingKeysWith: { a, _ in a }), live = rows.filter { $0.found && !$0.never }
        var n = Next()
        n.update = live.compactMap { m in by[m.key].flatMap { f in var new = m; new.text = f.text; new.counted = f.counted.text; return new == m ? nil : new } } + live.filter { by[$0.key] == nil && $0.pinned }.compactMap { m in let new = ended(m); return new == m ? nil : new }
        n.drop = live.filter { by[$0.key] == nil && !$0.pinned }
        let left = live.filter { m in !n.drop.contains { $0.id == m.id } }
        let shut = Set(Dictionary(grouping: rows.filter { $0.never && !$0.key.isEmpty }) { kind($0.key) }.filter { k, l in k != price && l.count >= 2 && !left.contains { kind($0.key) == k } }.keys)
        let lately = rows.count { $0.found && now.timeIntervalSince($0.created) < week } + gone.values.count { now.timeIntervalSince($0) < week }
        if lately >= inAWeek || left.contains(where: { $0.fresh && now.timeIntervalSince($0.created) < week }) { return n }
        let taken = Set(rows.map(\.key))
        guard let f = found.first(where: { !taken.contains($0.key) && !shut.contains($0.kind) && !told($0, rows) }) else { return n }
        n.add = AboutThing(text: f.text, learned: false, topic: f.topic, created: now, key: f.key, counted: f.counted.text, fresh: true, found: true)
        return n
    }

    /// `m` with the last day that it was counted from.
    static func ended(_ m: AboutThing) -> AboutThing {
        guard var c = counted(m), c.until.isEmpty else { return m }
        var m = m
        c.until = c.from.map(\.day).max() ?? Day(m.created, .current).iso; m.counted = c.text
        return m
    }

    /// The one on top of the page: the newest that waits for an answer, for two weeks. After that it is a row like any other.
    static func top(_ all: [AboutThing], now: Date) -> AboutThing? {
        all.filter { $0.fresh && $0.found && !$0.never && !$0.pinned && now.timeIntervalSince($0.created) < newFor }.max { $0.created < $1.created }
    }

    /// What goes into a backup. One that is not locked has no trips and no bills, so it has no list of tickets or bills: only what counts
    /// always, with its day, and the words of what was turned down. Folders have other numbers on another phone, so the way to them is found again there.
    static func carried(_ all: [AboutThing], locked: Bool) -> [AboutThing] {
        (locked ? all : all.filter { !$0.found || $0.never || $0.pinned }).map { m in
            var m = m
            m.counted = locked ? counted(m).map { c in var c = c; c.from = c.from.map { From(day: $0.day, name: $0.name, sum: $0.sum, note: $0.note) }; return c.text } ?? "" : m.never ? "" : counted(ended(m)).map { Counted(line: $0.line, proof: $0.proof, until: $0.until).text } ?? ""
            return m
        }
    }

    /// Under the list of what was counted.
    static func note(_ key: String) -> String {
        switch kind(key) {
        case price: "Counted on this phone from Your bills."
        case ticket: "Counted on this phone from the tickets in your trips. An average of what you paid, not a promise for the next one."
        default: "Counted on this phone from the first ticket of each trip."
        }
    }
}
