import Foundation

/// The day that an answer says of the one thing that was set in its turn, against the day of the call. A model says "tomorrow, Monday" on a
/// Saturday. The names come from the phone's language data. The Android app does the same, and both read `due-day.json`.
nonisolated enum DueDay {
    /// The names of the days in one language, the week from Sunday. `near` is today and tomorrow.
    struct Names { let week: [String], near: [String], months: [[String]] }

    static func names(_ language: String) -> Names {
        let l = Locale(identifier: language), f = DateFormatter(), r = RelativeDateTimeFormatter()
        f.locale = l; r.locale = l; r.dateTimeStyle = .named
        let lists: [[String]] = [f.monthSymbols, f.standaloneMonthSymbols, f.shortMonthSymbols]
        return Names(week: f.weekdaySymbols, near: (0...1).map { r.localizedString(from: DateComponents(day: $0)) },
                     months: (0..<12).map { i in lists.compactMap { $0.indices.contains(i) ? $0[i].trimmingCharacters(in: .init(charactersIn: ".")) : nil } })
    }

    /// The day a call is for, and its other words: a title can name another day. Nil when it has none, or none that is surely the phone's.
    struct Due { let day: Day, words: String }
    struct Day: Equatable {
        let year: Int, month: Int, day: Int
        var start: Date? { Calendar(identifier: .gregorian).date(from: DateComponents(year: year, month: month, day: day, hour: 12)) }
        init?(_ s: String) {
            let p = s.split(separator: "-").compactMap { Int($0) }
            guard p.count == 3 else { return nil }
            (year, month, day) = (p[0], p[1], p[2])
            guard start != nil else { return nil }
        }
        init(_ d: Date) { let c = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: d); (year, month, day) = (c.year ?? 1, c.month ?? 1, c.day ?? 1) }
    }
    private static let iso = Finder(#"^(\d{4}-\d{2}-\d{2})(?:[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?)?$"#)
    /// A call with more than one day says nothing for sure. A changed event has two true days, the old one and the new one.
    static func of(_ args: JSON) -> Due? {
        if args["changes"] != nil || args["id"] != nil && args["start"] != nil { return nil }
        var days: [Day] = [], words = ""
        func walk(_ e: JSON) {
            switch e {
            case .string(let s): if let d = iso.groups(s).first?[1].flatMap(Day.init) { if !days.contains(d) { days.append(d) } } else { words += s + "\n" }
            case .array(let l): l.forEach(walk)
            case .object(let l): l.forEach { walk($0.value) }
            default: break
            }
        }
        walk(args)
        return days.count == 1 ? Due(day: days[0], words: words) : nil
    }

    private enum Kind { case week, near, date }
    private struct Said { let at: NSRange, kind: Kind, right: Bool, instead: String }

    private static func finds(_ pattern: String, _ text: String) -> [NSTextCheckingResult] {
        (try? NSRegularExpression(pattern: pattern, options: .caseInsensitive))?.matches(in: text, range: NSRange(location: 0, length: (text as NSString).length)) ?? []
    }

    /// Whether `answer` names a day that `fix` would look at.
    static func names(_ answer: String, _ n: Names) -> Bool { (n.week + n.near + n.months.flatMap { $0 }).contains { !finds(#"(?<![\p{L}\d])"# + NSRegularExpression.escapedPattern(for: $0) + #"(?![\p{L}\d])"#, answer).isEmpty } }

    /// `answer` with the day of `due` in place of another one, or nil when nothing in it is wrong.
    static func fix(_ answer: String, _ due: Due, today: Day, names: Names) -> String? {
        let cal = Calendar(identifier: .gregorian), text = answer as NSString
        guard let to = due.day.start, let from = today.start, let ahead = cal.dateComponents([.day], from: from, to: to).day else { return nil }
        func word(_ w: String) -> String { #"(?<![\p{L}\d])"# + NSRegularExpression.escapedPattern(for: w) + #"(?![\p{L}\d])"# }
        func titled(_ w: String) -> Bool { !finds(word(w), due.words).isEmpty }
        let week = names.week[cal.component(.weekday, from: to) - 1]
        var all: [Said] = []
        for w in names.week where !titled(w) { all += finds(word(w), answer).map { Said(at: $0.range, kind: .week, right: w == week, instead: week) } }
        for (i, w) in names.near.enumerated() where !titled(w) {
            all += finds(word(w), answer).map { Said(at: $0.range, kind: .near, right: ahead == i, instead: names.near.indices.contains(ahead) ? names.near[ahead] : week) }
        }
        let months = Dictionary(names.months.enumerated().flatMap { i, l in l.map { ($0.lowercased(), i + 1) } }) { a, _ in a }
        let month = months.keys.sorted { ($0.count, $0) > ($1.count, $1) }.map(NSRegularExpression.escapedPattern).joined(separator: "|"), own = names.months[due.day.month - 1][0]
        for m in finds(#"(?<![\p{L}\d])(?:(\d{1,2})(\.|st|nd|rd|th)?(\s+(?:of |de )?)("# + month + ")|(" + month + #")(\.?\s+)(\d{1,2})(st|nd|rd|th)?)(?![\p{L}\d:])"#, answer) {
            func g(_ i: Int) -> String { m.range(at: i).location == NSNotFound ? "" : text.substring(with: m.range(at: i)) }
            if titled(text.substring(with: m.range)) { continue }
            let first = !g(1).isEmpty, n = Int(g(first ? 1 : 7)), mon = months[g(first ? 4 : 5).lowercased()]
            all.append(Said(at: m.range, kind: .date, right: n == due.day.day && mon == due.day.month, instead: first ? "\(due.day.day)\(g(2) == "." ? "." : "")\(g(3))\(own)" : "\(own) \(due.day.day)"))
        }
        guard all.contains(where: { !$0.right }) else { return nil }
        all.sort { $0.at.location < $1.at.location }
        // Words that stand together are one day. Where one of them is right, the others are about something else.
        var days: [[Said]] = []
        for s in all {
            if let last = days.last?.last, last.at.upperBound <= s.at.location,
               !finds(#"^[\s,(]*(?:\p{L}{1,3}\.?\s+)?$"#, text.substring(with: NSRange(location: last.at.upperBound, length: s.at.location - last.at.upperBound))).isEmpty {
                days[days.count - 1].append(s)
            } else { days.append([s]) }
        }
        if days.contains(where: { $0.allSatisfy(\.right) }) { return nil }
        let day = days[0], out = NSMutableString(string: answer)
        func big(_ at: Int) -> Bool { text.substring(with: text.rangeOfComposedCharacterSequence(at: at)).first?.isUppercase == true }
        func capital(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }
        for (i, s) in day.enumerated().reversed() where !s.right {
            // "Tomorrow, Monday" with neither tomorrow nor today to say keeps the name of the day alone.
            if s.kind == .near, s.instead == week, day.contains(where: { $0.kind == .week }) {
                if i < day.count - 1 {
                    out.deleteCharacters(in: NSRange(location: s.at.location, length: day[i + 1].at.location - s.at.location))
                    if big(s.at.location) { let r = NSRange(location: s.at.location, length: 1); out.replaceCharacters(in: r, with: out.substring(with: r).uppercased()) }
                } else { let b = day[i - 1].at.upperBound; out.deleteCharacters(in: NSRange(location: b, length: s.at.upperBound - b)) }
                continue
            }
            out.replaceCharacters(in: s.at, with: big(s.at.location) ? capital(s.instead) : s.instead)
        }
        return out as String
    }
}
