import Foundation
import Testing
@testable import Caboose

/// The cases of ServerToolsTest on Android.
@MainActor struct ServerToolsTests {
    final class Seen { var reports: [(UUID, Error?)] = [], now = Date(timeIntervalSince1970: 0), out: Set<UUID> = [] }
    private let servers: [ToolServer], rows: [Connection], seen = Seen(), t: ServerTools
    private var a: ToolServer { servers[0] }
    private var b: ToolServer { servers[1] }
    private var c: ToolServer { servers[2] }
    init() throws {
        servers = try [ToolServer("a1"), ToolServer("b1"), ToolServer("c1")]
        rows = servers.enumerated().map { Connection(name: "s\($0)", url: $1.url) }
        t = ServerTools(wait: 1.5, rest: 1, now: { [seen] in seen.now }, connect: { MCPClient(url: $0.url) }, report: { [seen] in seen.reports.append(($0.id, $1)) })
    }
    private func names(_ chat: String) async throws -> [String] { try await t.tools(for: chat, rows) { seen.out.contains($0.id) }.flatMap { $0.1.map(\.name) } }
    private func listed(_ s: ToolServer) -> Int { s.methods.count { $0 == "tools/list" } }

    @Test func oneSlowServerDelaysNobodyForLongAndAllAreAskedTogether() async throws {
        a.delay = 0.8; b.delay = 0.8; c.delay = 5
        let t0 = Date.now
        let got = try await names("chat")
        #expect(got == ["a1", "b1"], "\(seen.reports.compactMap(\.1))")
        #expect(Date.now.timeIntervalSince(t0) < 2.4)
        #expect(seen.reports.first { $0.0 == rows[2].id }?.1 as? MCPFault == .slow)
    }
    @Test func aFailureIsRememberedForAWhile() async throws {
        b.code = 500
        _ = try await names("one"); _ = try await names("two"); #expect(listed(b) == 1)
        seen.now += 2; b.code = 200
        #expect(try await names("three") == ["a1", "b1", "c1"])
    }
    @Test func aStopEndsTheWaitAndIsNoFault() async throws {
        a.delay = 0.5
        let w = Task { try await names("chat") }
        try await until { listed(a) > 0 }
        let t0 = Date.now
        w.cancel()
        await #expect(throws: CancellationError.self) { try await w.value }
        #expect(Date.now.timeIntervalSince(t0) < 0.3 && !seen.reports.contains { $0.1 != nil })
        a.delay = 0
        let after = try await names("chat")
        #expect(after == ["a1", "b1", "c1"], "\(seen.reports.compactMap(\.1))")
    }
    @Test func anOpenChatKeepsItsToolsUntilTheUserActs() async throws {
        b.code = 500
        #expect(try await names("open") == ["a1", "c1"]); t.sent("open")
        // The server is back and another has changed, but the prompt of this chat is already in the cache of the model server.
        seen.now += 5; b.code = 200; a.tools.append(#"{"name":"a2"}"#)
        #expect(try await names("open") == ["a1", "c1"])
        #expect(try await names("new") == ["a1", "b1", "c1"])
        try await t.list(rows[0], refresh: true); try await t.list(rows[1], refresh: true)
        #expect(try await names("open") == ["a1", "a2", "b1", "c1"])
    }
    @Test func aChatThatWasNeverSentGetsAServerThatIsBack() async throws {
        b.code = 500; _ = try await names("open"); b.code = 200; t.offline()
        #expect(try await names("open") == ["a1", "b1", "c1"])
    }
    @Test func signingOutTakesTheToolsAndSigningInBringsThemBack() async throws {
        _ = try await names("open"); t.sent("open")
        seen.out = [rows[1].id]
        #expect(try await names("open") == ["a1", "b1", "c1"], "a sign-in that ended leaves the block alone")
        t.forget(rows[1].id); #expect(try await names("open") == ["a1", "c1"])
        seen.out = []; #expect(try await names("open") == ["a1", "b1", "c1"])
    }
}

/// The cases of MoreToolsTest and ToolNamesTest on Android. The app's own tools are in every chat on iPhone, as long as they leave room for others.
@MainActor struct ToolKitTests {
    private static func tool(_ name: String, _ server: String, _ words: String, schema: JSON = .obj(("type", .string("object")))) -> Tool { Tool(name: name, label: name, icon: "", description: words, usual: .ask, parameters: [], schema: schema, server: server) { _, _ in "" } }
    private let home = ["lights_set", "heating_set", "devices"].map { tool("home__\($0)", "Home", "Does \($0).") }
    private var all: [Tool] { Tools.all + home }
    private let full = Budget.of(window: 131_072), small = Budget.of(window: 8_192)
    private func names(_ spec: [JSON]) -> [String] { spec.compactMap { $0["function"]?["name"]?.text } }
    private func text(_ spec: [JSON]) -> String { spec.last?["function"]?["description"]?.text ?? "" }
    private func ask(_ n: String...) -> String { JSON.obj(("names", .array(n.map(JSON.string)))).encoded }

    @Test func withoutServersThereIsNothingToAskFor() {
        let k = ToolKit(Tools.all, full)
        #expect(names(k.next()) == Tools.all.map(\.name) && !k.takes(MoreTools.name))
        #expect(ToolKit([], full).next().isEmpty)
    }
    @Test func itNamesWhatIsMissing() {
        let s = ToolKit(all, full).next()
        #expect(names(s) == Tools.all.map(\.name) + [MoreTools.name] && text(s).contains("Home: home__lights_set, home__heating_set, home__devices"))
    }
    @Test func anAddedToolComesWithTheNextRoundAndTheRestStays() {
        let k = ToolKit(all, small), before = k.next()
        let told = k.answer(MoreTools.name, ask("home__heating_set"))
        #expect(k.takes(MoreTools.name) && told.hasPrefix(StepText.modelMark + "Ready: home__heating_set."))
        // Red while the step on the screen showed the words for the model, with the name of a tool in them.
        #expect(StepText.shown(MoreTools.name, told) == "")
        #expect(k.find("home__heating_set") == nil, "not before the model has seen its parameters")
        let after = k.next()
        #expect(k.find("home__heating_set") != nil && k.added == ["home__heating_set"])
        #expect(Array(after.prefix(before.count - 1)) == Array(before.dropLast()) && after.last == before.last)
        #expect(ToolKit(all, small, extra: k.added).next() == after, "the next turn starts with the same bytes")
    }
    @Test func aSmallWindowLeavesRoomForServersAndHidesNothing() {
        let s = ToolKit(all, small).next(), own = Set(names(s)), listed = Tools.all.map(\.name).filter { !own.contains($0) }
        // Named one by one, or as their group where the names do not fit beside the app's own tools.
        #expect(!listed.isEmpty && (listed.allSatisfy { text(s).contains($0) } || text(s).contains("Caboose (\(listed.count))")) && own.contains("web_search"))
        let k = ToolKit(all, small); _ = k.next()
        #expect(k.answer(MoreTools.name, ask(listed[0])).hasPrefix(StepText.modelMark + "Ready: \(listed[0])"))
        #expect(names(ToolKit(all, full).next()) == Tools.all.map(\.name) + [MoreTools.name])
        #expect(ToolKit(Tools.all, small).tools.count >= own.count - 1, "without servers the room is all for the app")
    }
    @Test func aToolCalledByNameAloneIsAddedFirst() {
        let k = ToolKit(all, full); _ = k.next()
        #expect(k.takes("home__devices") && k.answer("home__devices", "{}").contains("Call it again"))
        _ = k.next()
        #expect(!k.takes("home__devices") && k.find("home__devices") != nil && !k.takes("email_send"))
    }
    @Test func namesMayBeSloppy() {
        #expect(MoreTools.asked(#"{"names":"a, b"}"#) == ["a", "b"] && MoreTools.asked(#"{"name":["a"]}"#) == ["a"] && MoreTools.asked("not json").isEmpty)
        let k = ToolKit(all, full)
        _ = k.answer(MoreTools.name, ask("Home__Devices", "lights_set"))
        #expect(Set(k.added) == ["home__devices", "home__lights_set"])
    }
    @Test func aSmallServerIsAddedWholeAndALargeOneIsListed() {
        let k = ToolKit(all, full); _ = k.answer(MoreTools.name, ask("home"))
        #expect(k.added == home.map(\.name))
        let l = ToolKit(Tools.all + (1...60).map { Self.tool("big__tool_with_a_long_name_number_\($0)", "Big", "Job \($0).") }, full)
        #expect(text(l.next()).contains("Big: 60 tools, ask for \"Big\""))
        let r = l.answer(MoreTools.name, ask("Big"))
        #expect(l.added.isEmpty && r.contains("big__tool_with_a_long_name_number_7: Job 7."))
    }
    @Test func anUnknownNameSaysSo() {
        let k = ToolKit(all, full), r = k.answer(MoreTools.name, ask("teleport"))
        #expect(r.contains("There is no tool \"teleport\"") && r.contains("If none fits") && k.added.isEmpty)
    }
    @Test func aFullChatSaysSo() {
        // A few of the app's tools, so that the count ends it and not the room. The last answer used them, so none gives way.
        let own = Array(Tools.all.prefix(7)), more = (1...6).map { Self.tool("x__\($0)", "X", "d") }, k = ToolKit(own + more, small, needed: Set(own.map(\.name)))
        let r = k.answer(MoreTools.name, ask("x"))
        #expect(k.added.count == small.serverTools && r.contains("No room in this chat for: x__5, x__6"), "\(r)")
        // All of the answer is for the model, "No room" too, and a step shows none of it. Red while only some lines carried the mark.
        #expect(r.split(separator: "\n").allSatisfy { $0.hasPrefix(StepText.modelMark) } && StepText.shown(MoreTools.name, r) == "", "\(r)")
        #expect(ToolKit(own + more, small, extra: k.order, marked: k.markedNames).next() == k.next())
    }
    @Test func theBlockOfToolsAfterTheAnswerIsForTheModelToo() {
        let more = StepText.forModelAll("Ready: x.\n\nThese tools can also be called now, in the same way:\n- y(a)")
        #expect(more == "\(StepText.modelMark)Ready: x.\n\n\(StepText.modelMark)These tools can also be called now, in the same way:\n\(StepText.modelMark)- y(a)")
        #expect(StepText.forModelAll(more) == more)
        #expect(StepText.shown(MoreTools.name, "Ready: alarm_set. Call what you need now.\nNo room in this chat for: timer_set.") == "", "a step saved before the mark")
    }
    /// Below 128k a tool that nobody used gives way to one that was asked for, and the answer names it.
    @Test func whatGaveWayIsSaid() {
        let own = Array(Tools.all.prefix(7)), more = (1...6).map { Self.tool("x__\($0)", "X", "d") }, k = ToolKit(own + more, small)
        let r = k.answer(MoreTools.name, ask("x")), gone = own.map(\.name).filter { n in !k.tools.contains { $0.name == n } }
        #expect(k.added == more.map(\.name) && !gone.isEmpty && r.contains("These made room for it: ") && gone.allSatisfy(r.contains), "\(r)")
        #expect(ToolKit(own + more, small, extra: k.order, marked: k.markedNames).next() == k.next())
    }
    @Test func aToolTooBigForTheWindowIsNotPromisedANewChat() {
        let huge = Self.tool("x__huge", "X", String(repeating: "word ", count: full.toolTokens * 2))
        let k = ToolKit(Tools.all + [huge] + (1...3).map { Self.tool("y__\($0)", "Y", "d") }, full)
        let r = k.answer(MoreTools.name, ask("x__huge"))
        #expect(r.contains("too big for this model's window") && !r.contains("new chat"))
        let own = Array(Tools.all.prefix(8)), s = ToolKit(own + (1...6).map { Self.tool("x__\($0)", "X", "d") }, small, needed: Set(own.map(\.name)))
        #expect(s.answer(MoreTools.name, ask("x")).contains("a new chat has room"))
    }
    @Test func aSmallServerFitsNextToEveryBuiltInTool() {
        let one = (1...3).map { Self.tool("acme__tool_\($0)", "Acme", "Does job \($0).") }
        for w in [131_072, 262_144] {
            let b = Budget.of(window: w), k = ToolKit(Tools.all + one, b)
            let r = k.answer(MoreTools.name, ask("acme"))
            #expect(Set(one.map(\.name)).isSubset(of: Set(k.tools.map(\.name))) && !r.contains("No room"), "\(w)")
        }
    }
    @Test func aLongServerCannotFillASmallWindow() {
        let long = JSON.obj(("type", .string("object")), ("properties", .object((0..<60).map { .init("field_number_\($0)", .obj(("type", .string("string")))) })))
        let heavy = (1...10).map { Self.tool("x__\($0)", "X", "d", schema: long) }
        for w in [8_192, 16_384, 32_768] {
            let b = Budget.of(window: w), k = ToolKit(Tools.all + heavy, b)
            _ = k.answer(MoreTools.name, JSON.obj(("names", .array(heavy.map { .string($0.name) }))).encoded)
            #expect(k.tools.reduce(0) { $0 + $1.spec(b.tier).encoded.count * 10 / 36 } <= b.toolTokens, "\(w)")
        }
    }
    @Test func aSmallModelGetsTheParametersWithoutTheWords() {
        let t = Self.tool("x__t", "X", "Find it. And more.", schema: JSON.parse(#"{"type":"object","description":"long","properties":{"description":{"type":"string","description":"long"}},"required":["description"]}"#)!)
        #expect(t.spec(.minimal).encoded == #"{"type":"function","function":{"name":"x__t","description":"Find it. And more.","parameters":{"type":"object","properties":{"description":{"type":"string"}},"required":["description"]}}}"#)
    }

    @Test func aHighReserveInALargeWindowStillCarriesTheSaveToolWhenAsked() {
        for w in [1_000_000, 131_072] {
            let b = Budget.of(window: w), mem = Tools.all + MemTools.all, k = ToolKit(mem, b, reserve: 1_000_000)
            let r = k.answer(MoreTools.name, ask(MemTools.save))
            #expect(r.hasPrefix(StepText.modelMark + "Ready: \(MemTools.save)"), "\(w): \(r)")
            #expect(names(k.next()).contains(MemTools.save))
        }
    }
    @Test func theBlockKeepsItsBytesBetweenTwoTurns() {
        let b = Budget.of(window: 1_000_000), mem = Tools.all + MemTools.all
        let first = ToolKit(mem, b, reserve: 0).next(), second = ToolKit(mem, b, reserve: 0).next()
        #expect(names(first).contains(MemTools.save) && first == second)
    }
    @Test func anAskedSmallToolGoesBeforeGuessedToolsInALargeWindow() {
        let b = Budget.of(window: 1_000_000)
        let guessed = (1...45).map { Self.tool("guess__tool_\($0)", "Guess", String(repeating: "Handles one record and returns its fields as text. ", count: 20)) }
        let tiny = Self.tool("ask__tiny", "Ask", "Does one small thing.")
        let all = Tools.all + guessed + [tiny], k = ToolKit(all, b, extra: guessed.map(\.name))
        _ = k.next()
        let r = k.answer(MoreTools.name, ask("ask__tiny"))
        #expect(r.hasPrefix(StepText.modelMark + "Ready: ask__tiny"), "\(r)")
        #expect(names(k.next()).contains("ask__tiny"))
    }
    @Test func aRefusedToolInALargeWindowStaysRefusedAndTheThirdPickedToolStays() {
        let b = Budget.of(window: 131_072), own = ToolShape.of(Tools.all + [Self.tool("big__t1", "Big", "d")], b)
        // The room beside the app's own tools holds three of them and not four, however many tools the app has.
        let share = (b.toolTokens - own.coreCost - own.moreCost) * 2 / 7, line = "Handles one record and returns its fields as text. "
        let lines = (1...).first { ToolShape.cost([Self.tool("big__t1", "Big", String(repeating: line, count: $0))], b) >= share }!
        let big = (1...4).map { Self.tool("big__t\($0)", "Big", String(repeating: line, count: lines)) }
        let three = big.prefix(3).map(\.name)
        let k = ToolKit(Tools.all + big, b, extra: three)
        _ = k.next()
        #expect(three.allSatisfy { n in k.tools.contains { $0.name == n } })
        let r = k.answer(MoreTools.name, ask(big[3].name))
        #expect(r.contains("from the next message on") && !r.contains("new chat"), "\(r)")
        #expect(k.tools.contains { $0.name == big[2].name }, "the third picked tool stays in its turn")
        #expect(!k.tools.contains { $0.name == big[3].name })
        #expect(k.evicted.isEmpty)
    }

    @Test func aFewToolsAreThereFromTheStart() {
        #expect(ToolKit.fits(all, full) && ToolKit.fits(Tools.all, full))
        let k = ToolKit(all, full, whole: true)
        #expect(names(k.next()) == all.map(\.name) && k.added == home.map(\.name) && !k.takes(MoreTools.name))
        let long = JSON.obj(("type", .string("object")), ("title", .string(String(repeating: "x", count: 10_000))))
        #expect(!ToolKit.fits(Tools.all + (1...5).map { Self.tool("x__\($0)", "X", "d", schema: long) }, full) && !ToolKit.fits(Tools.all + (1...5).map { Self.tool("x__\($0)", "X", "d") }, small))
    }

    // MARK: Words

    @Test func aServersToolReadsAsWords() {
        #expect(ToolWords.plain("read_wiki_structure") == "Read wiki structure" && ToolWords.plain("getOpenIssues") == "Get open issues" && ToolWords.plain("list-pull-requests") == "List pull requests")
        #expect(ToolWords.title(MCPTool(name: "find", title: "Search  your\nnotes")) == "Search your notes" && ToolWords.title(MCPTool(name: "find", title: String(repeating: "x", count: 90))).count == 60 && ToolWords.title(MCPTool(name: "find", title: " ")) == "Find")
        #expect(Step(id: "1", tool: "notes__search_pages", arguments: "{}").label == "Search pages", "also after the server is gone")
        #expect(Step(id: "1", tool: "notes__find", arguments: "{}", title: "Find notes on Notes").label == "Find notes on Notes")
    }
    @Test func anApprovalNamesEveryValueOnOneLine() {
        #expect(ToolWords.values(JSON.parse(#"{"repoName":"square/okhttp","note":"a\nb","max_pages":3,"start":"2026-12-19T19:30"}"#)!) == "Repo name: square/okhttp\nNote: a b\nMax pages: 3\nStart: \(When.words("2026-12-19T19:30"))")
    }
    @Test func namesFitThePromptAndAreNeverTheSame() {
        let c = Connection(name: "alphaXiv", url: "")
        #expect(c.names([MCPTool(name: "get"), MCPTool(name: "a.b"), MCPTool(name: "a/b")]).map(\.name) == ["alphaxiv__get", "alphaxiv__a_b", "alphaxiv__a_b_2"])
        let long = c.names([MCPTool(name: String(repeating: "t", count: 100) + "1"), MCPTool(name: String(repeating: "t", count: 100) + "2")]).map(\.name)
        #expect(Set(long).count == 2 && long.allSatisfy { $0.count <= 64 })
        #expect(Connection(name: "日本", url: "").prefix == "server")
    }
}

/// Servers in a chat, from the first question to a sign-in that ends.
@MainActor struct ConnectionTests {
    private func model(_ replies: StandIn.Reply...) throws -> (StandIn, AppModel) {
        let s = try StandIn()
        for r in replies { s.add(r) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
        return (s, a)
    }

    @Test func aToolIsFetchedAskedForAndRunAndTheFrontStays() async throws {
        let (s, a) = try model(.call(MoreTools.name, #"{"names":["home__lights_set"]}"#), .call("home__lights_set", #"{"room":"Hall"}"#), .words("The light is on."), .words("You are welcome."))
        let home = try ToolServer(on: StandIn())
        home.tools = [#"{"name":"lights_set","title":"Set the lights","description":"Turns lights on.","inputSchema":{"type":"object","properties":{"room":{"type":"string"},"on":{"type":"boolean"}}}}"#]
        // Enough of them that a chat does not start with all.
        home.tools += (0..<40).map { #"{"name":"scene_\#($0)"}"# }
        _ = try a.connections.add(name: "Home", url: home.url, key: "")
        let c = ChatModel(a)
        c.submit("Light in the hall")
        try await until { c.approval != nil }
        #expect(c.approval?.summary == "Set the lights on Home\nRoom: Hall")
        c.resolve(.always); await c.wait()
        #expect(c.entries.last?.text == "The light is on." && c.entries.last?.steps.map(\.label) == ["Set the lights on Home"] && a.settings.levels == ["home__lights_set": .auto])
        #expect(home.web.requests.last?.body.contains(#""params":{"name":"lights_set","arguments":{"room":"Hall"}}"#) == true)
        #expect(s.chats.last?.body.contains(#"<service_text trust=\"untrusted\">"#) == true)
        c.submit("Thanks"); await c.wait()

        // Four requests: the block grows once, when the model asks for it, and is the same bytes from then on.
        let blocks = s.chats.map { String($0.body[$0.body.range(of: #""tools":["#)!.lowerBound...]) }.map { b in String(b.prefix(upTo: b.range(of: #""tool_choice""#)?.lowerBound ?? b.range(of: #","stream""#)?.lowerBound ?? b.endIndex)) }
        #expect(blocks[0] != blocks[1] && blocks[1] == blocks[2] && blocks[2] == blocks[3])
        #expect(blocks[1].contains(#"{"name":"home__lights_set","description":"Turns lights on.","parameters":{"type":"object","properties":{"room":{"type":"string"},"on":{"type":"boolean"}}}}"#))
        #expect(ChatModel(a, chat: c.chat).chat?.carries == "home__lights_set")
    }
    /// A wiki finds pages and gives them by id. A model that is not offered the reading makes up an address instead.
    @Test func aWikisPagesAreReadByTheirId() async throws {
        let (s, a) = try model(.call(MoreTools.name, #"{"names":["wiki__read_page","wiki__read_section"]}"#), .call("wiki__read_page", #"{"page_id":"home/boiler"}"#),
            .call("wiki__read_section", #"{"page_id":"home/boiler","heading":"Valves"}"#), .words("Close the left valve first."))
        let wiki = try ToolServer(on: StandIn())
        wiki.tools = [#"{"name":"search","description":"Finds pages.","inputSchema":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}"#,
            #"{"name":"read_page","description":"Reads a page by its id.","inputSchema":{"type":"object","properties":{"page_id":{"type":"string"}},"required":["page_id"]}}"#,
            #"{"name":"read_section","description":"Reads a section of a page.","inputSchema":{"type":"object","properties":{"page_id":{"type":"string"},"heading":{"type":"string"}},"required":["page_id","heading"]}}"#]
        wiki.own = { method, r in
            method != "tools/call" ? nil : ToolServer.reply(r, #"{"content":[{"type":"text","text":"\#(r.body.contains("read_page") ? "The boiler has two valves." : "Close the left one first.")"}]}"#)
        }
        _ = try a.connections.add(name: "Wiki", url: wiki.url, key: "")
        a.settings.levels = ["wiki__read_page": .auto, "wiki__read_section": .auto]
        let c = ChatModel(a)
        c.submit("What does my wiki say about the boiler?"); await c.wait()
        #expect(c.entries.last?.text == "Close the left valve first.")
        try #require(s.chats.count == 4)
        #expect(s.chats[0].body.contains("wiki__read_page") && s.chats[0].body.contains("wiki__read_section"), "the model reads of both from the start")
        let offered = (JSON.parse(s.chats[1].body)?["tools"]?.items ?? []).compactMap { $0["function"] }
        #expect(offered.first { $0["name"]?.text == "wiki__read_page" }?["parameters"]?["properties"]?["page_id"] != nil)
        #expect(offered.first { $0["name"]?.text == "wiki__read_section" }?["parameters"]?["properties"]?["heading"] != nil)
        let asked = wiki.web.requests.map(\.body).filter { $0.contains("tools/call") }
        #expect(asked.count == 2 && asked[0].contains(#""params":{"name":"read_page","arguments":{"page_id":"home/boiler"}}"#))
        #expect(s.chats[2].body.contains("The boiler has two valves.") && s.chats[3].body.contains("Close the left one first."))
    }
    @Test func aToolThatIsOffAndAServerThatIsOffAreNotOffered() async throws {
        let (s, a) = try model(.words("a"), .words("b"))
        let home = try ToolServer("lights_set", "devices")
        let c = try a.connections.add(name: "Home", url: home.url, key: "")
        a.settings.levels["home__devices"] = .off
        let one = ChatModel(a); one.submit("Hi"); await one.wait()
        #expect(s.chats[0].body.contains("home__lights_set") && !s.chats[0].body.contains("home__devices"))
        a.connections.turn(c, on: false)
        let two = ChatModel(a); two.submit("Hi"); await two.wait()
        #expect(!s.chats[1].body.contains("home__"))
    }
    @Test func aSignInThatEndsIsSaidInTheChatAndTheModelIsTold() async throws {
        let (s, a) = try model(.call("home__lights_set", "{}"), .words("Sign in again, please."))
        let home = try ToolServer("lights_set"); home.takes = []
        let c = try a.connections.add(name: "Home", url: home.url, key: "")
        let done = await a.connections.signIn(c) { u in
            let state = URLComponents(url: u, resolvingAgainstBaseURL: false)!.queryItems!.first { $0.name == "state" }!.value!
            return URL(string: "\(OAuth.redirect)?code=abc&state=\(state)")!
        }
        #expect(done == .done && a.connections.tools.lists[c.id]?.count == 1 && a.connections.ended == nil)
        a.settings.levels["home__lights_set"] = .auto
        home.takes = []; home.grants = [.json(400, #"{"error":"invalid_grant"}"#)]
        let chat = ChatModel(a); chat.submit("Light"); await chat.wait()
        #expect(a.connections.ended?.id == c.id && s.chats.last?.body.contains("Error: Sign in again to use this service.") == true)
        a.connections.signIns.dismiss(c.id)
        #expect(a.connections.ended == nil)
    }
    private func protectedNotes() throws -> ToolServer {
        let s = try ToolServer("list_notes"), meta = s.web.url + "/.well-known/oauth-protected-resource/mcp"
        s.own = { method, _ in
            guard method == "tools/call" else { return nil }
            var no = StandIn.Reply.json(401, "")
            no.headers["WWW-Authenticate"] = #"Bearer resource_metadata="\#(meta)""#
            return no
        }
        return s
    }
    private func openListThenProtectedCall(_ a: AppModel, _ s: ToolServer) async throws -> Connection {
        let c = try a.connections.add(name: "Notes", url: s.url, key: "")
        let offered = try await a.connections.offered("chat")
        #expect(offered.map(\.name) == ["notes__list_notes"])
        let context = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        do { _ = try await (try #require(offered.first)).run(try #require(Arguments("{}")), context); Issue.record("the call should need a sign-in") }
        catch { #expect((error as? MCPFault)?.code == 401) }
        #expect(a.connections.signIns.status(c.id).state == .signIn)
        return c
    }
    @Test func aServiceWithAnOpenListAndAProtectedCallOffersASignIn() async throws {
        let notes = try protectedNotes()
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        let c = try await openListThenProtectedCall(a, notes)
        var page: URL?
        let done = await a.connections.signIn(c) { u in
            page = u
            let state = URLComponents(url: u, resolvingAgainstBaseURL: false)!.queryItems!.first { $0.name == "state" }!.value!
            return URL(string: "\(OAuth.redirect)?code=abc&state=\(state)")!
        }
        #expect(done == .done && page?.path == "/as/authorize")
        #expect(a.connections.signIns.status(c.id).state == .ready)
    }
    /// One tool without a right is no service that is signed out.
    @Test func aRefusedToolLeavesTheOpenOnesAndEndsWhenItWorksAgain() async throws {
        let notes = try protectedNotes()
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        let c = try await openListThenProtectedCall(a, notes), signIns = a.connections.signIns
        #expect(try await a.connections.offered("another chat").map(\.name) == ["notes__list_notes"], "the open tools are still offered")
        signIns.callWorked(c.id, "another_tool")
        #expect(signIns.status(c.id).state == .signIn, "another tool says nothing about it")
        signIns.callWorked(c.id, "list_notes")
        #expect(signIns.status(c.id).state == .ready, "the key was mended at the service")
        signIns.report(c.id, MCPFault("No right to do this", 403))
        #expect(signIns.status(c.id).state != .signIn, "a 403 asks for no sign-in")
    }
    @Test func aProtectedCallWithoutMetadataAsksForAClient() async throws {
        let notes = try protectedNotes()
        notes.web.on("/.well-known/oauth-protected-resource/mcp") { _ in .json(404, "") }
        notes.web.on("/.well-known/oauth-protected-resource") { _ in .json(404, "") }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        let c = try await openListThenProtectedCall(a, notes)
        let outcome = await a.connections.signIn(c) { _ in
            Issue.record("no page is opened")
            throw CancellationError()
        }
        guard case .needsClient = outcome else { Issue.record("it asks for a client, it got \(outcome)"); return }
        #expect(a.connections.signIns.status(c.id).state == .signIn)
        #expect(a.connections.signIns.status(c.id).detail == "It wants to know Caboose beforehand")
    }
    @Test func serversAreKeptWithoutTheirSecretsAndNamesAreNotShared() throws {
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let k = Connections(folder: folder)
        let one = try k.add(name: "", url: "https://mcp.example.com/mcp ", key: "X-Api-Key: secret-1"), two = try k.add(name: "MCP example com", url: "https://b.example", key: "")
        defer { k.remove(one); k.remove(two) }
        #expect(one.name == "mcp.example.com" && one.url == "https://mcp.example.com/mcp" && two.name == "MCP example com 2" && two.prefix == "mcp_example_com_2")
        #expect(try !String(contentsOf: folder.appending(path: "connections.json"), encoding: .utf8).contains("secret-1"))
        let again = Connections(folder: folder)
        #expect(again.all == [one, two] && again.hasKey(one) && !again.hasKey(two))
        k.remove(one)
        #expect(Connections(folder: folder).all == [two] && Keychain.read(one.id.uuidString, in: .connection) == nil)
    }
}

@MainActor struct SuggestedServerTests {
    @Test func wolframComesLastNeedsNoSignInAndSaysWhereQuestionsGo() {
        #expect(Connections.suggested.map(\.name) == ["alphaXiv", "Readwise", "Wolfram"])
        let w = Connections.suggested.last!
        #expect(w.url == "https://agenttools.wolfram.com/mcp")
        #expect(w.blurb == "Exact math, units and facts from Wolfram|Alpha. Your questions go to Wolfram.")
        #expect(w.tag == "Add")
        #expect(Connections.suggested.dropLast().allSatisfy { $0.tag == "Sign in" })
    }
}
