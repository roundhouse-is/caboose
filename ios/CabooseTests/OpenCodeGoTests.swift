import Foundation
import Testing
@testable import Caboose

/// OpenCode Go, against a stand-in that holds to what the service was seen to do: without `x-opencode-session` or with an agent that is no
/// app's own it answers 400 before it reads the key, free models answer 403 to other apps, and the usage page tells a key without Go.
struct OpenCodeGoTests {
    private let go = Service.of("opencode-go")!
    nonisolated private static let usage = #"{"rolling":{"status":"ok","percent":3},"weekly":{"status":"ok","percent":1},"monthly":{"status":"ok","percent":1}}"#
    nonisolated private static let words = StandIn.Reply.words("OK")

    /// The gate of the stand-in, then `answer`.
    nonisolated private static func gated(_ r: StandIn.Request, key: String = "go-key", _ answer: () -> StandIn.Reply) -> StandIn.Reply {
        let agent = r.headers["user-agent"] ?? ""
        if (r.headers["x-opencode-session"] ?? "").isEmpty || agent.isEmpty || agent.contains("CFNetwork") { return .json(400, #"{"type":"error","error":{"type":"BadRequest","message":"Missing session"}}"#) }
        if r.headers["authorization"] != "Bearer \(key)" { return .json(401, #"{"type":"error","error":{"type":"AuthError","message":"Invalid key"}}"#) }
        return answer()
    }
    private func standIn(usage: StandIn.Reply = .json(200, usage), chat: @escaping @Sendable (StandIn.Request) -> StandIn.Reply = { _ in words }) throws -> StandIn {
        let s = try StandIn(), list = try served("opencode-go/models.json")
        s.on("/opencode-go/v1/models") { r in Self.gated(r) { .json(200, list) } }
        s.on("/opencode-go/v1/usage") { r in Self.gated(r) { usage } }
        s.on("/opencode-go/openai/v1/chat/completions") { r in Self.gated(r) { chat(r) } }
        s.on("/opencode-go/openai/v1/responses") { r in Self.gated(r) { chat(r) } }
        return s
    }
    private func list(_ url: String) throws -> ModelList { try #require(ModelList.parse(Data(served("opencode-go/models.json").utf8), url: url)) }
    private func chat(_ server: Server, _ model: String, session: String, tools: [JSON] = [], messages: [JSON] = []) async throws -> String {
        var said = ""
        for try await e in server.chat(ChatRequest(model: model, messages: messages, tools: tools, session: session, maxOut: nil)) { if case .text(let t) = e { said += t } }
        return said
    }

    @Test func aKeyIsCheckedOnTheUsagePageAndTheListComesWithEverything() async throws {
        let s = try standIn()
        let found = await Service.$base.withValue(s.url) { await Server(url: go.api, key: "go-key").look() }
        guard case .listed(let l) = found else { Issue.record("\(found)"); return }
        #expect(s.paths == ["/opencode-go/v1/models", "/opencode-go/v1/usage"])
        #expect(l.models(for: .chat).count == 23)
        #expect(Job.kinds.filter { !l.models(for: $0).isEmpty } == [.chat], "pictures and voice have no model there")
    }

    @Test func aKeyWithoutGoAndABadKeyAreToldApart() async throws {
        let s = try standIn(usage: .json(403, #"{"type":"error","error":{"type":"EntitlementError","message":"OpenCode Go subscription required."}}"#))
        await Service.$base.withValue(s.url) {
            #expect(await Server(url: go.api, key: "go-key").look() == .noPlan)
            #expect(await Server(url: go.api, key: "oc_console").look() == .refused)
            #expect(await Server(url: go.api, key: "").look() == .needsKey)
        }
        let away = try standIn(usage: .json(403, #"{"error":{"message":"Not from this network."}}"#))
        await Service.$base.withValue(away.url) { #expect(await Server(url: go.api, key: "go-key").look() == .notAllowed(" It said: Not from this network."), "the place is no lack of a plan") }
    }

    @Test func everyRequestOfAChatCarriesItsSessionAndOurName() async throws {
        let s = try standIn()
        try await Service.$base.withValue(s.url) {
            let server = Server(url: go.api, key: "go-key", list: try list(go.api))
            for session in ["chat-41", "chat-41", "chat-42"] { #expect(try await chat(server, "deepseek-v4.1-flash", session: session) == "OK") }
        }
        let sent = s.requests
        #expect(sent.map { $0.headers["x-opencode-session"] } == ["chat-41", "chat-41", "chat-42"])
        #expect(sent.allSatisfy { $0.path == "/opencode-go/openai/v1/chat/completions" && ($0.headers["user-agent"] ?? "").contains(/^Caboose\/[^ ]+ \(iPhone app; https:\/\/caboose\.roundhouse\.is\/\)$/) })
        #expect(!sent[0].body.contains("chat-41"), "the session stays out of the prompt")
    }

    @Test func anotherServerGetsNoSessionOfOpenCode() async throws {
        let s = try StandIn()
        _ = try await chat(Server(url: s.url, key: ""), "auto", session: "chat-41")
        let r = try #require(s.chats.first)
        #expect(r.headers["x-opencode-session"] == nil && (r.headers["user-agent"] ?? "").hasPrefix("Caboose/"))
    }

    @Test func aFreeModelThatIsRefusedIsClosedAndSaysWhy() async throws {
        let s = try standIn { r in r.body.contains("iceman") ? .json(403, #"{"type":"error","error":{"type":"ModelError","message":"Free models are only available in OpenCode."}}"#) : Self.words }
        try await Service.$base.withValue(s.url) {
            let server = Server(url: go.api, key: "go-key", list: try list(go.api))
            do { _ = try await chat(server, "iceman-contributor-free", session: "c"); Issue.record("no fault") } catch let e as ServerError {
                #expect(e.service == .closed && e.message == "OpenCode Go lets only its own app use this model. Choose another chat model in Settings. Your message is kept.")
            }
            #expect(try await chat(server, "deepseek-v4.1-flash", session: "c") == "OK", "the key is not blamed")
        }
        let states = ServerStates(UserDefaults(suiteName: UUID().uuidString)!, [go.api])
        var l = try list(go.api)
        #expect(l.models(for: .chat).contains { $0.id == "iceman-contributor-free" })
        l.closedUntil = ["iceman-contributor-free": .now + 86_400]
        states.set(go.api, list: l)
        states.set(go.api, list: try list(go.api))
        #expect(states[go.api].list?.models(for: .chat).contains { $0.id == "iceman-contributor-free" } == false, "a new list keeps it closed")
    }

    @Test func aModelServedOnlyInResponsesIsAskedThere() async throws {
        let s = try standIn { _ in StandIn.Reply(pieces: [
            StandIn.Reply.event(#"{"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":"Hi"}"#),
            StandIn.Reply.event(#"{"type":"response.completed","response":{"model":"gpt-6-luna","usage":{"input_tokens":5,"output_tokens":1}}}"#)]) }
        let tools: [JSON] = [.obj(("type", .string("function")), ("function", .obj(("name", .string("web_search")), ("parameters", .obj(("type", .string("object")))))))]
        let messages: [JSON] = [.obj(("role", .string("system")), ("content", .string("Be brief."))), .obj(("role", .string("user")), ("content", .string("Hello")))]
        try await Service.$base.withValue(s.url) {
            let server = Server(url: go.api, key: "go-key", list: try list(go.api))
            #expect(try await chat(server, "gpt-6-luna", session: "chat-7", tools: tools, messages: messages) == "Hi")
        }
        let r = try #require(s.requests.first), body = try #require(JSON.parse(r.body))
        #expect(r.path == "/opencode-go/openai/v1/responses" && r.headers["x-opencode-session"] == "chat-7")
        #expect(body["instructions"]?.text == "Be brief.")
        #expect(body["tools"]?.items?.first?["type"]?.text == "function", "one by one, not in a group of ChatGPT's")
    }

    @Test func aChatModelInAFormatCabooseDoesNotSpeakIsNotOffered() throws {
        let l = try list("http://x"), chat = l.models(for: .chat).map(\.id)
        for id in ["claude-haiku-5-5", "gemini-4-argon", "qwen3.8-max", "minimax-m3"] { #expect(!chat.contains(id), "\(id)") }
        for id in ["deepseek-v4.1-flash", "gpt-6-luna", "grok-4.7", "minimax-m4", "kimi-k3"] { #expect(chat.contains(id), "\(id)") }
        #expect(l.models.first { $0.id == "minimax-m4" }?.wires == [Wire.chat, Wire.messages])
    }
}

/// Lists in the shape of models.dev, as OpenCode sends it and as models.dev writes it. What a row does not say stays unknown.
struct ModelsDevShapeTests {
    private func row(_ json: String) throws -> ServerModel { try #require(ModelList.parse(Data(#"{"data":[\#(json)]}"#.utf8))?.models.first) }

    @Test func openCodeRowsSayToolsPhotosWindowFormatAndPrice() throws {
        let m = try row(#"{"id":"a","type":"chat","modalities":{"input":["text","image/png"],"output":["text"]},"capabilities":{"tools":{"supported":true}},"limit":{"context":1000000,"output":384000},"cost":{"text":{"input":{"price":0.15,"cache":{"read":0.003}},"output":{"price":0.6}}},"api":{"chat-completions":{"base_url":"x"}}}"#)
        #expect(m.kind == Job.chat.kind && m.tools == true && m.vision == true && m.window == 1_000_000)
        #expect(m.price == Price(input: 0.15, output: 0.6) && m.wires == [Wire.chat])
        let none = try row(#"{"id":"b","type":"chat","modalities":{"input":["text","video/mp4"]},"capabilities":{"tools":{"supported":false}},"cost":{"text":{"input":{"price":0}}},"api":{"responses":{}}}"#)
        #expect(none.tools == false && none.vision == false && none.price == Price(input: 0, output: nil) && Wire.onlyResponses(none.wires))
    }
    @Test func modelsDevRowsAreReadTheSameWay() throws {
        let m = try row(#"{"id":"c","tool_call":true,"modalities":{"input":["text","image"],"output":["text"]},"limit":{"context":200000,"output":8192},"cost":{"input":3,"output":15},"provider":{"npm":"@ai-sdk/anthropic"}}"#)
        #expect(m.tools == true && m.vision == true && m.window == 200_000 && m.price == Price(input: 3, output: 15))
        #expect(m.kind == "other", "served only in a format Caboose does not speak")
        #expect(try row(#"{"id":"d","modalities":{"input":["text"],"output":["text"]},"provider":{"npm":"@ai-sdk/openai-compatible"}}"#).kind == Job.chat.kind)
    }
    @Test func whatARowLeavesOutStaysUnknown() throws {
        let m = try row(#"{"id":"e","type":"chat"}"#)
        #expect(m.tools == nil && m.vision == nil && m.window == 0 && m.price == nil && m.wires == nil && m.kind == Job.chat.kind)
        #expect(try row(#"{"id":"f","provider":{"npm":"@ai-sdk/unknown"}}"#).wires == nil, "a package nobody knows says nothing")
        #expect(try row(#"{"id":"g","cost":{"output":1}}"#).price == nil, "a cost without a price for what is read")
    }
}

/// A server that somebody types: Caboose finds where its endpoints are, with `/v1` or right under the address.
struct FreeFormServerTests {
    nonisolated private static let list = #"{"data":[{"id":"glm","object":"model"}]}"#
    /// A server that answers only at `root`.
    private func server(_ root: String) throws -> StandIn {
        let s = try StandIn()
        s.on("/v1/models") { _ in .json(404, #"{"error":"Not found"}"#) }
        s.on("\(root)/models") { _ in .json(200, Self.list) }
        s.on("\(root)/chat/completions") { _ in .words("OK") }
        return s
    }
    private func lookAndChat(_ s: StandIn, at: String) async throws -> Checked {
        let c = await Server(url: at, key: "").look()
        if case .listed(let l) = c { for try await _ in Server(url: at, key: "", list: l).chat(ChatRequest(model: "glm", messages: [], session: "s", maxOut: nil)) {} }
        return c
    }

    @Test func aServerWithV1KeepsTheUsualPaths() async throws {
        let s = try server("/v1")
        guard case .listed(let l) = try await lookAndChat(s, at: s.url) else { Issue.record("no list"); return }
        #expect(l.bare == nil && s.paths.first == "/v1/models" && s.paths.last == "/v1/chat/completions" && !s.paths.contains("/models"))
    }
    @Test func aServerWithoutV1IsFoundAndKeptSo() async throws {
        let s = try server("/api/paas/v4")
        guard case .listed(let l) = try await lookAndChat(s, at: s.url + "/api/paas/v4") else { Issue.record("no list"); return }
        #expect(l.bare == true && Array(s.paths.prefix(2)) == ["/api/paas/v4/v1/models", "/api/paas/v4/models"] && s.paths.last == "/api/paas/v4/chat/completions")
    }
    @Test func anAddressWithNoServerSaysSo() async throws {
        let s = try server("/elsewhere")
        #expect(try await lookAndChat(s, at: s.url) == .noList)
        #expect(s.paths == ["/v1/models", "/models"], "it looked in both places")
    }
}
