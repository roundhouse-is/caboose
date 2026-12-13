import Foundation

/// A text that is too long to send at once, cut into parts. Sizes are counted as on Android, so both apps cut at the same places and the
/// cases in `web-pages.json` hold for both.
nonisolated struct LongText: Equatable, Sendable {
    let parts: [String]
    /// One more than there are parts when the text goes on after them.
    let total: Int

    /// Cut between lines, before a heading where one is near.
    init(_ text: String, more: Bool = false, size: Int) {
        var parts: [String] = [], now = "", length = 0
        func flush() { if !now.allSatisfy(\.isWhitespace) { parts.append(now.trimmingCharacters(in: .newlines)) }; now = ""; length = 0 }
        for line in Self.clean(text).split(separator: "\n", omittingEmptySubsequences: false).flatMap({ Self.pieces($0, size) }) {
            let n = line.utf16.count
            if length + n > size || (line.hasPrefix("#") && length > size / 2) { flush() }
            now += line; now += "\n"; length += n + 1
        }
        flush()
        self.parts = parts; total = parts.count + (more ? 1 : 0)
    }

    /// "5", "3-9", "2, 7 to 9" as the numbers of parts there are.
    func numbers(_ s: String) -> [Int] { Self.numbers(s, parts.count) }
    static func numbers(_ s: String, _ count: Int) -> [Int] {
        var out: [Int] = []
        for m in s.matches(of: /(\d{1,6})(?:\s*(?:-|\x{2013}|to)\s*(\d{1,6}))?/) {
            let a = max(Int(m.1) ?? 1, 1), b = min(m.2.flatMap { Int($0) } ?? a, count)
            if a <= b { out += (a...b).filter { !out.contains($0) } }
        }
        return out
    }
    /// "parts 3 to 7 and 9".
    static func names(_ numbers: [Int], _ unit: String = "part") -> String {
        var runs: [ClosedRange<Int>] = []
        for n in Set(numbers).sorted() { if let l = runs.last, l.upperBound == n - 1 { runs[runs.count - 1] = l.lowerBound...n } else { runs.append(n...n) } }
        let t = runs.map { $0.count == 1 ? "\($0.lowerBound)" : "\($0.lowerBound) to \($0.upperBound)" }
        return unit + (Set(numbers).count == 1 ? " " : "s ") + (t.count < 2 ? t.joined() : t.dropLast().joined(separator: ", ") + " and " + t.last!)
    }

    private static func pieces(_ line: Substring, _ size: Int) -> [String] {
        guard line.utf16.count > size else { return [String(line)] }
        var out: [String] = [], now = "", n = 0
        for c in line { let w = c.utf16.count; if n + w > size { out.append(now); now = ""; n = 0 }; now.append(c); n += w }
        return now.isEmpty ? out : out + [now]
    }

    private static let invisible = try! NSRegularExpression(pattern: "[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f\\xad\\u200b-\\u200f\\u202a-\\u202e\\u2060-\\u2064\\u2066-\\u2069\\ufeff]")
    private static let ends = try! NSRegularExpression(pattern: "[ \\t]+(?=\\n|$)"), blanks = try! NSRegularExpression(pattern: "\\n{3,}")
    /// Marks that nobody sees go, and so do blanks at the end of a line. What is left cannot hide text from the reader.
    static func clean(_ s: String) -> String {
        func drop(_ r: NSRegularExpression, _ with: String, _ s: String) -> String { r.stringByReplacingMatches(in: s, range: NSRange(location: 0, length: s.utf16.count), withTemplate: with) }
        let t = s.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n").replacingOccurrences(of: "\u{a0}", with: " ")
        return drop(blanks, "\n\n", drop(ends, "", drop(invisible, "", t))).trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

/// Finding a place in a text without a server: by the words that are rare in it.
nonisolated enum WordSearch {
    private static let window = 700

    /// The words of `s`. Scripts that put no space between words are cut into pairs of signs.
    static func terms(_ s: String) -> [String] {
        s.lowercased().split { !($0.isLetter || $0.isNumber) }.flatMap { w -> [String] in
            guard w.unicodeScalars.contains(where: unspaced) else { return [stem(w)] }
            let c = Array(w)
            return c.count < 2 ? [String(w)] : (0..<c.count - 1).map { String(c[$0...$0 + 1]) }
        }
    }
    /// Kana, Thai and the signs of Chinese and Japanese.
    private static func unspaced(_ u: Unicode.Scalar) -> Bool { u.properties.isIdeographic || (0x3041...0x30FF).contains(u.value) || (0x0E01...0x0E5B).contains(u.value) }
    /// "deposits" and "deposit" meet. It needs to be equal on both sides only, not a real stem.
    private static func stem(_ w: Substring) -> String { w.count <= 4 ? String(w) : String((w.hasSuffix("s") ? w.dropLast() : w).prefix(7)) }

    /// The best places for `query`, with the part each one is in.
    static func find(_ parts: [String], _ query: String, _ most: Int) -> [(part: Int, text: String)] {
        let want = unique(terms(query))
        guard !want.isEmpty else { return [] }
        let places = parts.enumerated().flatMap { i, p in windows(p).map { (part: i, text: $0) } }, sets = places.map { Set(terms($0.text)) }, n = Double(places.count)
        let weight = Dictionary(uniqueKeysWithValues: want.map { t in (t, sets.count { $0.contains(t) }) }).mapValues { $0 == 0 ? 0 : log(1 + n / Double($0)) }
        let phrase = LongText.clean(query).lowercased()
        func score(_ i: Int) -> Double {
            let own = want.reduce(0.0) { sum, t in sets[i].contains(t) ? sum + (weight[t] ?? 0) : sum }
            return own + (want.count > 1 && places[i].text.lowercased().contains(phrase) ? n : 0)
        }
        let all: [(Int, Double)] = places.indices.map { ($0, score($0)) }.filter { $0.1 > 0 }
        let scored = all.sorted { $0.1 == $1.1 ? $0.0 < $1.0 : $0.1 > $1.1 }.prefix(most)
        // A place that only shares a common word with the question is not worth the room.
        return scored.filter { $0.1 * 10 >= scored[0].1 * 4 }.map { places[$0.0] }
    }
    static func unique(_ a: [String]) -> [String] { a.reduce(into: []) { if !$0.contains($1) { $0.append($1) } } }

    /// A part in pieces of some lines, so a hit shows the place and not the part.
    private static func windows(_ p: String) -> [String] {
        if p.utf16.count <= window { return p.allSatisfy(\.isWhitespace) ? [] : [p] }
        return LongText.lines(p, window)
    }
}
nonisolated extension LongText {
    /// `p` in pieces of whole lines, each of at most `size`.
    static func lines(_ p: String, _ size: Int) -> [String] {
        var out: [String] = [], now = "", length = 0
        func flush() { let t = now.trimmingCharacters(in: .whitespacesAndNewlines); if !t.isEmpty { out.append(t) }; now = ""; length = 0 }
        for l in p.split(separator: "\n", omittingEmptySubsequences: false).flatMap({ pieces($0, size) }) {
            let n = l.utf16.count
            if length > 0, length + n > size { flush() }
            now += l; now += "\n"; length += n + 1
        }
        flush()
        return out
    }
}
