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
}
