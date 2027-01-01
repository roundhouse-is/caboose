import Foundation

/// An event is in the time zone of the phone, unless a source names another one. A model fills in an offset that nobody named, and the event
/// is then hours off. So an offset at a time stays only when the person's words or what was read in this chat bear it out. The cases are
/// shared by both apps (`event-zones.json`).
nonisolated enum EventZones {
    static let seconds = 8.0
    private static let room = 6_000
    /// To copy the place is easy also for a small model. Asked right away whether the zone fits, one said yes to a dentist in no place at all.
    static let place = "Which words in the texts name the city, country, airport or time zone that this event is in or that its time is told for? Copy the shortest words that name it. "
        + "The name of a person, a restaurant, a class, a dish or a street is no such place. Most events have none: then answer none."
    /// Asked about the place that was copied, when it is not the city of the zone itself: Kyoto has the clocks of Tokyo, Hamburg not those of London.
    static let clocks = "Do clocks in this place show the same time as in the time zone that is named here?"

    /// An event with the zone that a model gave it, and the texts it may be from. `cities`: those that have such clocks.
    struct Asked: Sendable { var event: String, zone: String, cities: [String], texts: [String] }
    /// Whether the texts bear out the zone: true, false, or nil when no answer came.
    typealias Judge = (Asked) async -> Bool?

    /// `copy` answers with words of a text, `word` with yes or no; both get a question and its data.
    static func judge(_ q: Asked, copy: (String, String) async -> String?, word: (String, String) async -> DecideWord?) async -> Bool? {
        guard let said = await copy(place, JSON.obj(("event", .string(q.event)), ("texts", .array(q.texts.map { .string($0) }))).encoded) else { return nil }
        let name = said.trimmingCharacters(in: .whitespacesAndNewlines.union(.init(charactersIn: "\"'.")))
        guard !name.isEmpty, q.texts.contains(where: { $0.range(of: name, options: .caseInsensitive) != nil }) else { return false }
        if q.cities.contains(where: { name.range(of: $0, options: .caseInsensitive) != nil }) { return true }
        return await word(clocks, JSON.obj(("place", .string(name)), ("time zone", .string(q.zone))).encoded).map { $0 == .yes }
    }

    /// What tools read. What a calendar tool answered repeats the call and proves nothing.
    static func read(_ calls: [KeptCall]) -> [String] { calls.filter { ![EventPlan.name, CalendarChange.name, "device_info"].contains($0.name) }.map(\.result) }

    /// The call with each zone or offset left out that no source names. Every other call comes back as it is.
    static func settle(_ tool: String, _ a: Arguments, _ texts: () async -> [String], _ judge: Judge, here: TimeZone = .current) async -> Arguments {
        guard tool == EventPlan.name || tool == CalendarChange.name, let top = a.json.fields else { return a }
        let key = tool == EventPlan.name ? "events" : "changes", list = top.first { $0.key == key }?.value.items
        var read: [String]?, known: [String: Bool] = [:], changed = false, out: [JSON] = []
        for e in list ?? [a.json] {
            var strip: Set<String> = []
            let startText = e["start"]?.text ?? ""
            let startMatch = startText.firstMatch(of: offset)
            let rawZone = (e["zone"]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            func bear(_ there: TimeZone, _ day: Date, _ theirs: Date, _ id: String, allowWorked: Bool) async -> Bool {
                if read == nil { read = await texts() }
                let t = read ?? []
                if known[id] == nil {
                    if named(t, there, day) || (allowWorked && workedOut(t, theirs, day, here)) { known[id] = true }
                    else { known[id] = await judge(asked(e, there, day, t)) ?? placed(t, there, day) }
                }
                return known[id] == true
            }
            if let m = startMatch, let there = zone(String(m.1)), let day = When.date(plain(startText), zone: .gmt),
               let theirs = When.date(plain(startText), zone: there), theirs != When.date(plain(startText), zone: here) {
                let id = "\(there.secondsFromGMT())|\(startText)|\(e["title"]?.text ?? "")"
                if !(await bear(there, day, theirs, id, allowWorked: true)) { strip.insert("start") }
            }
            if !rawZone.isEmpty {
                let plainStart = plain(startText)
                let startStripped = strip.contains("start") || startMatch == nil
                if let there = try? EventPlan.resolveZone(rawZone, fallback: here),
                   let day = When.date(plainStart, zone: .gmt),
                   let theirs = When.date(plainStart, zone: there) {
                    if theirs == When.date(plainStart, zone: here) { strip.insert("zone") }
                    else if startStripped {
                        let id = "\(there.identifier)|\(plainStart)|\(e["title"]?.text ?? "")"
                        if !(await bear(there, day, theirs, id, allowWorked: false)) { strip.insert("zone") }
                    }
                }
            }
            // A flight ends in the zone where it lands.
            let endText = e["end"]?.text ?? ""
            if let m = endText.firstMatch(of: offset), let there = zone(String(m.1)), let day = When.date(plain(endText), zone: .gmt),
               let theirs = When.date(plain(endText), zone: there), theirs != When.date(plain(endText), zone: here) {
                if startMatch?.1 == m.1 {
                    if strip.contains("start") { strip.insert("end") }
                } else {
                    let id = "\(there.secondsFromGMT())|\(endText)|\(e["title"]?.text ?? "")"
                    if !(await bear(there, day, theirs, id, allowWorked: true)) { strip.insert("end") }
                }
            }
            guard !strip.isEmpty else { out.append(e); continue }
            changed = true
            let fields = (e.fields ?? []).compactMap { f -> JSON.Field? in
                if f.key == "zone", strip.contains("zone") { return nil }
                return strip.contains(f.key) ? .init(f.key, .string(plain(f.value.text ?? ""))) : f
            }
            out.append(.object(fields))
        }
        guard changed else { return a }
        return Arguments(json: list == nil ? out[0] : .object(top.map { $0.key == key ? .init(key, .array(out)) : $0 })) ?? a
    }

    private static var offset: Regex<(Substring, Substring)> { /T\d{2}:\d{2}(?::\d{2}(?:\.\d{1,9})?)?([Zz]|[+\-]\d{2}:?\d{2})$/ }
    private static func plain(_ s: String) -> String { s.firstMatch(of: offset).map { String(s[..<$0.1.startIndex]) } ?? s }
    private static func zone(_ s: String) -> TimeZone? {
        if s.lowercased() == "z" { return .gmt }
        let n = s.filter(\.isNumber); guard n.count == 4, let h = Int(n.prefix(2)), let m = Int(n.suffix(2)) else { return nil }
        return TimeZone(secondsFromGMT: (h * 60 + m) * (s.hasPrefix("-") ? -60 : 60))
    }
    private static func sign(_ z: TimeZone, _ day: Date) -> String { let m = z.secondsFromGMT(for: day) / 60; return String(format: "UTC%@%02d:%02d", m < 0 ? "-" : "+", abs(m) / 60, abs(m) % 60) }

    private static func asked(_ e: JSON, _ there: TimeZone, _ day: Date, _ texts: [String]) -> Asked {
        let cities = zones(there, day).map(city)
        return Asked(event: ["title", "start", "location"].compactMap { e[$0]?.text }.filter { !$0.isEmpty }.joined(separator: ", "),
                     zone: sign(there, day) + (cities.isEmpty ? "" : ", such as in " + cities.joined(separator: ", ")), cities: cities,
                     texts: near(texts, cities + [e["title"]?.text ?? ""]))
    }
    private static func city(_ z: TimeZone) -> String { (z.identifier.split(separator: "/").last.map(String.init) ?? "").replacing("_", with: " ") }
    /// An offset has no name, so it stands for well-known zones that have it on that day.
    private static func zones(_ z: TimeZone, _ day: Date) -> [TimeZone] { z.identifier.contains("/") ? [z] : known.filter { $0.secondsFromGMT(for: day) == z.secondsFromGMT(for: day) } }
    private static let known = ["Pacific/Honolulu", "America/Los_Angeles", "America/Denver", "America/Chicago", "America/New_York", "America/Sao_Paulo", "Atlantic/Azores", "Europe/London", "Europe/Lisbon", "Europe/Paris", "Europe/Athens", "Europe/Istanbul",
                                "Asia/Dubai", "Asia/Karachi", "Asia/Kolkata", "Asia/Bangkok", "Asia/Singapore", "Asia/Shanghai", "Asia/Tokyo", "Australia/Sydney", "Pacific/Auckland"].compactMap(TimeZone.init(identifier:))
    /// The newest texts, and of a long one the part around the first of `words` in it.
    private static func near(_ texts: [String], _ words: [String]) -> [String] {
        var left = room, out: [String] = []
        for t in texts.reversed() where !t.isBlank {
            let most = min(left, room / 2)
            guard most >= 200 else { break }
            let c = Array(t), at = words.lazy.filter { !$0.isEmpty }.compactMap { t.range(of: $0, options: .caseInsensitive).map { t.distance(from: t.startIndex, to: $0.lowerBound) } }.first ?? 0
            let from = c.count <= most ? 0 : min(max(at - most / 2, 0), c.count - most), part = String(c[from..<min(c.count, from + most)])
            left -= part.count; out.append(part)
        }
        return out.reversed()
    }

    /// Whether the model worked the time out, as 17:00Z for "9 am PT": no text has its hour, but one has the hour that it is here or in a
    /// zone that a text names. The time is right then, and only wrong without its offset. `day` is the clock's own time, kept in GMT.
    private static func workedOut(_ texts: [String], _ at: Date, _ day: Date, _ here: TimeZone) -> Bool {
        if said(texts, day, .gmt) { return false }
        return (known + [here]).contains { z in
            guard said(texts, at, z), let fixed = TimeZone(secondsFromGMT: z.secondsFromGMT(for: at)) else { return false }
            return z == here || named(texts, fixed, at) || placed(texts, fixed, at)
        }
    }
    /// Whether a text writes this hour, on a clock of 24 or of 12 hours, also as the 4 in "4 to 5 pm". The day in a date such as 2026-12-18 is none.
    private static func said(_ texts: [String], _ at: Date, _ zone: TimeZone) -> Bool {
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        let h = c.component(.hour, from: at), m = c.component(.minute, from: at)
        let rest = m == 0 ? "(?:[:.]00)?" : "[:.]" + String(format: "%02d", m)
        let full = "0?\(h)\(rest)(?![:.]?\\d)(?!\\s?[AaPp]\\.?[Mm])", half = "\((h + 11) % 12 + 1)\(rest)(?:\\D{1,5}\\d{1,2}(?:[:.]\\d{2})?)?\\s?\(h < 12 ? "[Aa]" : "[Pp]")\\.?[Mm]"
        // NSRegularExpression: Swift's own takes no look behind.
        guard let r = try? NSRegularExpression(pattern: "(?<![\\d:.])(?<!\\d-)(?:\(full)|\(half))") else { return false }
        return texts.contains { r.firstMatch(in: $0, range: NSRange($0.startIndex..., in: $0)) != nil }
    }

    /// Whether a text writes a clock time with this offset behind it, or the name of a zone that has it: "10:00 ET", "9 am PT", "New York time", "UTC+9".
    static func named(_ texts: [String], _ zone: TimeZone, _ day: Date) -> Bool {
        let by = zone.secondsFromGMT(for: day) / 60, all = zones(zone, day), us = Locale(identifier: "en_US")
        let styles: [NSTimeZone.NameStyle] = [.shortStandard, .shortDaylightSaving]
        let names: [String] = all.flatMap { z in styles.compactMap { z.localizedName(for: $0, locale: us) } }
        let short: [String] = names.filter { (2...5).contains($0.count) && $0.allSatisfy { ("A"..."Z").contains($0) } }
        let american: [String] = short.filter { $0.count == 3 && ($0.hasSuffix("ST") || $0.hasSuffix("DT")) }.map { String($0.prefix(1)) + "T" }
        let signs = Set<String>(short + american + (by == 0 ? ["UTC", "GMT"] : []))
        let clock = signs.isEmpty ? nil : try? Regex("\\d\\s*(?:[AaPp]\\.?[Mm]\\.?|h|Uhr|o'clock)?\\s*\\(?(?:\(signs.sorted().joined(separator: "|")))\\b(?!\\s?[+\\-\u{2212}]\\d)")
        let place = cities(all, " time")
        return texts.contains { t in
            if let clock, t.contains(clock) { return true }
            if let place, t.contains(place) { return true }
            if zone.identifier.contains("/"), t.contains(zone.identifier) { return true }
            return t.matches(of: /\b(?:UTC|GMT)\s?([+\-−])(\d{1,2})(?::?(\d{2}))?\b/).contains { m in
                let minutes = (Int(m.2) ?? 0) * 60 + (m.3.flatMap { Int($0) } ?? 0)
                return (m.1 == "+" ? minutes : -minutes) == by
            }
        }
    }
    /// The last way, when no model could say: a text has the city of such a zone.
    private static func placed(_ texts: [String], _ zone: TimeZone, _ day: Date) -> Bool { cities(zones(zone, day), "").map { r in texts.contains { $0.contains(r) } } ?? false }
    private static func cities(_ l: [TimeZone], _ after: String) -> Regex<AnyRegexOutput>? { l.isEmpty ? nil : try? Regex("\\b(?:\(l.map(city).joined(separator: "|")))\(after)\\b").ignoresCase() }
}
