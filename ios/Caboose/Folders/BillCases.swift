import Foundation

/// One payment case of Your bills: a debt with one payee, one amount now, one pay-by day and one state. `id` is the step of the bill that it
/// comes from. The account, the reference and the code are not here: they are in the bill card that Pay opens.
nonisolated struct BillCase: Equatable, Identifiable, Sendable {
    /// The light beside the words of a state. Always with words; red only for what is late. Blue marks `Paid full - Refund expected`.
    enum Lamp: String, Sendable { case off = "", amber, red, green, blue }
    let id: Int, info: FolderBill.Info, due: Day?, paid: Day?, open: Bool
    var name: String
    let amount: String, payBy: String, state: String, lamp: Lamp, spoken: String
    /// The section it is drawn in and how it came there, see `BillSections`.
    var section = BillSections.oneOff, how = BillSections.rule
    /// Whose account the bill is paid to, when that is not the creditor named in `name`: a billing service. Blank otherwise.
    var paidTo = ""
    /// The papers of the case, oldest first, each opening its paper.
    var papers: [CasePaper] = []
    /// "These do not add up" when the newest paper's lines do not make its total, else blank. See `BillJoin.sum`.
    var sums = ""
    /// The case it may be the same as, when the paper has to be compared, else nil.
    var compare: Compare?
    /// "Abrechnungsstelle Nord asks again after you said you paid on Fri 18 Dec." when a paper came after Paid, else blank.
    var again = ""
    /// How the case was known to be paid (you, mail, statement, paper, debit), or nil when open or plain Done.
    var paidProof: BillMail.PaidProof?
    /// What said that the bill of its mail is paid, while the person has not said whether that was this one, see `PaidProof.asks`. Such a case is `unknown`.
    var asked: BillMail.PaidProof?
    /// The word that the bill is paid, which came before the paper that asks again, or nil without `again`.
    var earlier: FolderEntry?
    /// The name on its papers, which matches it with others and with payments. The one that the person typed is only shown, unless nobody could be read.
    var read: String { let w = FolderBill.who(info.creditor.isEmpty ? info.payee : info.creditor); return w.isEmpty ? name : w }
    /// The question about this bill and another one while the two, or bills with its number, name two accounts, also when it stands on the page of the other one, else nil. Until it is answered there is no way to pay either.
    var held: Compare?
    /// Another account that the papers of this open bill name than the one it is paid into, else nil.
    var otherAccount: BillJoin.Other?
    /// The person is asked whether it is the same bill as a medical one.
    var besideMedical = false
    /// Its papers, its treatment and its visit are under the lock: a medical bill, or what may be one until the person answers.
    var medical: Bool { section == BillSections.medical || besideMedical }
    /// "New account. Last time it ended in 000." or, when the account is not new, "Another paper of this bill names another account", with what to do, else blank.
    var newAccount: String { otherAccount.map { $0.first ? BillWords.changed($0.account) : BillWords.another($0.account) } ?? "" }
    /// What was paid of it in parts, or nil. An open bill has what is left as its sum, in `info` and `amount`, and a paid one the whole.
    var rest: BillJoin.Rest?
    /// "50.00 of 84.00 paid, 34.00 EUR left", blank without a part.
    var partly: String { part.isEmpty || !open ? part : "\(part), \(amount) left" }
    /// "50.00 of 84.00 paid", for a row, which has what is left as its sum.
    var part: String {
        guard let r = rest else { return "" }
        return [r.sum == 0 ? "" : "\(BillJoin.plain(r.sum)) of \(BillJoin.plain(r.total)) paid", r.off == 0 ? "" : "\(r.sum == 0 ? "Credit note" : "credit note") \(BillJoin.plain(r.off))"].filter { !$0.isEmpty }.joined(separator: ", ")
    }
    /// The parts that the person said, which they can take back.
    var said: [BillJoin.Paid] { rest?.paid.filter { $0.step == 0 } ?? [] }
    /// The question that its page asks.
    var question: Compare? { compare ?? held }
    /// Why there is no way to pay, when the `question` is about something else than the account, else blank.
    var waits: String { held != nil && question?.accounts == false ? BillsPage.held : "" }
    /// True when the paper itself settles the case (receipt, paid invoice, direct debit), so it has no payment action.
    var settledByPaper: Bool { BillPaper.settled.contains(info.paper) }
    /// "1,690.00 EUR" when a later reminder repeats the whole bill or rest after the owner paid their share (or insurer pays all).
    var senderAsksRest = ""
    /// "Fee not assigned yet - check reminder" when a later reminder adds an unexpected fee on an insurer-shared bill.
    var reminderFeeFlag = ""
    /// Step ID of the latest reminder paper associated with `senderAsksRest` or `reminderFeeFlag`, for Check reminder.
    var reminderStep = 0
    /// Nobody knows whether it is paid, see `BillCases.unknown`.
    var unknown: Bool { state == BillCases.unknownState }
    /// The paper that says what is owed now. An old copy that came later is not it.
    var current: CasePaper? { papers.first { $0.step == id } ?? papers.last }
    /// "No account on the paper" and the way there is to pay, for an open bill that names none. Blank otherwise.
    var noAccount: String { open ? info.noAccount : "" }
    /// The same case as one of which nobody knows whether it is paid.
    var asUnknown: BillCase {
        BillCase(id: id, info: info, due: due, paid: paid, open: open, name: name, amount: amount, payBy: payBy, state: BillCases.unknownState, lamp: .off, spoken: spoken.replacingOccurrences(of: "\(state).", with: "\(BillCases.unknownState)."),
                 section: section, how: how, paidTo: paidTo, papers: papers, sums: sums, compare: compare, again: again, paidProof: paidProof, asked: asked, earlier: earlier, held: held, otherAccount: otherAccount, besideMedical: besideMedical, rest: rest, senderAsksRest: senderAsksRest, reminderFeeFlag: reminderFeeFlag, reminderStep: reminderStep)
    }
}

/// One paper of a case: the step it made, the mail or file it came from, what it is and the day it came.
nonisolated struct CasePaper: Equatable, Sendable { let step: Int, mail: Int, label: String, day: Day?, info: FolderBill.Info }

/// The papers to compare side by side. `rule` is the row of the matching table, `why` what speaks for it. `here` is the paper that came, `there` the newest of the case it may belong to, or the direct debit that may have paid it. `step` is the paper whose question it is: others may have joined it since, and the answer is about it. `hereInto` and `thereInto` are the accounts that the two bills are paid into, which a receipt among their papers does not name.
nonisolated struct Compare: Equatable, Sendable {
    let rule: Int, why: String, here: CasePaper, there: CasePaper
    var other: Int
    let step: Int, hereInto: String, thereInto: String
    /// In what the two differ, which their boxes mark.
    let differs: [BillJoin.Differ]
    init(rule: Int, why: String, here: CasePaper, there: CasePaper, other: Int, step: Int? = nil, hereInto: String? = nil, thereInto: String? = nil) {
        self.rule = rule; self.why = why; self.here = here; self.there = there; self.other = other; self.step = step ?? here.step
        self.hereInto = hereInto ?? BillJoin.payInto(here.info); self.thereInto = thereInto ?? BillJoin.payInto(there.info)
        differs = BillJoin.differ(here.info, there.info, self.hereInto, self.thereInto)
    }
    /// True when the two are to be paid into different accounts, so that both are shown.
    var accounts: Bool { differs.contains(.account) }
}

/// Your bills, one case per bill (docs/design/bills-folder.md, slice 2): what a row shows, its state and lamp, the order of a section and To pay
/// next. Drawn from the folder's bills alone, never from a model. The cases are under `cases` in bills.json, which both apps are held to. Pure.
/// The same as `BillCases` of the Android app.
nonisolated enum BillCases {
    /// Bills due in this many days or fewer are due soon.
    private static let soon = 3
    /// A bill that came to the folder more than this many days past its day may have been paid long ago.
    private static let longPast = 30
    static let unknownState = "Paid? Not known"
    /// Nobody knows whether the person has to pay the bill or sent it, see `BillSide`.
    static let notKnown = "Sent by you? Not known"
    /// The name of a bill when neither the paper, its title nor its mail names who sent it.
    static let nameless = "A bill"

    /// True for a bill that was found long past its day, with no reminder after it: most likely it was paid, and nothing says so. It is not
    /// called late and gives no notice. A bill that got late while the folder knew it stays late, and so does one that the person said is not paid.
    static func unknown(_ c: BillCase, found: Day?) -> Bool {
        guard c.open, !c.info.unstatedShare, !c.info.shareCurrencyMismatch, !c.info.insurerPaysAll, !c.info.isRefundFlow, let due = c.due, let found else { return false }
        return due < found.plus(days: -longPast) && c.papers.allSatisfy { $0.info.kind.isEmpty && !$0.info.owed } && c.info.kind.isEmpty && c.again.isEmpty && c.rest == nil
    }

    /// The case of the bill `info` of step `id`, which the person said was paid on `paid`, or that is still open when that is nil.
    static func `case`(_ id: Int, _ info: FolderBill.Info, paid: Day?, today: Day, open: Bool? = nil, pick: BillSections.Pick? = nil, reminders: Int = 1, paidProof: BillMail.PaidProof? = nil, title: String = "") -> BillCase {
        let pick = pick ?? BillSections.of(info, "")
        let isRefundFlow = info.isRefundFlow
        let isInsurerAll = info.insurerPaysAll
        let isUnstated = info.unstatedShare || info.shareCurrencyMismatch
        let isSplit = info.isSplitShare
        let open = (isRefundFlow || isInsurerAll) ? false : (open ?? (paid == nil))
        let due = info.due.isEmpty ? nil : Day(info.due)
        let name = [info.named, FolderBill.who(info.creditor.isEmpty ? info.payee : info.creditor), title, nameless].first { !$0.isEmpty }!, asks = BillSide.asks(info)
        let paidTo = !info.creditor.isEmpty && BillSections.payeeKey(info.creditor) != BillSections.payeeKey(info.payee) ? info.payee : ""
        let amount: String = {
            if isRefundFlow { return BillTotals.shown(info.cashPaidShown, info.cashPaidShownCurrency) }
            if isInsurerAll { return BillTotals.shown("0.00", info.currency) }
            if isSplit { return BillTotals.shown(info.ownerShare, info.ownerPayableCurrency) }
            return BillTotals.shown(info.amount, info.currency)
        }()
        // A direct debit names the day it takes the money, and a receipt the day it was paid: neither is a day to pay by.
        let settledByPaper = BillPaper.settled.contains(info.paper)
        let own = (settledByPaper || isRefundFlow) ? Day(info.paid) : nil
        // A receipt or a paid invoice is proof by itself that the money went, so its day says how it is known.
        let proof = paidProof ?? (settledByPaper && info.paper != BillPaper.debit && !info.paid.isEmpty ? BillMail.PaidProof(how: BillMail.howMail, who: info.payee, day: info.paid) : nil)
        let left = due.map { today.days(to: $0) }
        let state: String, said: String, lamp: BillCase.Lamp
        if isRefundFlow {
            if info.isRefundReceived {
                let w = (own ?? paid).map { "Paid \(short($0, today)) · Refund received" } ?? "Paid full · Refund received"
                (state, said, lamp) = (w, w, .green)
            } else {
                (state, said, lamp) = ("Paid full - Refund expected", "Paid full - Refund expected", .blue)
            }
        } else if isInsurerAll {
            let coin = info.currency.isEmpty ? "" : " \(info.currency)"
            let w = "0.00\(coin) yours · Insurer pays \(BillTotals.shown(info.wholeBill, info.currency))."
            (state, said, lamp) = (w, w, .off)
        } else if open, isUnstated {
            (state, said, lamp) = ("Check who pays", "Check who pays", .amber)
        } else if open, asks {
            (state, said, lamp) = (notKnown, notKnown, .amber)
        } else if isSplit, !open {
            let w = (own ?? paid).map { "Paid \(short($0, today)) · nothing left open." } ?? "Paid · nothing left open."
            (state, said, lamp) = (w, w, .green)
        } else if settledByPaper {
            let w = info.paper == BillPaper.debit ? (own.map { $0 < today ? "Collected \(short($0, today)), not checked" : "Collected on \(short($0, today))" } ?? "Direct debit")
                : (own.map { "Paid \(short($0, today)), by mail" } ?? "Paid, by mail")
            (state, said, lamp) = (w, w, info.paper == BillPaper.debit ? .off : .green)
        } else if !open {
            let w = BillMail.paidWords(paidProof, paid: paid, today: today, caseName: name)
            (state, said, lamp) = (w, w, .green)
        } else if info.kind == BillJoin.collector {
            let w = "With \(info.collector.isEmpty ? "a collector" : info.collector)"; (state, said, lamp) = (w, w, .red)
        } else if info.kind == BillJoin.finalNotice {
            (state, said, lamp) = ("Final notice", "Final notice", .red)
        } else if let left, left < 0 {
            let n = -left, words = "Late, \(n) \(n == 1 ? "day" : "days")"
            (state, said, lamp) = (words, words, .red)
        } else if info.kind == BillJoin.reminder {
            (state, said, lamp) = ("Reminder \(reminders)", "Reminder \(reminders)", .amber)
        } else if let left, let due, left <= soon {
            if left == 0 {
                (state, said, lamp) = ("Due today", "Due today", .amber)
            } else {
                (state, said, lamp) = ("Due \(FolderBill.day(due, today))", "Due \(long(due, today))", .amber)
            }
        } else {
            (state, said, lamp) = ("To pay", "To pay", .off)
        }
        let payBy: String, payBySaid: String?
        if !open || settledByPaper || asks || isUnstated || isInsurerAll || isRefundFlow { (payBy, payBySaid) = ("", nil) }
        else if let due, let left {
            (payBy, payBySaid) = left == 0 ? ("Pay by today", "Pay by today.") : ("Pay by \(FolderBill.day(due, today))", "Pay by \(long(due, today)).")
        } else { (payBy, payBySaid) = ("No pay-by day", "No pay-by day.") }
        let spoken: String = {
            if isUnstated { return "\(name). Check who pays." }
            return ["\(name).", "\(said).", spokenAmount(info).map { "\($0)." }, payBySaid].compactMap(\.self).joined(separator: " ")
        }()
        // A settled case leaves the open list, so its day also stands in what orders it.
        return BillCase(id: id, info: info, due: due, paid: (settledByPaper || isRefundFlow) ? (own ?? paid) : paid, open: open && !settledByPaper && !isRefundFlow && !isInsurerAll, name: name, amount: amount, payBy: payBy, state: state, lamp: lamp, spoken: spoken, section: pick.section, how: pick.how, paidTo: paidTo, paidProof: proof)
    }

    /// "10 Dec", with the year when it is not this year's.
    static func short(_ d: Day, _ today: Day) -> String { "\(d.day) \(months[d.month - 1])" + (d.year == today.year ? "" : " \(d.year)") }

    /// The mails and papers of the medical bills in Your bills, which are under the lock like a health folder: those of each case, the mail that a
    /// paper came with and its whole conversation, their other papers, and the same paper from another mail with that mail. The
    /// paper of a bill of another section is not, also when it came along with a medical one. Each with the name of its bill, which
    /// is all that a row says of it while the lock is shut. `said` has what the person said about a paper, which counts before this rule: one that
    /// is not private any more is left out, and so are the mails of a bill once all its papers are. A medical invoice that the person sent is
    /// locked as any medical bill, see `sent`.
    static func medical(_ state: FolderState, zone: TimeZone, today: Day, cases: [BillCase]? = nil, said: [Int: Bool] = [:]) -> [Int: String] {
        let cases = (cases ?? of(state, zone: zone, today: today)) + sent(state, today) + none(state, today), sick = cases.filter(\.medical)
        guard !sick.isEmpty else { return [:] }
        let reach = Reach(state), papers = reach.papers, bills = sick.map { (name: $0.name, own: reach.own($0)) }
        let free = cases.filter { !$0.medical }.reduce(into: Set<Int>()) { $0.formUnion(reach.own($1)) }.intersection(papers).subtracting(bills.reduce(into: Set<Int>()) { $0.formUnion($1.own) })
        let all = bills.map { reach.around($0.own).subtracting(free) }
        func asking(_ l: Set<Int>, _ whole: Set<Int>) -> Set<Int> {
            l.filter { papers.contains($0) ? PaperLock.asks(said[$0], medical: true) : PaperLock.mailAsks(papers.intersection(whole).map { said[$0] }) }
        }
        var names: [Int: String] = [:]
        for (b, l) in zip(bills, all) { for id in asking(b.own, b.own.union(l)) where names[id] == nil { names[id] = b.name } }
        for (b, l) in zip(bills, all) { for id in asking(l, b.own.union(l)) where names[id] == nil { names[id] = b.name } }
        return names
    }
    /// The invoices that the person sent as the cases that the lock knows, each with the one name that a row may show of it. They are no bills.
    static func sent(_ state: FolderState, _ today: Day) -> [BillCase] {
        let kept = state.timeline.compactMap { e in BillSide.of(e).map { (e, $0) } }
        if kept.isEmpty { return [] }
        let mails = Dictionary(state.mails.map { ($0.id, $0) }) { a, _ in a }
        return kept.map { e, i in
            let text = mails[e.mail].map { FolderPapers.speaker($0, state.mails).text } ?? ""
            var c = `case`(e.id, i, paid: nil, today: today, open: false, pick: BillSections.of(i, text))
            c.name = BillSide.nameless; c.besideMedical = i.lock
            c.papers = [CasePaper(step: e.id, mail: e.mail, label: label(i, 1), day: Day(e.at, state.zone), info: i)]
            return c
        }
    }
    /// The medical ones among the bills that the person said are none. What stands in their mails is as private as before.
    private static func none(_ state: FolderState, _ today: Day) -> [BillCase] {
        let out = Dictionary(BillVendor.nothing(state.mails, state.given).values.map { ($0.id, $0) }) { a, _ in a }.values.sorted { $0.id < $1.id }
        if out.isEmpty { return [] }
        let mails = Dictionary(state.mails.map { ($0.id, $0) }) { a, _ in a }
        return out.compactMap { e in
            guard let i = FolderBill.of(e) else { return nil }
            var c = `case`(e.id, i, paid: nil, today: today, open: false, pick: BillSections.of(i, mails[e.mail].map { FolderPapers.speaker($0, state.mails).text } ?? ""))
            c.papers = [CasePaper(step: e.id, mail: e.mail, label: label(i, 1), day: Day(e.at, state.zone), info: i)]
            return c.medical ? c : nil
        }
    }
    /// The papers that Make private and Not private any more on the page of each bill are about: its own, those that say it is paid, and for a
    /// medical one everything that `medical` puts under the lock with it, so that one word opens it all. A paper of another bill stays out.
    static func papers(_ state: FolderState, _ cases: [BillCase], sent: [BillCase] = []) -> [Int: Set<Int>] {
        let reach = Reach(state), own = (cases + sent).map { (bill: $0, papers: reach.own($0)) }
        return Dictionary(uniqueKeysWithValues: own.map { c, mine in
            guard c.medical else { return (c.id, mine.intersection(reach.papers)) }
            let others = own.reduce(into: Set<Int>()) { if $1.bill.id != c.id { $0.formUnion($1.papers) } }
            return (c.id, mine.union(reach.around(mine).subtracting(others)).intersection(reach.papers))
        })
    }
    /// True when the treatment and the visit of `c` are out of sight while the lock is shut: it is a medical bill or may be one, and one of its
    /// papers is among the rows that ask.
    static func hidden(_ c: BillCase, _ covered: Set<Int>) -> Bool { c.medical && c.papers.contains { covered.contains($0.mail) } }

    /// Which mails and papers of a folder belong to a bill.
    private struct Reach {
        let papers: Set<Int>
        private let state: FolderState, threads: [[Int]], same: [[Int]]
        init(_ state: FolderState) {
            self.state = state; papers = Set(state.papers.map(\.id))
            threads = Conversations.of(state.mails.filter { !$0.isPaper }).map { $0.mails.map(\.id) }; same = FolderPapers.groups(state.papers).map { $0.rows.map(\.id) }
        }
        /// With the same papers from elsewhere.
        private func twins(_ l: Set<Int>) -> Set<Int> { l.union(same.filter { !l.isDisjoint(with: $0) }.joined()) }
        func own(_ c: BillCase) -> Set<Int> { twins(Set(c.papers.map(\.mail) + [c.paidProof, c.asked, c.earlier.flatMap(BillMail.paidOf)].compactMap { $0?.mail }).subtracting([0])) }
        /// The mails that `own` came with, their conversations, and the papers of those.
        func around(_ own: Set<Int>) -> Set<Int> {
            let sent = own.union(state.mails.filter { own.contains($0.id) }.compactMap(\.part)).subtracting([0])
            let whole = sent.union(threads.filter { !sent.isDisjoint(with: $0) }.joined())
            return twins(whole.union(state.mails.filter { $0.part.map(whole.contains) == true }.map(\.id)))
        }
    }

    /// The order of a section: open cases by pay-by day, those without one after them, then the paid ones, newest first.
    static func order(_ cases: [BillCase]) -> [BillCase] {
        cases.filter(\.open).sorted { a, b in
            if (a.due == nil) != (b.due == nil) { return a.due != nil }
            if let x = a.due, let y = b.due, x != y { return x < y }
            return a.id < b.id
        } + cases.filter { !$0.open }.sorted { a, b in
            // A missing day counts as the oldest.
            if a.paid != b.paid { return b.paid.map { p in a.paid.map { $0 > p } ?? false } ?? true }
            return a.id > b.id
        }
    }

    /// To pay next: open cases with a pay-by day, soonest first, late ones included, `most` at most. Not those of which nobody knows whether they are paid.
    static func next(_ cases: [BillCase], _ most: Int) -> [BillCase] {
        Array(cases.filter { $0.open && $0.due != nil && !$0.unknown }.sorted { ($0.due!, $0.id) < ($1.due!, $1.id) }.prefix(most))
    }

    /// The case that a page about the bill of `step` shows: once that is joined to another bill as its copy, the case that holds both.
    static func with(_ step: Int, _ cases: [BillCase]) -> BillCase? { cases.first { $0.id == step } ?? cases.first { $0.papers.contains { $0.step == step } } }

    /// The cases of a folder: the papers that `BillJoin` puts together are one case. A case whose newest step is no longer open was paid, on the day the person said so or on the day its receipt or direct debit gives.
    static func of(_ state: FolderState, zone: TimeZone, today: Day) -> [BillCase] {
        let open = Set(state.stepCards.map(\.id))
        let bills = state.bills, asked = state.asked, steps = Dictionary(bills.map { ($0.0.id, $0.0) }) { a, _ in a }
        let mails = Dictionary(state.mails.map { ($0.id, $0) }) { a, _ in a }
        var groups = state.groups.filter { g in
            let newest = steps[g.newest.id]!
            return !(newest.doubt == .new && !newest.sure)
        }
        func papers(_ g: BillJoin.Group) -> [CasePaper] {
            var n = 0
            return g.all.map { x in
                let e = steps[x.id]!
                // A second copy of a reminder is no second reminder.
                if x.info.kind == BillJoin.reminder, g.claims.contains(where: { $0.id == x.id }) { n += 1 }
                return CasePaper(step: x.id, mail: e.mail, label: label(x.info, max(n, 1)), day: Day(e.at, zone), info: x.info)
            }
        }
        func proofOf(_ i: FolderBill.Info, _ mail: Int) -> BillMail.PaidProof? {
            guard [BillPaper.receipt, BillPaper.paid].contains(i.paper), !i.paid.isEmpty else { return nil }
            return BillMail.PaidProof(how: BillMail.howMail, who: i.payee, day: i.paid, mail: mail)
        }
        var cases: [BillCase] = groups.map { g in
            let newest = steps[g.newest.id]!, head = g.head.info, controller = BillJoin.deciding(g)
            // A receipt, a paid invoice or a direct debit settles its case, whatever file order it came in.
            let byPaper = BillPaper.settled.contains(controller.info.paper)
            // A receipt without a day counts on the day it came.
            var rest = g.rest
            if let paid = rest?.paid { rest?.paid = paid.map { p in var p = p; if p.day.isEmpty { p.day = Day(Date(timeIntervalSince1970: p.at), zone).iso }; return p } }
            // All its parts were paid, the last one on its day.
            let last = rest?.left == 0 ? rest?.paid.last : nil
            let isRestReminder = g.isInsurerRestReminder { state.paidBy(steps[$0.id]!) != nil }
            let isOpen = open.contains(newest.id) && !byPaper && last == nil && !g.effectiveInsurerPaysAll && !controller.info.isRefundFlow && !isRestReminder
            let paidEntry = isOpen || byPaper ? nil : paidBy(newest, state)
            let paidProof = paidEntry.flatMap(BillMail.paidOf) ?? last.map { p in BillMail.PaidProof(how: steps[p.step] == nil ? BillMail.howYou : BillMail.howMail, who: controller.info.payee, day: p.day, mail: steps[p.step]?.mail ?? 0) } ?? proofOf(controller.info, steps[controller.id]!.mail)
            let paid = paidProof.flatMap { $0.day.isEmpty ? nil : Day($0.day) } ?? (paidProof?.undated == true ? nil : paidEntry.map { Day($0.at, zone) })
            var info = isOpen ? g.owed : controller.info
            if g.gateSource == nil, let src = g.shareSource, src.id != controller.id, g.appliesInsurerShare(src, to: controller) {
                info = BillJoin.Group.withInsurerShare(info, from: src.info)
            }
            // A paper that names no account, such as a copy with a day, does not hide the one that is known.
            if isOpen, info.account.isEmpty, info.noPay.isEmpty, let into = BillJoin.paysInto(g)?.info {
                info.account = into.account
                if info.reference.isEmpty { info.reference = into.reference }
            }
            let base = info
            if g.items.count > 1 {
                if info.payee.isEmpty { info.payee = !head.payee.isEmpty ? head.payee : g.newest.info.payee }
                info.creditor = head.creditor.isEmpty ? (head.payee.isEmpty ? (base.creditor.isEmpty ? g.newest.info.creditor : base.creditor) : head.payee) : head.creditor
                let leads = BillSections.leads(g.all.map(\.info)); info.section = leads.section; info.how = leads.how
                if info.doctor.isEmpty { info.doctor = head.doctor }; if info.treated.isEmpty { info.treated = head.treated }
            }
            // The person named the bill, and a paper of it that came later has no such word.
            if info.named.isEmpty { info.named = g.all.last { !$0.info.named.isEmpty }?.info.named ?? "" }
            if info.currency.isEmpty { info.currency = BillTotals.coin(info, g.all.compactMap { x in mails[steps[x.id]!.mail].map { FolderPapers.words($0, state.mails) } }, bills.map(\.1)) }
            let text = mails[steps[controller.id]!.mail].map { FolderPapers.words($0, state.mails) } ?? ""
            let reminders = g.claims.filter { $0.info.kind == BillJoin.reminder }.count
            // The paper's own title names a bill whose payee nobody could read.
            let title = !info.creditor.isEmpty || !info.payee.isEmpty ? "" : g.items.reversed().lazy.compactMap { x in mails[steps[x.id]!.mail]?.title }.first { !$0.isBlank } ?? ""
            var c = `case`(newest.id, info, paid: paid, today: today, open: isOpen, pick: BillSections.of(info, text), reminders: reminders, paidProof: paidProof, title: title)
            c.papers = papers(g)
            c.rest = rest
            c.sums = [BillJoin.message(g), isOpen ? BillJoin.foreign(g) : ""].filter { !$0.isEmpty }.joined(separator: " ")
            if isOpen { c.otherAccount = BillJoin.otherAccount(g) }
            // The word about the bill of the mail asks only while no paper of the case has a word of its own. A reminder that came after it asks again, as after any payment.
            let word = isOpen && !g.items.contains { $0.info.owed } ? g.items.lazy.compactMap { asked[$0.id] }.first : nil
            let late = word.map { w in g.items.contains { !$0.info.kind.isEmpty && steps[$0.id]!.at > w.at } } ?? false
            // The words that a paper of the case is paid which do not settle it: another paper asked again after them.
            let back = g.all.lazy.filter { $0.id != g.newest.id }.compactMap { x in state.paidWords(steps[x.id]!).filter { !g.told(x, $0.at) }.max { $0.at < $1.at } }.first
            if isOpen, !isRestReminder, let backEntry = back ?? (late ? word : nil) {
                c.earlier = backEntry
                let backProof = BillMail.paidOf(backEntry)
                let backDay = backProof.flatMap { $0.day.isEmpty ? nil : Day($0.day) } ?? (backProof?.undated == true ? nil : Day(backEntry.at, zone))
                c.again = BillMail.againWords(c.name, proof: backProof, paid: backDay, today: today)
            }
            if isRestReminder, let src = g.shareSource {
                let restShown = BillTotals.shown(src.info.insurerRest, src.info.currency)
                if !restShown.isEmpty {
                    c.senderAsksRest = restShown
                    c.reminderStep = g.newest.id
                }
            }
            if g.claims.count > 1, let src = g.shareSource, g.hasUnexpectedFee(comparedTo: src.info) {
                c.reminderFeeFlag = "Fee not assigned yet - check reminder"
                c.reminderStep = g.newest.id
            }
            if let word, c.earlier == nil { c.asked = BillMail.paidOf(word); return c.asUnknown }
            // The day its first paper came to the folder. A paper of a mail came with that mail. One that the person put in is no old mail: they know what it is.
            let from = g.all.compactMap { x in mails[steps[x.id]!.mail] }
            let found = from.contains(where: \.added) ? nil : from.compactMap { m in m.found ?? m.part.flatMap { p in mails[p]?.found } }.filter { $0 != FolderMail.old }.min()
            return unknown(c, found: found.map { Day($0, zone) }) ? c.asUnknown : c
        }
        // Merge exact settled-by-paper duplicates silently (matching PDF SHA-256 hash, or matching invoice number / txId with same merchant and sum)
        // unless the person explicitly marked the pair as two separate payments.
        var mergedGroups: [BillJoin.Group] = [], mergedCases: [BillCase] = []
        for i in cases.indices {
            let c = cases[i], g = groups[i]
            func refused(_ x: BillJoin.Group, _ y: BillJoin.Group) -> Bool {
                x.all.contains { p in p.info.join == BillJoin.new && p.info.rule == BillJoin.paidTwice && y.all.contains { $0.id == p.info.ask } }
            }
            if !c.open, c.settledByPaper, c.rest == nil,
               let target = mergedCases.indices.first(where: { k in
                   let prev = mergedCases[k]
                   return !prev.open && prev.settledByPaper && prev.rest == nil
                       && !refused(mergedGroups[k], g) && !refused(g, mergedGroups[k])
                       && BillJoin.exactPaperDuplicate(prev.info, c.info)
               }) {
                var kept = mergedCases[target]
                for p in c.papers where !kept.papers.contains(where: { $0.step == p.step || (p.mail != 0 && $0.mail == p.mail) }) {
                    kept.papers.append(p)
                }
                if kept.info.paymentMethod.isEmpty || kept.info.number.isEmpty || kept.info.pdfHash.isEmpty || kept.info.txId.isEmpty {
                    var info = kept.info
                    if info.paymentMethod.isEmpty { info.paymentMethod = c.info.paymentMethod }
                    if info.number.isEmpty { info.number = c.info.number }
                    if info.pdfHash.isEmpty { info.pdfHash = c.info.pdfHash }
                    if info.txId.isEmpty { info.txId = c.info.txId }
                    kept = BillCase(id: kept.id, info: info, due: kept.due, paid: kept.paid, open: kept.open, name: kept.name, amount: kept.amount, payBy: kept.payBy, state: kept.state, lamp: kept.lamp, spoken: kept.spoken, section: kept.section, how: kept.how, paidTo: kept.paidTo, papers: kept.papers, sums: kept.sums, compare: kept.compare, again: kept.again, paidProof: kept.paidProof, asked: kept.asked, earlier: kept.earlier, held: kept.held, otherAccount: kept.otherAccount, besideMedical: kept.besideMedical, rest: kept.rest, senderAsksRest: kept.senderAsksRest, reminderFeeFlag: kept.reminderFeeFlag, reminderStep: kept.reminderStep)
                }
                mergedCases[target] = kept
                mergedGroups[target] = BillJoin.Group(mergedGroups[target].all + g.all)
            } else {
                mergedCases.append(c)
                mergedGroups.append(g)
            }
        }
        cases = mergedCases
        groups = mergedGroups
        // A paper that may belong to another case is compared with the newest paper of that one. The bill that is still to pay asks, not the receipt that may have paid it.
        let into = groups.map(BillJoin.into)
        var asks: [Int: Compare] = [:], about: [Int: [Compare]] = [:], pairs: [(Int, Int)] = []
        for i in groups.indices {
            // Either side may have got more papers since, and only an answer ends the question.
            guard let x = groups[i].all.first(where: { $0.info.join == BillJoin.ask }), let at = groups.firstIndex(where: { $0.all.contains { $0.id == x.info.ask } }), at != i,
                  let there = cases[at].current, let here = cases[i].current else { continue }
            pairs.append((i, at))
            var asked = Compare(rule: x.info.rule, why: why(x.info.rule, here.info, there.info, BillJoin.differ(here.info, there.info, into[i], into[at])), here: here, there: there, other: cases[at].id, step: x.id, hereInto: into[i], thereInto: into[at])
            for (a, b) in [(i, at), (at, i)] { asked.other = cases[b].id; about[a, default: []].append(asked) }
            // A row asks one question at a time, so a second one stands on its other bill.
            guard let on = (!cases[i].open && cases[at].open ? [at, i] : [i, at]).first(where: { asks[$0] == nil }) else { continue }
            asked.other = cases[on == i ? at : i].id; asks[on] = asked
        }
        // Once a bill would be late, it is asked about with the direct debit that may have paid it. The later of the two is the paper that came.
        let late = groups.indices.filter { i in asks[i] == nil && cases[i].open && !cases[i].unknown && cases[i].due.map { $0 < today } ?? false }
        for (bill, debit) in BillJoin.collected(late.map { groups[$0] }, groups, busy: Set(asks.values.flatMap { [$0.here.step, $0.there.step] }), today: today) {
            guard let on = groups.firstIndex(where: { $0.head.id == bill }), let own = cases[on].current, let its = cases.firstIndex(where: { $0.papers.contains { $0.step == debit } }),
                  let paid = cases[its].papers.first(where: { $0.step == debit }) else { continue }
            let came = bills.last { [own.step, debit].contains($0.0.id) }?.0.id == debit, here = came ? paid : own, there = came ? own : paid
            asks[on] = Compare(rule: BillJoin.settles, why: why(BillJoin.settles, here.info, there.info, []), here: here, there: there, other: cases[its].id)
            pairs.append((on, its))
        }
        // Two bills that were both paid on one day may be one that came in two ways. The earlier one counts, and the later one asks.
        // Exact duplicate settled papers (same PDF hash or invoice/tx ID) were already merged above; ambiguous same-day same-sum pairs pause under Have a look.
        let paid = groups.indices.filter { !cases[$0].open && cases[$0].paid != nil && cases[$0].rest == nil }
        for (n, i) in paid.enumerated() where asks[i] == nil {
            guard let on = paid.prefix(n).first(where: { asks[$0] == nil && cases[$0].paid == cases[i].paid && BillJoin.twice(groups[$0], groups[i]) }), let here = cases[i].current, let there = cases[on].current else { continue }
            asks[i] = Compare(rule: BillJoin.paidTwice, why: why(BillJoin.paidTwice, here.info, there.info, []), here: here, there: there, other: cases[on].id)
            pairs.append((i, on))
        }
        // What may be a medical bill is as private as one, also when only a third paper stands between the two.
        var sick = Set(cases.indices.filter { cases[$0].section == BillSections.medical }), before = -1
        while sick.count > before { before = sick.count; for (a, b) in pairs where sick.contains(a) || sick.contains(b) { sick.formUnion([a, b]) } }
        // A bill that is asked about waits while the other one of a question, or any one with its number, names another account: they may all be one, unless the person said of these accounts that they are not.
        func held(_ i: Int) -> Compare? {
            guard cases[i].open, let q = about[i]?.first(where: \.accounts) ?? about[i]?.first else { return nil }
            return q.accounts || !into[i].isEmpty && groups.indices.contains { !into[$0].isEmpty && into[$0] != into[i] && BillJoin.numbered(groups[i], groups[$0]) && !BillJoin.toldApart(into[i], into[$0], groups) } ? q : nil
        }
        return cases.indices.map { i in
            var c = cases[i]
            c.held = held(i); c.besideMedical = sick.contains(i) && c.section != BillSections.medical
            guard let compare = asks[i] else { return c }
            c.compare = compare
            return c.open && compare.rule >= BillJoin.copy && !cases.contains { $0.id == compare.other && $0.open } && !c.papers.contains { $0.info.owed } ? c.asUnknown : c
        }
    }

    /// "Invoice", "Reminder 2", "Final notice", "Collector's letter", "Receipt", "Direct debit" or "Paid invoice": what a paper is. `n` counts the reminders up to it.
    static func label(_ i: FolderBill.Info, _ n: Int) -> String {
        switch i.paper {
        case BillPaper.receipt: return "Receipt"
        case BillPaper.debit: return "Direct debit"
        case BillPaper.paid: return "Paid invoice"
        default:
            switch i.kind { case BillJoin.reminder: return "Reminder \(n)"; case BillJoin.finalNotice: return "Final notice"; case BillJoin.collector: return "Collector's letter"; default: return "Invoice" }
        }
    }

    private static let otherAccount = "The account is another one. Check it before you pay."
    /// What the page says for the question `q`. The doctor and the treatment stay out of it while one of the two papers is `under` the shut lock.
    static func why(_ q: Compare, under: Set<Int>) -> String {
        q.rule != 3 || under.isDisjoint(with: [q.here.mail, q.there.mail]) ? q.why : q.accounts ? otherAccount : ""
    }
    /// What speaks for the two papers being one bill, by the row of the table that offered Compare.
    private static func why(_ rule: Int, _ here: FolderBill.Info, _ there: FolderBill.Info, _ differs: [BillJoin.Differ]) -> String {
        let why = reason(rule, here, there, differs)
        return rule > 2 && differs.contains(.account) ? "\(why) \(otherAccount)".trimmingCharacters(in: .whitespaces) : why
    }
    private static func reason(_ rule: Int, _ here: FolderBill.Info, _ there: FolderBill.Info, _ differs: [BillJoin.Differ]) -> String {
        switch rule {
        case 1, 2:
            return switch differs.first {
            case .account: "It has the number of that bill, but another account. Check it before you pay."
            case .sum: "It has the number of that bill, but another amount."
            case .day: "It has the number of that bill, but another day to pay by."
            case nil: "It names the number of that bill."
            }
        case BillJoin.copy: return "From the same sender, for the same amount and the same day to pay by."
        case BillJoin.settles: return "From the same sender, for the same amount."
        case BillJoin.paidTwice:
            let a = FolderBill.who(there.creditor.isEmpty ? there.payee : there.creditor)
            let b = FolderBill.who(here.creditor.isEmpty ? here.payee : here.creditor)
            let sameNorm = a.lowercased() != b.lowercased() && !BillSections.merchantKey(a).isEmpty && BillSections.merchantKey(a) == BillSections.merchantKey(b)
            return sameNorm
                ? "Names match after dropping legal suffixes (\(a) and \(b)). Amounts and day match, with no shared invoice number or PDF hash."
                : "The same amount, paid on the same day, from \(a) and \(b)."
        case 3: return "The same doctor on the same treatment day. Is this about the same treatment?"
        case 4:
            guard let s = [BillJoin.sum(here, there), BillJoin.sum(there, here)].compactMap(\.self).max(by: { !$0.ok && $1.ok }), let open = s.open else { return "" }
            return s.fees == 0 ? "From the same sender, for the same amount." : "From the same sender, and it adds up: \(BillJoin.plain(open)) + \(BillJoin.plain(s.fees)) is \(BillJoin.plain(open + s.fees))."
        default: return "It may follow this bill."
        }
    }

    /// The done event that says the bill of step `e` was paid, the newest, for Not paid after all.
    static func paidBy(_ e: FolderEntry, _ state: FolderState) -> FolderEntry? { state.paidBy(e) }
    /// The word that closed the bill `c`, or nil when it is open or when papers alone paid it, so that there is no word to take back.
    static func word(_ c: BillCase, _ state: FolderState) -> FolderEntry? { c.open || c.settledByPaper ? nil : state.bills.first { $0.0.id == c.id }.flatMap { paidBy($0.0, state) } }

    private static func paidWords(_ paid: Day?, _ today: Day) -> String {
        guard let paid else { return "Paid, you said" }
        return "Paid \(paid.day) \(months[paid.month - 1])\(paid.year == today.year ? "" : " \(paid.year)"), you said"
    }

    /// "Wednesday 30 December", with the year when it is not this year's.
    static func long(_ d: Day, _ today: Day) -> String { "\(weekdays[d.weekday - 1]) \(d.short)" + (d.year == today.year ? "" : " \(d.year)") }

    /// "189 euros 90" for the currencies with a word, "48.50 CHF" for the rest. Uses owner payable for split-share or insurer-pays-all bills.
    static func spokenAmount(_ i: FolderBill.Info) -> String? {
        let amt = i.isRefundFlow ? i.cashPaidShown : (i.isSplitShare || i.insurerPaysAll) ? i.ownerPayable : i.amount
        let cur = i.isRefundFlow ? i.cashPaidShownCurrency : (i.isSplitShare || i.insurerPaysAll) ? i.ownerPayableCurrency : i.currency
        if amt.isEmpty { return nil }
        guard let word = words[cur] else { return [amt, cur].filter { !$0.isEmpty }.joined(separator: " ") }
        let dot = amt.lastIndex(of: ".")
        let units = dot.map { String(amt[..<$0]) } ?? amt, cents = dot.map { String(amt[amt.index(after: $0)...]) } ?? ""
        let noun = units == "1" ? word.one : word.many
        return [units, noun, cents.isEmpty || cents.allSatisfy { $0 == "0" } ? nil : cents].compactMap(\.self).joined(separator: " ")
    }

    private static let words: [String: (one: String, many: String)] = ["EUR": ("euro", "euros"), "USD": ("dollar", "dollars"), "GBP": ("pound", "pounds"), "INR": ("rupee", "rupees")]
    private static let weekdays = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    private static let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
}

extension Folder {
    /// A PDF of the folder can hold its papers and mails.
    @MainActor func pdfUnderLock(_ store: Store) -> Bool { isHealth || !store.privates.covered(self).isEmpty }
}
