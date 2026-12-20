import Foundation

/// What a page drawn by a `Recipe` shows, block by block, see docs/design/generated-folders.md. A block that the app cannot draw yet draws
/// nothing, and a recipe that leaves nothing to draw is the general folder. Pure. The same as `RecipeParts` of the Android app.
nonisolated enum RecipeParts {
    enum Part: Equatable {
        /// To pay next: open cases with a pay-by day, soonest first.
        case due([BillCase])
        /// The cases of one section in `BillCases.order`, the first `show` before Show all. A case shown under To pay next is not here again.
        case bills([BillCase], show: Int)
        /// A folder whose bills would be drawn has none yet.
        case empty
        case papers, mails
    }

    /// The parts of `r` for a folder with `cases`, or nil when nothing of it can be drawn.
    static func of(_ r: Recipe, _ cases: [BillCase]) -> [Part]? {
        var parts: [Part] = [], shown = Set<Int>()
        func add(_ p: Part) { if !parts.contains(p) { parts.append(p) } }
        if r.blocks.contains(where: { $0.block == "due" || isBills($0) }), cases.isEmpty { add(.empty) }
        for b in r.blocks {
            if b.block == "due" {
                let next = BillCases.next(cases, b.show ?? 3)
                if !next.isEmpty { add(.due(next)); shown.formUnion(next.map(\.id)) }
            } else if isBills(b) {
                // Each case once on the page: what To pay next has, the section leaves out, and with nothing left there is no section.
                let rest = BillCases.order(cases).filter { !shown.contains($0.id) }
                if !rest.isEmpty { add(.bills(rest, show: b.show ?? 5)) }
            } else if b.block == "papers" { add(.papers) } else if b.block == "mails" { add(.mails) }
        }
        return parts.isEmpty ? nil : parts
    }

    /// A section of bill rows. Their category headings come with bills slice 4; until then one heading holds them all.
    private static func isBills(_ b: RecipeBlock) -> Bool { b.block == "section" && b.rows == "bill" }
}
