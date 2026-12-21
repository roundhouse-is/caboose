import Foundation

/// Places the person said were not for them, matched by identity: name with address or phone, or the site's host.
/// Pure, so both phones run the same rules from `not-for-me.json`. See docs/design/not-for-me.md.
nonisolated enum NotForMe {
    /// One place by identity. `reason` only when the person said one.
    struct Place: Sendable, Equatable, Hashable {
        var name: String, address = "", host = "", phone = "", reason = "", at: Int64 = 0, id: Int64 = 0
    }

    /// What is left of a list of search results, and the names of those left out.
    struct Kept<T> { let kept: [T]; let leftOut: [String] }

    /// The rows a list of found places folds into: `shown` in order, then one last row for the `rest`.
    struct Fold: Equatable { let shown: [Int], rest: [Int], restLine: String }

    static let radiusKm = 20.0
    static let tailMax = 20
    static let notForMe = "Not for me"
    static let leftOut = "Left out, not for you"
    static let suggestAgain = "Suggest again"
    static let part = "Not suggested"
    static let undo = "Undo"
    static let partLine = "Places and businesses you said were not for you. Answers and searches leave them out."

    private static let titles: Set<String> = ["dr", "prof", "med", "dipl"]

    /// Lower case, umlauts and accents spelled out, "str." as "strasse", punctuation as spaces.
    static func flat(_ s: String) -> String {
        let spelled = s.lowercased()
            .replacingOccurrences(of: "ß", with: "ss").replacingOccurrences(of: "ä", with: "ae")
            .replacingOccurrences(of: "ö", with: "oe").replacingOccurrences(of: "ü", with: "ue")
        let plain = spelled.folding(options: .diacriticInsensitive, locale: Locale(identifier: "en_US_POSIX"))
        let words = String(plain.map { $0.isLetter || $0.isNumber ? $0 : " " }).split(separator: " ").map(String.init)
        return words.map { w in
            if w == "str" { return "strasse" }
            if w.hasSuffix("str") && w.count > 3 { return String(w.dropLast(3)) + "strasse" }
            return w
        }.joined(separator: " ")
    }

    /// The name without titles such as Dr or Prof.
    static func name(_ s: String) -> String { flat(s).split(separator: " ").map(String.init).filter { !titles.contains($0) }.joined(separator: " ") }

    /// The street and number: the address up to its first comma.
    static func street(_ s: String) -> String { flat(String(s.split(separator: ",", maxSplits: 1, omittingEmptySubsequences: false).first ?? "")) }

    /// The host of a site or address, without www.
    static func host(_ s: String) -> String {
        let t = s.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if t.isEmpty { return "" }
        var rest = t.range(of: "://").map { String(t[$0.upperBound...]) } ?? t
        for c in ["/", "?", "#", ":"] { if let r = rest.range(of: c) { rest = String(rest[..<r.lowerBound]) } }
        if rest.hasPrefix("www.") { rest.removeFirst(4) }
        while rest.hasSuffix(".") { rest.removeLast() }
        return rest
    }

    /// The last nine digits, enough to match a number with or without its country code. Empty under six digits.
    static func phone(_ s: String) -> String {
        let d = s.filter { $0.isASCII && $0.isNumber }
        return d.count < 6 ? "" : String(d.suffix(9))
    }

    private static func within(_ hay: String, _ needle: String) -> Bool { !needle.isEmpty && " \(hay) ".contains(" \(needle) ") }

    private static func sameName(_ a: String, _ b: String) -> Bool {
        let x = name(a), y = name(b)
        if x.isEmpty || y.isEmpty { return false }
        if x == y { return true }
        let (short, long) = x.count <= y.count ? (x, y) : (y, x)
        return short.split(separator: " ").count >= 2 && within(long, short)
    }

    /// Two places are one: the same host, or the same name with the same street or number.
    static func same(_ a: Place, _ b: Place) -> Bool {
        let ha = host(a.host), hb = host(b.host)
        if !ha.isEmpty && ha == hb { return true }
        if !sameName(a.name, b.name) { return false }
        let sa = street(a.address), sb = street(b.address)
        if !sa.isEmpty && sa == sb { return true }
        let pa = phone(a.phone), pb = phone(b.phone)
        return !pa.isEmpty && pa == pb
    }

    /// The first place of `list` that `p` is, or nil.
    static func find(_ p: Place, _ list: [Place]) -> Place? { list.first { same(p, $0) } }

    /// A search result is the place: its host, or its name in the title or snippet together with the street or number.
    static func hitIs(title: String, url: String, snippet: String, _ p: Place) -> Bool {
        let h = host(p.host)
        if !h.isEmpty && host(url) == h { return true }
        let n = name(p.name)
        if n.isEmpty { return false }
        let text = flat("\(title) \(snippet)")
        if !within(text, n) { return false }
        if within(text, street(p.address)) { return true }
        let ph = phone(p.phone)
        return !ph.isEmpty && "\(title) \(snippet)".filter { $0.isASCII && $0.isNumber }.contains(ph)
    }

    /// Drops the search results that are a place of `list`. The one function at the search tool's result step.
    static func filter<T>(_ hits: [T], _ list: [Place], title: (T) -> String, url: (T) -> String, snippet: (T) -> String) -> Kept<T> {
        if list.isEmpty { return Kept(kept: hits, leftOut: []) }
        var kept: [T] = [], out: [String] = []
        for h in hits {
            if let p = list.first(where: { hitIs(title: title(h), url: url(h), snippet: snippet(h), $0) }) {
                if !out.contains(p.name) { out.append(p.name) }
            } else { kept.append(h) }
        }
        return Kept(kept: kept, leftOut: out)
    }

    /// A held chip is the place: its number, its street or its site.
    static func chipIs(_ chip: String, _ p: Place) -> Bool {
        let ph = phone(chip)
        if !ph.isEmpty && ph == phone(p.phone) { return true }
        let s = street(chip)
        if !s.isEmpty && s == street(p.address) { return true }
        let h = host(p.host)
        return !h.isEmpty && !chip.trimmingCharacters(in: .whitespacesAndNewlines).contains(" ") && host(chip) == h
    }

    /// The source of the turn a held chip belongs to by code: a host that is the source's, or words inside its title. Nil when none.
    static func chipSource(_ chip: String, _ sources: [(title: String, url: String)]) -> Int? {
        let c = chip.trimmingCharacters(in: .whitespacesAndNewlines)
        if !c.contains(" ") && c.contains("."), let i = sources.firstIndex(where: { host($0.url) == host(c) }) { return i }
        let f = flat(c)
        if f.split(separator: " ").count < 2 { return nil }
        return sources.firstIndex { within(flat($0.title), f) }
    }

    /// The name of a place from a page title: the part before the first separator.
    static func titleName(_ title: String) -> String {
        let t = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let cuts = [" - ", " | ", " \u{00B7} ", " \u{2013} "].compactMap { t.range(of: $0) }.filter { t.distance(from: t.startIndex, to: $0.lowerBound) >= 3 }
        guard let cut = cuts.min(by: { $0.lowerBound < $1.lowerBound }) else { return t }
        return String(t[..<cut.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// The short note after Suggest again.
    static func againNote(_ name: String) -> String { "\(name.trimmingCharacters(in: .whitespacesAndNewlines)) can be suggested again." }

    /// The source line's count of what was left out, or empty.
    static func leftOutLine(_ n: Int) -> String { n <= 0 ? "" : "\(n) left out" }

    /// One line for the tail of the newest user message, newest first, at most `tailMax`. Empty for an empty list.
    static func tail(_ list: [Place]) -> String {
        let newest = list.enumerated().sorted { $0.element.at != $1.element.at ? $0.element.at > $1.element.at : $0.offset < $1.offset }
            .map(\.element).prefix(tailMax).filter { !$0.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        if newest.isEmpty { return "" }
        return "Not suggested, the person said not for them: " + newest.map { p in
            let n = p.name.trimmingCharacters(in: .whitespacesAndNewlines), a = p.address.trimmingCharacters(in: .whitespacesAndNewlines)
            return a.isEmpty ? n : "\(n) (\(a))"
        }.joined(separator: "; ") + "."
    }

    /// The short note after it was said, with Undo beside it.
    static func note(_ name: String) -> String { "\(name.trimmingCharacters(in: .whitespacesAndNewlines)) is not suggested again." }

    /// The small print of the sheet row.
    static func sheetLine(_ name: String) -> String { "\(name.trimmingCharacters(in: .whitespacesAndNewlines)) is not suggested again" }

    /// The receipt of the tool: what was noted, the place and the reason, one per line.
    static func receipt(_ p: Place, again: Bool) -> String {
        let head = again ? "Suggested again" : "Not suggested again"
        let place = [p.name, p.address].map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: ", ")
        return [head, place, again ? "" : p.reason.trimmingCharacters(in: .whitespacesAndNewlines)].filter { !$0.isEmpty }.joined(separator: "\n")
    }

    /// The Memory page part's heading.
    static func partTitle(_ n: Int) -> String { "\(part) · \(n)" }

    /// The last quiet row of the doctors list for the places hidden as not for the person.
    static func hiddenLine(_ n: Int) -> String { "\(n) not for you" }

    /// Found places past `radiusKm` or with no distance fold into one last row. `km` is the distance of each place in its shown order, nil when not known.
    static func fold(_ km: [Double?], radiusKm: Double = radiusKm) -> Fold {
        var shown: [Int] = [], far: [Int] = [], unknown: [Int] = []
        for (i, d) in km.enumerated() {
            if let d { if d > radiusKm { far.append(i) } else { shown.append(i) } } else { unknown.append(i) }
        }
        let rest = (far + unknown).enumerated().sorted { a, b in
            let x = km[a.element] ?? .greatestFiniteMagnitude, y = km[b.element] ?? .greatestFiniteMagnitude
            return x != y ? x < y : a.offset < b.offset
        }.map(\.element)
        let r = radiusKm.truncatingRemainder(dividingBy: 1) == 0 ? String(Int(radiusKm)) : String(format: "%.1f", radiusKm)
        let line: String
        if rest.isEmpty { line = "" }
        else if far.isEmpty { line = "\(rest.count) more, distance not known" }
        else if unknown.isEmpty { line = "\(rest.count) more, farther than \(r) km" }
        else { line = "\(rest.count) more, farther than \(r) km or distance not known" }
        return Fold(shown: shown, rest: rest, restLine: line)
    }

    /// The radius of the fold: 20 km, or the radius of a near-here search when that is wider.
    static func radius(_ searchKm: Double?) -> Double { max(radiusKm, searchKm ?? 0) }

    /// A distance as a folded row says it.
    static func km(_ m: Double) -> String { String(format: "%.1f km", locale: Locale(identifier: "en_US_POSIX"), m / 1000) }

    /// The one line under the facts of an opened doctor: the fields not found, whether anything was found against it, and the day it was read.
    /// `missing` are field words in the card's order; `flagged` is true when a red flag shows.
    static func notFoundLine(missing: [String], pages: Int, flagged: Bool, read: Date?, zone: TimeZone = .current) -> String {
        var parts: [String] = []
        if !missing.isEmpty { parts.append("Not found: \(missing.joined(separator: ", ")).") }
        if !flagged && pages > 0 { parts.append(pages == 1 ? "Nothing found against it in 1 page." : "Nothing found against it in \(pages) pages.") }
        if let read {
            let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = "d MMM"
            parts.append("Read \(f.string(from: read)).")
        }
        return parts.joined(separator: " ")
    }

    /// The facts line of a folded row: the distance, then at most two known facts. A fact a red flag already says is left out.
    static func foldedLine(distance: String, facts: [String], flag: String) -> String {
        let fl = flag.trimmingCharacters(in: .whitespacesAndNewlines)
        let f = facts.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty && $0.caseInsensitiveCompare(fl) != .orderedSame }.prefix(2)
        let d = distance.trimmingCharacters(in: .whitespacesAndNewlines)
        return ((d.isEmpty ? [] : [d]) + f).joined(separator: " · ")
    }
}
