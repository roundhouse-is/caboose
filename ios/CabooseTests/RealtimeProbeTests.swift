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
        RealtimeProbe.shared.consider(ModelServer(id: "first", url: s.url), list, key: key) { all, _ in found.formUnion(all.keys) }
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

    /// The page for adding a server looks at it once. What that finds is kept, also when the person was faster.
    @Test func aServerThatIsAddedIsProbed() async throws {
        let s = try server(chat)
        s.models(chat)
        s.realtime = RealtimeStandIn(serves: ["talk-2b"])
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        let list = try #require(ModelList.parse(Data(chat.utf8), url: s.url))
        try a.connect(url: "http://127.0.0.1:9", key: "", list: try #require(ModelList.parse(Data(chat.utf8), url: "http://127.0.0.1:9")), chatModel: "ordinary-a")
        await RealtimeProbe.shared.idle()
        #expect(a.settings.of(.live).url == "http://127.0.0.1:9" && a.talker() == nil)
        a.probeRealtime(ModelServer(id: "", url: s.url), list, key: "k") { _ in }
        try a.add(Reached(url: s.url, key: "k", list: list, chat: nil), name: "Home", jobs: [:])
        await RealtimeProbe.shared.idle()
        let home = try #require(a.settings.server(at: s.url))
        #expect(a.can(.live, home) && a.talker() == nil)
        a.choose(.live, "talk-2b", on: home)
        #expect(a.talker()?.id == "talk-2b")

        // The page finds it before the server is there, and the marks go along with it.
        let t = try server(chat)
        t.models(chat)
        t.realtime = RealtimeStandIn(serves: ["talk-2b"])
        var found: ModelList?
        a.probeRealtime(ModelServer(id: "", url: t.url), try #require(ModelList.parse(Data(chat.utf8), url: t.url)), key: "") { found = $0 }
        await RealtimeProbe.shared.idle()
        #expect(found?.models(for: .live).map(\.id) == ["talk-2b"])
        try a.add(Reached(url: t.url, key: "", list: found, chat: nil), name: "Other", jobs: [.live: "talk-2b"])
        #expect(a.settings.of(.live).url == t.url && a.talker()?.id == "talk-2b")
    }

    /// Its list may be read again, as when a chat asks for it. Nothing else is asked until it has a job.
    @Test func aServerWithoutAJobIsNotAskedForLiveVoice() async throws {
        let s = try server(chat)
        s.models(chat)
        s.realtime = RealtimeStandIn(serves: ["talk-2b"])
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        let list = try #require(ModelList.parse(Data(chat.utf8), url: s.url))
        try a.connect(url: "http://127.0.0.1:9", key: "", list: try #require(ModelList.parse(Data(chat.utf8), url: "http://127.0.0.1:9")), chatModel: "ordinary-a")
        try a.add(Reached(url: s.url, key: "", list: list, chat: nil), name: "Home", jobs: [:])
        let home = try #require(a.settings.server(at: s.url))
        await a.refresh(home)
        await RealtimeProbe.shared.idle()
        #expect(probePaths(s).isEmpty && !a.can(.live, home))
        a.choose(.images, "talk-2b", on: home)
        await a.refresh(home)
        await RealtimeProbe.shared.idle()
        #expect(a.can(.live, home))
    }

    /// Leaving the page and coming back while a look runs: the page that is there now gets what it finds.
    @Test func aPageThatComesBackWhileALookRunsGetsWhatItFinds() async throws {
        let s = try server(chat)
        s.models(chat)
        s.realtime = RealtimeStandIn(serves: ["talk-2b"])
        let list = try #require(ModelList.parse(Data(chat.utf8), url: s.url)), sv = ModelServer(id: "", url: s.url)
        var pages: [String] = []
        for page in ["left", "back"] { RealtimeProbe.shared.consider(sv, list, key: "k") { all, _ in if all["talk-2b"] != nil { pages.append(page) } } }
        await RealtimeProbe.shared.idle()
        #expect(pages.contains("back"))
        #expect(modelProbes(s).count == 3, "one look for both")
    }

    /// A model that still loads answers no look in time, so a server that is added is looked at once more, also without a job.
    @Test func aServerThatIsAddedWhileItsModelLoadsIsAskedOnceMore() async throws {
        RealtimeProbe.shared.timeout = .seconds(2)
        let s = try server(chat)
        s.models(chat)
        s.hold("/v1/realtime")
        defer { s.release("/v1/realtime") }
        let list = try #require(ModelList.parse(Data(chat.utf8), url: s.url))
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: "http://127.0.0.1:9", key: "", list: try #require(ModelList.parse(Data(chat.utf8), url: "http://127.0.0.1:9")), chatModel: "ordinary-a")
        await RealtimeProbe.shared.idle()
        a.probeRealtime(ModelServer(id: "", url: s.url), list, key: "k") { _ in }
        await RealtimeProbe.shared.idle()
        #expect(s.waiting("/v1/realtime") == 1)
        // The model is there now.
        s.realtime = RealtimeStandIn(serves: ["talk-2b"])
        RealtimeProbe.shared.timeout = .seconds(20)
        try a.add(Reached(url: s.url, key: "k", list: list, chat: nil), name: "Home", jobs: [:])
        await RealtimeProbe.shared.idle()
        #expect(a.can(.live, try #require(a.settings.server(at: s.url))))
    }

    /// The same when the server is added while the first look still waits.
    @Test func aLookThatRunsOutOfTimeIsTakenUpForWhoCameLater() async throws {
        RealtimeProbe.shared.timeout = .seconds(2)
        let s = try server(chat)
        s.models(chat)
        s.hold("/v1/realtime")
        defer { s.release("/v1/realtime") }
        let list = try #require(ModelList.parse(Data(chat.utf8), url: s.url)), sv = ModelServer(id: "", url: s.url)
        var found: [String] = []
        RealtimeProbe.shared.consider(sv, list, key: "k") { _, _ in }
        try await until { s.waiting("/v1/realtime") == 1 }
        s.realtime = RealtimeStandIn(serves: ["talk-2b"])
        RealtimeProbe.shared.timeout = .seconds(20)
        RealtimeProbe.shared.consider(sv, list, key: "k") { all, _ in found += all.keys }
        await RealtimeProbe.shared.idle()
        #expect(found == ["talk-2b"])
    }

    /// llama.cpp says nowhere in its list that a model reads aloud, and names its voices in `/props`.
    @Test func aTalkingModelWithVoicesReadsAloudToo() async throws {
        let s = try server(chat)
        s.models(chat)
        s.realtime = RealtimeStandIn(serves: ["talk-2b"])
        s.on("/props") { _ in .json(200, #"{"model_path":"talk.gguf","voices":["female","male"]}"#) }
        s.on("/v1/audio/speech") { _ in .init(type: "audio/pcm;rate=24000;encoding=signed-int;bits=16", pieces: [Data(count: 480)]) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: "http://127.0.0.1:9", key: "", list: try #require(ModelList.parse(Data(chat.utf8), url: "http://127.0.0.1:9")), chatModel: "ordinary-a")
        await RealtimeProbe.shared.idle()
        #expect(a.others(.speak).isEmpty)
        let list = try #require(ModelList.parse(Data(chat.utf8), url: s.url))
        a.probeRealtime(ModelServer(id: "", url: s.url), list, key: "k") { _ in }
        try a.add(Reached(url: s.url, key: "k", list: list, chat: nil), name: "Home", jobs: [:])
        await RealtimeProbe.shared.idle()
        let o = a.others(.speak)
        #expect(o.map(\.server.name) == ["Home"] && o.map(\.model) == ["talk-2b"])
        #expect(a.states[s.url].list?.models.first { $0.id == "talk-2b" }?.kind == Job.chat.kind, "the chat model stays one")
        a.states.set(s.url, list: list)
        #expect(a.others(.speak).map(\.model) == ["talk-2b"], "the same list keeps it")
        a.choose(.speak, "talk-2b", on: try #require(o.first).server)
        #expect(a.caps.speak && a.allVoices == ["female", "male"] && a.voice == "female")
        _ = try await a.speak("Hello.", voice: a.voice)
        let body = try #require(s.requests.last { $0.path == "/v1/audio/speech" }?.body)
        #expect(body == #"{"model":"talk-2b","input":"Hello.","voice":"female","response_format":"pcm","stream":true,"stream_format":"audio"}"#)
    }

    /// A model that an earlier version found is asked for its voices once, and one without any speaks nowhere.
    @Test func aModelThatWasFoundBeforeIsAskedForItsVoices() async throws {
        let s = try server(chat)
        let list = try #require(ModelList.parse(Data(chat.utf8), url: s.url)).marking(["talk-2b"] as Set)
        func ask() async -> [String: [String]] {
            var found: [String: [String]] = [:]
            RealtimeProbe.shared.consider(ModelServer(id: "first", url: s.url), list, key: "k") { all, _ in found = all }
            await RealtimeProbe.shared.idle()
            return found
        }
        #expect(await ask().isEmpty && list.offered(for: .speak).isEmpty)
        s.on("/props") { _ in .json(200, #"{"voices":["female"]}"#) }
        #expect(await ask().isEmpty, "once while the app runs")
        RealtimeProbe.shared.forget()
        #expect(await ask() == ["talk-2b": ["female"]])
        #expect(probePaths(s).isEmpty, "no session is opened for it")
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
