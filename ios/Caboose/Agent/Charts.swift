import Foundation

/// Searching with a pattern, in the units that `NSRegularExpression` counts in.
nonisolated struct Pattern: Sendable {
    private let re: NSRegularExpression
    init(_ p: String, _ options: NSRegularExpression.Options = []) { re = try! NSRegularExpression(pattern: p, options: options) }
    private func all(_ s: String) -> NSRange { NSRange(location: 0, length: s.utf16.count) }
    /// The whole match and its groups. A group that took no part is empty.
    func first(_ s: String) -> (range: NSRange, groups: [String])? {
        re.firstMatch(in: s, range: all(s)).map { read($0, s) }
    }
    func each(_ s: String) -> [(range: NSRange, groups: [String])] { re.matches(in: s, range: all(s)).map { read($0, s) } }
    private func read(_ m: NSTextCheckingResult, _ s: String) -> (range: NSRange, groups: [String]) {
        (m.range, (0..<m.numberOfRanges).map { m.range(at: $0).location == NSNotFound ? "" : (s as NSString).substring(with: m.range(at: $0)) })
    }
    func matches(_ s: String) -> Bool { re.firstMatch(in: s, range: all(s)) != nil }
    func isWhole(_ s: String) -> Bool { re.firstMatch(in: s, range: all(s)).map { $0.range == all(s) } ?? false }
    /// Each match replaced by what `f` makes of it.
    func replacing(_ s: String, _ f: ((range: NSRange, groups: [String])) -> String) -> String {
        var out = "", at = 0
        for m in each(s) { out += (s as NSString).substring(with: NSRange(location: at, length: m.range.location - at)) + f(m); at = m.range.upperBound }
        return out + (s as NSString).substring(from: at)
    }
    func replacing(_ s: String, with t: String) -> String { re.stringByReplacingMatches(in: s, range: all(s), withTemplate: t) }
    func split(_ s: String) -> [String] {
        var out: [String] = [], at = 0
        for m in re.matches(in: s, range: all(s)) { out.append((s as NSString).substring(with: NSRange(location: at, length: m.range.location - at))); at = m.range.upperBound }
        return out + [(s as NSString).substring(from: at)]
    }
}

/// Numbers as people and models write them: "1,200", "1.173,20 €", "~12%", "CHF 1'200".
nonisolated enum ChartNumbers {
    private static let before = Pattern(#"^(?:[~≈<>≤≥±+]|[$€£¥₹]|US\$|[A-Z]{3}\s|ca\.\s|\s)*"#)
    private static let body = Pattern(#"^([-−]?[0-9][0-9.,'’\s\x{00A0}\x{202F}]*)([^0-9]{0,12})$"#)
    private static let again = Pattern(#"(?<=[^\s(])\s*\([^()]*[0-9][^()]*\)\z"#)
    private static let grouped = Pattern(#"^[0-9]{1,3}([.,][0-9]{3})+$"#)
    private static let air = Pattern(#"['’\s\x{00A0}\x{202F}]"#), about = Pattern(#"[~≈<>≤≥±+\s]|ca\."#)

    /// The digits and signs of one number, and what is written around it. Nil when the text is not one number.
    private static func parts(_ s: String) -> (digits: String, around: String)? {
        // "8,849 m (29,032 ft)" is one number and the same once more.
        let t = again.replacing(s.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "−", with: "-"), with: "")
        let minus = t.hasPrefix("-"), bare = minus ? String(t.dropFirst()) : t, b = before.replacing(bare, with: "")
        guard let m = body.first(b) else { return nil }
        var digits = m.groups[1].trimmingCharacters(in: .whitespacesAndNewlines)
        while let l = digits.last, l == "." || l == "," { digits.removeLast() }
        digits = air.replacing(digits, with: "")
        let around = about.replacing(String(bare.dropLast(b.count)) + m.groups[2], with: "").trimmingCharacters(in: CharacterSet(charactersIn: ".,)("))
        return (minus && !digits.hasPrefix("-") ? "-" + digits : digits, around)
    }

    /// `comma` says which sign comes before the decimals, nil when the column does not tell.
    private static func value(_ digits: String, _ comma: Bool?) -> Double? {
        let dot = digits.lastIndex(of: "."), com = digits.lastIndex(of: ","), whole = grouped.matches(digits.hasPrefix("-") ? String(digits.dropFirst()) : digits)
        func without(_ c: String) -> String { digits.replacingOccurrences(of: c, with: "") }
        var t = digits
        if let dot, let com { t = com > dot ? without(".").replacingOccurrences(of: ",", with: ".") : without(",") }
        else if com != nil {
            if comma != true, whole { t = without(",") } else if digits.count(where: { $0 == "," }) == 1 { t = digits.replacingOccurrences(of: ",", with: ".") } else { return nil }
        } else if dot != nil, whole, comma == true || digits.count(where: { $0 == "." }) > 1 { t = without(".") }
        return Double(t).flatMap { $0.isFinite ? $0 : nil }
    }

    static func one(_ s: String) -> Double? { parts(s).flatMap { value($0.digits, nil) } }

    struct Column: Equatable {
        let values: [Double?]
        /// What stands at every number, such as a currency. Empty when they differ.
        let unit: String
        let mixed: Bool
    }
    /// A whole column says more than one cell: next to "1.173,20" the point in "1.200" cannot be a decimal one.
    static func column(_ cells: [String]) -> Column {
        let p = cells.map(parts), there = p.compactMap(\.self)
        func tells(_ sign: Character, _ other: Character) -> Bool {
            there.contains { n in
                guard let i = n.digits.lastIndex(of: sign) else { return false }
                return n.digits.lastIndex(of: other).map { $0 < i } == true || n.digits.distance(from: i, to: n.digits.endIndex) != 4
            }
        }
        let money = there.allSatisfy { !$0.around.isEmpty && !$0.around.contains("%") }
        let comma: Bool? = if tells(",", ".") { true } else if tells(".", ",") { false }
            // "1.173 €" in every cell: prices have two decimals or none.
            else if money, !there.isEmpty, there.allSatisfy({ grouped.matches($0.digits.hasPrefix("-") ? String($0.digits.dropFirst()) : $0.digits) && !$0.digits.contains(",") }) { true } else { nil }
        let around = Set(there.map(\.around).filter { !$0.isEmpty })
        return Column(values: p.map { $0.flatMap { value($0.digits, comma) } }, unit: around.count == 1 ? around.first! : "", mixed: around.count > 1)
    }

    /// How many decimals a set of values needs, so that all of them are written alike.
    static func decimals(_ values: [Double]) -> Int {
        guard let top = values.map(abs).max() else { return 0 }
        let most = top >= 1 ? 2 : min(6, max(2, Int((-log10(max(top, 1e-9))).rounded(.up)) + 1))
        let d = (0...most).first { d in values.allSatisfy { v in let x = v * pow(10, Double(d)); return abs(x - x.rounded()) < 1e-6 * max(1, abs(x)) } } ?? most
        return d == 1 && top >= 100 ? 2 : d
    }
    static func text(_ v: Double, _ decimals: Int, _ locale: Locale = .current) -> String { (v == 0 ? 0 : v).formatted(.number.precision(.fractionLength(decimals)).locale(locale)) }
    static func with(_ number: String, _ unit: String) -> String { unit.isEmpty ? number : unit == "%" || unit.hasPrefix("°") ? number + unit : "\(number) \(unit)" }
    /// For a sentence: no decimals where there are none.
    static func plain(_ d: Double) -> String { d == d.rounded(.down) && abs(d) < 1e15 ? String(Int(d)) : "\(d)" }
}

/// The step lines of an axis, at round numbers.
nonisolated struct ChartScale: Equatable {
    let lo: Double, hi: Double, steps: [Double]
    /// False when the axis starts above zero.
    var zero: Bool { lo <= 0 && hi >= 0 }
    func at(_ v: Double) -> Double { (v - lo) / (hi - lo) }

    init(lo: Double, hi: Double) { self.lo = lo; self.hi = hi; steps = [] }
    /// `base` starts the axis at zero: the length of a bar is its value. A line or a point may start higher, which the chart then says.
    init(_ values: [Double], base: Bool, count: Double = 4) {
        var lo = values.min() ?? 0, hi = values.max() ?? 1
        // Near zero anyway, so it may as well start there.
        if base || (lo > 0 && lo < hi * 0.4) { lo = min(0, lo) }
        if base { hi = max(0, hi) }
        if hi == lo {
            if lo == 0 { hi = 1 } else if base { if lo > 0 { lo = 0 } else { hi = 0 } } else { let d = abs(lo) * 0.1; lo -= d; hi += d }
        }
        let raw = (hi - lo) / count, mag = pow(10, log10(raw).rounded(.down))
        let step = [1, 2, 2.5, 5, 10].first { $0 * mag >= raw * 0.999 }! * mag
        let from = (lo / step + 1e-9).rounded(.down) * step, to = (hi / step - 1e-9).rounded(.up) * step
        var steps: [Double] = [], at = from
        while at <= to + step * 1e-6, steps.count < 12 { steps.append(abs(at) < step * 1e-6 ? 0 : at); at += step }
        self.lo = from; self.hi = to; self.steps = steps
    }
}

/// Reads the data of a chart out of the shapes that models write, and picks the kind that fits it. `cards.json` holds what both apps make of them.
nonisolated enum ChartData {
    static let mostUnit = 16, mostNames = 24, mostSeries = 3
    /// A course over time is still easy to read with more points, and one that was cut would show another course.
    static let mostPoints = 60
    private static let aliases = ["column": "bar", "columns": "bar", "bars": "bar", "barh": "bar", "hbar": "bar", "horizontalbar": "bar", "horizontal_bar": "bar", "histogram": "bar",
        "lines": "line", "area": "line", "timeseries": "line", "donut": "pie", "doughnut": "pie", "share": "pie", "shares": "pie", "percent": "pie",
        "scatter": "point", "points": "point", "scatterplot": "point", "dots": "point", "ranges": "range", "span": "range", "minmax": "range"]
    static func kind(of word: String?) -> Card.Chart.Kind? {
        guard let w = word?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() else { return nil }
        return Card.Chart.Kind(rawValue: aliases[w] ?? w)
    }

    /// The fields of an object, by name and in their order.
    struct Fields {
        private(set) var list: [JSON.Field]
        init(_ list: [JSON.Field]) { self.list = list }
        subscript(key: String) -> JSON? {
            get { list.first { $0.key == key }?.value }
            set {
                let i = list.firstIndex { $0.key == key }
                if let newValue { if let i { list[i] = .init(key, newValue) } else { list.append(.init(key, newValue)) } } else if let i { list.remove(at: i) }
            }
        }
        func list(_ keys: String...) -> [JSON]? { keys.lazy.compactMap { self[$0]?.items }.first }
        func word(_ keys: String...) -> String { keys.lazy.compactMap { self[$0]?.word }.first ?? "" }
    }

    struct Raw { let x: [String], series: [Card.Series], numeric: Bool, range: Bool, more: Int, unit: String }

    private static func word(_ e: JSON?) -> String {
        guard let w = e?.word else { return "" }
        return e?.text == nil ? e?.double.map(ChartNumbers.plain) ?? w : w
    }
    private static func isNumber(_ e: JSON?) -> Bool { e.map { $0.text.map { ChartNumbers.one($0) != nil } ?? ($0.double != nil) } ?? false }

    private static let lists: Set = ["x", "y", "series", "datasets", "data", "values", "labels", "names", "categories", "rows", "items", "points", "low", "high", "min", "max", "cols", "columns", "headers"]
    private static let apart = Pattern(#"\s*[;\n|]\s*|,\s+"#)

    /// A list that was sent as text, `"[1, 2]"` or `"Jan, Feb"`.
    private static func unpacked(_ k: String, _ e: JSON) -> JSON {
        guard lists.contains(k) else { return e }
        if let l = e.items { return !l.isEmpty && l.allSatisfy { $0.text?.drop(while: \.isWhitespace).hasPrefix("{") == true } ? .array(l.map { unpacked(k, $0) }) : e }
        guard let s = e.text?.trimmingCharacters(in: .whitespacesAndNewlines) else { return e }
        if s.hasPrefix("[") || s.hasPrefix("{") { return JSON.parse(s) ?? e }
        var l = apart.split(s)
        if l.count < 2 { l = s.components(separatedBy: ",") }
        return l.count > 1 ? .array(l.map { .string($0.trimmingCharacters(in: .whitespacesAndNewlines)) }) : e
    }
    /// `{"Jan": 82.4, "Feb": 81.9}` as names and numbers.
    private static func named(_ e: JSON?) -> (JSON, JSON)? {
        guard let f = e?.fields, f.count > 1, f.allSatisfy({ isNumber($0.value) }) else { return nil }
        return (.array(f.map { .string($0.key) }), .array(f.map(\.value)))
    }

    /// The same data with every list in `x` and `series`, where it was written in another of the clear ways.
    private static func plain(_ given: [JSON.Field]) -> Fields {
        // A model that fills in every field leaves the ones it does not need empty.
        var o = Fields(given.map { .init($0.key, unpacked($0.key, $0.value)) }.filter { $0.value != .null && $0.value.items?.isEmpty != true })
        for k in ["series", "data", "values", "y", "points"] {
            guard let (x, y) = named(o[k]) else { continue }
            o[k] = nil; o["x"] = o["x"] ?? x; o["series"] = .array([.obj(("y", y))])
        }
        if let p = o["points"] { o["points"] = nil; o["rows"] = o["rows"] ?? p }
        // Only the names of the series are in it, and the numbers stand in y.
        if let s = o["series"]?.items, s.allSatisfy({ !$0.nested && !isNumber($0) }), let y = (o["y"] ?? o["values"])?.items {
            let lines = y.allSatisfy { $0.items != nil } ? y : [.array(y)]
            o["series"] = .array(lines.enumerated().map { i, l in .object((i < s.count ? [.init("name", s[i])] : []) + [.init("y", l)]) })
        }
        guard let all = o["series"]?.items else { return o }
        let each = all.compactMap(\.fields).map { f in
            var m = Fields(f.map { .init($0.key, unpacked($0.key, $0.value)) })
            if let (x, y) = named(m["y"] ?? m["data"] ?? m["values"]) { m["data"] = nil; m["values"] = nil; m["x"] = x; m["y"] = y }
            return m
        }
        guard !each.isEmpty, each.count == all.count else { return o }
        func ys(_ e: Fields) -> [JSON]? { e.list("y", "values", "data", "points") }
        if each.allSatisfy({ ys($0) == nil }) { o["series"] = nil; o["rows"] = .array(each.map { .object($0.list) }); return o }
        // One series for each name, with one number in it.
        let names = (o["x"] ?? o["labels"])?.items
        if each.count > 1, each.allSatisfy({ ys($0)?.count == 1 && isNumber(ys($0)?[0]) && !$0.word("name", "label").allSatisfy(\.isWhitespace) }), names == nil || names?.count == 1 {
            o["labels"] = nil; o["x"] = .array(each.map { .string($0.word("name", "label")) }); o["series"] = .array(each.map { ys($0)![0] })
            return o
        }
        let own = each.map { e in e.list("x", "labels").flatMap { $0.count == ys(e)?.count ? $0 : nil } }
        if o["x"] == nil, o["labels"] == nil, own.contains(where: { $0 != nil }) {
            var seen = Set<String>(), x = own.compactMap(\.self).flatMap(\.self).filter { seen.insert(word($0)).inserted }
            if x.allSatisfy(isNumber) { x.sort { ChartNumbers.one(word($0)) ?? 0 < ChartNumbers.one(word($1)) ?? 0 } }
            o["x"] = .array(x)
            o["series"] = .array(zip(each, own).map { e, l in
                guard let at = l?.map(word), let y = ys(e) else { return .object(e.list) }
                return .obj(("name", .string(e.word("name", "label"))), ("y", .array(x.map { n in at.firstIndex(of: word(n)).map { y[$0] } ?? .null })))
            })
        } else {
            o["series"] = .array(each.map { e in var e = e; if let p = e["points"]?.items { e["points"] = nil; e["y"] = .array(p) }; return .object(e.list) })
        }
        return o
    }

    /// `clean` cuts and cleans one label. Nil when there are no numbers to draw.
    static func read(_ given: [JSON.Field], _ kind: Card.Chart.Kind?, clean: (String, Int) -> String) -> Raw? {
        var whole = Fields(given)
        if let inner = whole["data"]?.fields, named(whole["data"]) == nil { inner.forEach { whole[$0.key] = $0.value } }
        let src = plain(whole.list)
        var x: [JSON?] = src.list("x") ?? [], parts: [(name: String, y: [JSON?])] = [], range = false
        let labels = src.list("labels", "names", "categories") ?? []

        func pairs(_ name: String, _ l: [JSON]) {
            // [[10, 20], [12, 30]] is from and to, or a name and its number.
            func end(_ i: Int, _ keys: String...) -> [JSON?] { l.map { e in e.items.map { i < $0.count ? $0[i] : nil } ?? keys.lazy.compactMap { e[$0] }.first } }
            let first = end(0, "low", "min", "from", "x"), second = end(1, "high", "max", "to", "y")
            if !l.contains(where: { $0["x"] != nil }), kind == .range || !x.isEmpty || !labels.isEmpty, first.allSatisfy(isNumber) { parts += [("", first), ("", second)]; range = true }
            else { if x.isEmpty { x = first }; parts.append((name, second)) }
        }
        func add(_ name: String, _ l: [JSON]) { if l.contains(where: \.nested) { pairs(name, l) } else { parts.append((name, l)) } }
        /// One object or one array for each name: the first words are the name, every column of numbers is a series.
        func rows(_ l: [JSON]) {
            if l.allSatisfy({ !$0.nested }) { parts.append(("", l)); return }
            let cols = src.list("cols", "columns", "headers")?.map { word($0) } ?? []
            let table: [(keys: [String], values: [JSON])] = l.compactMap { r in
                r.items.map { v in (v.indices.map { $0 < cols.count ? cols[$0] : "" }, v) } ?? r.fields.map { f in (f.map(\.key), f.map(\.value)) }
            }
            let keys = table.reduce([]) { $1.keys.count > $0.count ? $1.keys : $0 }, byName = l[0].fields != nil
            func col(_ i: Int) -> [JSON?] { table.map { t in (byName ? t.keys.firstIndex(of: keys[i]) : i).flatMap { $0 < t.values.count ? t.values[$0] : nil } } }
            let at = keys.firstIndex { ["x", "label", "name"].contains($0.lowercased()) } ?? keys.indices.first { !col($0).contains(where: isNumber) } ?? 0
            if x.isEmpty, labels.isEmpty { x = col(at) }
            let values = keys.indices.filter { $0 != at && col($0).contains(where: isNumber) }
            for i in values { parts.append((values.count == 1 && ["y", "value"].contains(keys[i].lowercased()) ? "" : keys[i], col(i))) }
        }

        let s = src["series"] ?? src["datasets"]
        if let l = s?.items {
            if l.allSatisfy({ !$0.nested }) { parts.append(("", l)) } else {
                for e in l { if let v = e.items { add("", v) } else if let f = e.fields.map(Fields.init), let v = f.list("y", "values", "data") { add(f.word("name", "label"), v) } }
            }
        } else if let f = s?.fields {
            let o = Fields(f)
            if let v = o.list("y", "values", "data") { add(o.word("name", "label"), v) } else { f.forEach { e in e.value.items.map { add(e.key, $0) } } }
        } else if let low = src.list("low", "min"), let high = src.list("high", "max") { parts += [("", low), ("", high)]; range = true }
        else if let y = src.list("y") { add("", y) } else if let l = src.list("rows", "values", "data", "items") { rows(l) }

        // A range with one end in the series and the other beside it.
        if kind == .range, parts.count == 1, let other = ["low", "min", "high", "max", "y"].compactMap({ src.list($0) }).first(where: { $0.map(Optional.some) != parts[0].y && $0.allSatisfy(isNumber) }) {
            func sum(_ l: [JSON?]) -> Double { l.reduce(0) { $0 + (ChartNumbers.one(word($1)) ?? 0) } }
            let ends = [parts[0].y, other]
            parts = (sum(ends[0]) <= sum(ends[1]) ? ends : ends.reversed()).map { ("", $0) }; range = true
        }
        // The numbers stand in x and the names beside them.
        if parts.isEmpty, labels.count == x.count, !x.isEmpty, x.allSatisfy(isNumber) { parts.append(("", x)); x = [] }
        if !labels.isEmpty, x.isEmpty || (labels.count == x.count && kind != .point) { x = labels }

        let most = kind == .line || kind == .point ? mostPoints : mostNames
        let at = x.indices.filter { x[$0]?.word != nil }.prefix(most)
        guard at.count > 1, !parts.isEmpty else { return nil }
        func cell(_ y: [JSON?], _ i: Int) -> JSON? { i < y.count ? y[i] : nil }
        let cols = parts.prefix(mostSeries).map { p in (p, ChartNumbers.column(at.map { word(cell(p.y, $0)) })) }
        let series = cols.map { p, c in
            Card.Series(name: clean(p.name, 24), y: zip(at, c.values).map { i, read in cell(p.y, i).flatMap { $0.text != nil ? read : $0.double.flatMap { $0.isFinite ? $0 : nil } } })
        }
        guard series.contains(where: { $0.y.contains { $0 != nil } }) else { return nil }
        let units = Set(cols.map(\.1.unit))
        return Raw(x: at.map { clean(word(x[$0]), 40) }, series: series, numeric: at.allSatisfy { isNumber(x[$0]) }, range: range && series.count == 2, more: max(0, x.count - most), unit: units.count == 1 ? units.first! : "")
    }

    // MARK: Kind

    /// Month and day names of the languages that people here write. They come from the system, and a missing one only means bars.
    private static let calendar: Set<String> = {
        let locales = [Locale.current] + ["en", "de", "fr", "es", "it", "nl", "pt", "pl", "sv", "da", "tr", "cs", "ru", "uk"].map(Locale.init(identifier:))
        return Set(locales.flatMap { l in
            var c = Calendar(identifier: .gregorian)
            c.locale = l
            return c.monthSymbols + c.shortMonthSymbols + c.standaloneMonthSymbols + c.weekdaySymbols + c.shortWeekdaySymbols
        }.map { $0.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: ".")) }.filter { $0.count > 1 })
    }()
    private static let gaps = Pattern(#"[\s,./-]+"#)
    private static let stamp = Pattern(#"^([0-9]{4}|[0-9]{4}-[0-9]{1,2}(-[0-9]{1,2})?([T ].*)?|[0-9]{1,2}[./][0-9]{1,2}([./][0-9]{2,4})?\.?|[0-9]{1,2}:[0-9]{2}|(Q|H|W|KW ?)[0-9]{1,2}( [0-9]{4})?|[0-9]{4}-?(Q|W)[0-9]{1,2})$"#)
    private static func inTime(_ s: String) -> Bool { s.contains(where: \.isNumber) || gaps.split(s.lowercased()).contains(where: calendar.contains) }
    private static func isTime(_ s: String) -> Bool {
        if stamp.matches(s.trimmingCharacters(in: .whitespacesAndNewlines)) { return true }
        let l = gaps.split(s.lowercased()).filter { !$0.isEmpty }
        return l.contains(where: calendar.contains) && l.allSatisfy { calendar.contains($0) || $0.allSatisfy(\.isNumber) }
    }
    /// The names have an order of their own, such as months, so they go from left to right.
    static func ordered(_ x: [String]) -> Bool {
        if x.allSatisfy(isTime) { return true }
        let c = ChartNumbers.column(x), v = c.values.compactMap(\.self)
        return !c.mixed && v.count == x.count && v.count > 1 && zip(v, v.dropFirst()).allSatisfy { $0 < $1 }
    }

    /// What the data allows wins over what was asked for: a line between shops or a share below zero would say something untrue.
    static func kind(_ asked: Card.Chart.Kind?, _ r: Raw) -> Card.Chart.Kind {
        let ys = r.series.flatMap { $0.y.compactMap(\.self) }
        let spans = r.series.count == 2 && zip(r.series[0].y, r.series[1].y).allSatisfy { a, b in a == nil || b == nil || a! <= b! }
        let best: Card.Chart.Kind = r.range && spans ? .range : ordered(r.x) && r.x.count >= 4 ? .line : .bar
        return switch asked {
        case .line: r.numeric || r.x.allSatisfy(inTime) ? .line : .bar
        case .pie: r.series.count == 1 && ys.allSatisfy { $0 >= 0 } && ys.reduce(0, +) > 0 ? .pie : .bar
        case .point: r.numeric ? .point : best
        case .range: spans ? .range : best
        case .bar: r.range && spans ? .range : .bar
        case nil: best
        }
    }

    // MARK: A table as a chart

    private static let headUnit = Pattern(#"[(\[]([^)\]]{1,16})[)\]]\s*$|([€$£%])"#)
    private static func unit(in head: String) -> String { headUnit.first(head).map { $0.groups[1].isEmpty ? $0.groups[2] : $0.groups[1] } ?? "" }

    /// The chart of a table in an answer, nil when it has no names with numbers. `cols` and `rows` are without marks, and every row has a cell for each column.
    static func of(cols: [String], rows: [[String]]) -> Card.Chart? {
        guard rows.count > 1, cols.count > 1 else { return nil }
        let cells = cols.indices.map { i in rows.map { $0[i] } }, column = cells.map(ChartNumbers.column)
        func numbers(_ i: Int) -> [Double] { column[i].values.compactMap(\.self) }
        func isNumeric(_ i: Int) -> Bool { numbers(i).count > 1 && numbers(i).count * 3 >= rows.count * 2 && !column[i].mixed && !cells[i].filter { !$0.isBlank }.allSatisfy(isTime) }
        func isRank(_ i: Int) -> Bool { column[i].values == rows.indices.map { Double($0 + 1) } }
        guard let names = cols.indices.first(where: { i in !isNumeric(i) && !cells[i].contains(where: \.isBlank) && Set(cells[i]).count == rows.count }) else { return nil }
        let values = cols.indices.filter { $0 != names && isNumeric($0) && !isRank($0) }
        func unit(_ i: Int) -> String { column[i].unit.isEmpty ? Self.unit(in: cols[i]) : column[i].unit }
        guard let first = values.first(where: { !unit($0).isEmpty }) ?? values.first else { return nil }
        // Numbers of another kind or size do not go on the same axis.
        func top(_ i: Int) -> Double { numbers(i).map(abs).max() ?? 0 }
        let with = [first] + values.filter { $0 != first && unit($0) == unit(first) && !unit(first).isEmpty && top($0) >= top(first) / 20 && top($0) <= top(first) * 20 }
        let o: [JSON.Field] = [.init("type", .string("chart")), .init("title", .string(with.count == 1 ? cols[first] : "")), .init("unit", .string(String(unit(first).prefix(mostUnit)))),
            .init("x", .array(cells[names].map(JSON.string))),
            .init("series", .array(with.prefix(mostSeries).map { i in .obj(("name", .string(with.count == 1 ? "" : cols[i])), ("y", .array(column[i].values.map { $0.map(JSON.of) ?? .null }))) }))]
        guard case .shown(.chart(let c), _) = Cards.check(o, Cards.Trust()) else { return nil }
        return c
    }
    /// The same for a table that came as a card.
    static func of(_ t: Card.Table) -> Card.Chart? {
        guard var c = of(cols: t.cols, rows: t.rows.map { $0.map(\.text) }) else { return nil }
        if !t.head.title.isEmpty { c.head.title = t.head.title }
        return c
    }
}

/// Reading a chart.
nonisolated extension Card.Chart {
    enum Order: Equatable { case given, value(down: Bool), name(down: Bool) }
    /// The rows in the order to draw them. Values are those of the first series that is not `hidden`.
    func order(_ by: Order, hidden: Set<Int> = []) -> [Int] {
        let all = Array(x.indices), y = series[series.indices.first { !hidden.contains($0) } ?? 0].y
        return switch by {
        case .given: all
        case .value(let down):
            all.sorted { a, b in
                guard let p = y[a], let q = y[b] else { return y[a] != nil || (y[b] == nil && a < b) }
                return p == q ? a < b : down ? p > q : p < q
            }
        case .name(let down): all.sorted { a, b in let r = x[a].localizedCompare(x[b]); return r == .orderedSame ? a < b : (r == .orderedAscending) != down }
        }
    }
    var numbers: [Double] { series.flatMap { $0.y.compactMap(\.self) } }
    func percent(_ i: Int) -> Double { let t = numbers.reduce(0, +); return t <= 0 ? 0 : (series[0].y[i] ?? 0) / t * 100 }

    /// The value at `i` in words, for the row and for a screen reader.
    func value(_ i: Int, _ s: Int, _ locale: Locale = .current) -> String {
        let d = ChartNumbers.decimals(numbers)
        func t(_ v: Double?) -> String { v.map { ChartNumbers.with(ChartNumbers.text($0, d, locale), unit) } ?? "no value" }
        switch kind {
        case .range:
            guard let a = series[0].y[i], let b = series[1].y[i] else { return t(series[0].y[i] ?? series[1].y[i]) }
            return ChartNumbers.text(a, d, locale) + " to " + t(b)
        case .pie: return ChartNumbers.text(percent(i), percent(i) <= 1 ? 1 : 0, locale) + "%" + (unit == "%" ? "" : " (\(t(series[0].y[i])))")
        default: return t(series[s].y[i])
        }
    }
    /// How far a value is from the lowest one, which is what a comparison is about. Empty when there is nothing to compare.
    func against(_ i: Int, _ s: Int, _ locale: Locale = .current) -> String {
        let y = series[s].y, there = y.compactMap(\.self)
        guard kind == .bar, there.count > 1, let v = y[i], let low = there.min(), let at = y.firstIndex(of: low) else { return "" }
        return v == low ? "The lowest" : ChartNumbers.with(ChartNumbers.text(v - low, ChartNumbers.decimals(there), locale), unit) + " more than " + x[at]
    }
    func name(_ s: Int) -> String {
        if !series[s].name.isEmpty { return series[s].name }
        return kind == .range ? ["From", "To"][min(s, 1)] : series.count == 1 ? (head.title.isEmpty ? "Value" : head.title) : "Series \(s + 1)"
    }
    /// The table behind the chart.
    func table(_ locale: Locale = .current) -> (cols: [String], rows: [[String]]) {
        let d = ChartNumbers.decimals(numbers)
        return ([""] + series.indices.map { (series.count == 1 && series[0].name.isEmpty ? "Value" : name($0)) + (unit.isEmpty ? "" : " (\(unit))") },
                x.indices.map { i in [x[i]] + series.map { $0.y[i].map { ChartNumbers.text($0, d, locale) } ?? "" } })
    }
    /// The same as Markdown, for a chat that leaves the app.
    func markdown(_ locale: Locale = .current) -> String {
        let (cols, rows) = table(locale)
        func line(_ l: [String]) -> String { "| " + l.map { $0.replacingOccurrences(of: "|", with: "\\|") }.joined(separator: " | ") + " |" }
        return (head.title.isEmpty ? "" : "\(head.title)\n\n") + line(cols) + "\n|---|" + String(repeating: "---:|", count: cols.count - 1) + "\n" + rows.map(line).joined(separator: "\n")
    }
}
