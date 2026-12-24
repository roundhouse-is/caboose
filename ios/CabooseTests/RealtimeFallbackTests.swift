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
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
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
        #expect(!Refusals.shared.refused(route.server.url, route.model.id, key: ""), "the next Live tries again")
    }

    @Test(.timeLimit(.minutes(1)), arguments: [503, 429]) func aBusyServerIsAskedAgainByTheNextLive(status: Int) async throws {
        let s = try StandIn()
        s.on("/v1/realtime") { _ in .json(status, "{}") }
        let (v, route) = try voice(s)
        #expect(await v.run() == .fallback(RealtimeVoice.didNotStart))
        #expect(s.requests.contains { $0.path.hasPrefix("/v1/realtime") })
        #expect(!Refusals.shared.refused(route.server.url, route.model.id, key: ""))
    }

    @Test func aRefusalLastsAsLongAsItsCause() {
        let r = Refusals(), day = RealtimeProbeRules.day, now = Date(timeIntervalSince1970: 1_000)
        func refused(_ model: String, _ key: String = "k", after: TimeInterval = 1) -> Bool { r.refused("http://home", model, key: key, now: now + after) }
        r.refuse("http://home", "gone", key: "k", status: 404, now: now)
        #expect(refused("gone") && !refused("gone", after: day))
        r.refuse("http://home", "keyed", key: "k", status: 401, now: now)
        #expect(refused("keyed", after: day * 30) && !refused("keyed", "new"))
        r.refuse("http://home", "busy", key: "k", status: 503, now: now)
        #expect(!refused("busy"))
        r.refuse("http://home", "silent", key: "k", status: 0, code: RealtimeProbeRules.silent, now: now)
        r.listed("http://other")
        #expect(refused("silent", after: day * 30))
        r.listed("http://home")
        #expect(!refused("silent") && refused("gone") && refused("keyed"))
    }

    /// Red while each such close passed for ever.
    @Test func aServerThatClosesAtOnceRestsForAnHourAfterThreeInARow() {
        let r = Refusals(), now = Date(timeIntervalSince1970: 1_000)
        func close(_ at: TimeInterval) { r.refuse("http://home", "m", key: "k", status: 0, code: RealtimeProbeRules.closed, now: now + at) }
        func rests(_ at: TimeInterval) -> Bool { r.refused("http://home", "m", key: "k", now: now + at) }
        close(0); close(1)
        r.opened("http://home", "m", key: "k")
        close(3); close(4)
        #expect(!rests(5), "a session that opened between starts the count again")
        close(5)
        #expect(rests(6) && !rests(5 + Refusals.hour))
        close(5 + Refusals.hour)
        #expect(rests(6 + Refusals.hour), "the row goes on")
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
