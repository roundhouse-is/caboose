import Foundation
import Testing
@testable import Caboose

/// Finding realtime voice by probing any OpenAI-compatible server, against fake local servers.
@MainActor @Suite(.serialized) struct RealtimeProbeTests {
    private let chat = #"{"object":"list","data":[{"id":"ordinary-a","type":"chat","modalities":{"input":["text"],"output":["text"]}},{"id":"talk-2b","type":"chat","modalities":{"input":["text"],"output":["text"]}},{"id":"ordinary-b","type":"chat","modalities":{"input":["text"],"output":["text"]}}]}"#

    init() {
        RealtimeProbe.shared.forget()
        // Long, because the stand-in answers at once and a busy machine does not. Only the test of the time limit waits for it.
        RealtimeProbe.shared.timeout = .seconds(20)
        RealtimeProbe.shared.spread = .zero
        RealtimeProbe.shared.now = { .now }
    }

    private func server(_ body: String = #"{"data":[]}"#) throws -> StandIn {
        let s = try StandIn(models: body)
        return s
    }

    private func run(_ s: StandIn, _ key: String = "k", _ body: String? = nil) async throws -> (list: ModelList, found: Set<String>) {
        let body = body ?? chat
        let list = try #require(ModelList.parse(Data(body.utf8), url: s.url))
        var found = Set<String>()
        RealtimeProbe.shared.consider(ModelServer(id: "first", url: s.url), list, key: key) { ids, _ in found.formUnion(ids) }
        await RealtimeProbe.shared.idle()
        return (list, found)
    }

    private func probePaths(_ s: StandIn) -> [String] { s.paths.filter { $0.hasPrefix("/v1/realtime") } }
    private func modelProbes(_ s: StandIn) -> [String] {
        s.requests.filter { $0.path.hasPrefix("/v1/realtime?model=") }.map { URLComponents(string: "http://x" + $0.path)?.queryItems?.first { $0.name == "model" }?.value ?? "" }
    }

    @Test func aServerThatAnswers404HasNoRealtimeEndpoint() async throws {
        let s = try server()
        let (list, found) = try await run(s)
        #expect(found.isEmpty)
        #expect(probePaths(s) == ["/v1/realtime"])
        #expect(!list.models.contains { $0.realtime == true })
        #expect(!Caps.of(list, chatModel: "ordinary-a").realtime)
    }

    @Test func anErrorThatNamesTheModelMeansTheEndpointIsThere() async throws {
        let s = try server(chat)
        s.models(chat)
        s.on("/v1/realtime") { _ in .json(400, #"{"error":{"message":"Missing required parameter: model"}}"#) }
        let (_, found) = try await run(s)
        #expect(found.isEmpty)
        #expect(s.paths.filter { $0 == "/v1/realtime" }.count == 1)
        #expect(s.paths.filter { $0.hasPrefix("/v1/realtime?model=") }.count == 3)
    }

    @Test func oneRealtimeModelAmongChatModelsIsFoundAndMarked() async throws {
        let s = try server()
        s.models(chat)
        s.realtime = RealtimeStandIn(serves: ["talk-2b"])
        let (list, found) = try await run(s)
        #expect(found == ["talk-2b"])
        #expect(probePaths(s).filter { !$0.contains("?model=") } == ["/v1/realtime"])
        #expect(modelProbes(s) == ["talk-2b", "ordinary-a", "ordinary-b"])
        let marked = list.marking(found)
        #expect(marked.models.first { $0.id == "talk-2b" }?.realtime == true && marked.models.first { $0.id == "talk-2b" }?.realtimeProbed == true)
        #expect(marked.models.first { $0.id == "ordinary-a" }?.realtime != true)
        #expect(marked.probed == ["talk-2b"])
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: s.url, key: "k", list: list, chatModel: "ordinary-a")
        #expect(a.talker() == nil, "the list alone states nothing")
        await a.refresh()
        await RealtimeProbe.shared.idle()
        #expect(a.talker()?.id == "talk-2b" && a.caps.realtime)
        #expect(a.states[s.url].list?.models.first { $0.id == "talk-2b" }?.realtime == true)
    }

    @Test func aRefusedKeyIsRememberedUntilTheKeyChanges() async throws {
        let s = try server()
        s.on("/v1/realtime") { _ in .json(401, "{}") }
        let (_, found) = try await run(s)
        #expect(found.isEmpty)
        #expect(probePaths(s).count == 1 && modelProbes(s).isEmpty)
        _ = try await run(s)
        #expect(probePaths(s).count == 1)
        _ = try await run(s, "another")
        #expect(probePaths(s).count == 2)
    }

    @Test func aTimeoutIsUnknownAndTheNextListAsksAgain() async throws {
        RealtimeProbe.shared.timeout = .seconds(2)
        let s = try server()
        s.hold("/v1/realtime")
        defer { s.release("/v1/realtime") }
        let (_, found) = try await run(s)
        #expect(found.isEmpty)
        #expect(s.waiting("/v1/realtime") == 1 && modelProbes(s).isEmpty)
        _ = try await run(s)
        #expect(s.waiting("/v1/realtime") == 2, "unknown is not remembered")
    }

    @Test func aBusyServerIsAskedAgainWithTheNextList() async throws {
        let s = try server()
        s.on("/v1/realtime") { _ in .json(503, "{}") }
        _ = try await run(s)
        #expect(probePaths(s).count == 1)
        _ = try await run(s)
        #expect(probePaths(s).count == 2, "a busy server says nothing about realtime")
    }

    @Test func whatTheListStatesNeedsNoProbe() async throws {
        let s = try server(RealtimeStandIn.models)
        s.models(RealtimeStandIn.models)
        let list = try #require(ModelList.parse(Data(RealtimeStandIn.models.utf8), url: s.url))
        #expect(list.models.contains { $0.realtime == true && $0.realtimeProbed != true })
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: s.url, key: "k", list: list, chatModel: "auto")
        await a.refresh()
        await RealtimeProbe.shared.idle()
        #expect(a.talker()?.id == "talk-2b")
        #expect(!s.paths.contains { $0.hasPrefix("/v1/realtime") })
    }

    @Test func anUnchangedListIsNeverProbedTwice() async throws {
        let s = try server(chat)
        s.models(chat)
        s.realtime = RealtimeStandIn(serves: ["talk-2b"])
        let (_, found) = try await run(s)
        #expect(found == ["talk-2b"])
        let once = probePaths(s)
        #expect(once.count == 4)
        _ = try await run(s)
        #expect(probePaths(s) == once)
        // A fresh parse of the same rows keeps the result and asks nothing new.
        let again = try #require(ModelList.parse(Data(chat.utf8), url: s.url)).marking(found)
        _ = try await run(s, "k", chat)
        #expect(again.models.first { $0.id == "talk-2b" }?.realtime == true)
        #expect(probePaths(s) == once)
        // A reloaded list through the app keeps the probed model and asks nothing new.
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: s.url, key: "k", list: try #require(ModelList.parse(Data(chat.utf8), url: s.url)), chatModel: "ordinary-a")
        await a.refresh(); await RealtimeProbe.shared.idle()
        let had = probePaths(s).count
        await a.refresh(); await RealtimeProbe.shared.idle()
        #expect(probePaths(s).count == had)
        #expect(a.states[s.url].list?.models.first { $0.id == "talk-2b" }?.realtime == true)
    }

    @Test func aNegativeProbeIsKeptForADayAndThenAskedAgain() async throws {
        let s = try server(chat)
        s.models(chat)
        s.realtime = RealtimeStandIn(serves: [])
        var now = Date(timeIntervalSince1970: 1_000)
        RealtimeProbe.shared.now = { now }
        let (_, found) = try await run(s)
        #expect(found.isEmpty)
        #expect(probePaths(s).count == 4)
        _ = try await run(s)
        #expect(probePaths(s).count == 4)
        now += RealtimeProbeRules.day
        _ = try await run(s)
        #expect(probePaths(s).count == 8)
    }

    @Test func onlyABoundedNumberOfModelsIsProbed() async throws {
        let body = #"{"data":["# + (0..<12).map { #"{"id":"chat-\#($0)","type":"chat"}"# }.joined(separator: ",") + "]}"
        let s = try server(body)
        s.models(body)
        s.realtime = RealtimeStandIn(serves: [])
        _ = try await run(s, "k", body)
        #expect(modelProbes(s).count == RealtimeProbeRules.maximum)
    }
}
