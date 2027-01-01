import Foundation

/// The bill of Your bills that a card in a chat is of. A card of version 0.19.0 or before does not say whether its paper is of a medical bill, so
/// it is asked of Your bills each time, and so is every one whose paper is there, as its bill may move to another section. A closed Your bills
/// counts too, since its papers are still private. The cases are under `cards` in lock.json, which both apps are held to.
nonisolated enum BillLink {
    /// What a card says of its bill in `info`. `paper` is the paper that it notes in `folder`. `from`: it was made on the page of a bill, or taken out of Your bills.
    struct Card: Hashable, Sendable {
        var info: FolderBill.Info, paper: Int?, from = false, folder: UUID? = nil
        /// The person said on it that it is not paid, whatever a receipt says.
        var owed = false
        /// The person said on it that it is no bill, see `Bill.none`.
        var none = false
        func hash(into h: inout Hasher) { h.combine(info.payee); h.combine(info.amount); h.combine(info.reference); h.combine(paper) }
    }
    /// `medical`: the paper of the card asks for the lock while the person said nothing about it. `bill` is the one bill that it surely is, and
    /// `noted` that of the paper that it notes, both in `folder`. `sure` is 2 for its bill, 1 for one that it may be, 0 for nothing. `open`: that folder is.
    /// `held` is the page that asks which of two accounts is right, for the card to wait: that of the noted bill, also
    /// in a closed folder, or else that of the one found in an open folder.
    /// `here`: the paper of the card is there, the one that it notes or one with the bytes of its file.
    struct Found: Equatable, Sendable { var medical = false, bill: BillCase?, sure = 0, folder: UUID?, here = false, noted: BillCase?, open = true, held: Held?
        /// What Your bills says of its payment.
        var there = BillPaid.Answer() }
    struct Held: Equatable, Sendable { let folder: UUID?, step: Int }

    /// `same` are the papers there with the bytes of the card's file, and `under` the rows that ask as those of a medical bill. When only the account
    /// is the same it may be another bill, so one medical bill with it is enough. A card that came from Your bills and finds nothing there asks while
    /// a medical bill is there, as it may be of one that is gone. Any other was never of a bill in Your bills.
    /// `sent` are the invoices that the person sent, see `BillCases.sent`: a card may be of one from when it was a bill.
    static func of(_ card: Card, same: Set<Int>, _ cases: [BillCase], under: Set<Int>, sent: [BillCase] = []) -> Found {
        let rows = same.isEmpty ? Set([card.paper].compactMap(\.self)) : same, into = BillJoin.payInto(card.info)
        func infos(_ c: BillCase) -> [FolderBill.Info] { c.papers.map(\.info) + [c.info] }
        var sure = cases.filter { $0.papers.contains { rows.contains($0.mail) } }
        if sure.isEmpty { sure = cases.filter { infos($0).contains { exact(card.info, $0) } } }
        let like = sure.isEmpty ? cases.filter { !into.isEmpty && infos($0).contains { BillJoin.payInto($0) == into } } : sure
        // The surest that is found counts, as among the bills.
        let out = sure.isEmpty ? sent.filter { infos($0).contains { exact(card.info, $0) || !into.isEmpty && BillJoin.payInto($0) == into } } : []
        let medical = !rows.isDisjoint(with: under) || (like.isEmpty && out.isEmpty ? card.from && (cases + sent).contains(where: \.medical) : (like + out).contains { BillCases.hidden($0, under) })
        return Found(medical: medical, bill: sure.count == 1 ? sure[0] : nil, sure: !sure.isEmpty ? 2 : like.isEmpty ? 0 : 1, here: rows.contains { r in under.contains(r) || cases.contains { $0.papers.contains { $0.mail == r } } }, noted: card.paper.flatMap { p in cases.first { $0.papers.contains { $0.mail == p } } })
    }
    /// What several folders say, the open one first: the surest counts, and one that is medical is enough among those.
    static func among(_ l: [Found]) -> Found {
        let top = l.map(\.sure).max() ?? 0, best = l.filter { $0.sure == top }, one = l.first { $0.noted != nil } ?? best.first { $0.bill != nil }
        let asked = l.first { $0.noted != nil } ?? l.first { $0.open && $0.bill != nil }
        let held = (asked?.noted ?? asked?.bill).flatMap { $0.held == nil ? nil : Held(folder: asked?.folder, step: $0.id) }
        return Found(medical: best.contains(where: \.medical), bill: one?.bill, sure: top, folder: one?.folder, here: best.contains(where: \.here), noted: one?.noted, held: held)
    }
    /// Whether the paper asks. A `mark` is what the card said when it was made. Its bill says it better: that of its paper, and for one that notes a
    /// paper of Your bills, see `page`, also the one that it surely is of.
    static func asks(_ mark: Bool?, page: Bool, _ f: Found) -> Bool { mark.map { f.here || page && f.sure == 2 ? f.medical : $0 } ?? f.medical }
    /// The card notes a paper of Your bills: a scan that went there, or one that the page of a bill made.
    static func page(_ b: Bill) -> Bool { b.keptPaper != nil }
    /// From one sender, with the same number, or with the same sum and day.
    private static func exact(_ a: FolderBill.Info, _ b: FolderBill.Info) -> Bool {
        func key(_ s: String) -> String { BillJoin.key(s).uppercased() }
        let number = key(a.reference), sum = BillTotals.cents(a.amount)
        return BillJoin.sender(a, b) && (!number.isEmpty && (number == key(b.reference) || number == key(b.number)) || sum != nil && (sum == BillTotals.cents(b.amount) || b.isSplitShare && sum == BillTotals.cents(b.ownerPayable)) && !a.due.isEmpty && a.due == b.due)
    }

    static func card(_ b: Bill) -> Card {
        Card(info: FolderBill.Info(payee: b.payee.value ?? "", amount: b.amount.value ?? "", currency: b.currency, due: b.due.value ?? "", account: b.account.value ?? "", reference: b.reference.value ?? ""),
             paper: b.keptPaper, from: b.keepDone == true || b.keptIn != nil, folder: b.keptIn, owed: b.owed == true, none: b.none == true)
    }
    static func card(_ n: LetterNote) -> Card {
        let day = n.letter.todo.first { $0.label == "pay" && $0.sure }?.value ?? "", account = n.letter.contacts.first { $0.label == LetterItem.account }?.value ?? ""
        return Card(info: FolderBill.Info(payee: n.letter.sender, amount: String((n.letter.confirmed ?? "").prefix { $0 != " " }), due: String(day.prefix(10)), account: account), paper: nil)
    }
}

/// What Your bills says of the cards on the screen. It holds many hundred bills, so it is worked out once beside the main thread and kept until they
/// change or something is said about a paper.
@Observable final class CardBills {
    /// The card and the file of its paper. `looks` is false for one that never went to Your bills: it has no bill there, only its paper may be private.
    nonisolated struct Ask: Hashable, Sendable { let card: BillLink.Card, file: URL?, looks: Bool }
    private struct Stamp: Equatable { let turns: [UUID: Int], open: Set<UUID>, words: Int, today: Day }
    @ObservationIgnored private unowned let app: AppModel
    /// The answers that hold for `stamp`.
    private var known: [Ask: BillLink.Found] = [:]
    private var stamp: Stamp?
    @ObservationIgnored private var works: [UUID: BillsWork] = [:]
    @ObservationIgnored private var wanted = Set<Ask>()
    @ObservationIgnored private var working: Task<Void, Never>?
    init(_ app: AppModel) { self.app = app }

    private var bills: [Folder] { app.store.shelf.filter(\.isBills) }
    private static func open(_ l: [Folder]) -> Set<UUID> { Set(l.filter { $0.state == .kept }.map(\.id)) }
    private func now(_ l: [Folder]) -> Stamp { Stamp(turns: Dictionary(l.map { ($0.id, $0.turns) }) { a, _ in a }, open: Self.open(l), words: app.store.privates.turn, today: Day(.now, .current)) }
    /// What is known of `a`, and whether that still holds. When it does not, it is looked up, and the card is drawn again after that.
    func found(_ a: Ask) -> (found: BillLink.Found?, holds: Bool) {
        let was = known[a], l = bills
        if l.isEmpty { return (.init(), true) }
        if was != nil, stamp == now(l) { return (was, true) }
        wanted.insert(a)
        if working == nil { working = Task { await work() } }
        return (was, false)
    }
    /// The same for a tap, which can wait for it.
    func sure(_ a: Ask) async -> BillLink.Found {
        while true {
            let f = found(a)
            if f.holds, let found = f.found { return found }
            await working?.value
        }
    }
    private func work() async {
        defer { working = nil }
        while !wanted.isEmpty {
            let l = bills, at = now(l), asks = wanted, media = FolderFiles.folder(app.store)
            var all: [BillsWork] = []
            for f in l { if let w = await BillsWork.of(f, app.store.privates, works[f.id]) { works[f.id] = w; all.append(w) } }
            guard all.count == l.count, now(bills) == at else { await Task.yield(); continue }
            let ids = l.map(\.id), found = await Self.look(asks, Array(zip(ids, all)), at.open, media)
            guard now(bills) == at else { continue }
            wanted.subtract(asks)
            known = (stamp == at ? known : [:]).merging(found) { $1 }
            stamp = at
        }
    }
    @concurrent private nonisolated static func look(_ asks: Set<Ask>, _ all: [(UUID, BillsWork)], _ open: Set<UUID>, _ media: URL) async -> [Ask: BillLink.Found] {
        func size(_ u: URL) -> Int? { (try? FileManager.default.attributesOfItem(atPath: u.path))?[.size] as? Int }
        let shelf = BillPaid.Shelf(all.map { id, w in var b = w.book; b.open = open.contains(id); return b })
        let papers = all.map { _, w in Dictionary(grouping: w.state.papers.compactMap { p in p.file.map { media.appending(path: $0.name) }.flatMap { u in size(u).map { (id: p.id, file: u, size: $0) } } }, by: \.size) }
        return Dictionary(uniqueKeysWithValues: asks.map { a in
            let own = a.file.flatMap { u in size(u).flatMap { n in n > 0 && papers.contains { $0[n] != nil } ? PrivatePapers.read(u) : nil } }
            var out = BillLink.among(zip(all, papers).map { one, there in
                let (id, w) = one, here = a.card.folder == id
                let same = own.map { k in (there[k.size] ?? []).filter { PrivatePapers.read($0.file)?.hash == k.hash }.map(\.id) } ?? []
                var card = a.card; if !here { card.paper = nil }
                var f = BillLink.of(card, same: Set(same), w.cases, under: Set(w.medical.keys), sent: BillCases.sent(w.state, w.today))
                f.folder = id; f.open = open.contains(id);
                f.bill = f.noted ?? (a.looks ? f.bill : nil)
                return f
            })
            out.there = shelf.of(a.card)
            return (a, out)
        })
    }
}

extension AppModel {
    /// What is asked of Your bills about a card.
    func ask(_ b: Bill, _ media: Store) -> CardBills.Ask {
        CardBills.Ask(card: BillLink.card(b), file: b.original.map { media.media.appending(path: $0) }, looks: b.medical == nil || BillLink.page(b))
    }
    /// The bill of a card as Your bills has it now, and the page that asks about its account. `known` is false until that was looked up once.
    /// `closed`: nothing is to pay, by what Your bills says in `there` and by the card.
    func live(_ b: Bill, in media: Store) -> (bill: BillCase?, held: BillLink.Held?, known: Bool, there: BillPaid.Answer, closed: Bool) {
        guard b.kind == .pay else { return (nil, nil, true, .init(), b.paid != nil) }
        let f = cardBills.found(ask(b, media)).found, there = f?.there ?? .init(), closed = there.closed(b.paid != nil)
        guard !closed, b.medical == nil || BillLink.page(b) else { return (nil, nil, true, there, closed) }
        return (f?.bill, f?.held, f != nil, there, closed)
    }
    /// Whether the paper of a card asks as one of a medical bill: as Your bills says of its bill, or as it says itself. Nil while that is being looked up.
    func medical(_ b: Bill, in media: Store) -> Bool? {
        let f = cardBills.found(ask(b, media))
        return f.holds ? f.found.map { BillLink.asks(b.medical, page: BillLink.page(b), $0) } : nil
    }
    func medical(_ n: LetterNote, in media: Store) async -> Bool {
        BillLink.asks(n.medical, page: false, await cardBills.sure(.init(card: BillLink.card(n), file: n.files.first.map { media.media.appending(path: $0) }, looks: true)))
    }
}
