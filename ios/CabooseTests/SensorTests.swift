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
    @Test func whereEveryToolIsThereNobodyIsAsked() async throws {
        let (s, _, c, home) = try await chat(2, .words("It is on."))
        c.submit("Mach das Licht an"); await c.wait()
        #expect(asked(s).isEmpty && blocks(s).first?.contains(#""name":"home__lights_set""#) == true)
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
