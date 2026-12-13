import SwiftUI

/// The small, safe part of markdown that answers are shown in. The rules and their tests are those of the Android app.
nonisolated enum Block: Equatable {
    case code(String), heading(Int, String), item(String, String, Int), quote(String), rule
    /// Every row has as many cells as there are columns. The set holds the columns that line up on the right.
    case table([String], [[String]], Set<Int>)
    case paragraph(String)
}

/// A piece of a line in one style.
nonisolated struct Span: Equatable {
    var text: String, bold = false, italic = false, code = false, url: String? = nil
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
            if bare.hasPrefix("```") {
                flush(); i += 1
                var code: [String] = []
                while i < lines.count, !lines[i].drop(while: \.isWhitespace).hasPrefix("```") { code.append(lines[i]); i += 1 }
                while code.last?.isEmpty == true { code.removeLast() }
                out.append(.code(code.joined(separator: "\n")))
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

    /// An address as it reads in a sentence: without the scheme, and cut when it is long.
    static func shown(_ url: String) -> String {
        var s = url.range(of: "://").map { String(url[$0.upperBound...]) } ?? url
        if s.hasPrefix("www.") { s.removeFirst(4) }
        while s.hasSuffix("/") { s.removeLast() }
        return s.count > 48 ? s.prefix(48) + "…" : s
    }

    private static let link = try! NSRegularExpression(pattern: #"\[([^\[\]]+)\]\((https?://[^\s()]*(?:\([^\s()]*\)[^\s()]*)*)(?:\s+"[^"]*")?\)"#)
    private static let bareLink = try! NSRegularExpression(pattern: #"https?://[^\s<>"]+"#)
    private static func anchored(_ r: NSRegularExpression, _ s: Substring) -> [String]? {
        let t = String(s)
        guard let m = r.firstMatch(in: t, options: .anchored, range: NSRange(t.startIndex..., in: t)) else { return nil }
        return (0..<m.numberOfRanges).map { Range(m.range(at: $0), in: t).map { String(t[$0]) } ?? "" }
    }

    /// Only http and https become links. Every other target stays as the characters it was sent in.
    static func spans(_ s: String, _ base: Span = Span(text: "")) -> [Span] {
        var out: [Span] = [], plain = "", i = s.startIndex
        func styled(_ t: String, _ change: (inout Span) -> Void = { _ in }) -> Span { var b = base; b.text = t; change(&b); return b }
        func flush() { if !plain.isEmpty { out.append(styled(plain)); plain = "" } }
        while i < s.endIndex {
            let c = s[i], rest = s[i...], next = s.index(after: i)
            if c == "`", let e = s[next...].firstIndex(of: "`"), e > next {
                flush(); out.append(styled(String(s[next..<e])) { $0.code = true }); i = s.index(after: e); continue
            }
            if c == "*", rest.hasPrefix("**") {
                let from = s.index(i, offsetBy: 2)
                if let e = s[from...].range(of: "**"), e.lowerBound > from {
                    flush(); out += spans(String(s[from..<e.lowerBound]), styled("") { $0.bold = true }); i = e.upperBound; continue
                }
            } else if c == "*", next < s.endIndex, !s[next].isWhitespace, let e = s[next...].firstIndex(of: "*"), e > next {
                flush(); out += spans(String(s[next..<e]), styled("") { $0.italic = true }); i = s.index(after: e); continue
            }
            if c == "[", base.url == nil, let m = anchored(link, rest) {
                flush(); out += spans(m[1], styled("") { $0.url = m[2] }); i = s.index(i, offsetBy: m[0].count); continue
            }
            if c == "h", base.url == nil, i == s.startIndex || !(s[s.index(before: i)].isLetter || s[s.index(before: i)].isNumber), let m = anchored(bareLink, rest) {
                var u = m[0].range(of: "**").map { String(m[0][..<$0.lowerBound]) } ?? m[0]
                while let l = u.last, ".,;:!?*'".contains(l) || (l == ")" && u.count { $0 == ")" } > u.count { $0 == "(" }) { u.removeLast() }
                if u.count > 8 { flush(); out.append(styled(shown(u)) { $0.url = u }); i = s.index(i, offsetBy: u.count); continue }
            }
            plain.append(c); i = next
        }
        flush()
        return out
    }
}

struct MarkdownView: View {
    let text: String
    @ScaledMetric(relativeTo: .body) private var size = 17
    @ScaledMetric(relativeTo: .body) private var indent = 22
    @State private var opening: URL?
    @Environment(\.openURL) private var open

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(Array(Markdown.blocks(text).enumerated()), id: \.offset) { _, b in row(b) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .foregroundStyle(Ink.text).textSelection(.enabled)
        // A link is never followed on sight: the whole address comes first.
        .environment(\.openURL, OpenURLAction { opening = $0; return .handled })
        .alert("Open \(opening?.host() ?? "this address") in your browser?", isPresented: Binding { opening != nil } set: { if !$0 { opening = nil } }, presenting: opening) { u in
            Button("Open") { open(u) }
            Button("Cancel", role: .cancel) {}
        } message: { Text($0.absoluteString) }
    }

    @ViewBuilder private func row(_ b: Block) -> some View {
        switch b {
        case .paragraph(let t): line(t)
        case .heading(let n, let t): line(t, size * (n == 1 ? 1.25 : 1.1), strong: true).accessibilityAddTraits(.isHeader).padding(.top, 4)
        case .item(let mark, let t, let depth):
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(mark).font(Face.text(size)).foregroundStyle(Ink.faint).frame(minWidth: indent * 0.7, alignment: .leading)
                line(t)
            }
            .padding(.leading, indent * 0.8 * CGFloat(depth)).accessibilityElement(children: .combine)
        case .quote(let t): line(t).foregroundStyle(Ink.soft).padding(.leading, 14).overlay(alignment: .leading) { Rectangle().fill(Ink.line).frame(width: 3) }
        case .rule: Rule().padding(.vertical, 4)
        case .code(let t):
            ScrollView(.horizontal) { Text(t).voice(.mono).padding(12) }.scrollIndicators(.hidden)
                .frame(maxWidth: .infinity, alignment: .leading).background(Ink.raised, in: .rect(cornerRadius: 8))
        case .table(let cols, let rows, let end):
            ScrollView(.horizontal) {
                TableLayout(columns: cols.count, widest: size * 8.5, right: end) {
                    ForEach(cols.indices, id: \.self) { line(cols[$0], size * 0.9, strong: true) }
                    ForEach(rows.indices, id: \.self) { r in ForEach(cols.indices, id: \.self) { line(rows[r][$0], size * 0.9) } }
                    ForEach(rows.indices, id: \.self) { Rule(heavy: $0 == 0) }
                }
            }
            .scrollBounceBehavior(.basedOnSize, axes: .horizontal).padding(.bottom, 6)
        }
    }

    private func line(_ t: String, _ at: CGFloat? = nil, strong: Bool = false) -> some View {
        let s = at ?? size
        return Text(Markdown.spans(t).reduce(into: AttributedString()) { out, span in
            var a = AttributedString(span.text)
            a.font = span.code ? Face.mono(s * 0.9) : Face.text(s, span.bold || strong ? 700 : 400, slant: span.italic)
            if span.code { a.backgroundColor = Ink.raised }
            if let u = span.url.flatMap(URL.init(string:)) { a.link = u; a.foregroundColor = Ink.redText; a.underlineStyle = .single }
            out += a
        }).lineSpacing(3).fixedSize(horizontal: false, vertical: true)
    }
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
