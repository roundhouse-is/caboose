import Foundation

/// A number as it was written, so that 1.50 keeps its zero.
nonisolated struct Amount: Equatable {
    let text: String
    init(_ s: String) {
        let minus = s.hasPrefix("-"), bare = (minus ? s.dropFirst() : s[...]).drop { $0 == "0" }
        text = (minus ? "-" : "") + (bare.isEmpty || bare.hasPrefix(".") ? "0" : "") + bare
    }
    init(_ n: Int) { self.init(String(n)) }
    var value: Decimal { Decimal(string: text, locale: Locale(identifier: "en_US_POSIX")) ?? 0 }
    /// The digits after the mark.
    var part: String { text.split(separator: ".").dropFirst().first.map(String.init) ?? "" }
    var whole: Amount { Amount(String(text.prefix { $0 != "." })) }
    var negative: Amount { Amount("-" + text) }
}

/// The words of one language. Nil means that the language has no word for it, and the text then stays as it is.
nonisolated protocol NumberWords {
    var locale: Locale { get }
    /// Also a decimal, with every digit after the mark said on its own.
    func cardinal(_ n: Amount) -> String
    func year(_ n: Int) -> String
    func ordinal(_ n: Int) -> String?
    /// The day of a date. Its ending can follow from the word `before` it: "am fünften Mai".
    func day(_ n: Int, before: String) -> String?
    /// "dollars" for the sign "$", in the form that goes with `n`.
    func currency(_ sign: String, _ n: Amount) -> String?
    /// "kilometers" for "km", in the form that goes with `n`.
    func unit(_ symbol: String, _ n: Amount) -> String?
    /// The mark of a decimal, as it is said: "point".
    var point: String { get }
    /// The word between the two ends of a range: "to".
    var to: String? { get }
    /// The word for a million and the like, as it starts in this language.
    var large: [String] { get }
}

/// Writes the numbers of a text as words, because some speech models stop or say another number at 1.6, 7:40, 1962 and even 42. A single
/// digit was always heard right, and its word could have the wrong gender, so it stays. When a form can mean two things, the reading that
/// keeps the digits in their order is taken, so the value that is heard is always the one that was written.
/// The rules and their cases are those of the Android app, see docs/architecture/speech.md.
nonisolated enum SpokenNumbers {
    private static let number = #"[0-9]+(?:[.,  ’'][0-9]+)*"#
    private static let signs = #"[$€£₹]"#
    // A part of a word, an address or a longer number is not a number of its own.
    private static let start = #"(?<![\p{L}\p{N}_@#/\\.,:-])"#
    private static let end = #"(?![\p{L}\p{N}_@\\]|[.,:/][0-9]|-[0-9])"#
    private static let units = #"%|°[CF]|[kcm]m[²³]?|m[²³]|[km]g|ml|km/h|mph|[KMGT]B|[kMGT]W|[kMG]?Wh|[kMG]Hz"#
    private static let minus = #"(?:(?<![\p{L}\p{N})])([-−])|"# + start + ")"

    private static let phone = Pattern(#"(?<![\p{L}\p{N}_@/.,:-])(?:\+[0-9]{1,3}|\(?0[0-9]{1,5}\)?|[0-9]{3})(?:[ -]\(?[0-9]{2,8}\)?){1,5}"# + end)
    private static let spaced = Pattern(start + #"[1-9][0-9]{0,2}(?: [0-9]{3})+(?=[.,][0-9]|"# + end + ")")
    private static let marker = Pattern(#"^[0-9]{1,3}\. "#)
    /// "12. Dezember" is an ordinal in many languages, and "the word with a full stop" would end the sentence.
    private static let dot = Pattern(start + #"[0-9]{1,2}\.(?=\s\p{L})"#)
    private static let iso = Pattern(start + "([0-9]{4})-([0-9]{2})-([0-9]{2})" + end)
    private static let dotted = Pattern(start + #"([0-9]{1,2})\.([0-9]{1,2})\.([0-9]{4})"# + end)
    private static let slashed = Pattern(start + "([0-9]{1,4})/([0-9]{1,2})/([0-9]{1,4})" + end)
    private static let clock = Pattern(start + "([0-9]{1,3}(?::[0-9]{1,3}){1,2})" + end + #"(?:\s*(Uhr|h)(?!\p{L}))?"#)
    private static let money = Pattern(#"(?<![\p{L}\p{N}_])("# + signs + #")\s?("# + number + #")(?:\s(\p{L}+))?"# + end + "|" + start + "(" + number + #")(?:\s(\p{L}+))?\s?("# + signs + ")(?![0-9])")
    private static let measured = Pattern(minus + "(" + number + #")\s?("# + units + #")(?![\p{L}\p{N}/])"#)
    private static let range = Pattern(start + "(" + number + #")\s?[-–]\s?("# + number + #")(?:\s?("# + units + "))?" + end)
    private static let nth = Pattern(start + #"([0-9]{1,6})(st|nd|rd|th)(?!\p{L})"#)
    private static let decade = Pattern(start + #"(1[0-9]|20)?([0-9]0)s(?!\p{L})"#)
    private static let plain = Pattern(minus + "(" + number + ")" + end)
    /// RTX4090, or 1080p.
    private static let named = Pattern(#"(?<![\p{N}_@/\\.,:-])(\p{L}{1,6}-?)?([0-9]{4,})(\p{L})?(?![\p{L}\p{N}_@/\\])"#)
    private static let long = Pattern(start + "[0-9]{4,}" + end)
    private static let wordBefore = Pattern(#"(\p{L}+)\s$"#)

    /// `w` is nil when the language is not known. Then only a long run of digits changes, to digits with a space between.
    static func of(_ text: String, _ w: (any NumberWords)?) -> String {
        guard text.contains(where: isDigit) else { return text }
        guard let w else { return long.replacing(text) { m in groups(m.groups[0]).map { $0.map(String.init).joined(separator: " ") }.joined(separator: ", ") } }
        return Reader(w).read(text)
    }

    private static func isDigit(_ c: Character) -> Bool { ("0"..."9").contains(c) }
    /// Groups of three, so that a long one has places to breathe, and no single digit at the end.
    private static func groups(_ d: String) -> [String] { d.count <= 4 ? [d] : [String(d.prefix(3))] + groups(String(d.dropFirst(3))) }

    private final class Reader {
        private let w: any NumberWords, point: String, grouping: String, english: Bool
        // What is done stays out of reach of the next rule, behind characters for private use, which no answer holds.
        private static let first = 0xE000
        private static let held = Pattern(#"([-])"#)
        private var done: [String] = []

        init(_ w: any NumberWords) {
            self.w = w; point = w.locale.decimalSeparator ?? "."; grouping = w.locale.groupingSeparator ?? ","
            english = w.locale.language.languageCode?.identifier == "en"
        }

        func read(_ text: String) -> String {
            // A plain space between thousands would make two numbers of one.
            var s = spaced.replacing(text) { [grouping] m in ["\u{A0}", "\u{202F}"].contains(grouping) || m.groups[0].hasSuffix(" 000") ? m.groups[0].replacing(" ", with: "\u{A0}") : m.groups[0] }
            func rule(_ p: Pattern, _ f: (NSRange, [String]) -> String?) {
                s = p.replacing(s) { m in
                    guard let said = f(m.range, m.groups), let mark = Unicode.Scalar(Self.first + done.count + 1), mark.value < 0xF8FF else { return m.groups[0] }
                    done.append(said)
                    return "\u{E000}\(mark)\u{F8FF}"
                }
            }
            rule(marker) { $1[0] }
            if !english { rule(dot) { $1[0] } }
            rule(phone) { call($1[0]) }
            rule(iso) { date(s, $0, $1[1], $1[2], $1[3]) }
            if point == "," { rule(dotted) { date(s, $0, $1[3], $1[2], $1[1]) } }
            // Which of the first two is the month depends on the country, so they are said in their order.
            rule(slashed) { _, g in g.dropFirst().contains { $0.count == 4 } ? g.dropFirst().map(whole).joined(separator: ", ") : nil }
            rule(clock) { time($1[1].components(separatedBy: ":"), $1[2]) }
            rule(money) { price($1) }
            rule(range) { between($1[1], $1[2], $1[3]) }
            rule(measured) { _, g in
                guard let n = number(g[2]), let unit = w.unit(g[3], n) else { return nil }
                return "\(g[1].isEmpty ? count(n) : w.cardinal(n.negative)) \(unit)"
            }
            if english {
                rule(nth) { _, g in Int(g[1]).flatMap(w.ordinal) }
                rule(decade) { _, g in
                    let said = g[1].isEmpty ? w.cardinal(Amount(g[2])) : w.year(Int(g[1] + g[2]) ?? 0)
                    return said.hasSuffix("y") ? said.dropLast() + "ies" : said + "s"
                }
            }
            rule(plain) { any($1[1], $1[2]) }
            rule(named) { _, g in [g[1].hasSuffix("-") ? String(g[1].dropLast()) : g[1], digits(g[2]), g[3]].filter { !$0.isEmpty }.joined(separator: " ") }
            return Self.held.replacing(s) { m in done[Int(m.groups[1].unicodeScalars.first!.value) - Self.first - 1] }
        }

        private func digits(_ s: String) -> String { groups(s).map { $0.map { w.cardinal(Amount(String($0))) }.joined(separator: " ") }.joined(separator: ", ") }

        private func call(_ v: String) -> String? {
            let runs = v.split { !isDigit($0) }.map(String.init)
            guard runs.joined().count >= 7, "+(0".contains(v.first!) || v.contains("-") || runs.count > 2 else { return nil }
            return (v.hasPrefix("+") ? "+" : "") + runs.map(digits).joined(separator: ", ")
        }

        private func whole(_ s: String) -> String {
            if s.count > 1 && s.hasPrefix("0") && s.count != 2 || s.count > 6 { return digits(s) }
            if s.count == 4, let y = Int(s), (1_100...2_099).contains(y) { return w.year(y) }
            return w.cardinal(Amount(s))
        }

        /// The value of `s` as this language writes it, or nil when it is not one number, like 1.2.3.
        private func number(_ s: String) -> Amount? {
            let marks = s.filter { !isDigit($0) }.map(String.init), parts = s.split { !isDigit($0) }.map(String.init)
            guard let last = marks.last else { return s.count == 1 || !s.hasPrefix("0") ? Amount(s) : nil }
            // 1.600 is a thousand and more in German, and 1.600 in English.
            let tail = last == point || marks.count == 1 && ".,".contains(last) && parts.last!.count != 3 ? parts.last : nil
            let head = tail == nil ? parts : parts.dropLast()
            if tail != nil, marks.count(where: { $0 == last }) > 1 { return nil }
            let first = head[0], grouped = first.count <= 3 && !first.hasPrefix("0") && head.dropFirst().allSatisfy { $0.count == 3 } && Set(marks.prefix(head.count - 1)).count == 1
            if head.count > 1 ? !grouped : first.count > 1 && first.hasPrefix("0") { return nil }
            return Amount(head.joined() + (tail.map { "." + $0 } ?? ""))
        }

        /// A number before what it counts. One has an ending there in many languages, which a voice knows for the digit: "1 Euro".
        private func count(_ n: Amount) -> String { n.text == "1" ? "1" : w.cardinal(n) }

        private func any(_ mark: String, _ s: String) -> String? {
            if s.allSatisfy(isDigit) { return !mark.isEmpty && s.count < 7 ? w.cardinal(Amount(s).negative) : s.count == 1 ? nil : whole(s) }
            if let n = number(s) { return w.cardinal(mark.isEmpty ? n : n.negative) }
            return s.split { !isDigit($0) }.map { whole(String($0)) }.joined(separator: point == "." && s.allSatisfy { isDigit($0) || $0 == "." } ? " \(w.point) " : ", ")
        }

        private func date(_ text: String, _ at: NSRange, _ year: String, _ month: String, _ day: String) -> String? {
            guard let y = Int(year), let m = Int(month), let d = Int(day) else { return nil }
            var calendar = Calendar(identifier: .gregorian)
            calendar.locale = w.locale
            guard DateComponents(calendar: calendar, year: y, month: m, day: d).isValidDate else { return nil }
            let before = wordBefore.first((text as NSString).substring(to: at.location))?.groups[1] ?? ""
            let nth = english || w.locale.language.languageCode?.identifier == "de" ? w.day(d, before: before) : nil
            return "\(nth ?? w.cardinal(Amount(d))) \(calendar.monthSymbols[m - 1]) \(w.year(y))"
        }

        private func time(_ parts: [String], _ after: String) -> String {
            let n = parts.compactMap(Int.init), hour = w.cardinal(Amount(parts[0]))
            if parts.count == 3, after.isEmpty, zip(parts, n).dropFirst().allSatisfy({ $0.count == 2 && $1 < 60 }) {
                let said = zip(["h", "min", "s"], parts).compactMap { u, p in w.unit(u, Amount(p)).map { "\(count(Amount(p))) \($0)" } }
                if said.count == 3 { return said.joined(separator: " ") }
            }
            let clock = parts.count == 2 && parts[1].count == 2 && n[0] < 24 && n[1] < 60
            if clock, parts[1] == "00", !after.isEmpty || (1...12).contains(n[0]) { return [hour, after].filter { !$0.isEmpty }.joined(separator: " ") }
            // "Um sieben Uhr vierzig": the word stands between the two.
            if clock, after == "Uhr" { return "\(hour) \(after) \(w.cardinal(Amount(parts[1])))" }
            return ([hour] + parts.dropFirst().map { $0.hasPrefix("0") && $0.count > 1 ? digits($0) : w.cardinal(Amount($0)) } + [after]).filter { !$0.isEmpty }.joined(separator: " ")
        }

        private func large(_ word: String) -> Bool { !word.isEmpty && w.large.contains { word.lowercased().hasPrefix($0.lowercased()) } }

        private func price(_ g: [String]) -> String? {
            let before = !g[1].isEmpty, sign = before ? g[1] : g[6], next = before ? g[3] : g[5]
            guard let n = number(before ? g[2] : g[4]) else { return nil }
            if large(next) { return w.currency(sign, Amount(1_000_000)).map { "\(w.cardinal(n)) \(next) \($0)" } }
            // "5 for 3 $" is not five of them.
            if !before, !next.isEmpty { return nil }
            // "One dollar fifty": with cents the word goes with the whole part.
            let cents = n.part.count == 2, full = cents ? n.whole : n
            guard let name = w.currency(sign, full) else { return nil }
            let small = !cents || n.part == "00" ? "" : " " + (n.part.hasPrefix("0") ? digits(n.part) : w.cardinal(Amount(n.part)))
            return "\(count(full)) \(name)\(small)\(next.isEmpty ? "" : " " + next)"
        }

        private func between(_ a: String, _ b: String, _ unit: String) -> String? {
            func say(_ s: String) -> String? { s.allSatisfy(isDigit) ? whole(s) : number(s).map(w.cardinal) }
            let from = number(a), to = number(b)
            guard let one = say(a), let two = say(b) else { return nil }
            var tail = ""
            if !unit.isEmpty { guard let name = to.flatMap({ w.unit(unit, $0) }) else { return nil }; tail = " " + name }
            // A score also has a line between two numbers, and one that falls is no range.
            let rises = from.flatMap { x in to.map { x.value < $0.value } } ?? false
            return "\(one) \(rises ? w.to ?? "\u{2013}" : "\u{2013}") \(two)\(tail)"
        }
    }
}
