import Foundation
import Testing
@testable import Caboose

/// The order question from backlog #26 against a stand-in model server and an invented Leipzig trip folder.
@MainActor struct OrderQuestionTests {
    private func bench(_ server: StandIn) throws -> (AppModel, Folder) {
        let a = AppModel(store: try .saved(at: .temporaryDirectory.appending(path: UUID().uuidString)), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: server.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: server.url), chatModel: "auto")
        let f = Folder(name: "Leipzig trip", at: .now)
        f.code = 7; f.state = .kept
        f.mails = [FolderMail(id: 1, box: 1, uid: 1, sender: "hotel@leipzig.example", name: "Hotel", subject: "Leipzig stay", at: .now, text: "Your room in Leipzig is booked.")]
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

    /// Turn one asks for an order update. The folder tool lists the folders and does not read the Leipzig trip folder or attach the chat to it.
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
        #expect(listed.contains("These are the user's folders.") && listed.contains("Leipzig trip"))
        #expect(!listed.contains("Your room in Leipzig is booked.") && !listed.contains("email_data id=\"f7\""))
        #expect(!c.entries.contains { $0.kind == .folder })
        #expect(c.about == nil && FolderChats.of(c.chat?.id, a.links) == nil)
        #expect(!(second.contains("The user is in a chat about this folder")))
        c.submit("I think the tracking number was in a non PayPal email."); await c.wait()
        let third = try #require(server.chats.last?.body)
        #expect(!third.contains("The user is in a chat about this folder") && !third.contains("Leipzig trip folder doesn't"))
        #expect(a.store.folder(f.id)?.mails.map(\.text) == ["Your room in Leipzig is booked."])
        await a.folders.look(f.id).value
    }
}
