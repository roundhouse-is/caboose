import Foundation
import Testing
@testable import Caboose

private nonisolated final class Calls: ChatBackend, @unchecked Sendable {
    private let lock = NSLock()
    private var sent: [ChatRequest] = []
    private let name: String, arguments: [String]
    init(_ name: String, _ arguments: [String]) { self.name = name; self.arguments = arguments }
    var requests: [ChatRequest] { lock.withLock { sent } }
    func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        lock.withLock { sent.append(r) }
        return AsyncThrowingStream { c in
            if r.messages.last?["role"]?.text == "tool" { c.yield(.text("Done.")) } else { c.yield(.calls(arguments.enumerated().map { ToolCall(id: "c\($0.offset)", name: name, arguments: $0.element) })) }
            c.yield(.done(finish: "stop", model: nil)); c.finish()
        }
    }
}

/// A reminder, then a message about it: whole turns of the agent with a list in memory. The words are invented.
@MainActor
struct ReminderCardTests {
    private let cake = "Take the cake out", book = ReminderBook.inMemory()
    private let day: String = { let d = Calendar.current.date(byAdding: .day, value: 1, to: .now)!; return Day(d, .current).iso }()
    private func at(_ hour: Int) -> Date { When.date("\(day)T\(hour):00")! }

    private func say(_ words: String, _ title: String, _ hour: Int, after: [[Step]] = [], corrects: Double? = 0.95) async throws -> (steps: [Step], asked: [String], heard: String) {
        try await say(words, [(title, hour)], after: after, corrects: corrects)
    }
    /// One turn. `corrects` is what the decision model says, and without one `small` is what the small chat model says about a correction and about one more.
    private func say(_ words: String, _ new: [(String, Int)], after: [[Step]] = [], corrects: Double? = 0.95, small: (DecideWord, DecideWord) = (.yes, .no)) async throws -> (steps: [Step], asked: [String], heard: String) {
        let moved = ReminderChange.Moved(), s = Calls("reminder_add", new.map { #"{"title":"\#($0.0)","due":"\#(day)T\#($0.1):00"}"# }), book = book
        var asked: [String] = [], steps: [Step] = []
        let a = Agent(backend: s, model: "m", session: "s", budget: .of(window: 131_072), tools: [try #require(Tools.named("reminder_add"))], context: { _ in
            var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
            c.reminders = book
            c.correction = { a in
                await ReminderChange.old(a, cards: ReminderChange.cards(after), message: words, before: "", book: book, moved: moved, decide: { q, _, _ in
                    guard let corrects else { return .missing }
                    return .of(.object(q.map { .init($0.name, .object([.init("noul", .number("\($0.name.hasPrefix("more") ? 1 - corrects : corrects)"))])) }))
                }, word: { q, _, _ in q.contains("one more reminder") ? small.1 : small.0 })
            }
            return c
        }, level: { $0.usual }, autoMode: { false }, ask: { asked.append($0.summary); return .once })
        try await a.run([Prompt.message(.user, words)]) { if case .steps(let l) = $0 { steps = l } }
        return (steps, asked, s.requests.last?.messages.last?["content"]?.text ?? "")
    }

    @Test func aCorrectionMovesTheReminderAndMakesNoSecondOne() async throws {
        let first = try await say("Remind me tomorrow at 6 to take the cake out", cake, 18), id = try #require(first.steps[0].card?.ref)
        #expect(try await book.find(id) == PlainReminder(id: id, title: cake, due: at(18)))
        let next = try await say("No, at 5", cake, 17, after: [first.steps])
        #expect(try await book.find(id) == PlainReminder(id: id, title: cake, due: at(17)))
        #expect(next.steps[0].card?.ref == id && next.steps[0].card?.state == FactCard.changed && next.steps[0].card?.was == at(18).ms)
        #expect(next.asked.first?.hasPrefix("Change the reminder: \(cake)") == true && next.asked.first?.hasSuffix("Caboose shows a notice then.") == true && next.heard.contains("one reminder, not two"))
    }
    @Test func askingWhetherTheFernReminderIsSetAddsNoSecondReminder() async throws {
        let first = try await say("Remind me tomorrow at 9 AM to water the fern", "Water the fern", 9)
        let id = try #require(first.steps[0].card?.ref)
        #expect(first.asked.count == 1)
        let next = try await say("Is the reminder really set?", "water the fern", 9, after: [first.steps])
        #expect(try await book.find(id) == PlainReminder(id: id, title: "Water the fern", due: at(9)))
        #expect(next.asked.isEmpty)
        #expect(next.steps[0].state == .done && next.steps[0].result.hasPrefix("Already set"))
    }
    /// Both calls could be taken for the correction of the one that is set. It is moved once, and the other one is new.
    @Test func twoRemindersOfOneTurnNeverTakeTheSamePlace() async throws {
        let first = try await say("Remind me tomorrow at 6 to take the cake out", cake, 18)
        let next = try await say("No, cake at 5 and bread at 7", [(cake, 17), ("Take the bread out", 19)], after: [first.steps])
        let refs = next.steps.compactMap { $0.card?.ref }
        #expect(refs.count == 2 && Set(refs).count == 2 && refs.contains(first.steps[0].card?.ref ?? ""))
        var held: [String: Date] = [:]
        for r in refs { if let x = try await book.find(r) { held[x.title] = x.due } }
        #expect(held == [cake: at(17), "Take the bread out": at(19)])
    }
    /// "Remind me at six" was set as "Reminder", and "to pack the train tickets", a pause later, was a second one.
    @Test func aReminderWithoutANameGetsTheOneSaidAfterIt() async throws {
        let first = try await say("Remind me tomorrow at 6 in the evening.", "Reminder", 18), id = try #require(first.steps[0].card?.ref)
        #expect(EventPlan.did(first.steps).hasPrefix("- Reminder \"Reminder\" for "))
        let next = try await say("To pack the train tickets.", "Pack the train tickets", 18, after: [first.steps], corrects: 0.05)
        #expect(next.steps[0].card?.ref == id && next.steps[0].card?.state == FactCard.changed)
        #expect(try await book.find(id) == PlainReminder(id: id, title: "Pack the train tickets", due: at(18)))
        #expect(try await say("And at 7 to call Nadia", "Call Nadia", 19, after: [first.steps], corrects: 0.05).steps[0].card?.ref != id)
    }
    /// `undo-halves.json`: the second half gives the reminder of the first its name, and each card has its Undo. The Android app runs the same.
    @Test func twoHalvesOfOneReminderAreTakenBack() async throws {
        for c in try #require(try vectors("undo-halves")["reminders"]?.items) {
            let name = c["name"]?.text ?? "", hand = c["hand"]?.count, when = c["when"]?.text
            let first = try await say("Remind me tomorrow at 6 in the evening.", "Reminder", 18), id = try #require(first.steps[0].card?.ref)
            func byHand(_ now: String) async throws { if when == now, let hand { let r = try #require(try await book.find(id)); #expect(try await book.change(id, r.title, at(hand))) } }
            try await byHand("between")
            let next = try await say("To pack the train tickets.", "Pack the train tickets", 18, after: [first.steps], corrects: 0.05)
            try await byHand("after")
            var cards = [try #require(first.steps[0].card), try #require(next.steps[0].card)], took: [Bool] = []
            for i in (c["undo"]?.items ?? []).compactMap(\.count) { let now = try await ReminderTaps.undo(book, cards[i]); took.append(now != nil); if let now { cards[i] = now } }
            #expect(took == (c["took"]?.items ?? []).map { $0.flag == true }, "\(name)")
            var left: [String] = []
            for ref in Set(cards.map(\.ref)) { if let r = try await book.find(ref) { left.append("\(r.title) \(Calendar.current.component(.hour, from: try #require(r.due)))"); _ = try await book.remove(ref) } }
            #expect(left == (c["end"]?.items ?? []).compactMap(\.text), "\(name)")
        }
    }
    @Test func oneMoreReminderIsOneMore() async throws {
        let first = try await say("Remind me tomorrow at 6 to take the cake out", cake, 18), id = try #require(first.steps[0].card?.ref)
        let next = try await say("And at 5 to call Nadia", "Call Nadia", 17, after: [first.steps], corrects: 0.05)
        #expect(next.steps[0].card?.ref != id && next.steps[0].card?.state == FactCard.set && next.asked.first?.hasPrefix("Remind you: Call Nadia") == true)
        #expect(try await book.find(id)?.due == at(18))
    }
    @Test func theSmallChatModelIsAskedWithoutADecisionModel() async throws {
        let first = try await say("Remind me tomorrow at 6 to take the cake out", cake, 18)
        #expect(try await say("No, at 5", cake, 17, after: [first.steps], corrects: nil).steps[0].card?.ref == first.steps[0].card?.ref)
    }
    /// Yes to both questions is a doubt, and in doubt it is one more.
    @Test func inDoubtItIsOneMore() async throws {
        let first = try await say("Remind me tomorrow at 6 to take the cake out", cake, 18)
        let next = try await say("Also at 5, in case I miss it", [(cake, 17)], after: [first.steps], corrects: nil, small: (.yes, .yes))
        #expect(next.steps[0].card?.ref != first.steps[0].card?.ref)
    }
    /// It had no time before, so that is what Undo gives back.
    @Test func undoGivesBackNoTime() async throws {
        let id = try await book.add(cake, nil).id
        var c = FactCard(FactCard.reminder); c.title = cake; c.ref = id; c.state = FactCard.set
        let moved = try #require(try await ReminderTaps.move(book, c, to: at(17)))
        let back = try await ReminderTaps.undo(book, moved)
        #expect(try await book.find(id) == PlainReminder(id: id, title: cake, due: nil))
        #expect(back?.due == 0 && back?.state == FactCard.set)
    }
    /// The time before a change can pass while the card is open. Then nothing is taken out by a button that says Undo.
    @Test func undoNeverDeletesWhatWasChanged() async throws {
        let first = try #require(try await say("Remind me tomorrow at 6 to take the cake out", cake, 18).steps[0].card)
        var moved = try #require(try await ReminderTaps.move(book, first, to: at(17)))
        moved.was = Date.now.ms - 60_000
        #expect(try await ReminderTaps.undo(book, moved) == nil)
        #expect(try await book.find(first.ref)?.due == at(17))
    }
    /// Two changes to one reminder: the older card does not write its time over the later one, nor over one that the person set.
    @Test func undoOfAnOlderCardLeavesALaterTime() async throws {
        let first = try #require(try await say("Remind me tomorrow at 6 to take the cake out", cake, 18).steps[0].card)
        let one = try #require(try await ReminderTaps.move(book, first, to: at(17))), two = try #require(try await ReminderTaps.move(book, one, to: at(16)))
        #expect(try await ReminderTaps.undo(book, one) == nil); #expect(try await ReminderTaps.undo(book, first) == nil)
        #expect(try await book.find(first.ref)?.due == at(16))
        _ = try await ReminderTaps.undo(book, two); _ = try await ReminderTaps.undo(book, one)
        #expect(try await book.find(first.ref)?.due == at(18))
        _ = try await ReminderTaps.undo(book, first); #expect(try await book.find(first.ref) == nil)
    }
    @Test func theTapsChangeTheReminder() async throws {
        let first = try #require(try await say("Remind me tomorrow at 6 to take the cake out", cake, 18).steps[0].card)
        let moved = try #require(try await ReminderTaps.move(book, first, to: at(17)))
        #expect(try await book.find(first.ref)?.due == at(17) && moved.state == FactCard.changed && moved.changedAt > 0)
        let back = try #require(try await ReminderTaps.undo(book, moved))
        #expect(try await book.find(first.ref)?.due == at(18) && back.state == FactCard.set)
        let out = try #require(try await ReminderTaps.out(book, back))
        #expect(try await book.find(first.ref) == nil && out.state == FactCard.out && ReminderStands.of(out, nil, now: .now) == .out)
        let again = try #require(try await ReminderTaps.again(book, out))
        #expect(try await book.find(again.ref)?.due == at(18))
        #expect(try await ReminderTaps.again(book, again) == again)
        #expect(try await ReminderTaps.move(book, out, to: at(17)) == nil)
    }
    @Test func saidTimeIncludesExplicitAmPm() {
        let local = When.date("2026-12-18T09:00")!
        #expect(ReminderBook.saidTime(local).range(of: #"\b[ap]\.?m\.?"#, options: [.regularExpression, .caseInsensitive]) != nil)
        let berlin = TimeZone(identifier: "Europe/Berlin")!
        #expect(ReminderBook.clock12(When.date("2026-12-18T21:00", zone: berlin)!, zone: berlin) == "9:00 PM")
    }
    @Test func fixMeridiemOnlyFixesSingleMatchingOppositeTime() {
        #expect(ReminderBook.fixMeridiem("The reminder is set for 9 PM.", hour: 9, minute: 0) == "The reminder is set for 9 AM.")
        #expect(ReminderBook.fixMeridiem("The reminder is set for 9:00 p.m.", hour: 9, minute: 0) == "The reminder is set for 9:00 a.m.")
        #expect(ReminderBook.fixMeridiem("The reminder is set for 9 PM.", hour: 21, minute: 0) == nil)
        #expect(ReminderBook.fixMeridiem("The reminder is set for 9 AM.", hour: 21, minute: 0) == "The reminder is set for 9 PM.")
        #expect(ReminderBook.fixMeridiem("It is set for 21:00.", hour: 9, minute: 0) == "It is set for 09:00.")
        #expect(ReminderBook.fixMeridiem("The reminder is set for 12 PM.", hour: 0, minute: 0) == "The reminder is set for 12 AM.")
        #expect(ReminderBook.fixMeridiem("The reminder is set for 5 PM.", hour: 9, minute: 0) == nil)
        #expect(ReminderBook.fixMeridiem("The reminder is set for 9 AM; the shop closes at 9 PM.", hour: 9, minute: 0) == nil)
    }
}
