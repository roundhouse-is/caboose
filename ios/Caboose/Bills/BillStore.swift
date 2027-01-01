import Foundation
import SwiftData
import UserNotifications

/// What the bills in the saved chats say about the kept payees and their accounts. There is no second list: deleting a chat deletes what its bills said.
/// None of it goes to the server.
struct BillBook {
    struct Payee: Identifiable, Equatable { let name: String, account: String, last: Date, paid: Date?; var bills = 1; var id: String { "\(BillBook.key(name)) \(account)" } }
    let store: Store

    var all: [(entry: Entry, bill: Bill)] {
        let kind = Entry.Kind.bill.rawValue
        let found = (try? store.context.fetch(FetchDescriptor<Entry>(predicate: #Predicate { $0.kindName == kind }, sortBy: [SortDescriptor(\.created, order: .reverse)]))) ?? []
        return found.filter { $0.chat != nil }.compactMap { e in e.bill.map { (e, $0) } }
    }
    /// The same sender writes its name in more than one way.
    nonisolated static func key(_ name: String) -> String { String(name.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: nil).unicodeScalars.filter(CharacterSet.alphanumerics.contains)) }

    /// Only a kept payee counts. Old bills that went to the bank app stay kept; new ones only after Keep.
    static func payees(_ bills: [(entry: Entry, bill: Bill)]) -> [Payee] {
        bills.filter { $0.bill.isKept }.reduce(into: []) { out, b in
            guard let n = b.bill.payee.value, let a = b.bill.keptAccount else { return }
            let p = Payee(name: n, account: a, last: b.entry.created, paid: b.bill.paid)
            if let i = out.firstIndex(where: { $0.id == p.id }) { out[i].bills += 1 } else { out.append(p) }
        }
    }
    var payees: [Payee] { Self.payees(all) }

    /// Whether this payee and account were kept.
    func keeps(payee: String?, account: String?, excluding id: UUID? = nil) -> Bool {
        guard let payee, let account else { return false }
        let name = Self.key(payee)
        return all.contains { e, b in e.id != id && b.isKept && b.keptAccount == account && b.payee.value.map(Self.key) == name }
    }

    /// The account of the last bill of this sender, when this one was never used for it.
    func other(than b: Bill, _ id: UUID) -> String? {
        guard let name = b.payee.value.map(Self.key), let account = b.keptAccount else { return nil }
        let known = Self.payees(all.filter { $0.entry.id != id }).filter { Self.key($0.name) == name }
        return known.contains { BillCheck.bare($0.account) == BillCheck.bare(account) } ? nil : known.first?.account
    }
    /// When the same bill was marked as paid.
    func paid(_ b: Bill, _ id: UUID) -> Date? {
        all.first { e, o in
            e.id != id && o.paid != nil && o.keptAccount == b.keptAccount && (b.keptAccount != nil || o.payee.value.map(Self.key) == b.payee.value.map(Self.key)) && o.amount.value == b.amount.value && BillCheck.bare(o.reference.value ?? "") == BillCheck.bare(b.reference.value ?? "")
                // The rent has the same words each month.
                && (o.due.value == b.due.value || o.due.value == nil || b.due.value == nil)
        }?.bill.paid
    }
    /// What a bill said about its payee before it was forgotten.
    struct Forgot { let entry: UUID, keep: Bill.Keep?, forgotten: Bool }
    @discardableResult func forget(_ p: Payee) -> [Forgot] {
        var old: [Forgot] = []
        for (e, b) in all where b.keptAccount == p.account && b.payee.value.map(Self.key) == Self.key(p.name) {
            old.append(Forgot(entry: e.id, keep: b.keep, forgotten: b.forgotten))
            var b = b; b.forgotten = true; b.keep = .skipped; e.bill = b
        }
        try? store.context.save()
        return old
    }
    /// Undo of `forget`. A bill that was paid meanwhile stays paid, and what the person said to one since then stands.
    func back(_ old: [Forgot]) {
        let was = Dictionary(old.map { ($0.entry, $0) }) { a, _ in a }
        for (e, b) in all where b.forgotten && b.keep == .skipped { if let o = was[e.id] { var b = b; b.keep = o.keep; b.forgotten = o.forgotten; e.bill = b } }
        try? store.context.save()
    }
    /// The reminders that are still to come.
    func ahead(_ now: Date = .now) -> [Planned] {
        all.compactMap { e, b in
            if let ins = b.insurer, ins.unstatedShare || ins.shareCurrencyMismatch || ins.insurerPaysAll || ins.refundFlow { return nil }
            return b.reminder.flatMap { $0 > now ? BillBell.planned(e.id, b, $0) : nil }
        }
    }
}

/// The reminder of a bill. It comes on the iPhone alone. A locked iPhone hides its words unless the person set it to show them, and a medical
/// bill has no name and no amount.
enum BillBell {
    nonisolated static let front = "bill:"

    /// Two days before it is due at nine, else as late as there is still time. Without a date in a week.
    static func day(_ due: String?, now: Date = .now, calendar: Calendar = .current) -> Date {
        func nine(_ days: Int, _ from: Date) -> Date { calendar.date(byAdding: .day, value: days, to: calendar.date(bySettingHour: 9, minute: 0, second: 0, of: from)!)! }
        guard let d = BillCheck.date(due) else { return nine(7, now) }
        return [nine(-2, d), nine(-1, d), nine(0, d)].first { $0 > now } ?? nine(1, now)
    }
    /// "Water works, 84.20 EUR, due today", as it is on the day `at`. `hides`: it is a medical bill, or of Your health while the lock is on.
    /// When `linked` is set (from Your bills), it overrides any static snapshot on `b.insurer`.
    static func words(_ b: Bill, _ at: Day, hides: Bool = false, linked: FolderBill.Info? = nil) -> String {
        let due = b.due.value.flatMap { FolderCheck.date($0) }, hides = hides || b.medical == true
        if let linked {
            if linked.unstatedShare || linked.shareCurrencyMismatch { return hides ? "A bill is still open" : "Check who pays \(b.payee.value ?? "this bill")" }
            if linked.insurerPaysAll || linked.isRefundFlow { return "" }
            if linked.isSplitShare {
                let owner = BillTotals.shown(linked.ownerPayable, linked.ownerPayableCurrency)
                let base = MorningWords.bill(b.payee.value ?? "", owner, due, at, medical: hides)
                return hides ? base : "\(base). \(BillsPage.splitShortLine(linked))"
            }
        } else if let ins = b.insurer {
            if ins.unstatedShare || ins.shareCurrencyMismatch { return hides ? "A bill is still open" : "Check who pays \(b.payee.value ?? "this bill")" }
            if ins.insurerPaysAll || ins.refundFlow { return "" }
            if ins.isSplitShare {
                let owner = BillTotals.shown(ins.ownerShare, ins.ownerCurrency)
                let base = MorningWords.bill(b.payee.value ?? "", owner, due, at, medical: hides)
                if hides { return base }
                let whole = BillTotals.shown(ins.wholeBill, ins.ownerCurrency)
                return "\(base). Your part of \(whole). Insurer pays the rest."
            }
        }
        if due == nil, hides || (b.payee.value ?? "").isBlank && b.money == nil { return "A bill is still open" }
        return MorningWords.bill(b.payee.value ?? "", b.money ?? "", due, at, medical: hides)
    }
    static func planned(_ id: UUID, _ b: Bill, _ at: Date, hides: Bool = false, linked: FolderBill.Info? = nil) -> Planned {
        let name = front + id.uuidString
        return Planned(id: name, at: at, content: MorningBell.content(words(b, Day(at, .current), hides: hides, linked: linked), "", name, [name: b.due.value ?? ""]))
    }
    static func drop(_ id: UUID) {
        let name = [front + id.uuidString]
        Notices.center.drop(pending: name); Notices.center.drop(shown: name)
    }
}
