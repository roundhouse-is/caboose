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
    var newMails: Int
    let newMailAt: Int64
    let stepAt: Int64
    let lastMail: String?
    let busy: Bool
    var stop: FolderStop? = nil
    /// When a look at every mailbox last went through. Nil for a folder that only asks some of them.
    var lookedAt: Int64? = nil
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

/// A mailbox that wants a sign-in, by its name on the screen.
nonisolated struct FolderBox: Codable, Hashable, Sendable { let id: String, name: String }

/// What a mailbox or the server wants of the person. It is said once above the folders that wait for it. `box` is the mailbox to sign in to.
struct FolderFault: Codable, Hashable { let words: String, action: String; var box = "" }

struct FolderHome: Equatable {
    let rows: [ShelfFolder]
    let allFolders: Int
    let moreNeed: Int
    var closed: Int = 0
    var countLine: String = ""
    var moreNew = 0
    /// Without the closed ones, for a line that has no room for all.
    var countShort = ""
    var faults: [FolderFault] = []
}

struct FolderGroup: Equatable {
    let key: String
    let title: String
    let rows: [ShelfFolder]
    /// They stand first in the group "needs", and its title counts them.
    var faults: [FolderFault] = []
}

/// Which folders show on Chats and how the Folders page groups them. The same rule on both phones.
enum FolderShelfRules {
    /// As many faults stand above the folders. The others are one line, see `moreFaults`.
    static let faultsShown = 2
    static let signIn = "Sign in", connections = "Connections", settings = "Settings"
    static func moreFaults(_ all: [FolderFault]) -> String { all.count > faultsShown ? "and \(all.count - faultsShown) more" : "" }

    /// All that a locked folder says of what is in it, however much that is.
    nonisolated static let oneToday = "1 thing today", oneTomorrow = "1 thing tomorrow", oneLater = "1 thing later"

    private static let soonDays = 7, halfYear = 183
    private static func open(_ f: ShelfFolder) -> Bool { f.state != "closed" && !f.order }

    private static func day(_ s: String) -> (Int, Int, Int)? {
        let p = s.split(separator: "-").compactMap { Int($0) }
        return p.count == 3 ? (p[0], p[1], p[2]) : nil
    }
    private static func before(_ a: String, _ b: String) -> Bool {
        guard let x = day(a), let y = day(b) else { return false }
        return (x.0, x.1, x.2) < (y.0, y.1, y.2)
    }

    /// Mail since the last visit. A locked folder does not say so.
    static func isNew(_ f: ShelfFolder) -> Bool { open(f) && !f.locked && f.newMails > 0 }

    private static func overdue(_ n: FolderNext, _ today: String) -> Bool { n.due.map { before($0, today) } ?? false }

    /// The look of this folder alone stopped, and only the person can help. One that is tried again by itself is not that.
    private static func stuck(_ f: ShelfFolder) -> Bool { f.stop.map { $0.needs && !$0.shared } == true }

    /// What the mailboxes and the server want, each once, the server first. A locked folder adds nothing. When a look at every mailbox went
    /// through since a folder was kept from them, they answer, so that is a fault of the folder alone.
    static func faults(_ folders: [ShelfFolder], today: String) -> [FolderFault] {
        let all = own(folders).filter { open($0) && !$0.locked }.compactMap(\.stop), stops = all.filter { $0.needs && $0.shared }
        func of(_ why: String) -> FolderStop? { stops.filter { $0.why == why }.min { $0.since < $1.since } }
        let boxes = all.filter { $0.why != LookStop.mail }.flatMap { s in s.boxes.flatMap { $0.isEmpty ? nil : $0 } ?? (s.why == LookStop.signIn ? [FolderBox(id: "", name: s.who)] : []) }
        let known = boxes.filter { !$0.id.isEmpty }, unknown = boxes.filter { b in b.id.isEmpty && !known.contains { $0.name == b.name } }
        var out: [FolderFault] = []
        if let s = of(LookStop.service) ?? of(LookStop.key) ?? of(LookStop.server) { out.append(FolderFault(words: faultWords(s, today: today), action: settings)) }
        out += Set(known + unknown).sorted { ($0.name, $0.id) < ($1.name, $1.id) }.map { FolderFault(words: "\($0.name) needs you to sign in again.", action: signIn, box: $0.id) }
        let silent = stops.filter { $0.why == LookStop.mail }, named = Set(silent.flatMap { $0.boxes ?? [] }).filter { b in !known.contains { $0.id == b.id } }.sorted { ($0.name, $0.id) < ($1.name, $1.id) }
        var mail = named.compactMap { b in
            silent.filter { $0.boxes?.contains(b) == true }.min { $0.since < $1.since }.map { s in var s = s; s.boxes = [b]; return s }
        }
        if mail.isEmpty, let s = silent.filter({ $0.boxes?.isEmpty != false }).min(by: { $0.since < $1.since }) { mail = [s] }
        out += mail.map { FolderFault(words: faultWords($0, today: today), action: connections) }
        return out
    }

    private static func own(_ folders: [ShelfFolder]) -> [ShelfFolder] {
        let answered = folders.filter { open($0) && !$0.locked }.compactMap(\.lookedAt).max() ?? 0
        return folders.map { f in
            guard let s = f.stop, s.why == LookStop.mail, s.needs, answered > s.first ?? 0 else { return f }
            var f = f; f.stop = FolderStop(why: LookStop.other, who: s.who, since: s.since, needs: true, first: s.first); return f
        }
    }

    /// Something is wanted of the person: today, a step of their own, one overdue at the other side, or a look of this folder that only they can help. New mail alone is not that.
    static func needs(_ f: ShelfFolder, today: String) -> Bool {
        open(f) && (f.thingsToday > 0 || !f.locked && (f.next.map { $0.yours || overdue($0, today) } == true || stuck(f)))
    }

    /// The place in the order, 0 first, of a folder that needs the person or has new mail. Nil for one that does not.
    static func rank(_ f: ShelfFolder, today: String) -> Int? {
        if f.thingsToday > 0, open(f) { return 0 }
        let need = needs(f, today: today), n = need ? f.next : nil
        if let n, n.yours, overdue(n, today) { return 1 }
        if need, stuck(f) { return 2 }
        if let n, n.yours, let due = n.due, let a = Day(today), let b = Day(due), a.days(to: b) <= soonDays { return 3 }
        if isNew(f) { return 4 }
        guard need else { return nil }
        if let n, n.yours { return n.due != nil ? 5 : 6 }
        return 7
    }

    private static func wantedOrder(_ a: ShelfFolder, _ b: ShelfFolder, today: String) -> Bool {
        let ra = rank(a, today: today) ?? 99, rb = rank(b, today: today) ?? 99
        if ra != rb { return ra < rb }
        switch ra {
        case 1, 3, 5, 7:
            let x = a.next?.due ?? "", y = b.next?.due ?? ""
            if x != y { return x < y }
        case 4: if a.newMailAt != b.newMailAt { return a.newMailAt > b.newMailAt }
        case 6: if a.stepAt != b.stepAt { return a.stepAt < b.stepAt }
        default: if a.activity != b.activity { return a.activity > b.activity }
        }
        return a.id < b.id
    }
    private static func newest(_ a: ShelfFolder, _ b: ShelfFolder) -> Bool {
        a.activity != b.activity ? a.activity > b.activity : a.id < b.id
    }

    static func home(_ folders: [ShelfFolder], today: String, big: Bool, inTurn: Set<String> = []) -> FolderHome {
        let usable = own(folders).filter { !$0.order }
        let opens = usable.filter { open($0) }
        let closed = usable.filter { $0.state == "closed" }
        let wanted = opens.filter { rank($0, today: today) != nil }.sorted { wantedOrder($0, $1, today: today) }
        let rest = opens.filter { rank($0, today: today) == nil }.sorted(by: newest)
        let ordered = wanted + rest
        let cap = big ? 2 : 3
        let selected = (opens.count <= cap + 1 && closed.isEmpty) ? ordered : Array(ordered.prefix(cap))
        let drawn = selected.filter { !inTurn.contains($0.id) }
        let total = usable.count
        let all = total > drawn.count ? total : 0
        let left = opens.filter { o in !selected.contains { $0.id == o.id } && !inTurn.contains(o.id) }
        let more = left.count { needs($0, today: today) }
        let moreNew = left.count { isNew($0) && !needs($0, today: today) }
        let closedCount = closed.count
        var parts: [String] = []
        if all > 0 {
            parts.append("\(total)")
            if more > 0 { parts.append("\(more) need\(more == 1 ? "s" : "") you") }
            if moreNew > 0 { parts.append("\(moreNew) with new mail") }
        }
        let short = parts.joined(separator: ", ")
        let count = all > 0 && closedCount > 0 ? "\(short), \(closedCount) closed" : short
        return FolderHome(rows: drawn, allFolders: all, moreNeed: more, closed: closedCount, countLine: count, moreNew: moreNew, countShort: short, faults: faults(folders, today: today))
    }

    static func page(_ folders: [ShelfFolder], today: String) -> [FolderGroup] {
        let usable = own(folders).filter { !$0.order }, faults = faults(folders, today: today)
        let opens = usable.filter { open($0) }
        let wanted = opens.filter { rank($0, today: today) != nil }.sorted { wantedOrder($0, $1, today: today) }
        let needs = wanted.filter { self.needs($0, today: today) }, new = wanted.filter { !self.needs($0, today: today) }
        let rest = opens.filter { rank($0, today: today) == nil }.sorted(by: newest)
        let closed = usable.filter { $0.state == "closed" }.sorted(by: newest)
        var out: [FolderGroup] = []
        if !needs.isEmpty || !faults.isEmpty { out.append(FolderGroup(key: "needs", title: "Needs you \u{00B7} \(needs.count + faults.count)", rows: needs, faults: faults)) }
        if !new.isEmpty { out.append(FolderGroup(key: "new", title: "New mail \u{00B7} \(new.count)", rows: new)) }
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

    static func newMails(_ n: Int) -> String { n == 1 ? "New mail" : "\(n) new mails" }

    private static func small(_ s: String) -> String { s.prefix(1).lowercased() + s.dropFirst() }

    /// Whose turn it is. After `joined` words it goes on in their sentence, with no weekday, and with no year for a day within half a year.
    private static func turn(_ n: FolderNext, today: String, short: Bool, joined: Bool) -> String {
        let whose = n.yours ? "Your turn" : "Their turn"
        guard let due = n.due else { return joined ? small(whose) : whose }
        let near = joined && (Day(today).flatMap { t in Day(due).map { (0...halfYear).contains(t.days(to: $0)) } } ?? false)
        let when = (overdue(n, today) ? "was due " : "by ") + label(due, today: near ? due : today, short: short, weekday: !joined)
        return joined ? "\(small(whose)) \(when)" : "\(whose), \(when)"
    }

    private static func faultWords(_ s: FolderStop, today: String) -> String {
        let since = Day(s.since) == nil ? "" : " since " + label(s.since, today: today, short: true, weekday: false)
        return switch s.why {
        case LookStop.signIn: "\(s.who) needs you to sign in again."
        case LookStop.service: "Your server needs you to sign in again."
        case LookStop.key: "Your server refused the key."
        case LookStop.server: "Your server has not answered\(since)."
        case LookStop.mail:
            switch s.boxes ?? [] {
            case let l where l.count > 1: "\(l[0].name) and \(l.count - 1) more have not answered\(since)."
            case let l where l.count == 1: "\(l[0].name) has not answered\(since)."
            default: "Your mailbox has not answered\(since)."
            }
        default: "Not read to the end\(since). Open it to see why."
        }
    }

    /// What only the person can help with: the reason, and what to do. For a row with no button beside it.
    private static func stuckWords(_ s: FolderStop, today: String) -> String {
        faultWords(s, today: today) + (s.ofServer ? " See Settings." : s.why == LookStop.mail ? " See Connections." : "")
    }

    /// Where a folder stands, and what stopped its look. A step of the person, today or one overdue goes first, and the fault is never left out.
    /// A look that is tried again by itself says that after where the matter stands. With `above` the fault of a mailbox or the server
    /// stands over the rows, see `faults`, and the row only says what waits for it.
    static func stands(_ f: ShelfFolder, today: String, short: Bool, above: Bool = false) -> String {
        let line = standing(f, today: today, short: short)
        guard let s = f.stop, open(f), !f.locked else { return line }
        func and(_ more: String) -> String { (line.hasSuffix(".") ? String(line.dropLast()) : line) + ". " + more }
        if !s.needs { return and(!s.ofMail ? "Still reading" : isNew(f) && f.next == nil ? "Still looking for more" : "Still looking for new mails") }
        if above, s.shared { return and(!s.ofMail ? "Not read for now" : isNew(f) ? "No more for now" : "No new mails for now") }
        let words = stuckWords(s, today: today)
        if f.thingsToday > 0 || f.next.map({ $0.yours || overdue($0, today) }) == true { return and(words) }
        return isNew(f) ? newMails(f.newMails) + ". " + words : words
    }

    /// Why a folder stands where it does, then where the matter stands, in one line. The year is left out in the current year and the day short at the largest text.
    private static func standing(_ f: ShelfFolder, today: String, short: Bool) -> String {
        if f.locked { return f.thingsToday > 0 ? oneToday : "" }
        let now = Day(today) ?? Day(.now, .current)
        if f.state == "closed" { return closedLine(f, now) }
        let new = isNew(f) ? newMails(f.newMails) : ""
        if f.thingsToday > 0 { return (f.thingsToday == 1 ? oneToday : "\(f.thingsToday) things today") + (new.isEmpty ? "" : ", \(small(new))") }
        if !new.isEmpty { return new + (f.next.map { ", " + turn($0, today: today, short: short, joined: true) } ?? "") }
        if let l = f.line, !l.isEmpty { return l }
        if let n = f.next { return turn(n, today: today, short: short, joined: false) }
        let lm = f.lastMail.flatMap { $0.isBlank ? nil : Day($0) }
        let ch = f.changed.flatMap { $0.isBlank ? nil : Day($0) }
        if let lm, ch == nil || !(ch! > lm) { return "Mail " + mailDay(lm, now, short) }
        if let ch { return "Changed " + changedDay(ch, now, short) }
        return kindLine(f, now)
    }
}
