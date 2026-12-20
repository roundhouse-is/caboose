import Foundation
import Testing
@testable import Caboose

/// Shared vectors for bank statement parsing and matching (bills-mail.json).
@MainActor struct BillStatementTests {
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

    @Test func statementReadMatchesVectors() throws {
        for o in try doc()["statementRead"]?.items ?? [] {
            let got = BillStatement.parse(s(o, "raw"), statementText: s(o, "text"))
            let want = o["expect"]?.items ?? []
            #expect(got.count == want.count, "\(s(o, "id"))")
            for (g, w) in zip(got, want) {
                #expect(g.day == s(w, "day"))
                #expect(g.amount == s(w, "amount"))
                #expect(g.currency == s(w, "currency"))
                #expect(g.payee == s(w, "payee"))
                #expect(g.reference == s(w, "reference"))
            }
        }
    }

    @Test func statementMatchMatchesVectors() throws {
        for o in try doc()["statementMatch"]?.items ?? [] {
            let payments = (o["payments"]?.items ?? []).map { po in
                BillStatement.Payment(day: s(po, "day"), amount: s(po, "amount"), currency: s(po, "currency"), payee: s(po, "payee"), reference: s(po, "reference"), quote: s(po, "quote"))
            }
            let cases = (o["cases"]?.items ?? []).map(caseFrom)
            let want = (o["expect"]?.items ?? []).compactMap(\.count)
            #expect(BillStatement.match(payments, cases: cases).map(\.caseId) == want, "\(s(o, "id"))")
        }
    }

    @Test func inputSplitsLongStatementsWithinRoom() {
        let text = (1...200).map { "21.12.2026 SEPA Stromwerk Beispiel Ref KD-\($0) -84,00 EUR" }.joined(separator: "\n")
        let chunks = BillStatement.input(text, room: 2_000)
        #expect(chunks.count >= 2 && chunks.count <= 6)
        #expect(chunks.allSatisfy { $0.contains("<email_data") && $0.contains("</email_data>") })
    }
}
