import Foundation
import Testing
@testable import Caboose

/// What a message needs a tool for, with the sentences that Android is measured with.
struct NeedTests {
    private struct Line { let lang: String, text: String, want: String }
    private func lines() throws -> [Line] {
        try #require(try vectors("mode-sentences").items).map { Line(lang: $0["lang"]?.text ?? "", text: $0["text"]?.text ?? "", want: $0["want"]?.text ?? "") }
    }
    private func wish(_ want: String) -> Need? { switch want { case "web", "fact": .search; case "picture": .picture; case "report": .report; default: nil } }
    private func said(_ p: [Need: Double]) -> Scored { .of(.object(p.map { .init($0.key.rawValue, .obj(("noul", .of($0.value)))) })) }

    @Test func theDecisionModelDecidesInAnyLanguage() throws {
        for l in try lines() {
            #expect(Need.of(l.text, Need.allCases, said(wish(l.want).map { [$0: 0.9] } ?? [:])) == wish(l.want))
            #expect(Need.of(l.text, Need.allCases, said([.picture: 0.3, .report: 0.3, .search: 0.3])) == nil, "its no counts, whatever the words are: \(l.text)")
        }
        #expect(Need.of("Can you make pictures?", Need.allCases, said([.picture: 0.55])) == nil)
        #expect(Need.of("x", Need.allCases, said([.report: 0.9, .search: 0.9])) == .report && Need.of("x", Need.allCases, said([.report: 0.45])) == nil)
        #expect(Need.of("x", [.search], said([.picture: 0.9, .search: 0.9])) == .search)
    }
    /// The same sentences are missed as on Android.
    @Test func withoutItOnlyAPlainWishCounts() throws {
        let all = try lines()
        for none in [Scored.missing, .silent] {
            func of(_ l: Line) -> Need? { Need.of(l.text, Need.allCases, none) }
            #expect(all.filter { of($0) != nil && of($0) != wish($0.want) }.map(\.text) == [], "nothing is taken for another wish")
            func missed(_ want: String) -> [String] { all.filter { $0.want == want && of($0) == nil }.map(\.lang) }
            #expect(missed("web") == ["el", "vi"])
            #expect(missed("report") == ["el"])
            #expect(missed("picture") == ["en", "en", "el", "en", "en", "de", "fr", "ja", "en", "de", "es", "en"])
        }
    }
    @Test func onlyWhatTheChatCanDoIsAsked() {
        let tools = Tools.all
        #expect(Need.able(tools, photo: false).map(\.tool) == [Need.picture.tool, ReadOut.name, Need.report.tool, Need.weather.tool, Need.place.tool, Need.search.tool])
        #expect(Need.able(tools, photo: true) == [.picture] && Need.able([], photo: false).isEmpty, "a photo can only be changed")
    }

    @Test func whereThePersonIsComesBeforeASearch() async {
        #expect(Need.of("x", Need.allCases, said([.search: 0.9, .place: 0.8])) == .place, "what is open near them is looked for once it is known where they are")
        #expect(Need.of("x", Need.allCases, said([.weather: 0.9, .place: 0.9])) == .weather, "the weather reads the position itself")
        #expect(Need.of("x", Need.allCases, said([.place: 0.73])) == nil, "a tax return that somebody stands at got 0.73")
        func first(_ n: Need?) -> FirstTool { FirstTool(picked: nil, asked: Task { n }) { _ in .obj() } }
        func calls(_ n: String...) -> [ToolCall] { n.map { ToolCall(id: "1", name: $0, arguments: "{}") } }
        #expect(await first(.place).locates(calls("web_search", "weather")), "no page knows where the person is")
        let held = first(.place)
        #expect(await held.holds("You are in Berlin")); #expect(await held.locates(calls("web_search"))); #expect(await held.release() == .place)
        #expect(await !held.locates(calls("web_search")), "once in a turn")
        #expect(await !first(.place).locates(calls("location_read", "web_search"))); #expect(await !first(.place).locates([]))
        #expect(await !first(.search).locates(calls("web_search"))); #expect(await !first(nil).locates(calls("web_search")))
    }
    @Test func withoutADecisionModelOnlyThePlainQuestionReadsThePosition() {
        for t in ["Where am I?", "where am I right now", "Get my phone location", "Get my phone's location.", "Tell me where I am", "What is my current location?", "Wo bin ich gerade?", "Weißt du, wo ich bin?", "Wo ist mein Handy gerade?", "Zeig mir meinen Standort", "Où suis-je ?", "¿Dónde estoy?", "Dove mi trovo?"] {
            #expect(Need.of(t, Need.allCases, .missing) == .place, "\(t)")
        }
        for t in ["weather tomorrow in Vienna", "how far is Kornmark from Selvhaven", "Translate \"where am I\" into Spanish", "Where am I going wrong with this recipe?", "Wo bin ich falsch abgebogen in dieser Rechnung?", "Where is my parcel?", "Turn off my phone location", "Wo ist mein Handyvertrag?", "Bin ich zu dick?", "Where am I in the book?"] {
            #expect(Need.of(t, Need.allCases, .silent) == nil, "\(t)")
        }
    }

    @Test func readingOutIsAWishWithAQuestionAboutHearing() {
        let said = Scored.of(.object([.init("read", .obj(("noul", .of(0.9))))]))
        let need = Need.of("Read me https://example.org/harbour", Need.allCases, said)
        #expect(need?.tool == ReadOut.name)
        let question = Need.allCases.first { $0.tool == ReadOut.name }?.question.words ?? ""
        #expect(question.contains("hear something") && question.contains("web address"))
    }

    // MARK: One turn

    private static let listed = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
    /// A server whose decision model says this of every question it knows.
    private func server(_ search: Double, _ picture: Double = 0, _ replies: StandIn.Reply...) throws -> StandIn {
        let s = try StandIn(models: Self.listed)
        replies.forEach { s.add($0) }
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"search":{"noul":\#(search)},"picture":{"noul":\#(picture)},"change":{"noul":0.9},"gift_idea":{"noul":0}}}"#) }
        return s
    }
    private func chat(_ s: StandIn) async throws -> (AppModel, ChatModel) {
        let (a, c) = try saved(s)
        a.search = { "Found for \($0)" }
        await a.refresh()
        return (a, c)
    }
    /// Questions about the message, not those about an answer: the gift offer, and those of `DoneCheck`.
    private func asked(_ s: StandIn) -> Int { s.requests.filter { $0.path == "/v1/systemone" && !$0.body.contains("gift_idea") && ![#""says""#, #""tells""#, #""asks""#].contains(where: $0.body.contains) }.count }

    @Test func anAnswerFromMemoryWaitsForTheSearchItNeeds() async throws {
        let s = try server(0.9, 0, .words("From memory."), .words("From the web."), .words("You are welcome."))
        let (_, c) = try await chat(s)
        c.submit("Who won the race?"); await c.wait()
        #expect(c.entries.map(\.text) == ["Who won the race?", "From the web."] && c.entries[1].steps.map(\.result) == ["Found for Who won the race?"])
        #expect(c.entries[0].found && !c.entries[0].search && !c.entries[0].tail.contains(Prompt.searchHint), "the prompt says nothing of it")
        let sent = try #require(s.requests.first { $0.path == "/v1/systemone" })
        #expect(sent.body.contains(#""state":{"message":"Who won the race?"}"#) && sent.body.contains(#""type":"noul""#))
    }
    @Test func aSearchOfTheModelIsNotDoneTwice() async throws {
        let s = try server(0.9, 0, .call("web_search", #"{"query":"race"}"#), .words("From the web."))
        let (_, c) = try await chat(s)
        c.submit("Who won the race?"); await c.wait()
        #expect(c.entries.last?.text == "From the web." && c.entries.last?.steps.count == 1)
    }
    @Test func aPictureIsDrawnWithTheWordsOfTheMessage() async throws {
        let s = try server(0.1, 0.8, .words("I cannot draw."), .words("Here it is."), .words("I cannot."), .words("A fox under a dark sky"), .words("Darker."))
        let (_, c) = try await chat(s)
        c.submit("A fox in the snow, please"); await c.wait()
        #expect(c.entries.map(\.kind) == [.text, .picture, .text] && c.entries[1].text == "A fox in the snow, please" && c.entries[2].text == "Here it is.")
        c.submit("Make the sky darker"); await c.wait()
        #expect(c.entries.last?.text == "Darker." && c.entries.dropLast().last?.text == "A fox under a dark sky" && c.entries.dropLast().last?.made?.from == c.entries[1].id, "a follow-up changes the picture")
    }
    @Test func anyOtherAnswerIsShownAsItComes() async throws {
        let s = try server(0.2, 0.2, .words("Because."), .words("Aloud."))
        let (_, c) = try await chat(s)
        c.submit("Why is the sky blue?"); await c.wait()
        #expect(c.entries.last?.text == "Because." && c.entries.last?.steps.isEmpty == true && asked(s) == 1)
        c.submit("What is the weather?", waits: false); await c.wait()
        #expect(c.entries.last?.text == "Aloud." && asked(s) == 1, "what is said aloud is not asked about")
    }
    @Test func aServerWithoutTheAPIIsAskedOnceAndTheWordsDecide() async throws {
        let s = try StandIn(.words("From memory."), .words("From the web."), .words("Plain."), models: Self.listed)
        let (_, c) = try await chat(s)
        c.submit("Search the web for tea"); await c.wait()
        #expect(c.entries.last?.text == "From the web.")
        c.submit("Who won the race?"); await c.wait()
        #expect(c.entries.last?.text == "Plain." && asked(s) == 1)
    }
    @Test func aDecisionThatIsLateHoldsNothing() async throws {
        let s = try server(0.9, 0, .words("From memory."))
        let (_, c) = try await chat(s)
        s.hold("/v1/systemone")
        c.submit("Who won the race?")
        try await done("the answer", within: .seconds(30)) { await c.wait() }
        #expect(Need.seconds == 1.5)
        #expect(c.entries.last?.text == "From memory.", "the answer comes while the decision still hangs")
        s.release("/v1/systemone")
    }
    @Test func decisionsWaitForEachOther() async throws {
        let s = try StandIn(models: Self.listed)
        s.on("/v1/systemone") { _ in StandIn.Reply(type: "application/json", pieces: [Data(#"{"answers":{"search""#.utf8), Data(#":{"noul":0.9}}}"#.utf8)], gap: 0.4) }
        let server = Server(url: s.url, key: "")
        func ask(_ seconds: Double) async -> Scored { await server.decide([Need.search.question], Need.state("a", photos: false, drawn: false), model: "decision", seconds: seconds) }
        async let first = ask(5)
        try await until { asked(s) == 1 }
        #expect(await ask(0.1) == .silent && asked(s) == 1, "its time was over before its turn came")
        #expect(await first.chance("search") == 0.9)
    }
    @Test func readMeReadsOnceAndPlaysWhenTheFirstRoundFetchesTheSamePage() async throws {
        let look = StandIn.Reply(pieces: [
            StandIn.Reply.event(#"{"choices":[{"delta":{"content":"Let me look up that page."}}]}"#),
            StandIn.Reply.event(#"{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_fetch","arguments":"{\"url\":\"https://example.org/harbour\"}"}}]}}]}"#),
            StandIn.Reply.event(#"{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"#),
            Data("data: [DONE]\n\n".utf8),
        ])
        let s = try server(0, 0, look, .words("Playing."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        let (a, c) = try await chat(s)
        let voice = LocalVoice(id: "p", tag: "en-US", name: "Pat", usual: true)
        var heard: [String] = []
        a.phone.installed = { [voice] }; a.phone.make = { t, _, _ in heard.append(t); return (Data(count: 200), 24_000) }
        await a.phone.look()
        a.settings.phoneSpeaks = true
        var reads = 0
        a.page = { url in
            reads += 1
            return Web.Page(url: url, title: "The new ferry", text: "# The new ferry\n\nThe ferry to the island runs again from Monday. It carries forty people and their bikes.", links: [], cut: false)
        }
        c.submit("Read me https://example.org/harbour"); await c.wait()
        let steps = c.entries.flatMap(\.steps)
        let call = try #require(steps.first { $0.tool == ReadOut.name })
        #expect(JSON.parse(call.arguments)?["source"]?.text == "https://example.org/harbour")
        #expect(!steps.contains { $0.tool == WebPages.name })
        #expect(reads == 1 && !heard.isEmpty && heard.joined().contains("ferry to the island"))
    }

    @Test func aBareFetchOfTheAskedPageReadsItOnceAndPlays() async throws {
        let look = StandIn.Reply(pieces: [
            StandIn.Reply.event(#"{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_fetch","arguments":"{\"url\":\"https://EXAMPLE.org/harbour/\"}"}}]}}]}"#),
            StandIn.Reply.event(#"{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"#),
            Data("data: [DONE]\n\n".utf8),
        ])
        let s = try server(0, 0, look, .words("Playing."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        let (a, c) = try await chat(s)
        let voice = LocalVoice(id: "p", tag: "en-US", name: "Pat", usual: true)
        var heard: [String] = []
        a.phone.installed = { [voice] }; a.phone.make = { t, _, _ in heard.append(t); return (Data(count: 200), 24_000) }
        await a.phone.look()
        a.settings.phoneSpeaks = true
        var reads = 0
        a.page = { url in
            reads += 1
            return Web.Page(url: url, title: "The new ferry", text: "# The new ferry\n\nThe ferry to the island runs again from Monday. It carries forty people and their bikes.", links: [], cut: false)
        }
        c.submit("Read me https://example.org/harbour"); await c.wait()
        let steps = c.entries.flatMap(\.steps)
        let call = try #require(steps.first { $0.tool == ReadOut.name })
        #expect(JSON.parse(call.arguments)?["source"]?.text == "https://example.org/harbour")
        #expect(!steps.contains { $0.tool == WebPages.name })
        #expect(reads == 1 && !heard.isEmpty && heard.joined().contains("ferry to the island"))
    }

    @Test func theSwapAsksWhenWebFetchAsksEvenIfReadOutIsAllowed() async throws {
        let look = StandIn.Reply(pieces: [
            StandIn.Reply.event(#"{"choices":[{"delta":{"content":"Let me look up that page."}}]}"#),
            StandIn.Reply.event(#"{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_fetch","arguments":"{\"url\":\"https://example.org/harbour\"}"}}]}}]}"#),
            StandIn.Reply.event(#"{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"#),
            Data("data: [DONE]\n\n".utf8),
        ])
        let s = try server(0, 0, look, .words("Skipped."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        let (a, c) = try await chat(s)
        a.settings.levels["web_fetch"] = .ask
        a.page = { url in Web.Page(url: url, title: "The new ferry", text: "# The new ferry\n\nThe ferry to the island runs again from Monday.", links: [], cut: false) }
        c.submit("Read me https://example.org/harbour")
        try await until { c.approval != nil }
        let asked = try #require(c.approval, "web_fetch on ask still asks for the swapped read_out")
        #expect(asked.step.tool == ReadOut.name)
        c.resolve(.no)
        await c.wait()
    }

    @Test func alwaysAfterASwapIsSavedForTheToolThatAsked() async throws {
        let look = StandIn.Reply(pieces: [
            StandIn.Reply.event(#"{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_fetch","arguments":"{\"url\":\"https://example.org/harbour\"}"}}]}}]}"#),
            StandIn.Reply.event(#"{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"#),
            Data("data: [DONE]\n\n".utf8),
        ])
        let s = try server(0, 0, look, .words("Playing."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        let (a, c) = try await chat(s)
        a.settings.levels["web_fetch"] = .ask
        a.page = { url in Web.Page(url: url, title: "The new ferry", text: "# The new ferry\n\nThe ferry to the island runs again from Monday.", links: [], cut: false) }
        c.submit("Read me https://example.org/harbour")
        try await until { c.approval != nil }
        _ = try #require(c.approval)
        c.resolve(.always)
        await c.wait()
        #expect(a.settings.levels["web_fetch"] == .auto)
        #expect(a.settings.levels[ReadOut.name] != .auto, "read_out was already allowed and is not the one saved")
        let step = c.entries.flatMap(\.steps).first { $0.tool == ReadOut.name }
        #expect(step?.decision == .always)
    }

    @Test func alwaysWithBothToolsOnAskSavesBothAndNamesThem() async throws {
        let look = StandIn.Reply(pieces: [
            StandIn.Reply.event(#"{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"web_fetch","arguments":"{\"url\":\"https://example.org/harbour\"}"}}]}}]}"#),
            StandIn.Reply.event(#"{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"#),
            Data("data: [DONE]\n\n".utf8),
        ])
        let s = try server(0, 0, look, .words("Playing."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        let (a, c) = try await chat(s)
        a.settings.levels["web_fetch"] = .ask
        a.settings.levels[ReadOut.name] = .ask
        a.page = { url in Web.Page(url: url, title: "The new ferry", text: "# The new ferry\n\nThe ferry to the island runs again from Monday.", links: [], cut: false) }
        c.submit("Read me https://example.org/harbour")
        try await until { c.approval != nil }
        let asked = try #require(c.approval)
        #expect(Set(asked.saves) == ["web_fetch", ReadOut.name])
        #expect(asked.alwaysLabel == "Always for Read out a page or file and Read a web page")
        c.resolve(.always)
        await c.wait()
        #expect(a.settings.levels["web_fetch"] == .auto)
        #expect(a.settings.levels[ReadOut.name] == .auto)
    }

    @Test func alwaysLabelKeepsOwnToolAndNamesOtherOrBoth() {
        let step = Step(id: "1", tool: ReadOut.name, arguments: "{}", state: .waiting)
        func label(_ saves: [String]) -> String { Approval(step: step, summary: "Read?", saves: saves).alwaysLabel }
        #expect(label([ReadOut.name]) == "Always for this tool", "own tool keeps the plain words")
        #expect(label(["web_fetch"]) == "Always for Read a web page", "only the other tool is named")
        #expect(label([ReadOut.name, "web_fetch"]) == "Always for Read out a page or file and Read a web page", "both tools are named")
    }

    @MainActor @Test func releaseDoesNotWaitWhenReadIsImpossible() async throws {
        let stuck = Stuck()
        defer { stuck.free() }
        let never = Task { () -> Need? in await stuck.here(); return .search }
        let first = FirstTool(picked: nil, asked: never, mayRead: false) { _ in .obj() }
        let got = try await done("release") { await first.release() }
        #expect(got == nil, "release answers while the decision still hangs")
        stuck.free()
        _ = await never.value
    }

    @Test func readWishNeedsAnAddress() async throws {
        let s = try server(0, 0, .words("Which page?"))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        let (_, c) = try await chat(s)
        c.submit("Read me this page"); await c.wait()
        #expect(!c.entries.flatMap(\.steps).contains { $0.tool == ReadOut.name })
        #expect(!s.requests.contains { $0.path == "/v1/systemone" && $0.body.contains("hear something") })
    }

    @Test func readMeThePageCallsReadOutWithTheAddress() async throws {
        let s = try server(0, 0, .words("Here."), .words("Playing."))
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        let (a, c) = try await chat(s)
        let voice = LocalVoice(id: "p", tag: "en-US", name: "Pat", usual: true)
        var heard: [String] = []
        a.phone.installed = { [voice] }; a.phone.make = { t, _, _ in heard.append(t); return (Data(count: 200), 24_000) }
        await a.phone.look()
        a.settings.phoneSpeaks = true
        a.page = { url in Web.Page(url: url, title: "The new ferry", text: "# The new ferry\n\nThe ferry to the island runs again from Monday. It carries forty people and their bikes, and the crossing takes twelve minutes. The old boat went to the museum in spring, where visitors can walk on its deck.", links: [], cut: false) }
        c.submit("Read me https://example.org/harbour"); await c.wait()
        let steps = c.entries.flatMap(\.steps)
        let call = try #require(steps.first { $0.tool == ReadOut.name })
        #expect(JSON.parse(call.arguments)?["source"]?.text == "https://example.org/harbour")
        #expect(s.requests.contains { $0.path == "/v1/systemone" && $0.body.contains("hear something") })
        #expect(!heard.isEmpty && heard.joined().contains("The ferry to the island"))
    }
}
