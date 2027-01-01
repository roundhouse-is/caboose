import PDFKit
import SwiftData
import SwiftUI

/// One bill of Your bills, as its page is opened.
nonisolated struct BillPlace: Hashable { let folder: UUID, step: Int }

/// A page of Your bills behind its first one: every bill, the old ones that may be paid, the older ones of a subscription, the mails that may
/// be bills, and the search for a mail that was missed.
nonisolated struct BillsPlace: Hashable {
    enum What: Hashable { case all, old, older(Int), maybe, noBill, sent }
    let folder: UUID, what: What
    /// It lists bills, so one that is opened from it goes back to it.
    var listsBills: Bool { switch what { case .all, .old, .older: true; default: false } }
}

/// What the mailboxes of Your bills are doing: the `boxes` of the phone, which are `on`, how far each is read, and whether the `first` look goes on.
struct BillsMail {
    let boxes: [Mailbox], on: Set<Int>, reach: [BoxReach], first: Bool, status: ReadStatus?
    var failing: Bool { switch status?.state { case .someFailing, .allFailingSame, .allFailingDifferent: true; default: false } }
    func named(_ id: Int) -> String {
        boxes.first { $0.id == id }.map { b in MailName.of(MailName.Box(address: b.address, provider: b.provider), boxes.map { MailName.Box(address: $0.address, provider: $0.provider) }) } ?? ""
    }
}

/// Your bills as they follow from what the folder holds. All of it is of one reading, so no row is drawn before it is known whether it is under
/// the lock. `turns`, `words` and `today` say of when it is.
nonisolated struct BillsWork: Sendable {
    let turns: Int, words: Int, today: Day, state: FolderState, cases: [BillCase], maybes: [BillsPage.Maybe]
    /// The invoices that the person sent.
    let sent: [BillsPage.Sent]
    /// The rows under the lock, each with the name that it shows, see `PrivatePapers`.
    let medical: [Int: String]
    /// What a word on the page of each bill is about, see `BillCases.papers`.
    let papers: [Int: Set<Int>]
    /// The bills whose treatment and visit are out of sight while the lock is shut.
    let hidden: Set<Int>
    /// For the cards of its bills in the chats, see `BillPaid`.
    let book: BillPaid.Book
    /// Worked out beside the main thread, since a folder can hold many hundred bills. `kept` is given back when it still holds. Nil when the
    /// folder changed meanwhile or the page is gone.
    @MainActor static func of(_ f: Folder, _ papers: PrivatePapers, _ kept: BillsWork?) async -> BillsWork? {
        let turns = f.turns, words = papers.turn, today = Day(.now, .current), mails = f.mailData, entries = f.entryData, id = f.id, open = f.state == .kept
        if let kept, kept.turns == turns, kept.words == words, kept.today == today { return kept }
        let (state, cases, maybes, own, sent, book) = await Task.detached(priority: .userInitiated) {
            let all = Folder.entries(entries), state = FolderState(Folder.mails(mails), all), cases = BillCases.of(state, zone: state.zone, today: today)
            _ = state.unknownBills
            return (state, cases, BillsPage.maybes(state.mails), BillCases.papers(state, cases, sent: BillCases.sent(state, today)), BillsPage.sent(state, state.zone, today),
                    BillPaid.Book(id, open: open, mails: state.mails, entries: all, cases: cases))
        }.value
        guard !Task.isCancelled, f.turns == turns, papers.turn == words else { return nil }
        let said = papers.said(state)
        let (medical, hidden) = await Task.detached(priority: .userInitiated) {
            let rows = PaperLock.rows(state, BillCases.medical(state, zone: state.zone, today: today, cases: cases, said: said), said), covered = Set(rows.keys)
            return (rows, Set(cases.filter { BillCases.hidden($0, covered) }.map(\.id)))
        }.value
        return Task.isCancelled || f.turns != turns || papers.turn != words ? nil : BillsWork(turns: turns, words: words, today: today, state: state, cases: cases, maybes: maybes, sent: sent, medical: medical, papers: own, hidden: hidden, book: book)
    }
}

/// Your bills as its pages draw it. It is worked out when the folder or its mailboxes change and not at every drawing, so that many hundred bills open quickly.
struct BillsView {
    let cases: [BillCase], maybes: [BillsPage.Maybe], sent: [BillsPage.Sent], mail: BillsMail
    /// The mails and papers under the lock, each with the name that its row shows.
    let medical: [Int: String]
    /// What a word on the page of each bill is about.
    let papers: [Int: Set<Int>]
    /// The bills whose treatment and visit are out of sight while the lock is shut.
    let hidden: Set<Int>
    var face: BillsPage.Face { BillsPage.face(any: !cases.isEmpty || !maybes.isEmpty || !sent.isEmpty, on: !mail.on.isEmpty, first: mail.first, failing: mail.failing) }

    @MainActor static func of(_ app: AppModel, _ f: Folder, _ w: BillsWork) -> BillsView {
        let boxes = app.mail.all.filter(\.read), on = Set(boxes.map(\.id)).intersection(f.boxIds), work = app.folders.work
        return BillsView(cases: w.cases, maybes: w.maybes, sent: w.sent,
                         mail: BillsMail(boxes: boxes, on: on, reach: work.reach(f.id).filter { on.contains($0.boxId) }, first: work.firstLook(f), status: FolderReadStatus.shared.byFolder[f.id]), medical: w.medical, papers: w.papers, hidden: w.hidden)
    }
    /// What `of` depends on.
    struct Stamp: Equatable { let turns: Int?, words: Int, boxes: String?, told: String?, status: ReadStatus?, mail: [Int], runs: Bool? }
    @MainActor static func stamp(_ app: AppModel, _ f: Folder?) -> Stamp {
        Stamp(turns: f?.turns, words: app.store.privates.turn, boxes: f?.boxes, told: f?.toldText, status: f.flatMap { FolderReadStatus.shared.byFolder[$0.id] }, mail: app.mail.all.filter(\.read).map(\.id), runs: f.flatMap { app.folders.busy[$0.id]?.runs })
    }
}

/// A folder drawn by its kept recipe, block by block, see docs/design/generated-folders.md; the page of Your bills is in
/// docs/design/bills-folder.md. Its parts are the rows of the list of the folder page, which brings the title, the papers and the mails.
struct FolderRecipe<Head: View, Work: View, Papers: View, Mails: View>: View {
    let folder: Folder, parts: [RecipeParts.Part], view: BillsView?, open: Bool
    /// The first look ended and this visit shows it.
    let done: Bool
    let add: () -> Void, whereTo: () -> Void, connect: () -> Void
    /// Tells what was done, with the way back.
    let say: (String, @escaping () -> Void) -> Void
    let state: FolderState
    @ViewBuilder let head: () -> Head
    /// Work, the questions asked from the box at the foot of the page.
    @ViewBuilder let work: () -> Work
    @ViewBuilder let papers: () -> Papers
    @ViewBuilder let mails: () -> Mails
    @Environment(Router.self) private var router
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    private var today: Day { Day(.now, .current) }
    private var cases: [BillCase] { view?.cases ?? [] }
    private var seriesList: [BillSeries.Series] {
        BillSeries.group(
            cases,
            today: today,
            notRecurring: Set(folder.told.notRecurringSeries),
            splitSteps: Set(folder.told.splitSeriesBills),
            autoPayOverrides: folder.told.autoPaySeries
        ).series
    }
    private var hasSubsPart: Bool { parts.contains { if case .subs = $0 { true } else { false } } }
    private var since: Day? { Day(folder.told.billsSince) }
    /// Where bills stand somebody sees that one is not there. An empty page has its own way to add one.
    private var missing: Bool { view.map { open && !$0.mail.first && $0.face == .bills } == true }
    private var looking: Bool { view.map { $0.mail.first && open && !$0.mail.failing } == true }

    var body: some View {
        head()
        if let view, open, let a = BillsPage.added(state, folder.told.added) {
            AddedCard(folder: folder, added: a, locked: view.medical.isEmpty ? [:] : app.lock.hides(view.medical, away: phase == .background)) { say($0, $1) }.block()
        }
        if let view, looking { LookingBox(mail: view.mail, today: today).block() }
        else if let view, done {
            VStack(alignment: .leading, spacing: 4) {
                Text(BillsPage.done(cases, today)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                Text(BillsPage.doneLine(view.mail.reach, view.mail.reach.map { view.mail.named($0.boxId) }.filter { !$0.isEmpty }, since: since, today)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            }
            .accessibilityElement(children: .combine).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.green).block()
        }
        ForEach(Array(parts.enumerated()), id: \.offset) { _, p in
            if case .all = p, !hasSubsPart, !seriesList.isEmpty {
                RecurringSeriesRows(folder: folder.id, series: seriesList, looking: looking) { go($0) }
            }
            part(p)
        }
        if missing, !parts.contains(where: { if case .due = $0 { true } else { false } }) { GoRow(title: BillWords.missing, line: BillWords.missingNote, tap: add).plainRow() }
        if !parts.contains(.papers) { work() }
        if let view, open, !view.mail.on.isEmpty, !view.mail.first, !view.mail.failing, view.face == .bills {
            Button(action: whereTo) {
                Text(view.mail.status?.state == .reading ? "Looking for new mails" : "Mail checked \(BillsPage.checked(folder.checked, .current, today))").voice(.small, Ink.soft).underline().multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityHint("Opens where to look").block()
        }
    }

    private func hides(_ c: BillCase) -> Bool { view?.hidden.contains(c.id) != false }
    private func go(_ c: BillCase) { router.path.append(.bill(BillPlace(folder: folder.id, step: c.id))) }
    private func go(_ s: BillSeries.Series) { router.path.append(.billSeries(BillSeriesPlace(folder: folder.id, key: s.key))) }
    private func go(_ w: BillsPlace.What) { router.path.append(.bills(BillsPlace(folder: folder.id, what: w))) }
    private func paid(_ l: [BillCase]) { BillsPaid.mark(app, folder, l).map { say(BillsPage.didPay(l.map(\.name)), $0) } }

    @ViewBuilder private func part(_ p: RecipeParts.Part) -> some View {
        switch p {
        case .old(let l):
            VStack(alignment: .leading, spacing: 8) {
                Text(BillsPage.oldTitle(l.count)).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                ForEach(Array(BillsPage.oldRows(l, today).enumerated()), id: \.offset) { _, r in
                    VStack(alignment: .leading, spacing: 2) {
                        NameAndSum(name: r.name, sum: BillWords.glue(r.sum))
                        if !r.day.isEmpty { Text(BillWords.days(r.day)).voice(.body).fixedSize(horizontal: false, vertical: true) }
                    }
                    .accessibilityElement(children: .ignore).accessibilityLabel(r.spoken)
                }
                if !BillsPage.oldMore(l.count).isEmpty { Text(BillsPage.oldMore(l.count)).voice(.body).fixedSize(horizontal: false, vertical: true) }
                Text(BillsPage.oldLine(l, today)).voice(.body).fixedSize(horizontal: false, vertical: true)
                if open {
                    ActionPair {
                        Button(BillsPage.oldPaid(l.count)) { paid(l) }.buttonStyle(OutlineButton())
                    } main: {
                        Button(l.count == 1 ? "Look at it" : "Look at them") { if l.count == 1 { go(l[0]) } else { go(.old) } }.buttonStyle(MainButton())
                    }
                }
            }
            .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.text).block()
        case .due(let l, let show, let card):
            let activeDue = l.filter { c in
                let mcKey = BillSeries.merchantCurrencyKey(c.read, currency: c.info.currency)
                let autoPay = folder.told.autoPaySeries[mcKey] ?? (c.info.paper == BillPaper.debit)
                let text = state.mails.first { $0.id == c.current?.mail }?.text ?? ""
                return !autoPay || BillCategories.isFailedDebit(text)
            }
            if !activeDue.isEmpty {
                BillsHead("To pay next", looking ? "\(activeDue.count) so far" : "\(activeDue.count) open", ruled: !card)
                if card, let c = activeDue.first { DueCard(c: c, today: today, hidden: hides(c), open: open, tap: { go(c) }) { paid([c]) }.padding(.bottom, 6).plainRow().listRowSeparator(.hidden) }
                Listed(all: Array(activeDue.dropFirst(card ? 1 : 0)), most: card ? show - 1 : show, says: { BillsPage.days($0, today) }) { c in BillRow(c: c, today: today, hidden: hides(c)) { go(c) } }
                if missing { GoRow(title: BillWords.missing, line: BillWords.missingNote, tap: add).plainRow() }
            }
        case .look(let l, let senders):
            BillsHead("Have a look", l.count > 0 ? "\(l.count) \(l.count == 1 ? "item" : "items")" : "")
            Listed(all: BillSeries.groupHaveALook(l, today: today), most: BillsPage.looks) { row in GoRow(title: row.title, line: row.line) { go(row.bill) } }
            if senders > 0 { GoRow(title: BillsPage.maybeTitle(senders), line: BillsPage.maybeLine(senders)) { go(.maybe) }.plainRow() }
        case .totals(let m, let notCounted):
            let lines = BillSeries.monthLines(m)
            let currencyCount = Set(m.due.map(\.currency) + m.settled.map(\.currency)).count
            BillsHead(m.name, currencyCount > 1 ? "Never summed across currencies" : "")
            if !lines.isEmpty || !m.insurerRest.isEmpty || !m.refundWaiting.isEmpty || m.refundUnstatedCount > 0 || !notCounted.isEmpty {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(lines, id: \.self) { line in
                        Text(BillWords.glue(line)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    }
                    if !m.insurerRest.isEmpty {
                        Sums(label: "Insurer rest (excluded)", sums: m.insurerRest, muted: true)
                    }
                    if !m.refundWaiting.isEmpty {
                        Sums(label: "Refunds waiting (separate)", sums: m.refundWaiting, muted: true)
                    }
                    if m.refundUnstatedCount > 0 {
                        Text(m.refundUnstatedCount == 1 ? "Refund expected · sum not stated yet" : "\(m.refundUnstatedCount) refunds expected · sums not stated yet")
                            .voice(.small, Ink.soft)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if !notCounted.isEmpty { Text(notCounted).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                }
                .padding(.vertical, 6).frame(maxWidth: .infinity, alignment: .leading).plainRow().listRowSeparator(.hidden)
            }
            // A sum whose money nobody could read is no sum of the month. Its bill is where the person can say it.
            ForEach(m.coinless) { c in GoRow(title: BillTotals.coinless(c).sum, line: BillTotals.coinless(c).whose) { go(c) }.plainRow() }
        case .subs(let l):
            if !seriesList.isEmpty {
                RecurringSeriesRows(folder: folder.id, series: seriesList, looking: looking) { go($0) }
            } else {
                BillsHead("Subscriptions", looking ? "\(l.count) so far" : "\(l.count)")
                if !looking {
                    ForEach(Array(BillsPage.costs(l).enumerated()), id: \.offset) { _, c in
                        VStack(alignment: .leading, spacing: 2) { Text(BillWords.glue(c.month)).voice(.strong).fixedSize(horizontal: false, vertical: true); Text(BillWords.glue(c.year)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                            .accessibilityElement(children: .combine).padding(.vertical, 6).frame(maxWidth: .infinity, alignment: .leading).plainRow()
                    }
                    if !BillsPage.notInCosts(l).isEmpty { Text(BillsPage.notInCosts(l)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true).padding(.vertical, 6).plainRow() }
                }
                Listed(all: l, most: BillsPage.rows) { s in
                    MoneyRow(name: s.sub.name, amount: s.sub.case.amount, line: s.line, lamp: s.lamp, spoken: [s.sub.name, BillCases.spokenAmount(s.sub.case.info) ?? "", s.line].filter { !$0.isEmpty }.joined(separator: ". ") + ".") { go(s.sub.case) }
                }
            }
        case .all(let line): GoRow(title: "All bills", line: line) { go(.all) }.padding(.top, 18).plainRow().listRowSeparator(.visible)
        case .sent(let line): GoRow(title: "Invoices you sent", line: line) { go(.sent) }.plainRow().listRowSeparator(.visible)
        case .empty: empty.block()
        // What was asked comes before the papers, as on every folder page.
        case .papers: work(); papers()
        case .mails: mails()
        // Your people draws its own, see `PeopleRows`.
        case .coming, .everybody: EmptyView()
        }
    }

    @ViewBuilder private var empty: some View {
        VStack(alignment: .leading, spacing: 14) {
            if let view {
                switch view.face {
                case _ where !open: words("No bills yet", "")
                case .looking, .waiting, .bills: words("No bill yet", "Bills show here as they are found." + (looking ? " The first ones often take a few minutes." : ""))
                case .nothing:
                    words("No bills in your mail", BillsPage.nothing(since: since))
                    VStack(spacing: 0) {
                        ForEach(Array(view.mail.reach.enumerated()), id: \.offset) { i, r in
                            if i > 0 { Rule() }
                            NameAndSum(name: view.mail.named(r.boxId), sum: BillsPage.mails(r.of)).accessibilityElement(children: .combine).padding(.horizontal, 14).padding(.vertical, 12).frame(minHeight: 56)
                        }
                    }
                    .card()
                    Text("Do your bills go to another mailbox, or come on paper?").voice(.body).fixedSize(horizontal: false, vertical: true)
                    VStack(spacing: 8) { Button("Add a bill", action: add).buttonStyle(MainButton()); Button("Where to look", action: whereTo).buttonStyle(OutlineButton()) }
                    Text("New bills show here when they come.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                case .noMail:
                    if view.mail.boxes.isEmpty {
                        words("Find your bills in your mail", "Connect the mailbox your bills come to. Then Caboose can look back 12 months.")
                        Button("Connect mail", action: connect).buttonStyle(MainButton())
                    } else {
                        words("Find your bills in your mail", "Turn on the mailbox your bills come to. Caboose starts right away and looks back 12 months.")
                        // Read before a mailbox can be turned on.
                        Text(FolderWhereToLook.bills).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                        MailboxRows(boxes: view.mail.boxes, on: view.mail.on, onChange: { id, on in BillsMail.turn(app, folder, id, on) }).card()
                    }
                    Stencil("Or without mail").padding(.top, 6).accessibilityAddTraits(.isHeader)
                    Button("Add a bill", action: add).buttonStyle(OutlineButton())
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
    private func words(_ title: String, _ line: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            if !line.isEmpty { Text(line).voice(.body).fixedSize(horizontal: false, vertical: true) }
        }
    }
}

extension BillsMail {
    /// Turns a mailbox of Your bills on or off. One that is on is looked through at once.
    static func turn(_ app: AppModel, _ f: Folder, _ id: Int, _ on: Bool) {
        var next = f.boxIds
        if on { next.insert(id) } else { next.remove(id) }
        f.setBoxes(next)
        try? app.store.context.save()
        app.folders.syncBillsReadStatus(f.id)
        if on { app.folders.look(f.id, asked: true) }
    }
}

/// "I paid it" and "All paid": only the bills that were shown, and one way back for all of them.
@MainActor enum BillsPaid {
    static func mark(_ app: AppModel, _ f: Folder, _ l: [BillCase]) -> (() -> Void)? {
        let ids = app.folders.word(f) { w in w.oldPaid(f, Set(l.filter(\.unknown).map(\.id))) + l.filter { !$0.unknown }.compactMap { w.done(f, step: $0.id) } }
        return ids.isEmpty ? nil : { app.folders.word(f) { $0.untell(f, ids) } }
    }
}

// MARK: The rows of the page

private extension View {
    /// A part of the list that is no row of a list: no line above or below it.
    func block() -> some View { padding(.top, 12).plainRow().listRowSeparator(.hidden) }
}

/// The heading of a part, with what stands at the end of its line and the rule under it.
struct BillsHead: View {
    let title: String, end: String, ruled: Bool
    init(_ title: String, _ end: String = "", ruled: Bool = true) { self.title = title; self.end = end; self.ruled = ruled }
    var body: some View {
        // One line while both fit on it, so that no word is broken to make room for the count.
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 12) {
                Stencil(title).accessibilityAddTraits(.isHeader).fixedSize()
                Spacer(minLength: 0)
                if !end.isEmpty { Stencil(end).fixedSize() }
            }
            VStack(alignment: .leading, spacing: 2) {
                Stencil(title).accessibilityAddTraits(.isHeader).fixedSize(horizontal: false, vertical: true)
                if !end.isEmpty { Stencil(end) }
            }
        }
        .padding(.top, 18).frame(maxWidth: .infinity, alignment: .leading).plainRow().listRowSeparator(.hidden, edges: ruled ? .top : .all)
    }
}

/// The first `most` of `all` and a row "3 more" that shows the next ones. `says` is what its second line tells of them.
struct Listed<X: Identifiable, Row: View>: View {
    let all: [X], most: Int
    var says: ([X]) -> String = { _ in "" }
    @ViewBuilder let row: (X) -> Row
    @State private var n: Int?
    var body: some View {
        // One row is not worth a tap to see it.
        let start = max(0, n ?? most), shown = all.count - start <= 1 ? all.count : start
        ForEach(all.prefix(shown)) { row($0).plainRow() }
        if shown < all.count {
            GoRow(title: "\(all.count - shown) more", line: says(Array(all.dropFirst(shown)))) { n = shown + BillsPage.more }.accessibilityHint("Shows them").plainRow()
        }
    }
}

/// The soonest bill, which stands out with what to do about it. Pay opens the bill with its ways to pay and pays nothing.
private struct DueCard: View {
    let c: BillCase, today: Day, hidden: Bool, open: Bool, tap: () -> Void, paid: () -> Void
    var body: some View { Covered(covered: hidden) { card(shut: false) } shut: { card(shut: true) } }
    private func card(shut: Bool) -> some View {
        let about = BillsPage.note(c, today, shut: shut)
        return VStack(alignment: .leading, spacing: 10) {
            Button(action: tap) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(c.name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    BigMoney(c: c)
                    LampLine(text: BillsPage.line(c) + (about.isEmpty ? "" : ". \(about)"), lamp: BillsPage.lamp(c))
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading).contentShape(.rect)
            }
            .buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityLabel(BillsPage.spoken(c, today, shut: shut)).accessibilityAddTraits(.isButton).accessibilityHint("Opens the bill")
            if open {
                ActionPair {
                    Button(BillsPage.paidButton(c), action: paid).buttonStyle(OutlineButton()).accessibilityLabel("\(BillsPage.paidButton(c)): \(c.name)")
                } main: {
                    if c.held == nil { Button(BillsPage.payButton(c), action: tap).buttonStyle(MainButton()).accessibilityLabel("\(BillsPage.payButton(c)) \(c.name)") }
                    else { Button("Look at it", action: tap).buttonStyle(MainButton()).accessibilityLabel("Look at the bill of \(c.name)") }
                }
            }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.text)
    }
}

/// "25.00 EUR" with the sum large (owner share for split bills, cash paid for refund-flow bills). `per` is " a month" of a subscription.
struct BigMoney: View {
    let c: BillCase
    var per = ""
    @ScaledMetric(relativeTo: .title) private var large: CGFloat = 32
    @ScaledMetric(relativeTo: .body) private var small: CGFloat = 17
    var body: some View {
        let shownAmount = c.info.isRefundFlow ? c.info.cashPaidShown : (c.info.isSplitShare || c.info.insurerPaysAll) ? c.info.ownerPayable : c.info.amount
        let shownCur = c.info.isRefundFlow ? c.info.cashPaidShownCurrency : (c.info.isSplitShare || c.info.insurerPaysAll) ? c.info.ownerPayableCurrency : c.info.currency
        let sum = Text(BillTotals.shown(shownAmount, "")).font(.system(size: min(large, 48), weight: .heavy)), money = Text((shownCur.isEmpty ? "" : "\u{00A0}\(shownCur)") + per).font(.system(size: min(small, 36), weight: .bold))
        Text("\(sum)\(money)").foregroundStyle(Ink.text).fixedSize(horizontal: false, vertical: true)
    }
}

/// One bill of a list, read as one sentence.
struct BillRow: View {
    let c: BillCase, today: Day, hidden: Bool
    var about = false
    let tap: () -> Void
    var body: some View { Covered(covered: hidden) { row(shut: false) } shut: { row(shut: true) } }
    private func row(shut: Bool) -> some View {
        let showInsurerNote = c.info.isSplitShare || c.info.isRefundFlow || !c.senderAsksRest.isEmpty || !c.reminderFeeFlag.isEmpty
        return MoneyRow(name: c.name, amount: BillsPage.sum(c), line: BillsPage.line(c), lamp: BillsPage.lamp(c), third: about || showInsurerNote ? BillsPage.note(c, today, shut: shut) : c.open ? c.part : "", spoken: BillsPage.spoken(c, today, shut: shut), tap: tap)
    }
}

/// A name with its sum at the end, the state with its lamp, and one more line. At the largest text the sum goes under the name.
struct MoneyRow: View {
    let name: String, amount: String, line: String, lamp: BillCase.Lamp
    var third = ""
    let spoken: String, tap: () -> Void
    var body: some View {
        Button(action: tap) {
            VStack(alignment: .leading, spacing: 3) {
                NameAndSum(name: name, sum: BillWords.glue(amount))
                if !line.isEmpty { LampLine(text: line, lamp: lamp) }
                if !third.isEmpty { Text(third).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
            .multilineTextAlignment(.leading).padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .ignore).accessibilityLabel(spoken).accessibilityAddTraits(.isButton).accessibilityHint("Opens the bill")
    }
}

struct NameAndSum: View {
    let name: String, sum: String
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if type.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 0) {
                Text(name).voice(.strong).fixedSize(horizontal: false, vertical: true)
                if !sum.isEmpty { Text(sum).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Text(name).voice(.strong).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                if !sum.isEmpty { Text(sum).voice(.strong).fixedSize() }
            }
        }
    }
}

/// The words of a state with their lamp before them. One without a lamp has no dot.
struct LampLine: View {
    let text: String, lamp: BillCase.Lamp
    @ScaledMetric(relativeTo: .body) private var dotSize: CGFloat = 10
    private var color: Color? { switch lamp { case .red: Ink.red; case .amber: Ink.amber; case .green: Ink.green; case .blue: Ink.blue; case .off: nil } }
    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            if let color { Lamp(color: color, size: min(dotSize, 18)).firstLine(of: .body) }
            Text(BillWords.days(text)).voice(.body).fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// A row that opens something: what it is, one more line, and the arrow.
struct GoRow: View {
    let title: String
    var line = ""
    let tap: () -> Void
    @ScaledMetric(relativeTo: .caption) private var arrow: CGFloat = 13
    var body: some View {
        Button(action: tap) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(BillWords.days(title)).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    if !line.isEmpty { Text(BillWords.glue(BillWords.days(line))).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.system(size: min(arrow, 24), weight: .bold)).foregroundStyle(Ink.soft).accessibilityHidden(true)
            }
            .padding(.vertical, 6).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine)
    }
}

/// One label with a sum for each currency, one under the other.
private struct Sums: View {
    let label: String, sums: [BillTotals.Money]
    var muted = false
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        if !sums.isEmpty {
            let big = type.isAccessibilitySize, layout = big ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
            layout {
                Text(label).voice(muted ? .small : .body, Ink.soft)
                if !big { Spacer(minLength: 0) }
                VStack(alignment: big ? .leading : .trailing, spacing: 2) { ForEach(Array(sums.enumerated()), id: \.offset) { _, m in Text(BillWords.glue(BillTotals.text(m))).voice(muted ? .small : .strong, muted ? Ink.soft : Ink.text).fixedSize(horizontal: false, vertical: true) } }
            }
            .frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
        }
    }
}

/// The first look through the mailboxes, with how far it is.
private struct LookingBox: View {
    let mail: BillsMail, today: Day
    var body: some View {
        let of = mail.reach.reduce(0) { $0 + $1.of }, judged = mail.reach.reduce(0) { $0 + $1.judged }, part = of == 0 ? 0 : min(1, Double(judged) / Double(of))
        VStack(alignment: .leading, spacing: 6) {
            Text("Looking through your mail").voice(.strong).fixedSize(horizontal: false, vertical: true)
            GeometryReader { g in ZStack(alignment: .leading) { Rectangle().fill(Ink.line); Rectangle().fill(Ink.amber).frame(width: g.size.width * part) } }.frame(height: 6).clipShape(.rect(cornerRadius: 3)).accessibilityHidden(true)
            Text(BillsPage.progress(mail.reach, .current, today)).voice(.body).fixedSize(horizontal: false, vertical: true)
            Text("You can leave this page. It goes on by itself or when you open this page.").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine).padding(14).frame(maxWidth: .infinity, alignment: .leading).card(Ink.amber)
    }
}

extension BillWords {
    /// Keeps a number with its currency and a sum's plus with the number before it, so that a line never breaks inside them.
    nonisolated static func glue(_ s: String) -> String { s.replacingOccurrences(of: " + ", with: "\u{00A0}+ ").replacingOccurrences(of: #"(\d) ([A-Z]{3})\b"#, with: "$1\u{00A0}$2", options: .regularExpression) }
    nonisolated static let missing = "Is a bill missing?", missingNote = "Find its mail, or add the paper"
    /// Keeps a day in one piece: "Mon 28 Dec".
    nonisolated static func days(_ s: String) -> String { s.replacingOccurrences(of: #"\b(Mon|Tue|Wed|Thu|Fri|Sat|Sun) (\d{1,2}) ([A-Z][a-z]{2})\b"#, with: "$1\u{00A0}$2\u{00A0}$3", options: .regularExpression) }
}

// MARK: The pages behind it

/// Your bills for a page behind its first one, worked out anew when the folder or its mailboxes change.
struct BillsHost<Content: View>: View {
    @Query private var found: [Folder]
    @Environment(AppModel.self) private var app
    @State private var read: (view: BillsView, work: BillsWork)?
    let content: (Folder, BillsView, FolderState) -> Content
    init(folder id: UUID, @ViewBuilder content: @escaping (Folder, BillsView, FolderState) -> Content) { _found = Query(filter: #Predicate { $0.id == id }); self.content = content }
    var body: some View {
        Group {
            if let f = found.first, let read { content(f, read.view, read.work.state) } else { Color.clear }
        }
        .task(id: BillsView.stamp(app, found.first)) { if let f = found.first, let w = await BillsWork.of(f, app.store.privates, read?.work) { read = (BillsView.of(app, f, w), w) } }
    }
}

/// A bill that left Your bills from its own page, for the line with Undo on the page under it.
struct BillOut { let folder: UUID, said: String, was: [FolderEntry]; var told: FolderTold? = nil }

struct BillsSubPage: View {
    let place: BillsPlace
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.dismiss) private var dismiss
    @State private var back: Back?
    private struct Back: Identifiable { let id = UUID(), said: String, undo: () -> Void }
    private var today: Day { Day(.now, .current) }

    var body: some View {
        BillsHost(folder: place.folder) { f, view, state in
            switch place.what {
            case .all: page("All bills") { all(f, view) }
            case .old: page("Older bills") { old(f, BillsPage.old(view.cases), view) }
            case .older(let id):
                let t = BillsPage.taken(view.cases, today).first { $0.sub.id == id }
                page(t?.sub.name ?? "Older bills") { if let t { Listed(all: t.older, most: BillsPage.more) { c in BillRow(c: c, today: today, hidden: view.hidden.contains(c.id)) { go(c) } } } }
            case .maybe: MaybePage(folder: f, view: view, state: state)
            case .noBill: NoBillPage(folder: f, view: view, state: state)
            case .sent:
                page("Invoices you sent") {
                    SentRows(folder: f, sent: view.sent, covered: Set(view.medical.keys), open: { id in if let m = state.mails.first(where: { $0.id == id }) { if m.isPaper { ticket = m } else { read(m) } } }) { back = Back(said: $0, undo: $1) }
                }
                .paperOpen($ticket) { read($0) }
            }
        }
        .background(Ink.ground)
        .onAppear { if let o = app.folders.leftBill(place.folder) { back = Back(said: o.said, undo: o.undo) } }
    }
    @State private var ticket: FolderMail?
    private func read(_ m: FolderMail) { router.path.append(.mail(FolderPlace(folder: place.folder, mail: m.id))) }
    private func go(_ c: BillCase) { router.path.append(.bill(BillPlace(folder: place.folder, step: c.id))) }
    private func page(_ title: String, @ViewBuilder _ rows: () -> some View) -> some View {
        VStack(spacing: 0) {
            List { rows() }.listStyle(.plain).scrollContentBackground(.hidden).grounded()
            .passing { if let back { UndoBar(said: back.said, undo: { back.undo(); self.back = nil }, gone: { self.back = nil }) } }
        }
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
        .background(Ink.ground).navigationTitle(title).toolbarTitleDisplayMode(.inline)
    }

    private enum AllRow: Identifiable {
        case series(BillSeries.Series)
        case bill(BillCase)
        var id: String {
            switch self {
            case .series(let s): "s:\(s.key)"
            case .bill(let c): "b:\(c.id)"
            }
        }
    }

    private func allRows(for shelf: BillCategories.Shelf, seriesByBillId: [Int: BillSeries.Series]) -> (rows: [AllRow], subtitle: String) {
        var seen = Set<String>()
        var rows: [AllRow] = []
        var seriesCount = 0
        let pairedOthers = Set(shelf.cases.compactMap { $0.compare?.other })
        for c in shelf.cases {
            if pairedOthers.contains(c.id) && c.compare == nil { continue }
            if let s = seriesByBillId[c.id] {
                if seen.insert(s.key).inserted {
                    rows.append(.series(s))
                    seriesCount += 1
                }
            } else {
                rows.append(.bill(c))
            }
        }
        let subtitle: String
        if shelf.key == .medical {
            subtitle = "Papers locked"
        } else if shelf.key == .taxesFines {
            subtitle = "\(BillsPage.bills(rows.count)) · folded"
        } else if seriesCount > 0 && seriesCount == rows.count {
            subtitle = "\(seriesCount) series"
        } else {
            subtitle = "\(rows.count)"
        }
        return (rows, subtitle)
    }

    @ViewBuilder private func allRow(_ row: AllRow, folder f: Folder, shelf: BillCategories.Shelf, view: BillsView) -> some View {
        switch row {
        case .series(let s):
            let cat = BillCategories.resolve(s.latest, overrides: f.told.merchantCategories)
            let catSource = BillCategories.sourceLabel(for: s.latest, source: cat.source, hidden: view.hidden.contains(s.latest.id))
            let countPart = s.monthCount > 1 ? s.historyLine : BillsPage.bills(s.cases.count)
            let line = s.cadence == .yearly ? "Yearly · \(s.latest.state)" : "\(catSource) · \(countPart)"
            let lamp: BillCase.Lamp = s.largeJumpPercent != nil ? .amber : (s.latest.open && !s.autoPay ? s.latest.lamp : .off)
            let spoken = [s.name, line, s.bigAmount].filter { !$0.isEmpty }.joined(separator: ". ") + "."
            MoneyRow(name: s.name, amount: s.bigAmount, line: line, lamp: lamp, spoken: spoken) {
                router.path.append(.billSeries(BillSeriesPlace(folder: f.id, key: s.key)))
            }
        case .bill(let c):
            let cat = BillCategories.resolve(c, overrides: f.told.merchantCategories)
            let src = shelf.key == .uncategorised ? "Category not sure" : BillCategories.sourceLabel(for: c, source: cat.source, hidden: view.hidden.contains(c.id))
            let compared = c.compare != nil
            let line = compared ? "2 receipts? Check" : "\(src) · \(BillsPage.line(c))"
            let displayName = compared && c.info.named.isEmpty ? BillSections.shortDisplayName(c.name) : c.name
            let spoken = compared && c.info.named.isEmpty
                ? [displayName, BillCases.spokenAmount(c.info), BillsPage.line(c), BillsPage.note(c, today, shut: view.hidden.contains(c.id))].compactMap { $0?.isEmpty == false ? $0 : nil }.joined(separator: ". ") + "."
                : BillsPage.spoken(c, today, shut: view.hidden.contains(c.id))
            let lamp: BillCase.Lamp = compared ? .amber : BillsPage.lamp(c)
            HStack(alignment: .center, spacing: 8) {
                MoneyRow(
                    name: displayName,
                    amount: BillsPage.sum(c),
                    line: line,
                    lamp: lamp,
                    spoken: spoken
                ) { go(c) }
                if shelf.key == .uncategorised, f.state == .kept, !c.medical {
                    Button("Look up") {
                        Task {
                            let res = await app.folders.lookupMerchant(f, bill: c, manual: true)
                            if let hit = res.hit {
                                back = Back(said: "\(c.name): \(hit.shelf.heading) (\(hit.source))", undo: {})
                            } else {
                                back = Back(said: res.offline ? "Offline. Could not look up \(c.name)." : "Still uncategorised.", undo: {})
                            }
                        }
                    }
                    .buttonStyle(OutlineButton())
                    .fixedSize()
                }
            }
        }
    }

    /// Every bill by plain category shelf (`Phone & internet`, `Power & rent`, `Software & cloud`, etc.).
    /// Recurring series render as one row tapping into `BillSeriesPage`.
    /// `Medical` stays locked, `Taxes & fines` starts folded, and `Uncategorised` offers one-tap `Look up`.
    @ViewBuilder private func all(_ f: Folder, _ view: BillsView) -> some View {
        let grouped = BillSeries.group(
            view.cases,
            today: today,
            notRecurring: Set(f.told.notRecurringSeries),
            splitSteps: Set(f.told.splitSeriesBills),
            autoPayOverrides: f.told.autoPaySeries
        )
        let seriesByBillId = Dictionary(uniqueKeysWithValues: grouped.series.flatMap { s in s.cases.map { ($0.id, s) } })
        let shelves = BillCategories.shelves(view.cases, overrides: f.told.merchantCategories)
        let orderLinks = BillBoundary.unpaidOrderLinks(store: app.store)
        ForEach(shelves.filter { !$0.folded || unfolded.contains($0.key.rawValue) }) { s in
            let built = allRows(for: s, seriesByBillId: seriesByBillId)
            BillsHead(s.heading, built.subtitle)
            Listed(all: built.rows, most: s.folded ? BillsPage.more : BillsPage.rows) { row in
                allRow(row, folder: f, shelf: s, view: view)
            }
            if s.key == .oneOff, !orderLinks.isEmpty {
                ForEach(orderLinks) { link in
                    GoRow(title: link.title, line: link.line) { router.path.append(.folder(link.folderId)) }.plainRow()
                }
            }
        }
        if !orderLinks.isEmpty, !shelves.contains(where: { $0.key == .oneOff }) {
            BillsHead("One-off bills", "\(orderLinks.count)")
            ForEach(orderLinks) { link in
                GoRow(title: link.title, line: link.line) { router.path.append(.folder(link.folderId)) }.plainRow()
            }
        }
        let shut = shelves.filter { $0.folded && !unfolded.contains($0.key.rawValue) }
        ForEach(shut) { s in
            let built = allRows(for: s, seriesByBillId: seriesByBillId)
            GoRow(title: s.heading, line: built.subtitle) { unfolded.insert(s.key.rawValue) }.padding(.top, s.id == shut.first?.id ? 18 : 0).plainRow()
        }
    }
    @State private var unfolded = Set<String>()

    @ViewBuilder private func old(_ f: Folder, _ l: [BillCase], _ view: BillsView) -> some View {
        if l.isEmpty {
            Text("Nothing to ask any more.").voice(.body).padding(.top, 12).plainRow().listRowSeparator(.hidden)
        } else {
            Text(BillsPage.oldLine(l, today)).voice(.body).fixedSize(horizontal: false, vertical: true).padding(.vertical, 8).plainRow().listRowSeparator(.visible)
            Listed(all: l, most: BillsPage.more) { c in
                Covered(covered: view.hidden.contains(c.id)) { old(c, shut: false) } shut: { old(c, shut: true) }
            }
            if f.state == .kept, l.count > 1 {
                Button(BillsPage.oldPaid(l.count)) { if let undo = BillsPaid.mark(app, f, l) { back = Back(said: BillsPage.didPay(l.map(\.name)), undo: undo) } }.buttonStyle(OutlineButton()).padding(.vertical, 12).plainRow().listRowSeparator(.hidden)
            }
        }
    }
    private func old(_ c: BillCase, shut: Bool) -> some View {
        MoneyRow(name: c.name, amount: BillsPage.sum(c), line: BillsPage.oldDay(c, today), lamp: .off, third: BillsPage.about(c, today, shut: shut), spoken: BillsPage.spoken(c, today, shut: shut)) { go(c) }
    }
}

// MARK: One bill

/// The page of one bill: what is owed and until when, the best way to pay it, other ways, and its papers. What is taken by itself has nothing to
/// pay and says how to end it. Caboose's own page, so nothing here asks first.
struct BillCasePage: View {
    let place: BillPlace
    @Environment(AppModel.self) private var app
    @Environment(Router.self) private var router
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss
    /// Your health, for the visit of a medical bill.
    @Query(filter: #Predicate<Folder> { $0.kindName == "health" }) private var health: [Folder]
    @State private var ticket: FolderMail?
    @State private var back: Back?
    @State private var more = false
    @State private var privacy = Privacy()
    @State private var moving = false
    @State private var cancelSheet = false
    @State private var addContract = false
    @State private var writing = false
    @State private var copying = false
    @State private var code = false
    @State private var asksPart = false
    @State private var asksCoin = false
    @State private var naming = false
    @State private var pickingCategory = false
    @State private var whoPays = false
    @State private var changingShare = false
    @State private var writingInsurer = false
    @Environment(\.dynamicTypeSize) private var type
    private struct Back: Identifiable { let id = UUID(), said: String, undo: (() -> Void)? }

    private var desk: FolderDesk { app.folders }
    private var today: Day { Day(.now, .current) }
    /// iOS does not say which app opens a UPI link, so its code is shown to be scanned.
    private func ways(_ c: BillCase) -> [BillsPage.Way] { BillsPage.ways(c, codeFirst: true) }

    var body: some View {
        BillsHost(folder: place.folder) { f, view, state in
            let c = BillCases.with(place.step, view.cases)
            ScrollViewReader { reader in
                ScrollView {
                    VStack(alignment: .leading, spacing: 18) {
                        if let c {
                            VStack(alignment: .leading, spacing: 10) {
                                let showWhoPays = c.info.insurerInvolved || c.info.shareStated || c.info.isRefundFlow
                                if type.isAccessibilitySize || !showWhoPays {
                                    VStack(alignment: .leading, spacing: 8) {
                                        Text(c.name).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader).frame(maxWidth: .infinity, alignment: .leading)
                                        if showWhoPays {
                                            WhoPaysPill(label: c.info.isRefundFlow ? "Refund" : "Who pays") { whoPays = true }
                                        }
                                    }
                                } else {
                                    HStack(alignment: .firstTextBaseline, spacing: 10) {
                                        Text(c.name).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader).frame(maxWidth: .infinity, alignment: .leading)
                                        WhoPaysPill(label: c.info.isRefundFlow ? "Refund" : "Who pays") { whoPays = true }
                                    }
                                }
                                Rule(heavy: true)
                            }
                            if naming, f.state == .kept {
                                WordField(title: "Whom is this bill from?", value: BillsPage.nameless(c) ? "" : c.name, said: "The name of the bill", keep: { String($0.prefix(60)) }, ok: { !$0.isBlank || !c.info.named.isEmpty }, close: { naming = false }, show: { reader.scrollTo($0) }) { name(f, c, $0) }
                            } else if BillsPage.nameless(c), f.state == .kept {
                                VStack(alignment: .leading, spacing: 8) {
                                    Text("Nobody could read whom this bill is from.").voice(.body).fixedSize(horizontal: false, vertical: true)
                                    Button("Add the name") { naming = true }.buttonStyle(OutlineButton())
                                }
                            }
                            if BillsPage.asks(c), !changingShare, f.state == .kept {
                                MissingPart(folder: f, bill: c, cases: view.cases, state: state, today: today, covered: Set(view.medical.keys), paper: { ticket = $0 }, mail: { read($0, view) }) { said, undo in back = Back(said: said, undo: undo) } leave: { leave(f, $0, $1) } show: { reader.scrollTo($0) }.id(c.info.missing + [c.info.why])
                            } else { Rows(of: f) { page(f, c, view, state) { reader.scrollTo($0) } } }
                        } else {
                            Text("This bill is no longer in the folder.").voice(.body).fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    .padding(20).frame(maxWidth: .infinity, alignment: .leading)
                }
                .scrollDismissesKeyboard(.interactively)
                .passing { if let back { UndoBar(said: back.said, undo: back.undo.map { undo in { undo(); self.back = nil } }, gone: { self.back = nil }) } }
            }
            .navigationTitle(c?.name ?? "Bill")
            .toolbar {
                // The name stands as the title of the page, as on the folder page, and not twice.
                ToolbarItem(placement: .principal) { Text("").accessibilityHidden(true) }
                ToolbarItem(placement: .topBarTrailing) { if c != nil, f.state == .kept { Button("More for this bill", systemImage: "ellipsis") { more = true }.tint(Ink.text) } }
            }
            .background { Color.clear.choices($more, "More for this bill") { c.map { menu(f, $0, view, state) } ?? [] } }
            .background { Color.clear.choices($moving, "Move to") { c.map { c in BillSections.all.filter { $0.key != c.section }.map { s in Choice(label: s.heading, spoken: "Move the bill to \(s.heading)") { move(f, c, s.key) } } } ?? [] } }
            .background {
                Color.clear.choices($pickingCategory, "Category") {
                    guard let c, !c.medical else { return [] }
                    let mKey = BillSections.merchantKey(c.read)
                    return BillCategories.ShelfKey.selectable.map { shelf in
                        Choice(label: shelf.heading, spoken: "Set category to \(shelf.heading)") {
                            let old = desk.word(f) { $0.setMerchantCategory(f, merchantKey: mKey, category: shelf) }
                            back = Back(said: BillsPage.did(c.name, shelf.heading)) {
                                desk.word(f) { $0.restoreTold(f, old) }
                            }
                        }
                    }
                }
            }
            .asksForLock(privacy)
            .paperOpen($ticket, covered: { view.medical[$0.id] != nil }) { read($0, view) }
            .sheet(isPresented: $cancelSheet) { CancelSubSheet(folder: f, stepId: place.step) { msg in cancelSheet = false; back = Back(said: msg, undo: nil) } }
            .sheet(isPresented: $addContract) { FolderAddSheet(folder: f, initialChoice: .photo) { msg, _ in addContract = false; back = Back(said: msg, undo: nil); desk.look(f.id, asked: true) } }
            .sheetUnderLock(isPresented: $copying) { if let c { BillCopy(bill: BillsPage.details(c.info), warn: BillsPage.warn(c, BillBook(store: app.store))) {} } }
            .sheetUnderLock(isPresented: $code) { if let c, let b = BillsPage.code(c.info) { BillCodeView(bill: b, warn: BillsPage.warn(c, BillBook(store: app.store))) } }
            .sheet(isPresented: $writing) {
                if let c {
                    let step = state.bills.first { $0.0.id == c.id }?.0
                    let mail = step.flatMap { s in state.mails.first { $0.id == s.mail && !$0.isPaper && !$0.own } } ?? state.mails.last { m in !m.isPaper && !m.own && c.papers.contains { $0.mail == m.id } }
                    let earlier = c.earlier, proof = earlier.flatMap(BillMail.paidOf)
                    let day = proof.flatMap { $0.day.isEmpty ? nil : Day($0.day) } ?? (proof?.undated == true ? nil : earlier.map { Day($0.at, state.zone) })
                    BillPaidMailSheet(folder: f, caseName: c.name, initial: BillMail.paidDraft(c, proof: proof, paid: day, replyTo: mail?.sender ?? "", today: today), boxId: mail?.box ?? 0) { msg in
                        writing = false
                        back = Back(said: msg, undo: nil)
                    }
                }
            }
            .sheetUnderLock(isPresented: $whoPays) {
                if let c {
                    let locked = app.hides(view.hidden.contains(c.id))
                    let sourceId = c.info.isRefundFlow ? c.info.refundSourceMail : c.info.shareSourceMail
                    let sourceMail = state.mails.first { $0.id == sourceId }
                    WhoPaysSheet(
                        name: c.name,
                        insurer: Bill.Insurer(from: c.info, senderAsksRest: c.senderAsksRest, reminderFeeFlag: c.reminderFeeFlag),
                        sourceMail: sourceMail,
                        today: today,
                        locked: locked,
                        canEdit: f.state == .kept,
                        onOpenMail: sourceMail.map { m in { look(m, view) } },
                        onChangeAnswer: { changingShare = true }
                    )
                }
            }
            .sheetUnderLock(isPresented: $writingInsurer) {
                if let c {
                    let srcId = c.info.isRefundFlow ? c.info.refundSourceMail : c.info.shareSourceMail
                    let insurerMail = state.mails.first { $0.id == srcId && !$0.isPaper && !$0.own }
                        ?? state.mails.last { m in !m.isPaper && !m.own && c.papers.contains { $0.mail == m.id } }
                    let recipientName = c.info.isRefundFlow && !c.info.refundInsurer.isEmpty ? c.info.refundInsurer : (c.info.insurerName.isEmpty ? c.name : c.info.insurerName)
                    BillPaidMailSheet(
                        folder: f,
                        caseName: recipientName,
                        initial: BillMail.insurerDraft(c, paid: c.paid, replyTo: insurerMail?.sender ?? "", today: today),
                        boxId: insurerMail?.box ?? 0
                    ) { msg in
                        writingInsurer = false
                        back = Back(said: msg, undo: nil)
                    }
                }
            }
        }
        .groundedFlush().toolbarTitleDisplayMode(.inline)
        .task(id: back?.id) { if back != nil, (try? await Task.sleep(for: .seconds(FolderRenameSheet.undoSeconds))) != nil { back = nil } }
    }

    /// The mail page of a medical bill is under the lock, as its papers are.
    private func read(_ m: FolderMail, _ view: BillsView) { router.path.append(.mail(FolderPlace(folder: place.folder, mail: m.id, locked: view.medical[m.id] != nil))) }

    private func menu(_ f: Folder, _ c: BillCase, _ view: BillsView, _ state: FolderState) -> [Choice] {
        // A page of bills has no list of papers, so the word about those of this bill is said here.
        let own = state.papers.filter { view.papers[c.id]?.contains($0.id) == true }, answer = BillVendor.note(c.info, FolderBill.who(c.info.payee))
        return (BillsPage.nameless(c) ? [] : [Choice(label: "Change the name", detail: "Now \(c.name)", icon: "pencil") { naming = true }])
            + [Choice(label: "Move to another section", detail: "Now under \(BillSections.heading(c.section))", icon: "arrow.right.square") { moving = true }]
            + (answer.isEmpty ? [] : [Choice(label: BillVendor.takeBack, detail: answer, icon: "arrow.uturn.backward") { takeBack(f, c) }])
            + (BillCases.word(c, state).map { done in [Choice(label: "Not paid after all", detail: "It goes back to the bills to pay", icon: "arrow.uturn.backward") { unpaid(f, c, done) }] } ?? [])
            + (c.said.isEmpty ? [] : [Choice(label: "Take back the part you paid", detail: "You said \(BillTotals.text(.init(currency: c.info.currency, cents: c.said.reduce(0) { $0 + $1.cents })))", icon: "arrow.uturn.backward") { partBack(f, c) }])
            + [Choice(label: "I sent this invoice", detail: "Somebody else pays it, so it is no bill of yours", icon: "paperplane") { sent(f, c) },
               Choice(label: "Not a bill", detail: "It leaves your bills and the sums", icon: "minus.circle") { notBill(f, c) }]
            + (own.isEmpty ? [] : [privacy.choice(app, on: own.contains { view.medical[$0.id] != nil }, said: { back = Back(said: $0, undo: $1) }) { own.compactMap(app.store.privates.key) }])
    }

    private func takeBack(_ f: Folder, _ c: BillCase) {
        let old = desk.word(f) { $0.takeBack(f, c.id) }
        if !old.isEmpty { back = Back(said: BillsPage.did(c.name, BillVendor.tookBack)) { Task { await desk.act(f) { await $0.undo(f, entries: old) } } } }
    }

    private func coin(_ f: Folder, _ c: BillCase, _ code: String) {
        asksCoin = false
        guard let old = desk.word(f, { $0.fillBill(f, step: c.id, currency: code) }) else { return }
        back = Back(said: BillsPage.did(c.name, "Currency \(code) saved")) { Task { await desk.act(f) { await $0.undo(f, entries: [old]) } } }
    }

    private func name(_ f: Folder, _ c: BillCase, _ typed: String) {
        naming = false
        let old = desk.word(f) { $0.nameBill(f, step: c.id, name: typed) }
        if !old.isEmpty { back = Back(said: BillsPage.did(c.name, BillsPage.renamed(typed))) { Task { await desk.act(f) { await $0.undo(f, entries: old) } } } }
    }
    private func notBill(_ f: Folder, _ c: BillCase) {
        leave(f, desk.word(f) { $0.notBill(f, step: c.id) }, BillsPage.did(c.name, "Not a bill. It is under Read, but no bill"))
    }
    /// The bill is none any more, so its page closes, and the page of bills under it says what was done, with the way back. From anywhere else Your bills comes in its place.
    private func leave(_ f: Folder, _ old: [FolderEntry], _ said: String) {
        guard !old.isEmpty else { return }
        desk.billOut = BillOut(folder: f.id, said: said, was: old)
        guard router.path.last == .bill(place) else { dismiss(); return }
        var path = Array(router.path.dropLast())
        switch path.last {
        case .folder(f.id): break
        case .bills(let p) where p.folder == f.id && p.listsBills: break
        case .bills(let p) where p.folder == f.id && path.dropLast().last == .folder(f.id): path.removeLast()
        default: path.append(.folder(f.id))
        }
        router.path = path
    }

    private func sent(_ f: Folder, _ c: BillCase) {
        Task {
            let old = await desk.act(f) { await $0.sentBill(f, c.id, sent: true) }
            leave(f, old, BillsPage.did(c.name, BillVendor.receipt("Kept under Invoices you sent", desk.work.others(f, c.id), FolderBill.who(c.info.payee))))
        }
    }

    @ViewBuilder private func page(_ f: Folder, _ c: BillCase, _ view: BillsView, _ state: FolderState, show: @escaping (String) -> Void) -> some View {
        let open = f.state == .kept, debit = c.info.paper == BillPaper.debit, locked = app.hides(view.hidden.contains(c.id)), about = BillsPage.about(c, today, shut: locked)
        let mcKey = BillSeries.merchantCurrencyKey(c.read, currency: c.info.currency)
        let autoPayOverride = f.told.autoPaySeries[mcKey]
        let isAutoPay = autoPayOverride ?? debit
        let mailText = state.mails.first { $0.id == c.current?.mail }?.text ?? ""
        let proof = BillCategories.proofLine(for: c, autoPay: isAutoPay, failedDebit: BillCategories.isFailedDebit(mailText), today: today)
        let cat = BillCategories.resolve(c, overrides: f.told.merchantCategories)
        VStack(alignment: .leading, spacing: 6) {
            if c.info.isSplitShare && !c.info.ownerShare.isEmpty {
                Text("Your part").voice(.small, Ink.soft)
            } else if c.info.unstatedShare || c.info.shareCurrencyMismatch {
                Text("Whole bill").voice(.small, Ink.soft)
            } else if c.info.isRefundFlow {
                Text("Cash paid").voice(.small, Ink.soft)
            }
            if !c.info.amount.isEmpty || c.info.isSplitShare || c.info.insurerPaysAll { BigMoney(c: c, per: !debit ? "" : c.info.sub.billing == BillSubs.month ? " a month" : c.info.sub.billing == BillSubs.year ? " a year" : "") }
            if c.info.isSplitShare {
                Text(BillWords.glue(BillsPage.splitLine(c.info))).voice(.body).fixedSize(horizontal: false, vertical: true)
                if let shareCents = BillTotals.cents(c.info.ownerShare), let restCents = BillTotals.cents(c.info.insurerRest) {
                    InsurerSplitBar(
                        leadCents: shareCents,
                        restCents: restCents,
                        leadLabel: "You: \(BillTotals.shown(c.info.ownerShare, c.info.ownerPayableCurrency))",
                        restLabel: "Insurer: \(BillTotals.shown(c.info.insurerRest, c.info.currency)) (not your debt)"
                    )
                }
            }
            if !c.partly.isEmpty { Text(BillWords.glue(c.partly)).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            if !about.isEmpty { Text(about).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if !c.info.isRefundFlow {
                let stateLine = (!c.senderAsksRest.isEmpty || c.info.insurerPaysAll || c.info.isSplitShare && !c.open || c.info.unstatedShare || c.info.shareCurrencyMismatch)
                    ? c.state
                    : debit && autoPayOverride != false ? c.paid.map { "\($0 < today ? "Taken" : "Will be taken") from your account on \(FolderBill.day($0, today))" } ?? "Taken from your account" : proof.text
                let stateLamp = (!c.senderAsksRest.isEmpty || c.info.insurerPaysAll || c.info.isSplitShare && !c.open || c.info.unstatedShare || c.info.shareCurrencyMismatch)
                    ? c.lamp
                    : proof.lamp
                LampLine(text: stateLine, lamp: stateLamp)
                if !c.open, c.info.isSplitShare, c.senderAsksRest.isEmpty, c.info.hasInsurerRest {
                    Text("Insurer rest: \(BillWords.glue(BillTotals.shown(c.info.insurerRest, c.info.currency))) (not your debt)")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            if !c.medical {
                HStack(spacing: 8) {
                    Text("\(cat.shelf.heading) · \(BillCategories.sourceLabel(for: c, source: cat.source, hidden: locked))")
                        .voice(.small, Ink.soft)
                        .fixedSize(horizontal: false, vertical: true)
                    if open {
                        Button("Change") { pickingCategory = true }.buttonStyle(.plain).voice(.small, Ink.text).underline()
                        if cat.shelf == .uncategorised {
                            Button("Look up") {
                                Task {
                                    let res = await desk.lookupMerchant(f, bill: c, manual: true)
                                    if let hit = res.hit {
                                        back = Back(said: "\(c.name): \(hit.shelf.heading) (\(hit.source))", undo: nil)
                                    } else {
                                        back = Back(said: res.offline ? "Offline. Could not look up \(c.name)." : "Still uncategorised.", undo: nil)
                                    }
                                }
                            }
                            .buttonStyle(.plain).voice(.small, Ink.text).underline()
                        }
                    }
                }
            }
            ForEach([BillsPage.named(c.info), BillsPage.parts(c), BillsPage.typed(c.info), BillVendor.line(c.info, FolderBill.who(c.info.payee)), c.info.counted ? "The day is counted from the date of the bill." : "", c.sums, c.paidTo.isEmpty ? "" : "Paid to \(c.paidTo)",
                     c.how == BillSections.unsure ? "Section not sure: \(BillSections.heading(c.section)). Move it if it is wrong." : ""].filter { !$0.isEmpty }, id: \.self) { Text(BillWords.glue($0)).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
        }
        if c.info.isRefundFlow {
            RefundStatusCard(
                bill: c,
                today: today,
                locked: locked,
                open: open,
                onGotRefund: { gotRefund(f, c) },
                onWriteInsurer: { writingInsurer = true }
            )
        }
        if open && (c.info.unstatedShare || c.info.shareCurrencyMismatch || changingShare) && !c.info.isRefundFlow {
            UnstatedSharePrompt(
                bill: c,
                correcting: changingShare && !c.info.unstatedShare && !c.info.shareCurrencyMismatch,
                show: show,
                onSave: { choice in saveShare(f, c, choice) },
                onCancel: changingShare ? { changingShare = false } : nil
            )
        }
        let hasMainAction = open && !changingShare && (
            (c.info.isRefundFlow && c.info.isRefundWaiting) ||
            !c.again.isEmpty ||
            (c.unknown && c.question == nil) ||
            (c.open && !c.info.unstatedShare && !c.info.shareCurrencyMismatch && c.question == nil && !ways(c).isEmpty)
        )
        if !changingShare, !c.senderAsksRest.isEmpty || !c.reminderFeeFlag.isEmpty {
            InsurerRestReminderCard(
                bill: c,
                open: open,
                primaryWrite: !hasMainAction,
                onCheckReminder: {
                    let targetStep = c.reminderStep == 0 ? c.id : c.reminderStep
                    if let p = c.papers.first(where: { $0.step == targetStep }) ?? c.papers.last,
                       let m = state.mails.first(where: { $0.id == p.mail }) {
                        look(m, view)
                    }
                },
                onWriteInsurer: { writingInsurer = true }
            )
        }
        let asked = c.question
        if open, asked == nil, !BillSide.asks(c.info), !BillsPage.doubted(c.info), c.held == nil, !c.info.unstatedShare, !c.info.shareCurrencyMismatch, !c.info.insurerPaysAll, !c.info.isRefundFlow, !changingShare {
            statusPanel(f, c, state: state, mcKey: mcKey, isAutoPay: isAutoPay)
        }
        if open, c.info.currency.isEmpty, BillTotals.cents(c.info.amount) != nil {
            if asksCoin { WordField(title: "Which currency is it?", said: "The currency, three letters", keep: { String($0.filter(\.isLetter).prefix(3)).uppercased() }, ok: { $0.count == 3 }, close: { asksCoin = false }, show: show) { coin(f, c, $0) } }
            else { Button("Add the currency") { asksCoin = true }.buttonStyle(OutlineButton()) }
        }
        if debit { Text("Nothing to do").voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader) }
        if c.open, !BillsPage.noPay(c.info).isEmpty { Text(BillsPage.noPay(c.info)).voice(.strong).fixedSize(horizontal: false, vertical: true) }
        // A card in a chat waits for this answer, so it can be given in a closed folder too.
        if let asked {
            let under = [asked.here.mail, asked.there.mail].filter { view.medical[$0] != nil }
            let locked = app.hides(!under.isEmpty) ? Set(under) : []
            CompareView(
                cmp: asked,
                why: BillCases.why(asked, under: locked),
                today: today,
                mailOf: { id in state.mails.first { $0.id == id } },
                locked: locked,
                openPaper: { id in if let m = state.mails.first(where: { $0.id == id }) { look(m, view) } }
            ) { join(f, c, $0) }
        }
        if open, !c.waits.isEmpty { LampLine(text: c.waits, lamp: .amber) }
        if !c.newAccount.isEmpty { LampLine(text: c.newAccount, lamp: .amber) }
        if !c.again.isEmpty {
            VStack(alignment: .leading, spacing: 10) {
                Text(c.again).voice(.body).fixedSize(horizontal: false, vertical: true)
                if open {
                    ActionPair {
                        if let prior = c.earlier { Button("Not paid after all") { unpaid(f, c, prior) }.buttonStyle(OutlineButton()) }
                    } main: { Button("I paid, write to them") { writing = true }.buttonStyle(MainButton()) }
                }
            }
        }
        if open, c.unknown {
            // Nobody knows whether it is paid, so that is the question, and how to pay it comes after the answer.
            VStack(spacing: 8) {
                // While two papers are compared, that question is the main one.
                if asked != nil { Button("I paid it") { paid(f, c) }.buttonStyle(OutlineButton()) } else { Button("I paid it") { paid(f, c) }.buttonStyle(MainButton()) }
                Button("Not paid yet") { owed(f, c) }.buttonStyle(OutlineButton())
            }
        } else if open, c.open, !c.info.unstatedShare, !c.info.shareCurrencyMismatch, !changingShare {
            let main = ways(c).first
            VStack(alignment: .leading, spacing: 8) {
                // While two papers are compared or a sender asks again, that question is the main one.
                if let main {
                    let payLabel = main == .bank ? BillsPage.payButton(c) : name(main)
                    if asked != nil || !c.again.isEmpty { Button(payLabel) { go(main, f, c, view, state) }.buttonStyle(OutlineButton()) } else { Button(payLabel) { go(main, f, c, view, state) }.buttonStyle(MainButton()) }
                }
                if asksPart { PartField(bill: c, close: { asksPart = false }, show: show) { part(f, c, $0) } }
                else if c.info.isSplitShare {
                    Button(BillsPage.paidButton(c)) { paid(f, c) }.buttonStyle(OutlineButton())
                }
                else if BillTotals.cents(c.info.amount) == nil { Button("I paid it") { paid(f, c) }.buttonStyle(OutlineButton()) }
                else { ActionPair { Button("I paid it") { paid(f, c) }.buttonStyle(OutlineButton()) } main: { Button("I paid a part") { asksPart = true }.buttonStyle(OutlineButton()) } }
                if let hint = main.flatMap({ hint($0, c) }) { Text(hint).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) }
            }
        }
        if !locked, let visit = BillVisit.line(c.info, today) { Text(visit).voice(.body).fixedSize(horizontal: false, vertical: true) }
        // The visit is in Your health already: this links to it and holds no copy.
        if c.section == "medical", let h = health.first(where: { $0.state != .removed }),
           BillVisit.inHealth(c.info.treated, FolderPapers.counted(h.mails, h.entries).filter { !$0.gone && $0.kind == .appointment }.map { (id: Int64($0.id), value: $0.value) }) != nil {
            Panel { GoRow(title: "See the visit in Your health") { router.path.append(.folder(h.id)) }.inPanel() }
        }
        let others = c.unknown ? [] : Array(ways(c).dropFirst())
        if open, !changingShare, !others.isEmpty {
            Titled("Other ways") {
                ForEach(Array(others.enumerated()), id: \.element) { i, w in
                    if i > 0 { Rule() }
                    GoRow(title: w == .page ? "Pay on their page" : name(w), line: w == .page ? hostLine(c) : w == .code ? "To scan it with another phone" : w == .copy ? "Account, reference, amount" : "") { go(w, f, c, view, state) }.inPanel()
                }
            }
        }
        if open, c.open, !c.unknown, ways(c).first == .page, !c.info.reference.isEmpty {
            Titled("Their page may ask for") {
                VStack(alignment: .leading, spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) { Text(c.info.reference).voice(.strong).textSelection(.enabled).fixedSize(horizontal: false, vertical: true); Text("Reference").voice(.small, Ink.soft) }.accessibilityElement(children: .combine)
                    BillCopyButton(title: "Reference", value: c.info.reference, outline: true)
                }
                .padding(14).frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        let taken = BillsPage.taken(view.cases, today).first { $0.sub.id == c.id }
        if open, let sub = taken?.sub ?? (c.section == BillSections.subscriptions ? BillSubs.sub(c, today) : nil) { ending(c, view, sub, debit) }
        papers(c, view, taken, state)
    }

    private func statusPanel(_ f: Folder, _ c: BillCase, state: FolderState, mcKey: String, isAutoPay: Bool) -> some View {
        Titled("Status") {
            Toggle(isOn: Binding(
                get: { isAutoPay },
                set: { on in
                    let old = desk.word(f) { $0.setAutoPaySeries(f, key: mcKey, on: on) }
                    back = Back(said: BillsPage.did(c.name, on ? "Auto-pay on" : "Pay by hand")) {
                        desk.word(f) { $0.restoreTold(f, old) }
                    }
                }
            )) {
                Text("This is auto-pay").voice(.body)
            }
            .inPanel()
            if !c.open, let done = BillCases.word(c, state) {
                Rule()
                GoRow(title: "Mark unpaid") { unpaid(f, c, done) }.inPanel()
            }
        }
    }

    // MARK: Paying

    private func name(_ w: BillsPage.Way) -> String {
        switch w { case .upi: "Pay with a UPI app"; case .bank: "Open in my bank app"; case .page: "Open their payment page"; case .code: "Show the code"; case .copy: "Copy details"; case .paper: "Open the paper" }
    }
    private func hostLine(_ c: BillCase) -> String { "\(BillsPage.host(c.info.link)), where the mail came from" }
    private func hint(_ w: BillsPage.Way, _ c: BillCase) -> String? {
        switch w {
        case .upi, .copy: nil
        case .bank: "Caboose shows you the payment first. You confirm it in your bank app."
        case .page: "\(hostLine(c))."
        case .code: "Scan it with the app that pays, from another phone."
        case .paper: BillsPage.nameless(c) ? "See on the paper who gets the money before you pay." : c.noAccount.isEmpty ? "No way to pay could be read. The paper says how." : c.noAccount
        }
    }
    private func go(_ w: BillsPage.Way, _ f: Folder, _ c: BillCase, _ view: BillsView, _ state: FolderState) {
        switch w {
        case .upi, .code: code = true
        case .bank: pay(f, c, view, state.mails.first { $0.id == c.current?.mail && $0.isPaper }, state.mails.first { $0.id == c.current?.mail })
        case .page: if let u = URL(string: c.info.link) { openURL(u) }
        case .copy: copying = true
        case .paper: if let m = state.mails.first(where: { $0.id == c.current?.mail }) { look(m, view) }
        }
    }
    /// The bill card of Pay a bill, read again from the paper of the bill, in a new chat.
    private func pay(_ f: Folder, _ c: BillCase, _ view: BillsView, _ paper: FolderMail?, _ mail: FolderMail?) {
        let chat = ChatModel(app), file = paper?.file, data = file.flatMap { try? Data(contentsOf: FolderFiles.url(app.store, $0)) }
        router.open(chat)
        chat.payFrom(data, kind: file?.kind ?? "", words: (paper ?? mail)?.text ?? "", said: BillsPage.said(c, f.id), medical: c.medical && paper.map { view.medical[$0.id] != nil } == true)
    }

    // MARK: Its papers and its end

    private func look(_ m: FolderMail, _ view: BillsView) { if m.isPaper { ticket = m } else { read(m, view) } }

    @ViewBuilder private func papers(_ c: BillCase, _ view: BillsView, _ taken: BillsPage.Taken?, _ state: FolderState) -> some View {
        let receipt: FolderMail? = c.paidProof.flatMap { p in p.how == BillMail.howMail && p.mail > 0 && !c.papers.contains { $0.mail == p.mail } ? state.mails.first { $0.id == p.mail } : nil }
        let mine = c.papers.reversed().compactMap { p in state.mails.first { $0.id == p.mail }.map { (paper: p, mail: $0) } }, older = taken?.older.count ?? 0
        // The rows of a bill stay open; a private paper of it, or one of a medical bill, opens only after the lock.
        let ids = [receipt?.id].compactMap(\.self) + mine.map(\.mail.id), covered = Set(view.medical.keys)
        if !ids.isEmpty || older > 0 {
            Titled("Papers") {
                Covered(covered: !covered.isDisjoint(with: ids)) { rows(c, view, receipt, mine, PaperLock.page(ids, covered, shut: false)) } shut: { rows(c, view, receipt, mine, PaperLock.page(ids, covered, shut: true)) }
                if older > 0 {
                    if !ids.isEmpty { Rule() }
                    GoRow(title: older == 1 ? "1 older bill" : "\(older) older bills") { router.path.append(.bills(BillsPlace(folder: place.folder, what: .older(c.id)))) }.inPanel()
                }
            }
        }
    }
    @ViewBuilder private func rows(_ c: BillCase, _ view: BillsView, _ receipt: FolderMail?, _ mine: [(paper: CasePaper, mail: FolderMail)], _ page: PaperLock.Page) -> some View {
        if page.unlock { UnlockRow(title: "Unlock to open the papers") } else {
            if let m = receipt { GoRow(title: "Payment confirmation" + (c.paid.map { " of \(FolderBill.day($0, today))" } ?? ""), line: page.shut.contains(m.id) ? PrivacyWords.private : BillMail.stepMailSource(m)) { look(m, view) }.inPanel() }
            ForEach(Array(mine.enumerated()), id: \.element.paper.step) { i, x in
                if i > 0 || receipt != nil { Rule() }
                PaperRow(title: BillsPage.paperTitle(x.paper, mail: !x.mail.isPaper, today), mail: x.mail, shut: page.shut.contains(x.mail.id)) { look(x.mail, view) }
            }
        }
    }

    /// How a subscription ends, in the words of its papers, and the letter that ends it. A bill of power or rent that names no contract is only a bill.
    @ViewBuilder private func ending(_ c: BillCase, _ view: BillsView, _ sub: BillSubs.Sub, _ debit: Bool) -> some View {
        let clauses = [sub.sub.term, sub.sub.notice, sub.sub.renewal, sub.sub.cancelBy]
        if debit || !clauses.allSatisfy(\.value.isEmpty) || !sub.cancelUrl.isEmpty {
            Titled("How to end it") {
                VStack(alignment: .leading, spacing: 4) {
                    Text(BillWords.days(sub.howToEnd)).voice(.body).fixedSize(horizontal: false, vertical: true)
                    if !sub.ends.isEmpty { Text(BillWords.days(sub.ends)).voice(.body).fixedSize(horizontal: false, vertical: true) }
                    // The sentences go with the lock of the papers that they are out of. What they say stays.
                    Covered(covered: !PaperLock.page(c.papers.map(\.mail), Set(view.medical.keys), shut: true).words) { ForEach(clauses.map(\.quote).filter { !$0.isEmpty }.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }, id: \.self) { Text("\"\($0)\"").voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true) } } shut: { EmptyView() }
                }
                .accessibilityElement(children: .combine).padding(14).frame(maxWidth: .infinity, alignment: .leading)
                Rule()
                GoRow(title: "Write to cancel") { if sub.cancelUrl.isEmpty { cancelSheet = true } else { openCancelPage(sub.cancelUrl) } }.accessibilityLabel("Write to cancel \(sub.name)").inPanel()
                if sub.end == "End date not known" { Rule(); GoRow(title: "Add the contract", line: "Then Caboose can say until when to cancel") { addContract = true }.inPanel() }
            }
        }
    }

    // MARK: What the person says of it

    private func paid(_ f: Folder, _ c: BillCase) { if let undo = BillsPaid.mark(app, f, [c]) { back = Back(said: BillsPage.didPay([c.name]), undo: undo) } }
    private func saveShare(_ f: Folder, _ c: BillCase, _ choice: FolderWork.ShareChoice) {
        changingShare = false
        let old = desk.word(f) { $0.answerShare(f, step: c.id, choice: choice) }
        guard !old.isEmpty else { return }
        let msg: String = switch choice {
        case .all: "All of it saved"
        case .nothing: "Insurer pays saved"
        case .part(let s): "Your part \(BillTotals.shown(BillMail.typedAmount(s) ?? s, c.info.currency)) saved"
        }
        back = Back(said: BillsPage.did(c.name, msg)) { undo(f, old) }
    }
    private func gotRefund(_ f: Folder, _ c: BillCase) {
        let old = desk.word(f) { $0.markRefundReceived(f, step: c.id) }
        if !old.isEmpty { back = Back(said: BillsPage.did(c.name, "Refund received")) { undo(f, old) } }
    }
    /// The whole of what is left is no part, so that marks the bill paid.
    private func part(_ f: Folder, _ c: BillCase, _ amount: String) {
        asksPart = false
        if BillTotals.cents(amount) == BillTotals.cents(c.info.amount) { paid(f, c) }
        else if let old = desk.word(f, { $0.partBill(f, step: c.id, amount: amount) }) { back = Back(said: BillsPage.did(c.name, "\(BillTotals.shown(amount, c.info.currency)) marked paid")) { undo(f, [old]) } }
    }
    private func partBack(_ f: Folder, _ c: BillCase) {
        let old = desk.word(f) { $0.partBack(f, step: c.id) }
        if !old.isEmpty { back = Back(said: BillsPage.did(c.name, "Payment taken back")) { undo(f, old) } }
    }
    private func owed(_ f: Folder, _ c: BillCase) {
        if let old = desk.word(f, { $0.notPaidYet(f, step: c.id) }) { back = Back(said: BillsPage.did(c.name, "Marked not paid yet")) { undo(f, [old]) } }
    }
    private func undo(_ f: Folder, _ old: [FolderEntry]) { Task { await desk.act(f) { await $0.undo(f, entries: old) } } }
    private func move(_ f: Folder, _ c: BillCase, _ section: String) {
        let old = desk.word(f, { $0.moveBill(f, step: c.id, to: section) })
        if !old.isEmpty { back = Back(said: BillsPage.did(c.name, "Moved to \(BillSections.heading(section))")) { undo(f, old) } }
    }
    private func join(_ f: Folder, _ c: BillCase, _ same: Bool) {
        let asked = c.question
        let old = desk.word(f, { $0.joinBill(f, step: asked?.step ?? c.id, same: same, other: asked?.there.step ?? 0) })
        if !old.isEmpty { back = Back(said: BillsPage.did(c.name, same ? "Joined to the bill" : "Kept apart")) { undo(f, old) } }
    }
    private func unpaid(_ f: Folder, _ c: BillCase, _ done: FolderEntry) {
        Task {
            let old = await desk.act(f) { await $0.unpaid(f, c, done) }
            if !old.isEmpty { back = Back(said: BillsPage.did(c.name, "Marked unpaid")) { undo(f, old) } }
        }
    }

    /// A sum, an amount and its currency stay on one line each. At display time only.
    nonisolated static func keep(_ s: String) -> String { BillWords.glue(s) }
}

extension View {
    /// A row inside a panel, at its margins.
    func inPanel() -> some View { padding(.horizontal, 14).padding(.vertical, 6) }
}
struct Panel<Content: View>: View {
    @ViewBuilder let content: Content
    var body: some View { VStack(alignment: .leading, spacing: 0) { content }.frame(maxWidth: .infinity, alignment: .leading).card() }
}
/// A heading over a panel.
struct Titled<Content: View>: View {
    let title: String
    let content: Content
    init(_ title: String, @ViewBuilder _ content: () -> Content) { self.title = title; self.content = content() }
    var body: some View { VStack(alignment: .leading, spacing: 8) { Stencil(title).accessibilityAddTraits(.isHeader); Panel { content } } }
}

/// Stands in the place of papers of a bill that are under the lock, and opens the lock.
struct UnlockRow: View {
    let title: String
    @Environment(AppModel.self) private var app
    var body: some View {
        Button { app.unlocked(true) {} } label: {
            HStack(spacing: 12) {
                Image(systemName: "lock.fill").font(.title3).foregroundStyle(Ink.text).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).voice(.strong).fixedSize(horizontal: false, vertical: true)
                    Text(PrivacyWords.private).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
                }
                .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(minHeight: 44).contentShape(.rect)
        }
        .buttonStyle(.plain).accessibilityElement(children: .combine).accessibilityHint("Asks for your screen lock").inPanel()
    }
}

/// What a paper is: "PDF, 2 pages, and the mail it came with". The pages are counted from the file.
private struct PaperRow: View {
    let title: String, mail: FolderMail
    /// It is under the lock now.
    let shut: Bool
    let tap: () -> Void
    @Environment(AppModel.self) private var app
    @State private var pages: Int?
    var body: some View {
        GoRow(title: title, line: shut ? PrivacyWords.private : mail.isPaper ? BillsPage.paperLine(pdf: mail.file?.kind == PaperFile.pdf && mail.paper != .camera, pages: pages, scanned: mail.paper == .camera, withMail: mail.part != nil) : BillsPage.inMail, tap: tap)
            .accessibilityHint(mail.isPaper ? "Opens its paper" : "Opens its mail").inPanel()
            .task { if let file = mail.file, file.kind == PaperFile.pdf { pages = PDFDocument(url: FolderFiles.url(app.store, file))?.pageCount } }
    }
}

/// Asks for one thing that the paper did not say, right where it is missing. `keep` is what may be typed and `ok` whether it can be saved.
private struct WordField: View {
    let title: String
    var value = ""
    let said: String, keep: (String) -> String, ok: (String) -> Bool, close: () -> Void
    /// Scrolls the page to its part of that name.
    let show: (String) -> Void
    let save: (String) -> Void
    @State private var text = ""
    @FocusState private var typing: Bool
    private static let actions = "word actions"
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 8) {
                Text(title).voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                TextField("", text: $text).voice(.title).autocorrectionDisabled().focused($typing).accessibilityLabel(said).padding(14).frame(minHeight: 56).card(Ink.text)
                    .submitLabel(.done).onSubmit { if ok(text) { done() } }
                    .onChange(of: text) { let kept = keep(text); if kept != text { text = kept } }
            }
            .padding(.bottom, 4)
            ActionPair { Button("Cancel", action: close).buttonStyle(OutlineButton()) } main: { Button("Save", action: done).buttonStyle(MainButton()).disabled(!ok(text)) }
                .padding(.bottom, 8).id(Self.actions)
        }
        .onAppear { text = value }.task { typing = true }
        // iOS brings the line that is typed over the keys, and what is under it stays behind them.
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in if typing { withAnimation { show(Self.actions) } } }
    }
    private func done() { typing = false; save(text.trimmingCharacters(in: .whitespaces)) }
}

/// Asks how much of the bill was paid, right where the person says that it was.
private struct PartField: View {
    let bill: BillCase, close: () -> Void
    /// Scrolls the page to its part of that name.
    let show: (String) -> Void
    let save: (String) -> Void
    @Environment(\.dynamicTypeSize) private var type
    @State private var sum = ""
    @FocusState private var typing: Bool
    private static let field = "part", actions = "part actions"
    private var amount: String? { BillMail.typedAmount(sum).flatMap { (BillTotals.cents($0) ?? 0) > 0 ? $0 : nil } }
    private var more: Bool { amount.map { !BillsPage.part(bill, $0) && BillTotals.cents($0) != BillTotals.cents(bill.info.amount) } ?? false }
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("How much did you pay?").voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 8) {
                SumField(sum: $sum, said: "The part you paid", typing: $typing) { Text(bill.info.currency).voice(.title).fixedSize() }
                if more { Text("That is more than the \(BillWords.glue(bill.amount)) that is left.").voice(.body).fixedSize(horizontal: false, vertical: true) }
            }
            .padding(.bottom, 4).id(Self.field)
            ActionPair { Button("Cancel", action: close).buttonStyle(OutlineButton()) } main: { Button("Save", action: keep).buttonStyle(MainButton()).disabled(amount == nil || more) }
                .padding(.bottom, 8).id(Self.actions)
                // At the largest text the button is under the keys, so one stands on them.
                .toolbar { if type.isAccessibilitySize { ToolbarItemGroup(placement: .keyboard) { Spacer(); Button("Save", action: keep).font(.title2.weight(.semibold)).disabled(amount == nil || more) } } }
        }
        .padding(.vertical, 8).task { typing = true }
        // iOS brings the line that is typed over the keys, and what is under it stays behind them.
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidShowNotification)) { _ in reveal() }
        .onChange(of: more) { reveal() }
    }
    private func reveal() { if typing { withAnimation { show(type.isAccessibilitySize ? Self.field : Self.actions) } } }
    private func keep() { typing = false; if let amount { save(amount) } }
}

/// Two papers side by side, and the question whether they are one bill. At the largest text they stand one above the other.
private struct CompareView: View {
    let cmp: Compare, why: String, today: Day
    var mailOf: (Int) -> FolderMail? = { _ in nil }
    var locked: Set<Int> = []
    var openPaper: ((Int) -> Void)? = nil
    let answer: (Bool) -> Void
    @Environment(\.dynamicTypeSize) private var type
    private var isPaidTwice: Bool { cmp.rule == BillJoin.paidTwice }

    var body: some View {
        if isPaidTwice {
            duplicateBody
        } else {
            standardBody
        }
    }

    private var standardBody: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Is this the same bill?").voice(.strong).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            if !why.isEmpty { Text(BillWords.glue(why)).voice(.body).fixedSize(horizontal: false, vertical: true) }
            let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
            layout { side("Earlier", cmp.there, cmp.thereInto); side("This paper", cmp.here, cmp.hereInto) }
            ActionPair {
                Button("Not the same") { answer(false) }.buttonStyle(OutlineButton()).accessibilityLabel("These papers are not the same bill")
            } main: {
                // With another account no answer is the likely one, so none stands out.
                if cmp.accounts { Button("Same bill") { answer(true) }.buttonStyle(OutlineButton()).accessibilityLabel("These papers are the same bill") }
                else { Button("Same bill") { answer(true) }.buttonStyle(MainButton()).accessibilityLabel("These papers are the same bill") }
            }
        }
    }

    private var duplicateBody: some View {
        let dayText = cmp.here.info.paid.isEmpty ? "" : (Day(cmp.here.info.paid).map { BillCases.short($0, today) } ?? cmp.here.info.paid)
        let amountText = BillWords.glue(BillTotals.shown(cmp.here.info.amount, cmp.here.info.currency))
        return VStack(alignment: .leading, spacing: 12) {
            Text("Have a look · 2 receipts").voice(.small, Ink.soft)
            Text("Are these the same payment?").voice(.title).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
            Text("Both came\(dayText.isEmpty ? "" : " on \(dayText)") for \(amountText), with no shared invoice number. Until you answer, this month counts them once.").voice(.body).fixedSize(horizontal: false, vertical: true)
            let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(alignment: .top, spacing: 12))
            layout { receiptSide("Receipt A", cmp.there, flagged: false); receiptSide("Receipt B · Compare", cmp.here, flagged: true) }
            if !why.isEmpty {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Why Caboose paused").voice(.small, Ink.soft)
                    Text(BillWords.glue(why)).voice(.body).fixedSize(horizontal: false, vertical: true)
                }
            }
            if let openPaper, locked.isDisjoint(with: [cmp.there.mail, cmp.here.mail]) {
                VStack(spacing: 8) {
                    if cmp.there.mail > 0 { Button("Open Receipt A (\(sourceKind(cmp.there.mail)))") { openPaper(cmp.there.mail) }.buttonStyle(OutlineButton()) }
                    if cmp.here.mail > 0 { Button("Open Receipt B (\(sourceKind(cmp.here.mail)))") { openPaper(cmp.here.mail) }.buttonStyle(OutlineButton()) }
                }
            }
            ActionPair {
                Button("Two separate payments") { answer(false) }.buttonStyle(OutlineButton()).accessibilityLabel("Keep as two separate payments")
            } main: {
                Button("Same payment (keep once)") { answer(true) }.buttonStyle(MainButton()).accessibilityLabel("Same payment, keep once")
            }
        }
    }

    private func sourceKind(_ mailId: Int) -> String {
        guard let m = mailOf(mailId) else { return "source" }
        return m.isPaper ? "PDF" : "mail"
    }

    private func receiptSide(_ title: String, _ p: CasePaper, flagged: Bool) -> some View {
        let name = FolderBill.who(p.info.creditor.isEmpty ? p.info.payee : p.info.creditor)
        let amount = BillTotals.shown(p.info.amount, p.info.currency)
        let paidDay = p.info.paid.isEmpty ? "" : (Day(p.info.paid).map { BillCases.short($0, today) } ?? p.info.paid)
        let method = p.info.paymentMethod.isEmpty ? "No card shown" : p.info.paymentMethod
        let src = sourceKind(p.mail)
        let sourceLabel = src == "PDF" ? (p.info.number.isEmpty ? "PDF" : "PDF #\(p.info.number)") : (p.info.number.isEmpty ? "Mail body" : "Mail #\(p.info.number)")
        return VStack(alignment: .leading, spacing: 5) {
            Text(title).voice(.small, flagged ? Ink.amberText : Ink.soft)
            if !name.isEmpty { Text(name).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            if !amount.isEmpty { Text(BillWords.glue(amount)).voice(.strong).fixedSize(horizontal: false, vertical: true) }
            if !paidDay.isEmpty { Text("Paid \(paidDay)").voice(.body).fixedSize(horizontal: false, vertical: true) }
            Text(method).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
            Text(sourceLabel).voice(.small, Ink.soft).fixedSize(horizontal: false, vertical: true)
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card(flagged ? Ink.amber : Ink.line).accessibilityElement(children: .combine)
    }
    private func side(_ title: String, _ p: CasePaper, _ into: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).voice(.small, Ink.soft)
            Text(p.label + (p.day.map { ", " + BillWords.days(FolderBill.day($0, today)) } ?? "")).voice(.strong).fixedSize(horizontal: false, vertical: true)
            let amount = BillTotals.shown(p.info.amount, p.info.currency)
            if !amount.isEmpty { line(BillWords.glue(amount), .strong, .sum) }
            if !p.info.number.isEmpty { Text("Number \(p.info.number)").voice(.body).fixedSize(horizontal: false, vertical: true) }
            ForEach(Array(p.info.lines.enumerated()), id: \.offset) { _, l in Text(BillWords.glue("\(l.label.prefix(1).uppercased() + l.label.dropFirst()) \(l.amount)")).voice(.body).fixedSize(horizontal: false, vertical: true) }
            if let d = Day(p.info.due) { line("Pay by " + BillWords.days(FolderBill.day(d, today)), .body, .day) }
            if cmp.accounts { line("Account \(PaymentPicture.spaced(into))", .body, .account) }
        }
        .padding(14).frame(maxWidth: .infinity, alignment: .leading).card().accessibilityElement(children: .combine)
    }
    /// A line of a paper. One that differs from the other paper has the colour of a doubt and says so.
    @ViewBuilder private func line(_ words: String, _ voice: Voice, _ part: BillJoin.Differ) -> some View {
        if cmp.differs.contains(part) {
            VStack(alignment: .leading, spacing: 0) {
                Text(words).voice(.strong, Ink.amberText).fixedSize(horizontal: false, vertical: true)
                Text("Compare").voice(.small, Ink.amberText)
            }
        } else { Text(words).voice(voice).fixedSize(horizontal: false, vertical: true) }
    }
}
