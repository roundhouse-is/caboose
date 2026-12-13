import Foundation
import Testing
@testable import Caboose

/// What a person reads when something goes wrong, and who wrote an answer. See docs/design/plain-words.md.
@MainActor struct WordsTests {
    @Test func onlyASentenceOfTheServerIsQuoted() {
        #expect(Reason.quote("Not enough memory") == " It said: Not enough memory." && Reason.quote(" Three hours are over. ") == " It said: Three hours are over.")
        for s in ["", "{\"error\":1}", "<html>", "Traceback (most recent call last)", "ValueError: bad", "max_tokens is too large", "std::bad_alloc", "model.run() failed", "see https://a.example", "a\nb", "[1, 2]", String(repeating: "a", count: 301)] { #expect(Reason.quote(s) == "", "\(s)") }
    }
    @Test func wordsForADeveloperDoNotReachTheScreen() {
        #expect(URLError(.badServerResponse).told("It did not work.") == "It did not work." && NSError(domain: "EKErrorDomain", code: 1).told("No.") == "No.")
        #expect(ToolFault("Nothing to remember.").told("No.") == "Nothing to remember." && MCPFault.slow.told("No.") == "The service did not answer in time.")
    }
    /// The screen says that it did not work. The model gets the reason and answers with it.
    @Test func whatAToolServerSaysIsForTheModelOnly() async throws {
        let server = try StandIn(.call("bank__inbox", "{}"), .words("The mailbox is full.")), bank = try ToolServer("inbox")
        bank.own = { method, r in method == "tools/call" ? ToolServer.reply(r, #"{"isError":true,"content":[{"type":"text","text":"QuotaExceededError: mailbox 12 is full"}]}"#) : nil }
        let a = AppModel(store: try .saved(at: .temporaryDirectory.appending(path: UUID().uuidString)), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: server.url), chatModel: "auto")
        _ = try a.connections.add(name: "Bank", url: bank.url, key: "")
        a.settings.autoMode = true
        let c = ChatModel(a); c.submit("Look"); await c.wait()
        let step = try #require(c.entries.last?.steps.first)
        #expect(step.state == .failed && step.result == "It did not work.")
        #expect(server.chats.last?.body.contains("Error: QuotaExceededError: mailbox 12 is full") == true)
    }
    @Test func whoWroteAnAnswerIsSaidOnRequest() {
        func entry(_ model: String?, _ asked: String?) -> Entry { let e = Entry(order: 0, role: .assistant, text: "x"); e.model = model; e.asked = asked; return e }
        let other = entry("qwen-27b", "fast")
        #expect(other.foot == "qwen-27b" && other.about == "Written by qwen-27b. Caboose asked your server for fast, and the server chose this model.")
        for e in [entry("a", "a"), entry(nil, "a"), entry("a", nil), entry("mistral-large", "mistral/mistral-large"), entry("a/b", "openrouter/auto")] { #expect(e.about == nil) }
    }
}
