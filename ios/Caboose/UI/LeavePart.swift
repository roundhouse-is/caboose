import SwiftUI

/// When to leave for a card, or the question for the location that it needs.
struct LeaveState: Equatable {
    var plan: Leave.Plan?, stuck: Leave.Stuck?, asks = false
    var isEmpty: Bool { plan == nil && stuck == nil && !asks }
}

struct LeaveLines: View {
    let folder: Folder, card: MomentCard.Card, state: LeaveState
    @Environment(AppModel.self) private var app

    var body: some View {
        if let p = state.plan {
            if p.there { Text(Leave.way(p, .current)).voice(.strong).fixedSize(horizontal: false, vertical: true) } else {
                Text(Leave.leave(p, .current)).voice(.title).fixedSize(horizontal: false, vertical: true)
                ways(p.by, Leave.way(p, .current, app.folders.now()))
                if !Leave.counted(card).isEmpty { Text(Leave.counted(card)).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true) }
            }
        } else if let s = state.stuck {
            ways(s.by, s.words)
        } else if state.asks {
            VStack(alignment: .leading, spacing: 6) {
                Text("Tell you when to leave?").voice(.strong).fixedSize(horizontal: false, vertical: true)
                Text("Caboose looks where you are when you open this page. Apple Maps gets the place to about 100 metres. After Directions, iOS tells you when you are there.").voice(.body).fixedSize(horizontal: false, vertical: true)
                Wrap(gap: 8) {
                    Button("Allow location") { Task { await app.leave.allow(folder, card) } }.buttonStyle(OutlineButton())
                    Button("Not now") { app.leave.answered() }.buttonStyle(WordButton(color: Ink.text))
                }
            }
        }
    }
    /// How the person goes, in `words`. A tap gives the other ways.
    private func ways(_ by: Leave.By, _ words: String) -> some View {
        Menu {
            ForEach(Leave.ways(card), id: \.self) { w in
                Button { Task { await app.leave.choose(folder, card, w) } } label: { if w == by { Label(w.label, systemImage: "checkmark") } else { Text(w.label) } }
            }
        } label: {
            Text(words).underline().voice(.body).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
        }
        .accessibilityHint("Choose how you go")
    }
}

extension View {
    /// Works out `state` for `card`, reads the position once the card is on the screen, and again when Caboose comes back. Nil: not on this card.
    func leaving(_ folder: Folder?, _ card: MomentCard.Card, _ state: Binding<LeaveState>) -> some View { modifier(Leaving(folder: folder, card: card, state: state)) }
}
private struct Leaving: ViewModifier {
    let folder: Folder?, card: MomentCard.Card
    @Binding var state: LeaveState
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    private struct Key: Equatable { let card: MomentCard.Card, news: Int, active: Bool }

    func body(content: Content) -> some View {
        content.task(id: Key(card: card, news: app.leave.news, active: phase == .active)) {
            guard let folder else { return }
            show(folder)
            guard phase == .active else { return }
            // The notices may have been worked out before this card was there.
            app.leave.learn(app.folders.moments())
            await app.leave.look(folder, card)
            show(folder)
        }
    }
    private func show(_ f: Folder) {
        let now = app.folders.now(), plan = app.leave.plan(f, card, now), new = LeaveState(plan: plan, stuck: plan == nil ? app.leave.stuck(f, card, now) : nil, asks: plan == nil && app.leave.wants(f, card, now))
        if new != state { state = new }
    }
}
