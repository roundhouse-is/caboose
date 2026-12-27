import Foundation

struct FolderNext: Codable, Equatable {
    let yours: Bool
    let due: String?
}

/// One folder as the shelf and the folders page see it.
struct ShelfFolder: Codable, Equatable, Identifiable {
    let id: String
    let name: String
    let state: String
    let locked: Bool
    let order: Bool
    let next: FolderNext?
    let activity: Int64
    let newMails: Int
    let newMailAt: Int64
    let stepAt: Int64
    let lastMail: String?
    let busy: Bool
    let stopped: Bool
    var changed: String? = nil
    var kind: String? = nil
    var tripFrom: String? = nil
    var tripTo: String? = nil
    var orders: Int? = nil
    var mails: Int? = nil
    var tripClosed: Bool? = nil
    var refunded: Bool? = nil
    var closedOn: String? = nil
    var todayCount: Int? = nil
    /// What the folder says of itself, in place of its turn, mail and last change.
    var line: String? = nil
    var thingsToday: Int { todayCount ?? 0 }
}

struct FolderHome: Equatable {
    let rows: [ShelfFolder]
    let allFolders: Int
    let moreNeed: Int
    var closed: Int = 0
    var countLine: String = ""
}

struct FolderGroup: Equatable {
    let key: String
    let title: String
    let rows: [ShelfFolder]
}

/// Which folders show on Chats and how the Folders page groups them. The same rule on both phones.
enum FolderShelfRules {
    /// All that a locked folder says of what is in it, however much that is.
    nonisolated static let oneToday = "1 thing today", oneTomorrow = "1 thing tomorrow", oneLater = "1 thing later"

    private static func open(_ f: ShelfFolder) -> Bool { f.state != "closed" && !f.order }

    private static func day(_ s: String) -> (Int, Int, Int)? {
        let p = s.split(separator: "-").compactMap { Int($0) }
        return p.count == 3 ? (p[0], p[1], p[2]) : nil
    }
    private static func before(_ a: String, _ b: String) -> Bool {
        guard let x = day(a), let y = day(b) else { return false }
        return (x.0, x.1, x.2) < (y.0, y.1, y.2)
    }

    /// 0 for a folder with something today, 1..6 for a folder that needs the person, nil for one that does not.
    static func rank(_ f: ShelfFolder, today: String) -> Int? {
        guard open(f) else { return nil }
        if f.thingsToday > 0 { return 0 }
        if f.locked { return nil }
        if let n = f.next {
            let due = n.due
            let passed = due.map { before($0, today) } ?? false
            if n.yours {
                if due != nil { return passed ? 1 : 2 }
                return 3
            }
            if !n.yours, due != nil, passed { return 4 }
        }
        if f.newMails > 0 { return 5 }
        if f.stopped && !f.busy { return 6 }
        return nil
    }

    private static func needsOrder(_ a: ShelfFolder, _ b: ShelfFolder, today: String) -> Bool {
        let ra = rank(a, today: today) ?? 99, rb = rank(b, today: today) ?? 99
        if ra != rb { return ra < rb }
        if ra == 1 || ra == 2 || ra == 4 {
            let x = a.next?.due ?? "", y = b.next?.due ?? ""
            if x != y { return x < y }
        } else if ra == 3 {
            if a.stepAt != b.stepAt { return a.stepAt < b.stepAt }
        } else if ra == 5 {
            if a.newMailAt != b.newMailAt { return a.newMailAt > b.newMailAt }
        } else if a.activity != b.activity {
            return a.activity > b.activity
        }
        return a.id < b.id
    }
    private static func newest(_ a: ShelfFolder, _ b: ShelfFolder) -> Bool {
        a.activity != b.activity ? a.activity > b.activity : a.id < b.id
    }

    static func home(_ folders: [ShelfFolder], today: String, big: Bool, inTurn: Set<String> = []) -> FolderHome {
        let usable = folders.filter { !$0.order }
        let opens = usable.filter { open($0) }
        let closed = usable.filter { $0.state == "closed" }
        let needs = opens.filter { rank($0, today: today) != nil }.sorted { needsOrder($0, $1, today: today) }
        let rest = opens.filter { rank($0, today: today) == nil }.sorted(by: newest)
        let ordered = needs + rest
        let cap = big ? 2 : 3
        let selected = (opens.count <= cap + 1 && closed.isEmpty) ? ordered : Array(ordered.prefix(cap))
        let drawn = selected.filter { !inTurn.contains($0.id) }
        let total = usable.count
        let all = total > drawn.count ? total : 0
        let more = opens.filter { o in rank(o, today: today) != nil && !selected.contains { $0.id == o.id } && !inTurn.contains(o.id) }.count
        let closedCount = closed.count
        var count = ""
        if all > 0 {
            var parts = ["\(total)"]
            if more > 0 { parts.append("\(more) need\(more == 1 ? "s" : "") you") }
            if closedCount > 0 { parts.append("\(closedCount) closed") }
            count = parts.joined(separator: ", ")
        }
        return FolderHome(rows: drawn, allFolders: all, moreNeed: more, closed: closedCount, countLine: count)
    }

    static func page(_ folders: [ShelfFolder], today: String) -> [FolderGroup] {
        let usable = folders.filter { !$0.order }
        let opens = usable.filter { open($0) }
        let needs = opens.filter { rank($0, today: today) != nil }.sorted { needsOrder($0, $1, today: today) }
        let rest = opens.filter { rank($0, today: today) == nil }.sorted(by: newest)
        let closed = usable.filter { $0.state == "closed" }.sorted(by: newest)
        var out: [FolderGroup] = []
        if !needs.isEmpty { out.append(FolderGroup(key: "needs", title: "Needs you \u{00B7} \(needs.count)", rows: needs)) }
        if !rest.isEmpty { out.append(FolderGroup(key: "open", title: "Open \u{00B7} \(rest.count)", rows: rest)) }
        if !closed.isEmpty { out.append(FolderGroup(key: "closed", title: "Closed \u{00B7} \(closed.count)", rows: closed)) }
        return out
    }

    private static func date(_ s: String) -> Date? {
        guard let (y, m, d) = day(s) else { return nil }
        var c = DateComponents(); c.year = y; c.month = m; c.day = d; c.timeZone = TimeZone(identifier: "UTC")
        var g = Calendar(identifier: .gregorian); g.timeZone = TimeZone(identifier: "UTC")!
        return g.date(from: c)
    }
    private static func label(_ s: String, today: String, short: Bool, weekday: Bool) -> String {
        guard let d = date(s), let now = day(today) else { return s }
        let f = DateFormatter(); f.locale = Locale(identifier: "en_GB"); f.timeZone = TimeZone(identifier: "UTC")
        let own = day(s) ?? (0, 0, 0)
        let year = own.0 != now.0 ? " yyyy" : ""
        f.dateFormat = (weekday ? (short ? "EEE d MMM" : "EEEE d MMMM") : (short ? "d MMM" : "d MMMM")) + year
        return f.string(from: d)
    }

    private static let weekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]

    private static func mailDay(_ d: Day, _ now: Day, _ short: Bool) -> String {
        let off = d.days(to: now)
        if off == 0 { return "today" }
        if (1...6).contains(off) { return "on " + weekdays[d.weekday - 1] }
        return "on " + label(d.iso, today: now.iso, short: short, weekday: false)
    }

    private static func changedDay(_ d: Day, _ now: Day, _ short: Bool) -> String {
        let off = d.days(to: now)
        if off <= 0 { return "today" }
        if off == 1 { return "yesterday" }
        if off < 7 { return "\(off) days ago" }
        return "on " + label(d.iso, today: now.iso, short: short, weekday: false)
    }

    private static func span(_ a: Day, _ b: Day, _ now: Day) -> String {
        func one(_ x: Day) -> String { "\(x.day) \(months[x.month - 1])" }
        let year = b.year != now.year ? " \(b.year)" : ""
        if a == b { return one(a) + year }
        if a.year == b.year && a.month == b.month { return "\(a.day) to \(one(b))\(year)" }
        return "\(one(a)) to \(one(b))\(year)"
    }

    private static func kindLine(_ f: ShelfFolder, _ now: Day) -> String {
        switch (f.kind ?? "").lowercased() {
        case "trip":
            guard let a = f.tripFrom.flatMap({ Day($0) }) else { return "Trip" }
            let b = f.tripTo.flatMap({ Day($0) }) ?? a
            return "Trip, " + span(a, b, now)
        case "shopping":
            let n = f.orders ?? 0
            return n > 0 ? "Your shopping, \(n) order\(n == 1 ? "" : "s")" : "Your shopping"
        case "health":
            return "Your health"
        case "bills":
            return "Your bills"
        default:
            let n = f.mails ?? 0
            return n > 0 ? "Folder, \(n) mail\(n == 1 ? "" : "s")" : "No mail yet"
        }
    }

    private static func shortDay(_ d: Day, _ now: Day) -> String {
        let year = d.year != now.year ? " \(d.year)" : ""
        return "\(d.day) \(months[d.month - 1])\(year)"
    }

    private static func closedLine(_ f: ShelfFolder, _ now: Day) -> String {
        if f.tripClosed == true { return "Closed after the trip" }
        if f.refunded == true { return "Closed, refund received" }
        if let cd = f.closedOn.flatMap({ $0.isBlank ? nil : Day($0) }) { return "Closed " + shortDay(cd, now) }
        if let lm = f.lastMail.flatMap({ $0.isBlank ? nil : Day($0) }) { return "Closed, last mail " + shortDay(lm, now) }
        if let ch = f.changed.flatMap({ $0.isBlank ? nil : Day($0) }) { return "Closed, changed " + shortDay(ch, now) }
        return "Closed"
    }

    /// How many things of a folder fall on `today`: bookings that begin, arrive, are given back or left on it, each once, appointments,
    /// deliveries, asks and deadlines, never a step.
    static func todayCount(_ s: FolderState, _ today: Day) -> Int {
        let current = s.timeline.filter { !$0.gone && $0.replaced == nil }
        // The bookings as all their mails tell them. One without a place is not in the trip, and still counts.
        let folded = Dictionary((FolderTrip.of(s, .current, least: 1)?.stops ?? []).map { ($0.entry.id, $0.leg) }, uniquingKeysWith: { a, _ in a })
        func time(_ e: FolderEntry) -> String? { FolderCheck.time(e.value).map { "\($0.hour):\($0.minute)" } }
        var plans: [(FolderEntry, Leg, Day)] = []
        for e in current where e.kind == .plan {
            guard let l = folded[e.id] ?? s.leg(e), !l.cancelled, let start = FolderCheck.date(e.value) else { continue }
            let ends = (l.moves || l.type == Leg.stay || l.type == Leg.car) && FolderCheck.date(l.end) == today
            // What the person closed is no thing of today any more.
            guard start == today && l.part != Leg.partEnd && !closed(s, e, l, false, start) || ends && !closed(s, e, l, true, today) else { continue }
            if !plans.contains(where: { p, pl, day in BookingTerms.oneVisit(p, e) || !BookingTerms.apart(p, e) && BookingTerms.sameMoment(pl, day, time(p), p.words, l, start, time(e), e.words) }) { plans.append((e, l, start)) }
        }
        let others = current.filter { e in
            switch e.kind {
            case .appointment, .expect, .act, .deadline, .event:
                return (FolderCheck.date(e.value) ?? FolderCheck.date(e.due)) == today
            default: return false
            }
        }.count
        return plans.count + others
    }
    private static func closed(_ s: FolderState, _ e: FolderEntry, _ l: Leg, _ ends: Bool, _ day: Day) -> Bool {
        if s.closings.isEmpty || ends && l.moves { return false }
        let time = FolderCheck.time(ends ? l.end : e.value).map(Leg.clock), ids = s.chain(e).map(\.id)
        return s.closings.contains { $0.holds(ends ? "end" : l.moves ? "departure" : "start", l, day, time, e.words, ids) }
    }

    /// Where a folder stands, in one line. The year is left out in the current year and the day short at the largest text.
    static func stands(_ f: ShelfFolder, today: String, short: Bool) -> String {
        if f.locked { return f.thingsToday > 0 ? oneToday : "" }
        if f.state != "closed" && f.thingsToday > 0 { return f.thingsToday == 1 ? oneToday : "\(f.thingsToday) things today" }
        let now = Day(today) ?? Day(.now, .current)
        if f.state == "closed" { return closedLine(f, now) }
        if let l = f.line, !l.isEmpty { return l }
        if let n = f.next {
            let whose = n.yours ? "Your turn" : "Their turn"
            if let due = n.due {
                let passed = before(due, today)
                return whose + (passed ? ", was due " : ", by ") + label(due, today: today, short: short, weekday: true)
            }
            return whose
        }
        let lm = f.lastMail.flatMap { $0.isBlank ? nil : Day($0) }
        let ch = f.changed.flatMap { $0.isBlank ? nil : Day($0) }
        if let lm, ch == nil || !(ch! > lm) { return "Mail " + mailDay(lm, now, short) }
        if let ch { return "Changed " + changedDay(ch, now, short) }
        return kindLine(f, now)
    }
}
