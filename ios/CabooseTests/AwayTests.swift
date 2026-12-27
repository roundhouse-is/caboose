import Foundation
import Observation
import SwiftData
import Testing
@testable import Caboose

/// An answer goes on after Caboose is left. iOS itself is a stand-in here, because the simulator has no longer work.
@MainActor @Suite struct AwayTests {
    /// What iOS would give, and when it would end it.
    @Observable fileprivate final class Given: LongerWork {
        var runs = true; var lines: [String] = []; var sizes: [Double] = []; var done: Bool?; var over: () -> Void = {}
        func show(_ line: String, share: Double) { lines.append(line); sizes.append(share) }
        func end(done: Bool) { self.done = self.done ?? done }
    }
    /// `tried` counts every notice that was to be shown, also those that iOS did not allow.
    @Observable fileprivate final class Seen { var open = true; var asked = 0; var may = true; var tried = 0; var told: [Notice] = []; var chats: Set<UUID> = [] }
    private func away(_ a: AppModel, after: Double = 0.1, none: Bool = false) -> (Given, Seen) {
        let g = Given(), s = Seen()
        a.away = Away(after: .seconds(after), beat: .milliseconds(50), open: { s.open }, longer: { _, _, over in s.asked += 1; g.over = over; return none ? nil : g }, tell: { n, chat in s.tried += 1; if s.may { s.told.append(n); s.chats.insert(chat) }; return s.may })
        return (g, s)
    }
    private nonisolated static let slow = String(repeating: "slow ", count: 30)

    @Test func aLongAnswerAsksOnceAndIsToldWhenNobodyLooks() async throws {
        let server = try StandIn(.words(Self.slow, gap: 0.03)), (a, c) = try saved(server), (g, s) = away(a)
        c.submit("Tell me a story")
        try await until { s.asked == 1 && g.lines.contains("Writing") && g.sizes == g.sizes.sorted() }
        s.open = false; await c.wait()
        #expect(s.asked == 1 && g.done == true && s.told == [.ready] && s.chats == [c.chat?.id] && c.entries.map(\.kind) == [.text, .text] && c.chat?.half == nil)
        #expect(g.lines.contains("Writing") && g.sizes == g.sizes.sorted())
        #expect(server.chats.count == 1)
    }
    @Test func aShortAnswerAsksForNothing() async throws {
        let server = try StandIn(.words("Yes.")), (a, c) = try saved(server), (_, s) = away(a, after: 5)
        c.submit("Sure?"); await c.wait()
        #expect(s.asked == 0 && s.told.isEmpty)
        #expect(server.chats.count == 1)
    }
    /// iOS takes a request only from an open app.
    @Test func nothingIsAskedAfterLeaving() async throws {
        let server = try StandIn(.words(Self.slow, gap: 0.02)), (a, c) = try saved(server), (_, s) = away(a)
        s.open = false; c.submit("Tell me a story"); await c.wait()
        #expect(s.asked == 0 && s.told == [.ready])
        #expect(server.chats.count == 1)
    }
    @Test func whenTheTimeIsOverTheWordsStayAndCanGoOn() async throws {
        let server = try StandIn(.words(Self.slow, gap: 0.05), .words("And so on.")), (a, c) = try saved(server), (g, s) = away(a)
        c.submit("Tell me a story")
        try await until { s.asked == 1 && g.lines.contains("Writing") }
        s.open = false; g.over(); await c.wait()
        #expect(c.entries.map(\.kind) == [.text, .text, .fault] && c.entries[1].text.hasPrefix("slow") && c.entries[2].cut && g.done == false && s.told == [.cut])
        s.open = true; c.submit("Go on from where you stopped."); await c.wait()
        #expect(c.entries.last?.text == "And so on.")
        #expect(server.chats.count == 2)
    }
    @Test func anAnswerOnTheScreenNeedsNoLeave() async throws {
        let server = try StandIn(.words(Self.slow, gap: 0.03)), (a, c) = try saved(server), (g, s) = away(a)
        c.submit("Tell me a story")
        try await until { s.asked == 1 }
        g.over(); await c.wait()
        #expect(g.done == false && c.entries.map(\.kind) == [.text, .text] && s.asked == 1)
        #expect(server.chats.count == 1)
    }
    /// Once for each approval, and only when nobody looks. The end of the time takes the question away.
    @Test func anApprovalThatWaitsIsTold() async throws {
        let server = try StandIn(.call("reminder_add", #"{"title":"Water the plants"}"#)), (a, c) = try saved(server), (g, s) = away(a)
        c.submit("Remind me"); try await until { c.approval != nil && s.asked == 1 }
        #expect(s.told.isEmpty)
        s.may = false; s.open = false; try await until { s.tried > 0 }
        let asks = Notice.decide(try #require(c.approval).id, try #require(c.approval).summary)
        s.may = true; try await until { s.told == [asks] }
        // Two more beats, and none of them tells it again.
        let beats = g.lines.count
        try await until { g.lines.count >= beats + 2 }
        #expect(s.told == [asks] && s.chats == [c.chat?.id])
        g.over(); await c.wait()
        #expect(s.told == [asks, .cut] && c.approval == nil && c.entries.last?.kind == .fault && server.chats.count == 1)
    }
    /// With the health lock on, the notice of a chat on a health folder neither says what would be done nor offers to allow it.
    @Test func anApprovalOfAHealthChatIsNotReadInItsNotice() async throws {
        let server = try StandIn(.call("reminder_add", #"{"title":"Blood values"}"#)), defaults = UserDefaults(suiteName: UUID().uuidString)!
        let a = AppModel(store: try tempStore(), defaults: defaults, lock: AppLock(evaluate: { _ in true }, canEvaluate: { true }))
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: server.url), chatModel: "auto")
        let c = ChatModel(a), (_, s) = away(a)
        c.about = FolderWork(store: a.store, mail: a.mail.desk, model: { FolderModel(room: 8_000) { _, _ in "{}" } }, language: "English").startHealth().id
        c.submit("Remind me"); try await until { c.approval != nil }
        s.open = false; try await until { !s.told.isEmpty }
        #expect(s.told == [.asks] && s.chats == [c.chat?.id])
        c.stop(); await c.wait()
    }
    @Test func anApprovalIsAnsweredFromItsNotice() async throws {
        let call = StandIn.Reply.call("memory_save", #"{"text":"Likes tea"}"#)
        let server = try StandIn(call, .words("Saved."), call, .words("Left out.")), (a, c) = try saved(server), r = Router(a)
        a.settings.levels["memory_save"] = .ask
        r.takeWishes(); r.open(c)
        c.submit("Remember tea"); try await until { c.approval != nil }
        let first = try #require(c.approval).id
        #expect(!Router.answer(UUID(), true) && c.approval != nil)
        // It is found when another chat is open too.
        r.new()
        #expect(Router.answer(first, true)); await c.wait()
        #expect(c.answer?.text == "Saved." && a.memories.all.map(\.text) == ["Likes tea"])
        r.open(c); c.submit("Again"); try await until { c.approval != nil }
        #expect(!Router.answer(first, true), "an old notice does not answer a new question")
        #expect(Router.answer(try #require(c.approval).id, false)); await c.wait()
        #expect(c.answer?.text == "Left out." && a.memories.all.count == 1 && Router.holds(UUID().uuidString) == nil)
    }
    /// Only where iOS hides it on a locked phone, and only when all of it can be read.
    @Test func aNoticeSaysWhatItAsksOnlyWhereItIsHidden() {
        let id = UUID(), n = Notice.decide(id, "Remind you: Water the plants")
        let open = Bell.content(n, .whenAuthenticated)
        #expect(open.body == "Remind you: Water the plants" && open.categoryIdentifier == "approval" && open.userInfo["approval"] as? String == id.uuidString)
        for c in [Bell.content(n, .always), Bell.content(n, .never), Bell.content(.decide(id, String(repeating: "a", count: 401)), .whenAuthenticated), Bell.content(.asks, .whenAuthenticated)] {
            #expect(c.title == "Caboose needs your OK" && c.body == "Open the chat to answer." && c.categoryIdentifier.isEmpty && c.userInfo.isEmpty)
        }
    }
    @Test func aConnectionThatDropsIsTold() async throws {
        let server = try StandIn(.raw("data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n", drops: true)), (a, c) = try saved(server), (_, s) = away(a)
        s.open = false; c.submit("Hi"); await c.wait()
        #expect(s.told == [.cut] && c.entries.last?.cut == true && !server.chats.isEmpty)
    }
    @Test func aStoppedAnswerIsNotTold() async throws {
        let server = try StandIn(.words(Self.slow, gap: 0.05)), (a, c) = try saved(server), (_, s) = away(a, none: true)
        c.submit("Tell me a story")
        // More time is asked for before the request has left, so it is awaited at the server too.
        try await until { s.asked == 1 && server.chats.count == 1 }
        s.open = false; c.stop(); await c.wait()
        #expect(s.told.isEmpty && c.entries.allSatisfy { $0.kind != .fault } && c.chat?.half == nil)
        #expect(server.chats.count == 1)
    }
    @Test func whatWasWrittenIsThereAfterTheAppWasClosed() async throws {
        let server = try StandIn(.words(Self.slow, gap: 0.05)), (a, c) = try saved(server), _ = away(a)
        c.submit("Tell me a story")
        try await until { c.chat?.half?.hasPrefix("slow") == true }
        let chat = try #require(c.chat)
        c.stop(); await c.wait()
        // As the store looks at the next start.
        a.store.delete(Array(c.entries.dropFirst())); chat.half = "Once upon "; try a.store.context.save()
        a.store.keepHalves()
        #expect(chat.ordered.map(\.text) == ["Tell me a story", "Once upon", "Caboose was closed before the answer was finished."] && chat.ordered.last?.cut == true && chat.half == nil)
        chat.half = ""; a.store.keepHalves()
        #expect(chat.ordered.count == 4 && chat.ordered.last?.cut == false, "with no words it can only be tried again")
        a.store.keepHalves()
        #expect(chat.ordered.count == 4)
        #expect(server.chats.count == 1)
    }
}
