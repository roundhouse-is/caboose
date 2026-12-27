import Foundation

/// The one list by day: what is booked and what the person has to do. Chats, the Timetable, the widget and Live read it, so the first thing is
/// the same everywhere. It adds the bookings to `ActionBoard` and takes no step out. Pure. The Android app has the same rules, and both read
/// daylist.json.
nonisolated enum DayList {
    /// The groups in their order. `wrong`: cancelled, and something else can still be had.
    enum Part: String, CaseIterable, Sendable {
        case wrong, now, today, earlier, ok, overdue, tomorrow, later
        var title: String {
            switch self {
            case .wrong: "Cancelled"
            case .now, .today: "Today"
            case .earlier: "Earlier today"
            case .ok: ActionGroup.ok.title
            case .overdue: ActionGroup.overdue.title
            case .tomorrow: "Tomorrow"
            case .later: "Later"
            }
        }
    }
    /// A step in `row`, or a booking in `one`. `then`: the other trains of the same booking, which stand under it. `shut`: neither, but the name
    /// of the locked health folder whose steps it stands for, and `day` and `part` when, see `DayList.shut`.
    struct Item: Identifiable, Sendable {
        var row: ActionRow?, one: Ahead.One?, then: [Ahead.One] = [], shut = "", day: Day?, part = Part.today
        var id: String {
            if !shut.isEmpty { return part == .today ? "shut:\(shut)" : "shut:\(part.rawValue):\(shut)" }
            if let row { return "row:\(row.id)" }
            guard let one else { return "" }
            return "\(one.card.cancelled ? "lost" : "one"):\(one.folder?.uuidString ?? ""):\(one.card.entryId):\(one.card.role)"
        }
        /// What the line of `shut` says: neither what it is nor how much.
        var words: String { part == .tomorrow ? FolderShelfRules.oneTomorrow : part == .later ? FolderShelfRules.oneLater : FolderShelfRules.oneToday }
    }
    struct Section: Identifiable, Sendable {
        let part: Part, items: [Item]
        var id: String { part.rawValue }
    }
    /// `hero`: the id of the booking that is drawn as a card, the next one of today, or in the evening that of tomorrow.
    /// `eve`: the ids of the bookings of tomorrow that have come up, from 18:00 on.
    struct Board: Sendable {
        var sections: [Section] = [], count = 0, overdue = 0, hero = "", eve: Set<String> = []
        var items: [Item] { sections.flatMap(\.items) }
        var card: Item? { items.first { $0.id == hero } }
        func of(_ parts: Part...) -> [Item] { sections.filter { parts.contains($0.part) }.flatMap(\.items) }
        /// Nothing but what can wait.
        var quiet: Bool { sections.allSatisfy { $0.part == .later || $0.part == .earlier } }
    }

    /// Until when a booking that has begun is on top: its end, or the notice of a later one of `all`. A train whose mail names no arrival has no
    /// end before midnight, and nobody says that a car is picked up. One that is closed or over counts too, so nothing comes back on top.
    private static func until(_ o: Ahead.One, _ all: [Ahead.One]) -> Date {
        guard o.card.timed, let next = all.filter({ $0.card.timed && $0.card.at > o.card.at }).map(\.alert).min() else { return o.card.past }
        return min(o.card.past, max(next, o.card.at))
    }

    static func build(_ board: ActionBoard, _ booked: [Ahead.One], lost: [Ahead.One], _ now: Date, _ zone: TimeZone) -> Board {
        let today = Day(now, zone)
        var parts: [Part: [Item]] = [:]
        parts[.wrong] = lost.sorted { $0.card.at < $1.card.at }.map { Item(one: $0) }
        let letters = Set(board.rows.filter { $0.kind == .letterStep }.compactMap(\.input.dueDay))
        // The card of a letter has the same appointment as a step with its own button, and one line is enough.
        var seen = Set<String>()
        let open = booked.filter { !$0.card.closed && !($0.covered && letters.contains(day($0, zone))) }.filter { seen.insert("\($0.key)|\($0.card.title)").inserted }
        let sorted = inTime(open, zone), gone = sorted.filter { until($0, booked) <= now }
        // What gave way waits behind the rest of its day.
        let behind = gone.filter { $0.card.past > now }.map { Item(one: $0) }
        for i in gone.filter({ $0.card.past <= now }).map({ Item(one: $0) }) + fold(sorted.filter { until($0, booked) > now }, zone) {
            guard let o = i.one else { continue }
            let d = day(o, zone)
            if o.card.past <= now { if d == today, !o.card.closing.isEmpty { parts[.earlier, default: []].append(i) } }
            else if o.card.timed, o.alert <= now { parts[.now, default: []].append(i) }
            else { parts[d <= today ? .today : d == today.plus(days: 1) ? .tomorrow : .later, default: []].append(i) }
        }
        for s in board.sections {
            let p: Part = switch s.group {
            case .ok: .ok
            case .overdue: .overdue
            case .today: .today
            case .tomorrow: .tomorrow
            case .later, .noday, .look: .later
            }
            parts[p, default: []] += s.rows.map { Item(row: $0) }
        }
        let sections = Part.allCases.compactMap { p -> Section? in
            var l = parts[p] ?? []
            if [.today, .tomorrow, .later].contains(p) { l = byTime(l, zone) }
            if p == .today { l += behind }
            return l.isEmpty ? nil : Section(part: p, items: l)
        }
        func up(_ p: Part) -> [Item] { sections.filter { $0.part == p }.flatMap(\.items).filter { i in i.one.map { $0.card.comes(zone) <= now } == true && !behind.contains { $0.id == i.id } } }
        // A parcel on its last day stands before a booking whose time to go has not come yet.
        let parcel = sections.first { $0.part == .today }?.items.first { if case .pickup(_, true, _) = $0.row?.input.target { true } else { false } }
        let eve = up(.tomorrow), hero = up(.now).first ?? parcel ?? (up(.today) + eve).first
        return Board(sections: sections, count: board.count, overdue: board.overdueCount, hero: hero?.id ?? "", eve: Set(eve.map(\.id)))
    }

    /// The first `most` for Chats: what is of today, waits or is late, and in the evening what is up for tomorrow. The next booking always
    /// has a place, the last one if it comes after.
    static func near(_ b: Board, most: Int = 3) -> [Item] {
        var all = b.of(.wrong, .now, .today, .ok, .overdue) + b.of(.tomorrow).filter { b.eve.contains($0.id) }
        // A parcel on its last day is the only card that is no booking, and it stands first.
        if let c = b.card, c.row != nil { all = [c] + all.filter { $0.id != c.id } }
        guard let next = b.card.flatMap({ $0.one == nil ? nil : $0 }) ?? all.first(where: { $0.one?.card.cancelled == false }), !all.prefix(most).contains(where: { $0.id == next.id }) else { return Array(all.prefix(most)) }
        return all.prefix(most - 1) + [next]
    }
    /// Whether `i` is something to do in a health folder or a chat on one. A question of such a chat hides its own words.
    static func covered(_ i: Item) -> Bool { i.row.map { $0.kind != .approval && !$0.input.health.isEmpty } ?? false }

    /// `b` as Chats and the Timetable show it while the lock is shut. All that is to do today or late in one health folder is one line in the
    /// place of the first, which says neither what nor how much. So is what is of tomorrow, and what comes later. The counts stay.
    static func shut(_ b: Board) -> Board {
        var seen = Set<String>(), out = b
        out.sections = b.sections.compactMap { s in
            let part = s.part == .overdue ? .today : s.part
            let l = s.items.compactMap { i -> Item? in
                guard covered(i), let r = i.row?.input else { return i }
                let one = Item(shut: r.health, day: r.dueDay, part: part)
                return seen.insert(one.id).inserted ? one : nil
            }
            return l.isEmpty ? nil : Section(part: s.part, items: l)
        }
        return out
    }

    /// The word above `near`. In the evening the card says itself that it is of tomorrow.
    static func head(_ b: Board, _ near: [Item]) -> String { let eve = Set(b.of(.tomorrow).map(\.id)); return near.allSatisfy { eve.contains($0.id) } ? "Next" : "Today" }

    /// By day, what has no time after what has one, and by time.
    private static func inTime(_ all: [Ahead.One], _ zone: TimeZone) -> [Ahead.One] {
        all.enumerated().sorted { a, b in
            let x = (day(a.element, zone), a.element.card.timed ? 0 : 1, a.element.card.at), y = (day(b.element, zone), b.element.card.timed ? 0 : 1, b.element.card.at)
            return x == y ? a.offset < b.offset : x < y
        }.map(\.element)
    }
    private static func byTime(_ l: [Item], _ zone: TimeZone) -> [Item] {
        l.enumerated().map { (i: $0.offset, x: $0.element, day: on($0.element, zone), time: time($0.element, zone) ?? 1_440) }.sorted { a, b in
            if a.day != b.day { return a.day.map { d in b.day.map { d < $0 } ?? true } ?? false }
            return (a.time, a.i) < (b.time, b.i)
        }.map(\.x)
    }
    private static func day(_ o: Ahead.One, _ zone: TimeZone) -> Day { o.card.timed ? Day(o.card.at, zone) : o.card.day }
    private static func on(_ i: Item, _ zone: TimeZone) -> Day? { i.one.map { day($0, zone) } ?? i.day ?? i.row.flatMap { $0.group == .look ? nil : $0.input.dueDay } }
    private static func time(_ i: Item, _ zone: TimeZone) -> Int? {
        guard let o = i.one else { return i.row?.input.dueMinute }
        return o.card.timed ? Int(o.card.at.timeIntervalSince(Moment(Day(o.card.at, zone), 0).date(zone)) / 60) : nil
    }

    /// The trains of one booking on one day are one line.
    private static func fold(_ all: [Ahead.One], _ zone: TimeZone) -> [Item] {
        var out: [Item] = []
        for o in all {
            let c = o.card
            let with = !Leg.ways.contains(c.legType) || c.booking.isBlank ? nil : out.lastIndex { i in
                guard let f = i.one else { return false }
                return f.folder == o.folder && f.card.legType == c.legType && f.card.booking == c.booking && day(f, zone) == day(o, zone)
            }
            if let with { out[with].then.append(o) } else { out.append(Item(one: o)) }
        }
        return out
    }

    /// `new` in the order of `was`, so that nothing moves under a finger while the screen is looked at. What is gone goes, and what is new
    /// comes in at its place, and so does a mail that the person looked at and called real. Coming back to the screen starts anew.
    static func hold(_ was: Board?, _ new: Board) -> Board {
        guard let was else { return new }
        var old: [String: (part: Part, at: Int)] = [:]
        let sure = Set(new.items.filter { $0.row.map { $0.group != .look } ?? false }.map(\.id))
        for s in was.sections { for i in s.items where i.row?.group != .look || !sure.contains(i.id) { old[i.id] = (s.part, old.count) } }
        var parts: [Part: [Item]] = [:]
        for s in new.sections { for i in s.items { parts[old[i.id]?.part ?? s.part, default: []].append(i) } }
        let sections = Part.allCases.compactMap { p -> Section? in
            guard let l = parts[p] else { return nil }
            var out = l.filter { old[$0.id] != nil }.sorted { old[$0.id]!.at < old[$1.id]!.at }
            for (n, x) in l.enumerated() where old[x.id] == nil {
                let next = l.dropFirst(n + 1).first { old[$0.id] != nil }
                out.insert(x, at: next.flatMap { n in out.firstIndex { $0.id == n.id } } ?? out.count)
            }
            return Section(part: p, items: out)
        }
        var b = new
        b.sections = sections
        // The card stays the card until it is gone.
        if !was.hero.isEmpty, sections.contains(where: { s in s.part != .earlier && s.items.contains { $0.id == was.hero } }) { b.hero = was.hero }
        return b
    }

    // MARK: The words

    /// What the line of a booking says. Your health says only that there is an appointment.
    static func title(_ o: Ahead.One) -> String { o.hidden ? o.card.cancelled ? "A cancelled appointment" : "An appointment" : o.card.title }

    /// "4. Next: Sat, Return the car. 2 without a day" for the row that holds what comes later.
    static func later(_ items: [Item], _ now: Date, _ zone: TimeZone) -> String {
        guard let first = items.first(where: { on($0, zone) != nil }), let d = on(first, zone) else { return "\(items.count) without a day" }
        let short = TripFrame.short(d), name = Day(now, zone).days(to: d) < 7 ? String(short.prefix { $0 != " " }) : short
        let none = items.count { on($0, zone) == nil }
        return "\(items.count). Next: \(name), \(first.one.map(title) ?? first.row?.title ?? first.shut)" + (none == 0 ? "" : ". \(none) without a day")
    }

    /// "in 43 min", "in 3 h", or "now".
    static func until(_ at: Date, _ now: Date) -> String {
        let m = Int(at.timeIntervalSince(now) / 60)
        if m < 1 { return "now" }
        if m < 60 { return "in \(m) min" }
        if m < 1_440 { return "in \(m / 60) h" + (m % 60 == 0 || m >= 180 ? "" : " \(m % 60) min") }
        return "in \(m / 1_440) days"
    }

    /// What the home screen says one after the other, so that it goes on by itself: each booking from when it is the card until it is past or
    /// gives way, with its day in the words before midnight. Such as "11:30 Pick-up" or "Tomorrow 06:00 Flight", never a name, a place or a number.
    static func glances(_ all: [Ahead.One], _ now: Date, _ zone: TimeZone) -> [TurnBadge.Next] {
        Array(inTime(all.filter { !$0.card.closed && !$0.card.cancelled }, zone).flatMap { o -> [TurnBadge.Next] in
            let day = day(o, zone), midnight = Moment(day, 0).date(zone), from = max(min(o.card.comes(zone), o.alert), Moment(day.plus(days: -1), 0).date(zone)), end = until(o, all)
            let words = [o.card.time ?? o.card.times.first ?? "", kind(o)].filter { !$0.isEmpty }.joined(separator: " ")
            return [.init(words: "Tomorrow " + words, from: from, until: min(midnight, end), go: o.alert), .init(words: words, from: max(from, midnight), until: end, go: o.alert)].filter { $0.from < $0.until && now < $0.until }
        }.prefix(12))
    }
    /// The same with the `parcels` of today: one of them stands before a booking whose time to go has not come. The widget needs no rule for it.
    static func glances(_ all: [TurnBadge.Next], parcels: [TurnBadge.Next], _ now: Date) -> [TurnBadge.Next] {
        guard !parcels.isEmpty else { return all }
        let times = Set((all + parcels).flatMap { [$0.from, $0.until, $0.go].compactMap(\.self) }.filter { $0 > now } + [now]).sorted()
        var out: [TurnBadge.Next] = []
        for (a, z) in zip(times, times.dropFirst()) {
            func at(_ l: [TurnBadge.Next]) -> TurnBadge.Next? { l.first { $0.from <= a && a < $0.until } }
            let b = at(all), p = at(parcels), won = b.map { ($0.go ?? $0.from) <= a } == true ? b : p ?? b
            guard let won else { continue }
            if let l = out.last, l.words == won.words, l.until == a { out[out.count - 1] = .init(words: l.words, from: l.from, until: z) } else { out.append(.init(words: won.words, from: a, until: z)) }
        }
        return Array(out.prefix(12))
    }
    private static func kind(_ o: Ahead.One) -> String {
        if o.hidden { return "Appointment" }
        let end = o.card.role == "end"
        return switch o.card.legType {
        case Leg.car: o.card.asks ? "Rental car" : end ? "Return" : "Pick-up"
        case Leg.stay: end ? "Check-out" : "Check-in"
        case _ where o.card.boarding: "Boarding"
        case Leg.flight: "Flight"
        case Leg.train: "Train"
        case Leg.bus: "Bus"
        case Leg.boat: "Boat"
        case Leg.table: "Table"
        case Leg.event: "Event"
        default: "Appointment"
        }
    }

    /// The list for a chat. `health`: something of a folder about health is in it.
    struct Said: Sendable { var text = "", health = false }
    static let order = "The person's list by day in the app, first thing first:"
    /// The list for the answer to "what is next", in its order, one line for each, also for what the display hides. At most `most` lines.
    static func lines(_ b: Board, _ zone: TimeZone, most: Int = 12) -> [String] {
        let all = b.sections.filter { $0.part != .earlier }.flatMap { s in s.items.map { i -> String in
            let group = s.part == .now ? "Now" : s.part.title
            guard let o = i.one else { return "- \(group): " + [i.row?.title ?? "", i.row?.whenText ?? "", i.row?.kind == .pickup ? i.row?.fromText ?? "" : ""].filter { !$0.isEmpty }.joined(separator: ", ") }
            return "- \(group): " + [s.part == .later || s.part == .wrong ? TripFrame.short(day(o, zone)) : "", o.card.clock, o.card.title].filter { !$0.isEmpty }.joined(separator: " ")
        } }
        return Array(all.prefix(most))
    }
}
