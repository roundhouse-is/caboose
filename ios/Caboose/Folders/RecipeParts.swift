import Foundation

/// What a page drawn by a `Recipe` shows, block by block, see docs/design/generated-folders.md. A block that the app cannot draw yet draws
/// nothing, and a recipe that leaves nothing to draw is the general folder. Pure. The same as `RecipeParts` of the Android app.
nonisolated enum RecipeParts {
    enum Part: Equatable {
        /// To pay next: open cases with a pay-by day, soonest first.
        case due([BillCase])
        /// The month line under To pay next, and the month it opens.
        case totals(BillTotals.Month)
        /// The cases of one section in `BillCases.order`, the first `show` before Show all. A case shown under To pay next is not here again.
        /// `section` is the key of a `BillSections` section, or blank for one list of every case.
        case bills([BillCase], show: Int, section: String)
        /// Subscriptions drawn as subscription rows, soonest next charge first, with the total line at the top of the section.
        case subs([BillSubs.Sub], show: Int, total: String)
        /// A folder whose bills would be drawn has none yet.
        case empty
        case papers, mails
    }

    /// The parts of `r` for a folder with `cases`, or nil when nothing of it can be drawn. `none` is true when the folder holds nothing at
    /// all, no paper and no mail: with papers found but no bill, the empty card would say "No bills yet" of a folder that has some.
    static func of(_ r: Recipe, _ cases: [BillCase], today: Day, none: Bool = true) -> [Part]? {
        var parts: [Part] = [], shown = Set<Int>()
        func add(_ p: Part) { if !parts.contains(p) { parts.append(p) } }
        let hasSubs = r.blocks.contains { isSubs($0) }
        if r.blocks.contains(where: { $0.block == "due" || isBills($0) || isSubs($0) }), cases.isEmpty, none { add(.empty) }
        for b in r.blocks {
            if b.block == "due" {
                let next = BillCases.next(cases, b.show ?? 3)
                if !next.isEmpty { add(.due(next)); shown.formUnion(next.map(\.id)) }
            } else if b.block == "totals" {
                let m = BillTotals.month(cases, today: today)
                if BillTotals.line(m) != nil { add(.totals(m)) }
            } else if isBills(b) {
                // Each case once on the page: what To pay next has, the section leaves out, and with nothing left there is no section.
                let rest = BillCases.order(cases).filter { !shown.contains($0.id) }
                if b.by == "category" {
                    // A section with nothing in it is not drawn. A subscription block draws the subscriptions section itself.
                    for s in BillSections.all where !(hasSubs && s.key == BillSections.subscriptions) {
                        let l = rest.filter { $0.section == s.key }; if !l.isEmpty { add(.bills(l, show: b.show ?? 5, section: s.key)) }
                    }
                } else if !rest.isEmpty { add(.bills(rest, show: b.show ?? 5, section: "")) }
            } else if isSubs(b) {
                let all = BillSubs.of(cases, today), rest = all.filter { !shown.contains($0.id) }
                if !rest.isEmpty { add(.subs(rest, show: b.show ?? 5, total: BillSubs.total(all) ?? "")); shown.formUnion(rest.map(\.id)) }
            } else if b.block == "papers" { add(.papers) } else if b.block == "mails" { add(.mails) }
        }
        return parts.isEmpty ? nil : parts
    }

    /// A section of bill rows: one for each category when it says `by` category, else one list.
    private static func isBills(_ b: RecipeBlock) -> Bool { b.block == "section" && b.rows == "bill" }
    private static func isSubs(_ b: RecipeBlock) -> Bool { b.block == "section" && b.rows == "subscription" }
}
