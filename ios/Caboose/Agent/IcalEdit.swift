import Foundation

/// Changes one event in the iCalendar text that a server holds. Everything that Caboose does not change stays as it was written: the repeat, the
/// people, the alarms and what other apps keep there. The cases are shared with the Android app, see `calendar-change.json`.
nonisolated enum IcalEdit {
    /// The lines of one event, each as the server has it, with its folds. Those of an alarm in it are not its own.
    private final class Block {
        var lines: [String]
        init(_ l: [String]) { lines = l }
        private var own: [Int] {
            var deep = 0
            return lines.indices.filter { i in
                let l = lines[i].uppercased()
                if l.hasPrefix("END:") { deep -= 1; return false }
                if l.hasPrefix("BEGIN:") { deep += 1; return false }
                return deep == 1
            }
        }
        private static func name(_ l: String) -> String { l.prefix { $0 != ":" && $0 != ";" }.uppercased() }
        func all(_ name: String) -> [String] { own.map { flat(lines[$0]) }.filter { Self.name($0) == name } }
        func one(_ name: String) -> String? { all(name).first }
        func drop(_ names: String...) { for i in own.reversed() where names.contains(Self.name(flat(lines[i]))) { lines.remove(at: i) } }
        func set(_ name: String, _ line: String) {
            if let at = own.first(where: { Self.name(flat(lines[$0])) == name }) { lines[at] = fold(line) } else { lines.insert(fold(line), at: 1) }
        }
    }
    private enum Part { case line(String), event(Block) }

    /// Each line with its folds, as they are.
    private static func unfold(_ ics: String) -> [String] {
        var out: [String] = []
        for l in ics.replacingOccurrences(of: "\r\n", with: "\n").components(separatedBy: "\n") where !l.isEmpty {
            if l.hasPrefix(" ") || l.hasPrefix("\t"), !out.isEmpty { out[out.count - 1] += "\n" + l } else { out.append(l) }
        }
        return out
    }
    private static func flat(_ l: String) -> String { l.replacingOccurrences(of: "\n ", with: "").replacingOccurrences(of: "\n\t", with: "") }
    /// Lines of more than 75 bytes are folded, and never within a letter.
    private static func fold(_ l: String) -> String {
        var out = "", size = 0
        for u in l.unicodeScalars {
            let n = String(u).utf8.count
            if size + n > 74 { out += "\n "; size = 1 }
            out.unicodeScalars.append(u); size += n
        }
        return out
    }
    private static func escape(_ s: String) -> String {
        s.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\n", with: "\\n").replacingOccurrences(of: ",", with: "\\,").replacingOccurrences(of: ";", with: "\\;")
    }
    /// The parameters and the value, apart at the first colon that stands in no quotes.
    private static func split(_ l: String) -> (head: String, value: String) {
        var quoted = false
        for i in l.indices { if l[i] == "\"" { quoted.toggle() } else if l[i] == ":", !quoted { return (String(l[..<i]), String(l[l.index(after: i)...])) } }
        return (l, "")
    }
    private static func value(_ l: String) -> String { split(l).value }
    private static func param(_ l: String, _ name: String) -> String {
        var parts: [String] = [""], quoted = false
        for c in split(l).head { if c == "\"" { quoted.toggle() } else if c == ";", !quoted { parts.append("") } else { parts[parts.count - 1].append(c) } }
        return parts.dropFirst().first { $0.uppercased().hasPrefix(name + "=") }.map { String($0.dropFirst(name.count + 1)) } ?? ""
    }

    private static func parts(_ lines: [String]) throws -> [Part] {
        var out: [Part] = [], open: Block?
        for l in lines {
            if l.uppercased() == "BEGIN:VEVENT" { open = Block([]) }
            if let open { open.lines.append(l) } else { out.append(.line(l)) }
            if l.uppercased() == "END:VEVENT" {
                guard let b = open else { throw ToolFault("The calendar has this event in a form that Caboose cannot change.") }
                out.append(.event(b)); open = nil
            }
        }
        return out
    }
    private static func events(_ p: [Part]) -> [Block] { p.compactMap { if case .event(let b) = $0 { b } else { nil } } }

    /// The time zones of one text: that of a line, and the one of the person.
    private struct Zones {
        let ics: String, here: TimeZone
        func of(_ like: String) -> IcalZone { Ical.zone(ics, param(like, "TZID"), here) }
    }
    private static func stamp(_ d: Date, _ z: IcalZone) -> String { stamp(z.local(d)) }
    private static func stamp(_ p: LocalDT) -> String { String(format: "%04d%02d%02dT%02d%02d%02d", p.year, p.month, p.day, p.hour, p.minute, p.second) }
    /// A time in the form that `like` has, so that a repeat goes on in its own time zone. A whole day is one of `here`.
    private static func time(_ name: String, _ like: String, _ d: Date, allDay: Bool, _ zones: Zones) -> String {
        if allDay { return "\(name);VALUE=DATE:" + stamp(d, IanaZone(zone: zones.here)).prefix(8) }
        if value(like).hasSuffix("Z") || param(like, "VALUE").uppercased() == "DATE" { return "\(name):\(stamp(d, IanaZone(zone: .gmt)))Z" }
        let t = param(like, "TZID")
        return name + (t.isEmpty ? "" : ";TZID=" + (t.contains { ":;,".contains($0) } ? "\"\(t)\"" : t)) + ":" + stamp(d, zones.of(like))
    }
    private static func read(_ l: String, _ zones: Zones) -> Date? {
        let v = value(l)
        return local(v).map { (v.hasSuffix("Z") ? IanaZone(zone: .gmt) : v.contains("T") ? zones.of(l) : IanaZone(zone: zones.here)).instant($0) }
    }
    private static func local(_ v: String) -> LocalDT? {
        let n = v.filter(\.isNumber).compactMap(\.wholeNumberValue)
        func num(_ a: Int, _ b: Int) -> Int { n[a..<b].reduce(0) { $0 * 10 + $1 } }
        guard n.count == 8 || n.count == 14 else { return nil }
        return n.count == 8 ? LocalDT(num(0, 4), num(4, 6), num(6, 8)) : LocalDT(num(0, 4), num(4, 6), num(6, 8), num(8, 10), num(10, 12), num(12, 14))
    }
    /// iCloud has a path as the value and the address beside it.
    private static func person(_ l: String) -> String {
        let v = value(l).lowercased(), mail = param(l, "EMAIL").lowercased()
        return !v.contains("@") && !mail.isEmpty ? mail : v.hasPrefix("mailto:") ? String(v.dropFirst(7)) : v
    }
    /// The last day of a repeat, moved as its days are, or the last of them would be over the end.
    private static func ended(_ rule: String, _ move: (Date) -> Date, _ moveLocal: (LocalDT) -> LocalDT) -> String {
        guard let m = rule.firstMatch(of: /UNTIL=(\d{8}T\d{6})(Z?)/), let l = local(String(m.1)) else { return rule }
        let gmt = IanaZone(zone: .gmt), new = m.2.isEmpty ? stamp(moveLocal(l)) : stamp(move(gmt.instant(l)), gmt)
        return rule.replacingCharacters(in: m.range, with: "UNTIL=\(new)\(m.2)")
    }

    /// `own` are the addresses of the person.
    static func facts(_ ics: String, own: Set<String>) -> EventFacts {
        guard let all = try? events(parts(unfold(ics))), let main = all.first(where: { $0.one("RECURRENCE-ID") == nil }) ?? all.first else { return EventFacts() }
        let me = Set(own.map { $0.lowercased() }), guests = Set(main.all("ATTENDEE").map(person)).subtracting(me)
        let host = guests.isEmpty ? nil : main.one("ORGANIZER").flatMap { me.contains(person($0)) ? nil : $0 }
        return EventFacts(repeats: main.one("RRULE") != nil || main.one("RDATE") != nil, changed: all.count - 1 + main.all("EXDATE").count, guests: guests.count, host: host.map { param($0, "CN").isEmpty ? person($0) : param($0, "CN") } ?? "",
                          fixed: main.one("RDATE") != nil || main.one("RRULE")?.uppercased().contains(/BY(HOUR|MINUTE|SECOND)=/) == true)
    }

    /// The names of the other people.
    static func people(_ ics: String, own: Set<String>) -> [String] {
        guard let all = try? events(parts(unfold(ics))), let main = all.first(where: { $0.one("RECURRENCE-ID") == nil }) ?? all.first else { return [] }
        var seen = Set(own.map { $0.lowercased() })
        return main.all("ATTENDEE").filter { seen.insert(person($0)).inserted }.map { param($0, "CN").isEmpty ? person($0) : param($0, "CN") }
    }

    /// `ics` with `was` as `now`, or without it when that is nil. Nil when nothing of the event is left, so it is deleted whole. `all`: every day of
    /// a series. `remind`: the new reminder in minutes or `EventPlan.none`, nil when it stays.
    static func change(_ ics: String, _ was: Occurrence, _ now: Occurrence?, all: Bool, _ here: TimeZone, remind: Int? = nil) throws -> String? {
        var parts = try parts(unfold(ics))
        let events = events(parts)
        let zones = Zones(ics: ics, here: here), timed = now.map { was.begin != $0.begin || was.end != $0.end || was.allDay != $0.allDay } ?? false
        guard let main = events.first(where: { $0.one("RECURRENCE-ID") == nil }) else {
            // The person was invited to single days of a series, and only those are here.
            guard let e = events.first(where: { $0.one("DTSTART").flatMap { read($0, zones) } == was.begin }) ?? (events.count == 1 ? events[0] : nil) else { throw ToolFault("That event is no longer in the calendar.") }
            guard let now else {
                parts.removeAll { if case .event(let b) = $0 { b === e } else { false } }
                return events.count == 1 ? nil : text(parts)
            }
            words(e, was, now); ring(e, remind, now)
            if timed, let start = e.one("DTSTART") { times(e, start, now.begin, now.end, allDay: now.allDay, zones) }
            return text(parts)
        }
        guard let start = main.one("DTSTART") else { throw ToolFault("The calendar has this event without a start, so Caboose cannot change it.") }
        let repeats = main.one("RRULE") != nil || main.one("RDATE") != nil
        var own = Calendar(identifier: .gregorian)
        own.timeZone = .gmt
        let place = value(start).hasSuffix("Z") ? IanaZone(zone: .gmt) : zones.of(start)
        /// The clocks of the series, as a moment of GMT to count with.
        func clock(_ d: Date) -> Date { IanaZone(zone: .gmt).instant(place.local(d)) }
        func moment(_ d: Date) -> Date { place.instant(LocalDT(date: d, zone: .gmt)!) }
        if !repeats || all {
            guard let now else { return nil }
            if repeats, timed, facts(ics, own: []).fixed || facts(ics, own: []).changed > 0 || was.allDay || now.allDay || !own.isDate(clock(was.begin), inSameDayAs: clock(now.begin)) { throw EventEdits.fixed }
            words(main, was, now); ring(main, remind, now)
            if timed {
                var first = now.begin
                if repeats {
                    let by = clock(now.begin).timeIntervalSince(clock(was.begin))
                    first = moment(clock(read(start, zones) ?? was.begin) + by)
                    if by != 0, let rule = main.one("RRULE") { main.set("RRULE", ended(rule, { moment(clock($0) + by) }, { LocalDT(date: IanaZone(zone: .gmt).instant($0) + by, zone: .gmt)! })) }
                }
                times(main, start, first, first + now.end.timeIntervalSince(now.begin), allDay: now.allDay, zones)
            }
            return text(parts)
        }
        // A day that was changed alone before has its own text.
        let alone = events.first { e in e.one("RECURRENCE-ID") != nil && e.one("DTSTART").flatMap { read($0, zones) } == was.begin }
        guard let now else {
            let day = alone?.one("RECURRENCE-ID").map(split)
            if let alone { parts.removeAll { if case .event(let b) = $0 { b === alone } else { false } } }
            main.lines.insert(day.map { "EXDATE" + $0.head.dropFirst("RECURRENCE-ID".count) + ":" + $0.value } ?? time("EXDATE", start, was.begin, allDay: was.allDay, zones), at: 1)
            count(main)
            return text(parts)
        }
        let e = alone ?? Block(main.lines)
        if alone == nil {
            e.drop("RRULE", "RDATE", "EXDATE", "EXRULE")
            e.set("RECURRENCE-ID", time("RECURRENCE-ID", start, was.begin, allDay: was.allDay, zones))
            let last = parts.lastIndex { if case .event = $0 { true } else { false } }!
            parts.insert(.event(e), at: last + 1)
        }
        words(e, was, now); times(e, start, now.begin, now.end, allDay: now.allDay, zones); ring(e, remind, now)
        return text(parts)
    }

    private static func words(_ e: Block, _ was: Occurrence, _ now: Occurrence) {
        if now.title != was.title { e.set("SUMMARY", "SUMMARY:" + escape(now.title)) }
        // The point on a map is that of the old place.
        if now.place != was.place { e.set("LOCATION", "LOCATION:" + escape(now.place)); e.drop("GEO", "X-APPLE-STRUCTURED-LOCATION") }
        if now.notes != was.notes { e.set("DESCRIPTION", "DESCRIPTION:" + escape(EventEdits.below(e.one("DESCRIPTION").map { Ical.unescape(value($0)) } ?? "", was, now))) }
        count(e)
    }
    /// One reminder in the place of those that are there.
    private static func ring(_ e: Block, _ minutes: Int?, _ now: Occurrence) {
        guard let minutes else { return }
        while let a = e.lines.firstIndex(where: { $0.uppercased() == "BEGIN:VALARM" }), let z = e.lines[a...].firstIndex(where: { $0.uppercased() == "END:VALARM" }) { e.lines.removeSubrange(a...z) }
        if minutes != EventPlan.none { e.lines.insert(contentsOf: ["BEGIN:VALARM", "ACTION:DISPLAY", fold("DESCRIPTION:" + escape(now.title)), IcalWrite.trigger(minutes), "END:VALARM"], at: e.lines.count - 1) }
    }
    private static func times(_ e: Block, _ like: String, _ begin: Date, _ end: Date, allDay: Bool, _ zones: Zones) {
        e.drop("DURATION")
        e.set("DTSTART", time("DTSTART", like, begin, allDay: allDay, zones)); e.set("DTEND", time("DTEND", like, end, allDay: allDay, zones))
    }
    /// The number of the version, by which another calendar knows that this one is newer.
    private static func count(_ e: Block) { e.set("SEQUENCE", "SEQUENCE:\((e.one("SEQUENCE").flatMap { Int(value($0)) } ?? 0) + 1)") }
    private static func text(_ parts: [Part]) -> String {
        parts.flatMap { p -> [String] in switch p { case .line(let l): [l]; case .event(let b): b.lines } }.map { $0.replacingOccurrences(of: "\n", with: "\r\n") + "\r\n" }.joined()
    }
}
