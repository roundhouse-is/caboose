import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Where the mails go that a person picked by hand, and what Undo takes back.
@MainActor struct MailsAddedTests {
    /// What the desks still do after a test is over needs its app.
    private static var apps: [AppModel] = []
    private func makeApp() throws -> (AppModel, Mailbox) {
        let app = AppModel(store: try Store.temporary(), defaults: UserDefaults(suiteName: "mails-added-\(UUID().uuidString)")!, secrets: Secrets(saved: false))
        Self.apps.append(app)
        _ = try app.mail.keep(Mailbox("me@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        return (app, try #require(app.mail.all.first))
    }
    private let order = Mail(uid: 1, from: "orders@voltwerk.example", name: "Voltwerk", to: "me@example.test", subject: "Your order VW-418833", date: .now.addingTimeInterval(-60), id: "<1@voltwerk.example>", unread: true,
                             parsed: Parsed(text: "Thank you for your order.\nOrder number: VW-418833\nNimbus mini PC N5  229.00 EUR\nTotal 229.00 EUR"))
    private let chat = Mail(uid: 2, from: "jonas@post.example", name: "Jonas Müller", to: "me@example.test", subject: "Which one did you take?", date: .now.addingTimeInterval(-90), id: "<2@post.example>", unread: true, parsed: Parsed(text: "Was it the small one?"))
    private static let read = #"{"kind":"order","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"ordered","words":"Thank you for your order.","items":[{"name":"Nimbus mini PC N5","qty":1,"amount":"229.00 EUR"}],"paid":{"amount":"229.00 EUR"}}"#

    @Test func anOrderAddedToYourShoppingBecomesAnOrderAndUndoTakesItAway() async throws {
        let (app, box) = try makeApp(), shopping = app.shop.openOrCreateShopping()
        app.shop.lookAsk = { _, words in words.contains("VW-418833") ? Self.read : #"{"kind":"none"}"# }
        let a = try await MailsAdded.into(app, shopping, [(box.id, order), (box.id, chat)])
        #expect(a.line == "Added 1 order"); #expect(a.any)
        let made = try #require(app.store.orderPages(parent: shopping.id).first)
        #expect(made.1.number == "VW-418833"); #expect(made.0.mails.map(\.messageId) == [order.id])
        #expect(shopping.mails.filter { $0.place == .inside }.map(\.messageId) == [chat.id], "what is no order stays under Mails")
        a.undo.forEach { $0() }
        #expect(app.store.orderPages(parent: shopping.id).filter { $0.0.state == .kept }.isEmpty); #expect(shopping.mails.allSatisfy { $0.place != .inside })
    }
    @Test func withoutTheServerTheMailIsKeptAndItSaysSo() async throws {
        let (app, box) = try makeApp(), shopping = app.shop.openOrCreateShopping()
        app.shop.lookAsk = { _, _ in throw URLError(.cannotConnectToHost) }
        let a = try await MailsAdded.into(app, shopping, [(box.id, order)])
        #expect(a.line == "Added 1 mail. \(MailsAdded.notRead)"); #expect(shopping.mails.count == 1)
    }
    @Test func aMailThatIsInTheFolderAlreadyIsNotAddedTwice() async throws {
        let (app, box) = try makeApp(), f = Folder(name: "Bike", at: .now)
        f.state = .kept; app.store.context.insert(f)
        #expect(try await MailsAdded.into(app, f, [(box.id, chat)]).line == "Added 1 mail")
        let again = try await MailsAdded.into(app, f, [(box.id, chat)])
        #expect(again.line == "Already in this folder"); #expect(!again.any); #expect(f.mails.count == 1)
    }
}
