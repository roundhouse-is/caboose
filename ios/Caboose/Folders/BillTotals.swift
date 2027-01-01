import Foundation

/// The month line of Your bills (docs/design/bills-folder.md, slice 4): what is due and what was paid this month, per currency, each case once,
/// and only amounts that were checked. A bill whose amount did not agree with its paper is not counted, and the line says so. No budget, no
/// chart and no advice. The cases are under `totals` in `bills.json`, as on Android. Pure. The same as `BillTotals` of the Android app.
nonisolated enum BillTotals {
    /// The line under a case in Not counted while its paper waits for Compare.
    static let waiting = "Waiting for your answer: is this the same bill?"
    struct Money: Equatable, Sendable { let currency: String, cents: Int }

    /// `open` are the cases that are due by the end of the month, late ones from before it too, since they are still owed. `paid` are those the
    /// person marked paid in the month. `check` are the cases of both whose amount is not checked. `due` and `settled` add up the others.
    struct Month: Equatable, Sendable {
        let name: String, open: [BillCase], paid: [BillCase], check: [BillCase], waiting: [BillCase], due: [Money], settled: [Money]
        /// `waiting` are those that wait for an answer of the person: whether it is the same bill, or whether it is the one that was paid. Old bills of which nobody knows whether they are paid: not counted as due.
        let unknown: [BillCase]
        /// Those of `open` and `paid` that are sure but for the money of their sum, see `coin`. They stand by themselves, and are in neither `due` nor `settled`.
        let coinless: [BillCase]
        /// Insurer-covered portion excluded from owner debt/spend totals, per currency. Only populated when non-zero.
        var insurerRest: [Money] = []
        /// Expected insurer refunds waiting on paid-full bills, kept strictly separate from paid cash, per currency.
        var refundWaiting: [Money] = []
        /// Count of waiting refund-flow bills whose expected refund sum is not stated yet.
        var refundUnstatedCount: Int = 0
    }

    private static let months = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]

    static func month(_ cases: [BillCase], today: Day) -> Month {
        func here(_ d: Day) -> Int { d.year * 12 + d.month - (today.year * 12 + today.month) }
        func countedAmount(_ c: BillCase) -> String {
            c.info.isRefundFlow ? c.info.cashPaidShown : c.info.ownerPayable
        }
        func countedCurrency(_ c: BillCase) -> String {
            c.info.isRefundFlow ? c.info.cashPaidShownCurrency : c.info.ownerPayableCurrency
        }
        let all = cases.filter { c in c.open && !c.info.insurerPaysAll && !c.info.isRefundFlow && c.due.map { here($0) <= 0 } == true }, open = all.filter { !$0.unknown }
        let paid = cases.filter { c in
            guard !c.open, !c.info.insurerPaysAll, let d = c.paid, here(d) == 0 else { return false }
            return c.info.paper != BillPaper.debit || d <= today
        }
        // A bill to pay that nothing names, or whose insurer share is unstated/mismatched, stands under Have a look and in no sum.
        func sure(_ c: BillCase) -> Bool {
            !c.info.check && !c.info.unstatedShare && !c.info.shareCurrencyMismatch && cents(countedAmount(c)) != nil && c.compare == nil && !(c.open && BillsPage.nameless(c))
        }
        // Whether there is anything to pay is asked about an old bill too.
        let lone = all.filter { $0.unknown && $0.asked == nil && $0.compare == nil }, doubt = lone.filter { BillsPage.doubted($0.info) }
        func sum(_ l: [BillCase]) -> [Money] {
            Dictionary(grouping: l.filter { sure($0) && !countedCurrency($0).isEmpty }, by: { countedCurrency($0) }).sorted { $0.key < $1.key }.map { Money(currency: $0.key, cents: $0.value.reduce(0) { $0 + cents(countedAmount($1))! }) }
        }
        // A part counts in the month in which it was paid, also of a bill that is still open, and the last of a bill in that of its word.
        func parts(_ c: BillCase) -> [(day: Day?, cents: Int)] {
            guard let r = c.rest else { return [] }
            return r.paid.filter { !$0.credit }.map { (Day($0.day), $0.cents) } + (c.open || r.left == 0 ? [] : [(c.paid, r.left)])
        }
        let part = cases.filter { $0.rest != nil && sure($0) && !countedCurrency($0).isEmpty }.flatMap { c in parts(c).filter { p in p.day.map { here($0) == 0 } == true }.map { Money(currency: countedCurrency(c), cents: $0.cents) } }
        let settled = Dictionary(grouping: sum(paid.filter { $0.rest == nil }) + part, by: \.currency).sorted { $0.key < $1.key }.map { Money(currency: $0.key, cents: $0.value.reduce(0) { $0 + $1.cents }) }
        // Insurer rest (excluded) for split-share bills in this month and insurer-pays-all bills anchored to this month.
        let insurerAllMonth = cases.filter { c in
            c.info.insurerPaysAll && !c.info.currency.isEmpty && (c.due ?? c.paid ?? c.papers.compactMap(\.day).first).map { here($0) == 0 } == true
        }
        let insurerEntries = (open + paid + insurerAllMonth).compactMap { c -> Money? in
            guard c.info.hasInsurerRest, !c.info.currency.isEmpty, let restCents = cents(c.info.insurerRest), restCents > 0 else { return nil }
            return Money(currency: c.info.currency, cents: restCents)
        }
        let insurerRest = Dictionary(grouping: insurerEntries, by: \.currency).sorted { $0.key < $1.key }
            .map { Money(currency: $0.key, cents: $0.value.reduce(0) { $0 + $1.cents }) }
            .filter { $0.cents > 0 }
        // Expected refunds stay on their own waiting line until received, never netted against cash paid.
        let waitingRefundBills = cases.filter { $0.info.isRefundWaiting }
        let refundEntries = waitingRefundBills.compactMap { c -> Money? in
            let cur = c.info.refundCurrency.isEmpty ? c.info.cashPaidShownCurrency : c.info.refundCurrency
            guard c.info.refundState == FolderBill.refundExpected, !cur.isEmpty, let amt = cents(c.info.refundExpected), amt > 0 else { return nil }
            return Money(currency: cur, cents: amt)
        }
        let refundWaiting = Dictionary(grouping: refundEntries, by: \.currency).sorted { $0.key < $1.key }
            .map { Money(currency: $0.key, cents: $0.value.reduce(0) { $0 + $1.cents }) }
            .filter { $0.cents > 0 }
        let refundUnstatedCount = waitingRefundBills.count { c in
            c.info.refundState == FolderBill.refundUnstated || (cents(c.info.refundExpected) ?? 0) <= 0
        }
        return Month(name: months[today.month - 1], open: BillCases.order(open), paid: BillCases.order(paid), check: BillCases.order((open + paid).filter { !sure($0) && $0.compare == nil } + doubt), waiting: BillCases.order((open + paid).filter { $0.compare != nil } + all.filter { $0.unknown && ($0.asked != nil || $0.compare != nil) }), due: sum(open), settled: settled, unknown: BillCases.order(lone.filter { !BillsPage.doubted($0.info) }), coinless: BillCases.order((open + paid).filter { sure($0) && countedCurrency($0).isEmpty }), insurerRest: insurerRest, refundWaiting: refundWaiting, refundUnstatedCount: refundUnstatedCount)
    }

    /// "December: 234.89 EUR due, 211.85 EUR paid. 1 bill still needs a check, so it is not in this total." Nil when there is nothing to say.
    static func line(_ m: Month) -> String? { body(m).map { "\(m.name): \($0)" } }

    /// The line without the month, for the month page that already has the month as its title.
    static func body(_ m: Month) -> String? {
        let currencies = Set(m.due.map(\.currency) + m.settled.map(\.currency)).sorted()
        let sums = (currencies.map { c in
            [m.due.first { $0.currency == c }.map { "\(text($0)) due" }, m.settled.first { $0.currency == c }.map { "\(text($0)) paid" }].compactMap(\.self).joined(separator: ", ")
        } + m.coinless.map { "\(plain($0)) \($0.open ? "due" : "paid"), \(noCoin)" }).joined(separator: "; ")
        let n = m.check.count
        let unchecked = n == 0 ? nil : n == 1 ? "1 bill still needs a check, so it is not in this total." : "\(n) bills still need a check, so they are not in this total."
        let w = m.waiting.count
        let waits = w == 0 ? nil : w == 1 ? "1 bill is waiting for your answer, so it is not in this total." : "\(w) bills are waiting for your answer, so they are not in this total."
        let u = m.unknown.count
        let old = u == 0 ? nil : u == 1 ? "1 old bill may be paid already, so it is not in this total." : "\(u) old bills may be paid already, so they are not in this total."
        let restNote = m.insurerRest.isEmpty ? nil : "Insurer rest (excluded): \(m.insurerRest.map(text).joined(separator: "; "))."
        let refundNote = m.refundWaiting.isEmpty ? nil : "Refunds waiting (separate): \(m.refundWaiting.map(text).joined(separator: "; "))."
        let unstatedRefundNote = m.refundUnstatedCount == 0 ? nil : m.refundUnstatedCount == 1 ? "1 refund expected, sum not stated yet." : "\(m.refundUnstatedCount) refunds expected, sums not stated yet."
        let notes = [unchecked, waits, old, restNote, refundNote, unstatedRefundNote].compactMap(\.self)
        if sums.isEmpty && notes.isEmpty { return nil }
        return ((sums.isEmpty ? [] : ["\(sums)."]) + notes).joined(separator: " ")
    }

    static let noCoin = "currency not read"
    private static func plain(_ c: BillCase) -> String { text(Money(currency: "", cents: cents(c.info.amount) ?? 0)) }
    /// The row of a bill whose sum has no currency: "1,199.00, currency not read" and "Paid: Quill Books".
    static func coinless(_ c: BillCase) -> (sum: String, whose: String) { ("\(plain(c)), \(noCoin)", "\(c.open ? "To pay" : "Paid"): \(c.name)") }
    /// The currency of the bill `i`, or when nothing stands at its sum the one that is certain: the only one that the `texts` of its papers name, and
    /// when they name none the only one of all the `others` of its company. Blank when nobody can say it. It is never guessed.
    static func coin(_ i: FolderBill.Info, _ texts: [String], _ others: [FolderBill.Info]) -> String {
        if !i.currency.isEmpty || cents(i.amount) == nil { return i.currency }
        let own = Set(texts.flatMap { $0.split(whereSeparator: \.isNewline) }.flatMap { Amounts.of(String($0)) }.compactMap(\.currency))
        if !own.isEmpty { return own.count == 1 ? own.first! : "" }
        let key = BillSections.payeeKey(i.payee), all = key.isEmpty ? [] : Set(others.filter { BillSections.payeeKey($0.payee) == key }.map(\.currency).filter { !$0.isEmpty })
        return all.count == 1 ? all.first! : ""
    }

    /// The amount of a bill in cents, from "1,250.00" or "84.00", or nil when it is not a plain number.
    static func cents(_ amount: String) -> Int? {
        let s = amount.replacingOccurrences(of: ",", with: "")
        guard s.wholeMatch(of: /[0-9]+(\.[0-9]{1,2})?/) != nil else { return nil }
        let parts = s.split(separator: ".", omittingEmptySubsequences: false)
        guard let units = Int(parts[0]) else { return nil }
        let fraction = parts.count > 1 ? String(parts[1]).padding(toLength: 2, withPad: "0", startingAt: 0) : "00"
        return units * 100 + (Int(fraction) ?? 0)
    }

    /// The `amount` of a bill with its `currency` as it is shown, or as the paper has it when it is no plain number.
    static func shown(_ amount: String, _ currency: String) -> String {
        if amount.contains("."), let c = cents(amount) { return text(.init(currency: currency, cents: c)) }
        return [amount, currency].filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// "1,250.00 EUR": thousands apart by a comma, two decimals, then the currency when there is one.
    static func text(_ m: Money) -> String {
        let units = String(m.cents / 100), grouped = stride(from: units.count, to: 0, by: -3).reversed().map { end -> String in
            let chars = Array(units); return String(chars[max(0, end - 3)..<end])
        }.joined(separator: ",")
        return ["\(grouped).\(String(format: "%02d", m.cents % 100))", m.currency].filter { !$0.isEmpty }.joined(separator: " ")
    }
}
