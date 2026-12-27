import Foundation

/// Whether a bill is paid, for every place that shows a card of it, see "Paid in one place" in docs/design/pay-a-bill.md. A bill that is in Your
/// bills and on a card in a chat is paid when Your bills says so: that is looked up whenever it is shown and is never copied onto the card. The
/// cases are in bills-paid.json, which both apps are held to.
nonisolated enum BillPaid {
    /// What Your bills says of the bill of a card: nothing, that it is open, that it is paid, or that the person said it is no bill of theirs.
    enum Say: String, Sendable { case unknown, open, paid, nothing }
    /// `step` is the paper of `bill` that the card is of. `kept`: its folder is open, so that something can be told to it. `denied`: the person
    /// took back a word that it is paid.
    struct Answer: Equatable, Sendable {
        var say = Say.unknown, bill: BillCase?, step = 0, folder: UUID?, kept = false, denied = false
        /// Nobody told Your bills anything of its payment yet, so a card that is paid is news.
        var untold: Bool {
            guard say == .open, !denied, let c = bill else { return false }
            return c.earlier == nil && c.rest == nil && !c.info.owed && !c.papers.contains { $0.info.owed }
        }
        /// The bill of a card on which the person said so, when `own` is true.
        func paid(_ own: Bool) -> Bool { say == .paid || own && (say != .open || untold) }
        /// The card has nothing to pay.
        func closed(_ own: Bool) -> Bool { paid(own) || say == .nothing }
    }

    /// One Your bills: its cases, the papers and bills that the person said are none, and how to find them. It is made once and asked for each card.
    struct Book: Sendable {
        private struct Sum: Hashable { let cents: Int, due: String }
        let id: UUID, cases: [BillCase]
        var open: Bool
        private let out: Set<Int>, none: [FolderBill.Info], denied: Set<Int>
        private var papers: [Int: (at: Int, step: Int)] = [:], sums: [Sum: [(at: Int, paper: CasePaper)]] = [:]

        init(_ id: UUID, open: Bool, mails: [FolderMail], entries: [FolderEntry], cases: [BillCase]) {
            self.id = id; self.open = open; self.cases = cases
            let away = Set(mails.filter { $0.place == .out && $0.byPerson }.map(\.id))
            let nothing = entries.filter { e in e.gone && FolderBill.of(e).map { $0.told == BillVendor.nothing || $0.follows == BillVendor.nothing || BillVendor.called($0) } == true }
            let sent = entries.filter { BillSide.of($0)?.side == BillSide.sent }, part = Dictionary(mails.map { ($0.id, $0.part) }) { a, _ in a }
            out = away.union((nothing + sent).map(\.mail)).union(nothing.compactMap { part[$0.mail] ?? nil })
            none = (nothing + sent + entries.filter { away.contains($0.mail) }).compactMap { FolderBill.of($0) ?? BillSide.of($0) }
            denied = Set(entries.filter(\.gone).compactMap { BillMail.paidOf($0)?.step })
            for (n, c) in cases.enumerated() { for p in c.papers {
                if papers[p.mail] == nil { papers[p.mail] = (n, p.step) }
                if let sum = BillTotals.cents(p.info.amount) { sums[Sum(cents: sum, due: p.info.due), default: []].append((n, p)) }
            } }
        }

        func of(_ card: BillLink.Card) -> Answer {
            func said(_ n: Int, _ step: Int) -> Answer {
                let c = cases[n]
                return Answer(say: c.open ? .open : .paid, bill: c, step: step, folder: id, kept: open, denied: c.papers.contains { denied.contains($0.step) })
            }
            let none = Answer(say: .nothing, folder: id, kept: open)
            if let paper = card.paper, card.folder == id { if let p = papers[paper] { return said(p.at, p.step) }; if out.contains(paper) { return none } }
            guard let sum = BillTotals.cents(card.info.amount) else { return Answer() }
            let found = (sums[Sum(cents: sum, due: card.info.due)] ?? []).filter { BillPaid.same(card.info, $0.paper.info) }
            if let first = found.first { return found.allSatisfy { $0.at == first.at } ? said(first.at, first.paper.step) : Answer() }
            // A card that was taken out of Your bills by itself is still one to pay.
            return (card.folder != nil || !card.from) && self.none.contains { BillPaid.same(card.info, $0) } ? none : Answer()
        }
    }

    /// Several Your bills, of which the open one counts first.
    struct Shelf: Sendable {
        private let books: [Book]
        init(_ books: [Book]) { self.books = books.filter(\.open) + books.filter { !$0.open } }
        func of(_ card: BillLink.Card) -> Answer {
            let a = books.lazy.map { $0.of(card) }.first { $0.say != .unknown } ?? Answer()
            // The person said on the card that it is not paid, and nothing in Your bills could be taken back for it.
            return card.owed && a.say == .paid ? Answer() : a
        }
        func of(_ b: Bill) -> Answer { b.kind != .pay || books.isEmpty ? Answer() : of(BillLink.card(b)) }
    }

    /// Whether a card and a paper are surely one bill: from one sender, with the same number, sum and day to pay by, and no other account or currency.
    /// The rent has the same number each month, and two phones of one family the same sum on the same day, so each of these has to be there. Without a
    /// number it only may be the same bill, as for `BillJoin.copy`. `BillLink` is less strict, as it only locks.
    static func same(_ card: FolderBill.Info, _ paper: FolderBill.Info) -> Bool {
        func key(_ s: String) -> String { BillJoin.key(s).uppercased() }
        func fits(_ a: String, _ b: String) -> Bool { a.isEmpty || b.isEmpty || a == b }
        let number = key(card.reference), named = !number.isEmpty && (number == key(paper.reference) || number == key(paper.number))
        guard named, !card.due.isEmpty, card.due == paper.due, let sum = BillTotals.cents(card.amount), sum == BillTotals.cents(paper.amount) else { return false }
        return fits(key(card.account), key(paper.account)) && fits(card.currency.uppercased(), paper.currency.uppercased()) && BillJoin.sender(card, paper)
    }
}

/// What the person says on a card, for its bill in Your bills.
extension FolderWork {
    /// Every Your bills on the shelf, without its files.
    func billShelf() -> BillPaid.Shelf {
        let today = Day(now(), zone)
        return BillPaid.Shelf(store.shelf.filter(\.isBills).map { f in
            let mails = f.mails, entries = f.entries
            return BillPaid.Book(f.id, open: f.state == .kept, mails: mails, entries: entries, cases: BillCases.of(FolderState(mails, entries, zone: zone), zone: zone, today: today))
        })
    }

    /// Tells Your bills that the person paid the bill of the card `b` just now, or with `on` that they said so on that day, before its paper came.
    /// Less than what is to pay is a part, and the rest stays open. Gives the way back, or nil when Your bills has no such open bill.
    func tellPaid(_ b: Bill, on: Day? = nil, _ shelf: BillPaid.Shelf? = nil) -> (() -> Void)? {
        let a = (shelf ?? billShelf()).of(b)
        guard a.say == .open, a.kept, let c = a.bill, let f = a.folder.flatMap({ store.folder($0) }) else { return nil }
        // Nobody can say how much of a sum in another currency that is.
        if !b.currency.isEmpty, !c.info.currency.isEmpty, b.currency.uppercased() != c.info.currency.uppercased() { return nil }
        if let amount = b.amount.value, let sum = BillTotals.cents(amount), let owed = BillTotals.cents(c.info.amount), sum < owed {
            guard partBill(f, step: c.id, amount: amount) != nil else { return nil }
            return { [self] in if let f = store.folder(f.id) { partBack(f, step: c.id, amount: amount) } }
        }
        let ids = on.map { [paidOn(f, step: a.step, $0)].compactMap(\.self) } ?? (c.unknown ? oldPaid(f, [c.id]) : [done(f, step: c.id)].compactMap(\.self))
        return ids.isEmpty ? nil : { [self] in if let f = store.folder(f.id) { untell(f, ids) } }
    }

    /// "Not paid after all" on the card `b`, as it was, for its bill in Your bills. What a paper settles by itself stays.
    func untellPaid(_ b: Bill) async {
        let a = billShelf().of(b)
        guard a.kept, let c = a.bill, let f = a.folder.flatMap({ store.folder($0) }) else { return }
        if c.open { if b.paid != nil, c.rest != nil, let amount = b.amount.value { partBack(f, step: c.id, amount: amount) }; return }
        if let word = BillCases.word(c, FolderState(f.mails, f.entries, zone: zone)) { _ = await unpaid(f, c, word) }
    }

    /// Tells Your bills of the cards that were paid before their bill came there.
    func carryPaid() {
        let paid = BillBook(store: store).all.map(\.bill).filter { $0.paid != nil && $0.kind == .pay }
        guard !paid.isEmpty else { return }
        var shelf = billShelf()
        for b in paid { if case let a = shelf.of(b), a.untold, a.kept, tellPaid(b, on: Day(b.paid!, zone), shelf) != nil { shelf = billShelf() } }
    }

    /// The cards whose reminder has nothing to say any more. Its day stays on the card, so it is back when the bill is open again.
    func quietBills() -> Set<UUID> {
        let l = BillBook(store: store).all.filter { $0.bill.reminder != nil }
        guard !l.isEmpty else { return [] }
        let shelf = billShelf()
        return Set(l.filter { shelf.of($0.bill).closed($0.bill.paid != nil) }.map(\.entry.id))
    }
}

/// The payment of a bill, said on its card or on its row.
extension FolderDesk {
    /// Marks the card `e` as paid, and its bill in Your bills with it. Gives the way back.
    @discardableResult func paid(_ e: Entry) -> (() -> Void)? {
        guard let old = e.bill else { return nil }
        let id = e.id, told = work.tellPaid(old)
        var b = old; b.paid = .now; b.left = nil; b.used = true; b.owed = nil
        e.bill = b
        try? app.store.context.save()
        BillBell.drop(id); PlannedNotices.soon()
        return { [self] in
            // The card first: one that still says paid would tell Your bills again, see `carryPaid`.
            if let cur = BillBook(store: app.store).all.first(where: { $0.entry.id == id })?.entry { cur.bill = old; try? app.store.context.save() }
            told?(); PlannedNotices.soon()
        }
    }
    /// The person tapped Paid too early, so its bill in Your bills is open again too.
    @discardableResult func unpaid(_ e: Entry) -> Task<Void, Never>? {
        guard let old = e.bill else { return nil }
        let id = e.id; var b = old; b.paid = nil; b.left = nil; b.used = false
        e.bill = b
        try? app.store.context.save()
        return Task {
            await work.untellPaid(old)
            // A receipt can be matched to the wrong bill, so the person has the last word on the card.
            if let cur = BillBook(store: app.store).all.first(where: { $0.entry.id == id })?.entry, var now = cur.bill, now.paid == nil, work.billShelf().of(now).say == .paid {
                now.owed = true; cur.bill = now; try? app.store.context.save()
            }
            PlannedNotices.soon()
        }
    }
    /// Your bills or a card changed: what one says of a payment holds for the other, and the notice of a bill that is paid goes.
    func settleCards() { let w = work; w.carryPaid(); w.quietBills().forEach(BillBell.drop) }
}
