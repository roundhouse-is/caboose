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

    /// The fields that a paper may give, besides its kind.
    static let fields = ["payee", "billed_to", "amount", "currency", "due", "paid_day", "account", "number", "reference", "pay_url"]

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
        /// Who has to pay the paper, as it names them.
        var billedTo = Field()
        /// The model called it paid, and the paper speaks against that, see `BillUnpaid`. So it is one to pay, and the person is asked.
        var doubted = false
        /// Verified insurer, partial-share and refund-expected fields read from the paper (and linked covering mail, when present).
        var insurer = BillInsurer.Read()
        /// The day the paper gives for what it is: taken for a direct debit, paid for a receipt or a paid invoice, else the pay-by day.
        var day: String {
            switch kind {
            case BillJoin.debit: paid.value.isEmpty ? due.value : paid.value
            case BillJoin.receipt, BillJoin.paid: paid.value.isEmpty ? due.value : paid.value
            default: due.value
            }
        }
    }

    /// Appended statically after `BillJoin.reading`, so the prompt prefix stays byte-stable. The fields are keys of the one entry of the paper,
    /// which is how models answer: asked for an entry of its own for each field, they gave the keys all the same.
    static let reading = "The entry that says what the paper is has the fields of the paper as keys of its own, beside value: " +
        "payee (the name of the company or person that wrote the bill and gets the money, or was paid, the name alone without an address), billed_to (the name of the company or person that has to pay it, the name alone), " +
        "amount and currency (what is owed or what was paid, with tax, like 189.90 EUR), due (the day it has to be paid, as YYYY-MM-DD), paid_day (the day it was paid, or for a debit the day the money is taken, as YYYY-MM-DD), " +
        "account (the bank account the money is paid into, never a card), number (the invoice number of the paper, or of the bill it asks for again or that was paid, never a customer, contract or account number), reference (what a transfer has to state), " +
        "pay_url (the web address where this bill can be paid, when it is printed). Copy every value from the paper. Never work out a day or an amount, and give nothing that the paper does not say."

    /// The number in `mails` of the paper that the entry `o` is about, which the model gave for the one with the number `n`: a mail and its papers
    /// are read as one, and what is said for the mail belongs to the paper of it on which more of the fields stand.
    static func home(_ o: JSON, _ n: Int, _ mails: [FolderMail], _ sent: Day) -> Int {
        let m = mails[n], papers = m.isPaper ? [] : mails.indices.filter { mails[$0].part == m.id }
        func stand(_ x: FolderMail) -> Int {
            (fields.filter { $0 != "currency" } + ["value"]).count { k in
                guard let v = o[k]?.word?.trimmingCharacters(in: .whitespacesAndNewlines), !v.isEmpty else { return false }
                return place(k == "value" ? pay : k, v, x.text, sent) != nil
            }
        }
        guard !papers.isEmpty, let best = papers.map({ ($0, stand(mails[$0])) }).max(by: { ($0.1, -$0.0) < ($1.1, -$1.0) }), best.1 > stand(m) else { return n }
        return best.0
    }

    /// The words of the paper or mail `m` and of the `mails` that it belongs with: an invoice and the mail that brought it are read as one.
    static func together(_ m: FolderMail, _ mails: [FolderMail]) -> String {
        ([m] + mails.filter { $0.id != m.id && ($0.part == m.id || $0.id == m.part) }).map(\.text).joined(separator: "\n")
    }

    /// The entry `o` of a paper as the checks take it, and after it its `keys`. The word of the paper often stands beside the sentence that was
    /// quoted, so the line that has it is the quote then; a sentence that stands nowhere in `from`, the paper `together` with its mail, says nothing. A paper that was paid on a day after it came, `sent`, is one whose money is still to be taken.
    static func entries(_ o: JSON, _ text: String, _ sent: Day, from: String) -> [JSON] {
        func s(_ k: String) -> String { (o[k]?.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        let asked = s("label").lowercased(), said = asked == FolderBill.pay ? pay : asked
        guard kinds.contains(said) || BillJoin.what.contains(said) else { return [o] + keys(o, text, sent) }
        let word = s("value"), quote = s("quote"), day = String(s("paid_day").prefix(10))
        let later = said == paid && FolderCheck.date(day).map { $0 > sent } == true && place("paid_day", day, text, sent) != nil
        let stands = FolderCheck.find(quote, word) != nil || quote.range(of: word, options: .caseInsensitive) != nil
        let line = word.isEmpty || FolderCheck.find(from, quote) == nil || stands && FolderCheck.find(text, quote) != nil ? nil : place(said, word, text, sent)
        if line == nil, !stands, !later, kinds.contains(said), said != other, !quote.isEmpty {
            let here = FolderCheck.find(text, quote) != nil ? quote : FolderCheck.find(from, quote) == nil ? nil : ["number", "amount"].lazy.compactMap { k in s(k).isEmpty ? nil : place(k, s(k), text, sent) }.first
            if let here {
                return [.object((o.fields ?? []).filter { !["label", "value", "quote"].contains($0.key) } + [JSON.Field("label", .string(pay)), JSON.Field("value", .string("")), JSON.Field("quote", .string(here))])] + keys(o, text, sent)
            }
        }
        let own = (o.fields ?? []).filter { $0.key != "label" && (line == nil || $0.key != "quote") }
        return [.object(own + [JSON.Field("label", .string(later ? debit : said))] + (line.map { [JSON.Field("quote", .string($0))] } ?? []))] + keys(o, text, sent)
    }

    /// The fields that stand as keys on the entry `o` of a paper, each as an entry of its own with the line of `text` it stands in, for the same
    /// checks as any other entry. One that stands nowhere on the page is left out.
    private static func keys(_ o: JSON, _ text: String, _ sent: Day) -> [JSON] {
        let label = (o["label"]?.word ?? "").lowercased()
        guard !fields.contains(label), !BillInsurer.labels.contains(label), !BillJoin.amounts.contains(label), label != "earlier", let mail = o["mail"] else { return [] }
        return fields.filter { $0 != "currency" }.compactMap { k in
            guard let v = o[k]?.word?.trimmingCharacters(in: .whitespacesAndNewlines), !v.isEmpty, let line = place(k, v, text, sent) else { return nil }
            return .obj(("mail", mail), ("kind", .string(kind.rawValue)), ("label", .string(k)), ("value", .string(v)), ("quote", .string(line)))
        }
    }

    /// The line of `text` that says the value `v` of the field `label`, or the two lines when it runs over a line break. Of several, one that has
    /// nothing but words before it is as good as any other, so the first is taken; a day is taken from the last, where the terms of payment stand.
    static func place(_ label: String, _ v: String, _ text: String, _ sent: Day) -> String? {
        let lines = text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        func says(_ quote: String) -> Bool { quote.count <= most && (!names.contains(label) && !numbers.contains(label) || whole(v, quote, number: numbers.contains(label))) && right(FolderEntry(kind: kind, label: label, value: v, quote: quote, mail: 0, at: .distantPast), sent) }
        if let one = label == "due" ? lines.last(where: says) : lines.first(where: says) { return one }
        return zip(lines, lines.dropFirst()).lazy.map { "\($0)\n\($1)" }.first(where: says)
    }
    private static let most = 600
    private static let names: Set = ["payee", "billed_to", "pay_url"], numbers: Set = ["number", "reference"]
    /// True when `v` stands in `text` as whole words, and as a whole `number`: not 17 out of 2217 or 2026-17, and not Ann out of Annahme.
    static func whole(_ v: String, _ text: String, number: Bool = false) -> Bool {
        let w = v.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let first = w.first, let last = w.last else { return false }
        func sign(_ c: Character) -> Bool { c.isLetter || c.isNumber }
        let before = !sign(first) ? "" : #"(?<![\p{L}\p{N}])"# + (number ? #"(?<![\p{L}\p{N}][-/_])(?<!\p{N}\.)"# : "")
        let after = !sign(last) ? "" : #"(?![\p{L}\p{N}]"# + (number ? #"|[-/_][\p{L}\p{N}]|\.\p{N}"# : "") + ")"
        return text.range(of: before + NSRegularExpression.escapedPattern(for: w) + after, options: [.regularExpression, .caseInsensitive]) != nil
    }

    /// The entries of kind `bill` of the paper `paper` that the checks of the reading kept.
    static func read(_ entries: [FolderEntry], paper: Int, text: String = "", mail: Bool = false, related: Set<Int> = []) -> Read {
        let mine = entries.filter { $0.kind == .bill && $0.mail == paper && $0.doubt == nil && !$0.gone }
        let what = mine.first { kinds.contains($0.label) }
        func field(_ label: String) -> Field { mine.first { $0.label == label && !$0.value.isBlank }.map { Field(value: $0.value.trimmingCharacters(in: .whitespaces), quote: $0.quote) } ?? Field() }
        let kind = what?.label ?? "", receipt = kind == BillJoin.receipt
        let quote = what?.quote ?? "", words = receipt || BillUnpaid.speaks(quote) ? quote : ""
        let doubted = (receipt || kind == BillJoin.paid) && BillUnpaid.against(text, words, amount: BillMail.splitMoney(field("amount").value).amount, number: field("number").value, receipt: receipt, mail: mail)
        return Read(kind: doubted ? pay : kind, word: what?.value.trimmingCharacters(in: .whitespaces) ?? "", payee: field("payee"), amount: field("amount"), currency: field("currency"),
                    due: field("due"), paid: field("paid_day"), account: field("account"), number: field("number"), reference: field("reference"), link: field("pay_url"), billedTo: field("billed_to"), doubted: doubted,
                    insurer: BillInsurer.read(entries, paper: paper, related: related))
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
        case let l where BillInsurer.labels.contains(l): return BillInsurer.right(e)
        default: return FolderCheck.has(e.quote, e.value) || (!e.value.isEmpty && e.quote.range(of: e.value, options: .caseInsensitive) != nil)
        }
    }
}
