import SwiftUI

/// What `ui_show` drew. The frame and its label are the app's, so nothing the model sends can look like a question of the app. The rules are
/// in docs/architecture/generative-ui.md.
struct CardView: View {
    let kept: String
    /// What was picked on it, once that happened.
    var picks: [Int]?
    /// Nil while nothing can be sent.
    var pick: (([Int]) -> Void)?
    var body: some View {
        switch Cards.load(kept) {
        case .text(let t):
            VStack(alignment: .leading, spacing: 6) {
                if !t.isBlank { MarkdownView(text: t) }
                Text("Shown as text.").voice(.small, Ink.faint)
            }
        case .shown(let card):
            switch card {
            case .departures(let c): CardFrame(card: card) { RowsToPick(card: c, picks: picks, pick: pick) }
            case .table(let c):
                VStack(alignment: .leading, spacing: 4) {
                    CardFrame(card: card) { CardTable(cols: c.cols, rows: c.rows.map { $0.map(\.text) }, right: Set(c.cols.indices.filter { i in c.rows.contains { $0[i].number } }), caption: c.caption) }
                    if let chart = ChartData.of(c) { AsChart(chart: chart) }
                }
            case .code(let c): CardFrame(card: card) { CodeCard(card: c) }
            case .chart(let c): ChartView(chart: c)
            case .note(let c): CardFrame(card: card) { FactsCard(card: c, picks: picks, pick: pick) }
            case .receipt(let c): CardFrame(card: card, titled: false) { ReceiptCard(card: c) }
            }
        }
    }
}

struct CardFrame<Content: View, Actions: View>: View {
    let card: Card
    /// False when the content shows the title itself.
    let titled: Bool
    let source: String?
    let content: Content, actions: Actions
    init(card: Card, titled: Bool = true, source: String? = "From the assistant", @ViewBuilder content: () -> Content, @ViewBuilder actions: () -> Actions = { EmptyView() }) { self.card = card; self.titled = titled; self.source = source; self.content = content(); self.actions = actions() }
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            // Large text has no room for both on one line.
            if let source, !source.isEmpty {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 14) { Stencil(source); Spacer(minLength: 0); actions }
                    VStack(alignment: .leading, spacing: 0) { Stencil(source); HStack(spacing: 18) { actions } }
                    VStack(alignment: .leading, spacing: 0) { Stencil(source); actions }
                }
            } else if Actions.self != EmptyView.self {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 18) { actions }
                    VStack(alignment: .leading, spacing: 0) { actions }
                }
            }
            if titled, !card.head.title.isEmpty { Text(card.head.title).voice(.strong).accessibilityAddTraits(.isHeader) }
            content
            if card.head.more > 0 { Text("+\(card.head.more) more").voice(.small, Ink.faint) }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        .accessibilityElement(children: .contain).accessibilityLabel("Card: \(Cards.summary(card))")
    }
}

/// Hollow when nothing confirmed what it says. It always stands beside a word.
private struct CardLamp: View {
    let lamp: Card.Lamp
    var body: some View {
        switch lamp {
        case .green: Lamp(color: Ink.green)
        case .red: Lamp(color: Ink.red)
        // A kept card tells of one moment, so nothing on it goes on.
        case .amber: Lamp(color: Ink.amber)
        case .none: Circle().strokeBorder(Ink.faint, lineWidth: 2).frame(width: 9, height: 9).accessibilityHidden(true)
        }
    }
}

private struct RowsToPick: View {
    let card: Card.Departures, picks: [Int]?, pick: (([Int]) -> Void)?
    @State private var marks = Set<Int>()
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(card.rows.indices, id: \.self) { i in
                if i > 0 { Rule() }
                Button { if card.multi { marks.formSymmetricDifference([i]) } else { pick?([i]) } } label: { row(i) }
                    .buttonStyle(.plain).disabled(picks != nil || pick == nil)
                    .accessibilityLabel([card.rows[i].time, card.rows[i].label, card.rows[i].meta].filter { !$0.isEmpty }.joined(separator: " ") + ". Option \(i + 1) of \(card.rows.count).")
                    .accessibilityValue(picks?.contains(i) == true ? "Picked" : marks.contains(i) ? "Selected" : "")
            }
            if card.multi, picks == nil, !marks.isEmpty { Button("Send \(marks.count)") { pick?(marks.sorted()) }.buttonStyle(MainButton()).disabled(pick == nil).padding(.top, 8) }
        }
    }
    private func row(_ i: Int) -> some View {
        let r = card.rows[i], chosen = picks?.contains(i) == true, off = picks != nil && !chosen
        return HStack(spacing: 12) {
            let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
            l {
                if !r.time.isEmpty { Text(r.time).voice(.smallStrong, off ? Ink.faint : Ink.amberText).monospacedDigit() }
                VStack(alignment: .leading, spacing: 2) {
                    Text(r.label).voice(.strong, off ? Ink.faint : Ink.text)
                    if !r.meta.isEmpty { Text(r.meta).voice(.small, off ? Ink.faint : Ink.soft) }
                }
            }
            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            if chosen { Image(systemName: "checkmark").font(.body.bold()).foregroundStyle(Ink.green) }
            else if card.multi, picks == nil { Image(systemName: marks.contains(i) ? "checkmark.square.fill" : "square").font(.body.bold()).foregroundStyle(marks.contains(i) ? Ink.redText : Ink.edge) }
        }
        .padding(.vertical, 8).frame(minHeight: 48).contentShape(.rect)
    }
}

private struct FactsCard: View {
    let card: Card.Note, picks: [Int]?, pick: (([Int]) -> Void)?
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if !card.text.isEmpty { MarkdownView(text: card.text) }
        ForEach(card.facts.indices, id: \.self) { i in
            let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
            l {
                Text(card.facts[i].key).voice(.small, Ink.faint).frame(maxWidth: .infinity, alignment: .leading)
                Text(card.facts[i].value).voice(.smallStrong).frame(maxWidth: .infinity, alignment: .leading)
            }
            .accessibilityElement(children: .combine)
        }
        if !card.actions.isEmpty {
            Wrap {
                ForEach(card.actions.indices, id: \.self) { i in
                    let chosen = picks?.contains(i) == true
                    Chip(text: card.actions[i].label, icon: chosen ? "checkmark" : nil, on: chosen) { pick?([i]) }.disabled(picks != nil || pick == nil)
                }
            }
        }
        if let l = card.link { CardLink(link: l) }
    }
}

private struct ReceiptCard: View {
    let card: Card.Receipt
    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            CardLamp(lamp: card.lamp).padding(.top, 6)
            VStack(alignment: .leading, spacing: 2) {
                Text(card.head.title).voice(.strong)
                if !card.detail.isEmpty { Text(card.detail).voice(.small, Ink.soft) }
                Stencil(word, Ink.text).padding(.top, 2)
            }
        }
        .accessibilityElement(children: .combine)
        if let l = card.link { CardLink(link: l) }
    }
    private var word: String { switch card.lamp { case .green: "Done"; case .red: "Failed"; case .amber: "Pending"; case .none: "Reported" } }
}

/// It is never followed on sight: the whole address comes first.
private struct CardLink: View {
    let link: Card.Link
    @State private var asks = false
    var body: some View {
        Button { asks = true } label: {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) { if link.warn { Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Ink.amberText).accessibilityLabel("Careful with this address.") }; Text(link.label).underline().voice(.smallStrong, Ink.redText) }
                Text(link.shown).voice(.monoSmall, Ink.faint)
            }
            .multilineTextAlignment(.leading).target()
        }
        .buttonStyle(.plain)
        .opens($asks, URL(string: link.url))
    }
}

private struct CodeCard: View {
    let card: Card.Code
    private static let most = 12
    @State private var all = false
    @State private var copied = false
    var body: some View {
        let lines = card.text.components(separatedBy: "\n")
        if !card.lang.isEmpty || card.exit != nil {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 8) { language; Spacer(minLength: 0); exit }
                VStack(alignment: .leading, spacing: 4) { language; exit }
            }
        }
        Sideways(top: 12) { Text(all ? card.text : lines.prefix(Self.most).joined(separator: "\n")).voice(.mono).textSelection(.enabled).padding(12) }
            .frame(maxWidth: .infinity, alignment: .leading).background(Ink.raised, in: .rect(cornerRadius: 8))
        Wrap(gap: 18) {
            Button(copied ? "Copied" : "Copy") { UIPasteboard.general.string = card.text; copied = true }.buttonStyle(WordButton())
            if lines.count > Self.most, !all { Button("Show all \(lines.count) lines") { all = true }.buttonStyle(WordButton()) }
        }
    }
    @ViewBuilder private var language: some View { if !card.lang.isEmpty { Text(card.lang).voice(.monoSmall, Ink.faint) } }
    @ViewBuilder private var exit: some View { if let e = card.exit { HStack(spacing: 8) { CardLamp(lamp: card.lamp); Stencil(card.lamp == .none ? "Reported exit \(e)" : "Exit \(e)", Ink.text) } } }
}

/// The rows of a card or of a chart.
struct CardTable: View {
    let cols: [String], rows: [[String]], right: Set<Int>
    var caption = ""
    var whole = false
    private static let most = 8
    @State private var all = false
    @ScaledMetric(relativeTo: .subheadline) private var size = 15
    var body: some View {
        let shown = whole || all ? rows : Array(rows.prefix(Self.most))
        Sideways {
            TableLayout(columns: cols.count, widest: size * 9.5, right: right) {
                ForEach(cols.indices, id: \.self) { Text(cols[$0]).voice(.smallStrong).fixedSize(horizontal: false, vertical: true) }
                ForEach(shown.indices, id: \.self) { r in ForEach(cols.indices, id: \.self) { Text(shown[r][$0]).voice(.small).monospacedDigit().fixedSize(horizontal: false, vertical: true) } }
                ForEach(shown.indices, id: \.self) { Rule(heavy: $0 == 0) }
            }
        }
        if shown.count < rows.count { Button("Show all \(rows.count) rows") { all = true }.buttonStyle(WordButton()) }
        if !caption.isEmpty { Text(caption).voice(.small, Ink.soft) }
    }
}

/// Under a table that has names and numbers.
struct AsChart: View {
    let chart: Card.Chart
    @State private var open = false
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Button(open ? "Hide the chart" : "Show as a chart") { open.toggle() }.buttonStyle(WordButton())
            if open { ChartView(chart: chart) }
        }
    }
}
