import EventKit
import SwiftUI

/// A reminder that this answer set. It shows how it stands in Reminders now, also in an old chat.
struct ReminderCardView: View {
    let card: FactCard, book: ReminderBook
    let change: (FactCard) -> Void
    @State private var stands = ReminderStands.unread
    @State private var moving = false
    @State private var busy = false
    @State private var fault = ""
    @State private var looks = 0

    private var due: Int64 { if case .set(let d) = stands { d?.ms ?? 0 } else { card.due } }
    private var state: String {
        switch stands {
        case .unread, .unknown, .other: ""
        case .out: "Taken out"
        case .over: "Over"
        case .set: card.state == FactCard.changed || due != card.due ? "Changed" : "Set"
        }
    }
    var body: some View {
        let at = due == 0 ? "No time" : FactCards.dueWords(due, now: .now, zone: .current), quiet = stands == .out || stands == .over
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Stencil(["Reminder", state].filter { !$0.isEmpty }.joined(separator: ", "), Ink.soft)
                Text(at).voice(.title, quiet ? Ink.soft : Ink.text)
                Text(card.title).voice(.body)
            }
            .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore).accessibilityLabel(["Reminder", state, at, card.title].filter { !$0.isBlank }.joined(separator: ". ")).accessibilityIdentifier("card-reminder")
            if case .set = stands {
                CardButtons {
                    // What this card knows how to undo is only what it made itself.
                    if due == card.due {
                        let word = FactCards.back(card, now: Date.now.ms)
                        Button { back(word) } label: { Text(word).frame(maxWidth: .infinity) }.buttonStyle(OutlineButton(inline: true)).accessibilityLabel("\(word), \(card.title)")
                    }
                    Button { moving = true } label: { Text("Change the time").frame(maxWidth: .infinity) }.buttonStyle(OutlineButton(inline: true)).accessibilityLabel("Change the time, \(card.title)")
                }
            } else if stands == .out, card.due == 0 || card.due > Date.now.ms {
                Button("Set it again") { work { try await ReminderTaps.again(book, card) } }.buttonStyle(OutlineButton()).accessibilityLabel("Set it again, \(card.title)")
            }
            if !fault.isEmpty { Text(fault).voice(.small).fixedSize(horizontal: false, vertical: true).onAppear { AccessibilityNotification.Announcement(fault).post() } }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card()
        .disabled(busy)
        .task(id: [card.ref, card.state, "\(card.due)", card.title, "\(looks)"]) { await look() }
        // The person can tick it or move it in Reminders.
        .onReceive(NotificationCenter.default.publisher(for: .EKEventStoreChanged).receive(on: DispatchQueue.main)) { _ in looks += 1 }
        .sheetUnderLock(isPresented: $moving) { ReminderTimeSheet(title: card.title, due: due) { t in moving = false; work { try await ReminderTaps.move(book, card, to: t) } } }
    }
    /// The earlier time can pass while the card is open. Then a tap on Undo takes nothing out.
    private func back(_ word: String) {
        if FactCards.undoes(card, now: Date.now.ms) { work(FactCards.since) { try await ReminderTaps.undo(book, card) } }
        else if word == "Undo" { fault = FactCards.past; looks += 1 }
        else { work { try await ReminderTaps.out(book, card) } }
    }
    private func look() async {
        do { stands = ReminderStands.of(card, try await book.find(card.ref), now: .now) } catch { stands = .unknown }
    }
    private func work(_ none: String = FactCards.gone, _ what: @escaping () async throws -> FactCard?) {
        guard !busy else { return }
        busy = true; fault = ""
        Task {
            defer { busy = false }
            do { if let c = try await what() { change(c) } else { fault = none } } catch { fault = error.told("It did not work.") }
            looks += 1
        }
    }
}

private struct ReminderTimeSheet: View {
    let title: String, due: Int64, set: (Date) -> Void
    @State private var at: Date
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var type
    init(title: String, due: Int64, set: @escaping (Date) -> Void) {
        self.title = title; self.due = due; self.set = set
        // One without a time begins at the next full hour.
        _at = State(initialValue: due > 0 ? Date(ms: due) : Calendar.current.nextDate(after: .now, matching: DateComponents(minute: 0), matchingPolicy: .nextTime) ?? .now)
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("Change the time").voice(.title)
                Text(title).voice(.body).fixedSize(horizontal: false, vertical: true)
                line("Day", DatePicker("Day", selection: $at, in: Calendar.current.startOfDay(for: .now)..., displayedComponents: .date))
                line("Time", DatePicker("Time", selection: $at, displayedComponents: .hourAndMinute))
                if at <= .now { Text("This time is over already.").voice(.body) }
                CardButtons {
                    Button("Cancel") { dismiss() }.buttonStyle(OutlineButton())
                    Button("Change it") { set(at) }.buttonStyle(MainButton()).disabled(at <= .now || at.ms == due)
                }
            }
            .padding(20).frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Ink.ground).presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
    }
    /// At large text the word stands above, or it would break after each letter.
    @ViewBuilder private func line(_ word: String, _ picker: some View) -> some View {
        if type.isAccessibilitySize { VStack(alignment: .leading, spacing: 4) { Text(word).voice(.strong).accessibilityHidden(true); picker.labelsHidden() } } else { picker.voice(.strong) }
    }
}
