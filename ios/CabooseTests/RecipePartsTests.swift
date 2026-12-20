import Foundation
import Testing
@testable import Caboose

/// What a page drawn by a recipe shows, block by block: Your bills, each case once, and what no recipe may break. The same as
/// `RecipePartsTest` of the Android app.
struct RecipePartsTests {
    private let today = Day("2026-12-19")!
    private func bill(_ id: Int, _ due: String, paid: String? = nil) -> BillCase {
        BillCases.case(id, FolderBill.Info(payee: "Payee \(id)", amount: "10.00", currency: "EUR", due: due), paid: paid.flatMap(Day.init), today: today)
    }
    private var bills: Recipe { Recipes.builtin(Folder.bills)! }
    private func ids(_ p: RecipeParts.Part) -> [Int] {
        switch p {
        case .due(let c), .bills(let c, _): c.map(\.id)
        default: []
        }
    }

    @Test func yourBillsShowsEachCaseOnceUnderToPayNextOrBills() throws {
        let cases = [bill(1, "2026-12-30"), bill(2, "2026-12-21"), bill(3, "2026-12-15"), bill(4, "2026-12-01", paid: "2026-12-18"), bill(5, "2026-12-24"),
                     bill(6, "2027-01-04"), bill(7, "")]
        let parts = try #require(RecipeParts.of(bills, cases))
        #expect(parts.count == 4)
        #expect(ids(parts[0]) == [3, 2, 5])
        guard case .bills(let rest, let show) = parts[1] else { Issue.record("no Bills section"); return }
        #expect(rest.map(\.id) == [1, 6, 7, 4])
        #expect(show == 5)
        #expect(Array(parts[2...]) == [.papers, .mails])
    }

    @Test func billsAllUnderToPayNextLeaveNoBillsSection() {
        let parts = RecipeParts.of(bills, [bill(1, "2026-12-30"), bill(2, "2026-12-21")])
        #expect(parts?.map(ids) == [[2, 1], [], []])
        #expect(parts?.contains { if case .bills = $0 { true } else { false } } == false)
    }

    @Test func noBillWithAPayByDayLeavesOutToPayNext() throws {
        let parts = try #require(RecipeParts.of(bills, [bill(1, ""), bill(2, "2026-12-01", paid: "2026-12-18")]))
        #expect(parts == [.bills([bill(1, ""), bill(2, "2026-12-01", paid: "2026-12-18")], show: 5), .papers, .mails])
    }

    @Test func anEmptyYourBillsSaysSoOnceInPlaceOfTheBills() {
        #expect(RecipeParts.of(bills, []) == [.empty, .papers, .mails])
    }

    @Test func blocksThatCannotBeDrawnYetAreLeftOut() {
        let r = Recipe(blocks: [RecipeBlock("summary"), RecipeBlock("turn"), RecipeBlock("totals", period: "month"),
                                RecipeBlock("section", of: "subscriptions", rows: "subscription"), RecipeBlock("papers")])
        #expect(RecipeParts.of(r, [bill(1, "2026-12-30")]) == [.papers])
    }

    @Test func aRecipeWithNothingTheAppCanDrawIsTheGeneralFolder() {
        #expect(RecipeParts.of(Recipe(blocks: [RecipeBlock("summary"), RecipeBlock("timeline")]), []) == nil)
    }
}
