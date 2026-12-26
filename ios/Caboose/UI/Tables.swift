import SwiftUI

/// A table of an answer or of a card in the shape that fits, see `TableShape`.
struct FittedTable: View {
    let cols: [String], rows: [[String]], right: Set<Int>
    /// False when the cells are shown as they came. A card has its own frame, and its words are none of markdown.
    var marks = true
    /// Rows before "Show all" when it stands as a table. A list always has it, unless `whole`.
    var most: Int?
    var whole = false
    /// Whether a list may be turned into a table. Not while the answer is still written.
    var turns = true
    var chart: Card.Chart?
    @State private var asTable = false
    @State private var all = false
    @State private var charted = false
    @ScaledMetric(relativeTo: .body) private var size = 17
    @Environment(\.dynamicTypeSize) private var type

    private var big: Bool { type.isAccessibilitySize }
    private var ground: Color { marks ? Ink.ground : Ink.surface }
    private func spans(_ s: String, links: Bool = true) -> [Span] {
        guard marks else { return [Span(text: s)] }
        return links ? Markdown.spans(s) : Markdown.spans(s).map { var p = $0; p.url = nil; return p }
    }
    private func plain(_ s: String) -> String { marks ? TableShape.plain(s) : s }

    var body: some View {
        let fit = TableRuler.fit(cols.map { spans($0) }, rows.map { $0.map { spans($0) } }, TableShape.numeric(rows), size * 0.9)
        // The first one that has the room. Each says how much it needs without being laid out.
        ViewThatFits(in: .horizontal) {
            WantsWidth(width: fit.table) { shape(fit, .table) }
            if !big, fit.side { WantsWidth(width: 0) { shape(fit, .side) } }
            else if !big, asTable, turns { WantsWidth(width: 0) { shape(fit, .side, turned: true) } }
            else { WantsWidth(width: 0) { shape(fit, .list) } }
        }
    }

    private func shape(_ fit: TableShape.Fit, _ s: TableShape.Shape, turned: Bool = false) -> some View {
        let few = whole ? rows.count : s == .list ? TableShape.few : most ?? rows.count, count = all ? rows.count : min(few, rows.count)
        return VStack(alignment: .leading, spacing: 4) {
            switch s {
            case .table: grid(fit, count, scrolls: false)
            case .side: Sideways(pin: fit.scrolled[0]) { grid(fit, count, scrolls: true) }
            case .list: if marks { list(count).clipShape(.rect(cornerRadius: 14)).card() } else { list(count) }
            }
            if count < rows.count { Button("Show all \(rows.count) rows") { all = true }.buttonStyle(WordButton(color: Ink.text)) }
            let turn = turns && !big && (s == .list || turned)
            if turn || chart != nil {
                Wrap(gap: 18) {
                    if turn { Button(turned ? "Show as a list" : "Show as a table") { asTable.toggle() }.buttonStyle(WordButton(color: Ink.text)) }
                    if chart != nil { Button(charted ? "Hide the chart" : "Show as a chart") { charted.toggle() }.buttonStyle(WordButton()) }
                }
            }
            if charted, let chart { ChartView(chart: chart) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func grid(_ fit: TableShape.Fit, _ count: Int, scrolls: Bool) -> some View {
        let names = cols.map(plain), title = TableShape.Roles(cols, rows).title
        return TableLayout(fit: fit, scrolls: scrolls, right: right) {
            ForEach(cols.indices, id: \.self) { cell(cols[$0], $0, scrolls, strong: true) }
            ForEach(0..<count, id: \.self) { r in ForEach(cols.indices, id: \.self) { cell(rows[r][$0], $0, scrolls) } }
            ForEach(0..<count, id: \.self) { Rule(heavy: $0 == 0) }
            // A row is one stop for VoiceOver, as wide as the row. Links in it stay stops of their own.
            ForEach(0..<(count + 1), id: \.self) { r in
                Color.clear.accessibilityElement().accessibilityLabel(r == 0 ? names.joined(separator: ", ") : TableShape.said(names, rows[r - 1].map(plain), title: title)).accessibilityAddTraits(.isStaticText).allowsHitTesting(false)
            }
        }
    }
    @ViewBuilder private func cell(_ s: String, _ i: Int, _ scrolls: Bool, strong: Bool = false) -> some View {
        let p = spans(s), words = ChipWords(spans: p, size: size * 0.9, strong: strong).multilineTextAlignment(right.contains(i) ? .trailing : .leading)
            .accessibilityHidden(!p.contains { $0.url != nil })
        if i == 0, scrolls {
            // It stays where it is while the rest of its row scrolls behind it.
            words.frame(maxWidth: .infinity, maxHeight: .infinity, alignment: right.contains(0) ? .topTrailing : .topLeading).background(ground.padding(.trailing, -TableRuler.gap / 2))
                .visualEffect { c, g in c.offset(x: max(0, -g.frame(in: .scrollView(axis: .horizontal)).minX)) }.zIndex(1)
        } else { words }
    }

    // MARK: A list

    /// The title of a row. A rank stands before it, and a title from a row above is grey.
    private func titled(_ row: [String], _ title: Int, _ above: String?, links: Bool = true) -> [Span] {
        let own = above.map { [Span(text: $0, soft: true)] } ?? (row[title].isBlank ? [] : spans(row[title], links: links))
        return title == 0 || row[0].isBlank ? own : [Span(text: plain(row[0]) + (own.isEmpty ? "" : "  "), soft: true)] + own
    }

    private func list(_ count: Int) -> some View {
        let roles = TableShape.Roles(cols, rows), lead = roles.lead, names = cols.map(plain), head = titled(cols, roles.title, nil), links = rows.map { marks ? TableShape.link($0) : nil }, side: CGFloat = marks ? 14 : 0
        let arrows = links.contains { $0 != nil }
        return VStack(alignment: .leading, spacing: 0) {
            if !big, !head.isEmpty || lead != nil {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Text(head.map(\.text).joined()).frame(maxWidth: .infinity, alignment: .leading)
                    if let lead { Text(plain(cols[lead])).multilineTextAlignment(.trailing) }
                }
                .voice(.smallStrong, Ink.soft).fixedSize(horizontal: false, vertical: true)
                .padding(.leading, side).padding(.trailing, side + (arrows ? ListRow.arrow + 8 : 0)).padding(.top, marks ? 11 : 0).padding(.bottom, 8)
                .accessibilityElement(children: .combine)
            }
            ForEach(0..<count, id: \.self) { r in
                if r > 0 || !big { CardRule() }
                ListRow(cols: names, title: titled(rows[r], roles.title, roles.above[r], links: links[r] == nil), cells: rows[r].map { spans($0, links: links[r] == nil) }, lead: lead.flatMap { rows[r][$0].isBlank ? nil : $0 }, rest: roles.rest(rows[r]), said: TableShape.said(names, rows[r].map(plain), title: roles.title, above: roles.above[r]), link: links[r].flatMap(URL.init(string:)), arrows: arrows, size: size)
                    .padding(.horizontal, side).background { if marks, roles.marked.contains(r) { Rectangle().fill(Ink.raised) } }
            }
        }
    }
}

/// One row as an entry: the title, the number that leads at its right, and the others follow, each with the name of its column.
private struct ListRow: View {
    let cols: [String], title: [Span], cells: [[Span]], lead: Int?, rest: [Int], said: String, link: URL?, arrows: Bool, size: CGFloat
    static let arrow: CGFloat = 11
    @Environment(\.openURL) private var open
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        let chips = cells.contains { $0.contains(where: \.code) }, links = cells.contains { $0.contains { $0.url != nil } }
        if let link {
            // Words in a button hear no tap of their own, so a row with something to copy is none.
            if chips { row.onTapGesture { open(link) }.accessibilityElement(children: .combine).accessibilityLabel(said).accessibilityAddTraits(.isButton).accessibilityAction { open(link) } }
            else { Button { open(link) } label: { row }.buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityLabel(said).accessibilityAddTraits(.isButton).accessibilityAction { open(link) } }
        } else if chips || links { row.accessibilityElement(children: .combine).accessibilityLabel(said) }
        else { row.accessibilityElement(children: .ignore).accessibilityLabel(said).accessibilityAddTraits(.isStaticText) }
    }
    private func named(_ i: Int) -> [Span] { (cols[i].isBlank ? [] : [Span(text: cols[i] + (type.isAccessibilitySize ? "\n" : "  "), soft: true)]) + cells[i] }
    private var row: some View {
        HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 3) {
                let titled = title.contains { !$0.text.isBlank }
                if type.isAccessibilitySize {
                    if titled { ChipWords(spans: title, size: size, strong: true) }
                    if let lead { ChipWords(spans: named(lead), size: size, strong: true) }
                } else if titled || lead != nil {
                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                        ChipWords(spans: title, size: size, strong: true).frame(maxWidth: .infinity, alignment: .leading)
                        if let lead { ChipWords(spans: cells[lead], size: size, strong: true).multilineTextAlignment(.trailing).layoutPriority(1) }
                    }
                }
                ForEach(rest, id: \.self) { ChipWords(spans: named($0), size: size * 0.9, strong: false) }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            if link != nil { Image(systemName: "chevron.right").font(.system(size: type.isAccessibilitySize ? 19 : 13, weight: .bold)).foregroundStyle(Ink.soft).frame(width: type.isAccessibilitySize ? 19 : Self.arrow).accessibilityHidden(true) }
            // The numbers of all rows end at one line.
            else if arrows, !type.isAccessibilitySize { Color.clear.frame(width: Self.arrow, height: 1) }
        }
        .padding(.top, 11).padding(.bottom, 12).frame(minHeight: 48).contentShape(.rect)
    }
}

/// Says how wide it wants to be, without laying anything out, and then takes the width it is given.
private nonisolated struct WantsWidth: Layout {
    let width: CGFloat
    func sizeThatFits(proposal p: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let w = p.width, w.isFinite else { return CGSize(width: width, height: 0) }
        return CGSize(width: w, height: subviews.first?.sizeThatFits(ProposedViewSize(width: w, height: nil)).height ?? 0)
    }
    func placeSubviews(in b: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        subviews.first?.place(at: b.origin, proposal: ProposedViewSize(width: b.width, height: b.height))
    }
}

/// Measures the cells of a table in the letters they are drawn in.
enum TableRuler {
    nonisolated static let gap: CGFloat = 16
    struct Key: Hashable { let words: [String], size: CGFloat, strong: Bool }
    /// An answer that is written comes back with each word, and its cells with it.
    private(set) static var known: [Key: TableShape.Cell] = [:]

    static func fit(_ cols: [[Span]], _ rows: [[[Span]]], _ numbers: Set<Int>, _ size: CGFloat) -> TableShape.Fit {
        // Never in the middle of a table, and a long table has room for itself, or it would be measured again with each word.
        if known.count > 4_000 + 2 * cols.count * (rows.count + 1) { known = [:] }
        return TableShape.Fit(cols.map { cell($0, size, true) }, rows.map { $0.map { cell($0, size, false) } }, numbers: numbers, digit: Face.ruled("0", size).size().width, gap: gap)
    }
    static func cell(_ spans: [Span], _ size: CGFloat, _ strong: Bool) -> TableShape.Cell {
        let key = Key(words: spans.map { "\($0.bold)\($0.code)\($0.italic)" + $0.text }, size: size, strong: strong)
        if let c = known[key] { return c }
        let words = NSMutableAttributedString()
        for s in spans {
            if s.code, s.url == nil, !s.text.isBlank { words.append(Face.ruled("\u{202F}", size)); words.append(Face.ruled(s.text.trimmingCharacters(in: .whitespaces), size * 0.9, mono: true)); words.append(Face.ruled("\u{202F}", size)) }
            else { words.append(Face.ruled(s.text, s.code ? size * 0.9 : size, s.bold || strong ? 700 : 400, slant: s.italic, mono: s.code)) }
        }
        // Rounded up, as a column that is a hair too narrow breaks a word.
        let c = TableShape.cell(words.string) { a, b in b > a ? words.attributedSubstring(from: NSRange(location: a, length: b - a)).size().width.rounded(.up) + 1 : 0 }
        known[key] = c
        return c
    }
}

/// The cells row by row, then one rule under each row but the last, then one stop for each row. `Grid` gives a cell that wraps the height of
/// one line when it stands in a sideways scroll view.
nonisolated struct TableLayout: Layout {
    let fit: TableShape.Fit, scrolls: Bool, right: Set<Int>
    private let air = 8.0

    private func measure(_ views: Subviews, _ width: CGFloat?) -> (widths: [CGFloat], heights: [CGFloat]) {
        let widths = scrolls ? fit.scrolled : fit.widths(width ?? fit.table), columns = widths.count
        // rows * columns cells, rows - 1 rules and rows stops
        let rows = (views.count + 1) / (columns + 2)
        return (widths, (0..<rows).map { r in (0..<columns).map { views[r * columns + $0].sizeThatFits(ProposedViewSize(width: widths[$0], height: nil)).height }.max() ?? 0 })
    }
    private func width(_ w: [CGFloat]) -> CGFloat { w.reduce(0, +) + fit.gap * Double(w.count - 1) }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let m = measure(subviews, proposal.width)
        return CGSize(width: width(m.widths), height: m.heights.reduce(0, +) + air * 2 * Double(m.heights.count - 1))
    }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let m = measure(subviews, proposal.width), columns = m.widths.count, rows = m.heights.count, wide = width(m.widths)
        var y = bounds.minY
        for (r, high) in m.heights.enumerated() {
            var x = bounds.minX
            for c in 0..<columns {
                let w = m.widths[c]
                subviews[r * columns + c].place(at: CGPoint(x: right.contains(c) ? x + w : x, y: y), anchor: right.contains(c) ? .topTrailing : .topLeading, proposal: ProposedViewSize(width: w, height: high))
                x += w + fit.gap
            }
            subviews[rows * columns + rows - 1 + r].place(at: CGPoint(x: bounds.minX, y: y), proposal: ProposedViewSize(width: wide, height: high))
            y += high + air
            if r < rows - 1 { subviews[rows * columns + r].place(at: CGPoint(x: bounds.minX, y: y), anchor: .leading, proposal: ProposedViewSize(width: wide, height: nil)) }
            y += air
        }
    }
}
