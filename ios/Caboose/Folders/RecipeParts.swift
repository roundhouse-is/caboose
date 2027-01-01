import Foundation

/// What a page drawn by a `Recipe` shows, block by block, see docs/design/generated-folders.md. A block that the app cannot draw yet draws
/// nothing, and a recipe that leaves nothing to draw is the general folder. Pure. The same as `RecipeParts` of the Android app.
nonisolated enum RecipeParts {
    enum Part: Equatable {
        /// The bills found long after their day: one question for all of them.
        case old([BillCase])
        /// To pay next, the soonest first, `show` of them before "2 more". The first stands out as a `card` when nothing above it asks.
        case due([BillCase], show: Int, card: Bool)
        /// Have a look: what the person can settle, and how many senders may have sent bills.
        case look([BillCase], senders: Int)
        /// The sums of the month, and what they leave out.
        case totals(BillTotals.Month, notCounted: String)
        /// What is taken by itself.
        case subs([BillsPage.Taken])
        /// The way to every bill, with how many there are.
        case all(String)
        /// The one quiet row that opens the invoices that the person sent.
        case sent(String)
        /// A folder whose bills would be drawn has none yet.
        case empty
        case papers, mails
        /// What comes in the next days in Your people.
        case coming([People.Row])
        /// Everybody of Your people from A to Z, and how many are put `away`.
        case everybody([People.Row], away: Int)
    }

    /// The parts of `r` for a folder with `cases`, or nil when nothing of it can be drawn. `senders` are those whose mails may be bills. While the
    /// `first` look goes on there is no month and no question about old bills: half a sum is a wrong sum, and a reminder may still come.
    static func of(_ r: Recipe, _ cases: [BillCase], today: Day, senders: Int = 0, first: Bool = false, sent: Int = 0) -> [Part]? {
        // A bill holds its papers and mails, so a page of bills has no lists of them.
        let bills = r.blocks.contains { $0.block == "due" || isBills($0) }
        var parts: [Part] = [], all: Part?
        func add(_ p: Part) { if !parts.contains(p) { parts.append(p) } }
        if bills, cases.isEmpty, senders == 0, sent == 0 { add(.empty) }
        for b in r.blocks {
            if b.block == "due" {
                let old = first ? [] : BillsPage.old(cases), next = BillsPage.next(cases), needs = BillsPage.needs(cases)
                if !old.isEmpty { add(.old(old)) }
                if !next.isEmpty { add(.due(next, show: b.show ?? 3, card: old.isEmpty)) }
                if !needs.isEmpty || senders > 0 { add(.look(needs, senders: senders)) }
            } else if b.block == "totals" {
                let m = BillTotals.month(cases, today: today)
                if !first, !m.due.isEmpty || !m.settled.isEmpty || !m.coinless.isEmpty || !m.insurerRest.isEmpty || !m.refundWaiting.isEmpty || m.refundUnstatedCount > 0 { add(.totals(m, notCounted: BillsPage.notCounted(cases, unknown: m.unknown.count))) }
            } else if isBills(b) { all = BillsPage.allLine(cases, today).map { .all($0) } }
            else if isSubs(b) { let l = BillsPage.taken(cases, today); if !l.isEmpty { add(.subs(l)) } }
            else if b.block == "papers", !bills { add(.papers) } else if b.block == "mails", !bills { add(.mails) }
        }
        if let all { add(all) }
        if bills, sent > 0 { add(.sent(BillsPage.sentLine(sent))) }
        return parts.isEmpty ? nil : parts
    }

    /// The parts of `r` for Your people.
    static func people(_ r: Recipe, _ book: People.Book) -> [Part] {
        if book.people.isEmpty, book.away.isEmpty { return [.empty] }
        return r.blocks.compactMap { b in
            guard b.block == "section", b.rows == "person" else { return nil }
            return switch b.of { case "coming_up": book.coming.isEmpty ? nil : .coming(book.coming); case "people": .everybody(book.all, away: book.away.count); default: nil }
        }
    }

    /// A section of bill rows.
    private static func isBills(_ b: RecipeBlock) -> Bool { b.block == "section" && b.rows == "bill" }
    private static func isSubs(_ b: RecipeBlock) -> Bool { b.block == "section" && b.rows == "subscription" }
}
