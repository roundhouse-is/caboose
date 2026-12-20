import Foundation
import Testing
@testable import Caboose

/// Medical bills as the cases under `medical` in bills.json say: the visit line, the creditor and the visit in Your health. The same as
/// `BillVisitTest` of the Android app.
@MainActor struct BillVisitTests {
    private func all() throws -> JSON { try #require(vectors("bills")["medical"]) }
    private func strings(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }

    @Test func theDoctorAsPrintedAndTheTreatmentDayAreTheAnswerOfTheModelKeptAfterTheChecksOfTheReading() throws {
        for c in try #require(try all()["read"]?.items) {
            let id = c["id"]?.text ?? "", text = strings(c["text"]).joined(separator: "\n")
            var paper = FolderPapers.added(.shared, "Bill.pdf", nil, now: Date(timeIntervalSince1970: 1_700_000_000), text: text)
            paper.id = 1
            let raw = c["answer"].flatMap { $0.fields == nil ? nil : $0.encoded } ?? ""
            let read = FolderRead.parsed(raw, [.init(mail: paper, text: text)], zone: TimeZone(identifier: "Europe/Berlin")!) ?? []
            let got = BillVisit.of(read, paper: paper.id)
            if let e = c["expect"], e.fields != nil { #expect(got == BillVisit.Visit(day: e["treated"]?.text ?? "", doctor: e["doctor"]?.text ?? ""), "\(id)") }
            else { #expect(got == nil, "\(id)") }
        }
    }

    @Test func casesOfOneTreatmentDayAndOneDoctorStandUnderOneVisitLine() throws {
        for c in try #require(try all()["groups"]?.items) {
            let id = c["id"]?.text ?? "", today = try #require(Day(c["today"]?.text ?? ""))
            let cases = try (c["cases"]?.items ?? []).map { x in
                BillCases.case(try #require(x["id"]?.count), FolderBill.Info(payee: "Praxis", doctor: x["doctor"]?.text ?? "", treated: x["treated"]?.text ?? ""), paid: nil, today: today)
            }
            let got = BillVisit.groups(cases, today).map { JSON.obj(("line", $0.line.map(JSON.string) ?? .null), ("ids", .array($0.cases.map { .int($0.id) }))) }
            #expect(JSON.array(got) == c["expect"], "\(id)")
        }
    }

    @Test func theDecisionModelNamesTheCreditorFromPointSixAndTheNameBesideTheAccountStandsOtherwise() throws {
        for c in try #require(try all()["creditor"]?.items) {
            let id = c["id"]?.text ?? ""
            let f = BillSections.Facts(creditor: c["payee"]?.text ?? "", top: strings(c["top"]), contract: false, period: false, authority: false, lines: [])
            if c["asked"]?.flag == false { #expect(BillVisit.options(f) == nil, "\(id)"); continue }
            let odds = c["odds"]?.fields.map { Dictionary(uniqueKeysWithValues: $0.map { ($0.key, $0.value.double ?? 0) }) }
            #expect(BillVisit.creditor(f, odds) == c["expect"]?.text, "\(id)")
        }
    }

    @Test func theQuestionHoldsTheLinesOnTopAndTheNameBesideTheAccountNeverThePicture() throws {
        let f = BillSections.Facts(creditor: "Abrechnungsstelle Nord GmbH", top: ["Praxis Dr. Muster", "Rechnung"], contract: false, period: false, authority: false, lines: ["Honorar 187,40 EUR"])
        let q = try #require(BillVisit.question(f))
        #expect(q.options.map(\.0) == ["paid_to", "line_1", "line_2"])
        #expect(q.options[1].1.hasSuffix("Praxis Dr. Muster"))
        #expect(BillVisit.state(f).fields?.map(\.key) == ["creditor", "top_of_paper"])
    }

    @Test func yourHealthHasTheVisitWhenExactlyOneAppointmentIsOnTheTreatmentDay() throws {
        for c in try #require(try all()["health"]?.items) {
            let ap = (c["appointments"]?.items ?? []).map { (id: Int64($0["id"]?.count ?? 0), value: $0["value"]?.text ?? "") }
            #expect(BillVisit.inHealth(c["treated"]?.text ?? "", ap) == c["expect"]?.count.map(Int64.init), "\(c["id"]?.text ?? "")")
        }
    }
}
