import AppIntents
import Foundation
import Testing
@testable import Caboose

@MainActor @Suite(.serialized) struct ShortcutTests {
    @Test func askOpensAChatAndSends() async throws {
        let s = try StandIn(.words("It turns.")), (a, _) = try saved(s), r = Router(a)
        r.takeWishes()
        let ask = AskCaboose()
        ask.question = "How does a turntable work?"
        _ = try await ask.perform()
        let c = try #require(r.now)
        await c.wait()
        #expect(r.path.count == 1 && c.entries.map(\.text) == ["How does a turntable work?", "It turns."] && !c.temporary)
    }
    @Test func aTemporaryChatAndLiveOpen() async throws {
        let (a, _) = try saved(try StandIn()), r = Router(a)
        r.takeWishes()
        _ = try await NewTemporaryChat().perform()
        #expect(r.now?.temporary == true && r.now?.startsLive == false)
        _ = try await StartLive().perform()
        #expect(r.now?.startsLive == true && r.now?.temporary == false && r.granted == 2)
    }
    @Test func whatCannotWorkIsSaid() async throws {
        let off = Router(AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!))
        off.takeWishes()
        await #expect(throws: IntentFault.self) { _ = try await StartLive().perform() }
        let s = try StandIn(), a = off.app, small = #"{"data":[{"id":"small-9b","modality":"text"}]}"#
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(small.utf8), url: s.url), chatModel: "small-9b")
        await #expect(throws: IntentFault.self) { _ = try await StartLive().perform() }
        // The widget cannot say it, so the chat does.
        #expect(off.now?.hint == "Your server has no models for Live." && off.now?.startsLive == false)
    }
    @Test func aNewChatKeepsWhatIsTyped() async throws {
        let (a, _) = try saved(try StandIn()), r = Router(a)
        r.takeWishes(); r.new()
        r.now?.draft = "Half a question"
        _ = try await NewChat().perform()
        #expect(r.now?.draft == "Half a question" && r.now?.startsTyping == true && r.path.count == 1)
        try r.grant(.temporary)
        r.now?.draft = "Not for the next chat"
        try r.grant(.new)
        #expect(r.now?.temporary == false && r.now?.draft == "Half a question")
    }
    @Test func theLastChatIsTheOneUsedLast() async throws {
        let (a, _) = try saved(try StandIn(.words("One."), .words("Two."))), r = Router(a)
        r.takeWishes()
        _ = try await OpenLastChat().perform()
        #expect(r.now?.empty == true && r.now?.startsTyping == true)
        for q in ["First", "Second"] { try r.grant(.ask(q)); await r.now?.wait() }
        let second = try #require(r.now)
        r.path = []
        _ = try await OpenLastChat().perform()
        #expect(r.now?.chat == second.chat)
        // It stays as it is when it is open already.
        let open = r.now
        try r.grant(.last)
        #expect(r.now === open)
        r.delete(try #require(second.chat)); r.path = []
        try r.grant(.last)
        #expect(r.now?.chat?.title == "First")
    }
}
