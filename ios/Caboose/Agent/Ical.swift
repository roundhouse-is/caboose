import Foundation

/// A day and time on a wall clock, without a zone. Used by the iCalendar reader so that a repeat keeps its local hour.
nonisolated struct LocalDT: Hashable, Comparable, Sendable {
    let year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int

    init(_ year: Int, _ month: Int, _ day: Int, _ hour: Int = 0, _ minute: Int = 0, _ second: Int = 0) {
        self.year = year; self.month = month; self.day = day; self.hour = hour; self.minute = minute; self.second = second
    }
    init?(date: Date, zone: TimeZone) {
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        let p = c.dateComponents([.year, .month, .day, .hour, .minute, .second], from: date)
        guard let y = p.year, let m = p.month, let d = p.day else { return nil }
        self.init(y, m, d, p.hour ?? 0, p.minute ?? 0, p.second ?? 0)
    }
    static func < (a: LocalDT, b: LocalDT) -> Bool {
        (a.year, a.month, a.day, a.hour, a.minute, a.second) < (b.year, b.month, b.day, b.hour, b.minute, b.second)
    }
    var date: Date? {
        var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(secondsFromGMT: 0)!
        return c.date(from: DateComponents(year: year, month: month, day: day, hour: 0, minute: 0, second: 0))
    }
    var dayKey: String { String(format: "%04d-%02d-%02d", year, month, day) }
    func adding(days: Int, in zone: TimeZone) -> LocalDT? {
        guard let d = instant(in: zone) else { return nil }
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        return LocalDT(date: c.date(byAdding: .day, value: days, to: d)!, zone: zone)
    }
    func adding(months: Int, in zone: TimeZone) -> LocalDT? {
        guard let d = instant(in: zone) else { return nil }
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        return LocalDT(date: c.date(byAdding: .month, value: months, to: d)!, zone: zone)
    }
    func instant(in zone: TimeZone) -> Date? {
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        return c.date(from: DateComponents(year: year, month: month, day: day, hour: hour, minute: minute, second: second))
    }
    var weekday: Int { // 1 Monday to 7 Sunday
        guard let d = date else { return 1 }
        var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(secondsFromGMT: 0)!
        return (c.component(.weekday, from: d) + 5) % 7 + 1
    }
    func daysInMonth() -> Int {
        var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(secondsFromGMT: 0)!
        return c.range(of: .day, in: .month, for: date!)!.count
    }
}

nonisolated protocol IcalZone: Sendable {
    func instant(_ at: LocalDT) -> Date
    func offset(_ at: LocalDT) -> Int
    /// What the clocks of this zone show at `at`.
    func local(_ at: Date) -> LocalDT
}

nonisolated struct IanaZone: IcalZone, Sendable {
    let zone: TimeZone
    func instant(_ at: LocalDT) -> Date { at.instant(in: zone) ?? Date(timeIntervalSince1970: 0) }
    func offset(_ at: LocalDT) -> Int { zone.secondsFromGMT(for: instant(at)) }
    func local(_ at: Date) -> LocalDT { LocalDT(date: at, zone: zone)! }
}

nonisolated struct TzRule: Sendable {
    let daylight: Bool, start: LocalDT, from: Int, to: Int, rrule: [String: String]?
}

nonisolated struct RuleZone: IcalZone, Sendable {
    let rules: [TzRule], fallback: TimeZone
    private func transitions(_ fromYear: Int, _ toYear: Int) -> [(LocalDT, Int)] {
        var out: [(LocalDT, Int)] = []
        for r in rules {
            if r.rrule == nil { if r.start.year <= toYear { out.append((r.start, r.to)) }; continue }
            let byMonth = r.rrule?["BYMONTH"]?.split(separator: ",").first.flatMap { Int($0) } ?? r.start.month
            let byDay = r.rrule?["BYDAY"]?.split(separator: ",").first.map(String.init)
            for year in fromYear...toYear {
                var day = r.start.day
                if let byDay, let m = byDay.firstMatch(of: /^([+-]?\d+)?([A-Z]{2})$/), let dow = Ical.weekday(String(m.2)) {
                    let ord = Int(m.1 ?? "")
                    if let ord, ord > 0 { day = nthWeekday(year, byMonth, dow, ord) }
                    else if let ord, ord < 0 { day = nthWeekdayFromEnd(year, byMonth, dow, -ord) }
                    else { day = 1; while LocalDT(year, byMonth, day).weekday != dow { day += 1 } }
                } else {
                    let len = LocalDT(year, byMonth, 1).daysInMonth()
                    day = min(day, len)
                }
                out.append((LocalDT(year, byMonth, day, r.start.hour, r.start.minute, r.start.second), r.to))
            }
        }
        return out.sorted { $0.0 < $1.0 }
    }
    private func nthWeekday(_ year: Int, _ month: Int, _ dow: Int, _ ord: Int) -> Int {
        var first = LocalDT(year, month, 1)
        var day = 1
        while first.weekday != dow { day += 1; first = LocalDT(year, month, day) }
        return day + (ord - 1) * 7
    }
    private func nthWeekdayFromEnd(_ year: Int, _ month: Int, _ dow: Int, _ nth: Int) -> Int {
        var day = LocalDT(year, month, 1).daysInMonth()
        while LocalDT(year, month, day).weekday != dow { day -= 1 }
        return day - (nth - 1) * 7
    }
    func offset(_ at: LocalDT) -> Int {
        let all = transitions(at.year - 2, at.year + 2)
        guard let first = all.first else { return fallback.secondsFromGMT(for: Date()) }
        let before = all.filter { !($0.0 > at) }
        if let last = before.last { return last.1 }
        return rules.first { $0.to == first.1 }?.from ?? first.1
    }
    func instant(_ at: LocalDT) -> Date {
        let off = offset(at)
        var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(secondsFromGMT: 0)!
        let d = c.date(from: DateComponents(year: at.year, month: at.month, day: at.day, hour: at.hour, minute: at.minute, second: at.second)) ?? Date(timeIntervalSince1970: 0)
        return d.addingTimeInterval(-Double(off))
    }
    func local(_ at: Date) -> LocalDT {
        func by(_ seconds: Int) -> LocalDT { LocalDT(date: at + Double(seconds), zone: .gmt)! }
        return rules.flatMap { [$0.to, $0.from] }.map(by).first { instant($0) == at } ?? by(offset(by(0)))
    }
}

/// The iCalendar reader shared by CalDAV calendars and Proton share links. It reads VCALENDAR text as RFC 5545 writes it:
/// folded lines, escaped text, DATE and DATE-TIME values, VTIMEZONE, RRULE, RDATE, EXDATE, RECURRENCE-ID and overrides.
nonisolated enum Ical {
    private struct Prop { let name: String, params: [String: String], value: String }
    private final class Node {
        let name: String
        var props: [Prop] = [], children: [Node] = []
        init(_ name: String) { self.name = name }
        subscript(name: String) -> Prop? { props.first { $0.name == name } }
        func all(_ name: String) -> [Prop] { props.filter { $0.name == name } }
    }
    private struct ParsedTime { let allDay: Bool, local: LocalDT, zone: IcalZone }
    private struct Ev {
        let uid: String, title: String, place: String, notes: String, allDay: Bool
        let start: LocalDT, end: LocalDT?, duration: TimeInterval?, zone: IcalZone, endZone: IcalZone?
        var rrule: String
        let rdates: [ParsedTime], exdates: [ParsedTime], recurrenceId: ParsedTime?
        let cancelled: Bool, transparent: Bool, sequence: Int
    }
    private struct Candidate { let start: LocalDT; let allDay: Bool; let zone: IcalZone; var repeatUnread = false; var repeatUnreadNotice = false }

    /// What of a calendar file says which event it is and when, for a mail that is kept, see `MailData`. Blank when it is no invitation, answer or
    /// cancellation: a file that only goes along with a mail is not what the mail is about.
    static func core(_ ics: String) -> String {
        guard let root = parseRoot(ics), let method = method(root), ["REQUEST", "REPLY", "CANCEL"].contains(method), root.children.contains(where: { $0.name == "VEVENT" }) else { return "" }
        let plain = ics.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n").replacing(/\n[ \t]/, with: "")
        return plain.split(separator: "\n").filter { l in
            let name = l.prefix { $0 != ":" && $0 != ";" }.uppercased()
            return kept.contains(name) || name == "ATTENDEE" && method == "REPLY"
        }.joined(separator: "\n")
    }
    private static let kept: Set<String> = ["BEGIN", "END", "METHOD", "UID", "SUMMARY", "DTSTART", "DTEND", "DURATION", "RRULE", "RDATE", "EXDATE", "RECURRENCE-ID", "STATUS", "SEQUENCE", "TZID", "TZOFFSETFROM", "TZOFFSETTO"]
    private static func method(_ root: Node) -> String? { root["METHOD"]?.value.trimmingCharacters(in: .whitespaces).uppercased() }

    /// The event of the invitation, answer or cancellation `ics`, in the clock of `zone`. Of one that repeats it is the next from `sent` on. Nil
    /// when it has no day, or when it only says that somebody does not come.
    static func invite(_ ics: String, sent: Date, zone: TimeZone) -> Invite? {
        guard let root = parseRoot(ics), let c = root.children.first(where: { $0.name == "VEVENT" }), let e = readEvent(c, zones: readZones(root, here: zone), here: zone), !declined(root, c) else { return nil }
        var (b, n) = bounds(e, Candidate(start: e.start, allDay: e.allDay, zone: e.zone), zone)
        if !e.rrule.isEmpty, e.recurrenceId == nil, let next = occurrences(ics, from: sent, to: sent + 400 * 86_400, calendar: "", zone: zone).min(by: { $0.begin < $1.begin }) { (b, n) = (next.begin, next.end) }
        let from = Day(b, zone), end = Day(n, zone)
        // Outlook writes a whole day as midnight to midnight.
        func midnight(_ d: Date) -> Bool { LocalDT(date: d, zone: zone).map { $0.hour == 0 && $0.minute == 0 && $0.second == 0 } == true }
        let whole = e.allDay || n > b && midnight(b) && midnight(n)
        // An all-day event ends at the start of the day after. An evening that ends after midnight is one day.
        let last = whole || n > b && midnight(n) ? end.plus(days: -1) : end > from.plus(days: 1) ? end : from
        let at = LocalDT(date: b, zone: zone)
        return Invite(title: e.title.trimmingCharacters(in: .whitespaces), start: from.iso + (whole ? "" : String(format: "T%02d:%02d", at?.hour ?? 0, at?.minute ?? 0)),
                      last: last > from ? last.iso : "", uid: e.uid, off: e.cancelled || method(root) == "CANCEL",
                      turn: e.recurrenceId.map { Day(bounds(e, Candidate(start: $0.local, allDay: $0.allDay, zone: $0.zone), zone).0, zone).iso } ?? "")
    }
    private static func declined(_ root: Node, _ c: Node) -> Bool { method(root) == "REPLY" && c.all("ATTENDEE").contains { $0.params["PARTSTAT"]?.uppercased() == "DECLINED" } }

    static func occurrences(_ ics: String, from: Date, to: Date, calendar: String, zone: TimeZone = .current) -> [Occurrence] {
        occurrencesCounted(ics, from: from, to: to, calendar: calendar, zone: zone).events
    }

    /// [occurrences] plus how many repeat periods the expansion walked, for tests.
    static func occurrencesCounted(_ ics: String, from: Date, to: Date, calendar: String, zone: TimeZone = .current) -> (events: [Occurrence], periods: Int) {
        guard let root = parseRoot(ics) else { return ([], 0) }
        let zones = readZones(root, here: zone)
        let events = root.children.filter { $0.name == "VEVENT" }.compactMap { readEvent($0, zones: zones, here: zone) }
        if events.isEmpty { return ([], 0) }
        var out: [Occurrence] = []
        var periods = 0
        let groups = Dictionary(grouping: events) { $0.uid.isEmpty ? "\($0.title)|\($0.start.dayKey)" : $0.uid }
        for (_, group) in groups {
            let master = group.filter { $0.recurrenceId == nil }.max { $0.sequence < $1.sequence }
            let overrides = Dictionary(group.filter { $0.recurrenceId != nil }.sorted { $0.sequence < $1.sequence }.map { (key($0.recurrenceId!), $0) }, uniquingKeysWith: { a, _ in a })
            if let m = master, !m.cancelled {
                let walk = expand(m, from: from, to: to, here: zone, skip: Set(overrides.keys))
                periods += walk.periods
                for c in walk.candidates {
                    out.append(occurrence(m, c, calendar, zone))
                }
            }
            for o in overrides.values where !o.cancelled {
                let c = Candidate(start: o.start, allDay: o.allDay, zone: o.zone)
                if overlaps(o, c, from, to, zone) { out.append(occurrence(o, c, calendar, zone)) }
            }
        }
        return (out.sorted { ($0.begin, $0.end, $0.title) < ($1.begin, $1.end, $1.title) }, periods)
    }

    private static func key(_ t: ParsedTime) -> String {
        t.allDay ? t.local.dayKey : String(Int(t.zone.instant(t.local).timeIntervalSince1970))
    }
    private static func bounds(_ e: Ev, _ c: Candidate, _ zone: TimeZone) -> (Date, Date) {
        if c.allDay {
            var cal = Calendar(identifier: .gregorian); cal.timeZone = zone
            // A day is the day of the person here. Its midnight elsewhere can be the day before.
            func midnight(_ d: LocalDT) -> Date { cal.startOfDay(for: IanaZone(zone: zone).instant(LocalDT(d.year, d.month, d.day, 12))) }
            let next = c.start.adding(days: 1, in: TimeZone(secondsFromGMT: 0)!)!
            return (midnight(c.start), midnight(e.end.flatMap { $0.dayKey > c.start.dayKey ? $0 : nil } ?? next))
        }
        let start = c.zone.instant(c.start)
        let end = e.duration.map { start.addingTimeInterval($0) } ?? e.end.map { (e.endZone ?? c.zone).instant($0) } ?? start
        return (start, max(start, end))
    }
    private static func overlaps(_ e: Ev, _ c: Candidate, _ from: Date, _ to: Date, _ zone: TimeZone) -> Bool {
        let (b, n) = bounds(e, c, zone)
        return b < to && (n > from || (b == n && b == from))
    }
    private static func occurrence(_ e: Ev, _ c: Candidate, _ calendar: String, _ zone: TimeZone) -> Occurrence {
        if c.allDay {
            let (b, n) = bounds(e, c, zone)
            return Occurrence(title: e.title, begin: b, end: n, allDay: true, place: e.place, notes: e.notes, calendar: calendar, free: e.transparent, uid: e.uid, repeatUnread: c.repeatUnread, repeatUnreadNotice: c.repeatUnreadNotice)
        }
        let (b, n) = bounds(e, c, zone)
        return Occurrence(title: e.title, begin: b, end: n, place: e.place, notes: e.notes, calendar: calendar, free: e.transparent, uid: e.uid, repeatUnread: c.repeatUnread, repeatUnreadNotice: c.repeatUnreadNotice)
    }

    private static func expand(_ e: Ev, from: Date, to: Date, here: TimeZone, skip: Set<String>, counted: (Date) -> Void = { _ in }) -> (candidates: [Candidate], periods: Int) {
        let rule = plain(parseRule(e.rrule), e)
        var out: [Candidate] = []
        var periods = 0
        let ex = Set(e.exdates.map(key))
        let maxEnd = to.addingTimeInterval(max(86_400, e.duration ?? 0) + 86_400)
        var cal = Calendar(identifier: .gregorian); cal.timeZone = here
        let toDate = LocalDT(date: cal.date(byAdding: .day, value: 2, to: to)!, zone: here)!
        func wanted(_ c: Candidate) -> Bool {
            let k = key(ParsedTime(allDay: c.allDay, local: c.start, zone: c.zone))
            return !ex.contains(k) && !skip.contains(k) && overlaps(e, c, from, to, here)
        }
        func add(_ c: Candidate, _ count: Int, _ untilOk: (Candidate) -> Bool) -> Int {
            var n = count
            if !(c.start < e.start) && untilOk(c) { if wanted(c) { out.append(c) }; n += 1 }
            return n
        }
        if rule.isEmpty {
            let c = Candidate(start: e.start, allDay: e.allDay, zone: e.allDay ? IanaZone(zone: TimeZone(secondsFromGMT: 0)!) : e.zone)
            if wanted(c) { out.append(c) }
        } else if !canReadRule(rule) {
            // A rule part or mix the reader cannot do rightly still shows its first date, marked.
            let c = Candidate(start: e.start, allDay: e.allDay, zone: e.allDay ? IanaZone(zone: TimeZone(secondsFromGMT: 0)!) : e.zone, repeatUnread: true)
            let k = key(ParsedTime(allDay: c.allDay, local: c.start, zone: c.zone))
            let leftOut = ex.contains(k) || skip.contains(k)
            let ended: Bool = {
                let last: Date
                if let raw = rule["UNTIL"]?.trimmingCharacters(in: .whitespaces), validDateString(raw) {
                    let until = parseTimeValue(raw, fallback: e.zone, allDay: e.allDay)
                    last = until.zone.instant(until.local)
                } else if let day = lastCounted(e, rule, from, to, here) { last = day } else { return false }
                let utc = TimeZone(secondsFromGMT: 0)!
                let length: TimeInterval
                if let d = e.duration { length = d }
                else if let end = e.end, let a = e.start.instant(in: utc), let b = end.instant(in: utc) { length = b.timeIntervalSince(a) }
                else { length = 0 }
                return last.addingTimeInterval(length + 86_400) < from
            }()
            if leftOut && !ended && overlaps(e, c, from, to, here) {
                var n = c; n.repeatUnreadNotice = true; out.append(n)
            } else if wanted(c) || (bounds(e, c, here).1 <= from && !ended) {
                out.append(c)
            }
        } else {
            let freq = rule["FREQ"]!.uppercased()
            let interval = max(1, Int(rule["INTERVAL"] ?? "1") ?? 1)
            let countLimit = rule["COUNT"].flatMap { Int($0) }
            let until = rule["UNTIL"].map { parseTimeValue($0, fallback: e.zone, allDay: e.allDay) }
            func untilOk(_ c: Candidate) -> Bool {
                guard let until else { return true }
                if e.allDay { return !(c.start.dayKey > until.local.dayKey) }
                return c.zone.instant(c.start) <= until.zone.instant(until.local)
            }
            let byDay = (rule["BYDAY"] ?? "").split(separator: ",").compactMap { parseByDay(String($0)) }
            let byMonthDay = (rule["BYMONTHDAY"] ?? "").split(separator: ",").compactMap { Int($0.trimmingCharacters(in: .whitespaces)) }
            let byMonth = (rule["BYMONTH"] ?? "").split(separator: ",").compactMap { Int($0.trimmingCharacters(in: .whitespaces)) }
            let bySetPos = (rule["BYSETPOS"] ?? "").split(separator: ",").compactMap { Int($0.trimmingCharacters(in: .whitespaces)) }
            let wkst = rule["WKST"].flatMap { weekday($0) } ?? 1
            let time = (e.start.hour, e.start.minute, e.start.second)
            let utc = TimeZone(secondsFromGMT: 0)!
            let utcZone = IanaZone(zone: utc)
            var count = 0, steps = 0
            func stop(_ c: Candidate) -> Bool {
                if let countLimit, count >= countLimit { return true }
                if steps > 20_000 || out.count > 2_000 { return true }
                if let until, !untilOk(c) { return true }
                if c.allDay { return c.start.dayKey > toDate.dayKey }
                return c.zone.instant(c.start) > maxEnd
            }
            func emit(_ date: LocalDT) -> Bool {
                let d = LocalDT(date.year, date.month, date.day, time.0, time.1, time.2)
                let c = Candidate(start: d, allDay: e.allDay, zone: e.allDay ? utcZone : e.zone)
                count = add(c, count, untilOk)
                if count == countLimit { counted(c.zone.instant(c.start)) }
                return stop(c)
            }
            steps += 1
            switch freq {
            case "WEEKLY":
                let startDate = e.start.date!
                let startLocal = LocalDT(date: startDate, zone: utc)!
                let startDay = LocalDT(startLocal.year, startLocal.month, startLocal.day)
                let offset = (startDay.weekday - wkst + 7) % 7
                var week = startDay.adding(days: -offset, in: utc)!
                let days = (byDay.isEmpty ? [(nil, startDay.weekday)] : byDay).map { $0.1 }.reduce(into: [Int]()) { if !$0.contains($1) { $0.append($1) } }.sorted { (($0 - wkst + 7) % 7) < (($1 - wkst + 7) % 7) }
                outer: while steps <= 20_000 {
                    if week.dayKey > toDate.dayKey { break outer }
                    periods += 1
                    let weekDays = days.map { dow in week.adding(days: (dow - wkst + 7) % 7, in: utc)! }
                    for d in selected(weekDays, bySetPos) {
                        if (d.year, d.month, d.day) < (startDay.year, startDay.month, startDay.day) { continue }
                        if emit(d) { break outer }
                    }
                    week = week.adding(days: 7 * interval, in: utc)!; steps += 1
                }
            case "DAILY":
                var d = LocalDT(e.start.year, e.start.month, e.start.day)
                while steps <= 20_000 {
                    if d.dayKey > toDate.dayKey { break }
                    periods += 1
                    let dayOk = byDay.isEmpty || byDay.contains { $0.1 == d.weekday }
                    if dayOk, !selected([d], bySetPos).isEmpty, emit(d) { break }
                    d = d.adding(days: interval, in: utc)!; steps += 1
                }
            case "MONTHLY":
                var y = e.start.year, m = e.start.month
                let startDay = (e.start.year, e.start.month, e.start.day)
                outer: while steps <= 20_000 {
                    if LocalDT(y, m, 1).dayKey > toDate.dayKey { break outer }
                    periods += 1
                    let days = selected(monthDays(y, m, byDay, byMonthDay, e.start.day), bySetPos)
                    for d in days {
                        if (d.year, d.month, d.day) < startDay { continue }
                        if emit(d) { break outer }
                    }
                    let total = y * 12 + (m - 1) + interval; y = total / 12; m = total % 12 + 1; steps += 1
                }
            case "YEARLY":
                var y = e.start.year
                let months = Array(Set(byMonth.isEmpty ? [e.start.month] : byMonth)).sorted()
                outer: while steps <= 20_000 {
                    if LocalDT(y, 1, 1).dayKey > toDate.dayKey { break outer }
                    periods += 1
                    let days = selected(months.flatMap { m in monthDays(y, m, byDay, byMonthDay, e.start.day) }, bySetPos)
                    for d in days {
                        if (d.year, d.month, d.day) < (e.start.year, e.start.month, e.start.day) { continue }
                        if emit(d) { break outer }
                    }
                    y += interval; steps += 1
                }
            default:
                let c = Candidate(start: e.start, allDay: e.allDay, zone: e.allDay ? utcZone : e.zone)
                _ = add(c, 0, untilOk)
            }
        }
        for t in e.rdates {
            let c = Candidate(start: t.local, allDay: t.allDay, zone: t.zone)
            if !ex.contains(key(t)) && !skip.contains(key(t)) && overlaps(e, c, from, to, here) { out.append(c) }
        }
        var seen = Set<String>()
        return (out.filter { seen.insert(key(ParsedTime(allDay: $0.allDay, local: $0.start, zone: $0.zone))).inserted }.sorted { $0.start < $1.start }, periods)
    }

    /// The latest day on which a repeat can end that has a COUNT and is unread for its hours, minutes or seconds alone, or nil while that day
    /// is still ahead. They only make the count run out sooner, but for the first day, which may have no hour left: that is the one more here.
    private static func lastCounted(_ e: Ev, _ rule: [String: String], _ from: Date, _ to: Date, _ here: TimeZone) -> Date? {
        let times: Set<String> = ["BYHOUR", "BYMINUTE", "BYSECOND"]
        guard rule["BYSETPOS"] == nil, rule.keys.contains(where: times.contains), let n = rule["COUNT"].flatMap({ Int($0) }), (1...100_000).contains(n) else { return nil }
        var days = rule.filter { !times.contains($0.key) }
        days["COUNT"] = String(n + 1)
        guard canReadRule(days) else { return nil }
        var plainer = e, last: Date?
        plainer.rrule = days.map { "\($0.key)=\($0.value)" }.joined(separator: ";")
        _ = expand(plainer, from: from, to: to, here: here, skip: []) { last = $0 }
        return last
    }

    private static func selected(_ days: [LocalDT], _ positions: [Int]) -> [LocalDT] {
        guard !positions.isEmpty else { return days }
        var seen = Set<LocalDT>()
        let sorted = days.filter { seen.insert($0).inserted }.sorted()
        var out: [LocalDT] = []
        for p in positions {
            let i = p > 0 ? p - 1 : sorted.count + p
            if (0..<sorted.count).contains(i) { out.append(sorted[i]) }
        }
        var seenOut = Set<LocalDT>()
        return out.filter { seenOut.insert($0).inserted }.sorted()
    }

    /// True only for RRULE shapes this reader expands rightly; anything else falls back to the first date marked unread.
    private static func canReadRule(_ rule: [String: String]) -> Bool {
        let known: Set<String> = ["FREQ", "UNTIL", "COUNT", "INTERVAL", "BYSECOND", "BYMINUTE", "BYHOUR", "BYDAY", "BYMONTHDAY", "BYYEARDAY", "BYWEEKNO", "BYMONTH", "BYSETPOS", "WKST"]
        if !rule.keys.allSatisfy({ known.contains($0) }) { return false }
        guard let freq = rule["FREQ"]?.trimmingCharacters(in: .whitespaces).uppercased(), ["DAILY", "WEEKLY", "MONTHLY", "YEARLY"].contains(freq) else { return false }
        if let raw = rule["COUNT"] {
            guard let n = Int(raw.trimmingCharacters(in: .whitespaces)), n > 0, rule["UNTIL"] == nil else { return false }
        }
        if let raw = rule["INTERVAL"] {
            guard let n = Int(raw.trimmingCharacters(in: .whitespaces)), (1...10000).contains(n) else { return false }
        }
        if let raw = rule["UNTIL"] {
            let u = raw.trimmingCharacters(in: .whitespaces)
            if !validDateString(u) { return false }
        }
        if ["BYSECOND", "BYMINUTE", "BYHOUR", "BYYEARDAY", "BYWEEKNO"].contains(where: { rule[$0] != nil }) { return false }
        func ints(_ key: String) -> [Int]? {
            guard let raw = rule[key] else { return nil }
            let parts = raw.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
            if parts.isEmpty || parts.contains(where: \.isEmpty) { return nil }
            var out: [Int] = []
            for p in parts { guard let n = Int(p) else { return nil }; out.append(n) }
            return out
        }
        func byDayList() -> [(Int?, Int)]? {
            guard let raw = rule["BYDAY"] else { return nil }
            let parts = raw.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces).uppercased() }
            if parts.isEmpty { return nil }
            var out: [(Int?, Int)] = []
            for p in parts {
                guard let m = p.firstMatch(of: /^([+-]?\d+)?(MO|TU|WE|TH|FR|SA|SU)$/), let dow = weekday(String(m.2)) else { return nil }
                let ord: Int?
                if let rawOrd = m.1 {
                    guard let n = Int(String(rawOrd)), n != 0, (-53...53).contains(n) else { return nil }
                    ord = n
                } else { ord = nil }
                out.append((ord, dow))
            }
            return out
        }
        var byMonth: [Int]? = nil
        if rule["BYMONTH"] != nil {
            guard let v = ints("BYMONTH"), !v.isEmpty, v.allSatisfy({ (1...12).contains($0) }) else { return false }
            byMonth = v
        }
        var byMonthDay: [Int]? = nil
        if rule["BYMONTHDAY"] != nil {
            guard let v = ints("BYMONTHDAY"), !v.isEmpty, v.allSatisfy({ (1...31).contains($0) || (-31...(-1)).contains($0) }) else { return false }
            byMonthDay = v
        }
        var byDay: [(Int?, Int)]? = nil
        if rule["BYDAY"] != nil {
            guard let v = byDayList() else { return false }
            byDay = v
        }
        if rule["BYSETPOS"] != nil {
            guard let p = ints("BYSETPOS"), !p.isEmpty, p.allSatisfy({ $0 != 0 && (-366...366).contains($0) }) else { return false }
            if byMonth == nil && byMonthDay == nil && byDay == nil { return false }
        }
        if let raw = rule["WKST"] {
            let w = raw.trimmingCharacters(in: .whitespaces).uppercased()
            if w.firstMatch(of: /^(MO|TU|WE|TH|FR|SA|SU)$/) == nil { return false }
        }
        switch freq {
        case "WEEKLY", "DAILY":
            if byMonth != nil || byMonthDay != nil { return false }
            if byDay?.contains(where: { $0.0 != nil }) == true { return false }
        case "MONTHLY":
            if byMonth != nil { return false }
            if byDay != nil && byMonthDay != nil { return false }
        case "YEARLY":
            if byDay != nil && byMonthDay != nil { return false }
            if byDay != nil && byMonth == nil { return false }
            if byMonthDay != nil && byMonth == nil { return false }
        default: return false
        }
        return true
    }

    private static func validDateString(_ u: String) -> Bool {
        guard u.firstMatch(of: /^\d{8}(?:T\d{6}Z?)?$/) != nil else { return false }
        let body = u.hasSuffix("Z") ? String(u.dropLast()) : u
        let parts = body.split(separator: "T", omittingEmptySubsequences: false)
        let d = String(parts[0])
        guard let y = Int(d.prefix(4)), let mo = Int(d.dropFirst(4).prefix(2)), let day = Int(d.dropFirst(6).prefix(2)) else { return false }
        var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(secondsFromGMT: 0)!
        guard let date = c.date(from: DateComponents(year: y, month: mo, day: day)), c.component(.month, from: date) == mo, c.component(.day, from: date) == day else { return false }
        if parts.count == 2 {
            let t = String(parts[1])
            guard let hh = Int(t.prefix(2)), let mm = Int(t.dropFirst(2).prefix(2)), let ss = Int(t.dropFirst(4).prefix(2)),
                  (0...23).contains(hh), (0...59).contains(mm), (0...60).contains(ss) else { return false }
        }
        return parts.count <= 2
    }

    private static func parseByDay(_ s: String) -> (Int?, Int)? {
        guard let m = s.trimmingCharacters(in: .whitespaces).uppercased().firstMatch(of: /^([+-]?\d+)?([A-Z]{2})$/), let dow = weekday(String(m.2)) else { return nil }
        return (m.1.flatMap { Int(String($0)) }, dow)
    }
    static func weekday(_ s: String) -> Int? {
        switch s.uppercased().prefix(2) {
        case "MO": 1; case "TU": 2; case "WE": 3; case "TH": 4; case "FR": 5; case "SA": 6; case "SU": 7; default: nil
        }
    }
    private static func monthDays(_ year: Int, _ month: Int, _ byDay: [(Int?, Int)], _ byMonthDay: [Int], _ defaultDay: Int) -> [LocalDT] {
        let first = LocalDT(year, month, 1)
        let len = first.daysInMonth()
        var out = Set<LocalDT>()
        if !byDay.isEmpty {
            for (ord, dow) in byDay {
                if let ord {
                    if ord > 0 {
                        var day = 1
                        while LocalDT(year, month, day).weekday != dow { day += 1 }
                        let d = day + (ord - 1) * 7
                        if d <= len { out.insert(LocalDT(year, month, d)) }
                    } else {
                        var day = len
                        while LocalDT(year, month, day).weekday != dow { day -= 1 }
                        let d = day - (-ord - 1) * 7
                        if d >= 1 { out.insert(LocalDT(year, month, d)) }
                    }
                } else {
                    var d = 1
                    while d <= len {
                        if LocalDT(year, month, d).weekday == dow { out.insert(LocalDT(year, month, d)) }
                        d += 1
                    }
                }
            }
        } else if !byMonthDay.isEmpty {
            for n in byMonthDay {
                let d = n > 0 ? n : len + n + 1
                if (1...len).contains(d) { out.insert(LocalDT(year, month, d)) }
            }
        } else if (1...len).contains(defaultDay) {
            out.insert(LocalDT(year, month, defaultDay))
        }
        return out.sorted()
    }

    private static func parseRule(_ s: String) -> [String: String] {
        guard !s.isEmpty else { return [:] }
        var out: [String: String] = [:]
        for p in s.split(separator: ";") {
            guard let i = p.firstIndex(of: "=") else { continue }
            out[String(p[..<i]).trimmingCharacters(in: .whitespaces).uppercased()] = String(p[p.index(after: i)...]).trimmingCharacters(in: .whitespaces)
        }
        return out
    }

    /// Parts that mean nothing different from the plain rule: extensions, empty parts, trailing commas, Gregorian scaling, time parts on all-day or equal to the start, and all twelve months.
    private static func plain(_ rule: [String: String], _ e: Ev) -> [String: String] {
        var out: [String: String] = [:]
        let freq = rule["FREQ"]?.trimmingCharacters(in: .whitespaces).uppercased()
        for (rawKey, rawValue) in rule {
            let key = rawKey.trimmingCharacters(in: .whitespaces).uppercased()
            if key.hasPrefix("X-") { continue }
            var value = rawValue.trimmingCharacters(in: .whitespaces)
            while value.hasSuffix(",") { value = String(value.dropLast()).trimmingCharacters(in: .whitespaces) }
            if value.isEmpty { continue }
            if key == "RSCALE" && value.uppercased() == "GREGORIAN" { continue }
            if key == "BYHOUR" || key == "BYMINUTE" || key == "BYSECOND" {
                if e.allDay { continue }
                let parts = value.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
                let nums = parts.compactMap { Int($0) }
                let wanted = key == "BYHOUR" ? e.start.hour : key == "BYMINUTE" ? e.start.minute : e.start.second
                if !nums.isEmpty && nums.count == parts.count && Set(nums) == Set([wanted]) { continue }
            }
            if key == "BYMONTH" && freq != "YEARLY" {
                let parts = value.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
                let nums = parts.compactMap { Int($0) }
                if !nums.isEmpty && nums.count == parts.count && Set(nums) == Set(1...12) { continue }
            }
            out[key] = value
        }
        // What was left out gave one date a period, so its first and its last are that date.
        let by: Set<String> = ["BYSECOND", "BYMINUTE", "BYHOUR", "BYDAY", "BYMONTHDAY", "BYYEARDAY", "BYWEEKNO", "BYMONTH"]
        let left = rule.contains { k, v in
            let key = k.trimmingCharacters(in: .whitespaces).uppercased()
            return by.contains(key) && out[key] == nil && v.contains(where: \.isNumber)
        }
        let places = (out["BYSETPOS"] ?? "").split(separator: ",", omittingEmptySubsequences: false).map { Int($0.trimmingCharacters(in: .whitespaces)) }
        if left, !by.contains(where: { out[$0] != nil }), !places.contains(where: { $0 == nil || $0 == 0 }), places.contains(where: { $0 == 1 || $0 == -1 }) { out["BYSETPOS"] = nil }
        return out
    }

    private static func parseRoot(_ ics: String) -> Node? {
        let folded = ics.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        let unfolded = folded.replacing(/\n[ \t]/, with: "")
        var stack: [Node] = []
        var root: Node?
        for raw in unfolded.split(separator: "\n", omittingEmptySubsequences: false) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            guard let colon = line.firstIndex(of: ":") else { continue }
            let head = String(line[..<colon]), value = String(line[line.index(after: colon)...])
            let parts = head.split(separator: ";").map(String.init)
            let name = (parts.first ?? "").split(separator: ".").last.map(String.init)?.uppercased() ?? ""
            var params: [String: String] = [:]
            for p in parts.dropFirst() {
                if let e = p.firstIndex(of: "=") { params[String(p[..<e]).uppercased()] = String(p[p.index(after: e)...]).trimmingCharacters(in: CharacterSet(charactersIn: "\"")) }
            }
            if name == "BEGIN" {
                let n = Node(value.trimmingCharacters(in: .whitespaces).uppercased())
                if let parent = stack.last { parent.children.append(n) } else if root == nil { root = n }
                stack.append(n)
            } else if name == "END" {
                if !stack.isEmpty { stack.removeLast() }
            } else if let last = stack.last {
                last.props.append(Prop(name: name, params: params, value: value))
            }
        }
        return root
    }

    /// The time zone that `ics` means by `tzid`, the same for reading an event and for writing one.
    static func zone(_ ics: String, _ tzid: String, _ here: TimeZone) -> IcalZone { zoneFor(tzid, parseRoot(ics).map { readZones($0, here: here) } ?? [:], here) }
    private static func readZones(_ root: Node, here: TimeZone) -> [String: IcalZone] {
        var out: [String: IcalZone] = [:]
        for tz in root.children where tz.name == "VTIMEZONE" {
            guard let id = tz["TZID"]?.value.trimmingCharacters(in: .whitespaces) else { continue }
            var rules: [TzRule] = []
            for c in tz.children where c.name == "STANDARD" || c.name == "DAYLIGHT" {
                guard let raw = c["DTSTART"]?.value, let dt = parseLocal(raw), let from = parseOffset(c["TZOFFSETFROM"]?.value) else { continue }
                let to = parseOffset(c["TZOFFSETTO"]?.value) ?? from
                let rr = c["RRULE"].map { parseRule($0.value) }
                rules.append(TzRule(daylight: c.name == "DAYLIGHT", start: dt, from: from, to: to, rrule: rr))
            }
            if !rules.isEmpty { out[id] = RuleZone(rules: rules, fallback: here) }
        }
        return out
    }
    private static func parseOffset(_ s: String?) -> Int? {
        guard let s, let m = s.trimmingCharacters(in: .whitespaces).firstMatch(of: /^([+-])(\d{2})(\d{2})(\d{2})?$/) else { return nil }
        let sign = m.1 == "-" ? -1 : 1
        return sign * (Int(m.2)! * 3600 + Int(m.3)! * 60 + (Int(m.4 ?? "") ?? 0))
    }
    private static func parseLocal(_ v: String) -> LocalDT? {
        let s = v.trimmingCharacters(in: .whitespaces)
        guard s.count >= 8, let y = Int(s.prefix(4)), let mo = Int(s.dropFirst(4).prefix(2)), let d = Int(s.dropFirst(6).prefix(2)) else { return nil }
        if s.contains("T"), s.count >= 15 {
            let h = Int(s.dropFirst(9).prefix(2)) ?? 0, mi = Int(s.dropFirst(11).prefix(2)) ?? 0, se = Int(s.dropFirst(13).prefix(2)) ?? 0
            return LocalDT(y, mo, d, h, mi, se)
        }
        return LocalDT(y, mo, d)
    }
    private static func parseTimeValue(_ value: String, fallback: IcalZone, allDay: Bool) -> ParsedTime {
        let s = value.trimmingCharacters(in: .whitespaces)
        if s.hasSuffix("Z"), let l = parseLocal(String(s.dropLast())) { return ParsedTime(allDay: false, local: l, zone: IanaZone(zone: TimeZone(secondsFromGMT: 0)!)) }
        if let l = parseLocal(s) { return ParsedTime(allDay: allDay && !s.contains("T"), local: l, zone: allDay ? IanaZone(zone: TimeZone(secondsFromGMT: 0)!) : fallback) }
        return ParsedTime(allDay: allDay, local: LocalDT(1970, 1, 1), zone: fallback)
    }
    private static func zoneFor(_ tzid: String?, _ zones: [String: IcalZone], _ here: TimeZone) -> IcalZone {
        guard let tzid, !tzid.isEmpty else { return IanaZone(zone: here) }
        let cleaned = String(tzid.trimmingCharacters(in: .whitespaces).drop { $0 == "/" })
        if let z = zones[tzid] ?? zones[cleaned] { return z }
        if let id = TimeZone(identifier: tzid.trimmingCharacters(in: .whitespaces)) { return IanaZone(zone: id) }
        if let id = TimeZone(identifier: cleaned) { return IanaZone(zone: id) }
        let pattern = /(Africa|America|Antarctica|Asia|Atlantic|Australia|Europe|Indian|Pacific|Etc)\/[A-Za-z0-9_+\-]+(\/[A-Za-z0-9_+\-]+)?/
        if let m = cleaned.firstMatch(of: pattern), let id = TimeZone(identifier: String(m.0)) { return IanaZone(zone: id) }
        return IanaZone(zone: here)
    }
    private static func readTime(_ p: Prop, _ zones: [String: IcalZone], _ here: TimeZone, _ forceAllDay: Bool = false) -> ParsedTime? {
        let value = p.value.trimmingCharacters(in: .whitespaces)
        guard !value.isEmpty else { return nil }
        let allDay = forceAllDay || p.params["VALUE"]?.uppercased() == "DATE" || (value.count == 8 && !value.contains("T"))
        if allDay {
            guard let d = parseLocal(value) else { return nil }
            return ParsedTime(allDay: true, local: LocalDT(d.year, d.month, d.day), zone: IanaZone(zone: TimeZone(secondsFromGMT: 0)!))
        }
        if value.hasSuffix("Z") {
            guard let l = parseLocal(String(value.dropLast())) else { return nil }
            return ParsedTime(allDay: false, local: l, zone: IanaZone(zone: TimeZone(secondsFromGMT: 0)!))
        }
        guard let l = parseLocal(value) else { return nil }
        return ParsedTime(allDay: false, local: l, zone: zoneFor(p.params["TZID"], zones, here))
    }
    private static func readEvent(_ c: Node, zones: [String: IcalZone], here: TimeZone) -> Ev? {
        guard let sp = c["DTSTART"], let start = readTime(sp, zones, here) else { return nil }
        let end = c["DTEND"].flatMap { readTime($0, zones, here, start.allDay) }
        let dur = c["DURATION"].flatMap { parseDuration($0.value) }
        let endLocal: LocalDT? = end?.local ?? dur.flatMap { d in
            let base = start.allDay ? (TimeZone(secondsFromGMT: 0)!) : TimeZone(secondsFromGMT: 0)!
            return start.local.instant(in: base).map { Date(timeIntervalSince1970: $0.timeIntervalSince1970 + d) }.flatMap { LocalDT(date: $0, zone: base) }
        } ?? (start.allDay ? start.local.adding(days: 1, in: TimeZone(secondsFromGMT: 0)!) : nil)
        let duration: TimeInterval? = start.allDay ? nil : {
            if let end { return max(0, end.zone.instant(end.local).timeIntervalSince(start.zone.instant(start.local))) }
            if let dur, dur > 0 { return dur }
            return nil
        }()
        return Ev(
            uid: unescape(c["UID"]?.value ?? "").trimmingCharacters(in: .whitespaces),
            title: unescape(c["SUMMARY"]?.value ?? ""), place: unescape(c["LOCATION"]?.value ?? ""), notes: unescape(c["DESCRIPTION"]?.value ?? ""),
            allDay: start.allDay, start: start.local, end: endLocal, duration: duration, zone: start.zone, endZone: end?.zone,
            rrule: c["RRULE"]?.value ?? "",
            rdates: c.all("RDATE").flatMap { p in p.value.split(separator: ",").compactMap { v in readTime(Prop(name: p.name, params: p.params, value: String(v)), zones, here, start.allDay) } },
            exdates: c.all("EXDATE").flatMap { p in p.value.split(separator: ",").compactMap { v in readTime(Prop(name: p.name, params: p.params, value: String(v)), zones, here, start.allDay) } },
            recurrenceId: c["RECURRENCE-ID"].flatMap { readTime($0, zones, here, start.allDay) },
            cancelled: c["STATUS"]?.value.uppercased() == "CANCELLED",
            transparent: c["TRANSP"]?.value.uppercased() == "TRANSPARENT",
            sequence: Int(c["SEQUENCE"]?.value.trimmingCharacters(in: .whitespaces) ?? "") ?? 0
        )
    }
    private static func parseDuration(_ s: String) -> TimeInterval? {
        guard let m = s.trimmingCharacters(in: .whitespaces).uppercased().firstMatch(of: /^([+-])?P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$/) else { return nil }
        let sign = m.1 == "-" ? -1.0 : 1.0
        let days = Double(Int(m.2 ?? "") ?? 0) * 7 + Double(Int(m.3 ?? "") ?? 0)
        let secs = Double(Int(m.4 ?? "") ?? 0) * 3600 + Double(Int(m.5 ?? "") ?? 0) * 60 + Double(Int(m.6 ?? "") ?? 0)
        return sign * (days * 86_400 + secs)
    }
    static func unescape(_ s: String) -> String {
        var out = "", i = s.startIndex
        while i < s.endIndex {
            let ch = s[i]
            if ch == "\\" {
                let n = s.index(after: i)
                if n < s.endIndex {
                    let c = s[n]
                    switch c { case "n", "N": out.append("\n"); case "t": out.append("\t"); default: out.append(c) }
                    i = s.index(after: n); continue
                }
            }
            out.append(ch); i = s.index(after: i)
        }
        return out
    }
    static func uidOf(_ ics: String) -> String {
        guard let root = parseRoot(ics), let first = root.children.first(where: { $0.name == "VEVENT" }) else { return "" }
        return unescape(first["UID"]?.value ?? "").trimmingCharacters(in: .whitespaces)
    }
}

/// Serializes one event as an RFC 5545 VCALENDAR for a CalDAV PUT.
nonisolated enum IcalWrite {
    static func trigger(_ minutes: Int) -> String { "TRIGGER:\(minutes < 0 ? "" : "-")PT\(abs(minutes))M" }
    static func event(uid: String, title: String, begin: Date, end: Date, allDay: Bool, place: String, notes: String, zone: TimeZone = .current, remind: Int? = nil) -> String {
        func escape(_ s: String) -> String { s.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\n", with: "\\n").replacingOccurrences(of: ",", with: "\\,").replacingOccurrences(of: ";", with: "\\;") }
        func stamp(_ d: Date) -> String {
            var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(secondsFromGMT: 0)!
            let p = c.dateComponents([.year, .month, .day, .hour, .minute, .second], from: d)
            return String(format: "%04d%02d%02dT%02d%02d%02dZ", p.year!, p.month!, p.day!, p.hour!, p.minute!, p.second!)
        }
        func local(_ d: Date) -> String {
            var c = Calendar(identifier: .gregorian); c.timeZone = zone
            let p = c.dateComponents([.year, .month, .day, .hour, .minute, .second], from: d)
            return String(format: "%04d%02d%02dT%02d%02d%02d", p.year!, p.month!, p.day!, p.hour!, p.minute!, p.second!)
        }
        // A whole day is the day of the person, who may be a day ahead of UTC or behind it.
        func day(_ d: Date, plus: Int = 0) -> String {
            var c = Calendar(identifier: .gregorian); c.timeZone = zone
            let d = c.date(byAdding: .day, value: plus, to: d)!
            let p = c.dateComponents([.year, .month, .day], from: d)
            return String(format: "%04d%02d%02d", p.year!, p.month!, p.day!)
        }
        let start: String, stop: String
        if allDay {
            start = "DTSTART;VALUE=DATE:\(day(begin))"
            stop = "DTEND;VALUE=DATE:\(day(max(begin, end - 1), plus: 1))"
        } else {
            let e = max(end, begin.addingTimeInterval(1))
            start = "DTSTART;TZID=\(zone.identifier):\(local(begin))"
            stop = "DTEND;TZID=\(zone.identifier):\(local(e))"
        }
        var out = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Caboose//EN\r\nBEGIN:VEVENT\r\n"
        out += "UID:\(uid)\r\nDTSTAMP:\(stamp(.now))\r\n\(start)\r\n\(stop)\r\nSUMMARY:\(escape(title))\r\n"
        if !place.isEmpty { out += "LOCATION:\(escape(place))\r\n" }
        if !notes.isEmpty { out += "DESCRIPTION:\(escape(notes))\r\n" }
        if let m = remind { out += "BEGIN:VALARM\r\nACTION:DISPLAY\r\nDESCRIPTION:\(escape(title))\r\n\(trigger(m))\r\nEND:VALARM\r\n" }
        out += "END:VEVENT\r\nEND:VCALENDAR\r\n"
        return out
    }
    /// The same with `EventPlan.none` for a calendar that says it gives none.
    static func usual(alarm: String) -> Int? { minutes(alarm: alarm) ?? (alarm.firstMatch(of: /(?im)^ACTION:NONE/) == nil ? nil : EventPlan.none) }
    /// How many minutes before the start the first reminder of `alarm` comes, a VALARM as a server states its default. Nil when it has none.
    static func minutes(alarm: String) -> Int? {
        for a in alarm.components(separatedBy: "BEGIN:VALARM").dropFirst() where a.firstMatch(of: /(?im)^ACTION:NONE/) == nil {
            guard let m = a.firstMatch(of: /(?im)^TRIGGER((?:;[^:\r\n]*)?):([+-]?)P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?\s*$/), !m.1.uppercased().contains("RELATED=END") else { continue }
            func n(_ s: Substring?) -> Int { s.flatMap { Int($0) } ?? 0 }
            let all = n(m.3) * 10_080 + n(m.4) * 1_440 + n(m.5) * 60 + n(m.6)
            return m.2 == "-" ? all : -all
        }
        return nil
    }
}
