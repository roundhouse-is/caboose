import Foundation
import Testing
@testable import Caboose

/// Guards against unasked change-making tool calls (for example calling `calendar_add` on "Hi"), with shared `ask-check.json` vectors.
@MainActor struct AskCheckTests {
    private nonisolated static let withDecider = StandIn.models.replacingOccurrences(
        of: #""data":["#,
        with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#
    )

    private func deciderChat(_ s: StandIn) throws -> (AppModel, ChatModel) {
        let a = AppModel(store: try .saved(at: .temporaryDirectory.appending(path: UUID().uuidString)), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.withDecider.utf8), url: s.url), chatModel: "auto")
        return (a, ChatModel(a))
    }

    private func llamaModels(ctx: Int) -> String {
        #"{"models":[{"name":"omni-2b","model":"omni-2b","capabilities":["completion","multimodal"]}],"object":"list","data":[{"id":"omni-2b","object":"model","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},"owned_by":"llamacpp","meta":{"n_ctx":\#(ctx)}}]}"#
    }

    @Test func sharedVectorsMatch() throws {
        let v = try vectors("ask-check")
        #expect(AskCheck.question.words == v["question"]?.text)
        #expect(AskCheck.skipResult == v["skipResult"]?.text)
        #expect(AskCheck.dropBelow == v["dropBelow"]?.double)
        for c in try #require(v["scores"]?.items) {
            let name = try #require(c["name"]?.text)
            let want = try #require(c["drop"]?.flag)
            let scored: Scored = if let p = c["p"]?.double {
                .of(.obj((AskCheck.name, .obj(("noul", .of(p))))))
            } else {
                .of(.obj())
            }
            #expect(AskCheck.drop(scored) == want, "\(name)")
        }
        #expect(!AskCheck.drop(.missing))
        #expect(!AskCheck.drop(.silent))
        for c in try #require(v["words"]?.items) {
            let name = try #require(c["name"]?.text)
            let want = try #require(c["drop"]?.flag)
            let word = c["word"]?.text.flatMap(DecideWord.init(rawValue:))
            #expect(AskCheck.drop(word) == want, "\(name)")
        }
        for c in try #require(v["states"]?.items) {
            let name = try #require(c["name"]?.text)
            let st = AskCheck.state(
                message: c["message"]?.text ?? "",
                previous: c["previous"]?.text ?? "",
                tool: c["tool"]?.text ?? "",
                summary: c["summary"]?.text ?? ""
            )
            #expect((st["previous"] != nil) == (c["hasPrevious"]?.flag ?? false), "\(name)")
            #expect(st["message"]?.text == c["message"]?.text, "\(name)")
            #expect(st["tool"]?.text == c["tool"]?.text, "\(name)")
            #expect(st["summary"]?.text == c["summary"]?.text, "\(name)")
        }
    }

    @Test func calendarCallOnGreetingIsDroppedWithDecisionModel() async throws {
        let s = try StandIn(
            .call("calendar_add", #"{"title":"Monday 21 Dec","start":"2026-12-21T00:00"}"#),
            .words("Hi there."),
            models: Self.withDecider
        )
        s.on("/v1/systemone") { r in
            if r.body.contains(#""asked""#) {
                return .json(200, #"{"answers":{"asked":{"noul":0.02},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0}}}"#)
            }
            return .json(200, #"{"answers":{"needs_tools":{"noul":0.02},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0}}}"#)
        }
        let (_, c) = try deciderChat(s)
        c.submit("Hi")
        await c.wait()
        #expect(c.approval == nil)
        #expect(c.entries.flatMap(\.steps).isEmpty)
        #expect(c.entries.last?.text == "Hi there.")
        #expect(s.chats.count == 2)
        #expect(s.chats[1].body.contains(AskCheck.skipResult))
    }

    @Test func askedCalendarCallStillShowsApproval() async throws {
        let s = try StandIn(
            .call("calendar_add", #"{"title":"Dentist","start":"2026-12-21T09:00"}"#),
            .words("Left off."),
            models: Self.withDecider
        )
        s.on("/v1/systemone") { r in
            if r.body.contains(#""asked""#) {
                return .json(200, #"{"answers":{"asked":{"noul":0.92},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0}}}"#)
            }
            return .json(200, #"{"answers":{"needs_tools":{"noul":0.92},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0}}}"#)
        }
        let (_, c) = try deciderChat(s)
        c.submit("Add dentist Monday at 9")
        try await until { c.approval != nil }
        #expect(s.requests.contains { $0.path == "/v1/systemone" && $0.body.contains(#""asked""#) })
        #expect(c.approval?.step.tool == "calendar_add")
        c.resolve(.no)
        await c.wait()
    }

    @Test func followUpYesIncludesPreviousAssistantTurn() async throws {
        let s = try StandIn(
            .words("Should I add that to your calendar?"),
            .call("calendar_add", #"{"title":"Dentist","start":"2026-12-21T09:00"}"#),
            .words("Skipped."),
            models: Self.withDecider
        )
        // The gift offer asks after the first answer; a decider that gave no answer to it would be taken as missing from then on.
        s.on("/v1/systemone") { r in
            if r.body.contains(#""asked""#) {
                return .json(200, #"{"answers":{"asked":{"noul":0.91},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0}}}"#)
            }
            return .json(200, #"{"answers":{"needs_tools":{"noul":0.1},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0},"gift_idea":{"noul":0}}}"#)
        }
        let (_, c) = try deciderChat(s)
        c.submit("Dentist is Monday at 9")
        await c.wait()
        c.submit("Yes")
        try await until { c.approval != nil }
        let askReq = try #require(s.requests.last { $0.path == "/v1/systemone" && $0.body.contains(#""asked""#) })
        #expect(askReq.body.contains("Should I add that to your calendar?"))
        #expect(c.approval?.step.tool == "calendar_add")
        c.resolve(.no)
        await c.wait()
    }

    @Test func freshLlamaServerDoesNotSendCalendarAddOnGreeting() async throws {
        for ctx in [8_192, 131_072] {
            let models = llamaModels(ctx: ctx)
            let s = try StandIn(.words("Hello!"), models: models)
            let a = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
            try a.connect(url: s.url, key: "", list: ModelList.parse(Data(models.utf8), url: s.url), chatModel: "omni-2b")
            let c = ChatModel(a)
            c.submit("Hi")
            await c.wait()
            let tools = JSON.parse(s.chats[0].body)?["tools"]?.encoded ?? ""
            #expect(!tools.contains(#""name":"calendar_add""#), "ctx \(ctx) should not send calendar_add while tools are unknown")
        }
    }

    @Test func unrestrainedModelWithoutDeciderDropsCalendarCallViaWordFallback() async throws {
        let models = llamaModels(ctx: 131_072)
        let s = try StandIn(models: models)
        s.on("/v1/systemone") { _ in .json(404, #"{"error":{"message":"not found"}}"#) }
        s.on("/v1/chat/completions") { r in
            if r.body.contains(#""tools""#) {
                if r.body.contains(AskCheck.skipResult) { return .words("Hi!") }
                return .call("calendar_add", #"{"title":"Monday 21 Dec","start":"2026-12-21T00:00"}"#)
            }
            return .words("no")
        }
        let cal = try #require(Tools.named("calendar_add"))
        var approvalShown = false
        var steps: [Step] = []
        var text = ""
        let server = Server(url: s.url, key: "")
        let agent = Agent(
            backend: server,
            model: "omni-2b",
            session: "test",
            budget: .of(window: 131_072),
            tools: [cal],
            question: "Hi",
            decide: { _, _, _ in .missing },
            checkAsked: { tool, summary in
                await AskCheck.allow(
                    message: "Hi",
                    previous: "",
                    tool: tool.label,
                    summary: summary,
                    unrestrained: true,
                    decide: { _, _, _ in .missing },
                    word: { q, data, secs in await server.decideWord("omni-2b", question: q, data: data, seconds: secs) }
                )
            },
            context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
            level: { _ in .ask },
            autoMode: { false },
            ask: { _ in approvalShown = true; return .no }
        )
        try await agent.run([Prompt.message(.user, "Hi")]) { e in
            switch e {
            case .text(let t): text += t
            case .steps(let st): steps = st
            default: break
            }
        }
        #expect(!approvalShown)
        #expect(steps.isEmpty)
        #expect(text == "Hi!")
    }

    @Test func unrestrainedModelWithDeciderStartsWithNoToolsUntilSensorAddsOne() async throws {
        let s = try StandIn(.words("Hello!"), .words("Adding it."), models: Self.withDecider)
        s.on("/v1/systemone") { r in
            if r.body.contains("Add dentist tomorrow") {
                return .json(200, #"{"answers":{"needs_tools":{"noul":0.95},"tool:calendar_add":{"noul":0.92},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0}}}"#)
            }
            return .json(200, #"{"answers":{"needs_tools":{"noul":0.02},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0}}}"#)
        }
        let (a, c) = try deciderChat(s)
        a.recordCheck(
            "auto",
            ModelCheck(version: ModelCheck.currentVersion, at: 1, tools: ModelCheck.yes, restraint: ModelCheck.no, json: true, photo: ModelCheck.yes),
            on: a.settings.of(.chat)
        )
        c.submit("Hi")
        await c.wait()
        #expect(JSON.parse(s.chats[0].body)?["tools"] == nil)
        c.submit("Add dentist tomorrow")
        await c.wait()
        let secondTools = JSON.parse(s.chats[1].body)?["tools"]?.encoded ?? ""
        #expect(secondTools.contains(#""name":"calendar_add""#))
    }

    @Test func minimalAndFullPromptsSayGreetingNeedsNoTool() {
        let minimal = Prompt.system(tier: .minimal, temporary: false, roundhouse: false, language: "English", instructions: "", memories: [], now: .now)
        let full = Prompt.system(tier: .full, temporary: false, roundhouse: false, language: "English", instructions: "", memories: [], now: .now)
        #expect(minimal.contains("greeting"))
        #expect(full.contains("greeting"))
        #expect(full.contains("not to look around first"))
    }
}
