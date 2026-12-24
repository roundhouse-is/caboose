import SwiftUI

/// When to leave for a card, or the question for the location that it needs.
struct LeaveState: Equatable {
    var plan: Leave.Plan?, asks = false
    var isEmpty: Bool { plan == nil && !asks }
}

struct LeaveLines: View {
    let folder: Folder, card: MomentCard.Card, state: LeaveState
    @Environment(AppModel.self) private var app

    var body: some View {
        if let p = state.plan {
            if p.there { Text(Leave.way(p, .current)).voice(.strong).fixedSize(horizontal: false, vertical: true) } else {
                Text(Leave.leave(p, .current)).voice(.title).fixedSize(horizontal: false, vertical: true)
                Menu {
                    ForEach(Leave.ways(card), id: \.self) { by in
                        Button { Task { await app.leave.choose(folder, card, by) } } label: { if by == p.by { Label(by.label, systemImage: "checkmark") } else { Text(by.label) } }
                    }
                } label: {
                    Text(Leave.way(p, .current, app.folders.now())).underline().voice(.body).multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
                }
                .accessibilityHint("Choose how you go")
            }
        } else if state.asks {
            VStack(alignment: .leading, spacing: 6) {
                Text("Tell you when to leave?").voice(.strong).fixedSize(horizontal: false, vertical: true)
                Text("Caboose needs to know where you start. It looks only while it is open.").voice(.body).fixedSize(horizontal: false, vertical: true)
                Wrap(gap: 8) {
                    Button("Allow location") { Task { await app.leave.allow(folder, card) } }.buttonStyle(OutlineButton())
                    Button("Not now") { app.leave.answered() }.buttonStyle(WordButton(color: Ink.text))
                }
            }
        }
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
        let now = app.folders.now(), plan = app.leave.plan(f, card, now), new = LeaveState(plan: plan, asks: plan == nil && app.leave.wants(f, card, now))
        if new != state { state = new }
    }
}
