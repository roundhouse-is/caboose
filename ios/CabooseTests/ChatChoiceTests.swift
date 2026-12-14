import Foundation
import Testing
@testable import Caboose

/// `auto` is a habit of some servers. Where it is missing and nobody chose it, it is not a model that is gone. The cases are those of
/// ChatModelTest on Android.
@MainActor struct ChatChoiceTests {
    private let home = "http://home.example"
    private func list(_ ids: String..., at url: String) -> ModelList { ModelList(models: ids.map { ServerModel(id: $0) }, roundhouse: false, url: url) }

    @Test func theSharedCases() throws {
        for c in try #require(vectors("chat-models")["cases"]?.items) {
            func said(_ k: String) -> String { c[k]?.text ?? "" }
            let name = Comment(rawValue: said("name")), url = said("address"), list = c["list"] ?? .null, chosen = said("chosen")
            let typed = c["typed"]?.items?.compactMap(\.text) ?? []
            let models: ModelList? = list == .null ? nil : list == .string("none") ? self.list(at: url) : ModelList.parse(Data(list.encoded.utf8), url: url)
            let found: Checked? = models.map { $0.models.isEmpty ? list == .string("none") ? .noList : .empty : .listed($0) }
            let a = try fresh()
            try a.connect(url: url, key: "", list: models, chatModel: nil)
            a.settings.jobs["chat"] = JobPick(model: AppModel.kept(.chat, chosen, at: url, typed: typed.contains(chosen)) ?? "")
            #expect(a.model(.chat) == said("model"), name)
            let line = switch said("says") { case "choose": "Choose a chat model for \(a.serverName)."; case "gone": "Your server does not list \(chosen)."; default: String?.none }
            #expect(a.chatModelGone == line, name)
            #expect(a.asksChat(at: url, found) == (c["asks"] == .bool(true)), name)
        }
    }
    @Test func whatNobodyChoseIsNeverSent() async throws {
        let s = try StandIn(), a = try fresh()
        s.add(.words("Hi."))
        try a.connect(url: s.url, key: "", list: list("b", "a", at: s.url), chatModel: nil)
        await #expect(throws: ToolFault.self) { for try await _ in a.server.chat(ChatRequest(model: a.model(.chat), messages: [], session: "t", maxOut: 10)) {} }
        #expect(s.chats.isEmpty)
        try a.connect(url: s.url, key: "", list: list("b", at: s.url), chatModel: nil)
        let c = ChatModel(a)
        c.submit("Hello"); await c.wait()
        #expect(s.chats.count == 1 && s.chats[0].body.contains(#""model":"b""#))
        #expect(a.settings.jobs.isEmpty, "the only model is no choice")
        try a.connect(url: s.url, key: "", list: list("b", "a", at: s.url), chatModel: nil)
        #expect(a.model(.chat).isEmpty, "a second one came")
    }
    @Test func aChoiceIsKeptAndAGuessIsNot() throws {
        let a = try fresh()
        try a.connect(url: home, key: "", list: list("auto", "b", at: home), chatModel: nil)
        a.choose(.chat, "auto")
        #expect(a.settings.jobs.isEmpty)
        a.choose(.chat, "b")
        #expect(a.settings.jobs == ["chat": JobPick(model: "b")])
        try a.connect(url: "http://new.example", key: "", list: list("b", "a", at: "http://new.example"), chatModel: nil)
        #expect(a.model(.chat).isEmpty, "it was chosen for the other server")
    }
    /// Android writes the usual name down when it was picked from a list. It is a choice only where somebody typed it.
    @Test func aBackupSaysWhetherAutoWasTyped() async throws {
        let a = try fresh(), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).cbk")
        try a.connect(url: home, key: "", list: list(at: home), chatModel: "auto")
        var make = BackupMake(a), doc = make.doc(keys: false)
        #expect(doc.jobs?["chat"]?.model == "auto" && doc.modelServers?.first?.typed?.map(\.model) == ["auto"])
        for typed in [true, false] {
            if !typed { doc.modelServers?[0].typed = nil }
            let b = try fresh()
            try await BackupFile.write(JSONEncoder().encode(doc), doc.header, [], pass: "", to: file)
            _ = try await BackupRestore.run(b, file, pass: "")
            try b.connect(url: home, key: "", list: list("b", "a", at: home), chatModel: nil)
            #expect(b.model(.chat) == (typed ? "auto" : "") && b.chatModelGone?.hasPrefix("Choose ") == (typed ? nil : true))
        }
        // The only model that stands in is no choice either.
        try a.connect(url: "http://new.example", key: "", list: list("b", at: "http://new.example"), chatModel: nil)
        make = BackupMake(a); doc = make.doc(keys: false)
        #expect(a.model(.chat) == "b" && doc.chatModel == "auto" && doc.jobs?["chat"] == nil)
    }
}
