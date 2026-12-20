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
}

struct FolderHome: Equatable {
    let rows: [ShelfFolder]
    let allFolders: Int
    let moreNeed: Int
}

struct FolderGroup: Equatable {
    let key: String
    let title: String
    let rows: [ShelfFolder]
}

/// Which folders show on Chats and how the Folders page groups them. The same rule on both phones.
enum FolderShelfRules {
    private static func open(_ f: ShelfFolder) -> Bool { f.state != "closed" && !f.order }

    private static func day(_ s: String) -> (Int, Int, Int)? {
        let p = s.split(separator: "-").compactMap { Int($0) }
        return p.count == 3 ? (p[0], p[1], p[2]) : nil
    }
    private static func before(_ a: String, _ b: String) -> Bool {
        guard let x = day(a), let y = day(b) else { return false }
        return (x.0, x.1, x.2) < (y.0, y.1, y.2)
    }

    /// 1..6 for a folder that needs the person, nil for one that does not.
    static func rank(_ f: ShelfFolder, today: String) -> Int? {
        guard open(f), !f.locked else { return nil }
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
        return FolderHome(rows: drawn, allFolders: all, moreNeed: more)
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
        f.dateFormat = (weekday ? (short ? "EEE d MMM" : "EEEE d MMMM") : "d MMMM") + year
        return f.string(from: d)
    }

    /// Where a folder stands, in one line. The year is left out in the current year and the day short at the largest text.
    static func stands(_ f: ShelfFolder, today: String, short: Bool) -> String {
        if f.locked { return "" }
        if f.state == "closed" { return "Closed folder" }
        if let n = f.next {
            let whose = n.yours ? "Your turn" : "Their turn"
            if let due = n.due {
                let passed = before(due, today)
                return whose + (passed ? ", was due " : ", by ") + label(due, today: today, short: short, weekday: true)
            }
            return whose
        }
        if let lm = f.lastMail, !lm.isEmpty { return "Last mail " + label(lm, today: today, short: false, weekday: false) }
        return ""
    }
}
