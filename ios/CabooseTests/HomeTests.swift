import Foundation
import Synchronization
import Testing
@testable import Caboose

/// Programs on one's own computer, from the files under `servers/`, which are recorded from real ones.
struct HomeProgramTests {
    /// A computer with one of the programs. What it answers can change while a test runs.
    private nonisolated final class Home: Sendable {
        let pages: Mutex<[String: String]>
        let server: StandIn
        /// What a POST gets, and what a path that is not there gets.
        init(_ pages: [String: String], none: StandIn.Reply = .json(404, "{}"), post: @escaping @Sendable (Home, StandIn.Request) -> StandIn.Reply = { _, _ in .json(200, "{}") }) throws {
            self.pages = Mutex(pages)
            server = try StandIn()
            for p in ["/", "/v1/models", "/v1/health", "/api/tags", "/api/ps", "/api/show", "/api/generate", "/api/chat", "/api/v1/models", "/api/v0/models", "/v1/load", "/v1/completions"] {
                server.on(p) { [weak self] r in
                    guard let self else { return none }
                    if r.method == "POST" { return post(self, r) }
                    return self.pages.withLock { $0[p] }.map { .json(200, $0) } ?? none
                }
            }
        }
        func put(_ path: String, _ body: String?) { pages.withLock { $0[path] = body } }
        var asked: [String] { server.requests.map { "\($0.method) \($0.path)" } }
        func look() async throws -> ModelList {
            guard case .listed(let l) = await Server(url: server.url, key: "").look() else { throw CocoaError(.coderInvalidValue) }
            return l
        }
    }
    private func lemonade() throws -> [String: String] { try ["/v1/models": served("lemonade/models.json"), "/v1/health": served("lemonade/health.json"), "/": "<html></html>", "/api/tags": #"{"models":[]}"#] }
    private func ollama() throws -> [String: String] { try ["/v1/models": served("ollama/models.json"), "/": "Ollama is running", "/api/tags": served("ollama-tags/models.json"), "/api/ps": served("ollama/ps.json")] }
    /// LM Studio has an answer with status 200 for every path it does not know.
    private func lmStudio(_ more: [String: String] = [:], post: @escaping @Sendable (Home, StandIn.Request) -> StandIn.Reply = { _, _ in .json(200, "{}") }) throws -> Home {
        try Home(["/v1/models": served("lmstudio/models.json")].merging(more) { $1 }, none: .json(200, #"{"error":"Unexpected endpoint or method. (GET /api/v1/models)"}"#), post: post)
    }
    private func unloaded() throws -> String {
        let all = try #require(JSON.parse(served("lmstudio-v1/models.json"))?["models"]?.items)
        return JSON.obj(("models", .array(all.map { $0.with("loaded_instances", .array([])) }))).encoded
    }
    private func m(_ l: ModelList, _ id: String) throws -> ServerModel { try #require(l.models.first { $0.id == id }) }

    @Test func lemonadeIsKnownByItsListAndSaysWhatIsLoaded() async throws {
        let h = try Home(lemonade()), l = try await h.look(), idle = try m(l, "Qwen3.5-4B-GGUF")
        #expect(l.program == .lemonade && idle.loaded == false && idle.window == 0, "the largest is no promise")
        h.put("/v1/health", try served("lemonade/health-loaded.json"))
        let now = try await h.look(), up = try m(now, "Qwen3-0.6B-GGUF")
        #expect(up.window == 40_960 && up.loaded == true && now.kinds)
        for j in Job.kinds { #expect(!now.models(for: j).isEmpty, "\(j)") }
    }
    @Test func ollamaSaysMoreOnItsOwnPages() async throws {
        let h = try Home(ollama()), l = try await h.look(), big = try m(l, "qwen3.5:4b"), small = try m(l, "qwen3:0.6b")
        #expect(l.program == .ollama && l.kinds && big.tools == true && big.vision == true && big.window == 4_096 && big.loaded == true)
        #expect(small.tools == true && small.vision == false && small.window == 0 && small.loaded == false)
        h.put("/api/tags", nil); h.put("/api/ps", nil)
        let old = try await h.look()
        #expect(!old.kinds && old.program == .ollama && old.models[0].vision == nil)
    }
    @Test func anOlderOllamaIsAskedAboutEachModel() async throws {
        let h = try Home(ollama().merging(["/api/tags": #"{"models":[{"name":"qwen3.5:4b"},{"name":"qwen3:0.6b"}]}"#]) { $1 }) { _, _ in .json(200, #"{"capabilities":["completion","vision"]}"#) }
        let l = try await h.look()
        #expect(l.kinds && l.models.allSatisfy { $0.vision == true && $0.tools == false } && h.asked.contains("POST /api/show"))
    }
    @Test func lmStudioSaysMoreOnItsOwnPage() async throws {
        let l = try await lmStudio(["/api/v1/models": served("lmstudio-v1/models.json")]).look(), big = try m(l, "qwen3.5-4b"), small = try m(l, "qwen3-0.6b")
        #expect(l.program == .lmStudio && big.window == 8_192 && big.loaded == true && big.vision == true && big.tools == true)
        #expect(small.window == 0 && small.loaded == false && small.vision == false)
        #expect(l.models(for: .chat).map(\.id) == ["qwen3-0.6b", "qwen3.5-4b"], "the embedding model cannot chat")
        let old = try await lmStudio(["/api/v0/models": served("lmstudio-v0/models.json")]).look()
        #expect(try old.program == .lmStudio && m(old, "qwen3.5-4b").window == 8_192)
        #expect(try await lmStudio().look().program == nil, "a path it does not know is no answer")
        // Loading a model twice there makes a second one with a name of its own.
        let twice = #"{"models":[{"type":"llm","key":"a","capabilities":{"vision":true,"trained_for_tool_use":true},"loaded_instances":[{"id":"a","config":{"context_length":8192}},{"id":"a:2","config":{"context_length":32768}}],"max_context_length":262144}]}"#
        let two = try await lmStudio(["/v1/models": #"{"data":[{"id":"a"},{"id":"a:2"}]}"#, "/api/v1/models": twice]).look()
        #expect(two.models.map(\.window) == [8_192, 32_768] && two.models.allSatisfy { $0.vision == true && $0.loaded == true })
    }
    @Test func aLookNeverLoadsAModelAndAsksOthersNothingMore() async throws {
        for h in try [Home(lemonade()), Home(ollama()), lmStudio(["/api/v1/models": unloaded()])] { _ = try await h.look(); #expect(h.asked.allSatisfy { $0.hasPrefix("GET ") }) }
        let other = try Home(["/v1/models": #"{"data":[{"id":"a","modality":"text"}]}"#])
        #expect(try await other.look().program == nil && other.asked == ["GET /v1/models"])
    }
    @Test func aProgramWithoutModelsHasAName() async throws {
        let none = ["/v1/models": #"{"object":"list","data":[]}"#]
        let a = try Home(lemonade().merging(none) { $1 }), b = try Home(ollama().merging(none) { $1 }), c = try Home(none)
        #expect(await Server(url: a.server.url, key: "").look() == .empty)
        var names: [HomeProgram?] = []
        for h in [a, b, c, try lmStudio(none)] { names.append(await Server(url: h.server.url, key: "").program()) }
        #expect(names == [.lemonade, .ollama, nil, .lmStudio])
    }
    /// Ollama behind a proxy turns away every name but its own, without a word.
    @Test func aProgramThatAnswersOnlyItselfKeepsTheIPhoneOut() async throws {
        let s = try StandIn()
        s.on("/v1/models") { _ in .json(403, "") }
        #expect(await Server(url: s.url, key: "").look() == .shut)
        s.on("/v1/models") { _ in .json(403, #"{"error":"key"}"#) }
        #expect(await Server(url: s.url, key: "").look() == .needsKey)
    }

    // MARK: Before a message

    private func chat(_ h: Home, _ model: String) async throws -> (AppModel, ChatModel) {
        let a = try fresh()
        try a.connect(url: h.server.url, key: "", list: try await h.look(), chatModel: model)
        return (a, ChatModel(a))
    }
    @Test func aModelThatIsNotLoadedIsStartedAndTheTurnKnowsItsWindow() async throws {
        let h = try Home(lemonade()) { h, _ in
            h.put("/v1/health", #"{"all_models_loaded":[{"model_name":"Qwen3.5-4B-GGUF","recipe_options":{"ctx_size":4096}}]}"#)
            return .json(200, (try? served("lemonade/load.json")) ?? "{}")
        }
        let (a, c) = try await chat(h, "Qwen3.5-4B-GGUF")
        h.server.hold("/v1/load")
        c.submit("Hello")
        try await until { c.waitsFor != nil }
        #expect(c.waitsFor == HomeWords.starting)
        h.server.release("/v1/load"); await c.wait()
        let m = try #require(a.list?.models.first { $0.id == "Qwen3.5-4B-GGUF" })
        #expect(m.window == 4_096 && m.loaded == true && c.waitsFor == nil && c.entries.last?.text == "Nothing more to say.")
        #expect(h.asked.count { $0 == "POST /v1/load" } == 1 && a.showsTight)
        c.submit("Again"); await c.wait()
        #expect(h.asked.count { $0 == "POST /v1/load" } == 1, "a loaded model is not started again")
        a.closeTight()
        #expect(!a.showsTight && a.tight != nil, "Settings keeps saying it")
    }
    // MARK: While typing

    private func loads(_ h: Home) -> Int { h.asked.count { $0 == "POST /v1/load" } }
    @Test func typingStartsTheModelOnceAndTheMessageTakesItOver() async throws {
        let h = try Home(lemonade()) { h, _ in h.put("/v1/health", #"{"all_models_loaded":[{"model_name":"Qwen3.5-4B-GGUF","recipe_options":{"ctx_size":4096}}]}"#); return .json(200, "{}") }
        let (a, c) = try await chat(h, "Qwen3.5-4B-GGUF")
        a.warm.metered = { false }
        c.typed("")
        #expect(loads(h) == 0, "nothing is typed yet")
        h.server.hold("/v1/load")
        c.draft = "H"; c.typed("")
        #expect(a.warm.starting)
        try await until { h.server.waiting("/v1/load") == 1 }
        c.draft = "Hel"; c.typed("H"); c.draft = "Hello"; c.typed("Hel")
        c.submit("Hello")
        try await until { c.waitsFor != nil }
        #expect(c.waitsFor == HomeWords.starting, "the message waits for the start that is on its way")
        h.server.release("/v1/load"); await c.wait()
        #expect(loads(h) == 1 && c.entries.last?.text == "Nothing more to say.")
    }
    @Test func theSameStateIsStartedOnceAndAgainAfterABreak() async throws {
        let h = try Home(lemonade()) { _, _ in .json(200, "{}") }
        let (a, c) = try await chat(h, "Qwen3.5-4B-GGUF")
        var clock = Date.now
        a.warm.metered = { false }; a.warm.now = { clock }
        c.draft = "H"; c.warm(); await a.warm.settled()
        c.draft = "Hi"; c.warm(); await a.warm.settled()
        #expect(loads(h) == 1, "typing on gains nothing \(h.asked)")
        clock += 3 * 60; c.warm(); await a.warm.settled()
        #expect(loads(h) == 1, "\(h.asked)")
        clock += 2 * 60; c.warm(); await a.warm.settled()
        #expect(loads(h) == 2, "the program may have put the model away by now \(h.asked)")
    }
    @Test func nothingIsStartedOnMobileDataInLiveInAnImageOrWhileAnAnswerComes() async throws {
        let h = try Home(lemonade()) { _, _ in .json(200, "{}") }
        let (a, c) = try await chat(h, "Qwen3.5-4B-GGUF")
        let before = h.asked.count
        c.draft = "H"
        a.warm.metered = { true }; c.warm()
        a.warm.metered = { false }; a.warm.answering = { true }; c.warm()
        a.warm.answering = { false }; c.mode = .image; c.warm(); c.mode = .research; c.warm(); c.mode = .text
        a.network = false; c.warm(); a.network = true
        await a.warm.settled()
        #expect(h.asked.count { $0.hasPrefix("POST") } == 0, "\(h.asked) \(before)")
    }
    @Test func aServerThatIsNoProgramOrOnlyPassesOnGetsNothing() async throws {
        let s = try StandIn(), a = try fresh()
        try a.connect(url: s.url, key: "", list: ModelList(models: [ServerModel(id: "auto")], roundhouse: false, url: s.url), chatModel: nil)
        a.warm.metered = { false }
        let c = ChatModel(a); c.draft = "H"; c.warm()
        let h = try Home(ollama())
        let o = try fresh(), l = try await h.look()
        var passed = l
        passed.models[0].remote = true
        try o.connect(url: h.server.url, key: "", list: passed, chatModel: passed.models[0].id)
        o.warm.metered = { false }
        let d = ChatModel(o); d.draft = "H"; d.warm()
        await a.warm.settled(); await o.warm.settled()
        #expect(s.requests.filter { $0.method == "POST" }.isEmpty && !h.asked.contains { $0.hasPrefix("POST") }, "\(s.requests.map(\.path)) \(h.asked)")
        #expect(a.program(of: "auto") == nil && o.program(of: passed.models[0].id) == nil && o.program(of: passed.models[1].id) == .ollama)
    }
    @Test func aStartEndsWhenTheChatIsLeftOrAnotherChatAnswers() async throws {
        let w = Warm(); w.metered = { false }
        var began = 0, ended = 0
        func load() { w.start("a", by: ids.0) { began += 1; do { try await hang() } catch { ended += 1; throw error } } }
        load(); await Task.yield(); await Task.yield()
        w.answer(in: ids.0); await Task.yield(); #expect(ended == 0, "an answer of the same chat takes it over")
        w.answer(in: ids.1); for _ in 0..<20 { await Task.yield() }
        #expect(began == 1 && ended == 1)
        load(); for _ in 0..<5 { await Task.yield() }
        #expect(began == 2, "after it was cut short, typing starts it again")
        w.left(ids.1); await Task.yield(); #expect(ended == 1)
        w.left(ids.0); for _ in 0..<20 { await Task.yield() }
        #expect(ended == 2)
    }
    private let ids = (UUID(), UUID())

    /// Before it is loaded the window is not known, which counts as a small one.
    @Test func theFirstPromptFitsTheWindowTheModelGot() async throws {
        let h = try Home(lemonade()) { h, _ in h.put("/v1/health", try? served("lemonade/health-loaded.json")); return .json(200, "{}") }
        let (a, c) = try await chat(h, "Qwen3-0.6B-GGUF")
        #expect(a.budget.tier == .minimal)
        c.submit("Hello"); await c.wait()
        h.put("/v1/health", #"{"all_models_loaded":[{"model_name":"Qwen3-0.6B-GGUF","recipe_options":{"ctx_size":4096}}]}"#)
        c.submit("Again"); await c.wait()
        let sent = h.server.chats.map { JSON.parse($0.body)?["messages"]?.items?.first?["content"]?.text }
        let full = Prompt.system(tier: .full, temporary: false, roundhouse: false, language: "English", instructions: "", memories: [], now: .now)
        #expect(sent == [full, full], "and it stays as it was from then on")
    }
    @Test func theOtherTwoAreStartedInTheirOwnWay() async throws {
        let o = try Home(ollama().merging(["/api/ps": #"{"models":[]}"#]) { $1 }) { h, _ in h.put("/api/ps", try? served("ollama/ps.json")); return .json(200, "{}") }
        let (a, c) = try await chat(o, "qwen3.5:4b")
        c.submit("Hello"); await c.wait()
        #expect(a.list?.models.first { $0.id == "qwen3.5:4b" }?.window == 4_096 && o.asked.count { $0 == "POST /api/generate" } == 1)
        // A model that its load request started stays in memory for good. One that a request needed leaves after an hour.
        let l = try lmStudio(["/api/v1/models": unloaded()]) { h, _ in h.put("/api/v1/models", try? served("lmstudio-v1/models.json")); return .json(200, "{}") }
        let (b, d) = try await chat(l, "qwen3.5-4b")
        d.submit("Hello"); await d.wait()
        #expect(b.list?.models.first { $0.id == "qwen3.5-4b" }?.window == 8_192 && l.asked.filter { $0.hasPrefix("POST") } == ["POST /v1/completions", "POST /v1/chat/completions"])
    }
    @Test func aModelThatCannotStartSaysWhy() async throws {
        let h = try Home(lemonade()) { _, _ in .json(500, #"{"error":{"message":"Not enough memory"}}"#) }
        let (_, c) = try await chat(h, "Qwen3.5-4B-GGUF")
        c.submit("Hello"); await c.wait()
        #expect(c.entries.last?.kind == .fault && c.entries.last?.text == "Lemonade could not start Qwen3.5-4B-GGUF. It said: Not enough memory." && h.server.chats.isEmpty)
        // A server that does not say what is loaded is left alone.
        h.put("/v1/health", nil)
        c.regenerate(); await c.wait()
        #expect(h.server.chats.count == 1 && c.entries.last?.kind == .text)
    }
    /// Ollama cuts the start off without a word, so it is asked first, and only when the text may be too long.
    @Test func aChatThatMayNotFitInOllamaIsAskedAboutFirst() async throws {
        let no = try #require(JSON.parse(served("ollama/error-too-long-asked.json"))?["body"]).encoded
        func ask(_ model: String, words: Int, _ reply: StandIn.Reply) async throws -> (String?, Home) {
            let h = try Home(ollama().merging(["/api/ps": #"{"models":[{"model":"\#(model)","context_length":4096}]}"#]) { $1 }) { _, _ in reply }
            let (_, c) = try await chat(h, model)
            c.submit(String(repeating: "word ", count: words)); await c.wait()
            return (c.entries.last?.kind == .fault ? c.entries.last?.text : nil, h)
        }
        let long = try await ask("qwen3:0.6b", words: 6_000, .json(400, no))
        #expect(long.0?.hasPrefix("This chat is too long for qwen3:0.6b.") == true && long.1.server.chats.isEmpty && long.1.asked.contains("POST /api/chat"))
        let sees = try await ask("qwen3.5:4b", words: 6_000, .json(400, no))
        #expect(sees.0 == nil && !sees.1.asked.contains("POST /api/chat"), "one that reads photos refuses by itself")
        let old = try await ask("qwen3:0.6b", words: 6_000, .json(404, "{}"))
        #expect(old.0 == nil && old.1.server.chats.count == 1, "no answer is no refusal")
        #expect(!OllamaChat.tight(ChatRequest(model: "m", messages: [Prompt.message(.user, "Short")], session: "s", maxOut: nil), 4_096))
        let call = try #require(JSON.parse(#"{"role":"assistant","content":null,"tool_calls":[{"id":"a"}]}"#))
        let (path, body) = HomeReader.fits(ChatRequest(model: "m", messages: [Prompt.message(.user, "Hi"), call], session: "s", maxOut: nil))
        #expect(path == "/api/chat" && body["truncate"] == .bool(false) && body["messages"]?.items?.allSatisfy { $0["content"]?.text != nil } == true)
    }

    // MARK: Recorded answers

    @Test func recordedErrorsAreUnderstood() throws {
        func error(_ name: String) throws -> ServerError {
            let f = try #require(JSON.parse(served(name)))
            let body = try #require(f["body"])
            return f["in_stream"]?.flag == true ? .refused(body["error"]?["code"]?.count ?? 0, error: body["error"] ?? .null) : .refused(f["status"]?.count ?? 0, body: Data(body.encoded.utf8))
        }
        for n in ["lemonade/error-too-long", "lemonade/error-too-long-stream", "lmstudio/error-too-long", "lmstudio/error-too-long-stream", "ollama/error-too-long", "ollama/error-too-long-asked"] { #expect(try error("\(n).json").tooLong, "\(n)") }
        for n in ["lemonade", "llamacpp", "lmstudio", "ollama", "openrouter", "vllm"] { #expect(try PhotoRefusal.told(error("\(n)/error-photo.json")), "\(n)") }
        // The lines are those of the iPhone. The files hold the ones of Android, which shows the reason alone.
        let missing = "The server does not have this model, or cannot do this. Pick another model in Settings."
        for (n, line) in ["lemonade/error-not-a-chat-model": "The server did not take this request (400). It said: This model does not support chat completion. Only LLM models support this endpoint.",
                          "lemonade/error-unknown-model": missing, "ollama/error-unknown-model": missing, "mistral/error-field": "The server did not take this request (422). It said: Input should be a valid number.",
                          "openrouter/error-credit": "You are out of credit on this server."] { #expect(try error("\(n).json").message == line, "\(n)") }
    }
    @Test func recordedStreamsAreRead() throws {
        func events(_ name: String) throws -> [ChatEvent] {
            var s = ChatStream(), all: [ChatEvent] = []
            for line in try served(name).split(whereSeparator: \.isNewline) { all += try s.read(String(line)) }
            return try all + s.rest() + s.close()
        }
        for (at, name) in [("lemonade", "get_weather"), ("ollama", "battery"), ("lmstudio", "battery")] {
            let calls = try events("\(at)/chat-tools.sse").compactMap { if case .calls(let c) = $0 { c } else { nil } }.flatMap(\.self)
            #expect(calls.count == 1 && calls[0].name == name && calls[0].arguments == (at == "lemonade" ? #"{"place":"Bern"}"# : "{}") && !calls[0].id.isEmpty, "\(at)")
            let words = try events("\(at)/chat-photo.sse").reduce(into: "") { $0.collect($1) }
            #expect(words.contains("red circle"), "\(at)")
        }
    }
}

struct HomeServerTests {
    private let listed = Checked.listed(ModelList(models: [ServerModel(id: "m")]))
    private func find(_ raw: String, _ at: [String: Checked], key: String = "") async -> (HomeServer.Found?, [String]) {
        let asked = Asked()
        let f = await HomeServer.find(raw, key: key, look: { s in await asked.add(s); return at[s.url] ?? .noAnswer }, program: { _ in nil })
        return (f, await asked.urls)
    }
    private actor Asked { var urls: [String] = [], keyed: [String] = []; func add(_ s: Server) { urls.append(s.url); if !s.key.isEmpty { keyed.append(s.url) } } }
    private let home = "http://192.168.1.20"

    @Test func lemonadeComesBeforeTheOthersWhenBothAnswer() async {
        let (f, _) = await find("192.168.1.20", ["\(home):11434": listed, "\(home):13305": listed])
        #expect(f?.url == "\(home):13305" && f?.others == ["\(home):11434"])
    }
    @Test func onlyTheTypedComputerIsAsked() async {
        let (f, asked) = await find("studio.local", [:])
        #expect(f?.found == .noAnswer && asked.count == HomeServer.ports.count + 2 && asked.allSatisfy { $0.contains("://studio.local") })
        #expect(await HomeServer.find(" ", key: "") == nil)
    }
    @Test func aTypedPortIsTheOnlyOneAndHttpGoesFirst() {
        #expect(HomeServer.candidates("192.168.1.20:9000") == ["\(home):9000", "https://192.168.1.20:9000"] && HomeServer.candidates("\(home):9000/v1") == ["\(home):9000"])
        #expect(!HomeServer.hasPort("[fd00::1]") && HomeServer.hasPort("[fd00::1]:8080") && HomeServer.candidates("[fd00::1]").contains("http://[fd00::1]:13305"))
        for p in ["localhost", "127.0.0.1:11434", "http://0.0.0.0:8080", "[::1]"] { #expect(HomeServer.isPhone(p), "\(p)") }
        #expect(!HomeServer.isPhone("192.168.1.20"))
    }
    @Test func aRouterPageOnAUsualPortIsNoServer() async {
        #expect(await find("192.168.1.1", ["http://192.168.1.1:8080": .noList]).0?.found == .notAServer)
        #expect(await find("192.168.1.1:8080", ["http://192.168.1.1:8080": .noList]).0?.found == .noList, "a typed port is meant")
    }
    @Test func aComputerThatIsOnButKeepsTheIPhoneOutIsNotSilent() async {
        let shut = Dictionary(uniqueKeysWithValues: HomeServer.ports.map { ("\(home):\($0)", Checked.shut) })
        #expect(await find("192.168.1.20", shut).0?.found == .shut)
        #expect(await find("192.168.1.20", shut.merging([home: .notAServer]) { $1 }).0?.found == .shut, "a router page on port 80 says nothing about the program")
        #expect(await find("192.168.1.20:9000", ["\(home):9000": .notAServer, "https://192.168.1.20:9000": .shut]).0?.found == .notAServer, "a typed port names the program")
    }
    @Test func onlyTheChosenServerSeesTheKey() async {
        let asked = Asked()
        let f = await HomeServer.find("192.168.1.20", key: "secret", look: { [listed] s in
            await asked.add(s)
            return !s.url.hasSuffix(":13305") ? .notAServer : s.key == "secret" ? listed : .needsKey
        }, program: { _ in nil })
        #expect(f?.found == listed && f?.url == "\(home):13305")
        #expect(await asked.keyed == ["\(home):13305"])
    }
    @Test func portsThatStaySilentDoNotHoldUpAnAnswer() async {
        let meet = Rendezvous(), stuck = Stuck(), start = ContinuousClock.now
        defer { stuck.free() }
        let f = await HomeServer.find("192.168.1.20", key: "", look: { [listed] s in
            if s.url.hasSuffix(":13305") || s.url.hasSuffix(":11434") {
                await meet.meet()
                if s.url.hasSuffix(":11434") { return listed }
            }
            await stuck.here()
            return .noAnswer
        }, program: { _ in nil })
        #expect(f?.found == listed && f?.url == "http://192.168.1.20:11434" && ContinuousClock.now - start < .seconds(5), "the silent ports still hang")
    }

    // MARK: Words

    @Test func eachFailureHasItsOwnCure() throws {
        let at = "http://192.168.1.20:13305", all = [Checked.shut, .noAnswer, .notAServer, .needsKey, .empty].compactMap { HomeWords.card($0, at) }
        #expect(Set(all.map(\.title)).count == 5 && all.allSatisfy { !$0.line.isEmpty })
        for c in [Checked.shut, .noAnswer, .notAServer] { #expect(HomeWords.card(c, "localhost")?.title == "That address means this iPhone") }
        #expect(HomeWords.card(.empty, at, .lemonade)?.title == "Lemonade has no models yet")
        let draws = Checked.listed(ModelList(models: [ServerModel(id: "d", kind: "image_generation")], program: .lemonade))
        #expect(HomeWords.card(draws, at, .lemonade)?.title == "Found Lemonade, but no model to chat with" && HomeWords.card(listed, at, .lemonade)?.title == "Found Lemonade at 192.168.1.20:13305")
        #expect(HomeWords.card(listed, at, .lemonade, phoneSpeaks: true, ear: .hear, system: false)?.line == "Lists: chat.\nSpeech: this phone listens and speaks.\nDoes not list: images.")
    }
    @Test func aSmallWindowIsToldOnlyWhenItIsReal() {
        func tight(_ window: Int, _ loaded: Bool?, _ p: HomeProgram? = .ollama) -> HomeWords.Tight? { HomeWords.tight(ModelList(models: [ServerModel(id: "m", window: window, loaded: loaded)], program: p), "m") }
        #expect(tight(4_096, true)?.window == 4_096 && tight(16_384, true) != nil && tight(32_768, true) == nil)
        #expect(tight(4_096, false) == nil && tight(0, true) == nil && tight(4_096, true, nil) == nil)
        let words = HomeProgram.allCases.map { HomeWords.room(.init(program: $0, model: "m", window: 4_096)) }
        #expect(words.allSatisfy { $0.contains("2,700 words") } && Set(words).count == 3 && words[0].hasSuffix("lemonade load m --ctx-size 32768 --save-options"))
    }
}
