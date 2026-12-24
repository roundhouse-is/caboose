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
    /// The names of the parts, in their order.
    private func kinds(_ l: [RecipeParts.Part]?) -> [String] { (l ?? []).map { String(String(describing: $0).prefix { $0 != "(" }) } }

    @Test func yourBillsDrawsToPayNextTheMonthAndOneRowForAllBills() throws {
        let cases = [bill(1, "2026-12-30"), bill(2, "2026-12-21"), bill(3, "2026-12-15"), bill(4, "2026-12-01", paid: "2026-12-18"), bill(5, "2026-12-24"), bill(6, "2027-01-04"), bill(7, "")]
        let parts = try #require(RecipeParts.of(bills, cases, today: today))
        #expect(kinds(parts) == ["due", "look", "totals", "all"])
        guard case .due(let due, let show, let card) = parts[0], case .look(let look, _) = parts[1] else { return }
        #expect(due.map(\.id) == [3, 2, 5, 1, 6] && show == 3 && card, "every bill to pay, soonest first")
        #expect(look.map(\.id) == [7], "a bill without a day needs a look")
    }

    @Test func whileTheFirstLookGoesOnThereIsNoMonthAndNoQuestionAboutOldBills() throws {
        let cases = [bill(1, "2026-12-30"), bill(4, "2026-01-30").asUnknown]
        #expect(kinds(RecipeParts.of(bills, cases, today: today, first: true)) == ["due", "all"])
        let after = try #require(RecipeParts.of(bills, cases, today: today))
        #expect(kinds(after) == ["old", "due", "totals", "all"])
        guard case .due(_, _, let card) = after[1] else { return }
        #expect(!card, "one card stands out, not two")
    }

    @Test func noBillWithAPayByDayLeavesOutToPayNext() {
        #expect(kinds(RecipeParts.of(bills, [bill(1, ""), bill(2, "2026-12-01", paid: "2026-12-18")], today: today)) == ["look", "totals", "all"])
    }

    @Test func anEmptyYourBillsSaysSoOnce() { #expect(RecipeParts.of(bills, [], today: today) == [.empty]) }

    @Test func sendersThatMayHaveSentBillsAreAskedAboutAlsoBeforeThereIsABill() { #expect(RecipeParts.of(bills, [], today: today, senders: 2) == [.look([], senders: 2)]) }

    @Test func theMonthIsDrawnOnlyWhenItHasSomethingToSay() { #expect(kinds(RecipeParts.of(bills, [bill(1, "2027-02-01")], today: today)) == ["due", "all"]) }

    @Test func blocksThatCannotBeDrawnYetAreLeftOut() {
        let r = Recipe(blocks: [RecipeBlock("summary"), RecipeBlock("turn"), RecipeBlock("steps"),
                                RecipeBlock("section", of: "subscriptions", rows: "subscription"), RecipeBlock("papers")])
        #expect(RecipeParts.of(r, [bill(1, "2026-12-30")], today: today) == [.papers])
    }

    @Test func aRecipeWithNothingTheAppCanDrawIsTheGeneralFolder() {
        #expect(RecipeParts.of(Recipe(blocks: [RecipeBlock("summary"), RecipeBlock("timeline")]), [], today: today) == nil)
    }
}
