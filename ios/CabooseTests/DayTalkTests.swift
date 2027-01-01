import Foundation
import Testing
@testable import Caboose

/// A plan of a day that is talked about, through the tool, with an invented trip and a web that answers here.
@MainActor @Suite(.serialized) struct DayTalkTests {
    private final class Talk {
        let app: AppModel, folder: UUID
        var lines: [ChatLine] = [], cards: [FolderSlip] = [], answers: [String] = []
        init(_ seed: String = "tripday") throws {
            app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "day-talk-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
            folder = DebugDay.seed(app, seed)
            // A day that is over is not planned, and the trip is in April 2027.
            app.folders.now = { Moment(Day("2027-04-10")!, 600).date(.current) }
        }
        var f: Folder { app.store.folder(folder)! }
        var last: PlanCard { cards.compactMap(\.plan).last! }
        var made: [String] { TripStops.of(f.entries).filter(\.mark.made).map { "\($0.mark.about) \($0.name)" } }
        func say(_ words: String, day: String = "2027-04-13") async throws -> String {
            lines.append(ChatLine(id: UUID(), at: .now, text: words, mine: true))
            let a = try #require(Arguments(#"{"action":"plan","day":"\#(day)"}"#))
            return try await FolderTool.run(a, .init(lines: lines, keeps: true, room: 8_000, call: "c\(lines.count)", shown: { [] }, show: { self.cards.append($0) }, cards: { self.cards }, about: folder,
                                                     turned: { old, new in for i in self.cards.indices where self.cards[i].plan == old { self.cards[i] = FolderSlip(self.cards[i].folder, new) } }, answer: { self.answers.append($0) }), app.folders)
        }
        func tap(_ to: PlanCard.State) throws {
            let i = try #require(cards.indices.last), now = try #require(FolderTool.planTap(cards[i].plan!, to, f, app.folders))
            cards[i] = FolderSlip(folder, now)
        }
    }

    /// What is in use is changed, whatever was said before it was used.
    @Test func aPlanInUseIsChangedByWords() async throws {
        let t = try Talk()
        _ = try await t.say("a walk by the coast")
        _ = try await t.say("an hour later")
        try t.tap(.used)
        let was = t.made
        #expect(!was.isEmpty)
        let told = try await t.say("make it end by 16:00")
        #expect(t.last.state == .used && t.last.changes != [], "\(told)")
        #expect(!t.made.isEmpty)
    }

    /// "Take the plan back" leaves the note about a person that came after it.
    @Test func undoOfAPlanLeavesANewerNoteAboutAPerson() async throws {
        let t = try Talk()
        _ = try await t.say("a walk by the coast")
        try t.tap(.used)
        t.cards.append(FolderSlip(PeopleCard(folder: t.folder, state: .kept, person: 1, name: "Nele Winter", notes: [], message: UUID())))
        var notes = 0
        func undo(_ day: String) async throws -> String {
            let a = try #require(Arguments(#"{"action":"undo","day":"\#(day)"}"#))
            return try await FolderTool.run(a, .init(lines: t.lines, keeps: true, room: 8_000, call: "u", shown: { [] }, show: { _ in }, cards: { t.cards }, about: t.folder, unnote: { _ in notes += 1; return true },
                                                     turned: { old, new in for i in t.cards.indices where t.cards[i].plan == old { t.cards[i] = FolderSlip(t.cards[i].folder, new) } }), t.app.folders)
        }
        #expect(try await undo("2027-04-14") == "Nothing was taken back: no plan of this chat is on that day.")
        #expect(t.last.state == .used && !t.made.isEmpty)
        #expect(try await undo("2027-04-13").hasPrefix("The plan of Tuesday 13 April is taken back."))
        #expect(t.last.state == .back && t.made.isEmpty && notes == 0)
    }

    /// Each sentence is what the card shows, and what did not come about is said too.
    @Test func theToolSaysWhatHappened() async throws {
        let t = try Talk()
        let first = try await t.say("a walk by the coast")
        #expect(t.last.says.hasPrefix("A plan for Tuesday 13 April is on the card.") && first.hasPrefix(t.last.says) && t.answers == [t.last.says])
        _ = try await t.say("an hour later")
        #expect(t.last.changes != [PlanCard.same] && t.last.changes.allSatisfy { t.last.says.contains($0) } && t.last.says.contains("stays at 19:00, because it is booked."), "\(t.last.says)")
        _ = try await t.say("a church instead")
        #expect(t.last.says.hasPrefix("The plan for Tuesday 13 April is as it was.") && t.last.says.contains("Nothing was found for \"churches\"."), "\(t.last.says)")
    }

    private nonisolated final class Liar: ChatBackend, @unchecked Sendable {
        private let lock = NSLock()
        private var sent: [ChatRequest] = []
        var requests: [ChatRequest] { lock.withLock { sent } }
        func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
            lock.withLock { sent.append(r) }
            return AsyncThrowingStream { $0.yield(.text("The museum visit now starts at 12:00.")); $0.yield(.done(finish: "stop", model: nil)); $0.finish() }
        }
    }
    /// The model here would tell of changes that nobody made, and is asked only for what is besides the plan.
    @Test func aTurnThatOnlyPlansEndsWithTheWordsOfCode() async throws {
        let told = "The plan for Tuesday 13 April is as it was."
        for (more, asked) in [(0.02, 0), (0.7, 0), (0.9, 1)] {
            let liar = Liar()
            var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }), text = ""
            c.folder = { _, _, _, _, answer in answer(told); return told + " The plan now: about 09:35 Glass Museum." }
            var a = Agent(backend: liar, model: "m", session: "s", budget: .of(window: 131_072), tools: [FolderTool.tool], context: { [c] _ in c }, level: { _ in .auto }, autoMode: { true }, ask: { _ in .once })
            a.made = ToolCall(id: "p1", name: FolderTool.tool.name, arguments: #"{"action":"plan","day":"2027-04-13","words":"a church instead"}"#)
            a.decide = { q, _, _ in .of(.obj((q[0].name, .obj(("noul", .of(more)))))) }
            try await a.run([Prompt.message(.user, "a church instead")]) { e in if case .text(let t) = e { text += t } }
            #expect(liar.requests.count == asked && text == told + (asked == 0 ? "" : "\n\nThe museum visit now starts at 12:00."), "\(more): \(text)")
        }
    }

    /// The app makes the call for a change of the plan that the chat shows, so a model that only says so cannot miss it.
    @Test func aChangeOfThePlanInTheChatIsACallOfTheApp() async throws {
        let t = try Talk()
        func asks(_ change: Double) async -> (call: ToolCall?, more: Bool)? { await FolderTool.planAsk(t.cards, t.app.folders.folder, "end by 17:00") { q, state, _ in
            #expect(state["message"]?.text == "end by 17:00")
            return .of(.obj((FolderTool.planChange.name, .obj(("noul", .of(change)))), (FolderTool.planMore.name, .obj(("noul", .of(0.1))))))
        } }
        #expect(await asks(0.9) == nil, "no plan in the chat")
        _ = try await t.say("a walk by the coast")
        let sure = await asks(0.55), not = await asks(0.2)
        #expect(sure?.call?.arguments.contains("2027-04-13") == true && sure?.more == false && not?.call == nil && not?.more == false)
        try t.tap(.used)
        #expect(await asks(0.9)?.call != nil, "also once it is in use")
        try t.tap(.back)
        #expect(await asks(0.9)?.call != nil, "also once it is taken back")
        _ = try await t.say("plan the day again")
        #expect(t.last.state == .open && t.last.says.hasPrefix("A plan for Tuesday 13 April is on the card."), "\(t.last.says)")
    }

    /// A first typed plan request routes to the folder tool even before any plan card exists, with or without a decision model.
    @Test func aTypedFirstPlanIsCalledByTheAppWithoutTheModel() async throws {
        let t = try Talk()
        let today = Day("2027-04-10")!
        let days = DayDesk(t.app).days(t.f)
        let first = await FolderTool.planFirst([], t.app.folders.work.all, about: t.folder, days: { _ in days }, today: today, "plan Tuesday, a walk by the harbour") { q, _, _ in
            #expect(q.first?.name == FolderTool.planFirstQuestion.name)
            return .of(.obj((FolderTool.planFirstQuestion.name, .obj(("noul", .of(0.9)))), (FolderTool.planMore.name, .obj(("noul", .of(0.1))))))
        }
        #expect(first?.call?.name == FolderTool.tool.name && first?.call?.arguments.contains("2027-04-13") == true && first?.more == false)
        let noModel = await FolderTool.planFirst([], t.app.folders.work.all, about: t.folder, days: { _ in days }, today: today, "plan Tuesday, a walk by the harbour") { _, _, _ in .missing }
        #expect(noModel?.call?.name == FolderTool.tool.name && noModel?.call?.arguments.contains("2027-04-13") == true && noModel?.more == true)
        let question = await FolderTool.planFirst([], t.app.folders.work.all, about: t.folder, days: { _ in days }, today: today, "What is the plan for Tuesday?") { _, _, _ in .missing }
        #expect(question == nil)
        let declined = await FolderTool.planFirst([], t.app.folders.work.all, about: t.folder, days: { _ in days }, today: today, "plan Tuesday, a walk by the harbour") { _, _, _ in
            .of(.obj((FolderTool.planFirstQuestion.name, .obj(("noul", .of(0.1)))), (FolderTool.planMore.name, .obj(("noul", .of(0.1))))))
        }
        #expect(declined == nil)
        // With a plan card already shown, planAsk owns the turn instead of planFirst.
        _ = try await t.say("a walk by the coast")
        let already = await FolderTool.planFirst(t.cards, t.app.folders.work.all, about: t.folder, days: { _ in days }, today: today, "plan Tuesday, a walk by the harbour") { _, _, _ in .missing }
        #expect(already == nil)
    }

    /// planFirst parses embedded ISO, FolderDates, and German heute/morgen, and does not fall back to today when another day is named.
    @Test func aTypedFirstPlanParsesDatesAndActiveTripDays() async throws {
        let t = try Talk()
        let activeDays = ["2027-04-12", "2027-04-13", "2027-04-14", "2027-04-15"].compactMap(Day.init)
        let yes: Scored = .of(.obj((FolderTool.planFirstQuestion.name, .obj(("noul", .of(0.9)))), (FolderTool.planMore.name, .obj(("noul", .of(0.1))))))
        func dayOf(_ text: String, today: String, scored: Scored = .missing) async -> String? {
            let ask = await FolderTool.planFirst([], t.app.folders.work.all, about: t.folder, days: { _ in activeDays }, today: Day(today)!, text) { _, _, _ in scored }
            return ask?.call.flatMap { Arguments($0.arguments)?.text("day") }
        }
        // Ahead of trip (Mon 12 Apr .. Thu 15 Apr).
        #expect(await dayOf("plan 2027-04-13, a walk by the harbour", today: "2027-04-10") == "2027-04-13")
        #expect(await dayOf("plan 2027-04-13, a walk by the harbour", today: "2027-04-10", scored: yes) == "2027-04-13")
        #expect(await dayOf("Plan 13 April with a walk", today: "2027-04-10", scored: yes) == "2027-04-13")
        #expect(await dayOf("plan morgen, ein Spaziergang", today: "2027-04-10") == nil)
        #expect(await dayOf("plan morgen, ein Spaziergang", today: "2027-04-10", scored: yes) == nil)
        // Day before trip starts.
        #expect(await dayOf("plan morgen, ein Spaziergang", today: "2027-04-11") == "2027-04-12")
        // Active trip: today is in days, so explicit dates and out-of-trip days must not fall back to 2027-04-12.
        #expect(await dayOf("plan 2027-04-13, a walk by the harbour", today: "2027-04-12") == "2027-04-13")
        #expect(await dayOf("plan 2027-04-13, a walk by the harbour", today: "2027-04-12", scored: yes) == "2027-04-13")
        #expect(await dayOf("plan morgen, ein Spaziergang", today: "2027-04-12") == "2027-04-13")
        #expect(await dayOf("Plan 13 April with a walk", today: "2027-04-12", scored: yes) == "2027-04-13")
        #expect(await dayOf("plan heute, ein Spaziergang", today: "2027-04-12") == "2027-04-12")
        #expect(await dayOf("plan heute Morgen, ein Spaziergang", today: "2027-04-12") == "2027-04-12")
        #expect(await dayOf("plan the day, a walk", today: "2027-04-12") == "2027-04-12")
        #expect(await dayOf("plan Tuesday, flight home is 2027-04-15", today: "2027-04-12") == "2027-04-13")
        #expect(await dayOf("plan Thursday, 15 April", today: "2027-04-12", scored: yes) == "2027-04-15")
        #expect(await dayOf("plan Tuesday, 20 April", today: "2027-04-12", scored: yes) == nil)
        #expect(await dayOf("plan Friday, a walk", today: "2027-04-12") == nil)
        #expect(await dayOf("plan Friday, a walk", today: "2027-04-12", scored: yes) == nil)
        #expect(await dayOf("plan 2027-04-20, a walk", today: "2027-04-12", scored: yes) == nil)
    }

    private nonisolated final class UndoLiar: ChatBackend, @unchecked Sendable {
        private let lock = NSLock()
        private var sent: [ChatRequest] = []
        var requests: [ChatRequest] { lock.withLock { sent } }
        func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
            let n = lock.withLock { sent.append(r); return sent.count - 1 }
            let reply = n == 0 ? "Taken back." : "It was not taken back."
            return AsyncThrowingStream { $0.yield(.text(reply)); $0.yield(.done(finish: "stop", model: nil)); $0.finish() }
        }
    }

    /// A false "Taken back." claim with no tool call is sent back once.
    @Test func aClaimedPlanUndoWithoutACallIsAskedAgain() async throws {
        let liar = UndoLiar()
        let c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        var a = Agent(backend: liar, model: "m", session: "s", budget: .of(window: 131_072), tools: [FolderTool.tool], context: { [c] _ in c }, level: { _ in .auto }, autoMode: { true }, ask: { _ in .once })
        var sawUndo = false
        a.decide = { q, state, _ in
            if let tells = q.first(where: { $0.name == "tells" }), tells.words.contains("take back"), tells.words.contains("plan a day"), tells.options.contains(where: { $0.0 == "done" && $0.1.contains("taken back") }) { sawUndo = true }
            let text = state["answer"]?.text ?? ""
            if text.contains("not taken back") {
                return .of(.obj(("tells", .obj(("probabilities", .obj(("open", .of(0.9))))))))
            }
            return .of(.obj(("tells", .obj(("probabilities", .obj(("done", .of(0.9)))))), ("who", .obj(("probabilities", .obj(("me", .of(0.9)))))), ("asks", .obj(("probabilities", .obj(("act", .of(0.9))))))))
        }
        var shown = ""
        try await a.run([Prompt.message(.user, "Take the plan for Tuesday back")]) { e in
            switch e {
            case .text(let t): shown += t
            case .unsay(let n): shown = String(shown.dropLast(min(n, shown.count)))
            default: break
            }
        }
        #expect(sawUndo && shown == "It was not taken back." && liar.requests.count == 2)
        #expect(liar.requests[1].messages.last?["content"]?.text == DoneCheck.again)
    }
}
