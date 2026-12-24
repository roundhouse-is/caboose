import Foundation
import Testing
@testable import Caboose

/// The order question from backlog #26 against a stand-in model server and an invented Harrowmere trip folder.
@MainActor struct OrderQuestionTests {
    private func bench(_ server: StandIn) throws -> (AppModel, Folder) {
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: server.url), chatModel: "auto")
        let f = Folder(name: "Harrowmere trip", at: .now)
        f.code = 7; f.state = .kept
        f.mails = [FolderMail(id: 1, box: 1, uid: 1, sender: "hotel@harrowmere.example", name: "Hotel", subject: "Harrowmere stay", at: .now, text: "Your room in Harrowmere is booked.")]
        a.store.context.insert(f); a.store.number(f); try a.store.context.save()
        return (a, f)
    }

    /// With a mailbox connected, the read mail tools are in the first tool block and the prompt says reads need no permission.
    @Test func readMailToolsAreThereFromTheFirstTurn() async throws {
        let server = try StandIn(), (a, _) = try bench(server)
        try a.mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "127.0.0.1", smtp: "127.0.0.1")), "pw")
        server.on("/v1/chat/completions") { _ in .words("I can read your mail.") }
        let c = ChatModel(a)
        c.submit("What's the latest update on my Fjellbrook order 2048?"); await c.wait()
        let body = try #require(server.chats.first?.body), json = JSON.parse(body)
        let names = (json?["tools"]?.items ?? []).compactMap { $0["function"]?["name"]?.text }
        let system = try #require(json?["messages"]?.items?.first?["content"]?.text)
        #expect(names.contains("email_search") && names.contains("email_read"))
        #expect(system.contains("Reading mail, calendars, web pages or files needs no permission"))
        #expect(body.contains("Read one email by id, or one attachment of it, without asking"))
    }

    /// Turn one asks for an order update. The folder tool lists the folders and does not read the Harrowmere trip folder or attach the chat to it.
    @Test func anUnmatchedFolderIsNeverReadOrAttached() async throws {
        let server = try StandIn(), (a, f) = try bench(server)
        server.on("/v1/chat/completions") { r in
            let last = JSON.parse(r.body)?["messages"]?.items?.last
            return last?["role"]?.text == "tool" ? .words("No folder is about that order.") : .call("folder", #"{"action":"read"}"#)
        }
        let c = ChatModel(a)
        c.submit("What's the latest update on my Proshop purchase of the RTX Pro 2000?"); await c.wait()
        let first = try #require(server.chats.first?.body), second = try #require(server.chats.dropFirst().first?.body)
        #expect(first.contains(#""name":"folder""#))
        let listed = try #require(JSON.parse(second)?["messages"]?.items?.last?["content"]?.text)
        #expect(listed.contains("These are the user's folders:") && listed.contains("Harrowmere trip"))
        #expect(!listed.contains("Your room in Harrowmere is booked.") && !listed.contains("email_data id=\"f7\""))
        #expect(!c.entries.contains { $0.kind == .folder })
        #expect(c.about == nil && FolderChats.of(c.chat?.id, a.links) == nil)
        #expect(!(second.contains("The user is in a chat about this folder")))
        c.submit("I think the tracking number was in a non PayPal email."); await c.wait()
        let third = try #require(server.chats.last?.body)
        #expect(!third.contains("The user is in a chat about this folder") && !third.contains("Harrowmere trip folder doesn't"))
        #expect(a.store.folder(f.id)?.mails.map(\.text) == ["Your room in Harrowmere is booked."])
        await a.folders.look(f.id).value
    }

    /// A look for a folder that finds none leads on to the mail in the same turn, not to a question. The stand-in does what the result says.
    @Test func aFolderThatIsNotThereLeadsToTheMailAtOnce() async throws {
        let server = try StandIn(), (a, _) = try bench(server)
        try a.mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "127.0.0.1", smtp: "127.0.0.1")), "pw")
        server.on("/v1/chat/completions") { r in
            let all = JSON.parse(r.body)?["messages"]?.items ?? [], results = all.filter { $0["role"]?.text == "tool" }
            guard let last = results.last?["content"]?.text else { return .call("folder", #"{"action":"read","name":"graphics card"}"#) }
            if results.count > 1 { return .words("I could not reach your mailbox.") }
            return last.contains("look in their mail now") && last.contains("do not ask first") ? .call("email_search", #"{"from":"shop.example"}"#) : .words("Do you want me to search your emails?")
        }
        let c = ChatModel(a)
        c.submit("What's the latest update on my graphics card order?"); await c.wait()
        #expect(server.chats.count == 3 && c.approval == nil, "folder, mail, answer")
        #expect(c.entries.last?.text == "I could not reach your mailbox." && !c.entries.contains { $0.kind == .folder })
    }
}
