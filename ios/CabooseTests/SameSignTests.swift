import Foundation
import Testing
@testable import Caboose

/// The reply guard: the shared vectors, turns that retry and fail, and background work that keeps no slashes.
@MainActor struct SameSignTests {
    private let words = "The model on the server sent only the same sign, again and again. Try again, or pick another model."
    private func slashes(_ n: Int = 200) -> String { String(repeating: "/", count: n) }

    @Test func theStreamGuardMatchesTheSharedVectors() async throws {
        let doc = try vectors("same-sign")
        let cases = try #require(doc["cases"]?.items)
        let s = try StandIn()
        for c in cases {
            let chunks = (c["chunks"]?.items ?? []).map { $0.text ?? "" }
            s.add(.tokens(chunks))
        }
        let server = Server(url: s.url, key: "")
        for c in cases {
            let id = c["id"]?.text ?? ""
            let chunks = (c["chunks"]?.items ?? []).map { $0.text ?? "" }
            var text = ""
            var caught: Error?
            do {
                for try await e in server.chat(ChatRequest(model: "auto", messages: [Prompt.message(.user, "Hi")], session: "s", maxOut: 100)) {
                    switch e {
                    case .text(let t): text += t
                    case .unsaid: text = ""
                    default: break
                    }
                }
            } catch { caught = error }
            if c["trips"]?.flag == true {
                let error = caught
                #expect(error != nil, "\(id) trips")
                #expect(error?.told("") == words, "\(id) words")
                #expect(text.isEmpty, "\(id) is taken back")
            } else {
                #expect(caught == nil, "\(id) passes: \(caught?.told("") ?? "")")
                #expect(text == chunks.joined(), "\(id) text")
            }
        }
    }

    @Test func oneTrippingReplyIsTriedOnceAndOnlyTheGoodAnswerIsKept() async throws {
        let bad = StandIn.Reply.tokens([slashes()])
        let s = try StandIn(bad, .words("The kettle is on the counter."))
        let (_, c) = try saved(s)
        c.submit("Where is the kettle?"); await c.wait()
        #expect(s.chats.count == 2, "tried once by itself")
        #expect(s.chats[1].headers["x-roundhouse-session"] == (s.chats[0].headers["x-roundhouse-session"] ?? "") + ".retry", "a new routing session for the retry")
        #expect(c.entries.map(\.text) == ["Where is the kettle?", "The kettle is on the counter."])
        #expect(!c.entries.contains { $0.text.contains("/") })
    }

    @Test func twoTrippingRepliesLeaveTheDidNotRunRowAndNothingInHistory() async throws {
        let bad = StandIn.Reply.tokens([slashes()])
        let s = try StandIn(bad, bad)
        let (_, c) = try saved(s)
        c.submit("Where is the kettle?"); await c.wait()
        #expect(s.chats.count == 2, "tried once, then stopped")
        let row = try #require(c.entries.last)
        #expect(c.entries.count == 2 && c.entries.first?.role == .user && row.kind == .fault && !row.cut)
        #expect(row.text == words)
        #expect(c.entries.allSatisfy { $0.role != .assistant || !$0.text.contains("/") })
        #expect(c.offer != nil, "Ask another model is offered")
    }

    @Test func aTrippingReplyAfterAFinishedToolStepGoesOnWithoutRunningTheToolAgain() async throws {
        let bad = StandIn.Reply.tokens([slashes()])
        let s = try StandIn(.call("memory_search", #"{"query":"tea"}"#), bad, .words("Green tea is the one on the left."))
        let (_, c) = try saved(s)
        c.submit("Which tea is on the left?"); await c.wait()
        #expect(s.chats.count == 3, "tool call, tripped reply, continuation")
        let answer = try #require(c.entries.last)
        #expect(answer.kind == .text && answer.text == "Green tea is the one on the left.")
        #expect(answer.steps.count == 1 && answer.steps.first?.state == .done)
        #expect(s.chats[2].body.contains(#""role":"tool""#), "the retry continued from the finished step")
        #expect(s.chats[1].headers["x-roundhouse-session"] == s.chats[0].headers["x-roundhouse-session"])
        #expect(s.chats[2].headers["x-roundhouse-session"] == (s.chats[0].headers["x-roundhouse-session"] ?? "") + ".retry")
    }

    @Test func aRetrySessionStaysForLaterRoundsAndTheClosingRequest() async throws {
        let bad = StandIn.Reply.tokens([slashes()])
        let s = try StandIn(bad, .call("memory_search", #"{"query":"tea"}"#), .tokens([]), .words("Green tea is on the left."))
        let (_, c) = try saved(s)
        c.submit("Which tea is on the left?"); await c.wait()
        try #require(s.chats.count == 4, "trip, retry tool call, blank round, closing reply")
        let base = s.chats[0].headers["x-roundhouse-session"] ?? ""
        #expect(s.chats[1].headers["x-roundhouse-session"] == base + ".retry")
        #expect(s.chats[2].headers["x-roundhouse-session"] == base + ".retry", "a later round keeps the retry session")
        #expect(s.chats[3].headers["x-roundhouse-session"] == base + ".retry", "the closing request keeps the retry session")
        let answer = try #require(c.entries.last)
        #expect(answer.kind == .text && answer.text == "Green tea is on the left.")
        #expect(answer.steps.count == 1 && answer.steps.first?.state == .done)
    }

    @Test func aClosingRequestThatTripsIsRetriedOnceFromTheFinishedSteps() async throws {
        let bad = StandIn.Reply.tokens([slashes()])
        let s = try StandIn(.call("memory_search", #"{"query":"tea"}"#), .tokens([]), bad, .words("Green tea is on the left."))
        let (_, c) = try saved(s)
        c.submit("Which tea is on the left?"); await c.wait()
        try #require(s.chats.count == 4, "tool call, blank round, closing trip, closing retry")
        let answer = try #require(c.entries.last)
        #expect(answer.kind == .text && answer.text == "Green tea is on the left.")
        #expect(answer.steps.count == 1 && answer.steps.first?.state == .done, "the tool ran once")
        let base = s.chats[0].headers["x-roundhouse-session"] ?? ""
        #expect(s.chats[2].headers["x-roundhouse-session"] == base)
        #expect(s.chats[3].headers["x-roundhouse-session"] == base + ".retry")
        #expect(s.chats[2].body.contains(#""tool_choice":"none""#))
        #expect(s.chats[3].body.contains(#""role":"tool""#), "the retry still holds the finished step")
    }

    @Test func aSameSignFaultAfterEarlierWordsIsNotCutOff() async throws {
        let card = StandIn.Reply.tokens(["Here is the table."], call: "ui_show")
        let bad = StandIn.Reply.tokens([slashes()])
        let s = try StandIn(card, bad, bad)
        let (_, c) = try saved(s)
        c.submit("Make a table?"); await c.wait()
        try #require(s.chats.count == 3, "card round, tripped reply, second trip")
        #expect(c.entries.contains { $0.kind == .text && $0.text == "Here is the table." }, "the earlier words stay")
        let row = try #require(c.entries.last)
        #expect(row.kind == .fault && row.text == words)
        #expect(row.cut == false, "Did not run, not Cut off")
        #expect(c.offer != nil, "Ask another model is offered")
    }

    @Test func aTripAfterThinkingWithoutAnOpeningTagIsRetriedAndOnlyTheGoodAnswerIsKept() async throws {
        let bad = StandIn.Reply.tokens(["Let me look.\n</think>\n\n", slashes()])
        let s = try StandIn(bad, .words("The kettle is on the counter."))
        let (_, c) = try saved(s)
        c.submit("Where is the kettle?"); await c.wait()
        #expect(s.chats.count == 2, "tried once by itself")
        #expect(s.chats[1].headers["x-roundhouse-session"] == (s.chats[0].headers["x-roundhouse-session"] ?? "") + ".retry", "a new routing session for the retry")
        #expect(c.entries.map(\.text) == ["Where is the kettle?", "The kettle is on the counter."])
        #expect(!c.entries.contains { $0.text.contains("/") })
    }

    @Test func aBackgroundJobThatTripsAfterThinkingWithoutAnOpeningTagIsAFault() async throws {
        let chunks = ["Let me look.\n</think>\n\n", String(repeating: "/", count: 100), String(repeating: "/", count: 100)]
        let s = try StandIn(.tokens(chunks), .tokens(chunks))
        let server = Server(url: s.url, key: "")
        let raw = await MessageAsk.text(server: server, model: "auto", messages: [Prompt.message(.user, "Name this chat from its first line.")], session: "folder")
        #expect(raw == nil, "no title or text kept")
        let now = Int64(Date.now.timeIntervalSince1970 * 1_000)
        let view = RangeView(kind: .today, span: MessageSpan(from: now - 1_000, to: now), lines: [], gaps: [], title: "Today", gapLine: "", emptyTitle: "No messages", emptyBody: "")
        let sum = await MessageAsk.summary(server: server, model: "auto", name: "Sam", app: .whatsApp, group: false, view: view, now: now, zone: TimeZone(identifier: "UTC")!)
        #expect(!sum.ok && sum.points.isEmpty && sum.fallback.isEmpty, "no slash summary kept")
    }

    @Test func aSameSignTripClosesAnEndlessReply() async throws {
        let s = try StandIn(.forever(String(repeating: "/", count: 100)))
        let server = Server(url: s.url, key: "")
        let tripped = try await done("the endless reply ends", within: .seconds(5)) {
            do {
                for try await _ in server.chat(ChatRequest(model: "auto", messages: [Prompt.message(.user, "Hi")], session: "s", maxOut: 100)) {}
                return false
            } catch is SameSignFault { return true }
        }
        #expect(tripped, "the guard trips")
        try await until(within: .seconds(2)) { s.closed >= 1 }
        #expect(s.closed >= 1, "the endless transfer was closed when the guard tripped")
    }

    @Test func aBackgroundJobThatTripsIsAFaultAndKeepsNoTitle() async throws {
        let bad = slashes()
        let s = try StandIn(.words(bad), .words(bad))
        let server = Server(url: s.url, key: "")
        let raw = await MessageAsk.text(server: server, model: "auto", messages: [Prompt.message(.user, "Name this chat from its first line.")], session: "folder")
        #expect(raw == nil, "no title or text kept")
        let now = Int64(Date.now.timeIntervalSince1970 * 1_000)
        let view = RangeView(kind: .today, span: MessageSpan(from: now - 1_000, to: now), lines: [], gaps: [], title: "Today", gapLine: "", emptyTitle: "No messages", emptyBody: "")
        let sum = await MessageAsk.summary(server: server, model: "auto", name: "Sam", app: .whatsApp, group: false, view: view, now: now, zone: TimeZone(identifier: "UTC")!)
        #expect(!sum.ok && sum.points.isEmpty && sum.fallback.isEmpty, "no slash summary kept")
    }
}
