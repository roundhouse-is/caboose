import Foundation
import SwiftData
import Testing
@testable import Caboose

@MainActor struct KeptTests {
    private let mail = "Your verification code is 482913. Lunch on Friday?"

    /// `kept.json` says what stays of a result. The Android app runs the same cases.
    @Test func whatStaysIsTheSameInBothApps() throws {
        let rows = try #require(vectors("kept").items)
        #expect(rows.count == 20)
        for r in rows {
            let tool = try #require(r["tool"]?.text), says = try #require(r["says"]?.text), kept = try #require(r["kept"]?.text)
            let once = Kept.result(tool == "server" ? "bank__inbox" : tool, says)
            #expect(once == kept)
            #expect(Kept.result("bank__inbox", Kept.result("bank__inbox", says)) == Kept.result("bank__inbox", says), "twice is once")
        }
    }
    @Test func everyToolOfTheAppIsThoughtAbout() { #expect(Set(Tools.all.map(\.name)) == Kept.whole.union(Kept.gone.keys).union(Kept.blanked) && Kept.whole.isDisjoint(with: Kept.gone.keys) && Kept.whole.isDisjoint(with: Kept.blanked)) }
    /// `kept-asked.json` says what stays of the arguments of a call. The Android app runs the same cases.
    @Test func whatWasAskedOfAServerFollowsTheSameRules() throws {
        let rows = try #require(vectors("kept-asked").items)
        #expect(rows.count == 9)
        for r in rows {
            let tool = r["tool"]?.text == "server" ? "bank__inbox" : r["tool"]?.text ?? "", asks = try #require(r["asks"]?.text)
            let s = Kept.saved(Step(id: "1", tool: tool, arguments: asks, result: ""))
            #expect(s.arguments == r["kept"]?.text)
            #expect(Kept.saved(s) == s, "twice is once")
        }
    }
    @Test func noStepReachesTheStoreAsItWas() throws {
        let e = Entry(order: 0, role: .assistant, text: "The code is 482913.")
        e.steps = [Step(id: "1", tool: "bank__inbox", arguments: "{}", state: .done, result: mail), Step(id: "2", tool: "web_search", arguments: "{}", state: .failed, result: "Offline.")]
        let raw = String(decoding: try #require(e.stepData), as: UTF8.self)
        #expect(!raw.contains("482913") && raw.contains("Lunch on Friday?") && raw.contains("Offline."))
        #expect(e.text == "The code is 482913.", "the words of the thread are never touched")
    }
    /// The word that tells it is a code can stand after the part of a result that is shown.
    @Test func aCodeIsFoundInTheWholeResult() async throws {
        let server = try StandIn(), bank = try ToolServer("inbox")
        // The only word that tells it is a code comes near the end.
        let long = "482913 " + String(repeating: "x ", count: 300) + "code: 482913"
        bank.own = { method, r in method == "tools/call" ? ToolServer.reply(r, #"{"content":[{"type":"text","text":"\#(long)"}]}"#) : nil }
        let a = AppModel(store: try .saved(at: .temporaryDirectory.appending(path: UUID().uuidString)), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: server.url), chatModel: "auto")
        _ = try a.connections.add(name: "Bank", url: bank.url, key: "")
        a.settings.autoMode = true
        server.add(.call("bank__inbox", "{}")); server.add(.words("Done."))
        let c = ChatModel(a); c.submit("Look"); await c.wait()
        let step = try #require(c.entries.last?.steps.first)
        #expect(step.state == .done && step.result.hasPrefix("[not kept] x"))
        #expect(server.chats.last?.body.contains("482913") == true, "the model still reads all of it")
    }
    @Test func oldChatsAreCleanedOnce() async throws {
        let name = "kept-\(UUID().uuidString)", defaults = try #require(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        let store = try Store.temporary()
        func old(_ text: String) throws -> Entry {
            let e = Entry(order: 0, role: .assistant, text: "The code is 482913.")
            e.stepData = try JSONEncoder().encode([Step(id: "1", tool: "bank__inbox", arguments: "{}", state: .done, result: text)])
            store.context.insert(e)
            return e
        }
        let a = try old(mail), b = try old("Nothing new."), was = b.stepData, broken = Entry(order: 0, role: .assistant, text: "x")
        broken.stepData = Data("{broken".utf8); store.context.insert(broken)
        try store.context.save()
        await store.cleanSteps(defaults)
        #expect(a.steps.first?.result == "Your verification code is [not kept]. Lunch on Friday?" && a.text == "The code is 482913.")
        #expect(b.stepData == was && broken.stepData == Data("{broken".utf8))
        a.stepData = try JSONEncoder().encode([Step(id: "1", tool: "bank__inbox", arguments: "{}", state: .done, result: mail)])
        await store.cleanSteps(defaults)
        #expect(a.steps.first?.result == mail, "only once")
    }
    /// What the model is sent again was saved by earlier rules too, also in chats that were cleaned before.
    @Test func keptRoundsAreCleanedOnceMore() async throws {
        let name = "kept-\(UUID().uuidString)", defaults = try #require(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        defaults.set(true, forKey: "stepsCleaned1")
        let store = try Store.temporary(), e = Entry(order: 0, role: .user, text: "Log in"), same = Entry(order: 1, role: .user, text: "Trains?"), broken = Entry(order: 2, role: .user, text: "x")
        let web = KeptCall(id: "2", name: "web_search", arguments: "{}", result: "Trains.")
        e.kept = KeptTurn(rounds: [KeptRound("Looking.", [KeptCall(id: "1", name: "bank__login", arguments: #"{"db_password":"a b"}"#, result: #"{"secret":"x y z"}"#), web])])
        same.kept = KeptTurn(rounds: [KeptRound("", [web])]); broken.keptData = Data("{broken".utf8)
        let was = same.keptData
        for n in [e, same, broken] { store.context.insert(n) }
        try store.context.save()
        await store.cleanSteps(defaults)
        #expect(e.kept == KeptTurn(rounds: [KeptRound("Looking.", [KeptCall(id: "1", name: "bank__login", arguments: #"{"db_password":"[not kept]"}"#, result: #"{"secret":"[not kept]"}"#), web])]))
        #expect(same.keptData == was && broken.keptData == Data("{broken".utf8))
    }
}
