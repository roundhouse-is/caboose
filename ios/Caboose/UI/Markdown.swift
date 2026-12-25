import SwiftUI

/// The small, safe part of markdown that answers are shown in. The rules and their tests are those of the Android app.
nonisolated enum Block: Equatable {
    case code(String, lang: String = ""), heading(Int, String), item(String, String, Int), quote(String), rule
    /// Every row has as many cells as there are columns. The set holds the columns that line up on the right.
    case table([String], [[String]], Set<Int>)
    case paragraph(String)
    /// On a line of its own: what it shows, and where it is.
    case picture(String, String)
}

/// A piece of a line in one style.
nonisolated struct Span: Equatable {
    var text: String, bold = false, italic = false, code = false, url: String? = nil
}

/// Where text is code, for the screen and for the check of the addresses in an answer: in code nothing is a link, so both must see the same.
nonisolated enum CodeMarks {
    static let fence = 3
    /// The code is still open at the end of the text.
    static let open = -1
    private static let none = 0
    /// Longer code in a line is none. Nothing waits longer for its end.
    static let most = 2_000

    /// Where the same marks as at `i` end.
    static func run(_ s: Addresses.Signs, _ i: Int) -> Int { var e = i; while e < s.count, s[e] == s[i] { e += 1 }; return e }
    /// The marks that make the lines after `line` code, or nil.
    static func fence(_ line: String) -> Addresses.Signs? {
        let l = line.drop(while: \.isWhitespace)
        guard let c = l.first, c == "`" || c == "~" else { return nil }
        let marks = Array(l.prefix { $0 == c }.utf16)
        return marks.count >= fence ? marks : nil
    }
    /// Whether the line that has its first sign at `i` ends the code that `open` began.
    static func closes(_ open: Addresses.Signs, _ s: Addresses.Signs, _ i: Int) -> Bool { i < s.count && s[i] == open[0] && run(s, i) - i >= open.count }
    /// Where the code in a line ends whose first mark is at `i`, with its last mark. It ends with as many marks as it began. `all`: nothing comes after `s`.
    static func end(_ s: Addresses.Signs, _ i: Int, all: Bool = true) -> Int {
        let from = run(s, i)
        var e = from
        while e < s.count, s[e] != 10, e - i < most {
            if s[e] != 96 { e += 1; continue }
            let to = run(s, e)
            if to - e == from - i { return to == s.count && !all ? open : to }
            e = to
        }
        return e >= s.count && s.count - i < most ? open : none
    }
}

nonisolated enum Markdown {
    private static func match(_ p: String, _ s: String) -> Range<String.Index>? { s.range(of: p, options: .regularExpression) }

    private static func cells(_ line: String) -> [String] {
        var l = line.trimmingCharacters(in: .whitespaces)
        if l.hasPrefix("|") { l.removeFirst() }
        if l.hasSuffix("|"), !l.hasSuffix("\\|") { l.removeLast() }
        return l.replacingOccurrences(of: "\\|", with: "\u{1}").split(separator: "|", omittingEmptySubsequences: false)
            .map { $0.replacingOccurrences(of: "\u{1}", with: "|").replacingOccurrences(of: #"<br\s*/?>"#, with: "\n", options: .regularExpression).trimmingCharacters(in: .whitespaces) }
    }

    /// A row of dashes under the first line is what makes a table.
    private static func table(_ lines: [String], _ at: Int) -> (Block, Int)? {
        guard at + 1 < lines.count, lines[at].contains("|"), lines[at + 1].contains("|"), match(#"^\s*\|?\s*:?-+:?\s*(\|\s*:?-+:?\s*)*\|?\s*$"#, lines[at + 1]) != nil else { return nil }
        let cols = cells(lines[at]), marks = cells(lines[at + 1])
        guard cols.count == marks.count else { return nil }
        let rows = lines[(at + 2)...].prefix { $0.contains("|") }.map { l in let c = cells(l); return cols.indices.map { $0 < c.count ? c[$0] : "" } }
        let number = #"^[-+~<>≈]?\s?[$€£]?\d[\d.,: ]*\s?(%|[a-zA-Z°/]{1,4})?$"#
        let end = cols.indices.filter { i in
            (marks[i].hasSuffix(":") && !marks[i].hasPrefix(":"))
                || (rows.contains { !$0[i].isEmpty } && rows.allSatisfy { $0[i].isEmpty || match(number, $0[i]) != nil })
        }
        return (.table(cols, rows, Set(end)), at + 2 + rows.count)
    }

    private static let picture = Pattern(#"^\s*!\[([^\]]*)\]\(\s*<?([^\s<>]+?)>?(?:\s+(?:"[^"]*"|'[^']*'))?\s*\)\s*$"#)
    /// A picture where none can be shown: its words, as a link when it is on the web.
    static func said(_ alt: String, _ src: String) -> String { src.hasPrefix("http") ? "[\(alt.isEmpty ? "Picture" : alt)](\(src))" : alt }

    static func blocks(_ source: String) -> [Block] {
        var out: [Block] = [], para: [String] = [], indents: [Int] = [], i = 0, afterItem = false
        let lines = source.replacingOccurrences(of: "\r", with: "").components(separatedBy: "\n")
        func flush() {
            let t = para.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty { out.append(.paragraph(t)) }
            para = []
        }
        func depth(_ l: String) -> Int {
            let at = l.prefix { $0.isWhitespace }.reduce(0) { $0 + ($1 == "\t" ? 4 : 1) }
            while let last = indents.last, last > at { indents.removeLast() }
            if indents.isEmpty || at > indents.last! + 1 { indents.append(at) }
            return min(indents.count - 1, 3)
        }
        while i < lines.count {
            let l = lines[i], item = afterItem
            afterItem = false
            if let (t, next) = table(lines, i) { flush(); indents = []; out.append(t); i = next; continue }
            let bare = l.drop { $0.isWhitespace }
            if let open = CodeMarks.fence(l) {
                flush(); i += 1
                let lang = bare.dropFirst(open.count).split(separator: " ").first.map(String.init) ?? ""
                var code: [String] = []
                while i < lines.count, !CodeMarks.closes(open, Array(lines[i].drop(while: \.isWhitespace).utf16), 0) { code.append(lines[i]); i += 1 }
                while code.last?.isEmpty == true { code.removeLast() }
                out.append(.code(code.joined(separator: "\n"), lang: lang))
            } else if match(#"^#{1,6}\s+"#, l) != nil {
                flush(); indents = []
                let n = l.prefix { $0 == "#" }.count
                out.append(.heading(n, l.dropFirst(n).trimmingCharacters(in: .whitespaces)))
            } else if match(#"^\s*([-*_])(\s*\1){2,}\s*$"#, l) != nil {
                // Before the list item: "* * *" is a line and not three items.
                flush(); indents = []; out.append(.rule)
            } else if let r = match(#"^\s*[-*+]\s+"#, l) {
                flush(); out.append(.item("•", String(l[r.upperBound...]), depth(l))); afterItem = true
            } else if let r = match(#"^\s*\d+[.)]\s+"#, l) {
                flush(); out.append(.item(bare.prefix { $0.isNumber } + ".", String(l[r.upperBound...]), depth(l))); afterItem = true
            } else if let r = match(#"^\s*>\s?"#, l) {
                flush(); indents = []
                let t = String(l[r.upperBound...])
                if case .quote(let was) = out.last, i > 0, match(#"^\s*>\s?"#, lines[i - 1]) != nil { out[out.count - 1] = .quote(was + "\n" + t) } else { out.append(.quote(t)) }
            } else if bare.isEmpty {
                flush()
            } else if bare.hasPrefix("!["), let m = picture.first(l) {
                flush(); out.append(.picture(m.groups[1].trimmingCharacters(in: .whitespaces), m.groups[2]))
            } else if item, l.hasPrefix("  "), case .item(let mark, let was, let d) = out.last {
                // The rest of a list item that the model broke over two lines.
                out[out.count - 1] = .item(mark, was + " " + bare.trimmingCharacters(in: .whitespaces), d); afterItem = true
            } else {
                if !l.hasPrefix("  ") { indents = [] }
                para.append(l)
            }
            i += 1
        }
        flush()
        return out
    }

    /// An item that begins with a box: whether it is ticked, and its words.
    static func box(_ item: String) -> (on: Bool, words: String)? {
        guard match(#"^\[[ xX]\]\s"#, item) != nil else { return nil }
        return (!item.hasPrefix("[ ]"), item.dropFirst(3).trimmingCharacters(in: .whitespaces))
    }

    /// A line as words and links. One link can be several spans, such as a bold word in it.
    private static func pieces(_ s: String) -> [(text: String, url: String?)] {
        spans(s).reduce(into: []) { l, r in if let u = r.url, l.last?.url == u { l[l.count - 1].text += r.text } else { l.append((r.text, r.url)) } }
    }
    /// A link that stands as its own address.
    private static func bare(_ text: String, _ url: String) -> Bool { text == url || text == shown(url) }
    /// The links that hide their address behind words, once each, for the end of a page that nobody can tap.
    static func links(_ blocks: [Block]) -> [(text: String, url: String)] {
        var seen = Set<String>()
        return blocks.flatMap { b -> [String] in
            switch b {
            case .heading(_, let t), .paragraph(let t), .item(_, let t, _), .quote(let t): [t]
            case .table(let cols, let rows, _): cols + rows.flatMap(\.self)
            case .picture(let alt, let src): [said(alt, src)]
            case .code, .rule: []
            }
        }.flatMap(pieces).compactMap { p in p.url.flatMap { $0.hasPrefix("http") && !bare(p.text, $0) && seen.insert($0).inserted ? (p.text, $0) : nil } }
    }

    /// Without its marks, for a message or a mail. Code keeps its lines, a table becomes one line for each row, and a link shows its address.
    static func plain(_ text: String) -> String {
        func line(_ s: String) -> String { pieces(s).map { p in p.url.map { bare(p.text, $0) ? $0 : "\(p.text) (\($0))" } ?? p.text }.joined() }
        var out = "", list = false
        for b in blocks(text) {
            let item = if case .item = b { true } else { false }
            if !out.isEmpty { out += list && item ? "\n" : "\n\n" }
            list = item
            let said = switch b {
            case .code(let t, _): t
            case .heading(_, let t), .paragraph(let t): line(t)
            case .picture(let alt, let src): line(said(alt, src))
            case .item(let mark, let t, let depth): String(repeating: "  ", count: depth) + (box(t).map { "[\($0.on ? "x" : " ")] \(line($0.words))" } ?? "\(mark) \(line(t))")
            case .quote(let t): t.components(separatedBy: "\n").map { "> " + line($0) }.joined(separator: "\n")
            case .table(let cols, let rows, _): ([cols] + rows).map { $0.map { line($0).replacingOccurrences(of: "\n", with: " ") }.joined(separator: " | ") }.joined(separator: "\n")
            case .rule: "---"
            }
            out += said
        }
        return out
    }

    /// An address as it reads in a sentence: without the scheme, and cut when it is long.
    static func shown(_ url: String) -> String {
        var s = url.range(of: "://").map { String(url[$0.upperBound...]) } ?? url
        if s.hasPrefix("www.") { s.removeFirst(4) }
        while s.hasSuffix("/") { s.removeLast() }
        return s.count > 48 ? s.prefix(48) + "…" : s
    }

    /// `[label](address "title")`. A label may hold one pair of brackets, but no link of its own.
    static let linkWords = #"\[([^\[\]]*(?:\[[^\[\]]*\](?!\()[^\[\]]*)*)\]\(\s*(<[^<>\n]*>|[^\s()<>]*(?:\([^\s()]*\)[^\s()]*)*)(?:\s+(?:"[^"]*"|'[^']*'))?\s*\)"#
    private static let link = try! NSRegularExpression(pattern: linkWords)
    private static func anchored(_ r: NSRegularExpression, _ s: Substring) -> [String]? {
        let t = String(s)
        guard let m = r.firstMatch(in: t, options: .anchored, range: NSRange(t.startIndex..., in: t)) else { return nil }
        return (0..<m.numberOfRanges).map { Range(m.range(at: $0), in: t).map { String(t[$0]) } ?? "" }
    }

    /// The link that begins at `at`: its words, its address and where it ends.
    static func linkAt(_ s: NSString, _ at: Int) -> (words: String, to: String, end: Int)? {
        guard let m = link.firstMatch(in: s as String, options: .anchored, range: NSRange(location: at, length: s.length - at)) else { return nil }
        let to = s.substring(with: m.range(at: 2))
        return (s.substring(with: m.range(at: 1)), to.hasPrefix("<") ? String(to.dropFirst().dropLast()) : to, m.range.upperBound)
    }
    /// The web address that begins `s`, up to where a reader sees its end. `angle`: it stands between `<` and `>`.
    private static func address(_ s: Substring, angle: Bool = false) -> String? {
        let u = Array(s.prefix { !$0.isWhitespace }.utf16)
        guard let from = Addresses.scheme(u, 0) else { return nil }
        let e = angle ? Addresses.reach(u, from) : Addresses.end(u, from)
        return e > from && (!angle || e < u.count && u[e] == 62) ? Addresses.words(u[..<e]) : nil
    }

    /// `f[i](x)` is code that somebody wrote without marks. An address has a scheme, a path or a place in it.
    private static func isAddress(_ to: String, after c: Character?) -> Bool {
        if match(#"^(<|[a-zA-Z][a-zA-Z0-9+.-]*:)"#, to) != nil { return true }
        return to.contains { "/.#?".contains($0) } && c.map { $0.isASCII && ($0.isLetter || $0.isNumber) || "_)]".contains($0) } != true
    }

    /// Only http, https and the app's own links to a chat become links. A link to anything else is its label and nothing more: no address to read, nothing to tap. Without
    /// `links` an address in the text stays text, so that a label cannot open another place than its link would.
    static func spans(_ s: String, _ base: Span = Span(text: ""), links: Bool = true) -> [Span] {
        var out: [Span] = [], plain = "", i = s.startIndex
        func styled(_ t: String, _ change: (inout Span) -> Void = { _ in }) -> Span { var b = base; b.text = t; change(&b); return b }
        func flush() { if !plain.isEmpty { out.append(styled(plain)); plain = "" } }
        while i < s.endIndex {
            let c = s[i], rest = s[i...], next = s.index(after: i)
            if c == "`" {
                let u = Array(rest.utf16.prefix(CodeMarks.most + 100)), n = CodeMarks.run(u, 0), e = CodeMarks.end(u, 0)
                if e > 0 {
                    var t = Addresses.words(u[n..<(e - n)])
                    if n > 1, t.count > 2, t.first == " ", t.last == " " { t = String(t.dropFirst().dropLast()) }
                    flush(); out.append(styled(t) { $0.code = true }); i = s.utf16.index(i, offsetBy: e); continue
                }
                plain += String(repeating: "`", count: n); i = s.utf16.index(i, offsetBy: n); continue
            }
            if c == "*", rest.hasPrefix("**") {
                let from = s.index(i, offsetBy: 2)
                if let e = s[from...].range(of: "**"), e.lowerBound > from {
                    flush(); out += spans(String(s[from..<e.lowerBound]), styled("") { $0.bold = true }, links: links); i = e.upperBound; continue
                }
            } else if c == "*", next < s.endIndex, !s[next].isWhitespace, let e = s[next...].firstIndex(of: "*"), e > next {
                flush(); out += spans(String(s[next..<e]), styled("") { $0.italic = true }, links: links); i = s.index(after: e); continue
            }
            let picture = rest.hasPrefix("![")
            if c == "[" || picture, links, base.url == nil, let m = anchored(link, picture ? rest.dropFirst() : rest) {
                let to = m[2].hasPrefix("<") ? String(m[2].dropFirst().dropLast()) : m[2], end = s.index(i, offsetBy: m[0].count + (picture ? 1 : 0))
                let opens = match(#"^https?://\S*$|^chat:[\w-]+$"#, to) != nil
                if opens, !picture {
                    flush(); out += m[1].allSatisfy(\.isWhitespace) ? [styled(shown(to)) { $0.url = to }] : spans(m[1], styled("") { $0.url = to }, links: false); i = end; continue
                }
                if !opens, isAddress(m[2], after: i == s.startIndex ? nil : s[s.index(before: i)]) { flush(); out += spans(m[1], base, links: false); i = end; continue }
            }
            if c == "<", links, base.url == nil, let u = address(s[next...], angle: true) {
                flush(); out.append(styled(shown(u)) { $0.url = u }); i = s.utf16.index(i, offsetBy: u.utf16.count + 2); continue
            }
            if c == "h", links, base.url == nil, let u = address(rest) {
                flush(); out.append(styled(shown(u)) { $0.url = u }); i = s.utf16.index(i, offsetBy: u.utf16.count); continue
            }
            plain.append(c); i = next
        }
        flush()
        return out
    }
}

struct MarkdownView: View {
    let text: String
    /// A table of names with numbers can be seen as a chart. Not while the answer is still being written.
    var charts = false
    /// Set for a whole document, which can be long. `tick` turns the box with this number, counted from the start, and `load` gets a picture from the web.
    struct Page { let tick: ((Int) -> Void)?; let store: Store; let load: ((String) async -> String?)? }
    var page: Page?
    @ScaledMetric(relativeTo: .body) private var size = 17
    @ScaledMetric(relativeTo: .body) private var indent = 22
    @State private var opening: URL?
    @State private var gone = false
    @State private var asks = false
    @Environment(Router.self) private var router: Router?
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.partUse) private var use
    @Environment(\.answerPlaces) private var places
    @State private var own = ChipState()
    /// Shared with the screen when its parts can be held, so a tap and a hold anywhere on it show on the chip.
    private var chips: ChipState { use?.picker.chips ?? own }

    var body: some View {
        Group { if page == nil { VStack(alignment: .leading, spacing: 10) { rows } } else { LazyVStack(alignment: .leading, spacing: 10) { rows } } }
        .frame(maxWidth: .infinity, alignment: .leading)
        .foregroundStyle(Ink.text)
        // A link is never followed on sight: the whole address comes first.
        .environment(\.openURL, OpenURLAction { u in
            if let w = Chips.words(u) { chips.copy(w); return .handled }
            if u.absoluteString.hasPrefix(PastChats.scheme) { gone = router?.open(ref: String(u.absoluteString.dropFirst(PastChats.scheme.count))) != true } else { opening = u; asks = true }
            return .handled
        })
        .environment(\.chipState, chips)
        .choices($gone, "That chat is not on this iPhone any more.")
        .background { Color.clear.opens($asks, opening) }
    }

    private var rows: some View {
        var boxes = 0
        let all = Markdown.blocks(text).map { b in
            defer { if case .item(_, let t, _) = b, Markdown.box(t) != nil { boxes += 1 } }
            return (b, boxes)
        }
        return ForEach(all.indices, id: \.self) { i in
            if case .heading(2, let h) = all[i].0, h.caseInsensitiveCompare("How this was checked") == .orderedSame {
                let nextBody: String? = (i + 1 < all.count) ? {
                    if case .paragraph(let p) = all[i + 1].0 { return p }
                    return nil
                }() : nil
                if let nextBody {
                    DisclosureGroup("How this was checked") {
                        line(nextBody).padding(.top, 4)
                    }
                    .voice(.smallStrong, Ink.soft)
                    .padding(.top, 4)
                }
            } else if i > 0, case .heading(2, let h) = all[i - 1].0, h.caseInsensitiveCompare("How this was checked") == .orderedSame, case .paragraph = all[i].0 {
                EmptyView()
            } else {
                row(all[i].0, box: all[i].1).part(i, chips: Chips.of(all[i].0)) { [text] in Parts.of(Markdown.blocks(text)) }
            }
        }
    }
    @ViewBuilder private func row(_ b: Block, box n: Int) -> some View {
        switch b {
        case .paragraph(let t): if places?.greys(t) == true { NotForMeItem { line(t) } } else { line(t) }
        case .picture(let alt, let src):
            if let page { DocumentPicture(alt: alt, src: src, store: page.store, load: page.load) }
            else if PageReading.picture(src) != nil { AnswerPicture(alt: alt, src: src) }
            else { line(Markdown.said(alt, src)) }
        case .heading(let n, let t):
            line(t, size * (n == 1 ? (page == nil ? 1.25 : (dynamicTypeSize.isAccessibilitySize ? 1.15 : 1.45)) : 1.1), strong: true)
                .fixedSize(horizontal: false, vertical: true)
                .multilineTextAlignment(.leading)
                .accessibilityAddTraits(.isHeader)
                .padding(.top, 4)
        case .item(let mark, let t, let depth):
            Group {
                if let (on, words) = Markdown.box(t) {
                    let item = HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Image(systemName: on ? "checkmark.square.fill" : "square").font(.system(size: size * 1.15)).foregroundStyle(on ? Ink.green : Ink.soft).accessibilityHidden(true)
                        line(words)
                    }
                    if let tick = page?.tick {
                        Button { tick(n) } label: { item.frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect) }
                            .buttonStyle(.plain).sensoryFeedback(.selection, trigger: on).accessibilityElement(children: .combine).accessibilityAddTraits(on ? [.isToggle, .isSelected] : .isToggle)
                    } else { item.accessibilityElement(children: .combine).accessibilityValue(on ? "Done" : "Not done") }
                } else {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text(mark).font(Face.text(size)).foregroundStyle(Ink.faint).frame(minWidth: indent * 0.7, alignment: .leading)
                        if places?.greys(t) == true { NotForMeItem { line(t) } } else { line(t) }
                    }
                    .accessibilityElement(children: .combine)
                }
            }
            .padding(.leading, indent * 0.8 * CGFloat(depth))
        case .quote(let t):
            let isClear = t.hasPrefix("**Clear answer**")
            let isWarn = t.hasPrefix("**Partly answered**") || t.hasPrefix("**Open question**") || t.hasPrefix("**Light report:")
            if isClear || isWarn {
                let bar = isClear ? Ink.green : Ink.amber
                let fill = isClear ? Ink.greenFill : Ink.amberFill
                line(t)
                    .padding(.vertical, 10)
                    .padding(.leading, 14)
                    .padding(.trailing, 12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(fill, in: .rect(cornerRadius: 8))
                    .overlay(alignment: .leading) { Rectangle().fill(bar).frame(width: 3).padding(.vertical, 2) }
            } else if t.trimmingCharacters(in: .whitespaces).hasPrefix("\"") {
                line(t).fixedSize(horizontal: false, vertical: true)
                    .padding(.vertical, 10).padding(.leading, 14).padding(.trailing, 12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Ink.amberFill, in: .rect(cornerRadius: 8))
                    .overlay(alignment: .leading) { Rectangle().fill(Ink.amber).frame(width: 3).padding(.vertical, 2) }
            } else {
                line(t).foregroundStyle(Ink.soft).padding(.leading, 14).overlay(alignment: .leading) { Rectangle().fill(Ink.line).frame(width: 3) }
            }
        case .rule: Rule().padding(.vertical, 4)
        case .code(let t, let lang):
            if page != nil, let c = Cards.chart(lang, t) { ChartView(chart: c) } else {
            Sideways(top: 12) { Text(t).voice(.mono).padding(12) }
                .frame(maxWidth: .infinity, alignment: .leading).background(Ink.raised, in: .rect(cornerRadius: 8))
            }
        case .table(let cols, let rows, let end):
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(rows.indices, id: \.self) { r in
                        VStack(alignment: .leading, spacing: 6) {
                            ForEach(cols.indices, id: \.self) { c in
                                let val = c < rows[r].count ? rows[r][c] : ""
                                if c == 0 {
                                    line(val, size, strong: true)
                                } else {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(cols[c]).voice(.label, Ink.faint)
                                        line(val, size * 0.92)
                                    }
                                }
                            }
                        }
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .card(Ink.line, fill: Ink.surface)
                    }
                }
                .padding(.bottom, 6)
            } else {
                Sideways {
                    TableLayout(columns: cols.count, widest: size * 8.5, right: end) {
                        ForEach(cols.indices, id: \.self) { line(cols[$0], size * 0.9, strong: true) }
                        ForEach(rows.indices, id: \.self) { r in ForEach(cols.indices, id: \.self) { line(rows[r][$0], size * 0.9) } }
                        ForEach(rows.indices, id: \.self) { Rule(heavy: $0 == 0) }
                    }
                }
                .padding(.bottom, 6)
            }
            if charts, let c = CardNet.chart(cols, rows) { AsChart(chart: c) }
        }
    }

    /// Inline code is a chip, see docs/design/tap-to-copy.md.
    private func line(_ t: String, _ at: CGFloat? = nil, strong: Bool = false) -> some View { ChipWords(spans: Markdown.spans(t), size: at ?? size, strong: strong) }
}

/// Something that may be wider than the screen. Where more of it is out of sight, the edge fades and an arrow points there. The bar of the
/// system shows only while a finger moves, and a table can end between two columns and look whole.
struct Sideways<Content: View>: View {
    /// Where the first line starts. The arrow stands beside it, since the middle of a long table can be out of sight.
    var top: CGFloat = 0
    @ViewBuilder let content: Content
    @ScaledMetric(relativeTo: .body) private var wide = 44
    private struct More: Equatable { var left = false, right = false }
    @State private var more = More()
    var body: some View {
        ScrollView(.horizontal) { content }
            .scrollBounceBehavior(.basedOnSize, axes: .horizontal).scrollIndicators(.hidden)
            .onScrollGeometryChange(for: More.self) { More(left: $0.contentOffset.x > 4, right: $0.contentOffset.x + $0.containerSize.width < $0.contentSize.width - 4) } action: { _, now in more = now }
            .mask {
                HStack(spacing: 0) {
                    edge(more.left, .leading, .trailing)
                    Color.black
                    edge(more.right, .trailing, .leading)
                }
            }
            .overlay(alignment: .topLeading) { if more.left { arrow("chevron.left") } }
            .overlay(alignment: .topTrailing) { if more.right { arrow("chevron.right") } }
    }
    /// Nothing is left of the text where the arrow stands.
    private func edge(_ fades: Bool, _ from: UnitPoint, _ to: UnitPoint) -> some View {
        LinearGradient(stops: [.init(color: fades ? .clear : .black, location: 0.28), .init(color: .black, location: 1)], startPoint: from, endPoint: to).frame(width: wide)
    }
    private func arrow(_ name: String) -> some View { Image(systemName: name).resizable().scaledToFit().fontWeight(.bold).frame(width: wide * 0.2, height: wide * 0.32).padding(.top, top + wide * 0.06).foregroundStyle(Ink.text).allowsHitTesting(false).accessibilityHidden(true) }
}

/// The cells row by row, then one rule under each row but the last. `Grid` gives a cell that wraps the height of one line when it
/// stands in a sideways scroll view.
nonisolated struct TableLayout: Layout {
    let columns: Int, widest: CGFloat, right: Set<Int>
    private let gap = 16.0, air = 8.0

    private func measure(_ views: Subviews) -> (widths: [CGFloat], heights: [CGFloat], rules: Int) {
        // rows * columns cells and rows - 1 rules
        let rows = (views.count + 1) / (columns + 1), cells = rows * columns
        let widths = (0..<columns).map { c in stride(from: c, to: cells, by: columns).map { min(widest, views[$0].sizeThatFits(.unspecified).width.rounded(.up)) }.max() ?? 0 }
        let heights = (0..<rows).map { r in (0..<columns).map { views[r * columns + $0].sizeThatFits(ProposedViewSize(width: widths[$0], height: nil)).height }.max() ?? 0 }
        return (widths, heights, cells)
    }
    private func width(_ w: [CGFloat]) -> CGFloat { w.reduce(0, +) + gap * Double(columns - 1) }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let m = measure(subviews)
        return CGSize(width: width(m.widths), height: m.heights.reduce(0, +) + air * 2 * Double(m.heights.count - 1))
    }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let m = measure(subviews)
        var y = bounds.minY
        for (r, high) in m.heights.enumerated() {
            var x = bounds.minX
            for c in 0..<columns {
                let w = m.widths[c]
                subviews[r * columns + c].place(at: CGPoint(x: right.contains(c) ? x + w : x, y: y), anchor: right.contains(c) ? .topTrailing : .topLeading, proposal: ProposedViewSize(width: w, height: high))
                x += w + gap
            }
            y += high + air
            if m.rules + r < subviews.count { subviews[m.rules + r].place(at: CGPoint(x: bounds.minX, y: y), anchor: .leading, proposal: ProposedViewSize(width: width(m.widths), height: nil)) }
            y += air
        }
    }
}
