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
    /// Red while the new order held its mail unread, and the folder pass sent it to the model a second time.
    @Test func anOrderMailIsReadOnceAndItsOrderHasNothingLeftToRead() async throws {
        let (app, box) = try makeApp(), shopping = app.shop.openOrCreateShopping()
        var asked = 0
        app.shop.lookAsk = { _, _ in asked += 1; return Self.read }
        _ = try await MailsAdded.into(app, shopping, [(box.id, order)])
        let made = try #require(app.store.orderPages(parent: shopping.id).first?.0)
        #expect(asked == 1); #expect(made.mails.allSatisfy { $0.read && $0.readAt != nil }); #expect(FolderWork.unread(made).isEmpty)
        #expect(!made.entries.isEmpty, "what was read stays")
    }
    /// Guards that a mail joining a kept order carries its first reading and leaves nothing unread for FolderWork.
    @Test func aMailJoiningAKeptOrderIsReadOnceAndHasNothingLeftToRead() async throws {
        let (app, box) = try makeApp(), shopping = app.shop.openOrCreateShopping()
        let dispatch = Mail(uid: 4, from: "orders@voltwerk.example", name: "Voltwerk", to: "me@example.test", subject: "Your order VW-418833 dispatched", date: .now.addingTimeInterval(-30), id: "<4@voltwerk.example>", unread: true,
                            parsed: Parsed(text: "Your order VW-418833 has been dispatched."))
        let dispatchRead = #"{"kind":"dispatch","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"carrier","words":"Your order VW-418833 has been dispatched."}"#
        var asked = 0
        app.shop.lookAsk = { _, words in asked += 1; return words.contains("dispatched") ? dispatchRead : Self.read }
        _ = try await MailsAdded.into(app, shopping, [(box.id, order)])
        asked = 0
        _ = try await MailsAdded.into(app, shopping, [(box.id, dispatch)])
        let made = try #require(app.store.orderPages(parent: shopping.id).first?.0)
        #expect(asked == 1); #expect(made.mails.count == 2)
        #expect(made.mails.allSatisfy { $0.read && $0.readAt != nil }); #expect(FolderWork.unread(made).isEmpty)
        #expect(made.entries.contains { $0.kind == .stage && $0.value == "carrier" })
    }
    /// Red while a mail longer than the first reading saw was marked as read, so its total at the end was never looked at.
    @Test func aLongOrderMailIsReadAgainByItsOrderBecauseTheFirstLookDidNotSeeItsEnd() async throws {
        let (app, box) = try makeApp(), shopping = app.shop.openOrCreateShopping()
        let long = Mail(uid: 3, from: "orders@voltwerk.example", name: "Voltwerk", to: "me@example.test", subject: "Your order VW-418833", date: .now.addingTimeInterval(-60), id: "<3@voltwerk.example>", unread: true,
                        parsed: Parsed(text: "Thank you for your order.\nOrder number: VW-418833\nNimbus mini PC N5  229.00 EUR\n" + String(repeating: "Terms of the shop. ", count: 260) + "\nTotal 229.00 EUR"))
        #expect(long.parsed.text.count > OrderRead.seen && order.parsed.text.count <= OrderRead.seen)
        var seenByFirst = 0
        app.shop.lookAsk = { _, words in seenByFirst = max(seenByFirst, words.count); return Self.read }
        _ = try await MailsAdded.into(app, shopping, [(box.id, long)])
        let made = try #require(app.store.orderPages(parent: shopping.id).first?.0)
        #expect(!made.entries.isEmpty, "what the first look found stays"); #expect(made.mails.allSatisfy { !$0.read }); #expect(FolderWork.unread(made).count == 1)
        #expect(seenByFirst < long.parsed.text.count, "the first look saw only the start")
    }
    /// Red while FolderWork.orderEntries appended the whole-mail reading without dropping prior entries for that mail.
    @Test func aLongOrderMailReReadWholeDoesNotDuplicateEntries() async throws {
        let (app, box) = try makeApp(), shopping = app.shop.openOrCreateShopping()
        let long = Mail(uid: 5, from: "orders@voltwerk.example", name: "Voltwerk", to: "me@example.test", subject: "Your order VW-418833", date: .now.addingTimeInterval(-60), id: "<5@voltwerk.example>", unread: true,
                        parsed: Parsed(text: "Thank you for your order.\nOrder number: VW-418833\nNimbus mini PC N5  229.00 EUR\n" + String(repeating: "Terms of the shop. ", count: 260) + "\nTotal 229.00 EUR"))
        #expect(long.parsed.text.count > OrderRead.seen)
        app.shop.lookAsk = { _, _ in Self.read }
        _ = try await MailsAdded.into(app, shopping, [(box.id, long)])
        let made = try #require(app.store.orderPages(parent: shopping.id).first?.0)
        #expect(made.entries.filter { $0.kind == .item }.count == 1)
        #expect(FolderWork.unread(made).count == 1)
        let work = FolderWork(
            store: app.store,
            mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }),
            model: { FolderModel(room: 8_000) { _, _ in Self.read } },
            now: { .now },
            zone: .current,
            language: "English"
        )
        try await work.read(made.id)
        #expect(made.mails.allSatisfy(\.read) && FolderWork.unread(made).isEmpty)
        #expect(made.entries.filter { $0.kind == .item }.count == 1)
        #expect(made.entries.filter { $0.kind == .number && $0.label == "order" }.count == 1)
    }
    @Test func aMailThatIsInAnOrderIsThereAlready() async throws {
        let (app, box) = try makeApp(), shopping = app.shop.openOrCreateShopping()
        var asked = 0
        app.shop.lookAsk = { _, _ in asked += 1; return Self.read }
        _ = try await MailsAdded.into(app, shopping, [(box.id, order)])
        let once = asked, again = try await MailsAdded.into(app, shopping, [(box.id, order)])
        #expect(again.line == "Already in this folder"); #expect(!again.any); #expect(asked == once, "nothing is read for it")
        #expect(shopping.mails.isEmpty); #expect(app.store.orderPages(parent: shopping.id).first?.0.mails.count == 1)
    }
    @Test func aMailThatWaitedLeavesItsPlaceWhenItBecomesAnOrderAndUndoPutsItBack() async throws {
        let (app, box) = try makeApp(), shopping = app.shop.openOrCreateShopping()
        app.shop.lookAsk = { _, _ in Self.read }
        var w = ShopDesk.folderMail(box, order); w.id = shopping.numbered(); w.place = .waits; w.why = .unsure
        shopping.mails = [w]
        let a = try await MailsAdded.into(app, shopping, [(box.id, order)])
        #expect(a.line == "Added 1 order"); #expect(shopping.mails.isEmpty)
        a.undo.forEach { $0() }
        #expect(shopping.mails.map(\.id) == [w.id] && shopping.mails.first?.place == .waits)
    }
    @Test func whatThePersonStopsDoesNotGoInAndWhatIsInIsSaid() async throws {
        let (app, box) = try makeApp(), f = Folder(name: "Bike", at: .now), shopping = app.shop.openOrCreateShopping()
        app.shop.lookAsk = { _, _ in Self.read }
        f.state = .kept; app.store.context.insert(f)
        var n = 0
        let a = try await MailsAdded.into(app, f, [(box.id, order), (box.id, chat)]) { n += 1; return n < 2 }
        #expect(a.line == "Added 1 mail" && !a.nothing && f.mails.count == 1)
        #expect(try await MailsAdded.into(app, f, [(box.id, chat)]) { false }.nothing)
        #expect(try await MailsAdded.into(app, shopping, [(box.id, order)]) { false }.nothing); #expect(app.store.orderPages(parent: shopping.id).isEmpty && shopping.mails.isEmpty)
    }
    @Test func theSameMailOfTwoMailboxesGoesIntoAMessageOnce() async throws {
        let files = FileDrafts()
        func add(_ l: [(box: Int, mail: Mail)]) async { files.add(mails: l, skip: [], sees: false, pictures: 4) { _, _, _ in nil }
            let deadline = ContinuousClock.now + .seconds(20); while files.reading != nil, ContinuousClock.now < deadline { await Task.yield() } }
        let twin = Mail(uid: 77, from: chat.from, name: chat.name, to: chat.to, subject: chat.subject, date: chat.date, id: chat.id, unread: true, parsed: chat.parsed)
        await add([(1, chat), (2, twin)]); #expect(files.all.count == 1)
        await add([(2, twin), (2, order)]); #expect(files.all.count == 2)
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
    @Test func aMailWithItsFileStandsInOneCardAndGoesTogether() async throws {
        let files = FileDrafts(), a = Parsed.Attachment(name: "Ticket.txt", size: 20, type: "text/plain", part: "2", packed: "base64"), late = Parsed.Attachment(name: "tour.exe", size: 20, type: "", part: "3", packed: "base64"), no = Parsed.Attachment(name: "map.txt", size: 9, type: "text/plain", part: "4", packed: "")
        var m = chat; m.parsed.attachments = [a, late, no]
        files.add(mails: [(1, m), (1, order)], skip: [MailPickView.key(1, m.uid, no)], sees: false, pictures: 4) { _, _, f in Data("Seat 14 in \(f.name)".utf8) }
        let deadline = ContinuousClock.now + .seconds(20)
        while files.reading != nil, ContinuousClock.now < deadline { await Task.yield() }
        #expect(files.all.map(\.text.mail) == [.mail, .with, .mail]); #expect(files.own.isEmpty)
        let words = files.all[0].text.parts.joined()
        #expect(words.contains("File with it: Ticket.txt")); #expect(words.contains("Not with this message: map.txt. \(ChatMail.leftOut)")); #expect(words.contains("Not with this message: tour.exe. tour.exe is a program."))
        #expect(files.problem?.contains("tour.exe") == true && files.problem?.contains("map.txt") == false)
        files.remove(mail: files.all[0]); #expect(files.all.count == 1)
    }
}
