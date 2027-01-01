import Foundation
import Testing
@testable import Caboose

/// The cases of SensorTest on Android that an iPhone has too, and what a chat is sent.
@MainActor struct SensorTests {
    private func said(_ p: [String: Double]) -> Scored { .of(.object(p.map { .init($0.key, .obj(("noul", .of($0.value)))) })) }
    private func tool(_ name: String, _ server: String = "X") -> Tool { Tool(name: name, label: name, icon: "", description: "Does \(name).", usual: .ask, parameters: [], schema: .obj(("type", .string("object"))), server: server) { _, _ in "" } }

    // MARK: The rules

    @Test func oneQuestionForEachToolAndOneForAll() {
        let q = Sensor.questions([("a__x", String(repeating: "w", count: 300)), ("b__y", "Short.")])
        #expect(q.map(\.name) == ["needs_tools", "tool:a__x", "tool:b__y"] && q[1].words.count < 260 && q[2].words == #"Is the tool "b__y" needed to answer this message? The tool: Short."#)
    }
    @Test func aToolIsAddedAtTheLimit() {
        #expect(Sensor.wanted(said(["needs_tools": 0.9, "tool:a": 0.8, "tool:b": 0.79]), ["a", "b"]) == ["a"])
        #expect(Sensor.wanted(said(["needs_tools": 0.05, "tool:a": 0.99]), ["a"]).isEmpty, "plain chat")
        #expect(Sensor.wanted(said(["tool:a": 0.9]), ["a", "b"]) == ["a"])
        for none in [Scored.silent, .missing] { #expect(Sensor.wanted(none, ["a"]).isEmpty) }
    }
    @Test func aYesNeedsPointEight() {
        #expect(Sensor.addAt == 0.8)
        #expect(Sensor.wanted(said(["needs_tools": 0.9, "tool:a": 0.79]), ["a"]).isEmpty && Sensor.wanted(said(["needs_tools": 0.9, "tool:a": 0.8]), ["a"]) == ["a"])
    }
    @Test func aMailboxLateInALongListIsStillAskedAbout() {
        // At 16k, 25 of the 41 tools of the app and the mail are missing, more than the 24 that were once asked about; the mail comes last.
        let k = ToolKit(Tools.all + MailTools.all, Budget.of(window: 16_384)), asked = k.missing.map(\.name)
        #expect(asked.count > 24 && MailTools.names.contains(asked.last ?? "") && asked.contains(MailTools.search))
    }
    @Test func onlyWhatIsMissingAndFitsIsAskedAbout() {
        let full = Budget.of(window: 131_072), small = Budget.of(window: 8_192), few = Array(Tools.all.prefix(8)), more = (1...6).map { tool("x__\($0)") }
        #expect(ToolKit(Tools.all, full).missing.isEmpty && ToolKit(few + more, full, whole: true).missing.isEmpty)
        #expect(ToolKit(few + more, full, extra: ["x__2"]).missing.map(\.name) == ["x__1", "x__3", "x__4", "x__5", "x__6"])
        #expect(ToolKit(few + more, small, extra: (1...small.serverTools).map { "x__\($0)" }).missing.isEmpty, "a full chat")
    }
    @Test func whatIsAddedFirstIsTheSameBytesInTheNextTurn() {
        let full = Budget.of(window: 131_072), all = Tools.all + (1...6).map { tool("x__\($0)") }, k = ToolKit(all, full), before = k.next()
        #expect(k.add(["x__4", "nobody"]) == ["x__4"] && k.add(["x__4"]).isEmpty)
        let now = k.next()
        #expect(now != before && now.last == before.last && ToolKit(all, full, extra: ["x__4"]).next() == now)
    }

    // MARK: A chat

    private nonisolated static let decides = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
    /// A server whose decision model wants the light for one message only, and a home with `count` more tools.
    private func chat(_ count: Int, _ replies: StandIn.Reply..., models: String = decides) async throws -> (StandIn, AppModel, ChatModel, ToolServer) {
        let s = try StandIn(models: models), (a, c) = try saved(s)
        replies.forEach { s.add($0) }
        s.on("/v1/systemone") { r in
            let light = r.body.contains(#""message":"Mach das Licht"#) ? 0.9 : 0.02
            return .json(200, #"{"answers":{"needs_tools":{"noul":\#(light)},"tool:home__lights_set":{"noul":\#(light)},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"document":{"noul":0},"gift_idea":{"noul":0}}}"#)
        }
        let home = try ToolServer(on: StandIn())
        home.tools = [#"{"name":"lights_set","title":"Set the lights","description":"Turns lights on.","inputSchema":{"type":"object","properties":{"room":{"type":"string"}}}}"#] + (0..<count).map { #"{"name":"scene_\#($0)"}"# }
        _ = try a.connections.add(name: "Home", url: home.url, key: "")
        await a.refresh()
        return (s, a, c, home)
    }
    private func asked(_ s: StandIn) -> [String] { s.requests.filter { $0.path == "/v1/systemone" && $0.body.contains("needs_tools") }.map(\.body) }
    private func blocks(_ s: StandIn) -> [String] {
        s.chats.map { r in JSON.parse(r.body)?["tools"]?.encoded ?? "" }
    }

    @Test func theToolIsThereInTheFirstRoundAndStays() async throws {
        let (s, _, c, home) = try await chat(40, .words("Hello."), .words("It is on."), .words("You are welcome."), .words("Again."))
        c.submit("Good morning"); await c.wait()
        c.submit("Mach das Licht an"); await c.wait()
        c.submit("Thank you"); await c.wait()
        let b = blocks(s)
        #expect(b.count == 3 && !b[0].contains(#""name":"home__lights_set""#) && b[1].contains(#""name":"home__lights_set""#) && b[1] == b[2])
        #expect(c.chat?.carries == "home__lights_set")
        #expect(asked(s).count == 3 && asked(s)[0].components(separatedBy: #""tool:home__"#).count == 41 + 1 && !asked(s)[2].contains("tool:home__lights_set"), "only what is still missing is asked about")
        // The same question again is not asked about again.
        c.regenerate(); await c.wait()
        #expect(asked(s).count == 3 && blocks(s).last == b[2])
        withExtendedLifetime(home) {}
    }
    /// The decision model says that a message is about the user's own health, and the card of that folder comes with it: beside the folder tool,
    /// and for a model that takes no tools, where it is all that the chat gets. Where it does not answer, the words of the message count.
    @Test(arguments: [true, false]) func theCardOfYourHealthComesWithAQuestionAboutIt(_ tools: Bool) async throws {
        let models = #"{"object":"list","data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":[\#(tools ? #""tools""# : #""max_tokens""#)],"roundhouse":{"kind":"alias","caps":{"tools":\#(tools)}}}]}"#
        let s = try StandIn(models: models), a = try fresh()
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(models.utf8), url: s.url), chatModel: "auto")
        let work = a.folders.work, f = work.startHealth()
        _ = work.addTyped(f, FolderEntry(kind: .medicine, words: "20 mg", value: "Simvastatin", quote: "Added by you", mail: 0, at: .now)); try a.store.context.save()
        func last(_ q: String, _ chance: Double?) async -> (tail: Bool, tool: Bool) {
            s.on("/v1/systemone") { r in chance.map { .json(200, #"{"answers":{"needs_tools":{"noul":0.05},"own_health":{"noul":\#($0)}}}"#) } ?? .json(503, "{}") }
            s.add(.words("Ask your pharmacy.")); let c = ChatModel(a); c.submit(q); await c.wait()
            let b = JSON.parse(s.chats.last?.body ?? "")
            return (b?["messages"]?.items?.last?.encoded.contains("Simvastatin, 20 mg") == true, b?["tools"]?.encoded.contains(#""name":"folder""#) == true)
        }
        let own = await last("What about liquorice?", 0.9)
        #expect(own.tail)
        #expect(own.tool == tools)
        #expect(await last("What about liquorice?", 0.02).tail == false)
        #expect(await last("May I eat liquorice?", nil).tail, "by its words")
        #expect(await last("Where is liquorice made?", nil).tail == false)
        #expect(await last("How does simvastatin work?", 0.02).tail == false, "bare medicine name")
        #expect(await last("Simvastatin", nil).tail == false, "bare medicine fallback")
        #expect(await last("My friend is allergic to peanuts", nil).tail == false, "other person allergy")
        #expect(await last("My medicine", nil).tail, "own medicine fallback")
    }
    /// A question for a birthday does not hear of private notes, one for what was noted does. The same message again keeps what the decision model said.
    @Test func theWordOnPrivateNotesComesWithAQuestionForNotes() async throws {
        let s = try StandIn(models: Self.decides), a = try fresh()
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.decides.utf8), url: s.url), chatModel: "auto")
        let f = a.folders.work.startPeople(); a.folders.work.savePeople(f, add: [FolderEntry(kind: .person, value: "Ada Berg", quote: "", mail: 0, at: .distantPast)]); try a.store.context.save()
        func judge(_ chance: Double?) { s.on("/v1/systemone") { _ in chance.map { .json(200, #"{"answers":{"needs_tools":{"noul":0.05},"own_notes":{"noul":\#($0)}}}"#) } ?? .json(503, "{}") } }
        // What the message tells about somebody is read beside the answer, with a prompt of its own.
        var last: String { JSON.parse(s.chats.last { !$0.body.contains("You read one message") }?.body ?? "")?["messages"]?.items?.last?.encoded ?? "" }
        var times: Int { asked(s).filter { $0.contains("own_notes") }.count }
        func ask(_ q: String) async -> ChatModel { s.add(.words("On 4 May.")); let c = ChatModel(a); c.submit(q); await c.wait(); return c }
        judge(0.04); let c = await ask("When is Ada's birthday?"); #expect(last.contains("Ada Berg") && !last.contains("rivate notes") && times == 1, "\(last)")
        judge(0.96); s.add(.words("On 4 May.")); c.regenerate(); await c.wait(); #expect(!last.contains("rivate notes") && times == 1, "asked once")
        _ = await ask("What did I note about Ada?"); #expect(last.contains(PrivateNotes.elsewhere(true).trimmingCharacters(in: .whitespaces)), "\(last)")
        _ = await ask("How is the weather?"); #expect(times == 2, "not about anybody")
        judge(nil); _ = await ask("When is Ada's birthday?"); #expect(last.contains(PrivateNotes.elsewhere), "\(last)")
    }
    /// Each question of Live waited 2.8 seconds for that look. A typed one still has it.
    @Test func aSpokenTurnDoesNotWaitForALookAtTheTools() async throws {
        let (s, _, c, home) = try await chat(40, .words("Hello."), .words("It is on."))
        _ = await c.realtimeAsk("Mach das Licht an", title: "Light", system: "You are Caboose.")
        #expect(s.chats.count == 1 && asked(s).isEmpty && blocks(s).first?.contains(MoreTools.name) == true, "\(asked(s).count)")
        c.submit("Mach das Licht aus"); await c.wait()
        #expect(asked(s).count == 1)
        withExtendedLifetime(home) {}
    }
    @Test func whereEveryToolIsThereNobodyIsAsked() async throws {
        let (s, _, c, home) = try await chat(2, .words("It is on."))
        c.submit("Mach das Licht an"); await c.wait()
        #expect(asked(s).isEmpty && blocks(s).first?.contains(#""name":"home__lights_set""#) == true)
        withExtendedLifetime(home) {}
    }
    @Test func aNamedServicePicksTheHighScoreToolNotTheRegistryOrder() async throws {
        let s = try StandIn(models: Self.decides), (a, c) = try saved(s)
        s.add(.words("Okay."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"needs_tools":{"noul":0.9},"service:Home":{"noul":0.95},"tool:home__scene_55":{"noul":0.95},"gift_idea":{"noul":0}}}"#) }
        let home = try ToolServer(on: StandIn())
        home.tools = [#"{"name":"lights_set","title":"Set the lights","description":"Turns lights on.","inputSchema":{"type":"object","properties":{"room":{"type":"string"}}}}"#] + (0..<60).map { #"{"name":"scene_\#($0)"}"# }
        _ = try a.connections.add(name: "Home", url: home.url, key: "")
        await a.refresh()
        c.submit("Use Home to set the lights"); await c.wait()
        let sent = JSON.parse(s.chats.last?.body ?? "")?["tools"]?.items?.compactMap { $0["function"]?["name"]?.text } ?? []
        #expect(sent.contains("home__scene_55") && !sent.contains("home__scene_1"), "\(sent)")
        withExtendedLifetime(home) {}
    }
    private func toolNames(_ i: Int, _ s: StandIn) -> [String] {
        JSON.parse(s.chats[i].body)?["tools"]?.items?.compactMap { $0["function"]?["name"]?.text } ?? []
    }

    @Test func aRefusedToolAt128kJoinsAtTheNextTurnAndTheOldestGuessGoes() async throws {
        let s = try StandIn(models: Self.decides)
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.decides.utf8), url: s.url), chatModel: "auto")
        let chat = Chat(title: "", system: "")
        chat.carries = (1...29).map { "guess__g\($0)" }.joined(separator: ",")
        a.store.context.insert(chat)
        s.add(.call(MoreTools.name, #"{"names":["tracker__tool_1"]}"#), .words("Tried."), .words("Thanks."), .words("Welcome."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"needs_tools":{"noul":0.9},"tool:ledger__tool_1":{"noul":0.95},"gift_idea":{"noul":0}}}"#) }
        let guess = try ToolServer(on: StandIn()), ledger = try ToolServer(on: StandIn()), tracker = try ToolServer(on: StandIn())
        guess.tools = (1...40).map { #"{"name":"g\#($0)","description":"Does guess \#($0)."}"# }
        ledger.tools = (1...3).map { #"{"name":"tool_\#($0)","description":"Does ledger \#($0)."}"# }
        tracker.tools = (1...3).map { #"{"name":"tool_\#($0)","description":"Does tracker \#($0)."}"# }
        _ = try a.connections.add(name: "Guess", url: guess.url, key: "")
        _ = try a.connections.add(name: "Ledger", url: ledger.url, key: "")
        _ = try a.connections.add(name: "Tracker", url: tracker.url, key: "")
        await a.refresh()
        let c = ChatModel(a, chat: chat)
        c.submit("Find the invoice in Tracker and log it in Ledger"); await c.wait()
        let first = toolNames(1, s)
        #expect(first.contains("ledger__tool_1") && !first.contains("tracker__tool_1"), "\(first)")
        #expect(blocks(s)[0] == blocks(s)[1], "no block change inside the turn")
        c.submit("Thanks"); await c.wait()
        let next = toolNames(2, s)
        #expect(next.contains("tracker__tool_1") && next.contains("ledger__tool_1"), "\(next)")
        #expect(!next.contains("guess__g1") && next.contains("guess__g29"), "the oldest guess goes, not the newest: \(next)")
        #expect(blocks(s)[2] != blocks(s)[1], "room is made at the next turn")
        c.submit("One more"); await c.wait()
        #expect(toolNames(3, s) == next)
        #expect(blocks(s)[3] == blocks(s)[2], "the block stays the same on the third turn")
        withExtendedLifetime([guess, ledger, tracker]) {}
    }

    @Test func aRefusedToolAt128kIsInTheNextTurnsBlock() async throws {
        let s = try StandIn(models: Self.decides)
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.decides.utf8), url: s.url), chatModel: "auto")
        let chat = Chat(title: "", system: "")
        chat.carries = (1...30).map { "guess__g\($0)" }.joined(separator: ",")
        a.store.context.insert(chat)
        s.add(.call(MoreTools.name, #"{"names":["tracker__tool_1"]}"#), .words("Tried."), .words("Welcome."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"needs_tools":{"noul":0.02}}}"#) }
        let guess = try ToolServer(on: StandIn()), tracker = try ToolServer(on: StandIn())
        guess.tools = (1...40).map { #"{"name":"g\#($0)","description":"Does guess \#($0)."}"# }
        tracker.tools = (1...3).map { #"{"name":"tool_\#($0)","description":"Does tracker \#($0)."}"# }
        _ = try a.connections.add(name: "Guess", url: guess.url, key: "")
        _ = try a.connections.add(name: "Tracker", url: tracker.url, key: "")
        await a.refresh()
        let c = ChatModel(a, chat: chat)
        c.submit("Use Tracker"); await c.wait()
        #expect(!toolNames(1, s).contains("tracker__tool_1"))
        c.submit("Next"); await c.wait()
        let next = toolNames(2, s)
        #expect(next.contains("tracker__tool_1"), "\(next)")
        #expect(!next.contains("guess__g1"))
        withExtendedLifetime([guess, tracker]) {}
    }

    @Test func anEarlierAskedToolIsNotDroppedAtTheNextTurn() async throws {
        let s = try StandIn(models: Self.decides)
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.decides.utf8), url: s.url), chatModel: "auto")
        let chat = Chat(title: "", system: "")
        chat.carries = (1...28).map { "guess__g\($0)" }.joined(separator: ",")
        a.store.context.insert(chat)
        s.add(.call(MoreTools.name, #"{"names":["tracker__tool_1"]}"#), .words("Opened."),
              .call(MoreTools.name, #"{"names":["tracker__tool_2"]}"#), .words("Tried."), .words("Welcome."))
        s.on("/v1/systemone") { r in
            let ledger = r.body.contains("Ledger") ? 0.95 : 0.0
            return .json(200, #"{"answers":{"needs_tools":{"noul":0.9},"tool:ledger__tool_1":{"noul":\#(ledger)},"gift_idea":{"noul":0}}}"#)
        }
        let guess = try ToolServer(on: StandIn()), ledger = try ToolServer(on: StandIn()), tracker = try ToolServer(on: StandIn())
        guess.tools = (1...40).map { #"{"name":"g\#($0)","description":"Does guess \#($0)."}"# }
        ledger.tools = (1...3).map { #"{"name":"tool_\#($0)","description":"Does ledger \#($0)."}"# }
        tracker.tools = (1...3).map { #"{"name":"tool_\#($0)","description":"Does tracker \#($0)."}"# }
        _ = try a.connections.add(name: "Guess", url: guess.url, key: "")
        _ = try a.connections.add(name: "Ledger", url: ledger.url, key: "")
        _ = try a.connections.add(name: "Tracker", url: tracker.url, key: "")
        await a.refresh()
        let c = ChatModel(a, chat: chat)
        c.submit("Open the tracker"); await c.wait()
        c.submit("Log it in Ledger"); await c.wait()
        c.submit("Thanks"); await c.wait()
        let last = toolNames(4, s)
        #expect(last.contains("tracker__tool_1"), "the earlier asked tool is never dropped: \(last)")
        #expect(last.contains("tracker__tool_2") && last.contains("ledger__tool_1"), "\(last)")
        #expect(!last.contains("guess__g1"))
        withExtendedLifetime([guess, ledger, tracker]) {}
    }
    @Test func aSmallServiceIsCountedWholeNotByItsMissingTools() async throws {
        let s = try StandIn(models: Self.decides)
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(Self.decides.utf8), url: s.url), chatModel: "auto")
        let chat = Chat(title: "", system: "")
        chat.carries = (1...2).map { "home__t\($0)" }.joined(separator: ",")
        a.store.context.insert(chat)
        s.add(.words("Okay."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"needs_tools":{"noul":0.9},"service:Home":{"noul":0.95},"tool:home__t3":{"noul":0.95}}}"#) }
        let budget = Budget.of(window: 131_072), desc = String(String(repeating: "Does one useful thing for the home of the person. ", count: 140).prefix(500))
        func schema(_ props: Int) -> JSON {
            .obj(("type", .string("object")), ("properties", .object((1...props).map { .init("f\($0)", .obj(("type", .string("string")), ("description", .string("value \($0)")))) })))
        }
        func tools(_ props: Int) -> [Tool] {
            (1...4).map { i in Tool(name: "home__t\(i)", label: "", icon: "", description: desc, usual: .ask, parameters: [], schema: schema(props), server: "Home") { _, _ in "" } }
        }
        let own = Tools.all.filter { !MailTools.names.contains($0.name) }
        var props = 20
        while props < 400, ToolKit.fits(own + tools(props), budget) || ToolKit(own + tools(props), budget, extra: ["home__t1", "home__t2"]).add(["home__t3", "home__t4"]).count < 2 { props += 5 }
        let home = try ToolServer(on: StandIn())
        let sjson = schema(props).encoded
        home.tools = (1...4).map { i in #"{"name":"t\#(i)","description":"\#(desc)","inputSchema":\#(sjson)}"# }
        _ = try a.connections.add(name: "Home", url: home.url, key: "")
        await a.refresh()
        let c = ChatModel(a, chat: chat)
        c.submit("Use Home"); await c.wait()
        let sent = JSON.parse(s.chats.last?.body ?? "")?["tools"]?.items?.compactMap { $0["function"]?["name"]?.text } ?? []
        #expect(sent.contains("home__t3"))
        #expect(!sent.contains("home__t4"), "the service has 4 tools, not 2 missing ones: \(sent.count)")
        withExtendedLifetime(home) {}
    }

    @Test func withoutADecisionModelTheChatModelAsksForItself() async throws {
        let (s, _, c, home) = try await chat(40, .words("Hm."), models: StandIn.models)
        c.submit("Mach das Licht an"); await c.wait()
        #expect(!s.paths.contains("/v1/systemone") && blocks(s).first?.contains(MoreTools.name) == true && c.chat?.carries == "")
        withExtendedLifetime(home) {}
    }
    /// Somebody waits for the answer aloud, and another model has only this one.
    @Test func liveAndAnotherModelDoNotAsk() async throws {
        let (s, _, c, home) = try await chat(40, .words("Yes."), .words("Also yes."))
        c.submit("Mach das Licht an", waits: false); await c.wait()
        c.ask(another: "small-9b"); await c.wait()
        #expect(asked(s).isEmpty && s.chats.count == 2)
        withExtendedLifetime(home) {}
    }
}
