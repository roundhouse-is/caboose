import Foundation
import Testing
@testable import Caboose

/// `tool-probe.json` is shared with the Android app. A stand-in server checks the three model behaviours.
struct ModelCheckTests {
    private func cases() throws -> [JSON] {
        try #require(vectors("tool-probe")["cases"]?.items)
    }
    private func check(_ c: JSON) throws -> ModelCheck {
        let o = try #require(c["check"])
        return ModelCheck(tools: try #require(o["tools"]?.text), json: o["json"]?.flag ?? false, photo: try #require(o["photo"]?.text))
    }
    private func list(_ c: JSON, _ result: ModelCheck) throws -> ModelList {
        let model = try #require(c["model"]?.text), listed = try #require(c["listed"])
        var row = ServerModel(id: model)
        row.tools = listed["tools"]?.flag; row.vision = listed["vision"]?.flag
        var list = ModelList(models: [row], url: "http://127.0.0.1:1")
        list.checks = [model: result]
        return list
    }

    @Test func plainLinesAndSelfHelpSummaryMatchTheSharedCases() throws {
        let all = try cases()
        #expect(!all.isEmpty)
        for c in all {
            let got = try check(c), name = try #require(c["name"]?.text)
            #expect(got.lines == (c["lines"]?.items ?? []).compactMap(\.text), "\(name) lines")
            #expect(got.summary == c["summary"]?.text, "\(name) summary")
        }
    }

    @Test func aMeasuredCheckBeatsTheListAndHidesOrOffersFeatures() throws {
        for c in try cases() {
            let name = try #require(c["name"]?.text), model = try #require(c["model"]?.text)
            let got = try check(c), l = try list(c, got), caps = Caps.of(l, chatModel: model), want = try #require(c["caps"])
            #expect(caps.tools == want["tools"]?.flag, "\(name) tools")
            #expect(caps.research == want["research"]?.flag, "\(name) research")
            #expect(caps.vision == want["vision"]?.flag, "\(name) vision")
            #expect(caps.visionKnown == want["visionKnown"]?.flag, "\(name) visionKnown")
            #expect((!caps.native && caps.tools) == (c["words"]?.flag ?? false), "\(name) words")
        }
    }

    @Test func aModelThatCallsToolsIsMeasuredYes() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") { return .call("probe_value", #"{"value":"ok"}"#) }
            if r.body.contains("image_url") { return .words("red") }
            return .words(#"{"ok": true}"#)
        }
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "lantern-call", list: nil)
        let want = try check(try #require(cases().first { $0["name"]?.text == "calls_tools" }))
        #expect(got.tools == want.tools && got.json == want.json && got.photo == want.photo)
        #expect(s.chats.count == 3)
        #expect(s.chats[0].body.contains("probe_value") && s.chats[2].body.contains("image_url"))
    }

    @Test func aModelThatWritesTheCallAsTextIsMeasuredText() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") { return .words(#"probe_value(value="ok")"#) }
            if r.body.contains("image_url") { return .words("red") }
            return .words(#"{"ok": true}"#)
        }
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "harbor-text", list: nil)
        let want = try check(try #require(cases().first { $0["name"]?.text == "writes_call_as_text" }))
        #expect(got.tools == want.tools && got.json == want.json && got.photo == want.photo)
    }

    @Test func aModelThatRefusesIsMeasuredNoAndHidesTools() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") { return .json(400, #"{"error":{"message":"tools are not supported"}}"#) }
            if r.body.contains("image_url") { return .json(400, #"{"error":{"message":"image input is not supported"}}"#) }
            return .words("I can answer only in words.")
        }
        var row = ServerModel(id: "copper-refuse")
        row.tools = true; row.vision = true
        let list = ModelList(models: [row], url: s.url)
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "copper-refuse", list: list)
        let want = try check(try #require(cases().first { $0["name"]?.text == "refuses" }))
        #expect(got.tools == want.tools && got.json == want.json && got.photo == want.photo)
        let caps = Caps.of(list.merging(ModelCheck(tools: got.tools, json: got.json, photo: got.photo), for: "copper-refuse"), chatModel: "copper-refuse")
        #expect(!caps.tools && !caps.research && !caps.vision)
    }

    @Test func aListThatSaysNoPhotoSkipsThePhotoRequest() async throws {
        let s = try StandIn()
        s.on("/v1/chat/completions") { r in
            if r.body.contains("\"tools\"") { return .call("probe_value", #"{"value":"ok"}"#) }
            return .words(#"{"ok": true}"#)
        }
        var row = ServerModel(id: "delta-unknown")
        row.vision = false
        let list = ModelList(models: [row], url: s.url)
        let got = await ToolCheck.check(server: Server(url: s.url, key: "k"), model: "delta-unknown", list: list)
        let want = try check(try #require(cases().first { $0["name"]?.text == "server_says_no_photo" }))
        #expect(got.tools == want.tools && got.json == want.json && got.photo == want.photo)
        #expect(s.chats.count == 2 && !s.chats.contains { $0.body.contains("image_url") })
    }

    @Test func storingACheckLetsCapsUseItOverTheList() async throws {
        let app = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        let url = "http://127.0.0.1:1"
        var row = ServerModel(id: "lantern-call")
        row.tools = true; row.vision = true
        let list = ModelList(models: [row], url: url)
        try app.connect(url: url, key: "k", list: list, chatModel: "lantern-call")
        #expect(app.caps.tools && app.caps.research && app.caps.vision)
        let no = ModelCheck(tools: ModelCheck.refused, json: false, photo: ModelCheck.refused)
        app.recordCheck("lantern-call", no, on: app.settings.of(.chat))
        #expect(app.states[url].list?.check("lantern-call") == no)
        #expect(!app.caps.tools && !app.caps.research && !app.caps.vision)
        let check = ModelCheck(tools: ModelCheck.yes, json: true, photo: ModelCheck.yes)
        app.recordCheck("lantern-call", check, on: app.settings.of(.chat))
        #expect(app.caps.tools && app.caps.research && app.caps.vision && app.caps.visionKnown)
        let next = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try next.connect(url: url, key: "k", list: try #require(app.states[url].list), chatModel: "lantern-call")
        #expect(next.caps.tools && next.caps.vision)
    }
}

private extension ModelList {
    func merging(_ check: ModelCheck, for model: String) -> ModelList {
        var l = self
        l.checks = (l.checks ?? [:]).merging([model: check]) { $1 }
        return l
    }
}
