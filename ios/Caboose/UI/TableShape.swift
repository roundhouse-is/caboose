import CoreGraphics
import Foundation

/// How a table is shown on this width: as it is, scrolled sideways, or as a list with one entry for each row. Widths are measured by the
/// screen that draws it. The rules are those of `TableShape.kt`, and the shared cases are in tables.json. See docs/design/tables.md.
nonisolated enum TableShape {
    enum Shape: String, Comparable {
        case table, side, list
        static func < (a: Shape, b: Shape) -> Bool { [table, side, list].firstIndex(of: a)! < [table, side, list].firstIndex(of: b)! }
    }

    /// A short word is at most as wide as this many digits.
    private static let short: CGFloat = 12
    /// The widest column of a table that scrolls, and the widest that stays in place beside it, in digits.
    private static let widest: CGFloat = 24, pinned: CGFloat = 16
    /// Rows of a list before "Show all".
    static let few = 8

    private static let breaks = try! NSRegularExpression(pattern: "[ \\t]+")
    /// Signs that need no space between them for a line to end there.
    private static func alone(_ c: UInt16) -> Bool { (0x2E80...0x9FFF).contains(c) || (0xF900...0xFAFF).contains(c) || (0xFF00...0xFFEF).contains(c) }

    /// One text: `need` is the least width at which it takes at most two lines, `whole` the width of its longest line when nothing wraps.
    struct Cell { let need: CGFloat, whole: CGFloat, lines: Int }

    /// `width` measures the part of `text` between two places, on one line.
    static func cell(_ text: String, _ width: (Int, Int) -> CGFloat) -> Cell {
        let lines = text.components(separatedBy: "\n")
        var from = 0, need: CGFloat = 0, whole: CGFloat = 0
        for l in lines {
            let u = Array(l.utf16), all = width(from, from + u.count)
            let ends = breaks.matches(in: l, range: NSRange(location: 0, length: u.count)).map { ($0.range.location, $0.range.upperBound) }
                + u.indices.dropFirst().filter { alone(u[$0 - 1]) && alone(u[$0]) }.map { ($0, $0) }
            whole = max(whole, all)
            need = max(need, lines.count > 1 ? all : min(all, ends.map { max(width(from, from + $0.0), width(from + $0.1, from + u.count)) }.min() ?? all))
            from += u.count + 1
        }
        return Cell(need: lines.count > 2 ? .infinity : need, whole: whole, lines: lines.count)
    }

    /// The measured table. `digit` is the width of a digit, `gap` the room between two columns.
    struct Fit {
        /// The least width for a table, and whether one that is too wide may scroll sideways.
        let table: CGFloat, side: Bool
        /// How wide each column is in a table that scrolls.
        let scrolled: [CGFloat]
        let gap: CGFloat
        private let need: [CGFloat], whole: [CGFloat]

        init(_ head: [Cell], _ rows: [[Cell]], numbers: Set<Int>, digit: CGFloat, gap: CGFloat) {
            func most(_ i: Int, _ of: (Cell) -> CGFloat) -> CGFloat { rows.map { of($0[i]) }.max() ?? 0 }
            let need = head.indices.map { i in max(head[i].need, most(i, \.need)) }
            self.need = need; self.gap = gap
            whole = head.indices.map { i in max(head[i].whole, most(i, \.whole)) }
            scrolled = head.indices.map { i in min(max(head[i].need, most(i, \.whole)), (i == 0 ? pinned : widest) * digit) }
            table = head.count == 1 ? 0 : need.reduce(0, +) + gap * CGFloat(head.count - 1)
            side = need[0] <= pinned * digit && head.indices.dropFirst().allSatisfy { i in numbers.contains(i) || rows.allSatisfy { $0[i].lines == 1 && $0[i].whole <= short * digit } }
        }
        /// With `big` text nothing scrolls sideways.
        func shape(_ width: CGFloat, big: Bool) -> Shape { width >= table ? .table : !big && side ? .side : .list }
        /// How wide each column is in a table. What is left over goes first to the columns that lack the least, so that only long text wraps.
        func widths(_ width: CGFloat) -> [CGFloat] {
            if whole.count == 1 { return [min(whole[0], width)] }
            var out = need, spare = width - table
            for i in need.indices.sorted(by: { whole[$0] - need[$0] < whole[$1] - need[$1] }) { let more = min(whole[i] - need[i], spare); out[i] += more; spare -= more }
            return out
        }
    }

    private static let money = "(?:[$€£¥₹]|(?<!\\p{L})(?:EUR|USD|GBP|CHF|JPY|CNY|INR|SEK|NOK|DKK|PLN|CZK|HUF|CAD|AUD)(?!\\p{L}))"
    private static let anyMoney = try! NSRegularExpression(pattern: money)
    /// One short word may come first, as in "from €89".
    private static let number = try! NSRegularExpression(pattern: #"^(?:\p{L}{1,6}\.?[\s\u00A0\u202F](?=.*\#(money)))?[-\u2212+~<>≈]?[\s\u00A0\u202F]?(?:\#(money)[\s\u00A0\u202F]?)?\d[\d.,: \u00A0\u202F]*(%|[$€£¥₹]|[a-zA-Z°/]{1,4})?$"#)
    /// What stands for no value: nothing, a dash or n/a.
    private static let none = try! NSRegularExpression(pattern: #"^(?:[-\u2010-\u2015\u2212]*|n/a|n\.a\.?)$"#, options: .caseInsensitive)
    private static func has(_ r: NSRegularExpression, _ s: String) -> Bool { r.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil }
    /// The columns that hold only numbers. Money may stand before or after, and the space beside it may be one that does not break. A dash or n/a says nothing about its column.
    static func numeric(_ rows: [[String]]) -> Set<Int> {
        Set((rows.first ?? []).indices.filter { i in
            let filled = rows.map { plain($0[i]).trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !has(none, $0) }
            return !filled.isEmpty && filled.allSatisfy { has(number, $0) }
        })
    }

    static func plain(_ s: String) -> String { Markdown.spans(s).map(\.text).joined() }

    private static let rank = try! NSRegularExpression(pattern: #"^#?(\d{1,3})[.)]?$"#)
    private static func counts(_ s: String, _ n: Int) -> Bool {
        let t = plain(s).trimmingCharacters(in: .whitespacesAndNewlines)
        guard let m = rank.firstMatch(in: t, range: NSRange(t.startIndex..., in: t)), let r = Range(m.range(at: 1), in: t) else { return false }
        return t[r] == "\(n)"
    }
    /// Every word of `row` is bold.
    private static func bold(_ row: [String]) -> Bool { let l = row.flatMap { Markdown.spans($0) }.filter { !$0.text.isBlank }; return !l.isEmpty && l.allSatisfy(\.bold) }
    /// The amount of a cell of numbers. A time of day is none.
    private static func amount(_ cell: String) -> Decimal? {
        let t = plain(cell).replacingOccurrences(of: "\u{A0}", with: " ").replacingOccurrences(of: "\u{202F}", with: " ")
        guard !t.contains(":"), let v = FolderCheck.amount(t) else { return nil }
        return t.prefix { !$0.isNumber }.contains { $0 == "-" || $0 == "\u{2212}" } ? -v : v
    }
    /// What each column is in a list.
    struct Roles {
        /// The column with the titles: the first, or the second when the first only counts the rows.
        let title: Int
        /// The column that stands at the right of each title: the first one with money, else the first one of numbers.
        let lead: Int?
        /// For a row without a title of its own, the one above it that still holds. One that adds up those above belongs to none of them, and it ends them.
        let above: [String?]
        /// The rows whose title the answer itself set in bold. Bold in every one is only a style.
        let marked: Set<Int>

        init(_ cols: [String], _ rows: [[String]]) {
            let title = cols.count > 1 && !rows.isEmpty && rows.indices.allSatisfy { counts(rows[$0][0], $0 + 1) } ? 1 : 0
            self.title = title
            let numbers = numeric(rows).filter { $0 > title }.sorted()
            lead = numbers.first { i in has(anyMoney, plain(cols[i])) || rows.contains { has(anyMoney, plain($0[i])) } } ?? numbers.first
            let titles = rows.map { plain($0[title]).trimmingCharacters(in: .whitespacesAndNewlines) }
            let strong = rows.map(TableShape.bold), some = rows.indices.contains { !titles[$0].isEmpty && !strong[$0] }
            var last: String?, seen: [Int: [Decimal]] = [:]
            above = rows.indices.map { n in
                let here = numbers.compactMap { i in amount(rows[n][i]).map { (i, $0) } }
                if titles[n].isEmpty, some && strong[n] || here.contains(where: { i, v in seen[i].map { $0.count > 1 && $0.reduce(0, +) == v } ?? false }) { last = nil; return nil }
                for (i, v) in here { seen[i, default: []].append(v) }
                if titles[n].isEmpty { return last }
                last = titles[n]
                return nil
            }
            let own = rows.indices.filter { !rows[$0][title].isBlank }
            let bold = own.filter { TableShape.bold([rows[$0][title]]) }
            marked = bold.count == own.count ? [] : Set(bold)
        }
        /// The other columns that have a value in `row`.
        func rest(_ row: [String]) -> [Int] { row.indices.filter { $0 > title && $0 != lead && !row[$0].isBlank } }
    }
    /// The address that a whole row opens: the only one in it.
    static func link(_ row: [String]) -> String? {
        let all = Set(row.flatMap { Markdown.spans($0).compactMap(\.url) })
        return all.count == 1 ? all.first : nil
    }
    /// A row for VoiceOver, each value with the name of its column. The cells up to the title go without, and a row without a title gets the one above it.
    static func said(_ cols: [String], _ row: [String], title: Int = 0, above: String? = nil) -> String {
        row.indices.map { i in
            let v = i == title ? above ?? row[i] : row[i]
            let named = i <= title || cols[i].isBlank || v.isBlank ? v : "\(cols[i]): \(v)"
            return String(named.reversed().drop { $0 == "." }.reversed())
        }.filter { !$0.isBlank }.joined(separator: ". ")
    }

    /// An answer that is still written, without the row of a table that has not come whole. `ended`: the model has gone on to something else, so its last row is whole.
    static func settled(_ text: String, ended: Bool = false) -> String {
        guard !ended, let end = text.lastIndex(of: "\n"), text[end...].contains("|"), case .table(_, let rows, _) = Markdown.blocks(text).last, !rows.isEmpty else { return text }
        return String(text[..<end])
    }
}
