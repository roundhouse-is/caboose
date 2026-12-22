import Foundation
import Testing
@testable import Caboose

/// Shared vectors for bill mail triage, paid receipts, wording, and re-ask drafts (bills-mail.json).
@MainActor struct BillMailTests {
    private func doc() throws -> JSON { try vectors("bills-mail") }
    private func s(_ m: JSON, _ k: String) -> String { m[k]?.text ?? "" }
    private func b(_ m: JSON, _ k: String) -> Bool { m[k]?.flag ?? false }
    private func n(_ m: JSON, _ k: String) -> Int { m[k]?.count ?? 0 }

    private func caseFrom(_ o: JSON) -> BillCase {
        let info = FolderBill.Info(
            payee: s(o, "payee"),
            amount: s(o, "amount"),
            currency: s(o, "currency"),
            reference: s(o, "reference"),
            number: s(o, "number")
        )
        return BillCases.case(n(o, "id"), info, paid: b(o, "open") ? nil : Day("2026-12-10"), today: Day("2026-12-19")!, open: b(o, "open"))
    }

    @Test func sinceDateMatchesVectors() throws {
        for o in try doc()["since"]?.items ?? [] {
            let today = try #require(Day(s(o, "today")))
            let got = BillMail.sinceDate(today: today, months: n(o, "months")).iso
            #expect(got == s(o, "expect"), "\(s(o, "id"))")
        }
    }

    @Test func triageMatchesVectors() throws {
        for o in try doc()["triage"]?.items ?? [] {
            let odds: [String: Double]?
            if let fields = o["odds"]?.fields {
                odds = Dictionary(uniqueKeysWithValues: fields.compactMap { f in f.value.double.map { (f.key, $0) } })
            } else {
                odds = nil
            }
            let want = o["expect"]?.text
            #expect(BillMail.triage(odds) == want, "\(s(o, "id"))")
        }
    }

    @Test func cleanWhoNeverShowsEmailAddress() throws {
        for o in try doc()["cleanWho"]?.items ?? [] {
            #expect(BillMail.cleanWho(s(o, "raw"), fallback: s(o, "fallback")) == s(o, "expect"), "\(s(o, "id"))")
        }
    }

    @Test func paidReadMatchesVectors() throws {
        let zone = TimeZone(identifier: "UTC")!
        let fmt = ISO8601DateFormatter()
        for o in try doc()["paidRead"]?.items ?? [] {
            let mo = try #require(o["mail"])
            let at = fmt.date(from: s(mo, "at")) ?? .now
            var mail = FolderMail()
            mail.id = n(mo, "id")
            mail.box = b(mo, "isPaper") ? 0 : 1
            mail.uid = 1
            mail.sender = s(mo, "sender")
            mail.name = s(mo, "senderName")
            mail.subject = "Mail"
            mail.at = at
            mail.text = s(mo, "text")
            mail.own = b(mo, "own")
            mail.failed = b(mo, "failed")
            mail.paper = b(mo, "isPaper") ? .mail : nil
            let entries: [FolderEntry] = (o["entries"]?.items ?? []).map { eo in
                var e = FolderEntry(kind: .bill, label: s(eo, "label"), words: "", quote: s(eo, "quote"), mail: mail.id, at: at)
                e.value = s(eo, "value")
                let d = s(eo, "doubt")
                if d == "compare" { e.doubt = .compare }
                return e
            }
            let got = BillMail.readPaid(entries, mail: mail, zone: zone)
            if let want = o["expect"], want.fields != nil {
                let g = try #require(got, "\(s(o, "id"))")
                #expect(g.how == s(want, "how"))
                #expect(g.who == s(want, "who"))
                #expect(g.amount == s(want, "amount"))
                #expect(g.currency == s(want, "currency"))
                #expect(g.number == s(want, "number"))
                #expect(g.day == s(want, "day"))
                #expect(g.title == s(want, "title"))
            } else {
                #expect(got == nil, "\(s(o, "id"))")
            }
        }
    }

    @Test func paidMatchMatchesVectors() throws {
        for o in try doc()["paidMatch"]?.items ?? [] {
            let ro = try #require(o["read"])
            let read = BillMail.PaidRead(how: s(ro, "how"), who: s(ro, "who"), amount: s(ro, "amount"), currency: s(ro, "currency"), number: s(ro, "number"), day: s(ro, "day"), title: s(ro, "title"), quote: "", mailId: n(ro, "mailId"))
            let cases = (o["cases"]?.items ?? []).map(caseFrom)
            let want = o["expect"]?.count
            #expect(BillMail.matchPaid(read, cases: cases) == want, "\(s(o, "id"))")
        }
    }

    @Test func paidWordsMatchVectors() throws {
        for o in try doc()["paidWords"]?.items ?? [] {
            let dayStr = o["day"]?.text
            let day = dayStr.flatMap(Day.init)
            let proof = BillMail.PaidProof(how: s(o, "how"), who: s(o, "who"), day: dayStr ?? "", title: s(o, "title"))
            let today = try #require(Day(s(o, "today")))
            let got = BillMail.paidWords(proof, paid: day, today: today, caseName: s(o, "caseName"))
            #expect(got == s(o, "expect"), "\(s(o, "id"))")
            #expect(!got.contains("@"), "\(s(o, "id")) leaked @: \(got)")
        }
    }

    @Test func againWordsMatchVectors() throws {
        for o in try doc()["againWords"]?.items ?? [] {
            let day = try #require(Day(s(o, "day")))
            let proof = BillMail.PaidProof(how: s(o, "how"), day: s(o, "day"))
            let today = try #require(Day(s(o, "today")))
            #expect(BillMail.againWords(s(o, "caseName"), proof: proof, paid: day, today: today) == s(o, "expect"), "\(s(o, "id"))")
        }
    }

    @Test func againMailDraftMatchesVectors() throws {
        for o in try doc()["againMail"]?.items ?? [] {
            let info = FolderBill.Info(payee: s(o, "payee"), amount: s(o, "amount"), currency: s(o, "currency"), reference: s(o, "reference"), number: s(o, "number"))
            let paid = try #require(Day(s(o, "paidDay")))
            let today = try #require(Day(s(o, "today")))
            let c = BillCases.case(1, info, paid: paid, today: today)
            let proof = BillMail.PaidProof(how: BillMail.howYou, day: s(o, "paidDay"))
            let draft = BillMail.paidDraft(c, proof: proof, paid: paid, replyTo: s(o, "replyTo"), today: today)
            #expect(draft.to == s(o, "replyTo"))
            #expect(draft.subject == s(o, "expectSubject"))
            for part in o["expectContains"]?.items ?? [] {
                let p = part.text ?? ""
                #expect(draft.body.contains(p), "\(s(o, "id")) missing \(p) in \(draft.body)")
            }
        }
    }

    @Test func stepMailSourceNeverExposesEmail() {
        var withName = FolderMail(); withName.sender = "billing@stromwerk.example"; withName.name = "Stromwerk Beispiel"
        var withEmail = FolderMail(); withEmail.sender = "billing@stromwerk.example"; withEmail.name = "billing@stromwerk.example"
        #expect(BillMail.stepMailSource(withName) == "Mail from Stromwerk Beispiel")
        #expect(BillMail.stepMailSource(withEmail) == "Mail")
        #expect(!BillMail.stepMailSource(withEmail).contains("@"))
    }

    @Test func mailFactsStateOmitsRawEmailAddress() {
        let s1 = BillMail.state(.init(senderName: "Stromwerk Beispiel", subject: "Invoice", files: ["inv.pdf"], snippet: "Amount 84.00 EUR"))
        #expect(s1["sender"]?.text == "Stromwerk Beispiel")
        let s2 = BillMail.state(.init(senderName: "billing@stromwerk.example", subject: "Invoice", files: [], snippet: "Amount 84.00 EUR"))
        let sender = s2["sender"]?.text ?? ""
        #expect(sender == "stromwerk.example")
        #expect(!sender.contains(where: { $0 == "@" }))
    }

    @Test func senderNameDisplayDropsTemplateLeftover() {
        var m = FolderMail(); m.sender = "service@stromwerk.example"; m.name = "{NoReply} Stromwerk Beispiel"
        #expect(FolderWords.from(m) == "Stromwerk Beispiel")
    }

    @Test func unsureMailWithNoDisplayNameShowsOnlyItsDay() {
        var m = FolderMail(); m.sender = "service@stromwerk.example"; m.name = ""; m.subject = "Receipt"; m.at = Date(timeIntervalSince1970: 1)
        let line = FolderWords.byline(m, why: "It does not say clearly what it is about")
        #expect(line == FolderWords.day(m.at))
        #expect(!line.contains("@"))
        m.name = "{NoReply} Stromwerk Beispiel"
        #expect(FolderWords.byline(m, why: "From a sender that is new to this folder") == "Stromwerk Beispiel, \(FolderWords.day(m.at))")
        m.name = ""
        #expect(FolderWords.byline(m, why: "") == "service@stromwerk.example, \(FolderWords.day(m.at))")
    }

    @Test func senderWithoutDisplayNameShowsTheAddress() {
        var m = FolderMail(); m.sender = "service@stromwerk.example"; m.name = ""
        #expect(FolderWords.from(m) == "service@stromwerk.example")
        m.name = "{NoReply}"
        #expect(FolderWords.from(m) == "service@stromwerk.example")
    }

    @Test func splitMoneyReadsGroupedAmountsAndCurrencySigns() {
        let cases: [(String, String, String)] = [
            ("1 234,56 EUR", "1234.56", "EUR"),
            ("12,99 €", "12.99", "EUR"),
            ("€12.99", "12.99", "EUR"),
            ("£12.99", "12.99", "GBP"),
            ("$5.00", "5.00", "USD"),
            ("CHF 48.50", "48.50", "CHF"),
        ]
        for (raw, amount, currency) in cases {
            let got = BillMail.splitMoney(raw)
            #expect(got.amount == amount && got.currency == currency, "\(raw)")
        }
    }

    @Test func unreadableMailOrPaperDoesNotSayNoBillFound() throws {
        let today = try #require(Day("2026-12-20"))
        var unreadable = FolderMail(); unreadable.id = 7; unreadable.sender = "billing@stromwerk.example"; unreadable.subject = "Mail"; unreadable.at = Date(timeIntervalSince1970: 1)
        unreadable.text = ""; unreadable.place = .inside; unreadable.read = true; unreadable.readAt = Date(timeIntervalSince1970: 1); unreadable.why = .unreadable
        #expect(BillMail.mailLine(unreadable, entries: [], today: today) == "")
        var emptyPaper = FolderMail(); emptyPaper.id = 8; emptyPaper.subject = "Scan"; emptyPaper.at = Date(timeIntervalSince1970: 1)
        emptyPaper.text = ""; emptyPaper.place = .inside; emptyPaper.paper = .camera; emptyPaper.read = true; emptyPaper.readAt = Date(timeIntervalSince1970: 1)
        #expect(BillMail.mailLine(emptyPaper, entries: [], today: today) == "")
        var readPaper = emptyPaper; readPaper.text = "Your statement"
        #expect(BillMail.mailLine(readPaper, entries: [], today: today) == BillMail.noBill)
    }

    @Test func mailLineReadsTheMailPapersToo() throws {
        let today = try #require(Day("2026-12-20"))
        var mail = FolderMail(); mail.id = 7; mail.sender = "billing@stromwerk.example"; mail.subject = "Invoice R-100"; mail.at = Date(timeIntervalSince1970: 1); mail.text = "See the attached invoice"; mail.place = .inside; mail.read = true; mail.readAt = Date(timeIntervalSince1970: 1)
        var paper = FolderMail(); paper.id = 8; paper.sender = "billing@stromwerk.example"; paper.subject = "invoice.pdf"; paper.at = Date(timeIntervalSince1970: 2); paper.text = "Invoice"; paper.place = .inside; paper.paper = .mail; paper.part = mail.id; paper.read = true; paper.readAt = Date(timeIntervalSince1970: 2)
        let info = FolderBill.Info(payee: "Stromwerk Beispiel", amount: "84.00", currency: "EUR", due: "2026-12-30")
        var step = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "Invoice", mail: paper.id, at: Date(timeIntervalSince1970: 2))
        step.plan = FolderBill.write(info)
        #expect(BillMail.mailLine(mail, entries: [step], today: today, papers: [mail, paper]) == "Invoice, 84.00 EUR, pay by 30 Dec")
    }

    @Test func mailLineMatchesVectors() throws {
        for o in try doc()["mailLine"]?.items ?? [] {
            let today = try #require(Day(s(o, "today")))
            var mail = FolderMail()
            mail.id = 7; mail.box = 1; mail.uid = 1; mail.sender = "billing@stromwerk.example"; mail.subject = "Mail"
            mail.text = "Zahlungserinnerung\nInvoice 2026-118804\n187.40 + 2.50 = 189.90 EUR\nDue 31.12.2026"
            mail.failed = b(o, "failed"); if b(o, "isPaper") { mail.paper = .camera }
            mail.read = b(o, "read"); mail.readAt = mail.read ? Date(timeIntervalSince1970: 1) : nil
            var entries: [FolderEntry] = []
            if let bo = o["bill"], bo.fields != nil {
                let info = FolderBill.Info(amount: s(bo, "amount"), currency: s(bo, "currency"), due: s(bo, "due"), kind: s(bo, "kind"), paper: s(bo, "paper"), paid: s(bo, "paid"))
                var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(info), quote: "", mail: mail.id, at: .now)
                if s(o, "doubt") == "compare" { e.doubt = .compare }
                e.plan = FolderBill.write(info)
                entries.append(e)
            }
            if o["paidDay"] != nil {
                let proof = BillMail.PaidProof(how: BillMail.howMail, day: s(o, "paidDay"), mail: mail.id)
                var e = FolderEntry(kind: .event, label: FolderEntry.done, words: "Done: Pay", quote: "", mail: mail.id, at: .now)
                if s(o, "doubt") == "compare" { e.doubt = .compare }
                e.plan = BillMail.writePaid(proof)
                entries.append(e)
            }
            #expect(BillMail.mailLine(mail, entries: entries, today: today) == s(o, "expect"), "\(s(o, "id"))")
        }
    }
}
