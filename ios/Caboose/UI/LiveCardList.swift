import SwiftUI

/// Ignores an allow tap during the first 300 ms after a card appears so a tap meant for Undo cannot allow the next card.
nonisolated enum LiveCardTapGuard {
    static let delay: Duration = .milliseconds(300)
    static func allows(_ answer: Approval.Answer, shownAt: ContinuousClock.Instant?, now: ContinuousClock.Instant) -> Bool {
        switch answer {
        case .once, .always:
            guard let shownAt else { return false }
            return now - shownAt >= delay
        case .no, .stopped:
            return true
        }
    }
}

/// The card that stands on the buttons of Live until it is answered. The question is spoken by Live, so VoiceOver does not say it a second time by itself.
struct LiveAsks: View {
    let cards: LiveCards, card: LiveCard
    var clock: () -> ContinuousClock.Instant = { .now }
    let answer: (LiveCard, Approval.Answer) -> Void
    @State private var shownAt: ContinuousClock.Instant?
    var body: some View {
        if let a = card.approval {
            ApprovalCard(approval: a, focusOnAppear: false, fits: true) { picked in
                if LiveCardTapGuard.allows(picked, shownAt: shownAt, now: clock()) { answer(card, picked) }
            }
            .onAppear { if shownAt == nil { shownAt = clock() } }
            .onChange(of: a.events?.revision) { cards.touched(a) }
        }
    }
}

/// The other cards of a talk, oldest first: the newest is open, and what was done before it is one line that a tap opens.
struct LiveCardList: View {
    let cards: LiveCards
    /// The one that stands by itself.
    var but: String?
    /// True when a newer picture card or result row stands open below this list.
    var foldAll = false
    let answer: (LiveCard, Approval.Answer) -> Void
    let undo: (LiveCard) -> Void
    @State private var opened: String?
    var body: some View {
        let list = cards.list.filter { $0.id != but }, results = cards.results, groups = list.map { cards.group($0, in: results) }
        VStack(spacing: 8) {
            ForEach(Array(list.enumerated()), id: \.element.id) { i, c in
                // A change of the event that was just made is on the card of that event, which stands where the last word about it was.
                if let g = groups[i] {
                    if !groups[(i + 1)...].contains(where: { $0?.id == g.id }) { EventResultView(group: g, desk: cards.events, auto: c.step.decision == .auto, written: cards.written, onUndo: { undo(c) }) }
                } else if c.asks { LiveAsks(cards: cards, card: c, answer: answer) } else {
                    LiveDoneCard(card: c, open: opened == c.id || (!foldAll && c.id == list.last?.id), undoes: cards.undoes(c), tap: { opened = opened == c.id ? nil : c.id }) { undo(c) }
                }
            }
        }
        .multilineTextAlignment(.leading)
    }
}

private struct LiveDoneCard: View {
    let card: LiveCard, open: Bool, undoes: Bool
    let tap: () -> Void, undo: () -> Void
    private var done: Bool { card.step.state == .done && card.back.isEmpty }
    private var lines: [String] { card.lines }
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Button(action: tap) {
                HStack(alignment: .firstTextBaseline, spacing: 10) {
                    Lamp(color: done ? Ink.green : card.step.state == .failed ? Ink.red : Ink.faint)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(card.head).voice(.strong)
                        if !open, let first = lines.first { Text(first).voice(.small, Ink.soft).lineLimit(1) }
                    }
                    Spacer(minLength: 0)
                }
                .frame(minHeight: 44).contentShape(.rect)
            }
            .buttonStyle(.plain).disabled(lines.isEmpty).accessibilityHint(lines.isEmpty ? "" : open ? "Shows less" : "Shows the card")
            if open {
                ForEach(Array(lines.prefix(6).enumerated()), id: \.offset) { Text($0.element).voice(.small).fixedSize(horizontal: false, vertical: true) }
                if undoes { Button("Undo", action: undo).buttonStyle(WordButton()).accessibilityLabel("Undo, take back this change") }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 14).padding(.vertical, 6)
        .overlay { RoundedRectangle(cornerRadius: 14).strokeBorder(done ? Ink.green : Ink.line, lineWidth: 2) }
    }
}
