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
        case .due(let c), .bills(let c, _, _): c.map(\.id)
        default: []
        }
    }

    @Test func yourBillsShowsEachCaseOnceUnderToPayNextOrBills() throws {
        let cases = [bill(1, "2026-12-30"), bill(2, "2026-12-21"), bill(3, "2026-12-15"), bill(4, "2026-12-01", paid: "2026-12-18"), bill(5, "2026-12-24"),
                     bill(6, "2027-01-04"), bill(7, "")]
        let parts = try #require(RecipeParts.of(bills, cases, today: today))
        #expect(parts.count == 5)
        #expect(ids(parts[0]) == [3, 2, 5])
        guard case .totals = parts[1] else { Issue.record("no month line"); return }
        guard case .bills(let rest, let show, _) = parts[2] else { Issue.record("no Bills section"); return }
        #expect(rest.map(\.id) == [1, 6, 7, 4])
        #expect(show == 5)
        #expect(Array(parts[3...]) == [.papers, .mails])
    }

    @Test func billsAllUnderToPayNextLeaveNoBillsSection() {
        let parts = RecipeParts.of(bills, [bill(1, "2026-12-30"), bill(2, "2026-12-21")], today: today)
        #expect(parts?.map(ids) == [[2, 1], [], [], []])
        #expect(parts?.contains { if case .bills = $0 { true } else { false } } == false)
    }

    @Test func noBillWithAPayByDayLeavesOutToPayNext() throws {
        let cases = [bill(1, ""), bill(2, "2026-12-01", paid: "2026-12-18")]
        let parts = try #require(RecipeParts.of(bills, cases, today: today))
        #expect(parts == [.totals(BillTotals.month(cases, today: today)), .bills(cases, show: 5, section: "one_off"), .papers, .mails])
    }

    @Test func anEmptyYourBillsSaysSoOnceInPlaceOfTheBills() {
        #expect(RecipeParts.of(bills, [], today: today) == [.empty, .papers, .mails])
    }

    @Test func aFolderWithPapersButNoBillDoesNotSayNoBillsYet() {
        // A paper was found, and gave no bill: the papers and the mails are shown, and no empty card says nothing was found.
        #expect(RecipeParts.of(bills, [], today: today, none: false) == [.papers, .mails])
    }

    @Test func blocksThatCannotBeDrawnYetAreLeftOut() {
        let r = Recipe(blocks: [RecipeBlock("summary"), RecipeBlock("turn"), RecipeBlock("steps"),
                                RecipeBlock("section", of: "subscriptions", rows: "subscription"), RecipeBlock("papers")])
        #expect(RecipeParts.of(r, [bill(1, "2026-12-30")], today: today) == [.papers])
    }

    @Test func aRecipeWithNothingTheAppCanDrawIsTheGeneralFolder() {
        #expect(RecipeParts.of(Recipe(blocks: [RecipeBlock("summary"), RecipeBlock("timeline")]), [], today: today) == nil)
    }

    @Test func theCasesSitInTheirSectionsInTheOrderOfThePageAndAnEmptySectionIsNotDrawn() throws {
        func put(_ id: Int, _ due: String, _ section: String, paid: String? = nil) -> BillCase {
            BillCases.case(id, FolderBill.Info(payee: "Payee \(id)", amount: "10.00", currency: "EUR", due: due), paid: paid.flatMap(Day.init), today: today, pick: BillSections.Pick(section: section, how: "model"))
        }
        let cases = [put(1, "", "taxes"), put(2, "", "medical"), put(3, "", "one_off"), put(4, "", "medical"), put(5, "2026-12-02", "one_off", paid: "2026-12-18")]
        let sections = try #require(RecipeParts.of(bills, cases, today: today)).compactMap { p -> (String, [Int])? in if case .bills(let c, _, let s) = p { (s, c.map(\.id)) } else { nil } }
        #expect(sections.map(\.0) == ["medical", "one_off", "taxes"])
        #expect(sections.map(\.1) == [[2, 4], [3, 5], [1]])
    }

    @Test func theMonthLineIsDrawnOnlyWhenItHasSomethingToSay() throws {
        let parts = try #require(RecipeParts.of(bills, [bill(1, "2027-02-01")], today: today))
        #expect(parts == [.due([bill(1, "2027-02-01")]), .papers, .mails])
    }
}
