import Foundation
import SwiftData
import Testing
@testable import Caboose

/// An answer goes on after Caboose is left. iOS itself is a stand-in here, because the simulator has no longer work.
@MainActor @Suite struct AwayTests {
    /// What iOS would give, and when it would end it.
    private final class Given: LongerWork {
        var runs = true, lines: [String] = [], sizes: [Int] = [], done: Bool?, over: () -> Void = {}
        func show(_ line: String, size: Int) { lines.append(line); sizes.append(size) }
        func end(done: Bool) { self.done = self.done ?? done }
    }
    private final class Seen { var open = true, asked = 0, told: [UUID] = [] }
    private func away(_ a: AppModel, after: Double = 0.1, none: Bool = false) -> (Given, Seen) {
        let g = Given(), s = Seen()
        a.away = Away(after: .seconds(after), beat: .milliseconds(50), open: { s.open }, longer: { _, over in s.asked += 1; g.over = over; return none ? nil : g }, tell: { s.told.append($0) })
        return (g, s)
    }
    private nonisolated static let slow = String(repeating: "slow ", count: 30)

    @Test func aLongAnswerAsksOnceAndIsToldWhenNobodyLooks() async throws {
        let server = try StandIn(.words(Self.slow, gap: 0.03)), (a, c) = try saved(server), (g, s) = away(a)
        c.submit("Tell me a story")
        try await until { s.asked == 1 }
        s.open = false; await c.wait()
        #expect(s.asked == 1 && g.done == true && s.told == [c.chat?.id] && c.entries.map(\.kind) == [.text, .text] && c.chat?.half == nil)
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
        #expect(s.asked == 0 && s.told.count == 1)
        #expect(server.chats.count == 1)
    }
    @Test func whenTheTimeIsOverTheWordsStayAndCanGoOn() async throws {
        let server = try StandIn(.words(Self.slow, gap: 0.05), .words("And so on.")), (a, c) = try saved(server), (g, s) = away(a)
        c.submit("Tell me a story")
        try await until { s.asked == 1 && g.lines.contains("Writing") }
        s.open = false; g.over(); await c.wait()
        #expect(c.entries.map(\.kind) == [.text, .text, .fault] && c.entries[1].text.hasPrefix("slow") && c.entries[2].cut && g.done == false && s.told.isEmpty)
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
    @Test func aStoppedAnswerIsNotTold() async throws {
        let server = try StandIn(.words(Self.slow, gap: 0.05)), (a, c) = try saved(server), (_, s) = away(a, none: true)
        c.submit("Tell me a story")
        try await until { s.asked == 1 }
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
