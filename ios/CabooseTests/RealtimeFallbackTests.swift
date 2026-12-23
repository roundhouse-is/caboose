import Foundation
import Testing
@testable import Caboose

/// A realtime session against a stand-in server that cannot be reached, refuses, or is silent: Live returns the fallback line.
@MainActor @Suite(.serialized) struct RealtimeFallbackTests {
    private final class QuietAudio: RealtimeSound {
        let gate = Gate()
        var drained: () -> Void = {}
        var level = 0.0
        var playing = false
        var headset = false
        var outDb = -100.0
        var playedMs = 0
        func open() async throws {}
        func close() { gate.close() }
        func begin() {}
        func play(_ pcm: Data) {}
        func stop() {}
        func duck(_ on: Bool) {}
    }

    private func voice(_ s: StandIn) throws -> (voice: RealtimeVoice, route: (server: ModelServer, model: ServerModel)) {
        let a = AppModel(store: try .saved(at: .temporaryDirectory.appending(path: UUID().uuidString)), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        let list = try #require(ModelList.parse(Data(RealtimeStandIn.models.utf8), url: s.url))
        try a.connect(url: s.url, key: "", list: list, chatModel: "auto")
        let resolved = try #require(a.realtimeResolved()), model = try #require(resolved.resolved.model)
        return (RealtimeVoice(chat: ChatModel(a), model: model, server: resolved.server, audio: QuietAudio()), (resolved.server, model))
    }

    @Test(.timeLimit(.minutes(1))) func anUnreachableServerFallsBackToOneAtATime() async throws {
        let s = try StandIn()
        s.sleep(true)
        let (v, route) = try voice(s)
        let end = await v.run()
        #expect(end == .fallback(RealtimeVoice.didNotStart))
        #expect(Refusals.shared.refused(route.server.url, route.model.id, key: ""))
    }

    @Test(.timeLimit(.minutes(1))) func aServerThatRefusesFallsBackToOneAtATime() async throws {
        let s = try StandIn()
        s.on("/v1/realtime") { _ in .json(401, #"{"error":{"message":"unauthorized"}}"#) }
        let (v, route) = try voice(s)
        let end = await v.run()
        #expect(end == .fallback(RealtimeVoice.didNotStart))
        #expect(s.requests.contains { $0.path.hasPrefix("/v1/realtime") })
        #expect(Refusals.shared.refused(route.server.url, route.model.id, key: ""))
    }

    @Test(.timeLimit(.minutes(1))) func aSilentServerFallsBackToOneAtATime() async throws {
        let s = try StandIn()
        s.hold("/v1/realtime?model=talk-2b")
        let (v, route) = try voice(s)
        let end = await v.run()
        #expect(end == .fallback(RealtimeVoice.didNotStart))
        #expect(s.waiting("/v1/realtime?model=talk-2b") == 1)
        #expect(Refusals.shared.refused(route.server.url, route.model.id, key: ""))
    }
}
