import Foundation

/// The times that the person changed on the card of a call, from what the model had asked for to what was saved. The model knows its own call best
/// and says that time, though the result beside it names the right one. The Android app does the same, and both read `moved-times.json`.
nonisolated enum MovedTimes {
    /// Minutes after midnight, by those of the call, in the order of the call.
    typealias Moves = [(was: Int, now: Int)]
    private static let iso = Finder(#"^\d{4}-\d{2}-\d{2}[T ](\d{2}):(\d{2})"#)
    private static func at(_ e: JSON?) -> Int? { e?.text.flatMap { iso.groups($0).first }.flatMap { g in g[1].flatMap { Int($0) }.flatMap { h in g[2].flatMap { Int($0) }.map { 60 * h + $0 } } } }

    /// An event without an end takes an hour, as the card says.
    static func of(_ call: JSON, _ ran: JSON) -> Moves {
        var out: Moves = []
        func put(_ a: Int?, _ b: Int?) { if let a, let b, !out.contains(where: { $0.was == a }) { out.append((a, b)) } }
        func end(_ o: JSON) -> Int? { at(o["end"]) ?? at(o["start"]).map { ($0 + 60) % 1_440 } }
        func walk(_ a: JSON?, _ b: JSON?) {
            if let x = a?.items, let y = b?.items { if x.count == y.count { zip(x, y).forEach { walk($0, $1) } } }
            else if let a, let b, let f = a.fields, b.fields != nil {
                walk(a["start"], b["start"]); f.forEach { walk($0.value, b[$0.key]) }
                if a["start"] != nil { put(end(a), end(b)) }
            } else { put(at(a), at(b)) }
        }
        walk(call, ran)
        return out.allSatisfy { $0.was == $0.now } ? [] : out
    }

    private static let hours = "one two three four five six seven eight nine ten eleven twelve".split(separator: " ").map(String.init)
    private static let clock = try! NSRegularExpression(pattern: #"(?i)(?<![\d:.+-])(?:(\d{1,2}):(\d{2})(?::\d{2})?(?:\s?([ap])(?:\.m\.|m\b))?|(\d{1,2})(?:[.](\d{2}))?\s?(?:([ap])(?:\.m\.|m\b)|(uhr)\b)|("#
        + hours.joined(separator: "|") + #")\s+(?:([ap])(?:\.m\.|m\b)|o['’]clock|in the (morning|afternoon|evening))|(noon|midday))(?!:?\d)"#)

    private typealias Said = (at: NSRange, minutes: [Int], how: String)
    private static func times(_ words: String) -> [Said] {
        let text = words as NSString
        return clock.matches(in: words, range: NSRange(location: 0, length: text.length)).map { m in
            func g(_ i: Int) -> String { m.range(at: i).location == NSNotFound ? "" : text.substring(with: m.range(at: i)).lowercased() }
            let noon = !g(11).isEmpty, half = [g(3), g(6), g(9)].joined() + (g(10).isEmpty ? "" : g(10) == "morning" ? "a" : "p")
            let h = noon ? 12 : Int(g(1) + g(4)) ?? (hours.firstIndex(of: g(8)) ?? 0) + 1, n = 60 * h + (Int(g(2) + g(5)) ?? 0)
            let minutes = noon ? [n] : half == "a" ? [n % 720] : half == "p" ? [n % 720 + 720] : g(8).isEmpty ? [n] : [n % 720, n % 720 + 720]
            return (m.range, minutes, !g(7).isEmpty ? " Uhr" : !half.isEmpty && g(8).isEmpty ? "m" : "")
        }
    }

    /// Whether `answer` names a time that `before` does not have, though that names one or an event for all day. "Reminder set for tomorrow at 18:00", of the one that is
    /// set for 08:00, passed as talk of the old one.
    static func other(_ answer: String, _ before: String) -> Bool {
        let there = Set(times(before).flatMap(\.minutes).map { $0 % 720 })
        return (!there.isEmpty || before.contains(", all day")) && times(answer).contains { there.isDisjoint(with: $0.minutes.map { $0 % 720 }) }
    }

    /// What a voice model is told below what its look-up `found` when it had `asked` with a time that is not there. It heard "a quarter past
    /// seven" as 7:30, the event stood at 19:15 by the words written down, and it told its own 7:30. It cannot count to twelve either:
    /// 16:45 was told as 3:45 PM in five of five, so a call with AM or PM gets the times that way.
    static func misheard(_ asked: String, _ found: String) -> String? {
        let there = Set(times(found).flatMap(\.minutes).map { $0 % 720 })
        let off = there.isEmpty ? nil : times(asked).first { there.isDisjoint(with: $0.minutes.map { $0 % 720 }) }, time = off.map { (asked as NSString).substring(with: $0.at) }
        var right: [String] = []
        if let off, off.how == "m" || (asked as NSString).substring(from: NSMaxRange(off.at)).range(of: "^ in the (morning|afternoon|evening)", options: [.regularExpression, .caseInsensitive]) != nil {
            for t in times(found) where t.how.isEmpty && t.minutes.count == 1 { let s = twelve(t.minutes[0]); if !right.contains(s), right.count < 3 { right.append(s) } }
        }
        // One appointment "in a week" was told as one for Monday, Tuesday and all days that the call had listed.
        let on = days(found), day = on.isEmpty ? nil : word.groups(asked).compactMap { $0[0] }.first { let d = days($0); return !d.isEmpty && d.isDisjoint(with: on) }
        let wrong = [day, time].compactMap(\.self)
        return wrong.isEmpty ? nil : "[Say the days and times as they stand here\(right.isEmpty ? "" : ", \(right.joined(separator: " and "))"), not the \(wrong.joined(separator: " or ")) of the call.]"
    }
    private static let word = Finder(#"\p{L}+"#)
    private static func days(_ text: String) -> Set<Int> { FolderDates.weekdays(text).union(FolderDates.openDays(text)) }

    /// `answer` with the times of `moved`, or nil when it names none of the old ones, or a new one beside it.
    static func fix(_ answer: String, _ moved: Moves) -> String? {
        guard let first = moved.first(where: { $0.was != $0.now })?.was else { return nil }
        let all = times(answer)
        // Once a right time is there, the old one is told beside it: "moved from 15:00 to 11:30". The new start can be the old end.
        let new = Set(moved.filter { $0.was != $0.now }.map(\.now)).subtracting(moved.map(\.was))
        if all.contains(where: { !new.isDisjoint(with: $0.minutes) }) || !all.contains(where: { $0.minutes.contains(first) }) { return nil }
        let out = NSMutableString(string: answer)
        for s in all.reversed() {
            guard let to = s.minutes.lazy.compactMap({ m in moved.first { $0.was == m && $0.now != m }?.now }).first else { continue }
            out.replaceCharacters(in: s.at, with: s.how == "m" ? twelve(to) : "\(two(to / 60)):\(two(to % 60))\(s.how)")
        }
        return out as String == answer ? nil : out as String
    }
    private static func twelve(_ m: Int) -> String { "\((m / 60 + 11) % 12 + 1):\(two(m % 60)) \(m < 720 ? "AM" : "PM")" }
    private static func two(_ n: Int) -> String { n < 10 ? "0\(n)" : "\(n)" }
}
