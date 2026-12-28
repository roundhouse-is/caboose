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
        // The server is asked to read the picture first and has nothing to say, so the phone reads it and the code.
        let s = try StandIn(.words("")), (_, c) = try saved(s)
        c.scan(try #require(await BillEye.pages([BillEyeTests.photo(["Musterstrom GmbH"], code: BillEyeTests.epc)])))
        #expect(c.scanning != nil && !c.empty)
        await settled(c)
        let (e, b) = try shown(c)
        #expect(b.ready && b.account.value == "DE71110220330123456789" && PaymentPicture.code(b) == BillEyeTests.epc)
        #expect(s.requests.allSatisfy { !$0.body.contains("Musterstrom") } && s.chats.count == 1 && s.chats[0].body.contains("The picture."))
        #expect(e.turn == nil && c.title == Bill.title() && !c.title.contains("Musterstrom"), "the model never gets any of it")
        // The bill goes with its chat.
        let file = try #require(b.original), at = c.store.media.appending(path: file)
        #expect(FileManager.default.fileExists(atPath: at.path))
        c.store.delete(try #require(c.chat))
        #expect(!FileManager.default.fileExists(atPath: at.path))
    }
    /// A paper with a gap may be a letter, so that question comes first. When money is all that it wants, the bill takes over.
    @Test func theServerIsAskedForWhatTheRulesDidNotFind() async throws {
        let s = try StandIn(.words(""), .words(#"{"sender":"Seminarhaus am See","items":[{"kind":"do","label":"pay","words":"Pay the course","quote":"Offener Posten 240 Euro"}]}"#), .words(#"{"payee":"Beispiel Holding","amount":"240 Euro","reference":"Winterkurs","due":""}"#)), (_, c) = try saved(s)
        c.scan(try #require(await BillEye.pages([BillEyeTests.photo(seminar)])))
        await settled(c)
        let (e, b) = try shown(c)
        #expect(s.chats.count == 3 && s.chats.dropFirst().allSatisfy { $0.body.contains("88123") && !$0.body.contains("data:image") })
        #expect(try FileManager.default.contentsOfDirectory(atPath: c.store.media.path()).count(where: { $0.hasSuffix(".txt") }) == 0, "nothing of the letter stays")
        #expect(b.payee.value == nil && b.amount == { var f = Bill.Field("240.00", .compare); f.cut = b.amount.cut; return f }() && b.amount.cut != nil && b.reference.value == "Winterkurs" && !b.ready && !b.whole)
        c.typed(e, BillTyped(payee: "Beispiel Seminare", account: "DE89370400440532013000", amount: "240.00", reference: "Winterkurs", due: nil))
        let now = try shown(c).1
        let code = try #require(PaymentPicture.code(now))
        #expect(now.ready && now.payee.mark == .typed && now.account.mark == .sum && BillCode.read(code)?.payee == "Beispiel Seminare")
    }
    @Test func withoutTheServerThePersonTypes() async throws {
        let s = try StandIn(.json(500, "{}"), .json(500, "{}"), .json(500, "{}"), .json(500, "{}"), .json(500, "{}"), .json(500, "{}")), (_, c) = try saved(s)
        c.scan(try #require(await BillEye.pages([BillEyeTests.photo(seminar)])))
        await settled(c)
        let b = try shown(c).1
        #expect(b.unread && b.account.value == "DE89370400440532013000")
    }
    @Test func withoutAnAnswerThereIsNoCard() async throws {
        let s = try StandIn(.words(""), .words("I cannot say."), .words("I cannot say.")), (_, c) = try saved(s)
        c.scan(try #require(await BillEye.pages([BillEyeTests.photo(["Liebe Leserinnen und Leser,", "die Bücherei bleibt geschlossen."])])))
        await settled(c)
        #expect(c.entries.isEmpty && c.chat == nil && c.hint == LetterSay.unread && s.chats.count == 3)
    }
    @Test func aChangedAmountDropsTheCodeOfTheOtherSum() throws {
        var b = BillRead.read([], codes: [BillEyeTests.epc], today: "2026-12-14")
        let confirmed = b.confirming("78.50 EUR")
        #expect(confirmed.amount.value == "78.50" && confirmed.amount.mark == .compare && confirmed.code == nil)
        #expect(confirmed.code == nil && PaymentPicture.code(confirmed)?.contains("EUR78.50") == true)
    }
    /// The cases of bill-codes.json, which the Android app runs too.
    @Test func theCodeOfThePaperIsHandedOverOnlyWhenTheCardSaysTheSame() throws {
        let doc = try vectors("bill-codes")
        for c in try #require(doc["cases"]?.items) {
            let name = c["name"]?.text ?? "", code = (doc[c["code"]?.text ?? ""]?.text ?? "").replacingOccurrences(of: "{sum}", with: c["sum"]?.text ?? "")
            let b = BillRead.read([(c["words"]?.items ?? []).compactMap(\.text)], codes: [code], today: "2026-12-14").confirming(c["confirmed"]?.text ?? ""), card = c["card"]
            #expect(b.amount.value == card?["amount"]?.text && b.currency == card?["currency"]?.text && b.differs.isEmpty == (card?["asks"]?.flag != true), "\(name)")
            var open = b; open.differs = []
            #expect((PaymentPicture.code(open) == code) == card?["code"]?.flag, "\(name): before the choice")
            guard let want = c["picked"] else { continue }
            let asked = try #require(b.differs.first)
            var next = b; next.settle(asked, print: false)
            #expect(next.amount.value == want["amount"]?.text && next.currency == want["currency"]?.text && next.differs.isEmpty, "\(name): picked")
            #expect((PaymentPicture.code(next) == code) == want["code"]?.flag, "\(name): the code after the choice")
            var print = b; print.settle(asked, print: true)
            #expect(PaymentPicture.code(print) != code, "\(name): the print is right, so the code is not handed over")
        }
    }
    @Test func aPaymentPickedFromSeveralIsHeldAgainstTheConfirmedSum() throws {
        let codes: [String] = try [("40.00", "Rate 1"), ("41.00", "Rate 2")].map { a, r in try #require(BillCode.make(payee: "Steuerkasse Musterstadt", account: "DE71110220330123456789", amount: a, currency: "EUR", reference: r)) }
        let b = BillRead.read([["Steuerkasse Musterstadt"]], codes: codes, today: "2026-12-14").confirming("41.00 EUR")
        #expect(b.kind == .several)
        var same = b; same.pick(try #require(b.payments.first { $0.amount == "41.00" }))
        #expect(same.differs.isEmpty && same.amount.value == "41.00" && PaymentPicture.code(same) == codes[1])
        var other = b; other.pick(try #require(b.payments.first { $0.amount == "40.00" }))
        #expect(other.amount.value == "41.00" && other.differs == [.init(field: "amount", code: "40.00", print: "41.00")] && !other.ready)
        other.settle(try #require(other.differs.first), print: false)
        #expect(other.amount.value == "40.00" && other.differs.isEmpty)
    }
    /// The account and the sum of the code are both others than the print says. Each is a question of its own.
    @Test func aSecondDifferenceIsAskedAfterTheFirst() throws {
        let s = try StandIn(), (_, c) = try saved(s)
        let e = c.put(BillRead.read([["Empfänger: Musterstrom GmbH", "Gesamtbetrag 78,50 €", "IBAN: DE89 3704 0044 0532 0130 00"]], codes: [BillEyeTests.epc], today: "2026-12-14"))
        #expect(e.bill?.differs.map(\.field) == ["account", "amount"])
        let account = try #require(e.bill?.differs.first), amount = try #require(e.bill?.differs.last)
        c.settle(e, account, print: false)
        // A quick second tap on the same button.
        c.settle(e, account, print: false)
        #expect(e.bill?.differs.map(\.field) == ["amount"] && e.bill?.account.value == "DE71110220330123456789" && e.bill?.ready == false)
        c.settle(e, amount, print: true)
        #expect(e.bill?.differs.isEmpty == true && e.bill?.amount.value == "78.50" && e.bill?.account.value == "DE71110220330123456789")
    }
    @Test func aUpiBillCanBeEdited() throws {
        #expect(BillTyped.account(" shop@examplebank ", scheme: "upi") == "shop@examplebank")
        for wrong in ["shop", "@examplebank", "shop@", "my shop@examplebank", "a@b@c", ""] { #expect(BillTyped.account(wrong, scheme: "upi") == nil, "\(wrong)") }
        #expect(BillTyped.account("shop@examplebank", scheme: nil) == nil && BillTyped.account("DE71 1102 2033 0123 4567 89", scheme: nil) == "DE71110220330123456789")
    }
    @Test func codeAgainstPrintWaitsForAPerson() throws {
        let s = try StandIn(), (_, c) = try saved(s)
        let pages = [["Empfänger: Musterstrom GmbH", "Gesamtbetrag 84,30 €", "IBAN: DE89 3704 0044 0532 0130 00"]]
        let e = c.put(BillRead.read(pages, codes: [BillEyeTests.epc], today: "2026-12-14"))
        let was = try shown(c).1
        #expect(!was.ready && PaymentPicture.code(was) == nil)
        c.settle(e, try #require(was.differs.first), print: true)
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
    @Test func anOldCardWithCollectedKindStillDecodesAndSurvivesARestore() async throws {
        let s = try StandIn(), (a, c) = try saved(s)
        var seed = Bill()
        seed.kind = .pay
        seed.payee = .init("Telefon Beispiel GmbH", .compare)
        seed.amount = .init("19.99", .compare)
        seed.account = .init("DE89370400440532013000", .sum)
        let oldJSON = seed.text.replacingOccurrences(of: #""kind":"pay""#, with: #""kind":"collected""#)
        let old = try #require(Bill(oldJSON), "an old card with kind collected still decodes")
        #expect(old.kind.rawValue == "collected")
        #expect(!old.ready)
        _ = c.put(old)
        let file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/b.caboose")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        _ = try await BackupMake.write(a, pass: "correct horse", pictures: true, to: file)
        let (other, _) = try saved(s)
        _ = try await BackupRestore.run(other, file, pass: "correct horse")
        let back = try #require(try other.store.context.fetch(FetchDescriptor<Entry>()).first?.bill)
        #expect(back.kind.rawValue == "collected")
        #expect(back == old)
    }

    private func paid(_ c: ChatModel, _ code: String = BillEyeTests.epc) -> Entry { let e = c.put(BillRead.read([], codes: [code], today: "2026-12-14")); c.handed(e); c.paid(e); return e }
    @Test func aNewPayeeIsNotKeptUntilKeep() throws {
        let s = try StandIn(), (a, c) = try saved(s), book = BillBook(store: a.store)
        let e = paid(c)
        #expect(e.bill?.keep == .ask && !e.bill!.isKept && book.payees.isEmpty && !book.keeps(payee: "Musterstrom GmbH", account: "DE71110220330123456789", excluding: e.id), "handing over and paying keeps nothing until Keep")
        c.keepPayee(e)
        #expect(e.bill?.keep == .kept && book.payees.count == 1 && book.keeps(payee: "Musterstrom GmbH", account: "DE71110220330123456789"))
        let next = c.put(BillRead.read([], codes: [BillEyeTests.epc], today: "2026-12-15"))
        #expect(next.bill?.keep == .ask && book.keeps(payee: "Musterstrom GmbH", account: "DE71110220330123456789", excluding: next.id), "the next bill does not ask again")
    }
    @Test func notNowKeepsNothingAndTheNextBillAsksAgain() throws {
        let s = try StandIn(), (a, c) = try saved(s), book = BillBook(store: a.store)
        let e = c.put(BillRead.read([], codes: [BillEyeTests.epc], today: "2026-12-14"))
        c.notNowPayee(e)
        #expect(e.bill?.keep == .skipped && !e.bill!.isKept && book.payees.isEmpty)
        c.handed(e); c.paid(e)
        #expect(book.payees.isEmpty, "Not now keeps nothing, also when handed over or paid")
        let next = c.put(BillRead.read([], codes: [BillEyeTests.epc], today: "2026-12-14"))
        #expect(next.bill?.keep == .ask && !next.bill!.isKept && !book.keeps(payee: "Musterstrom GmbH", account: "DE71110220330123456789", excluding: next.id))
    }
    @Test func aChangedAccountWarnsOnlyAgainstAKeptPayee() throws {
        let s = try StandIn(), (a, c) = try saved(s), book = BillBook(store: a.store)
        let first = paid(c)
        var changed = try #require(BillRead.read([], codes: [BillEyeTests.epc.replacingOccurrences(of: "DE71110220330123456789", with: "DE89370400440532013000").replacingOccurrences(of: "Musterstrom GmbH", with: "MUSTERSTROM GMBH")], today: "2026-12-14") as Bill?)
        #expect(book.other(than: changed, UUID()) == nil, "a payee never kept gives no warning")
        c.keepPayee(first)
        #expect(book.other(than: changed, UUID()) == "DE71110220330123456789")
        changed.payee.value = "Somebody else"
        #expect(book.other(than: changed, UUID()) == nil, "the first bill of a sender says nothing")
    }
    @Test func existingStoredPayeesStayKept() throws {
        var old = BillRead.read([], codes: [BillEyeTests.epc], today: "2026-12-14")
        old.used = true
        old.keep = nil
        let back = try #require(Bill(old.text))
        #expect(back.keep == nil && back.isKept)
        #expect(BillBook.payees([(entry: Entry(order: 0, role: .assistant, kind: .bill, text: old.text), bill: back)]).count == 1)
        #expect(BillWords.keep("Musterstrom") == "Keep Musterstrom and this account for next time?")
        #expect(BillWords.opensEmpty == "Your bank app opens empty.")
        #expect(BillWords.scanSteps == ["Start a transfer in your bank app.", "Tap its scan icon.", "Pick the code from your photos."])
    }
    @Test func aChangedAccountAndAPaidBillAreNoticed() throws {
        let s = try StandIn(), (a, c) = try saved(s), book = BillBook(store: a.store)
        let looked = c.put(BillRead.read([], codes: [BillEyeTests.epc], today: "2026-12-14"))
        #expect(book.payees.isEmpty, "looking at a bill teaches nothing")
        let first = paid(c)
        c.keepPayee(first)
        var b = try #require(BillRead.read([], codes: [BillEyeTests.epc.replacingOccurrences(of: "DE71110220330123456789", with: "DE89370400440532013000").replacingOccurrences(of: "Musterstrom GmbH", with: "MUSTERSTROM GMBH")], today: "2026-12-14") as Bill?)
        #expect(book.other(than: b, UUID()) == "DE71110220330123456789" && book.paid(b, UUID()) == nil)
        #expect(try book.other(than: #require(looked.bill), looked.id) == nil && book.paid(#require(looked.bill), looked.id) != nil && book.paid(#require(first.bill), first.id) == nil)
        b.payee.value = "Somebody else"
        #expect(book.other(than: b, UUID()) == nil, "the first bill of a sender says nothing")
        let gone = try #require(book.payees.first), old = book.forget(gone)
        #expect(book.payees.isEmpty && old.contains { $0.entry == first.id })
        first.bill?.reminder = .now
        book.back(old)
        #expect(book.payees == [gone] && first.bill?.reminder != nil, "Undo brings back the payee and leaves what changed since")
        book.forget(gone)
        #expect(book.payees.isEmpty && first.bill?.paid != nil, "the bill stays in its chat")
        let second = paid(c)
        c.keepPayee(second)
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
    /// The reminder is kept at once, and the timetable gives it to iOS with the other notices. Paid takes it back from iOS, and it is there again when the bill is not paid after all.
    @Test func aReminderIsKeptAndPaidTakesItBack() async throws {
        let notices = try #require(Notices.center as? KeptNotices, "the tests never reach the notices of iOS")
        let s = try StandIn(), (a, c) = try saved(s), e = c.put(BillRead.read([], codes: [BillEyeTests.epc], today: "2026-12-14"))
        #expect(await c.remind(e) && e.bill?.reminder == BillBell.day(e.bill?.due.value))
        let name = BillBell.front + e.id.uuidString
        _ = await notices.add(BillBell.planned(e.id, try #require(e.bill), try #require(e.bill?.reminder)).request)
        c.handed(e); c.paid(e)
        #expect(a.folders.work.quietBills() == [e.id] && !notices.waiting.contains { $0.identifier == name })
        c.unpaid(e); #expect(e.bill?.reminder != nil && a.folders.work.quietBills().isEmpty)
    }
    /// Who it is to, the sum and the day. A medical bill, or one of Your health while the lock is on, is not named.
    @Test func theReminderNamesTheBillUnlessItIsMedical() throws {
        var t = Calendar(identifier: .gregorian)
        t.timeZone = .current
        func at(_ d: Int, _ h: Int) -> Date { t.date(from: DateComponents(year: 2026, month: 12, day: d, hour: h))! }
        #expect(BillBell.day("2026-12-28", now: at(14, 12), calendar: t) == at(26, 9) && BillBell.day("2026-12-15", now: at(14, 12), calendar: t) == at(15, 9))
        #expect(BillBell.day("2026-12-01", now: at(14, 12), calendar: t) == at(15, 9) && BillBell.day(nil, now: at(14, 12), calendar: t) == at(21, 9))
        var b = Bill(kind: .pay)
        b.payee.value = "Water works"; b.amount.value = "84.20"; b.currency = "EUR"; b.due.value = "2026-12-28"
        func words(_ day: String, hides: Bool = false) throws -> String { BillBell.words(b, try #require(Day(day)), hides: hides) }
        #expect(try words("2026-12-26") == "Water works, \(b.money ?? ""), due on 28 December" && words("2026-12-28") == "Water works, \(b.money ?? ""), due today" && b.money != nil)
        #expect(try words("2026-12-28", hides: true) == "A bill is due today")
        b.medical = true; #expect(try words("2026-12-28") == "A bill is due today" && words("2026-12-29") == "A bill was due yesterday")
        b.due.value = nil; #expect(try words("2026-12-28") == "A bill is still open")
        b.medical = nil; #expect(try words("2026-12-28") == "Water works, \(b.money ?? "")")
    }
    /// What another chat says about a bill never reaches the model, and neither does the list of payees.
    @Test func noLaterMessageCarriesTheBill() async throws {
        let s = try StandIn(.words("Hello.")), (_, c) = try saved(s)
        _ = paid(c)
        c.draft = "Hello"; c.send(); await c.wait()
        #expect(s.chats.count == 1 && !s.chats[0].body.contains("Musterstrom") && !s.chats[0].body.contains("DE7111"))
    }

    @Test func nzAndAuPayeesAreAskedOnceLikeOthers() throws {
        let s = try StandIn(), (a, c) = try saved(s), book = BillBook(store: a.store)
        let au = BillRead.read([["Example Energy Australia", "Biller code: 75556", "Ref: 123456789012", "Amount due: AUD 245.00", "Payee: Example Energy Australia"]], codes: [], today: "2026-12-14")
        let e = c.put(au)
        #expect(e.bill?.keptAccount == "BPAY 75556" && !book.keeps(payee: "Example Energy Australia", account: "BPAY 75556", excluding: e.id))
        c.keepPayee(e)
        #expect(book.keeps(payee: "Example Energy Australia", account: "BPAY 75556"))
        let next = c.put(au)
        #expect(book.keeps(payee: "Example Energy Australia", account: "BPAY 75556", excluding: next.id))
        let nz = BillRead.read([["Example Power Limited", "Amount due: NZD 184.50", "Payee: Example Power Limited", "Account number: 01-902-0068389-00"]], codes: [], today: "2026-12-14")
        let n = c.put(nz)
        #expect(n.bill?.keptAccount == "01-0902-0068389-00" && !book.keeps(payee: "Example Power Limited", account: "01-0902-0068389-00", excluding: n.id))
        c.keepPayee(n)
        #expect(book.keeps(payee: "Example Power Limited", account: "01-0902-0068389-00"))
    }
    private func pdf(_ lines: [String], code: String? = nil) -> Data {
        let box = CGRect(x: 0, y: 0, width: 595, height: 842)
        return UIGraphicsPDFRenderer(bounds: box).pdfData { c in
            c.beginPage()
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 60, y: 80 + i * 24), withAttributes: [.font: UIFont.systemFont(ofSize: 12)]) }
            if let code { PaymentPicture.square(code, side: 600)?.draw(in: CGRect(x: 420, y: 660, width: 110, height: 110)) }
        }
    }
    private func file(_ name: String, _ d: Data) throws -> URL {
        let f = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/\(name)")
        try FileManager.default.createDirectory(at: f.deletingLastPathComponent(), withIntermediateDirectories: true); try d.write(to: f)
        return f
    }
    /// The model is told that a card is there and not what is on it. The card comes after its answer.
    @Test func aBillInAMessageGetsItsCard() async throws {
        let s = try StandIn(.call("bill_read", "{}"), .words("Here is the bill.")), (_, c) = try saved(s)
        c.attach([try file("Bill.pdf", pdf(["Musterstrom GmbH", "Rechnungsbetrag 84,30 EUR", "Zahlbar bis 28.12.2099"], code: BillEyeTests.epc))], mine: true)
        try await until { !c.files.all.isEmpty }
        #expect(c.files.all[0].codes == [BillEyeTests.epc])
        c.draft = "Pay this"; c.send(); await c.wait()
        let b = try #require(c.entries.last?.bill)
        #expect(b.ready && b.account.mark == .code && c.entries.contains { $0.text == "Here is the bill." } && c.scanning == nil)
        #expect(s.chats.count == 2 && s.chats[1].body.contains("The card of the bill is shown") && !s.chats[1].body.contains("DE7111"), "the code stays on the phone")
    }
    @Test func aPhotoInAMessageGetsItsCard() async throws {
        let s = try StandIn(.call("bill_read", "{}"), .words("Here it is.")), (_, c) = try saved(s)
        c.photos = [try BillEyeTests.photo(["Musterstrom GmbH"], code: BillEyeTests.epc)]
        c.draft = "Pay this"; c.send(); await c.wait()
        #expect(c.entries.last?.bill?.ready == true && c.entries.last?.bill?.original != nil)
    }
    @Test func aSharedBillWithACodeIsACardAtOnce() async throws {
        let s = try StandIn(), (a, _) = try saved(s), r = Router(a), inbox = Inbox(folder: .temporaryDirectory.appending(path: UUID().uuidString))
        try inbox.put("", files: [file("Bill.pdf", pdf(["Musterstrom GmbH"], code: BillEyeTests.epc))])
        r.receive(inbox)
        var c = try #require(r.now)
        await c.scan?.value
        #expect(c.entries.map(\.kind) == [.bill] && c.files.isEmpty && c.files.reading == nil && s.chats.isEmpty)
        // Anything else stays the draft that it was.
        r.new()
        try inbox.put("", files: [file("Letter.pdf", pdf(["Dear neighbours, the party is on Friday."]))])
        r.receive(inbox)
        c = try #require(r.now)
        await c.scan?.value
        while c.files.reading != nil { await Task.yield() }
        #expect(c.empty && c.files.all.map(\.name) == ["Letter.pdf"])
    }
}
