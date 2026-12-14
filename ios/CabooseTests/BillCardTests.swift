import Foundation
import SwiftData
import Testing
import UIKit
@testable import Caboose

/// The card of a bill in a chat, from the pages to the bank app.
@MainActor struct BillCardTests {
    private func settled(_ c: ChatModel) async { while c.scanning != nil { await c.scan?.value; await Task.yield() } }
    private func shown(_ c: ChatModel) throws -> (Entry, Bill) { let e = try #require(c.entries.last); return (e, try #require(e.bill)) }
    private let seminar = ["Seminarhaus am See", "Beleg 88123 vom 9. Dezember 2026", "Offener Posten 240 Euro", "Überweisen an Beispiel Seminare, DE89 3704 0044 0532 0130 00", "Kennwort Winterkurs"]

    @Test func aBillWithACodeNeedsNoServer() async throws {
        let s = try StandIn(), (_, c) = try saved(s)
        c.scan(try #require(await BillEye.pages([BillEyeTests.photo(["Musterstrom GmbH"], code: BillEyeTests.epc)])))
        #expect(c.scanning != nil && !c.empty)
        await settled(c)
        let (e, b) = try shown(c)
        #expect(b.ready && b.account.value == "DE71110220330123456789" && PaymentPicture.code(b) == BillEyeTests.epc)
        #expect(s.requests.allSatisfy { !$0.body.contains("Musterstrom") } && s.chats.isEmpty)
        #expect(e.turn == nil && c.title == Bill.title() && !c.title.contains("Musterstrom"), "the model never gets any of it")
        // The bill goes with its chat.
        let file = try #require(b.original), at = c.store.media.appending(path: file)
        #expect(FileManager.default.fileExists(atPath: at.path))
        c.store.delete(try #require(c.chat))
        #expect(!FileManager.default.fileExists(atPath: at.path))
    }
    @Test func theServerIsAskedForWhatTheRulesDidNotFind() async throws {
        let s = try StandIn(.words(#"{"payee":"Beispiel Holding","amount":"240 Euro","reference":"Winterkurs","due":""}"#)), (_, c) = try saved(s)
        c.scan(try #require(await BillEye.pages([BillEyeTests.photo(seminar)])))
        await settled(c)
        let (e, b) = try shown(c)
        #expect(s.chats.count == 1 && s.chats[0].body.contains("88123") && !s.chats[0].body.contains("data:image"))
        #expect(b.payee.value == nil && b.amount == { var f = Bill.Field("240.00", .compare); f.cut = b.amount.cut; return f }() && b.amount.cut != nil && b.reference.value == "Winterkurs" && !b.ready && !b.whole)
        c.typed(e, BillTyped(payee: "Beispiel Seminare", account: "DE89370400440532013000", amount: "240.00", reference: "Winterkurs", due: nil))
        let now = try shown(c).1
        let code = try #require(PaymentPicture.code(now))
        #expect(now.ready && now.payee.mark == .typed && now.account.mark == .sum && BillCode.read(code)?.payee == "Beispiel Seminare")
    }
    @Test func withoutTheServerThePersonTypes() async throws {
        let s = try StandIn(.json(500, "{}"), .json(500, "{}"), .json(500, "{}")), (_, c) = try saved(s)
        c.scan(try #require(await BillEye.pages([BillEyeTests.photo(seminar)])))
        await settled(c)
        let b = try shown(c).1
        #expect(b.unread && b.account.value == "DE89370400440532013000")
    }
    @Test func aLetterIsNoBill() async throws {
        let s = try StandIn(), (_, c) = try saved(s)
        c.scan(try #require(await BillEye.pages([BillEyeTests.photo(["Liebe Leserinnen und Leser,", "die Bücherei bleibt geschlossen."])])))
        await settled(c)
        #expect(c.entries.isEmpty && c.chat == nil && c.hint == ChatModel.noBill && s.chats.isEmpty)
    }
    @Test func codeAgainstPrintWaitsForAPerson() throws {
        let s = try StandIn(), (_, c) = try saved(s)
        let pages = [["Empfänger: Musterstrom GmbH", "Gesamtbetrag 84,30 €", "IBAN: DE89 3704 0044 0532 0130 00"]]
        let e = c.put(BillRead.read(pages, codes: [BillEyeTests.epc], today: "2026-12-14"))
        let was = try shown(c).1
        #expect(!was.ready && PaymentPicture.code(was) == nil)
        c.settle(e, print: true)
        let b = try shown(c).1
        #expect(b.ready && b.code == nil && b.account.value == "DE89370400440532013000" && PaymentPicture.code(b)?.contains("DE89370400440532013000") == true)
    }
    @Test func aBackupKeepsTheCard() async throws {
        let s = try StandIn(), (a, c) = try saved(s)
        var b = BillRead.read([["Musterstrom GmbH"]], codes: [BillEyeTests.epc], today: "2026-12-14")
        b.original = try c.store.keep(Data("pdf".utf8), as: "pdf")
        _ = c.put(b)
        let file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/b.caboose")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        _ = try await BackupMake.write(a, pass: "correct horse", pictures: true, to: file)
        let (other, _) = try saved(s)
        _ = try await BackupRestore.run(other, file, pass: "correct horse")
        let back = try #require(try other.store.context.fetch(FetchDescriptor<Entry>()).first?.bill)
        let kept = try #require(back.original)
        #expect(back == b && other.store.data(kept) == Data("pdf".utf8))
    }

    private func paid(_ c: ChatModel, _ code: String = BillEyeTests.epc) -> Entry { let e = c.put(BillRead.read([], codes: [code], today: "2026-12-14")); c.handed(e); c.paid(e); return e }
    @Test func aChangedAccountAndAPaidBillAreNoticed() throws {
        let s = try StandIn(), (a, c) = try saved(s), book = BillBook(store: a.store)
        let looked = c.put(BillRead.read([], codes: [BillEyeTests.epc], today: "2026-12-14"))
        #expect(book.payees.isEmpty, "looking at a bill teaches nothing")
        let first = paid(c)
        var b = try #require(BillRead.read([], codes: [BillEyeTests.epc.replacingOccurrences(of: "DE71110220330123456789", with: "DE89370400440532013000").replacingOccurrences(of: "Musterstrom GmbH", with: "MUSTERSTROM GMBH")], today: "2026-12-14") as Bill?)
        #expect(book.other(than: b, UUID()) == "DE71110220330123456789" && book.paid(b, UUID()) == nil)
        #expect(try book.other(than: #require(looked.bill), looked.id) == nil && book.paid(#require(looked.bill), looked.id) != nil && book.paid(#require(first.bill), first.id) == nil)
        b.payee.value = "Somebody else"
        #expect(book.other(than: b, UUID()) == nil, "the first bill of a sender says nothing")
        book.forget(try #require(book.payees.first))
        #expect(book.payees.isEmpty && first.bill?.paid != nil, "the bill stays in its chat")
        _ = paid(c)
        #expect(book.payees.count == 1)
        a.store.delete(try #require(c.chat))
        #expect(book.payees.isEmpty)
    }
    @Test func aTemporaryChatRemembersNothing() async throws {
        let s = try StandIn(), (a, _) = try saved(s), c = ChatModel(a, store: try .temporary())
        let e = paid(c)
        #expect(e.bill?.paid != nil && BillBook(store: a.store).payees.isEmpty)
        #expect(await !c.remind(e))
    }
    @Test func theReminderSaysNoNameAndNoAmount() throws {
        var t = Calendar(identifier: .gregorian)
        t.timeZone = .current
        func at(_ d: Int, _ h: Int) -> Date { t.date(from: DateComponents(year: 2026, month: 12, day: d, hour: h))! }
        #expect(BillBell.day("2026-12-28", now: at(14, 12), calendar: t) == at(26, 9) && BillBell.day("2026-12-15", now: at(14, 12), calendar: t) == at(15, 9))
        #expect(BillBell.day("2026-12-01", now: at(14, 12), calendar: t) == at(15, 9) && BillBell.day(nil, now: at(14, 12), calendar: t) == at(21, 9))
        #expect(BillBell.words("2026-12-28", at: at(26, 9)).hasPrefix("A bill is due on ") && BillBell.words("2026-12-01", at: at(15, 9)).hasPrefix("A bill was due on ") && !BillBell.words(nil, at: at(15, 9)).contains("due"))
    }
    /// What another chat says about a bill never reaches the model, and neither does the list of payees.
    @Test func noLaterMessageCarriesTheBill() async throws {
        let s = try StandIn(.words("Hello.")), (_, c) = try saved(s)
        _ = paid(c)
        c.draft = "Hello"; c.send(); await c.wait()
        #expect(s.chats.count == 1 && !s.chats[0].body.contains("Musterstrom") && !s.chats[0].body.contains("DE7111"))
    }
}
