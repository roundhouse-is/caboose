import SwiftUI

/// The cards that the app draws from what the tools of an answer returned. See docs/design/answer-cards.md.
struct AnswerCards: View {
    let steps: [Step], said: String, chat: ChatModel
    /// Keeps the card of a step, by its place, after the person changed it.
    let change: (Int, FactCard) -> Void
    @Environment(AppModel.self) private var app

    var body: some View {
        // The lock can be switched on while the chat is open.
        let locked = app.lock.shutNow, gone = steps.contains { $0.card?.kind == FactCard.day } ? EventChain.gone(EventResults.places(chat.entries).map(\.step)) : []
        ForEach(CardsAside.placed(steps, said)) { p in
            let at = Int(p.id) ?? 0, s = steps[at]
            Group {
                if let c = s.card.map({ FactCards.seen(FactCards.marked($0, gone), locked: locked) }) {
                    switch c.kind {
                    case FactCard.reminder: ReminderCardView(card: c, book: app.reminders) { change(at, $0) }
                    case FactCard.watch: WatchCardView(card: c) { change(at, $0) }
                    case FactCard.day: FactFrame(card: c, open: p.open) { DayRows(card: c, chat: chat) }
                    case FactCard.booking: BookingCardView(card: c, open: p.open)
                    case FactCard.contacts: FactFrame(card: c, open: p.open) { ContactRows(card: c) }
                    case FactCard.mails: FactFrame(card: c, open: p.open) { FoundMails(card: c, said: said, chat: chat) }
                    case FactCard.place: FactFrame(card: c, open: p.open) { PlaceRows(card: c) }
                    // A card of a later version. The words above it still answer.
                    default: EmptyView()
                    }
                } else if let w = s.weather { WeatherCardView(card: w, steps: steps) }
            }
            .padding(.vertical, 4)
        }
    }
}

/// The line over the rows and the rows. Folded it is only that line, which opens. A card that began open has nothing to fold.
struct FactFrame<Rows: View>: View {
    let card: FactCard, open: Bool
    @ViewBuilder let rows: () -> Rows
    @State private var shown = false
    var body: some View {
        let now = Date.now, zone = TimeZone.current, of = FactCards.asOf(card, now: now, zone: zone), said = FactCards.sentence(card, now: now, zone: zone)
        let words = VStack(alignment: .leading, spacing: 2) {
            Text(FactCards.head(card, now: now, zone: zone)).voice(.strong)
            if !of.isEmpty { Text(of).voice(.small, Ink.soft) }
        }.multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
        VStack(alignment: .leading, spacing: 0) {
            if open {
                words.frame(maxWidth: .infinity, alignment: .leading).padding(.top, 12).padding(.bottom, 8).padding(.horizontal, 14)
                    .accessibilityElement(children: .ignore).accessibilityLabel(said).accessibilityIdentifier("card-\(card.kind)")
            } else {
                Button { withAnimation(.snappy(duration: 0.22)) { shown.toggle() } } label: {
                    HStack(spacing: 8) {
                        words
                        Spacer(minLength: 0)
                        Image(systemName: "chevron.right").font(.system(size: 13, weight: .bold)).foregroundStyle(Ink.soft).rotationEffect(.degrees(shown ? 90 : 0))
                    }
                    .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).padding(.horizontal, 14).padding(.vertical, 4).contentShape(.rect)
                }
                .buttonStyle(.plain).accessibilityLabel(said).accessibilityValue(shown ? "Expanded" : "Collapsed").accessibilityIdentifier("card-\(card.kind)")
            }
            if open || shown { rows() }
        }
        .frame(maxWidth: .infinity, alignment: .leading).card()
    }
}

/// The line between two rows of a card.
struct CardRule: View { var body: some View { Rectangle().fill(Ink.line).frame(height: 1) } }

/// One line of a card: when, what, and more about it. At large text the time stands above. `tap` is nil for a row that opens nothing.
struct CardRow: View {
    let time: String, text: String
    var sub = "", quiet = false, rule = true
    var tap: (() -> Void)?
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        VStack(spacing: 0) {
            if rule { CardRule() }
            if let tap { Button(action: tap) { line }.buttonStyle(.plain) } else { line }
        }
        .accessibilityElement(children: .combine)
    }
    private var line: some View {
        HStack(spacing: 10) {
            let l = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 10))
            l {
                if !time.isEmpty { Text(time).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).frame(width: type.isAccessibilitySize ? nil : 100, alignment: .leading) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(text).voice(quiet ? .small : .strong, quiet ? Ink.soft : Ink.text)
                    if !sub.isBlank { Text(sub).voice(.small, Ink.soft) }
                }.fixedSize(horizontal: false, vertical: true)
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
            if tap != nil { Image(systemName: "chevron.right").font(.system(size: 13, weight: .bold)).foregroundStyle(Ink.faint).accessibilityHidden(true) }
        }
        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading).padding(.horizontal, 14).padding(.vertical, quiet ? 0 : 4).contentShape(.rect)
    }
}

/// The first rows, and all of them on a tap.
struct Few<Row: View>: View {
    let card: FactCard
    /// The way to those that the card does not have.
    var more: (() -> Void)?
    @ViewBuilder let row: (Int, FactRow) -> Row
    @State private var whole = false
    @Environment(\.dynamicTypeSize) private var type
    /// Large words fill the height of a button and would touch the lines of the card.
    private var air: CGFloat { type.isAccessibilitySize ? 8 : 0 }
    var body: some View {
        // One row more takes no more room than the button.
        let all = whole || card.rows.count <= FactCards.few + 1
        ForEach(Array((all ? card.rows : Array(card.rows.prefix(FactCards.few))).enumerated()), id: \.offset) { row($0.offset, $0.element) }
        if !all {
            CardRule()
            Button(FactCards.moreWords(card.rows.count - FactCards.few)) { whole = true }.buttonStyle(WordButton(color: Ink.text)).padding(.horizontal, 14).padding(.vertical, air)
        } else if card.more > 0 {
            CardRule()
            Text("\(card.more) more are not shown.").voice(.small, Ink.soft).padding(.horizontal, 14).padding(.vertical, 10)
            if let more { Button("Open the calendar", action: more).buttonStyle(WordButton(color: Ink.text)).padding(.horizontal, 14).padding(.bottom, air) }
        }
    }
}

/// Buttons beside each other, or below each other at the largest text. The main one, the last, is then on top as on Android.
struct CardButtons<Content: View>: View {
    @ViewBuilder let content: () -> Content
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        let l = type.isAccessibilitySize ? AnyLayout(LastOnTop(space: 8)) : AnyLayout(HStackLayout(spacing: 8))
        l { content() }
    }
}

private nonisolated struct LastOnTop: Layout {
    let space: CGFloat
    private func sizes(_ p: ProposedViewSize, _ all: Subviews) -> [CGSize] { all.map { $0.sizeThatFits(ProposedViewSize(width: p.width, height: nil)) } }
    func sizeThatFits(proposal p: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
        let l = sizes(p, subviews)
        return CGSize(width: p.width ?? l.map(\.width).max() ?? 0, height: l.map(\.height).reduce(0, +) + space * CGFloat(max(0, l.count - 1)))
    }
    func placeSubviews(in b: CGRect, proposal p: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
        var y = b.minY
        for (v, s) in zip(subviews, sizes(ProposedViewSize(width: b.width, height: nil), subviews)).reversed() {
            v.place(at: CGPoint(x: b.minX, y: y), proposal: ProposedViewSize(width: b.width, height: s.height)); y += s.height + space
        }
    }
}
