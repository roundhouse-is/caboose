import EventKit
import EventKitUI
import SwiftUI

/// Where a row leads, and whether that is still the same thing: a chat can come from another phone.
@MainActor enum CardTargets {
    static func there(_ r: FactRow, _ app: AppModel) async -> Bool {
        if !r.folder.isEmpty {
            guard let id = UUID(uuidString: r.folder), let f = app.folders.folder(id) else { return false }
            guard r.kind != "private", let entry = Int(r.ref) else { return true }
            return f.entries.contains { $0.id == entry && $0.fix != .gone && (r.start.isEmpty || $0.value.prefix(10) == r.start.prefix(10) || $0.replaced != nil) }
        }
        guard r.kind == "event", !r.ref.isEmpty, app.calendarAccess.allowed else { return false }
        let ref = r.ref, text = r.text
        return (try? await CalendarRead.bounded { EKEventStore().event(withIdentifier: ref).map { Moments.flat(($0.title ?? "").isEmpty ? "(no title)" : $0.title) == text } ?? false }) ?? false
    }
    /// The one day of an event that repeats, as the row has it.
    static func event(_ r: FactRow) -> ShownEvent? {
        let store = EKEventStore()
        guard let first = store.event(withIdentifier: r.ref) else { return nil }
        let day = When.date(r.start) ?? first.startDate!
        let at = store.predicateForEvents(withStart: day.addingTimeInterval(-60), end: day.addingTimeInterval(86_400), calendars: first.calendar.map { [$0] })
        return ShownEvent(event: store.events(matching: at).first { $0.eventIdentifier == r.ref } ?? first, store: store)
    }
}

struct ShownEvent: Identifiable {
    let id = UUID()
    let event: EKEvent, store: EKEventStore
}

/// The page of iOS for an event.
private struct EventPage: UIViewControllerRepresentable {
    let shown: ShownEvent, close: () -> Void
    func makeUIViewController(context: Context) -> UINavigationController {
        let v = EKEventViewController()
        v.event = shown.event; v.allowsEditing = true; v.delegate = context.coordinator
        return UINavigationController(rootViewController: v)
    }
    func updateUIViewController(_: UINavigationController, context _: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(close) }
    final class Coordinator: NSObject, EKEventViewDelegate {
        let close: () -> Void
        init(_ close: @escaping () -> Void) { self.close = close }
        func eventViewController(_: EKEventViewController, didCompleteWith _: EKEventViewAction) { close() }
    }
}

/// The entries of a day or of several, with the free time between two of them.
struct DayRows: View {
    let card: FactCard, chat: ChatModel
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @State private var there = Set<Int>()
    @State private var event: ShownEvent?
    @State private var gone = false
    var body: some View {
        let free = FactCards.free(card, now: .now, zone: .current)
        VStack(alignment: .leading, spacing: 0) {
            // Those that the card does not have are after its last row.
            Few(card: card, more: { if let d = When.date(card.rows.last.map { String($0.start.prefix(10)) } ?? ""), let u = URL(string: "calshow:\(Int(d.timeIntervalSinceReferenceDate))") { openURL(u) } }) { i, r in
                if card.first != card.last, i == 0 || card.rows[i - 1].start.prefix(10) != r.start.prefix(10) {
                    CardRule()
                    Text(FactCards.dayHead(r, card, now: .now, zone: .current)).voice(.smallStrong, Ink.soft).padding(.horizontal, 14).padding(.top, 8).padding(.bottom, 4)
                }
                CardRow(time: FactCards.times(r), text: r.text, sub: r.kind == "private" && there.contains(i) ? FactCards.unlock : r.sub, tap: there.contains(i) ? { open(r) } : nil)
                if let f = free.first(where: { $0.after == i }) {
                    CardRow(time: "", text: FactCards.freeWords(f), quiet: true, rule: false) { chat.ask(about: FactCards.freeChip(f, now: .now, zone: .current)) }
                }
            }
            if gone { CardGone() }
        }
        .task(id: card) {
            var l = Set<Int>()
            for (i, r) in card.rows.enumerated() where await CardTargets.there(r, app) { l.insert(i) }
            there = l
        }
        .sheetUnderLock(item: $event) { e in EventPage(shown: e) { event = nil }.ignoresSafeArea() }
    }
    private func open(_ r: FactRow) {
        Task {
            guard await CardTargets.there(r, app) else { gone = true; return }
            // A folder asks for its lock itself. Nothing of what it opens comes back to the chat.
            if let id = UUID(uuidString: r.folder) { _ = router.open(folder: id, at: r.ref.isEmpty ? nil : "booking:\(r.ref)") } else if let e = CardTargets.event(r) { event = e } else { gone = true }
        }
    }
}

/// Why a tap did nothing.
struct CardGone: View {
    var words = FactCards.gone
    var body: some View {
        Text(words).voice(.small, Ink.text).fixedSize(horizontal: false, vertical: true).padding(.horizontal, 14).padding(.vertical, 8)
            .onAppear { AccessibilityNotification.Announcement(words).post() }
    }
}
