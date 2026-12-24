import Foundation

/// What a paper is, as the server's model says it (docs/design/bills-folder.md, "What a paper is"): a bill to pay, a direct debit, a paid
/// invoice, a receipt, or not a bill, with each field and the sentence it stands in. It reads the entries of kind `bill`, as `BillJoin` does,
/// each taking its own labels. Code keeps only what stands on the page: the amount among its amounts, the day among its days, the account
/// among its checked accounts, and every other value in its quote. No word list decides what a paper is. The cases are under `papers` in
/// `bills.json`, as on Android. The same as `BillPaper` of the Android app.
nonisolated enum BillPaper {
    static let kind = FolderEntry.Kind.bill
    /// A bill that has to be paid. The same word as the model's label.
    static let pay = "invoice"
    static let debit = BillJoin.debit
    static let paid = BillJoin.paid
    static let receipt = BillJoin.receipt
    static let other = BillJoin.notBill

    /// The kinds of paper, as the model labels them.
    static let kinds: Set = [pay, debit, paid, receipt, other]
    /// A paper that settles its case by itself: the money is taken or was already paid.
    static let settled: Set = [debit, paid, receipt]

    /// One value with the sentence it stands in. Blank when the model gave none.
    struct Field: Equatable, Sendable { var value = "", quote = "" }

    /// What the model said of one paper. `kind` is one of `kinds`, blank when it said nothing, `word` is the paper's own word for it.
    /// `payee` is who the money goes to or who was paid, `amount` what is owed or was paid, `due` the day to pay by or the day the money is
    /// taken, `paid` the day it was paid, `account` the account to pay into.
    struct Read: Equatable, Sendable {
        var kind = "", word = ""
        var payee = Field(), amount = Field(), currency = Field(), due = Field(), paid = Field(), account = Field(), number = Field(), reference = Field()
        /// Where the paper says that it can be paid. Used only when it is on the sender's own domain, see `BillSubs.url`.
        var link = Field()
        /// The day the paper gives for what it is: taken for a direct debit, paid for a receipt or a paid invoice, else the pay-by day.
        var day: String {
            switch kind {
            case BillJoin.debit: paid.value.isEmpty ? due.value : paid.value
            case BillJoin.receipt, BillJoin.paid: paid.value.isEmpty ? due.value : paid.value
            default: due.value
            }
        }
    }

    /// Appended statically after `BillJoin.reading`, so the prompt prefix stays byte-stable.
    static let reading = "For the same entries of kind bill, the paper's kind is one of invoice (a bill to pay), reminder (it asks again for an earlier bill), final (the last paper before collection, court or other steps), collector (an agency writes for the creditor), debit (money taken by direct debit), receipt (a payment was made), paid_invoice (an invoice already paid) or not_bill (not a bill: a statement, a contract, an advert or general terms). Give the paper's fields too, each with its own quote: " +
        "payee (who the money goes to, or who was paid), amount and currency (what is owed or what was paid, like 189.90 EUR), " +
        "due (the day it has to be paid, as YYYY-MM-DD), paid_day (the day it was paid, or for a debit the day the money is taken, as YYYY-MM-DD), " +
        "account (the account the money is paid into), number (the invoice number), reference (what a transfer has to state), pay_url (the web address where this bill can be paid, when it is printed). " +
        "For a debit or a receipt give the day as paid_day, and for a receipt also the number of the invoice it pays when it is printed. " +
        "Copy every value sign by sign from one whole sentence, and give that sentence as its quote. Never work out a day or an amount, and give nothing that the paper does not say."

    /// The entries of kind `bill` of the paper `paper` that the checks of the reading kept.
    static func read(_ entries: [FolderEntry], paper: Int) -> Read {
        let mine = entries.filter { $0.kind == .bill && $0.mail == paper && $0.doubt == nil && !$0.gone }
        let what = mine.first { kinds.contains($0.label) }
        func field(_ label: String) -> Field { mine.first { $0.label == label && !$0.value.isBlank }.map { Field(value: $0.value.trimmingCharacters(in: .whitespaces), quote: $0.quote) } ?? Field() }
        return Read(kind: what?.label ?? "", word: what?.value.trimmingCharacters(in: .whitespaces) ?? "", payee: field("payee"), amount: field("amount"), currency: field("currency"),
                    due: field("due"), paid: field("paid_day"), account: field("account"), number: field("number"), reference: field("reference"), link: field("pay_url"))
    }

    /// True when `e`, a field of a paper, agrees with the sentence it quotes: its amount is one of the amounts there, its day one of the days
    /// there, its account one of the accounts there that check out, and every other value stands in it. The kind entry itself needs no value.
    static func right(_ e: FolderEntry, _ sent: Day = Day("1970-01-01")!, said: Bool? = nil) -> Bool {
        let said = said ?? e.said
        switch e.label {
        case let l where kinds.contains(l): return e.value.isEmpty || FolderCheck.find(e.quote, e.value) != nil || e.quote.range(of: e.value, options: .caseInsensitive) != nil
        case "amount", "paid": return FolderCheck.amount(e.value).map { FolderCheck.amounts(e.quote).contains($0) } ?? false
        case "due", "paid_day": return FolderCheck.named(e.value, e.quote, sent, said)
        case "account":
            let a = e.value.filter { $0.isLetter || $0.isNumber }.uppercased()
            return !a.isEmpty && BillRead.accounts(e.quote).good.contains(a)
        default: return FolderCheck.has(e.quote, e.value) || (!e.value.isEmpty && e.quote.range(of: e.value, options: .caseInsensitive) != nil)
        }
    }
}
