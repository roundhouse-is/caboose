import Foundation

/// One payment case of Your bills: a debt with one payee, one amount now, one pay-by day and one state. `id` is the step of the bill that it
/// comes from. The account, the reference and the code are not here: they are in the bill card that Pay opens.
nonisolated struct BillCase: Equatable, Identifiable, Sendable {
    /// The light beside the words of a state. Always with words; red only for what is late.
    enum Lamp: String, Sendable { case off = "", amber, red, green }
    let id: Int, info: FolderBill.Info, due: Day?, paid: Day?, open: Bool
    let name: String, amount: String, payBy: String, state: String, lamp: Lamp, spoken: String
    /// The section it is drawn in and how it came there, see `BillSections`.
    var section = BillSections.oneOff, how = BillSections.rule
    /// Whose account the bill is paid to, when that is not the creditor named in `name`: a billing service. Blank otherwise.
    var paidTo = ""
}

/// Your bills, one case per bill (docs/design/bills-folder.md, slice 2): what a row shows, its state and lamp, the order of a section and To pay
/// next. Drawn from the folder's bills alone, never from a model. The cases are under `cases` in bills.json, which both apps are held to. Pure.
/// The same as `BillCases` of the Android app.
nonisolated enum BillCases {
    /// Bills due in this many days or fewer are due soon.
    private static let soon = 3

    /// The case of the bill `info` of step `id`, which the person said was paid on `paid`, or that is still open when that is nil.
    static func `case`(_ id: Int, _ info: FolderBill.Info, paid: Day?, today: Day, open: Bool? = nil, pick: BillSections.Pick? = nil) -> BillCase {
        let pick = pick ?? BillSections.of(info, "")
        let open = open ?? (paid == nil)
        let due = info.due.isEmpty ? nil : Day(info.due)
        let name = !info.creditor.isEmpty ? info.creditor : info.payee.isEmpty ? "A bill" : info.payee
        let paidTo = !info.creditor.isEmpty && BillSections.payeeKey(info.creditor) != BillSections.payeeKey(info.payee) ? info.payee : ""
        let amount = [info.amount, info.currency].filter { !$0.isEmpty }.joined(separator: " ")
        let left = due.map { today.days(to: $0) }
        let state: String, said: String, lamp: BillCase.Lamp
        if !open {
            (state, said, lamp) = (paidWords(paid, today), paidWords(paid, today), .green)
        } else if let left, let due, left <= soon {
            if left < 0 {
                let n = -left, words = "Late, \(n) \(n == 1 ? "day" : "days")"
                (state, said, lamp) = (words, words, .red)
            } else if left == 0 {
                (state, said, lamp) = ("Due today", "Due today", .amber)
            } else {
                (state, said, lamp) = ("Due \(FolderBill.day(due, today))", "Due \(long(due, today))", .amber)
            }
        } else {
            (state, said, lamp) = ("To pay", "To pay", .off)
        }
        let payBy: String, payBySaid: String?
        if !open { (payBy, payBySaid) = ("", nil) }
        else if let due, let left {
            (payBy, payBySaid) = left == 0 ? ("Pay by today", "Pay by today.") : ("Pay by \(FolderBill.day(due, today))", "Pay by \(long(due, today)).")
        } else { (payBy, payBySaid) = ("No pay-by day", "No pay-by day.") }
        let spoken = ["\(name).", "\(said).", spokenAmount(info).map { "\($0)." }, payBySaid].compactMap(\.self).joined(separator: " ")
        return BillCase(id: id, info: info, due: due, paid: paid, open: open, name: name, amount: amount, payBy: payBy, state: state, lamp: lamp, spoken: spoken, section: pick.section, how: pick.how, paidTo: paidTo)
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

    /// To pay next: open cases with a pay-by day, soonest first, late ones included, `most` at most.
    static func next(_ cases: [BillCase], _ most: Int) -> [BillCase] {
        Array(cases.filter { $0.open && $0.due != nil }.sorted { ($0.due!, $0.id) < ($1.due!, $1.id) }.prefix(most))
    }

    /// The cases of a folder: each bill whose step is not taken out. A bill whose step is no longer open was paid, on the day the person said so.
    static func of(_ state: FolderState, zone: TimeZone, today: Day) -> [BillCase] {
        let open = Set(state.stepCards.map(\.id))
        return state.bills.map { e, info in
            let isOpen = open.contains(e.id)
            let paid = isOpen ? nil : paidBy(e, state).map { Day($0.at, zone) }
            return `case`(e.id, info, paid: paid, today: today, open: isOpen, pick: BillSections.of(info, state.mails.first { $0.id == e.mail }?.text ?? ""))
        }
    }

    /// The done event that says the bill of step `e` was paid, the newest, for Not paid after all.
    static func paidBy(_ e: FolderEntry, _ state: FolderState) -> FolderEntry? {
        state.timeline.filter { $0.kind == .event && $0.label == FolderEntry.done && !$0.gone && $0.words == FolderState.did(e.words) && $0.at >= e.at }.max { $0.at < $1.at }
    }

    private static func paidWords(_ paid: Day?, _ today: Day) -> String {
        guard let paid else { return "Paid, you said" }
        return "Paid \(paid.day) \(months[paid.month - 1])\(paid.year == today.year ? "" : " \(paid.year)"), you said"
    }

    /// "Wednesday 30 December", with the year when it is not this year's.
    static func long(_ d: Day, _ today: Day) -> String { "\(weekdays[d.weekday - 1]) \(d.short)" + (d.year == today.year ? "" : " \(d.year)") }

    /// "189 euros 90" for the currencies with a word, "48.50 CHF" for the rest.
    static func spokenAmount(_ i: FolderBill.Info) -> String? {
        if i.amount.isEmpty { return nil }
        guard let word = words[i.currency] else { return [i.amount, i.currency].filter { !$0.isEmpty }.joined(separator: " ") }
        let dot = i.amount.lastIndex(of: ".")
        let units = dot.map { String(i.amount[..<$0]) } ?? i.amount, cents = dot.map { String(i.amount[i.amount.index(after: $0)...]) } ?? ""
        let noun = units == "1" ? word.one : word.many
        return [units, noun, cents.isEmpty || cents.allSatisfy { $0 == "0" } ? nil : cents].compactMap(\.self).joined(separator: " ")
    }

    private static let words: [String: (one: String, many: String)] = ["EUR": ("euro", "euros"), "USD": ("dollar", "dollars"), "GBP": ("pound", "pounds")]
    private static let weekdays = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    private static let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
}
