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
        let c = try #require(r.path.last)
        await c.wait()
        #expect(r.path.count == 1 && c.entries.map(\.text) == ["How does a turntable work?", "It turns."] && !c.temporary)
    }
    @Test func aTemporaryChatAndLiveOpen() async throws {
        let (a, _) = try saved(try StandIn()), r = Router(a)
        r.takeWishes()
        _ = try await NewTemporaryChat().perform()
        #expect(r.path.last?.temporary == true && r.path.last?.startsLive == false)
        _ = try await StartLive().perform()
        #expect(r.path.last?.startsLive == true && r.path.last?.temporary == false && r.granted == 2)
    }
    @Test func whatCannotWorkIsSaid() async throws {
        let off = Router(AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!))
        off.takeWishes()
        await #expect(throws: IntentFault.self) { _ = try await StartLive().perform() }
        let s = try StandIn(), a = off.app, small = #"{"data":[{"id":"small-9b","modality":"text"}]}"#
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(small.utf8), url: s.url), chatModel: "small-9b")
        await #expect(throws: IntentFault.self) { _ = try await StartLive().perform() }
        #expect(off.path.isEmpty)
    }
}
