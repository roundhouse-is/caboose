import Foundation
import Testing
@testable import Caboose

/// The `ask` hand-off from end to end, without sound: a realtime model that takes no tools calls `ask`, the chat model answers it with the
/// chat's tools and approvals, and the realtime stand-in gets the answer back as the output of its call.
@MainActor @Suite(.serialized) struct RealtimeAskTests {
    /// The chat model takes tools, the realtime one states that it does not, so its one tool is `ask`.
    private static let models = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["max_tokens","tools"],"architecture":{"input_modalities":["text","image"]},"roundhouse":{"kind":"alias"}},{"id":"talk-2b","name":"Talk 2B","owned_by":"roundhouse","modality":"text","context_length":32768,"roundhouse":{"caps":{"tools":false,"audio_in":true,"audio_out":true,"realtime":true,"vision":false}}}]}"#

    /// The voice model talks and the chat model acts: one that takes tools gets `ask` alone too.
    @Test func aModelThatTakesToolsGetsOnlyAsk() async throws {
        let models = Self.models.replacingOccurrences(of: #""tools":false"#, with: #""tools":true"#)
        let server = try StandIn(models: models)
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(models.utf8), url: server.url), chatModel: "auto")
        let m = try #require(a.list?.models.first { $0.id == "talk-2b" })
        #expect(m.tools == true)
        let setup = try #require(await ChatModel(a).realtimeSetup(m))
        #expect(setup.config.tools == [Realtime.askTool])
    }

    @Test func theWordsOfTheChatCarryTheirDay() async throws {
        let server = try StandIn(.words("I will remind you."), models: Self.models)
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(Self.models.utf8), url: server.url), chatModel: "auto")
        let c = ChatModel(a), m = try #require(a.list?.models.first { $0.id == "talk-2b" })
        c.submit("Call Alex tomorrow."); await c.wait()
        let asked = try #require(c.entries.first { $0.role == .user })
        asked.created = asked.created - 3 * 86_400
        let setup = try #require(await c.realtimeSetup(m))
        #expect(setup.config.history.map(\.text) == [Prompt.saidOn(asked.created) + "Call Alex tomorrow.", "I will remind you."])
    }

    @Test func theSessionInstructionsSayThePersonIsSpoken() async throws {
        let server = try StandIn(models: Self.models)
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(Self.models.utf8), url: server.url), chatModel: "auto")
        let m = try #require(a.list?.models.first { $0.id == "talk-2b" })
        let setup = try #require(await ChatModel(a).realtimeSetup(m))
        #expect(setup.config.instructions == setup.system + "\n\n" + LiveText.instructions, "others get the whole prompt")
        #expect(!setup.system.contains(LiveText.instructions))
        #expect(RealtimeTalk(setup.config).update["session"]?["instructions"]?.text == setup.config.instructions)
    }

    /// Only a server that hears no turns, such as llama.cpp, gets fewer words, and never without those about what was done and what is kept.
    @Test func theVoiceModelIsNotToldOfToolsItLacksWhereItHearsNoTurns() throws {
        let words = try #require(try vectors("live")["untold"])
        func all(_ k: String) -> [String] { (words[k]?.items ?? []).compactMap(\.text) }
        #expect(!all("gone").isEmpty && !all("kept").isEmpty)
        let opened = ["created", "updated"].compactMap { JSON.parse(#"{"type":"session.\#($0)","session":{"audio":{"input":{"turn_detection":null},"output":{"format":{"type":"audio/pcm","rate":24000}}}}}"#) }
        for tier in [Budget.Tier.full, .minimal] { for temporary in [false, true] {
            let system = Prompt.system(tier: tier, temporary: temporary, roundhouse: false, language: "English", instructions: "Call me Müller. 🙂", memories: [])
            var talk = RealtimeTalk(.init(instructions: LiveText.inSession(system), tools: [], history: []))
            #expect(talk.update["session"]?["instructions"]?.text == system + "\n\n" + LiveText.instructions, "others get the whole prompt")
            for e in opened { _ = talk.take(.server(e)) }
            #expect(talk.own)
            let told = try #require(talk.update["session"]?["instructions"]?.text)
            for w in all("gone") { #expect(!told.contains(w), "\(tier) \(temporary): \(w)") }
            for w in all("kept") + (temporary ? all("temporary") : []) + ["Call me Müller. 🙂"] { #expect(told.contains(w), "\(tier) \(temporary): \(w)") }
            #expect(!told.contains("  ") && !told.contains(" \n"), "no gaps")
        } }
    }

    /// A link that nothing gave is never in the store, not even for a moment. One that the chat model's answer named stays.
    @Test func anAnswerThatWasHeardIsJudgedBeforeItIsSaved() async throws {
        let server = try StandIn(models: Self.models)
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(Self.models.utf8), url: server.url), chatModel: "auto")
        let c = ChatModel(a), m = try #require(a.list?.models.first { $0.id == "talk-2b" }), setup = try #require(await c.realtimeSetup(m)), alma = "https://teehaus-nord.example/alma"
        let ask = RealtimeTalk.Call(id: "1", name: Realtime.ask, arguments: #"{"question":"Which teapot?"}"#, output: "This one: \(alma)")
        let asked = await c.realtimeKeep(.init(user: "Which teapot?", assistant: "[Alma](\(alma)) or [Fjord](https://a.example/fjord).", calls: [ask], cut: false), steps: [], setup)
        #expect(asked?.text == "Which teapot?" && c.entries.map(\.text) == ["Which teapot?", "[Alma](\(alma)) or Fjord."])
    }

    /// Two Talk anytime turns saved through realtimeKeep stay in the same chat.
    @Test func twoRealtimeTurnsStayInOneChat() async throws {
        let server = try StandIn(models: Self.models)
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(Self.models.utf8), url: server.url), chatModel: "auto")
        let c = ChatModel(a), m = try #require(a.list?.models.first { $0.id == "talk-2b" }), setup = try #require(await c.realtimeSetup(m))
        let first = await c.realtimeKeep(.init(user: "Set a timer for nine minutes", assistant: "Sure.", calls: [], cut: false), steps: [], setup)
        let id = c.chat?.id
        let second = await c.realtimeKeep(.init(user: "and label it pasta.", assistant: "Done.", calls: [], cut: false), steps: [], setup)
        #expect(id != nil && c.chat?.id == id)
        #expect(first != nil && second != nil && c.entries.map(\.text) == ["Set a timer for nine minutes", "Sure.", "and label it pasta.", "Done."])
    }

    @Test(.timeLimit(.minutes(1))) func askRunsTheChatModelWithItsToolsAndApprovals() async throws {
        let question = "Remember that I like tea.", said = "Please remember, I like tea."
        let server = try StandIn(.call("memory_save", #"{"text":"Likes tea"}"#), .words("Saved: you like tea."), models: Self.models)
        let talks = RealtimeStandIn(.init(heard: said, call: (Realtime.ask, #"{"question":"\#(question)"}"#), answer: "I will remember that.", seconds: 0.2))
        server.realtime = talks
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(Self.models.utf8), url: server.url), chatModel: "auto")
        a.settings.levels["memory_save"] = .ask
        let c = ChatModel(a)
        let m = try #require(a.list?.models.first { $0.id == "talk-2b" })
        let setup = try #require(await c.realtimeSetup(m))
        #expect(setup.config.tools == [Realtime.askTool])

        // The session as RealtimeVoice runs it, with no player: what comes is heard at once.
        let session = Task { @MainActor () throws -> RealtimeTalk.Turn? in
            let socket = RealtimeSocket(setup.url, key: setup.key)
            defer { socket.close() }
            var talk = RealtimeTalk(setup.config), steps: [Step] = [], speaks = false, saved: RealtimeTalk.Turn?
            func apply(_ all: [RealtimeTalk.Effect]) async throws {
                for out in all {
                    switch out {
                    case .send(let j): try await socket.send(j)
                    case .ready: speaks = true
                    case .tail: try await apply(talk.take(.tail(Realtime.tail())))
                    case .calls(let calls):
                        var results: [(id: String, output: String)] = []
                        for call in calls { results.append((call.id, await c.realtimeRun(call, setup, &steps, heard: talk.heard))) }
                        try await apply(talk.take(.results(results)))
                    case .turn(let t): saved = t
                    case .failed(let why): Issue.record("the session failed: \(why)")
                    default: break
                    }
                }
            }
            for try await e in socket.open() {
                try await apply(talk.take(.server(e)))
                if speaks { speaks = false; for _ in 0..<13 { try await socket.send(Realtime.append(Data(count: Realtime.part))) } }
                if e["type"]?.text == "response.done" { try await apply(talk.take(.playedAll)) }
                if saved != nil { break }
            }
            return saved
        }

        // The chat model's call asks first, as in the chat.
        try await until(within: .seconds(30)) { c.approval != nil }
        #expect(c.approval?.step.tool == "memory_save")
        c.resolve(.once)
        let turn = try #require(try await session.value)

        // The chat model was sent the question with the chat's tools and the spoken-reply tail, and then what its tool said.
        let chats = server.chats.map(\.body)
        #expect(chats.count == 2)
        let body = try #require(chats.first), first = try #require(JSON.parse(body))
        #expect(first["messages"]?.items?.last?["content"]?.text?.hasPrefix(LiveText.asked(question, said)) == true, "their own words first")
        #expect(first["messages"]?.items?.last?["content"]?.text?.contains(LiveText.tail) == true)
        #expect(first["messages"]?.items?.first?["content"]?.text?.contains(LiveText.tail) == false)
        let tools = first["tools"]?.items?.compactMap { $0["function"]?["name"]?.text } ?? []
        #expect(tools.contains("memory_save") && !tools.contains(Realtime.ask))
        #expect(chats.last?.contains(#""role":"tool""#) == true && a.memories.all.map(\.text) == ["Likes tea"])

        // The realtime model got the answer as the output of its own call, and then answered.
        let call = try #require(turn.calls.first)
        #expect(turn.calls.count == 1 && call.name == Realtime.ask && call.output?.hasPrefix("Saved: you like tea.\n") == true && turn.assistant == "I will remember that.")
        let outputs = talks.created.compactMap { JSON.parse($0)?["item"] }.filter { $0["type"]?.text == "function_call_output" }
        #expect(outputs.count == 1 && outputs.first?["call_id"]?.text == call.id && outputs.first?["output"]?.text == call.output)
        let e = talks.events, asked = try #require(e.lastIndex(of: "response.create"))
        #expect(e[asked - 1] == "conversation.item.create")
        let sent = try #require(talks.sessions.first.flatMap(JSON.parse))
        #expect(talks.sessions.count == 1 && sent["session"]?["tools"]?.items?.compactMap { $0["name"]?.text } == [Realtime.ask])
    }

    /// What was set is the answer already, so it does not stand below it once more.
    @Test func whatIsTheAnswerAlreadyIsNotSaidTwice() {
        let step = Step(id: "1", tool: "reminder_add", arguments: "{}", state: .done, result: "Reminder set for Sunday, 10:00: Call the dentist")
        #expect(ChatModel.withDone(step.result, [step]) == step.result && ChatModel.withDone("It is set.", [step]) == "It is set.\n" + step.result, "said once")
        #expect(ChatModel.aloud(ChatModel.withDone("It is set.", [step]), [step]) == "It is set." && ChatModel.aloud(step.result, [step]) == step.result, "the app says it without the line for the voice model")
        #expect(ChatModel.aloud("Error: It did not work.", []) == "It did not work.")
    }

    private static let judged = models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)

    /// What Live lets the model read when it opens is the front of
    /// its first question, so that both read the same.
    @Test func aSpokenTurnBeginsWithWhatWasReadWhenLiveOpened() async throws {
        let server = try StandIn(.words("."), .words("It is Tuesday."), .words("It is Tuesday."), models: Self.judged)
        server.on("/v1/systemone") { _ in .json(200, #"{"answers":{"needs_tools":{"noul":0.9}}}"#) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(Self.judged.utf8), url: server.url), chatModel: "auto")
        a.warm.metered = { true } // It reads ahead on mobile data too.
        let c = ChatModel(a), m = try #require(a.list?.models.first { $0.id == "talk-2b" }), setup = try #require(await c.realtimeSetup(m))
        c.warmLive(); await a.warm.settled()
        _ = await c.realtimeAsk("What day is it?", title: "What day is it?", system: setup.system)
        let sent = try server.chats.map { try #require(JSON.parse($0.body)) }
        #expect(sent.count == 2 && sent[0]["max_tokens"]?.double == 1)
        #expect(sent[0]["messages"]?.items?.first == sent[1]["messages"]?.items?.first && sent[0]["tools"] == sent[1]["tools"])
        #expect(sent[1]["tools"]?.items?.isEmpty == false)
    }

    @Test func liveSaysThatTheChatModelIsStillLoaded() async throws {
        let models = Self.models.replacingOccurrences(of: #""roundhouse":{"kind":"alias"}"#, with: #""roundhouse":{"kind":"alias","state":"loading"}"#)
        #expect(RealtimeProbeRules.loads(models, "auto") && !RealtimeProbeRules.loads(Self.models, "auto"))
        let server = try StandIn(.words("It is Tuesday."), models: models)
        server.hold("/v1/chat/completions")
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(models.utf8), url: server.url), chatModel: "auto")
        let c = ChatModel(a)
        let asked = Task { await c.realtimeAsk("What day is it?", title: "What day is it?", system: "You are Caboose.") }
        try await until(within: .seconds(20)) { c.waitsFor == LiveText.loadsChat }
        server.release("/v1/chat/completions")
        let words = await asked.value?.words
        #expect(words?.contains("Tuesday") == true && c.waitsFor == nil)
    }
}
