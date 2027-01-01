import Foundation

/// Whether a bill is paid, for every place that shows a card of it, see "Paid in one place" in docs/design/pay-a-bill.md. A bill that is in Your
/// bills and on a card in a chat is paid when Your bills says so: that is looked up whenever it is shown and is never copied onto the card. The
/// cases are in bills-paid.json, which both apps are held to.
nonisolated enum BillPaid {
    /// What Your bills says of the bill of a card: nothing, that it is open, that it is paid, or that the person said it is no bill of theirs.
    enum Say: String, Sendable { case unknown, open, paid, nothing }
    /// Why there is nothing to pay on a card: the person called it no bill, sent it, said that there is nothing to pay, or took its paper out.
    enum Why: String, Sendable { case noBill, sent, nothing, out }
    /// The word that takes a bill out of the bills, for its Undo: that on the step `entry`, or without one that on the paper `mail` itself.
    struct Gone: Hashable, Sendable { var why: Why, entry: Int? = nil, mail: Int? = nil }
    /// `step` is the paper of `bill` that the card is of. `kept`: its folder is open, so that something can be told to it. `denied`: the person
    /// took back a word that it is paid.
    struct Answer: Equatable, Sendable {
        var say = Say.unknown, bill: BillCase?, step = 0, folder: UUID?, kept = false, denied = false
        /// Set for `nothing` alone.
        var gone: Gone?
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
        private let out: [Int: Gone], none: [(info: FolderBill.Info, gone: Gone)], denied: Set<Int>, inside: Set<Int>
        private var papers: [Int: (at: Int, step: Int)] = [:], sums: [Sum: [(at: Int, paper: CasePaper)]] = [:]

        init(_ id: UUID, open: Bool, mails: [FolderMail], entries: [FolderEntry], cases: [BillCase]) {
            self.id = id; self.open = open; self.cases = cases
            let part = Dictionary(mails.map { ($0.id, $0.part) }) { a, _ in a }, away = Set(mails.filter { $0.place == .out && $0.byPerson }.map(\.id))
            inside = Set(mails.filter { $0.place == .inside }.map(\.id))
            var gone: [Int: Gone] = [:], left: [(info: FolderBill.Info, gone: Gone)] = []
            for e in entries {
                let bill = FolderBill.of(e), sent = BillSide.of(e)
                let why: Why? = sent != nil ? .sent : !e.gone ? nil : bill.flatMap { BillVendor.called($0) ? .noBill : $0.told == BillVendor.nothing || $0.follows == BillVendor.nothing ? .nothing : nil }
                if let why {
                    let g = Gone(why: why, entry: e.id)
                    if gone[e.mail]?.why != .sent { gone[e.mail] = g }
                    if why != .sent, let p = part[e.mail] ?? nil, gone[p] == nil { gone[p] = g }
                    if let i = sent ?? bill { left.append((i, g)) }
                } else if away.contains(e.mail), let bill { left.append((bill, Gone(why: .out, mail: e.mail))) }
            }
            for id in away { gone[id] = Gone(why: .out, mail: id) }
            out = gone; none = left
            denied = Set(entries.filter(\.gone).compactMap { BillMail.paidOf($0)?.step })
            for (n, c) in cases.enumerated() { for p in c.papers {
                if papers[p.mail] == nil { papers[p.mail] = (n, p.step) }
                if let sum = BillTotals.cents(p.info.amount) { sums[Sum(cents: sum, due: p.info.due), default: []].append((n, p)) }
                if p.info.isSplitShare, let share = BillTotals.cents(p.info.ownerPayable) {
                    sums[Sum(cents: share, due: p.info.due), default: []].append((n, p))
                }
            } }
        }

        func of(_ card: BillLink.Card) -> Answer {
            func said(_ n: Int, _ step: Int) -> Answer {
                let c = cases[n]
                return Answer(say: c.open ? .open : .paid, bill: c, step: step, folder: id, kept: open, denied: c.papers.contains { denied.contains($0.step) })
            }
            func nothing(_ g: Gone) -> Answer { Answer(say: .nothing, folder: id, kept: open, gone: g) }
            var own: Gone?
            if let paper = card.paper, card.folder == id { if let p = papers[paper] { return said(p.at, p.step) }; own = out[paper] }
            // A word about the paper alone does not close its bill, which another paper may have brought.
            if let own, own.why != .out { return nothing(own) }
            guard let sum = BillTotals.cents(card.info.amount) else { return own.map(nothing) ?? Answer() }
            let found = (sums[Sum(cents: sum, due: card.info.due)] ?? []).filter { BillPaid.same(card.info, $0.paper.info) }
            if let first = found.first { return found.allSatisfy { $0.at == first.at } ? said(first.at, first.paper.step) : Answer() }
            if let own { return nothing(own) }
            // A card that was taken out of Your bills by itself is still one to pay.
            return card.folder != nil || !card.from ? none.first { BillPaid.same(card.info, $0.info) }.map { nothing($0.gone) } ?? Answer() : Answer()
        }
        /// Whether the paper that `card` notes is in this folder, read or not.
        func holds(_ card: BillLink.Card) -> Bool { card.folder == id && card.paper.map(inside.contains) == true }
        /// The bill on the paper `mail` as that says it, or nil when it gave none.
        func on(_ mail: Int) -> FolderBill.Info? { papers[mail].flatMap { p in cases[p.at].papers.first { $0.step == p.step }?.info } }
    }

    /// Several Your bills, of which the open one counts first.
    struct Shelf: Sendable {
        let books: [Book]
        init(_ books: [Book]) { self.books = books.filter(\.open) + books.filter { !$0.open } }
        func of(_ card: BillLink.Card) -> Answer {
            let a = books.lazy.map { $0.of(card) }.first { $0.say != .unknown } ?? Answer()
            // The person said on the card that it is not paid, and nothing in Your bills could be taken back for it.
            var out = card.owed && a.say == .paid ? Answer() : a
            // What was said on the card counts while Your bills has no bill of it: one that is there again has the say.
            if card.none, out.gone?.why == .out || out.say == .unknown && !holds(card) { out.say = .nothing; out.gone = Gone(why: .noBill, mail: out.gone?.mail) }
            return out
        }
        func holds(_ card: BillLink.Card) -> Bool { books.contains { $0.holds(card) } }
        func of(_ b: Bill) -> Answer { b.kind != .pay || books.isEmpty && b.none != true ? Answer() : of(BillLink.card(b)) }
    }

    /// Whether a card and a paper are surely one bill: from one sender, with the same number, sum and day to pay by, and no other account or currency.
    /// The rent has the same number each month, and two phones of one family the same sum on the same day, so each of these has to be there. The
    /// number has to be that of the bill: what a transfer names can be the number of the customer, which two contracts share, so it counts only with
    /// the number of the bill in it. Without one it only may be the same bill, as for `BillJoin.copy`. `BillLink` is less strict, as it only locks.
    static func same(_ card: FolderBill.Info, _ paper: FolderBill.Info) -> Bool {
        func key(_ s: String) -> String { BillJoin.key(s).uppercased() }
        func fits(_ a: String, _ b: String) -> Bool { a.isEmpty || b.isEmpty || a == b }
        let number = key(card.reference), own = key(paper.number), named = !own.isEmpty && (number == own || number == key(paper.reference) && names(card.reference, own))
        guard named, !card.due.isEmpty, card.due == paper.due, let sum = BillTotals.cents(card.amount),
              sum == BillTotals.cents(paper.amount) || (paper.isSplitShare && sum == BillTotals.cents(paper.ownerPayable)) else { return false }
        let paperCur = paper.isSplitShare && sum == BillTotals.cents(paper.ownerPayable) ? paper.ownerPayableCurrency : paper.currency
        return fits(key(card.account), key(paper.account)) && fits(card.currency.uppercased(), paperCur.uppercased()) && BillJoin.sender(card, paper)
    }
    /// Whether `own`, the number of a bill, stands in the words of a transfer. The 12 of a small shop is not in its customer number 4125.
    private static func names(_ reference: String, _ own: String) -> Bool {
        let signs = own.map { NSRegularExpression.escapedPattern(for: String($0)) }.joined(separator: "\\s*")
        return reference.uppercased().range(of: "(?<![0-9])\(signs)(?![0-9])", options: .regularExpression) != nil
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
        // Nobody can say how much of a sum in another currency that is. Never record a partial payment when owner pays their full stated share.
        let owedCurrency = c.info.ownerPayableCurrency
        if !b.currency.isEmpty, !owedCurrency.isEmpty, b.currency.uppercased() != owedCurrency.uppercased() { return nil }
        if c.info.unstatedShare || c.info.shareCurrencyMismatch || c.info.insurerPaysAll || c.info.isRefundFlow { return nil }
        if let amount = b.amount.value, let sum = BillTotals.cents(amount), let owed = BillTotals.cents(c.info.ownerPayable), sum < owed {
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

    /// **Not a bill** on the card `b`: said of its bill in Your bills, or kept on the card while its paper gave none yet. Gives the card.
    func noBill(_ b: Bill) -> Bill {
        let a = billShelf().of(b)
        // A second tap: another word about it would need another Undo.
        if a.say == .nothing { return b }
        if a.kept, a.bill != nil, let f = a.folder.flatMap({ store.folder($0) }), !notBill(f, step: a.step).isEmpty { return b }
        if let id = b.keptIn, let paper = b.keptPaper, let f = store.folder(id) { decide(f, paper, belongs: false) }
        var b = b; b.none = true; return b
    }

    /// Undo on a card with nothing to pay, whatever took it out and wherever that was said. Gives the card, without its paper when that is gone for good.
    func billBack(_ b: Bill) async -> Bill {
        var a = billShelf().of(b), now = billShelf(), next = b
        guard a.gone != nil else { return b }
        next.none = nil
        // Its paper can be out and the bill on it called none too: one Undo takes both back.
        for _ in 0..<3 {
            guard let g = a.gone else { break }
            if a.kept, let f = a.folder.flatMap({ store.folder($0) }) {
                if let step = g.entry { if g.why == .sent { await sentBill(f, step, sent: false) } else { takeBack(f, step) } }
                else if let mail = g.mail { decide(f, mail, belongs: true) }
            }
            now = billShelf(); let new = now.of(next)
            if !new.kept || new.gone == g { break }
            a = new
        }
        // A closed Your bills takes nothing back, so the card alone is one to pay again.
        if now.of(next).say == .nothing { return BillsKeep.out(next) }
        if b.none == true, !now.holds(BillLink.card(next)) { next.keptIn = nil; next.keptPaper = nil }
        return next
    }

    /// Notes on each card that notes none the paper of Your bills that is the same file, with the same sum: a mail can bring the bill that the person
    /// shares too. Without this that bill would show twice. One that they took out stays out.
    func joinCards() {
        func size(_ u: URL) -> Int? { (try? FileManager.default.attributesOfItem(atPath: u.path))?[.size] as? Int }
        let left = BillBook(store: store).all.compactMap { e, b -> (entry: Entry, bill: Bill, file: URL, size: Int)? in
            guard b.kind == .pay, b.keptPaper == nil, b.keepDone != true, b.none != true, let u = b.original.map({ store.media.appending(path: $0) }), let n = size(u), n > 0 else { return nil }
            return (e, b, u, n)
        }
        guard !left.isEmpty else { return }
        var changed = false
        for book in billShelf().books where book.open {
            let papers = Dictionary(grouping: (store.folder(book.id)?.mails ?? []).filter { $0.isPaper && $0.place == .inside && $0.file != nil }) { $0.file!.size }
            for (e, b, u, n) in left {
                guard let sum = b.amount.value.flatMap(BillTotals.cents) else { continue }
                let like = (papers[n] ?? []).filter { p in book.on(p.id).flatMap { BillTotals.cents($0.amount) } == sum }
                guard !like.isEmpty, let hash = PrivatePapers.read(u)?.hash, let p = like.first(where: { PrivatePapers.read(FolderFiles.url(store, $0.file!))?.hash == hash }) else { continue }
                var b = b; b.keptIn = book.id; b.keptPaper = p.id; b.keepDone = true
                e.bill = b; changed = true
            }
        }
        if changed { try? store.context.save() }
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
        return Set(l.filter { item in
            let b = item.bill
            let a = shelf.of(b)
            if a.closed(b.paid != nil) { return true }
            if let linked = a.bill?.info {
                return linked.unstatedShare || linked.shareCurrencyMismatch || linked.insurerPaysAll || linked.isRefundFlow
            }
            if let ins = b.insurer {
                return ins.unstatedShare || ins.shareCurrencyMismatch || ins.insurerPaysAll || ins.refundFlow
            }
            return false
        }.map(\.entry.id))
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
    func settleCards() { let w = work; w.joinCards(); w.carryPaid(); w.quietBills().forEach(BillBell.drop) }
}
