import Foundation

/// A piece of a text from one heading to the next, or of about a page where there is none.
nonisolated struct DocPart: Equatable {
    let number: Int, title: String, level: Int
    /// Where it stands, as places of signs.
    let range: Range<Int>
    /// It does not start with its heading: the part before it does.
    var goesOn = false
}

nonisolated enum DocParts {
    private static let most = 2_500
    private static let heading = Pattern(#"^(#{1,6})\s+(.*)$"#)
    private struct Section { let title: String, level: Int, from: Int }

    /// The headings of `text` with where they stand. A # in a block of code is none.
    private static func sections(_ text: String) -> [Section] {
        var out: [Section] = [], at = 0, code = false
        for l in text.split(separator: "\n", omittingEmptySubsequences: false) {
            if isFence(l) { code.toggle() } else if !code, l.hasPrefix("#"), let m = heading.first(String(l)) {
                let t = m.groups[2].trimmingCharacters(in: .whitespaces)
                out.append(Section(title: String(t.reversed().drop { $0 == "#" }.reversed()).trimmingCharacters(in: .whitespaces), level: m.groups[1].count, from: at))
            }
            at += l.count + 1
        }
        return out.isEmpty || !String(text.prefix(out[0].from)).isBlank ? [Section(title: "", level: 0, from: 0)] + out : out
    }
    static func isFence(_ l: some StringProtocol) -> Bool { l.drop(while: \.isWhitespace).hasPrefix("```") }

    static func of(_ text: String, _ kind: DocKind) -> [DocPart] {
        guard !text.isBlank else { return [] }
        let top = Section(title: "", level: 0, from: 0), c = Array(text)
        let s = switch kind {
        case .markdown: sections(text)
        case .web: { $0.first?.from == 0 ? $0 : [top] + $0 }(DocWeb.headings(text).map { Section(title: $0.title, level: $0.level, from: $0.from) })
        case .csv, .text: [top]
        }
        var out: [DocPart] = []
        for (i, h) in s.enumerated() {
            let end = i + 1 < s.count ? s[i + 1].from : c.count
            var from = i == 0 ? 0 : h.from, first = true
            while from < end || first {
                let to = end - from <= most ? end : split(c, from, end)
                out.append(DocPart(number: out.count + 1, title: h.title, level: h.level, range: from..<to, goesOn: !first))
                from = to; first = false
            }
        }
        return out
    }
    /// Between paragraphs when one ends in the second half of the piece, else between lines, else anywhere.
    private static func split(_ c: [Character], _ from: Int, _ end: Int) -> Int {
        let last = from + most
        func before(_ n: Int, _ is: (Int) -> Bool) -> Int? { stride(from: n, to: from, by: -1).first(where: `is`) }
        if let p = before(last - 2, { c[$0] == "\n" && c[$0 + 1] == "\n" }), p >= from + most / 2 { return min(p + 2, end) }
        return before(last - 1) { c[$0] == "\n" }.map { $0 + 1 } ?? last
    }
    /// What the parts say, for reading.
    static func texts(_ text: String, _ kind: DocKind) -> [String] {
        let c = Array(text)
        return of(text, kind).map { String(c[$0.range]).trimmingCharacters(in: .newlines) }
    }

    private static let count = Pattern(#"^\d+(?:\.\d+)*[.)]?\s+"#), number = Pattern(#"^(?:part )?(\d+)$"#), marks = Pattern("[*_`]"), gaps = Pattern(#"\s+"#)
    private static func plain(_ s: String) -> String {
        var t = gaps.replacing(marks.replacing(String(s.drop { $0 == "#" || $0 == " " }), with: ""), with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        while t.hasSuffix(":") { t.removeLast() }
        return t.lowercased()
    }

    enum Pick { case one(Range<Int>, headed: Bool), none(String) }
    /// The place that `name` means: the number of a part, or a heading. `put` decides whether the headings under it go too.
    static func pick(_ text: String, _ kind: DocKind, _ name: String, put: String) -> Pick {
        let want = plain(name), all = of(text, kind), s = kind == .markdown ? sections(text) : []
        let same: [(Section) -> Bool] = [{ plain($0.title) == want }, { count.replacing(plain($0.title), with: "") == count.replacing(want, with: "") }]
        let hits = same.lazy.map { f in s.filter { $0.level > 0 && f($0) } }.first { !$0.isEmpty } ?? []
        if hits.count > 1 { return .none("the heading \"\(name.prefix(60))\" is there \(hits.count) times. Use the number of the part") }
        if let h = hits.first {
            let deep = put.isBlank || sections(put).contains { $0.level > h.level }
            return .one(h.from..<(s.first { $0.from > h.from && (!deep || $0.level <= h.level) }?.from ?? text.count), headed: true)
        }
        if let n = number.first(want).flatMap({ Int($0.groups[1]) }), all.indices.contains(n - 1) { let p = all[n - 1]; return .one(p.range, headed: p.level > 0 && !p.goesOn) }
        return .none("no part \"\(name.prefix(60))\". There are: " + names(all))
    }
    /// "1 Plants, 2 Costs".
    static func names(_ parts: [DocPart], _ most: Int = 600) -> String {
        var out = ""
        for p in parts {
            let t = "\(p.number) \(p.title.isBlank ? "(no heading)" : String(p.title.prefix(60)))" + (p.goesOn ? " (goes on)" : "")
            if out.count + t.count > most { return out + ", and \(parts.count - p.number + 1) more" }
            out += (out.isEmpty ? "" : ", ") + t
        }
        return out
    }
}

/// Puts the changes of one call into a text: all of them or none. Each place is looked for in the text as it was.
nonisolated enum DocEdit {
    enum Out: Equatable { case done(String), fault(String) }
    private struct Place { var range: Range<Int>, put: String, nth = 0 }

    static func apply(_ text: String, _ kind: DocKind, _ changes: [Change]) -> Out {
        guard kind == .web else { return put(text, kind, changes) }
        // From one heading to the next is no whole piece of a page: tags begin before it and end in it.
        if changes.contains(where: { if case .part = $0 { true } else { false } }) { return .fault("a web page has no parts to replace. Use find with words copied from its text, or give the whole text.") }
        let end = DocWeb.end(text), out = put(String(text.dropLast(end.count)), kind, changes)
        if case .done(let t) = out, DocWeb.end(t).isEmpty { return .done(t + end) }
        return out
    }
    private static func put(_ text: String, _ kind: DocKind, _ changes: [Change]) -> Out {
        let c = Array(text)
        var places: [Place] = [], end = ""
        for (i, change) in changes.enumerated() {
            let who = changes.count > 1 ? "change \(i + 1): " : ""
            switch change {
            case .end(let put):
                let before = end.isEmpty ? text : end, rest = goesOn(before, put.trimmingCharacters(in: .newlines))
                if !rest.isEmpty { end += joint(before, rest, kind) + rest }
            case .part(let name, let put):
                switch DocParts.pick(text, kind, name, put: put) {
                case .none(let why): return .fault("\(who)\(why).")
                case .one(let r, let headed):
                    let from = put.isBlank && r.upperBound == c.count ? c[..<r.lowerBound].lastIndex { !$0.isWhitespace }.map { $0 + 1 } ?? 0 : r.lowerBound
                    places.append(Place(range: from..<r.upperBound, put: part(c, r, headed, put), nth: i + 1))
                }
            case .find(let words, let put):
                let hits = find(c, words)
                if hits.isEmpty { return .fault("\(who)the words of find are not in the document. \(near(text, words))") }
                // The same words given once for each of their places: all of them are meant.
                let same = changes.indices.filter { if case .find(words, _) = changes[$0] { true } else { false } }
                if hits.count > 1, hits.count != same.count { return .fault("\(who)the words of find stand in \(hits.count) places. Take more of the text around the right one.") }
                let h = hits[hits.count > 1 ? same.firstIndex(of: i)! : 0]
                var p = gap(c, h.range, ticks(String(c[h.range]), words, h.exact ? put : put.trimmingCharacters(in: .newlines)))
                p.nth = i + 1
                places.append(p)
            }
        }
        places.sort { $0.range.lowerBound < $1.range.lowerBound }
        for (a, b) in zip(places, places.dropFirst()) where b.range.lowerBound < a.range.upperBound || a.range.lowerBound == b.range.lowerBound {
            return .fault("change \(min(a.nth, b.nth)) and change \(max(a.nth, b.nth)) are about the same place. Make one of them.")
        }
        var out: [Character] = [], at = 0
        for p in places { out += c[at..<p.range.lowerBound]; out += p.put; at = p.range.upperBound }
        out += c[at...]
        if !end.isEmpty {
            // A part that was rewritten at the end brings its own last line.
            while out.last == "\n" { out.removeLast() }
            out += end
        }
        return out.count > DocWrite.most ? .fault("the document would be longer than \(DocWrite.most) characters.") : .done(String(out))
    }

    /// A part. The heading stays when `put` does not bring one. Nothing in the place of a part takes its heading along.
    private static func part(_ c: [Character], _ r: Range<Int>, _ headed: Bool, _ put: String) -> String {
        if put.isBlank { return "" }
        let body = put.trimmingCharacters(in: .newlines), keeps = headed && !body.drop(while: \.isWhitespace).hasPrefix("#")
        return (keeps ? String(c[r].prefix { $0 != "\n" }) + "\n\n" : "") + body + (r.upperBound < c.count ? "\n\n" : c.last == "\n" ? "\n" : "")
    }

    // MARK: The end

    private static let item = Pattern(#"^\s*(?:[-*+]|\d+[.)])\s"#)
    private static func shape(_ l: String) -> Int { let t = l.drop(while: \.isWhitespace); return item.matches(l) ? 1 : t.hasPrefix("|") ? 2 : t.hasPrefix(">") ? 3 : 0 }
    /// What stands between the end of `text` and `put`. A list or table goes on, anything else is a new paragraph. `cutBack` leaves a space
    /// where a sentence ended.
    private static func joint(_ text: String, _ put: String, _ kind: DocKind) -> String {
        if text.isBlank || text.hasSuffix(" ") { return "" }
        guard kind == .markdown else { return "\n" }
        let lines = text.split(separator: "\n"), a = shape(lines.last.map(String.init) ?? ""), b = shape(put.split(separator: "\n").first.map(String.init) ?? "")
        return a != 0 && a == b || lines.count(where: DocParts.isFence) % 2 == 1 ? "\n" : "\n\n"
    }
    /// Fewer equal signs than this can be chance, such as a short item that is there twice.
    private static let same = 20
    /// `put` without its start when that is the end of `text` once more: who goes on often says the last line again.
    private static func goesOn(_ text: String, _ put: String) -> String {
        let t = Array(text.suffix(1_200).reversed().drop(while: \.isWhitespace).reversed()), p = Array(put)
        guard let n = stride(from: min(p.count, t.count, 600), through: same, by: -1).first(where: { n in t.suffix(n).elementsEqual(p[..<n]) && (n == p.count || !(p[n].isLetter || p[n].isNumber)) }) else { return put }
        let rest = p[n...]
        return String(rest.starts(with: "\n") && !rest.starts(with: "\n\n") ? rest.dropFirst() : rest.drop { $0 == " " })
    }

    private static let bare = Pattern(#"\n#{1,6} [^\n]*$"#)
    /// What arrived of a text that was cut off, without its last line when that is not whole, so that the rest can be added.
    static func cutBack(_ text: String, _ kind: DocKind) -> String {
        let c = Array(text), line = c.lastIndex(of: "\n") ?? -1
        if kind == .web { return line > 0 && c.count - line <= 300 ? trimmed(String(c[..<line])) : c.lastIndex { $0 == ">" || $0 == "}" }.map { String(c[...$0]) } ?? text }
        if line > 0, c.count - line - 1 <= 300 { return full(String(c[..<line])) }
        let from = max(0, c.count - 1_000), tail = String(c[from...])
        guard let m = tail.matches(of: /[.!?:。！？]["')\]]*\s/).last else { return trimmed(text) + " " }
        let end = from + tail.distance(from: tail.startIndex, to: m.range.upperBound) - 1
        return end <= line ? full(String(c[..<line])) : trimmed(String(c[..<end])) + " "
    }
    /// Without headings that have nothing under them, which would be written again with what follows.
    private static func full(_ text: String) -> String {
        let t = trimmed(text)
        guard let m = bare.first(t) else { return t }
        return full((t as NSString).substring(to: m.range.location))
    }
    private static func trimmed(_ s: String) -> String { String(s.reversed().drop(while: \.isWhitespace).reversed()) }

    // MARK: Finding a place

    /// Where `words` stand: as written, else without regard to spaces, line breaks, ticks and the kind of quotes.
    private static func find(_ c: [Character], _ words: String) -> [(range: Range<Int>, exact: Bool)] {
        func all(_ c: [Character], _ w: [Character]) -> [Int] {
            var out: [Int] = [], i = 0
            while i + w.count <= c.count { if c[i] == w[0], c[i..<i + w.count].elementsEqual(w) { out.append(i); i += w.count } else { i += 1 } }
            return out
        }
        // "- Milk" is also the start of "- Milk powder". The one that is a line of its own is meant.
        func best(_ l: [Range<Int>]) -> [Range<Int>] { let w = l.count < 2 ? [] : l.filter { whole(c, $0) }; return w.count == 1 ? w : l }
        let w = Array(words), exact = w.isEmpty ? [] : all(c, w)
        if !exact.isEmpty { return best(exact.map { $0..<$0 + w.count }).map { ($0, true) } }
        let (t, at) = plain(c), f = Array(String(plain(w).signs).trimmingCharacters(in: .whitespaces))
        return f.isEmpty ? [] : best(all(t, f).map { at[$0]..<at[$0 + f.count - 1] + 1 }).map { ($0, false) }
    }
    private static func whole(_ c: [Character], _ r: Range<Int>) -> Bool {
        c[..<r.lowerBound].reversed().prefix { $0 != "\n" }.allSatisfy(\.isWhitespace) && (r.upperBound == c.count || c[r.upperBound - 1] == "\n" || c[r.upperBound...].prefix { $0 != "\n" }.allSatisfy(\.isWhitespace))
    }
    /// `c` with one space for any gap, and for each sign where it stands in `c`.
    private static func plain(_ c: [Character]) -> (signs: [Character], at: [Int]) {
        var out: [Character] = [], at: [Int] = []
        for (i, s) in c.enumerated() {
            if s.isWhitespace { if out.last != " " { out.append(" "); at.append(i) }; continue }
            let same: Character = switch s {
            case "\u{2019}", "\u{2018}": "'"
            case "\u{201C}", "\u{201D}", "\u{201E}": "\""
            case "\u{2010}", "\u{2011}", "\u{2013}", "\u{2014}": "-"
            case "x", "X": i > 0 && c[i - 1] == "[" && i + 1 < c.count && c[i + 1] == "]" ? " " : s
            default: s
            }
            out.append(same); at.append(i)
        }
        return (out, at)
    }
    /// The model may know the list without the ticks that a person has set since. Those stay.
    private static func ticks(_ was: String, _ find: String, _ put: String) -> String {
        func set(_ s: String) -> Set<String> { Set(Ticks.all(s).filter(\.on).map(\.words)) }
        let keep = set(was).subtracting(set(find))
        return keep.isEmpty ? put : put.split(separator: "\n", omittingEmptySubsequences: false).map { l in Ticks.box(l).flatMap { keep.contains($0.words) && !$0.on ? Ticks.turned(l) : nil } ?? String(l) }.joined(separator: "\n")
    }
    /// A line that is taken out leaves no empty one behind.
    private static func gap(_ c: [Character], _ r: Range<Int>, _ put: String) -> Place {
        guard put.isEmpty, whole(c, r), r.upperBound < c.count, c[r.upperBound] == "\n" else { return Place(range: r, put: put) }
        return Place(range: (c[..<r.lowerBound].lastIndex(of: "\n").map { $0 + 1 } ?? 0)..<r.upperBound + 1, put: "")
    }
    /// The line most like `find`, so that the next try can copy it.
    private static func near(_ text: String, _ find: String) -> String {
        let want = Set(WordSearch.terms(find))
        let l = text.split(separator: "\n").map { ($0.trimmingCharacters(in: .whitespaces), Set(WordSearch.terms(String($0))).intersection(want).count) }.reduce(("", 0)) { $1.1 > $0.1 ? $1 : $0 }
        return l.1 == 0 ? "Read it with \(DocRead.name) first." : "Nearest line: \"\(l.0.prefix(200))\""
    }
}

/// The boxes of checklists in a text, counted from its start. One in a block of code is none.
nonisolated enum Ticks {
    private static let mark = Pattern(#"^(\s*(?:[-*+]|\d+[.)])\s+)\[([ xX])](?=\s)(.*)$"#)
    static func box(_ line: some StringProtocol) -> (on: Bool, words: String)? { mark.first(String(line)).map { ($0.groups[2] != " ", $0.groups[3].trimmingCharacters(in: .whitespaces)) } }
    /// The line with its tick set or taken away.
    static func turned(_ line: some StringProtocol) -> String? { mark.first(String(line)).map { "\($0.groups[1])[\($0.groups[2] == " " ? "x" : " ")]\($0.groups[3])" } }
    static func all(_ text: String) -> [(on: Bool, words: String)] { text.split(separator: "\n").compactMap(box) }

    static func flip(_ text: String, _ nth: Int) -> String? {
        var n = 0, code = false, lines = text.split(separator: "\n", omittingEmptySubsequences: false).map(String.init)
        for i in lines.indices {
            if DocParts.isFence(lines[i]) { code.toggle(); continue }
            guard !code, let now = turned(lines[i]) else { continue }
            if n == nth { lines[i] = now; return lines.joined(separator: "\n") }
            n += 1
        }
        return nil
    }
}
