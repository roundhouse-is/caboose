import Foundation
import Testing
@testable import Caboose

/// Who owes whom on a paper, the fields of one, and whether its money was taken, by bills-side.json, and through the folder: asked about once,
/// kept apart, remembered, and taken back. The same as `BillSideTest` and `BillSideWorkTest` of the Android app.
@MainActor struct BillSideTests {
    private let zone = TimeZone(identifier: "UTC")!, now = When.date("2026-12-20T12:00:00Z")!, today = Day("2026-12-20")!, own = "lena@harbour.example"
    private func s(_ o: JSON?, _ k: String) -> String { o?[k]?.text ?? "" }
    private func words(_ o: JSON?, _ k: String) -> [String] { o?[k]?.items?.compactMap(\.text) ?? [] }
    private func info(_ o: JSON) -> FolderBill.Info {
        var i = FolderBill.Info(payee: s(o, "payee"), amount: s(o, "amount"), currency: s(o, "currency"), due: s(o, "due"), account: s(o, "account"), kind: s(o, "kind"), number: s(o, "number"), paper: s(o, "paper"), billedTo: s(o, "billedTo"), side: s(o, "side"))
        i.paid = s(o, "paid"); i.marked = o["old"] == nil
        return i
    }
    private func fields(_ i: FolderBill.Info) -> [String: String] {
        ["paper": i.paper, "payee": i.payee, "billedTo": i.billedTo, "amount": i.amount, "currency": i.currency, "due": i.due, "paid": i.paid, "account": i.account, "number": i.number]
    }
    private func step(_ id: Int, _ i: FolderBill.Info) -> FolderEntry {
        var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "", mail: id, at: Date(milliseconds: id))
        e.id = id; e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
        return e
    }
    private func facts(_ c: JSON, _ all: JSON) -> BillSide.Facts {
        let paper = words(c, "lines").joined(separator: "\n"), day = Day(s(all, "came"))!, own = words(all, "own")
        guard let m = c["mail"], m.fields != nil else { return .init(paper: paper, own: own, day: day) }
        return .init(paper: paper, own: own, day: day, from: s(m, "sender"), name: s(m, "name"), to: words(m, "to"), cc: words(m, "cc"), subject: s(m, "subject"), words: s(m, "words"))
    }

    @Test func everyFieldThatStandsOnThePaperIsKeptHoweverTheModelGaveIt() throws {
        let all = try vectors("bills-side"), today = Day(s(all, "today"))!, came = try #require(When.date(s(all, "came") + "T09:00:00Z")), cases = try #require(all["read"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let id = s(c, "id"), text = words(c, "lines").joined(separator: "\n"), mailed = c["mail"] != nil
            var m = FolderPapers.added(.shared, "paper.pdf", nil, now: came, text: text)
            m.id = 1
            var pieces = [FolderRead.Piece(mail: m, text: text)]
            if mailed {
                let words = words(c, "mail").joined(separator: "\n"), mail = FolderMail(id: 2, box: 1, uid: 2, messageId: "<2@x.example>", sender: "a@x.example", name: "", subject: "", at: came, text: words, place: .inside)
                m.part = 2; pieces = [.init(mail: mail, text: words), .init(mail: m, text: text)]
            }
            let got = try #require(FolderRead.parsed(c["answer"]?.encoded ?? "", pieces, zone: zone), "\(id)"), said = BillPaper.read(got, paper: 1, text: text, mail: mailed)
            let i = try #require(FolderBill.merge(m, got, FolderBill.read(text, today: today, said: said, alone: true), said).lazy.compactMap(FolderBill.of).first, "\(id)")
            let shown = BillCases.case(1, i, paid: nil, today: today), want = c["expect"]
            #expect(fields(i) == fields(i).reduce(into: [:]) { $0[$1.key] = s(want, $1.key) }, "\(id)")
            #expect([shown.name, shown.state, shown.amount] == ["name", "state", "shown"].map { s(want, $0) }, "\(id)")
        }
    }

    @Test func theAnswerIsHeldAgainstTheMailTheNamesAndWhatThePersonSaid() throws {
        let all = try vectors("bills-side"), cases = try #require(all["sides"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let id = s(c, "id"), f = facts(c, all), answer = c["answer"].flatMap { $0.fields == nil ? nil : $0.encoded }
            let said = try answer.map { try #require(BillSide.parsed("Sure: \($0)", f), "\(id)") } ?? BillSide.Said()
            let known = BillSide.known((c["known"]?.items ?? []).enumerated().map { n, k in let i = info(k), e = step(n + 10, i); return i.side == BillSide.sent ? BillSide.sent(e, i, by: true) : e })
            let bill = info(try #require(c["bill"])), i = BillSide.filled(bill, said, f)
            #expect(BillSide.side(i, said, f, known).rawValue == s(c["expect"], "side"), "\(id)")
            for x in c["expect"]?.fields ?? [] where x.key != "side" { #expect((x.key == "why" ? i.why : fields(i)[x.key]) == x.value.text, "\(id) \(x.key)") }
        }
    }

    @Test func aPaperThatSpeaksAgainstBeingPaidIsAskedAbout() throws {
        let cases = try #require(vectors("bills-side")["unpaid"]?.items)
        #expect(cases.count > 30)
        for c in cases {
            let text = (c["lines"]?.items ?? []).compactMap(\.text).joined(separator: "\n")
            #expect(BillUnpaid.against(text, s(c, "words"), amount: s(c, "amount"), number: s(c, "number"), receipt: c["receipt"]?.flag == true, mail: c["mail"]?.flag == true) == c["expect"]?.flag, "\(s(c, "id"))")
        }
    }

    @Test func nothingReadableIsNoAnswerAndTheQuestionNamesTheAddressesLast() throws {
        let all = try vectors("bills-side"), f = facts(try #require(all["sides"]?.items?.first), all), asked = BillSide.input(f)
        #expect(BillSide.parsed("I cannot tell.", f) == nil && BillSide.parsed("{\"owner\":", f) == nil)
        #expect(asked.contains("to: accounts@muster.example\ncopy to: lena@harbour.example") && asked.hasSuffix("The owner's own addresses: lena@harbour.example, lena.h@oakpost.example"))
    }

    @Test func anInvoiceThatThePersonSentIsNoBillAndComesBackAsItWas() throws {
        let i = info(try #require(vectors("bills-side")["sides"]?.items?.first?["bill"])), e = step(1, i), sent = BillSide.sent(e, i, by: true)
        #expect(FolderBill.of(sent) == nil && sent.words == "Invoice to Muster GmbH, sent by you" && sent.confirmed)
        var back = try #require(BillSide.back(sent, "", [])), want = i
        want.side = BillSide.pays; want.looked = true
        #expect(FolderBill.of(back) == want)
        back.plan = e.plan
        #expect(back == e)
    }

    @Test func sumsNamesAndAddresses() throws {
        let all = try vectors("bills-side")
        for l in all["sums"]?.items ?? [] { let w = l.items?.compactMap(\.text) ?? []; #expect(BillTotals.shown(w[0], w[1]) == w[2]) }
        for l in all["names"]?.items ?? [] { let w = l.items?.compactMap(\.text) ?? []; #expect(FolderBill.who(w[0]) == w[1]) }
        let whole = try #require(all["whole"]?.items), named = try #require(all["named"]?.items), came = Day(s(all, "came"))!
        for l in whole { let w = l.items ?? []; #expect(BillPaper.place(w[0].text ?? "", w[1].text ?? "", w[2].text ?? "", came) == w[3].text, "\(w)") }
        for l in named { let w = l.items ?? []; #expect(BillSide.named(w[0].text ?? "", w[1].items?.compactMap(\.text) ?? []) == w[2].flag, "\(w)") }
        for l in all["addresses"]?.items ?? [] { #expect(BillSide.addresses(l.items?.first?.text ?? "") == l.items?.last?.items?.compactMap(\.text)) }
    }

    // MARK: Through the folder

    private final class Box: MailBackend, @unchecked Sendable {
        let own: String
        var items: [Mail] = []
        init(_ own: String) { self.own = own }
        func list(all: Bool, _ c: String, _ limit: Int) async throws -> [Mail] { Array(items.prefix(limit)) }
        func get(all: Bool, _ uid: Int) async throws -> Mail? { items.first { $0.uid == uid } }
        func file(all: Bool, _ uid: Int, _ a: Parsed.Attachment) async throws -> Data? { nil }
        func saveDraft(_ raw: Data) async throws {}
        func send(_ to: [String], _ raw: Data) async throws { Issue.record("nothing is sent") }
        func mark() async throws -> String { "" }
        func replies(to messageId: String) async throws -> [Mail] { [] }
    }
    /// One folder of bills with a mailbox and what the server answers about a paper, by a word that stands in the question.
    private final class Bench {
        let store: Store, box: Box, folder: Folder
        var work: FolderWork, answers: [(String, String)] = [], asked: [String] = [], offline = false
        /// What the decision model says of the section of a bill.
        var sections: [String: Double]?
        /// What it says of the words that a paper is called paid by.
        var proves: (String) -> Bool = { $0.contains("charged") }
        init(_ own: String, _ now: Date, _ zone: TimeZone) throws {
            store = try Store.temporary(); box = Box(own)
            var b = Mailbox(own, Provider(name: "Gmail", imap: "imap.example.com", smtp: "smtp.example.com"))
            b.id = 1; b.read = true
            let backend = box
            work = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in backend }), model: { throw CancellationError() }, now: { now }, zone: zone, language: "English")
            folder = work.startBills(boxes: [1])
            let model = FolderModel(room: 100_000) { system, user in try await MainActor.run { try self.answer(system, user) } }
            work = FolderWork(store: store, mail: work.mail, model: { model }, now: { now }, zone: zone, language: "English")
            work.section = { [unowned self] _ in sections }
            work.proven = { [unowned self] _, words in proves(words) }
        }
        func answer(_ system: String, _ user: String) throws -> String {
            #expect(system == BillSide.reading)
            if offline { throw MailFault.offline }
            asked.append(user)
            return try #require(answers.last { user.contains($0.0) }).1
        }
    }
    private var info: FolderBill.Info { FolderBill.Info(payee: "Beispiel Studio OU", amount: "23575.00", currency: "EUR", due: "2026-12-25", account: "EE382200221020145685", number: "BS-1", paper: BillPaper.pay, billedTo: "Muster GmbH").now }
    private let unsure = #"{"name":"none","owner":"payer","money":"open"}"#, paid = #"{"name":"billed_to","owner":"payer","money":"open"}"#
    private func with(_ i: FolderBill.Info, _ change: (inout FolderBill.Info) -> Void) -> FolderBill.Info { var i = i; change(&i); return i }

    /// A mail with one paper whose bill the reading kept.
    @discardableResult private func bill(_ b: Bench, _ n: Int, _ info: FolderBill.Info, to: String, from: String = "studio@beispiel-studio.example", text: String? = nil) -> Int {
        let f = b.folder, at = now.addingTimeInterval(-864_000 + Double(n))
        b.box.items.append(Mail(uid: n, from: from, name: "Beispiel Studio", to: to, subject: "Invoice", date: at, id: "<m\(n)@x.example>", unread: false, parsed: Parsed(headers: ["cc": own], text: "attached", links: [])))
        var m = FolderMail(id: f.numbered(), box: 1, uid: n, messageId: "<m\(n)@x.example>", sender: from, name: "Beispiel Studio", subject: "Invoice", at: at, text: "attached", place: .inside)
        m.read = true; m.readAt = now; m.found = at
        var p = FolderPapers.added(.shared, "invoice.pdf", nil, now: at, text: text ?? "Invoice BS-\(n) Total 23575.00 EUR")
        p.id = f.numbered(); p.part = m.id; p.read = true; p.readAt = now
        f.mails += [m, p]
        var e = step(f.numbered(), info)
        e.mail = p.id; e.at = at
        f.entries.append(e)
        return e.id
    }
    private func state(_ b: Bench) -> FolderState { FolderState(b.folder.mails, b.folder.entries, zone: zone, today: today) }
    private func cases(_ b: Bench) -> [BillCase] { BillCases.of(state(b), zone: zone, today: today) }
    private func side(_ b: Bench) async throws { try await b.work.sideBills(b.folder.id, fresh: []) }

    @Test func itIsAskedAboutOnceAndTheNextOneOfThatCompanyAsksNothing() async throws {
        let b = try Bench(own, now, zone); b.answers = [("Invoice BS-", unsure)]
        let first = bill(b, 1, info, to: "accounts@muster.example"); try await side(b)
        let c = try #require(cases(b).first)
        #expect(BillsPage.need(c) == "Did you send this invoice?" && BillsPage.ways(c).isEmpty && BillsPage.next(cases(b)).isEmpty)
        #expect(state(b).openSteps.isEmpty && state(b).askedBills.isEmpty && BillTotals.month(cases(b), today: today).due.isEmpty)
        #expect(BillsPage.notCounted(cases(b)) == "1 bill that needs a look is not counted.")
        #expect(b.asked.count == 1 && b.asked[0].contains("to: accounts@muster.example\ncopy to: \(own)"))

        let old = await b.work.sentBill(b.folder, first, sent: true)
        #expect(cases(b).isEmpty && state(b).stepCards.isEmpty)
        #expect(BillsPage.sent(state(b), zone, today).map { [$0.name, $0.amount] } == [["Muster GmbH", "23,575.00 EUR"]])
        bill(b, 2, with(info) { $0.number = "BS-2" }, to: "accounts@muster.example"); try await side(b); await b.work.joinBills(b.folder.id)
        #expect(cases(b).isEmpty && BillsPage.sent(state(b), zone, today).count == 2)
        // With another account it may be somebody else.
        bill(b, 3, with(info) { $0.number = "BS-3"; $0.account = "DE89370400440532013000" }, to: "accounts@muster.example"); try await side(b)
        #expect(cases(b).map(BillsPage.need) == ["Did you send this invoice?"])
        await b.work.undo(b.folder, entries: old)
        #expect(cases(b).count == 2)
    }

    @Test func aNoMakesItABillAgainAnswersTheOthersThatWaitAndIsNotAskedAgain() async throws {
        let b = try Bench(own, now, zone); b.answers = [("Invoice BS-", unsure)]
        let first = bill(b, 1, info, to: "accounts@muster.example"); bill(b, 2, with(info) { $0.number = "BS-2"; $0.due = "2027-01-25" }, to: "accounts@muster.example"); try await side(b)
        #expect(BillsPage.needs(cases(b)).count == 2)
        await b.work.sentBill(b.folder, first, sent: false)
        #expect(cases(b).map(\.state) == ["To pay", "To pay"] && state(b).openSteps.count == 2)
        bill(b, 3, with(info) { $0.number = "BS-3"; $0.account = "DE89370400440532013000"; $0.due = "2027-02-25" }, to: "accounts@muster.example"); try await side(b)
        #expect(BillsPage.needs(cases(b)).isEmpty && cases(b).count == 3)
    }

    @Test func theWayBackFromTheInvoicesThatThePersonSent() async throws {
        let b = try Bench(own, now, zone), e = bill(b, 1, info, to: own)
        await b.work.sentBill(b.folder, e, sent: true)
        let sent = try #require(BillsPage.sent(state(b), zone, today).first)
        await b.work.sentBill(b.folder, sent.id, sent: false)
        #expect(cases(b).map(\.state) == ["To pay"] && BillsPage.sent(state(b), zone, today).isEmpty)
        try await side(b)
        #expect(b.asked.isEmpty)
    }

    @Test func billsOfAnEarlierVersionAreLookedAtOnceAFewAtATimeAndNoneThatThePersonSpokeOf() async throws {
        let b = try Bench(own, now, zone), mine = with(info) { $0.payee = "Stromwerk"; $0.billedTo = "Lena Beispiel" }
        b.answers = [("Invoice BS-", paid)]
        for n in 1...7 { bill(b, n, with(mine) { $0.number = "BS-\(n)"; $0.due = "2027-0\(n)-25" }, to: own) }
        bill(b, 8, with(mine) { $0.number = "BS-8"; $0.due = "2027-08-25"; $0.typed = [FolderBill.day] }, to: own)
        bill(b, 9, with(mine) { $0.number = "BS-9"; $0.due = "2027-09-25"; $0.owed = true }, to: own)
        let before = cases(b).map { [$0.state, $0.amount] }
        for n in [5, 7, 7] { try await side(b); #expect(b.asked.count == n) }
        #expect(cases(b).map { [$0.state, $0.amount] } == before && BillsPage.needs(cases(b)).isEmpty)
    }

    @Test func aReceiptWithoutItsFieldsIsFilledAndAnInvoiceThatItsMailSaysWasChargedIsPaid() async throws {
        let b = try Bench(own, now, zone)
        bill(b, 1, FolderBill.Info(paper: BillPaper.receipt), to: own, text: "Lantern Cloud Ltd\nReceipt number 7\n€170.00 paid on December 17, 2026")
        bill(b, 2, with(info) { $0.payee = "Seeblick" }, to: own, text: "Invoice BS-2, charged to your card")
        b.answers = [("Receipt number 7", #"{"payee":"Lantern Cloud Ltd","amount":"€170.00","money":"taken","day":"2026-12-17"}"#), ("Invoice BS-2", #"{"name":"billed_to","owner":"payer","money":"taken","says":"charged to your card"}"#)]
        try await side(b)
        #expect(Set(cases(b).map { [$0.name, $0.amount, $0.state] }) == [["Lantern Cloud Ltd", "170.00 EUR", "Paid 17 Dec, by mail"], ["Seeblick", "23,575.00 EUR", "Paid, by mail"]])
        #expect(state(b).openSteps.isEmpty)
    }

    @Test func wordsThatDoNotSayThatItWasPaidCloseNoBillAndNeitherDoThoseThatNobodyCouldJudge() async throws {
        for (money, why) in [("taken", "This may be paid already."), ("will_be_taken", "This may be taken from your account by itself.")] { for (says, sure) in [("Total 1.00 EUR", true), ("charged to your card", false)] {
            let b = try Bench(own, now, zone); if !sure { b.proves = { _ in false } }
            bill(b, 1, with(info) { $0.billedTo = "Lena Beispiel"; $0.amount = "1.00" }, to: own, text: "Invoice BS-1, \(says)")
            b.answers = [("Invoice BS-1", #"{"name":"billed_to","owner":"payer","money":"\#(money)","says":"\#(says)"}"#)]
            try await side(b)
            let c = try #require(cases(b).first)
            #expect(BillsPage.need(c) == "There may be nothing to pay" && BillsPage.checkWhy(c.info) == why && c.open && BillsPage.ways(c).isEmpty, "\(money) \(says)")
        } }
    }

    @Test func anOldBillInDoubtIsAskedAboutAndHasToBePaidOnceThePersonSaysSo() async throws {
        let b = try Bench(own, now, zone); b.answers = [("Invoice BS-", #"{"name":"billed_to","owner":"payer","money":"taken","says":"Total 23575.00 EUR"}"#)]
        let e = bill(b, 1, with(info) { $0.billedTo = "Lena Beispiel"; $0.due = "2026-10-01" }, to: own); try await side(b)
        var c = try #require(cases(b).first)
        #expect(BillsPage.need(c) == "There may be nothing to pay" && BillsPage.ways(c).isEmpty && BillsPage.old(cases(b)).isEmpty)
        _ = b.work.fillBill(b.folder, step: e, owed: true); c = try #require(cases(b).first)
        #expect(!c.unknown && BillsPage.need(c) == nil && !BillsPage.ways(c).isEmpty)
    }

    @Test func aCollectorWhoWritesAboutAnInvoiceOfThePersonIsNoCompanyOfTheirs() async throws {
        let b = try Bench(own, now, zone); b.answers = [("Invoice BS-", unsure)]
        let e = bill(b, 1, with(info) { $0.looked = true }, to: "accounts@muster.example")
        bill(b, 2, with(info) { $0.payee = "Nordwest Inkasso"; $0.account = "DE89370400440532013000"; $0.kind = BillJoin.collector; $0.names = "BS-1"; $0.number = "77"; $0.join = BillJoin.same; $0.into = e; $0.rule = 1; $0.looked = true }, to: own)
        await b.work.sentBill(b.folder, e, sent: true)
        #expect(BillsPage.sent(state(b), zone, today).count == 2 && Set(BillSide.known(b.folder.entries).issuers.keys) == [BillSections.payeeKey("Beispiel Studio OU")])
        // Taken back, both are bills again.
        await b.work.sentBill(b.folder, e, sent: false)
        #expect(BillsPage.sent(state(b), zone, today).isEmpty)
    }

    @Test func withoutAnAnswerOfTheServerABillWaitsAsItIs() async throws {
        let b = try Bench(own, now, zone); b.offline = true
        bill(b, 1, info, to: "accounts@muster.example"); try await side(b)
        #expect(cases(b).map(\.state) == ["To pay"] && cases(b).first?.info.looked == false)
    }

    @Test func aStepToPayOutOfTheMailOfASentInvoiceIsNoStep() async throws {
        let b = try Bench(own, now, zone), e = bill(b, 1, info, to: own), mail = try #require(b.folder.mails.first { !$0.isPaper })
        var x = FolderEntry(kind: .step, label: "pay", words: "Pay the attached invoice", quote: "attached", mail: mail.id, at: mail.at)
        x.id = b.folder.numbered(); x.yours = true
        b.folder.entries.append(x)
        #expect(state(b).openSteps.count == 2)
        await b.work.sentBill(b.folder, e, sent: true)
        #expect(state(b).openSteps.isEmpty)
    }

    @Test func aClubThatThePersonPaysForBillsThemAndTheBillStaysOneToPay() async throws {
        let b = try Bench(own, now, zone); b.answers = [("Invoice BS-", unsure)]
        let shop = bill(b, 1, with(info) { $0.payee = "Bootsladen Nord"; $0.billedTo = "Ruderverein Musterstadt" }, to: "kasse@ruderverein.example"); try await side(b)
        await b.work.sentBill(b.folder, shop, sent: false)
        for (n, who) in ["Lena Beispiel", "Familie Beispiel"].enumerated() {
            bill(b, n + 2, with(info) { $0.payee = "Ruderverein Musterstadt"; $0.billedTo = who; $0.account = ""; $0.amount = "120.00"; $0.number = "RV-\(n)"; $0.link = "https://ruderverein.example/zahlen" }, to: own, from: "kasse@ruderverein.example")
        }
        try await side(b)
        #expect(BillsPage.sent(state(b), zone, today).isEmpty && BillsPage.needs(cases(b)).isEmpty)
        #expect(cases(b).filter { $0.name == "Ruderverein Musterstadt" }.map { $0.open && BillsPage.ways($0).first == .page } == [true, true])
    }

    @Test func aNoTakesBackWhatCountedAsSentByTheEarlierYesAlone() async throws {
        let b = try Bench(own, now, zone); b.answers = [("Invoice BS-", unsure)]
        let first = bill(b, 1, info, to: "accounts@muster.example"); try await side(b); await b.work.sentBill(b.folder, first, sent: true)
        bill(b, 2, with(info) { $0.number = "BS-2" }, to: "accounts@muster.example"); bill(b, 3, with(info) { $0.number = "BS-3"; $0.billedTo = "Kundin AG" }, to: "post@kundin.example"); try await side(b)
        #expect(BillsPage.sent(state(b), zone, today).count == 3)
        await b.work.sentBill(b.folder, first, sent: false)
        #expect(BillsPage.sent(state(b), zone, today).isEmpty && cases(b).filter(\.open).count == 3)
    }

    @Test func aCreditNoteThatIsAlsoAskedAboutKeepsItsDoubtAfterANo() async throws {
        let b = try Bench(own, now, zone); b.answers = [("Invoice BS-", #"{"name":"none","owner":"payer","money":"back","says":"Total 23575.00 EUR"}"#)]
        let e = bill(b, 1, info, to: "accounts@muster.example"); try await side(b)
        #expect(cases(b).map(BillsPage.need) == ["Did you send this invoice?"])
        await b.work.sentBill(b.folder, e, sent: false)
        let c = try #require(cases(b).first)
        #expect(BillsPage.need(c) == "There may be nothing to pay" && BillsPage.asks(c) && BillsPage.checkWhy(c.info) == "This may be a credit note.")
    }

    @Test func anInvoiceReadAsPaidThatIsOpenIsAskedAboutAndBothAnswersHold() async throws {
        let b = try Bench(own, now, zone); b.answers = [("Invoice BS-", paid)]
        let e = bill(b, 1, with(info) { $0.billedTo = "Lena Beispiel"; $0.paper = BillPaper.paid; $0.account = ""; $0.due = "" }, to: own, text: "Invoice BS-1 Total 23575.00 EUR\nIBAN EE38 2200 2210 2014 5685"); try await side(b)
        var c = try #require(cases(b).first)
        #expect(BillsPage.need(c) == "There may be nothing to pay" && BillsPage.checkWhy(c.info) == "This may be paid already." && c.info.account == "EE382200221020145685")
        let done = b.work.oldPaid(b.folder, [e]); c = try #require(cases(b).first)
        #expect(!c.open && BillsPage.need(c) == nil)
        _ = await b.work.unpaid(b.folder, c, try #require(b.folder.entries.first { $0.id == done.first })); c = try #require(cases(b).first)
        #expect(c.open && !c.info.check)
        try await side(b)
        #expect(cases(b).first?.open == true)
    }

    /// What the person can say of a bill. The bill is the first, and the second one may be the same.
    private enum Word: String, CaseIterable { case paid, unpaid, sameBill, otherBill, noBill, account, owed, taken, sum, day, noDay, pays, sent }
    private func say(_ w: Word, _ b: Bench, _ e: Int, _ o: Int) async throws {
        let f = b.folder, work = b.work
        switch w {
        case .paid: _ = try #require(work.done(f, step: e))
        case .unpaid:
            let d = try #require(work.done(f, step: e)), c = try #require(cases(b).first { $0.id == e }), done = try #require(f.entries.first { $0.id == d })
            _ = await work.unpaid(f, c, done)
        case .sameBill: #expect(!work.joinBill(f, step: o, same: true).isEmpty)
        case .otherBill: #expect(!work.joinBill(f, step: o, same: false).isEmpty)
        case .noBill: #expect(!(await work.takeOut(f, e)).isEmpty)
        case .account: _ = try #require(work.fillBill(f, step: e, account: "DE89370400440532013000"))
        case .owed: _ = try #require(work.fillBill(f, step: e, owed: true))
        case .taken: _ = try #require(work.fillBill(f, step: e, taken: true))
        case .sum: _ = try #require(work.fillBill(f, step: e, amount: "12.00", currency: "EUR"))
        case .day: _ = try #require(work.fillBill(f, step: e, day: Day("2027-01-03")!))
        case .noDay: _ = try #require(work.fillBill(f, step: e, noDay: true))
        case .pays: #expect(!(await work.sentBill(f, e, sent: false)).isEmpty)
        case .sent: #expect(!(await work.sentBill(f, e, sent: true)).isEmpty)
        }
    }
    private func keep(_ b: Bench, _ change: (Int, inout FolderBill.Info) -> Void) {
        for at in b.folder.entries.indices { if var i = FolderBill.of(b.folder.entries[at]) { change(b.folder.entries[at].id, &i); b.folder.entries[at].plan = FolderBill.write(i) } }
    }
    @Test func noAnswerOfThePersonIsChangedByTheSecondLookAlsoOnTheBillsOfAnEarlierVersion() async throws {
        struct Seen: Equatable { let id: Int, state: String, open: Bool, bill: [String], other: Int?, papers: [Int], need: String? }
        for w in Word.allCases { for answer in ["taken", "will_be_taken", "back", "open"] { for old in [false, true] where !old || w != .pays && w != .sent {
            let b = try Bench(own, now, zone), name = "\(w), \(answer), \(old ? "old" : "new")", credit = w == .owed, pair = w == .sameBill || w == .otherBill
            b.answers = [("Invoice BS-", #"{"name":"none","owner":"payer","money":"\#(answer)","says":"Total 23575.00 EUR","payer_account":"\#(info.account)"}"#)]
            let mine = with(info) { $0.billedTo = "Lena Beispiel"; $0.marked = !old }
            let e = bill(b, 1, with(mine) { if credit { $0.check = true; $0.why = "credit"; $0.noPay = "credit" } }, to: own, text: "Invoice BS-1\nIBAN \(info.account)\nTotal 23575.00 EUR" + (credit ? "\nCredit note" : ""))
            // The answer about the pair is what is tested, so the first of them was looked at.
            let o = pair ? bill(b, 2, with(mine) { $0.join = BillJoin.ask; $0.ask = e; $0.rule = 2; $0.account = "DE89370400440532013000" }, to: own, text: "Invoice BS-1\nTotal 23575.00 EUR") : 0
            if pair { keep(b) { id, i in if id == e { i.looked = true } } }
            try await say(w, b, e, o)
            // What 0.19.0 and 0.20.0 kept of it.
            if old { keep(b) { id, i in i.looked = pair && id == e; i.marked = false; i.owed = false } }
            func seen() -> [Seen] { cases(b).map { c in Seen(id: c.id, state: c.state, open: c.open, bill: [c.info.amount, c.info.due, c.info.account], other: c.compare?.other, papers: c.papers.map(\.step), need: BillsPage.need(c)) } }
            let before = seen(), sent = BillsPage.sent(state(b), zone, today)
            try await side(b)
            // Nothing was kept of that one: it only may not be called paid.
            if old, w == .unpaid { #expect(cases(b).map(\.open) == [true] && cases(b)[0].paidProof == nil, "\(name)") }
            else { #expect(seen() == before && BillsPage.sent(state(b), zone, today) == sent, "\(name)") }
        } } }
    }

    @Test func aWordOfThePersonCountsForTheOlderPapersOfTheBillToo() async throws {
        let b = try Bench(own, now, zone), mine = with(info) { $0.billedTo = "Lena Beispiel" }
        b.answers = [("Invoice BS-", #"{"name":"none","owner":"payer","money":"taken","says":"Total 23575.00 EUR"}"#)]
        let e = bill(b, 1, mine, to: own)
        bill(b, 2, with(mine) { $0.kind = BillJoin.reminder; $0.join = BillJoin.same; $0.into = e; $0.rule = 1; $0.owed = true; $0.looked = true }, to: own)
        try await side(b)
        #expect(cases(b).map(\.open) == [true])
    }

    @Test func aMedicalPaperThatThePersonSentStaysUnderTheLockAndNamesNobody() async throws {
        let b = try Bench(own, now, zone); b.answers = [("Invoice BS-", unsure)]; b.sections = ["medical": 0.9]
        let practice = with(info) { $0.payee = "Praxis Beispiel"; $0.billedTo = "Ann Muster"; $0.section = "medical"; $0.how = "model" }
        let first = bill(b, 1, practice, to: "ann@muster.example"); try await side(b)
        func under() -> [Int: String] { BillCases.medical(state(b), zone: zone, today: today) }
        let before = Set(under().keys)
        #expect(before.count == 2)
        await b.work.sentBill(b.folder, first, sent: true)
        #expect(Set(under().keys) == before)
        // The next one counts as sent by itself, before its section is known.
        bill(b, 2, with(practice) { $0.number = "BS-2"; $0.section = ""; $0.how = "" }, to: "ann@muster.example"); try await side(b); await b.work.sectionBills(b.folder.id)
        #expect(cases(b).isEmpty && under().count == 4)
        let names = ["Praxis", "Ann", "Muster"], sent = BillsPage.sent(state(b), zone, today), rows = Set(under().keys)
        #expect(sent.count == 2)
        let words = Array(under().values) + state(b).timeline.filter { BillSide.of($0) != nil }.map(\.words) + sent.map { $0.shut.name + $0.shut.line }
        #expect(!words.contains { w in names.contains { w.contains($0) } })
        #expect(sent.allSatisfy { $0.hidden(rows) && !$0.hidden([]) })
        // Taken back, it is a medical bill as before.
        await b.work.sentBill(b.folder, first, sent: false)
        #expect(before.isSubset(of: under().keys))
    }

    @Test func whatMayBeAMedicalBillStaysUnderTheLockOnceItWasSent() async throws {
        let b = try Bench(own, now, zone)
        let a = bill(b, 1, with(info) { $0.section = "medical"; $0.how = "model"; $0.looked = true }, to: own)
        let other = bill(b, 2, with(info) { $0.section = BillSections.oneOff; $0.how = "model"; $0.join = BillJoin.ask; $0.ask = a; $0.rule = 2; $0.looked = true }, to: own)
        bill(b, 3, with(info) { $0.payee = "Gable Roofing"; $0.number = "9"; $0.section = BillSections.oneOff; $0.how = "model"; $0.looked = true }, to: own)
        func under() -> Set<Int> { Set(BillCases.medical(state(b), zone: zone, today: today).keys) }
        let before = under()
        #expect(before.count == 4)
        await b.work.sentBill(b.folder, other, sent: true)
        #expect(under() == before)
    }

    // MARK: What the person said of one bill of a company counts for its others, see `BillVendor`. The rules are in bills-vendor.json.

    private var power: FolderBill.Info { with(FolderBill.Info(payee: "Riverside Energy", amount: "84.00", currency: "EUR", section: "subscriptions", how: "model", paper: BillPaper.pay).now) { $0.looked = true } }
    private func next(_ b: Bench, _ n: Int, _ i: FolderBill.Info, more: String = "") async -> Int {
        let e = bill(b, n, with(i) { if $0.number.isEmpty { $0.number = "R-\(n)" } }, to: own, text: "Riverside Energy\nInvoice R-\(n)\nTotal \(i.amount) EUR\(more)")
        await b.work.joinBills(b.folder.id)
        return e
    }
    private func needs(_ b: Bench) -> [Int: String] { Dictionary(uniqueKeysWithValues: cases(b).map { ($0.id, BillsPage.need($0) ?? "") }) }
    private func kept(_ b: Bench, _ but: Int = 0) -> [FolderEntry] { b.folder.entries.filter { $0.id != but }.sorted { $0.id < $1.id } }
    private let noDay = "The day to pay by could not be read", nothing = "There may be nothing to pay"

    @Test func noDayToPayByCountsForTheBillsThatWaitAndForNewOnesAndUndoGivesAllOfThemBack() async throws {
        let b = try Bench(own, now, zone), a = await next(b, 1, power), c = await next(b, 2, power), other = await next(b, 3, with(power) { $0.payee = "Quill Books" }), before = kept(b)
        let old = try #require(b.work.fillBill(b.folder, step: a, noDay: true))
        #expect(b.work.others(b.folder, a)?.count == 1)
        let d = await next(b, 4, power)
        #expect(needs(b) == [a: "", c: "", other: noDay, d: ""] && b.work.others(b.folder, a)?.count == 2)
        // One that names a day keeps it.
        let e = await next(b, 5, with(power) { $0.due = "2027-01-15" })
        #expect(b.folder.entries.first { $0.id == e }.map { [$0.due, FolderBill.of($0)?.follows] } == ["2027-01-15", ""])
        await b.work.undo(b.folder, entries: [old])
        #expect(kept(b).filter { x in before.contains { $0.id == x.id } } == before && needs(b)[d] == noDay)
    }

    @Test func anAnswerIsTakenBackWhereItWasGivenAndOnABillThatFollowsAndThatHasUndo() async throws {
        let b = try Bench(own, now, zone), a = await next(b, 1, power), c = await next(b, 2, power), before = kept(b)
        _ = b.work.fillBill(b.folder, step: a, noDay: true)
        let said = kept(b)
        var old = b.work.takeBack(b.folder, c)
        #expect(needs(b) == [a: "", c: noDay] && b.work.others(b.folder, a) == nil)
        let d = await next(b, 3, power)
        #expect(needs(b)[d] == noDay)
        await b.work.undo(b.folder, entries: old)
        #expect(kept(b, d) == said && needs(b)[d] == "")
        old = b.work.takeBack(b.folder, a)
        #expect(Set(needs(b).values) == [noDay] && kept(b, d).map { FolderBill.of($0)?.noDay } == before.map { FolderBill.of($0)?.noDay })
        await b.work.undo(b.folder, entries: old)
        #expect(kept(b, d) == said)
    }

    @Test func whatIsTakenByItselfCountsForTheNextOneWhenItsPaperSaysSoTooAndNeverForANewAccount() async throws {
        let b = try Bench(own, now, zone), open = with(power) { $0.due = "2027-01-15"; $0.account = "DE89370400440532013000"; $0.looked = false }
        b.answers = [("Invoice R-", #"{"name":"billed_to","owner":"payer","money":"will_be_taken","says":"by direct debit"}"#)]; b.proves = { _ in false }
        let a = await next(b, 1, open), c = await next(b, 2, with(open) { $0.due = "2027-02-15" }), d = await next(b, 3, with(open) { $0.due = "2027-03-15"; $0.account = "FR1420041010050500013M02606" })
        try await side(b)
        #expect(Set(needs(b).values) == [nothing])
        _ = b.work.fillBill(b.folder, step: a, taken: true)
        #expect(cases(b).filter(\.open).map(\.id) == [d] && cases(b).first { $0.id == c }?.info.paper == BillPaper.debit && needs(b)[d] == nothing)
        // The look at a bill that follows is not asked for again, and says nothing new.
        let n = b.asked.count
        try await side(b)
        #expect(b.asked.count == n && b.folder.entries.first { $0.id == c }.flatMap(FolderBill.of)?.follows == BillVendor.taken)
        // A reminder of it is a paper of its own, and asks.
        let r = await next(b, 4, with(open) { $0.number = "R-2"; $0.kind = BillJoin.reminder; $0.due = "2027-02-28"; $0.looked = true })
        #expect(cases(b).contains { $0.open && $0.papers.contains { $0.step == r } })
    }

    @Test func thatOneBillIsPaidClosesNoOtherBillOfTheCompanyWhateverTheLookSaidOfIt() async throws {
        let b = try Bench(own, now, zone), open = with(power) { $0.due = "2027-01-15"; $0.looked = false }
        b.answers = [("Invoice R-", #"{"name":"billed_to","owner":"payer","money":"taken","says":"Total"}"#)]; b.proves = { _ in false }
        let a = await next(b, 1, open), c = await next(b, 2, with(open) { $0.amount = "91.20"; $0.due = "2027-02-15" })
        try await side(b)
        let before = kept(b), done = b.work.oldPaid(b.folder, [a])
        #expect(b.work.others(b.folder, a) == nil && cases(b).filter(\.open).map(\.id) == [c] && needs(b)[c] == nothing)
        let d = await next(b, 3, with(open) { $0.due = "2027-03-15" })
        try await side(b)
        #expect(cases(b).first { $0.id == d }?.open == true)
        b.work.untell(b.folder, done)
        #expect(kept(b, d) == before && needs(b).values.filter { $0 == nothing }.count == 3)
    }

    @Test func aPaymentOfAnIfOrForAnEarlierBillOrBesideAnOpenBalanceClosesNoBillAlsoWhenTheDecisionModelBelievesIt() async throws {
        for (says, more) in [("you have already paid", "If you have already paid, please ignore this letter."), ("last payment was received", "Your last payment was received."), ("Payment received", "Payment received\nOutstanding balance 84.00 EUR"), ("Amount paid", "Amount paid 0.00 EUR")] {
            let b = try Bench(own, now, zone)
            b.answers = [("Invoice R-", #"{"name":"billed_to","owner":"payer","money":"taken","says":"\#(says)"}"#)]; b.proves = { _ in true }
            _ = await next(b, 1, with(power) { $0.due = "2027-01-15"; $0.looked = false }, more: "\n\(more)")
            try await side(b)
            let c = try #require(cases(b).first)
            #expect(c.open && BillsPage.need(c) == nothing, "\(says)")
        }
    }

    @Test func noDayToPayByCountsForABillWithAnotherAccountWhoseWarningStays() async throws {
        let b = try Bench(own, now, zone), a = await next(b, 1, with(power) { $0.account = "DE89370400440532013000" }), c = await next(b, 2, with(power) { $0.account = "FR1420041010050500013M02606" })
        func warns() -> [String] { cases(b).sorted { $0.id < $1.id }.map(\.newAccount) }
        let before = warns()
        _ = b.work.fillBill(b.folder, step: a, noDay: true)
        #expect(needs(b) == [a: "", c: ""] && warns() == before && b.work.others(b.folder, a) == ["84.00 EUR (R-2)"])
    }

    @Test func anOfferOfADirectDebitIsNotFollowedAsOneThatIsTaken() async throws {
        let b = try Bench(own, now, zone), open = with(power) { $0.due = "2027-01-15"; $0.looked = false }
        b.answers = [("Invoice R-1", #"{"name":"billed_to","owner":"payer","money":"will_be_taken","says":"by direct debit"}"#), ("Invoice R-2", #"{"name":"billed_to","owner":"payer","money":"will_be_taken","says":"set up a direct debit"}"#)]
        let a = await next(b, 1, open), c = await next(b, 2, open, more: "\nYou can set up a direct debit if you like.")
        try await side(b)
        _ = b.work.fillBill(b.folder, step: a, taken: true)
        #expect(cases(b).filter(\.open).map(\.id) == [c])
    }

    @Test func nothingToPayTakesTheNextOneOfTheSameKindOutTooNeverAMedicalOneAndAnAnswerSurvivesABackup() async throws {
        let b = try Bench(own, now, zone), note = with(power) { $0.due = "2027-01-15"; $0.paperWord = "Credit note"; $0.looked = false }
        b.answers = [("R-", #"{"name":"billed_to","owner":"payer","money":"back","says":"credit"}"#)]
        let a = await next(b, 1, note), c = await next(b, 2, note)
        try await side(b)
        let before = kept(b), old = try #require(b.work.fillBill(b.folder, step: a, nothing: true))
        #expect(cases(b).isEmpty && b.work.others(b.folder, a)?.count == 1)
        for i in b.folder.entries.compactMap(FolderBill.of) { #expect(try JSONDecoder().decode(FolderBill.Info.self, from: Data(FolderBill.write(i).utf8)) == i) }
        await b.work.undo(b.folder, entries: [old])
        #expect(kept(b) == before && Set(needs(b).keys) == [a, c])
        b.work.moveBill(b.folder, step: c, to: "medical")
        _ = b.work.fillBill(b.folder, step: a, nothing: true)
        #expect(Array(needs(b).keys) == [c])
    }

    @Test func aBillThatWasTakenOutHidesNoOtherBillOfThatDayAndTheSameOneInAnotherMailStaysOut() async throws {
        let b = try Bench(own, now, zone), one = with(power) { $0.due = "2027-01-15"; $0.number = "RE-20270" }
        let a = await next(b, 1, one), c = await next(b, 2, with(one) { $0.payee = "Quill Books"; $0.amount = "12.00"; $0.number = "" })
        let d = await next(b, 3, with(one) { $0.join = BillJoin.new }), r = await next(b, 4, with(one) { $0.kind = BillJoin.reminder; $0.join = BillJoin.new })
        await b.work.takeOut(b.folder, a)
        #expect(Set(needs(b).keys) == [c, r] && b.folder.entries.first { $0.id == d }?.replaced == a)
    }

    @Test func aBillThatAnOldVersionCalledPaidStaysPaidWhenItsCurrencyIsTyped() async throws {
        let b = try Bench(own, now, zone), a = await next(b, 1, with(power) { $0.payee = ""; $0.currency = "" }), words = try #require(b.folder.entries.first { $0.id == a }).words
        b.folder.entries.append(FolderEntry(id: b.folder.numbered(), kind: .event, label: FolderEntry.done, words: FolderState.did(words), quote: "Done", mail: 0, message: UUID(), at: now, fix: .mine, fixed: now, plan: BillMail.writePaid(.init(day: "2026-12-11"))))
        #expect(cases(b).first?.open == false)
        let before = kept(b), old = try #require(b.work.fillBill(b.folder, step: a, currency: "eur")), c = try #require(cases(b).first)
        #expect(!c.open && c.amount == "84.00 EUR")
        await b.work.undo(b.folder, entries: [old])
        #expect(kept(b) == before)
    }

    // MARK: Not a bill, its name, and one bill that came in two ways.

    private func sums(_ b: Bench) -> [String] { BillTotals.month(cases(b), today: today).settled.map(BillTotals.text) }
    /// What an app that starts again finds: the same steps and mails, read by a folder of its own.
    private func again(_ b: Bench) async throws { try await side(b); await b.work.joinBills(b.folder.id); b.work.settle(b.folder) }

    @Test func notABillTakesAPaidBillThatNamesNobodyOutOfTheBillsAndTheSumsForGoodAndItCanComeBack() async throws {
        let b = try Bench(own, now, zone), big = with(FolderBill.Info(amount: "48250.00", currency: "EUR", number: "Z-1", paper: BillPaper.paid, paid: "2026-12-11")) { $0.looked = true; $0.marked = true }
        let other = await next(b, 1, with(power) { $0.paper = BillPaper.paid; $0.paid = "2026-12-02" }), a = await next(b, 2, big)
        #expect(sums(b) == ["48,334.00 EUR"])
        let before = kept(b), old = b.work.notBill(b.folder, step: a)
        #expect(cases(b).map(\.id) == [other] && sums(b) == ["84.00 EUR"] && b.work.others(b.folder, a) == nil)
        let row = try #require(BillsPage.noBill(state(b)).first), said = BillVendor.nothing(b.folder.mails, b.folder.entries)[row.id]
        #expect(said.flatMap(FolderBill.of).map(BillVendor.none) == "48,250.00 EUR. Not a bill, as you said.")
        try await again(b)
        let twin = await next(b, 3, big)
        try await again(b)
        #expect(cases(b).map(\.id) == [other] && sums(b) == ["84.00 EUR"] && BillsPage.noBill(state(b)).count == 2)
        #expect(b.folder.mails.count { $0.place == .inside } == 6)
        await b.work.undo(b.folder, entries: old)
        #expect(kept(b, twin) == before && sums(b) == ["48,334.00 EUR"])
        let c = try #require(cases(b).first { $0.papers.contains { $0.step == a } }).id
        b.work.notBill(b.folder, step: c)
        #expect(cases(b).map(\.id) == [other])
        b.work.takeBack(b.folder, c)
        #expect(sums(b) == ["48,334.00 EUR"] && BillsPage.noBill(state(b)).isEmpty)
    }

    @Test func aTypedNameStaysThroughTheNextReadingAndIsTakenBackWithUndoOrByTypingTheOneOfThePaper() async throws {
        let b = try Bench(own, now, zone), a = await next(b, 1, with(power) { $0.payee = ""; $0.due = "2027-01-15"; $0.number = "R-1" }), before = kept(b)
        #expect(cases(b).first?.name == "A bill")
        let old = b.work.nameBill(b.folder, step: a, name: " Harbour Print ")
        try await again(b)
        let c = try #require(cases(b).first)
        #expect(c.name == "Harbour Print" && c.info.payee.isEmpty && BillsPage.need(c) == nil)
        await b.work.undo(b.folder, entries: old)
        #expect(kept(b) == before)
        let d = await next(b, 2, with(power) { $0.due = "2027-02-15"; $0.number = "R-2" })
        b.work.nameBill(b.folder, step: d, name: "Power")
        #expect(cases(b).first { $0.id == d }.map { [$0.name, $0.info.payee] } == ["Power", "Riverside Energy"])
        b.work.nameBill(b.folder, step: d, name: "Riverside Energy")
        #expect(cases(b).first { $0.id == d }?.info.named == "")
    }

    @Test func oneCompanyInTwoWaysOfWritingAndPaidOnOneDayIsAskedAboutAndEitherAnswerEndsIt() async throws {
        let b = try Bench(own, now, zone), print = with(power) { $0.payee = "Harbour Print Ltd."; $0.amount = "96.00" }
        let a = await next(b, 1, with(print) { $0.paper = BillPaper.paid; $0.paid = today.iso }), d = await next(b, 2, with(print) { $0.payee = "Harbour Print Limited"; $0.due = "2026-12-24" })
        for n in b.folder.entries.indices { if var i = FolderBill.of(b.folder.entries[n]) { i.number = ""; b.folder.entries[n].plan = FolderBill.write(i) } }
        b.work.done(b.folder, step: d)
        let c = try #require(cases(b).first { $0.compare != nil }), cmp = try #require(c.compare), before = kept(b)
        #expect(!c.open && BillsPage.need(c) == "May be the same bill as another one" && sums(b) == ["96.00 EUR"])
        let old = b.work.joinBill(b.folder, step: cmp.step, same: true, other: cmp.there.step)
        try await again(b)
        #expect(cases(b).count == 1 && sums(b) == ["96.00 EUR"])
        await b.work.undo(b.folder, entries: old)
        #expect(kept(b) == before && Set(cases(b).map(\.id)) == [a, d])
        b.work.joinBill(b.folder, step: cmp.step, same: false, other: cmp.there.step)
        try await again(b)
        #expect(cases(b).count == 2 && cases(b).allSatisfy { $0.compare == nil } && sums(b) == ["192.00 EUR"])
    }

    @Test func aPaidBillThatThePersonSentThemselvesGoesToTheInvoicesTheySentAndComesBackPaid() async throws {
        let b = try Bench(own, now, zone), a = await next(b, 1, with(power) { $0.paper = BillPaper.paid; $0.paid = "2026-12-02" })
        await b.work.sentBill(b.folder, a, sent: true)
        #expect(cases(b).isEmpty && BillsPage.sent(state(b), zone, today).count == 1)
        await b.work.sentBill(b.folder, a, sent: false)
        #expect(cases(b).first?.open == false && cases(b).first.flatMap(BillsPage.need) == nil)
    }

    /// The word of an old version that a bill is paid, which finds it by the words of its step.
    private func said(_ b: Bench, _ words: String, _ day: String) {
        b.folder.entries.append(FolderEntry(id: 900 + b.folder.entries.count, kind: .event, label: FolderEntry.done, words: FolderState.did(words), quote: "Done", mail: 0, message: UUID(), at: now, fix: .mine, fixed: now, plan: #"{"how":"you","day":"\#(day)"}"#))
    }
    @Test func aBillThatAnOldVersionCalledPaidIsStillPaidAfterANameNotABillAndTheWayBack() async throws {
        let b = try Bench(own, now, zone), a = await next(b, 1, with(power) { $0.payee = ""; $0.amount = "1199000.00" }), words = try #require(b.folder.entries.first { $0.id == a }).words
        said(b, words, "2026-12-11")
        #expect(cases(b).first?.open == false)
        b.work.nameBill(b.folder, step: a, name: "Harbour Print")
        #expect(cases(b).first?.open == false)
        b.work.notBill(b.folder, step: a)
        #expect(cases(b).isEmpty)
        b.work.takeBack(b.folder, a)
        #expect(cases(b).first?.open == false && cases(b).first?.name == "Harbour Print")
    }

    @Test func notABillLeavesTheOtherBillThatStoodBesideIt() async throws {
        let b = try Bench(own, now, zone), one = with(power) { $0.due = "2027-01-15"; $0.number = "R-1"; $0.join = BillJoin.new }
        let a = await next(b, 1, one), d = await next(b, 2, one), before = kept(b), old = b.work.notBill(b.folder, step: d)
        #expect(cases(b).map(\.id) == [a])
        try await again(b)
        #expect(cases(b).map(\.id) == [a])
        await b.work.undo(b.folder, entries: old)
        #expect(kept(b) == before && cases(b).count == 2)
    }

    @Test func aMedicalBillThatIsNoneStaysUnderTheLock() async throws {
        let b = try Bench(own, now, zone), a = await next(b, 1, with(power) { $0.payee = "Fennel Dental"; $0.section = BillSections.medical; $0.due = "2027-01-15" }), under = BillCases.medical(state(b), zone: zone, today: today)
        #expect(!under.isEmpty)
        b.work.notBill(b.folder, step: a)
        #expect(BillCases.medical(state(b), zone: zone, today: today) == under)
    }

    /// The page of an update: everything was read and settled by an older version, and no mail is read anew.
    @Test func aPageOfAnOlderVersionNamesItsBillsAndNotABillHoldsThroughALookASecondMailARestartAndABackup() async throws {
        let b = try Bench(own, now, zone)
        func put(_ n: Int, _ who: String, _ sum: String, _ number: String, _ change: (inout FolderBill.Info) -> Void) -> Int {
            var i = FolderBill.Info(payee: who, amount: sum, currency: "EUR", number: number); i.looked = true; i.marked = true; change(&i)
            return bill(b, n, i, to: own, text: "Total \(sum)")
        }
        let huge = put(1, "", "1199000.00", "") { $0.paper = BillPaper.paid; $0.paid = "2026-12-11" }, late = put(2, "Nordlicht Strom", "61.00", "N-1") { $0.due = "2026-09-01" }
        let open = put(3, "Birch Water", "40.00", "W-1") { $0.due = "2027-01-10" }, unknown = put(4, "Birch Water", "40.00", "W-2") { $0.due = "2026-08-10" }, hand = put(5, "Birch Water", "40.00", "W-3") { $0.due = "2026-11-10" }
        _ = put(6, "Harbour Print Ltd.", "96.00", "") { $0.paper = BillPaper.paid; $0.paid = "2026-12-20" }
        let print = put(7, "Harbour Print Limited", "96.00", "") { $0.due = "2026-12-24" }, coin = put(8, "Quill Books", "12.00", "Q-1") { $0.currency = ""; $0.paper = BillPaper.paid; $0.paid = "2026-12-05" }
        for (id, day) in [(hand, "2026-12-11"), (print, "2026-12-20")] { said(b, try #require(b.folder.entries.first { $0.id == id }).words, day) }
        func one(_ id: Int) throws -> BillCase { try #require(cases(b).first { $0.id == id }) }
        #expect(try one(huge).name == "A bill" && one(late).name == "Nordlicht Strom" && one(coin).info.currency.isEmpty)
        #expect(try one(open).open && one(unknown).open && !one(hand).open && Set(cases(b).filter(\.unknown).map(\.id)) == [late, unknown])
        #expect(cases(b).count { $0.compare != nil } == 1 && sums(b).contains("1,199,136.00 EUR"), "\(sums(b))")
        b.work.notBill(b.folder, step: huge); b.work.notBill(b.folder, step: unknown)
        func gone(_ at: String, _ l: [BillCase]) {
            let ids = Set(l.map(\.id))
            #expect(ids.isDisjoint(with: [huge, unknown]) && ids.isSuperset(of: [open, hand, late, coin]) && !BillTotals.month(l, today: today).settled.map(BillTotals.text).contains { $0.contains("1,199") }, "\(at)")
        }
        gone("at once", cases(b)); try await again(b); gone("next look", cases(b))
        let copy = put(9, "", "1199000.00", "") { $0.paper = BillPaper.paid; $0.paid = "2026-12-11" }
        try await again(b); gone("second mail", cases(b))
        #expect(!cases(b).contains { $0.papers.contains { $0.step == copy } })
        let copied = FolderCopy.of([b.folder], [:]).copy, back = try JSONDecoder().decode(FolderCopy.self, from: JSONEncoder().encode(copied)), restored = try #require(back.all([:]).first)
        // A backup counts its rows anew, so the bills are told by what they show.
        func shown(_ l: [BillCase]) -> [String] { l.map { "\($0.name) \($0.amount) \($0.state)" }.sorted() }
        #expect(shown(BillCases.of(FolderState(restored.mails, restored.entries, zone: zone, today: today), zone: zone, today: today)) == shown(cases(b)))
        b.work.nameBill(b.folder, step: open, name: "Water at home"); try await again(b)
        #expect(try one(open).name == "Water at home" && one(hand).name == "Birch Water")
    }

    @Test(arguments: [true, false]) func aReceiptAndABillThatThePersonCalledPaidAreAskedAboutInEitherOrder(receiptFirst: Bool) async throws {
        let b = try Bench(own, now, zone), print = with(power) { $0.payee = "Harbour Print Ltd."; $0.amount = "96.00"; $0.join = BillJoin.new }
        let receipt = with(print) { $0.paper = BillPaper.receipt; $0.paid = today.iso }, open = with(print) { $0.payee = "Harbour Print Limited"; $0.due = "2026-12-24" }
        let one = await next(b, 1, receiptFirst ? receipt : open), two = await next(b, 2, receiptFirst ? open : receipt)
        for n in b.folder.entries.indices { if var i = FolderBill.of(b.folder.entries[n]) { i.number = ""; b.folder.entries[n].plan = FolderBill.write(i) } }
        b.work.done(b.folder, step: receiptFirst ? two : one)
        #expect(cases(b).count { $0.compare != nil } == 1 && sums(b) == ["96.00 EUR"])
    }
}
private extension FolderBill.Info {
    /// As this version keeps a bill.
    var now: Self { var i = self; i.marked = true; return i }
}
