import Foundation
import SwiftData
import Testing
@testable import Caboose

/// A message that the server never saw waits for it.
struct WaitingTests {
    private nonisolated static let home = #"{"data":[{"id":"Qwen","owned_by":"lemonade","labels":["tool-calling"],"max_context_window":262144,"downloaded":true}]}"#
    private nonisolated static let loaded = #"{"all_models_loaded":[{"model_name":"Qwen","recipe_options":{"ctx_size":65536}}]}"#
    /// A computer at home with a loaded model.
    private func computer() async throws -> (StandIn, AppModel, ChatModel) {
        let s = try StandIn(models: Self.home), a = try fresh()
        s.on("/v1/health") { _ in .json(200, Self.loaded) }
        guard case .listed(let l) = await Server(url: s.url, key: "").look() else { throw CocoaError(.coderInvalidValue) }
        try a.connect(url: s.url, key: "", list: l, chatModel: "Qwen")
        return (s, a, ChatModel(a))
    }
    private func sent(_ s: StandIn) -> [String] {
        s.chats.map { r in JSON.parse(r.body)?["messages"]?.items?.last { $0["role"]?.text == "user" }?["content"]?.text ?? "" }
    }

    @Test func aMessageWaitsForASleepingComputerAndGoesOutWhenItIsBack() async throws {
        let (s, a, c) = try await computer()
        a.search = { "Found for \($0)" }
        s.sleep(true)
        c.submit("Good morning", mode: .search); await c.wait()
        #expect(c.queue.map(\.text) == ["Good morning"] && c.entries.isEmpty && !c.empty && a.link == .down && s.chats.isEmpty)
        c.sendNext()
        #expect(!c.busy, "nothing goes out while it is away")
        s.sleep(false); await a.refresh(quiet: true)
        #expect(a.link == .ok)
        c.sendNext(); await c.wait()
        #expect(c.queue.isEmpty && c.entries.map(\.role) == [.user, .assistant] && c.entries.first?.search == true && sent(s).first?.hasPrefix("Good morning") == true)
    }
    @Test func photosWaitTogetherAndGoOutTogether() async throws {
        let (s, a, c) = try await computer()
        s.sleep(true)
        let tinyPng = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg==")!
        c.photos = [tinyPng, tinyPng]; c.draft = "Which one?"; c.send(); await c.wait()
        #expect(c.entries.isEmpty && c.queue.first?.photos.count == 2 && s.chats.isEmpty)
        s.sleep(false); await a.refresh(quiet: true); c.sendNext(); await c.wait()
        #expect(c.queue.isEmpty && c.entries.map(\.role) == [.user, .user, .assistant] && s.chats.first?.body.components(separatedBy: "data:image").count == 3)
    }
    /// A request to a model may take ten minutes, so the short question finds out first.
    @Test func aComputerThatSaysNothingIsNotTakenForASlowOne() async throws {
        let (s, a, c) = try await computer()
        a.patience = 0.5
        s.hold("/v1/health")
        c.submit("Hello"); await c.wait()
        #expect(c.queue.count == 1 && a.link == .down && s.chats.isEmpty)
    }
    @Test func whileItIsAwayAMessageWaitsAtOnceAndTheyGoInOrder() async throws {
        let (s, a, c) = try await computer()
        s.sleep(true); await a.refresh()
        c.submit("One"); c.submit("Two"); c.submit("Three")
        #expect(!c.busy && c.queue.map(\.text) == ["One", "Two", "Three"] && c.chat?.title == "One")
        s.sleep(false); await a.refresh()
        c.editing = c.queue[0]; c.sendNext()
        #expect(!c.busy, "one that is being changed keeps its place")
        c.change(c.queue[0], to: " First "); c.cancel(c.queue[1])
        for _ in 0..<2 { c.sendNext(); await c.wait() }
        #expect(sent(s).map { String($0.prefix(5)) } == ["First", "Three"] && c.queue.isEmpty && c.editing == nil)
    }
    @Test func aNewMessageGoesBehindThoseThatWait() async throws {
        let (s, a, c) = try await computer()
        s.sleep(true); await a.refresh(); c.submit("One"); s.sleep(false); await a.refresh()
        c.submit("Two")
        #expect(!c.busy && c.queue.map(\.text) == ["One", "Two"])
        // An old one goes only when it is told to, and holds nobody up.
        c.queue[0].typed = .now - 90_000; c.cancel(c.queue[1])
        c.sendNext(); #expect(!c.busy)
        c.submit("Three"); await c.wait()
        #expect(sent(s).count == 1 && c.queue.map(\.text) == ["One"])
        c.sendAnyway(c.queue[0]); c.sendNext(); await c.wait()
        #expect(sent(s).last?.hasPrefix("One") == true && c.queue.isEmpty)
    }
    @Test func fiveMayWaitAndTheSixthStaysInTheBox() async throws {
        let (s, a, c) = try await computer()
        s.sleep(true); await a.refresh()
        for i in 1...4 { c.submit("\(i)") }
        let d = ChatModel(a)
        d.submit("5")
        d.draft = "6"; d.send()
        #expect(c.queue.count == 4 && d.queue.count == 1 && d.draft == "6" && d.hint == "5 messages are waiting. Send or cancel one first.")
    }
    @Test func whatWaitsIsKeptAndAnEmptyChatGoesWithIt() async throws {
        let (s, a, c) = try await computer()
        s.sleep(true); await a.refresh()
        c.photos = [Data([0xFF, 0xD8]), Data([0xFF, 0xD9])]; c.draft = "Look"; c.send()
        let file = try #require(c.queue.first?.photos.first), chat = try #require(a.store.waits()?.chat)
        let again = ChatModel(a, chat: chat)
        #expect(chat == c.chat && again.queue.map(\.text) == ["Look"] && a.store.data(file) != nil)
        again.cancel(again.queue[0])
        #expect(a.store.waits() == nil && a.store.data(file) == nil && again.chat == nil && again.empty)
        #expect(try a.store.context.fetchCount(FetchDescriptor<Chat>()) == 0)
        // A chat that is deleted takes what waits in it along.
        let d = ChatModel(a); d.submit("Later")
        a.store.delete(try #require(d.chat))
        #expect(a.store.waits() == nil)
    }
    /// The computer had the question, so it is not asked twice without a word.
    @Test func whatTheServerHasSeenDoesNotWait() async throws {
        let (s, a, c) = try await computer()
        s.add(.raw("data: {\"choices\":[{\"delta\":{\"content\":\"Half\"}}]}\n\n", drops: true))
        c.submit("Hello"); await c.wait()
        #expect(c.queue.isEmpty && c.entries.last?.kind == .fault && c.entries.last?.cut == true)
        // A question that stands in the chat already is asked again by hand.
        s.sleep(true); c.regenerate(); await c.wait()
        #expect(c.queue.isEmpty && c.entries.last?.text == "Your computer is not answering." && a.link == .down)
        // Live says it at once, and a picture cannot wait.
        c.submit("Aloud", waits: false); await c.wait()
        c.submit("A train", mode: .image); await c.wait()
        #expect(c.queue.isEmpty && c.entries.last?.kind == .fault)
    }
    @Test func anyOtherServerKeepsTheUsualWords() async throws {
        let s = try StandIn(), a = try fresh()
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8)), chatModel: nil)
        #expect(a.notAnswering == "Cannot reach the server.")
        let c = ChatModel(a)
        s.sleep(true); c.submit("Hello"); await c.wait()
        #expect(c.queue.count == 1 && c.entries.isEmpty)
        s.sleep(false); await a.refresh(); c.sendNext(); await c.wait()
        #expect(sent(s).count == 1 && c.entries.count == 2)
    }
    @Test func aLookAgainDoesNotTakeTheLineAway() async throws {
        let (s, a, _) = try await computer()
        s.sleep(true); await a.refresh(); s.sleep(false)
        s.hold("/v1/models")
        let look = Task { await a.refresh(quiet: true) }
        try await until { s.waiting("/v1/models") == 1 }
        #expect(a.link == .down)
        s.release("/v1/models"); await look.value
        #expect(a.link == .ok)
    }
    @Test func aQueuedDayPlanKeepsItsDayMarker() async throws {
        let (s, a, c) = try await computer()
        let day = try #require(Day("2027-04-13"))
        s.sleep(true)
        c.submit(FolderTool.planWords(day, "the coast"), plans: day); await c.wait()
        #expect(c.queue.count == 1 && c.queue.first?.plans == day.iso)
        s.sleep(false); await a.refresh(quiet: true)
        c.sendNext(); await c.wait()
        #expect(c.queue.isEmpty && c.entries.first?.plans == day.iso)
        // Also cover the direct-queue path when the link is already down before submit.
        let next = try #require(Day("2027-04-14"))
        s.sleep(true); await a.refresh()
        #expect(a.link == .down)
        c.submit(FolderTool.planWords(next, "the pier"), plans: next)
        #expect(c.queue.count == 1 && c.queue.last?.plans == next.iso)
        s.sleep(false); await a.refresh(quiet: true)
        c.sendNext(); await c.wait()
        #expect(c.queue.isEmpty && c.entries.last(where: { $0.role == .user })?.plans == next.iso)
    }
}
