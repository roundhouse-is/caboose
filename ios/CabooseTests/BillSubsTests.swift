import Foundation
import Testing
@testable import Caboose

/// Subscriptions as the cases under `subscriptions` in bills.json say. The same as `BillSubsTest` of the Android app.
@MainActor struct BillSubsTests {
    private func all() throws -> JSON { try #require(vectors("bills")["subscriptions"]) }
    private func strings(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }
    private func clause(_ o: JSON, _ k: String) -> BillSubs.Clause {
        guard let x = o[k], x.fields != nil else { return BillSubs.Clause() }
        return BillSubs.Clause(value: x["value"]?.text ?? "", quote: x["quote"]?.text ?? "")
    }
    private func data(_ o: JSON) -> BillSubs.Data {
        BillSubs.Data(provider: o["provider"]?.text ?? "", what: o["what"]?.text ?? "", billing: o["billing"]?.text ?? "", start: clause(o, "start"), term: clause(o, "term"),
                      notice: clause(o, "notice"), renewal: clause(o, "renewal"), cancelBy: clause(o, "cancelBy"), cancelUrl: clause(o, "cancelUrl"))
    }
    private func info(_ o: JSON) -> FolderBill.Info {
        FolderBill.Info(payee: o["payee"]?.text ?? "", amount: o["amount"]?.text ?? "", currency: o["currency"]?.text ?? "", due: o["due"]?.text ?? "",
                        section: o["section"]?.text ?? "", sub: o["sub"].map(data) ?? BillSubs.Data())
    }

    @Test func theModelAnswersTheSubscriptionFieldsAndTheChecksOfTheReadingHoldEachAgainstItsSentence() throws {
        for c in try #require(try all()["read"]?.items) {
            let id = c["id"]?.text ?? "", text = strings(c["text"]).joined(separator: "\n")
            var paper = FolderPapers.added(.shared, "Contract.pdf", nil, now: Date(timeIntervalSince1970: 1_700_000_000), text: text)
            paper.id = 1; paper.sender = c["sender"]?.text ?? ""
            let raw = c["answer"].flatMap { $0.fields == nil ? nil : $0.encoded } ?? ""
            let read = FolderRead.parsed(raw, [.init(mail: paper, text: text)], zone: TimeZone(identifier: "Europe/Berlin")!) ?? []
            let got = BillSubs.read(read, paper: paper.id, sender: paper.sender)
            let e = try #require(c["expect"])
            let want = BillSubs.Data(provider: e["provider"]?.text ?? "", what: e["what"]?.text ?? "", billing: e["billing"]?.text ?? "",
                start: BillSubs.Clause(value: e["start"]?.text ?? "", quote: e["startQuote"]?.text ?? ""),
                term: BillSubs.Clause(value: e["term"]?.text ?? "", quote: e["termQuote"]?.text ?? ""),
                notice: BillSubs.Clause(value: e["notice"]?.text ?? "", quote: e["noticeQuote"]?.text ?? ""),
                renewal: BillSubs.Clause(value: e["renewal"]?.text ?? "", quote: e["renewalQuote"]?.text ?? ""),
                cancelBy: BillSubs.Clause(value: e["cancelBy"]?.text ?? "", quote: e["cancelByQuote"]?.text ?? ""),
                cancelUrl: BillSubs.Clause(value: e["cancelUrl"]?.text ?? "", quote: e["cancelUrlQuote"]?.text ?? ""), kind: e["kind"]?.text,
                delicate: e["delicate"] != nil ? e["delicate"]?.text : got.delicate)
            #expect(got == want, "\(id)")
        }
    }

    @Test func aSubscriptionShowsNameAndWhatForPerMonthAndPerYearNextChargeAndHowToEndIt() throws {
        for c in try #require(try all()["cases"]?.items) {
            let id = c["id"]?.text ?? "", today = try #require(Day(c["today"]?.text ?? "")), e = try #require(c["expect"])
            let k = BillCases.case(1, info(try #require(c["info"])), paid: nil, today: today)
            let s = BillSubs.sub(k, today)
            #expect(s.displayName == e["name"]?.text, "\(id)")
            #expect(s.money == e["money"]?.text, "\(id)")
            #expect(s.next == e["next"]?.text, "\(id)")
            #expect(s.end == e["end"]?.text, "\(id)")
            #expect(s.howToEnd == e["howToEnd"]?.text, "\(id)")
            #expect(s.ends == e["ends"]?.text, "\(id)")
            #expect((s.cancelBy?.iso ?? "") == (e["cancelBy"]?.text ?? ""), "\(id)")
            #expect(s.yearly == (e["yearly"]?.flag ?? false), "\(id)")
            #expect(s.cancelUrl == e["cancelUrl"]?.text, "\(id)")
        }
    }

    @Test func theTotalAtTheTopOfTheSectionAddsTheSubscriptionsPerCurrencyPerMonthAndPerYear() throws {
        let today = try #require(Day("2026-12-20"))
        for c in try #require(try all()["total"]?.items) {
            let subs = (c["bills"]?.items ?? []).enumerated().map { i, b in BillSubs.sub(BillCases.case(i + 1, info(b), paid: nil, today: today), today) }
            #expect(BillSubs.total(subs) == c["expect"]?.text, "\(c["id"]?.text ?? "")")
        }
    }

    @Test func aYearlyContractGetsOneCancelRowFourteenDaysBeforeItsCancelByDayAndKeepItEndsItForThatTerm() throws {
        for c in try #require(try all()["turn"]?.items) {
            let today = try #require(Day(c["today"]?.text ?? ""))
            let i = FolderBill.Info(payee: c["payee"]?.text ?? "", amount: c["amount"]?.text ?? "", currency: "EUR", due: c["due"]?.text ?? "", section: "subscriptions", sub: data(try #require(c["sub"])))
            let k = BillCases.case(c["idCase"]?.count ?? 0, i, paid: nil, today: today)
            let s = BillSubs.sub(k, today)
            let kept = Set((c["kept"]?.items ?? []).compactMap(\.text))
            let got = BillSubs.cancelRow(s, today, kept: kept)
            if let e = c["expect"], e.fields != nil {
                #expect(got == BillSubs.CancelRow(id: e["id"]?.text ?? "", title: e["title"]?.text ?? "", dueDay: try #require(Day(e["dueDay"]?.text ?? "")), cancelBy: try #require(Day(e["cancelBy"]?.text ?? ""))), "\(c["id"]?.text ?? "")")
            } else { #expect(got == nil, "\(c["id"]?.text ?? "")") }
        }
    }

    @Test func theCancellationMailIsDraftedFromTheContract() throws {
        let today = try #require(Day("2026-12-20"))
        for c in try #require(try all()["draft"]?.items) {
            let s = BillSubs.sub(BillCases.case(1, info(c), paid: nil, today: today), today)
            let e = try #require(c["expect"]), got = BillSubs.cancelDraft(s)
            #expect(got.subject == e["subject"]?.text && got.body == e["body"]?.text, "\(c["id"]?.text ?? "")")
        }
    }

    @Test func cancelRowButtonsAreWriteToCancelAndKeepIt() {
        #expect(ActionRules.defaultButton(.subscriptionCancel) == "Write to cancel")
        #expect(ActionRules.secondButton(.subscriptionCancel) == "Keep it")
    }
}
