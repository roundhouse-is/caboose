import Foundation
import os
import Testing
@testable import Caboose

/// Guards against unasked change-making tool calls (for example calling `calendar_add` on "Hi"), with shared `ask-check.json` vectors.
@MainActor struct AskCheckTests {
    private nonisolated static let withDecider = StandIn.models.replacingOccurrences(
        of: #""data":["#,
        with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#
    )

    private func deciderChat(_ s: StandIn) throws -> (AppModel, ChatModel) {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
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

    /// Red while a call on a mere "Hi" was sent back for its time, so a greeting was answered with "At what time?".
    @Test func onlyAnAskedEventIsAskedForItsTime() async throws {
        for v in try #require(try vectors("ask-check")["untimed"]?.items) {
            let name = v["name"]?.text ?? "", p = try #require(v["asked"]?.double)
            let s = try StandIn(.call("calendar_add", #"{"title":"\#(v["title"]?.text ?? "")","start":"\#(monday)T00:00"}"#), .words("Hello."), models: Self.withDecider)
            asked(s, p)
            let (_, c) = try deciderChat(s)
            c.submit(v["message"]?.text ?? "")
            await c.wait()
            #expect(c.approval == nil, "\(name)")
            #expect(s.chats.count == 2, "\(name)")
            #expect(s.chats.last?.body.contains(v["told"]?.text == "skip" ? AskCheck.skipResult : EventDay.noTime) == true, "\(name)")
        }
    }

    /// The Monday to come, as the day in the words is held against the day of the run.
    private var monday: String { let today = Day(.now, .current); return today.plus(days: 8 - today.weekday).iso }

    private func asked(_ s: StandIn, _ p: Double) {
        s.on("/v1/systemone") { r in
            let name = r.body.contains(#""asked""#) ? "asked" : "needs_tools"
            return .json(200, #"{"answers":{"\#(name)":{"noul":\#(p)},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0}}}"#)
        }
    }

    /// Also for a day that is over: people write down what was.
    @Test(arguments: [false, true]) func askedCalendarCallStillShowsApproval(over: Bool) async throws {
        let day = over ? Day(.now, .current).plus(days: -7).iso : monday
        let s = try StandIn(.call("calendar_add", #"{"title":"Dentist","start":"\#(day)T09:00"}"#), .words("Left off."), models: Self.withDecider)
        asked(s, 0.92)
        let (_, c) = try deciderChat(s)
        c.submit(over ? "Write down that I was at the dentist a week ago at 9" : "Add dentist Monday at 9")
        try await until { c.approval != nil }
        #expect(s.requests.contains { $0.path == "/v1/systemone" && $0.body.contains(#""asked""#) })
        #expect(c.approval?.step.tool == "calendar_add")
        c.resolve(.no)
        await c.wait()
    }

    @Test func followUpYesIncludesPreviousAssistantTurn() async throws {
        let s = try StandIn(
            .words("Should I add that to your calendar?"),
            .call("calendar_add", #"{"title":"Dentist","start":"\#(monday)T09:00"}"#),
            .words("Skipped."),
            models: Self.withDecider
        )
        // The gift offer asks after the first answer.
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

    /// A chat model that calls tools unasked, so a message has only the tools that the decision model adds. `answer` is what that one says to
    /// each question about a message, in turn.
    private func gatedChat(_ answer: @escaping @Sendable (Int) -> StandIn.Reply) throws -> (StandIn, AppModel, ChatModel) {
        let s = try StandIn(.words("One."), .words("Two."), .words("Three."), models: Self.withDecider), asked = OSAllocatedUnfairLock(initialState: 0)
        s.on("/v1/systemone") { r in
            guard r.body.contains("needs_tools") else { return .json(200, #"{"answers":{"gift_idea":{"noul":0}}}"#) }
            return answer(asked.withLock { $0 += 1; return $0 })
        }
        let (a, c) = try deciderChat(s)
        a.recordCheck("auto", ModelCheck(version: ModelCheck.currentVersion, at: 1, tools: ModelCheck.yes, restraint: ModelCheck.no, json: true, photo: ModelCheck.yes), on: a.settings.of(.chat))
        return (s, a, c)
    }
    private nonisolated static let adds = StandIn.Reply.json(200, #"{"answers":{"needs_tools":{"noul":0.95},"tool:calendar_add":{"noul":0.92},"search":{"noul":0}}}"#)
    private func sensed(_ s: StandIn) -> Int { s.requests.filter { $0.path == "/v1/systemone" && $0.body.contains("needs_tools") }.count }
    private func hasCalendar(_ s: StandIn, _ n: Int) throws -> Bool { try #require(s.chats.count > n ? s.chats[n] : nil).body.contains(#""name":"calendar_add""#) }

    /// Red while one such answer took the decision model as missing until the app started again.
    @Test(arguments: ["Bad gateway", #"{"answers":{}}"#, #"{"answers":{"needs_tools":{"noul":"yes"}}}"#]) func anAnswerThatCannotBeReadCostsOnlyItsOwnQuestion(_ body: String) async throws {
        let (s, _, c) = try gatedChat { $0 == 1 ? .json(200, body) : Self.adds }
        c.submit("Add dentist tomorrow"); await c.wait()
        c.submit("Add dentist on Friday"); await c.wait()
        #expect(sensed(s) == 2)
        #expect(try hasCalendar(s, 1))
    }
    /// The gift offer asks in the background after an answer, and this server says nothing to it that can be read.
    @Test func aQuestionInTheBackgroundWithoutAnAnswerCostsNoTools() async throws {
        let s = try StandIn(.words("Hello!"), .words("Adding it."), models: Self.withDecider)
        s.on("/v1/systemone") { r in
            if r.body.contains("gift_idea") { return .json(200, #"{"answers":{"search":{"noul":0}}}"#) }
            return r.body.contains("Add dentist") ? Self.adds : .json(200, #"{"answers":{"needs_tools":{"noul":0.02},"greeting":{"noul":1}}}"#)
        }
        let (a, c) = try deciderChat(s)
        a.recordCheck("auto", ModelCheck(version: ModelCheck.currentVersion, at: 1, tools: ModelCheck.yes, restraint: ModelCheck.no, json: true, photo: ModelCheck.yes), on: a.settings.of(.chat))
        c.submit("Hi"); await c.wait()
        try await until { s.requests.contains { $0.body.contains("gift_idea") } }
        // One question at a time, so the one before has its answer when this one has.
        _ = await a.decide([Question(name: "greeting", words: "Is it a greeting?")], .obj(("message", .string("Hi"))), seconds: 5)
        c.submit("Add dentist tomorrow"); await c.wait()
        #expect(try hasCalendar(s, 1))
    }
    @Test(arguments: [404, 405, 501]) func aServerWithoutTheAPIIsAskedAgainAfterTenMinutes(_ code: Int) async throws {
        let (s, a, c) = try gatedChat { $0 == 1 ? .json(code, "{}") : Self.adds }
        var now = Date(timeIntervalSince1970: 1_000); a.decideClock = { now }
        c.submit("Add dentist tomorrow"); await c.wait()
        now += 599
        c.submit("Add dentist on Friday"); await c.wait()
        #expect(sensed(s) == 1, "not asked while it rests")
        now += 1
        c.submit("Add dentist on Monday"); await c.wait()
        #expect(sensed(s) == 2)
        #expect(try hasCalendar(s, 2))
    }
    @Test func aNewListOfModelsAsksTheDecisionModelAgain() async throws {
        let (s, a, c) = try gatedChat { $0 == 1 ? .json(404, "{}") : Self.adds }
        c.submit("Add dentist tomorrow"); await c.wait()
        await a.refresh()
        c.submit("Add dentist on Friday"); await c.wait()
        #expect(sensed(s) == 2)
        #expect(try hasCalendar(s, 1))
    }
    /// The first message waits for its three seconds and goes out. The next one is asked about.
    @Test func aLateAnswerCostsOnlyItsOwnQuestion() async throws {
        let (s, _, c) = try gatedChat { _ in Self.adds }
        s.hold("/v1/systemone")
        c.submit("Add dentist tomorrow"); await c.wait()
        #expect(s.chats.count == 1)
        s.release("/v1/systemone")
        c.submit("Add dentist on Friday"); await c.wait()
        #expect(try hasCalendar(s, 1))
    }

    /// The tools a request went out with, in the order of the block.
    private func names(_ s: StandIn, _ n: Int) throws -> [String] {
        let body = try #require(s.chats.count > n ? s.chats[n] : nil).body
        return (JSON.parse(body)?["tools"]?.items ?? []).compactMap { $0["function"]?["name"]?.text }
    }
    /// Red while a message without a decision went out with no tools: unreadable, no such API, and late.
    @Test(arguments: [200, 404, 0]) func aMessageWithoutADecisionGetsWhatChangesNothing(_ code: Int) async throws {
        let (s, _, c) = try gatedChat { $0 == 1 && code > 0 ? .json(code, "{}") : Self.adds }
        if code == 0 { s.hold("/v1/systemone") }
        c.submit("Who leads the race?"); await c.wait()
        if code == 0 { s.release("/v1/systemone") }
        #expect(try Set(names(s, 0)) == Set(Sensor.undecided))
        c.submit("Add dentist tomorrow"); await c.wait()
        // The server without the API rests for ten minutes, and the chat keeps what it has.
        #expect(try Set(names(s, 1)) == Set(Sensor.undecided + (code == 404 ? [] : ["calendar_add"])))
    }

    /// Red while such an answer was the same as none in time, so no feature asked the chat model instead.
    @Test func anAnswerThatCannotBeReadIsNoSilence() async throws {
        let s = try StandIn(), ask = { (d: Server) in await d.decide([Question(name: "a", words: "Is it?")], .obj(("message", .string("m"))), model: "d", seconds: 5) }
        for (code, body, want) in [(200, "<html>", Scored.unread), (200, #"{"answers":{}}"#, .unread), (503, "{}", .silent), (404, "{}", .missing)] {
            s.on("/v1/systemone") { _ in .json(code, body) }
            #expect(await ask(Server(url: s.url, key: "")) == want, "\(code) \(body)")
        }
    }

    @Test func minimalAndFullPromptsSayGreetingNeedsNoTool() {
        let minimal = Prompt.system(tier: .minimal, temporary: false, roundhouse: false, language: "English", instructions: "", memories: [])
        let full = Prompt.system(tier: .full, temporary: false, roundhouse: false, language: "English", instructions: "", memories: [])
        #expect(minimal.contains("greeting"))
        #expect(full.contains("greeting"))
        #expect(full.contains("not to look around first"))
    }

    /// A server whose model thinks for `thought` tokens and then says `says`. The limit of the request counts for both, as it does with every server.
    private func thinker(_ thought: Int, _ says: String) throws -> StandIn {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            let most = JSON.parse(r.body)?["max_tokens"]?.count ?? 0
            let end = most > thought ? #"{"delta":{"content":"\#(says)"},"finish_reason":"stop"}"# : #"{"delta":{"content":""},"finish_reason":"length"}"#
            return .raw("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"We need answer one word: no\"}}]}\n\ndata: {\"choices\":[\(end)]}\n\ndata: [DONE]\n\n")
        }
        return s
    }
    private func read(_ s: StandIn) async throws -> String { try await Server(url: s.url, key: "").once("m", "Read the bill.", "A bill", session: "bill", maxOut: 1_500, intent: "interactive").text }

    @Test func aModelThatThinksFirstHasRoomForItsAnswer() async throws {
        let short = try thinker(600, "yes"), bill = try thinker(2_300, "payee: Lindenwerk")
        #expect(await Server(url: short.url, key: "").decideWord("m", question: "Is it a bill?", data: "Total 20 EUR", seconds: 5) == .yes)
        #expect(try await read(bill) == "payee: Lindenwerk")
        #expect([0, 8_192, 1_000_000].map { Budget.roomy(8, window: $0) } == [4_104, 1_032, 4_104])
        #expect([8_192, 16_384, 131_072].map { Budget.roomy(6_000, window: $0) } == [6_000, 8_048, 10_096], "the page of a paper still fits beside a long answer")
    }

    @Test func anAnswerThatEndedInTheThoughtsIsAFaultAndNotEmpty() async throws {
        let s = try thinker(90_000, "yes")
        #expect(await Server(url: s.url, key: "").decideWord("m", question: "Is it a bill?", data: "Total 20 EUR", seconds: 5) == nil)
        await #expect(throws: ServerError.unspoken) { _ = try await read(s) }
        let nothing = try StandIn(.tokens([]))
        #expect(try await read(nothing).isEmpty)
    }
}
