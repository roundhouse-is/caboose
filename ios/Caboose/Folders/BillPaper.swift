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

    /// The fields that a paper may give, besides its kind. Kept to the base fields in `reading` so `BillJoinTests` stays aligned.
    static let fields = ["payee", "billed_to", "amount", "currency", "due", "paid_day", "account", "number", "reference", "pay_url"]
    /// Insurer share, involvement and full-pay-then-refund fields extracted as keys on a bill entry (each <= 20 chars).
    static let insurerFields: Set<String> = [
        "total_amount", "owner_share", "share_currency", "share_quote", "insurer_involved", "insurer_name",
        "paid_full", "cash_paid", "cash_paid_currency", "refund_expected", "refund_currency", "refund_insurer", "refund_quote", "refund_state",
    ]
    /// All paper fields: base fields plus insurer fields.
    static let allFields: Set<String> = Set(fields).union(insurerFields)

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
        /// Whole bill sum when extracted separately from `amount`.
        var totalAmount = Field()
        /// Explicitly stated owner share (deductible, excess, Selbstbeteiligung, co-pay, retainer) and its verbatim quote. Never reused for refunds.
        var ownerShare = Field()
        /// Explicit currency of `ownerShare` as printed in `ownerShare`'s quote.
        var shareCurrency = Field()
        /// Verbatim sentence establishing insurer involvement or owner share (blank on refund-only papers).
        var shareQuote = ""
        /// True when the paper or mail indicates an insurer or third-party payer or clause is involved.
        var insurerInvolved = false
        /// Insurer company name when printed.
        var insurerName = Field()
        /// True only when `ownerShare` was explicitly stated and verified against its quote.
        var shareStated = false
        /// True when the text explicitly states the person paid the full bill upfront and expects a refund.
        var paidFull = false
        /// Full cash amount paid upfront when `paidFull` is true.
        var cashPaid = Field()
        /// Explicit currency of `cashPaid`.
        var cashPaidCurrency = Field()
        /// Expected refund amount from the insurer when explicitly stated. Never reused as `ownerShare`.
        var refundExpected = Field()
        /// Explicit currency of `refundExpected`.
        var refundCurrency = Field()
        /// Insurer name expected to pay the refund.
        var refundInsurer = Field()
        /// Verbatim sentence establishing the paid-full or refund expectation.
        var refundQuote = ""
        /// Refund state: blank, `FolderBill.refundExpected`, `FolderBill.refundUnstated`, or `FolderBill.refundReceived`.
        var refundState = ""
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

    /// Shared static wording for insurer involvement, explicit owner share (deductible, excess, Selbstbeteiligung, co-pay, retainer),
    /// and separate full-payment-then-refund extraction. Appended after `BillSubs.reading` in `FolderRead.entries` so the earlier prompt prefix stays byte-stable.
    /// Byte-for-byte identical with Android `BillPaper.INSURER_READING`.
    static let insurerReading = "When an insurer or third-party payer is involved, or the paper or mail mentions a deductible, excess, Selbstbeteiligung, co-pay or retainer, also give these keys on the bill entry when printed: " +
        "total_amount (the whole bill sum with tax, like 1840.00 EUR), " +
        "insurer_involved (true when an insurer or third-party payer is mentioned or a deductible, excess, Selbstbeteiligung, co-pay or retainer clause applies), " +
        "insurer_name (the insurer company name alone, without an address), " +
        "owner_share and share_currency (the person's own fixed amount to pay, like 150.00 EUR, ONLY when a sentence explicitly states that exact amount; never give a percentage, never calculate or guess a share, and never convert currency; leave out when no exact sum is stated), " +
        "share_quote (that exact whole sentence stating the insurer involvement or owner share, copied sign by sign). " +
        "When the person paid the full bill upfront and expects a refund from an insurer, keep refund facts separate and never put them in owner_share: " +
        "paid_full (true when the text explicitly states the bill was paid in full upfront), " +
        "cash_paid and cash_paid_currency (the full cash amount paid upfront, like 420.00 EUR), " +
        "refund_expected and refund_currency (the exact refund amount expected from the insurer, like 336.00 EUR, ONLY when explicitly stated; never calculate from a percentage), " +
        "refund_insurer (the insurer name expected to pay the refund), " +
        "refund_quote (that exact whole sentence stating the full payment or expected refund, copied sign by sign), " +
        "refund_state (expected when an exact refund sum is stated, unstated when a refund is expected with no stated sum, or received when the refund arrived)."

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
        guard kinds.contains(said) || BillJoin.what.contains(said) else { return [o] + keys(o, text, sent, from: from, effectiveKind: said) }
        let word = s("value"), quote = s("quote"), day = String(s("paid_day").prefix(10))
        let later = said == paid && FolderCheck.date(day).map { $0 > sent } == true && place("paid_day", day, text, sent) != nil
        let stands = FolderCheck.find(quote, word) != nil || quote.range(of: word, options: .caseInsensitive) != nil
        let line = word.isEmpty || FolderCheck.find(from, quote) == nil || stands && FolderCheck.find(text, quote) != nil ? nil : place(said, word, text, sent)
        if line == nil, !stands, !later, kinds.contains(said), said != other, !quote.isEmpty {
            let here = FolderCheck.find(text, quote) != nil ? quote : FolderCheck.find(from, quote) == nil ? nil : ["number", "amount"].lazy.compactMap { k in s(k).isEmpty ? nil : place(k, s(k), text, sent) }.first
            if let here {
                return [.object((o.fields ?? []).filter { !["label", "value", "quote"].contains($0.key) } + [JSON.Field("label", .string(pay)), JSON.Field("value", .string("")), JSON.Field("quote", .string(here))])] + keys(o, text, sent, from: from, effectiveKind: pay)
            }
        }
        let effectiveKind = later ? debit : said
        let own = (o.fields ?? []).filter { $0.key != "label" && (line == nil || $0.key != "quote") }
        return [.object(own + [JSON.Field("label", .string(effectiveKind))] + (line.map { [JSON.Field("quote", .string($0))] } ?? []))] + keys(o, text, sent, from: from, effectiveKind: effectiveKind)
    }

    /// The fields that stand as keys on the entry `o` of a paper, each as an entry of its own with the line of `text` it stands in, for the same
    /// checks as any other entry. One that stands nowhere on the page is left out. Insurer share and refund fields verify against `from`
    /// (the paper together with its mail) and preserve their exact verbatim quote.
    private static func keys(_ o: JSON, _ text: String, _ sent: Day, from: String, effectiveKind: String = "") -> [JSON] {
        let label = (o["label"]?.word ?? "").lowercased()
        guard !allFields.contains(label), !BillJoin.amounts.contains(label), label != "earlier", let mail = o["mail"] else { return [] }
        func s(_ k: String) -> String { (o[k]?.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        func emit(_ k: String, _ v: String, _ q: String) -> JSON {
            .obj(("mail", mail), ("kind", .string(kind.rawValue)), ("label", .string(k)), ("value", .string(v)), ("quote", .string(q)))
        }
        let base = fields.filter { $0 != "currency" }.compactMap { k -> JSON? in
            let v = s(k)
            guard !v.isEmpty, let line = place(k, v, text, sent) else { return nil }
            return emit(k, v, line)
        }
        let rawShareQuote = s("share_quote")
        let shareQuote = (!rawShareQuote.isEmpty && rawShareQuote.count <= most && FolderCheck.find(from, rawShareQuote) != nil) ? rawShareQuote : ""
        let rawRefundQuote = s("refund_quote")
        let refundQuote = (!rawRefundQuote.isEmpty && rawRefundQuote.count <= most && FolderCheck.find(from, rawRefundQuote) != nil) ? rawRefundQuote : ""
        let rawMainQuote = s("quote")
        let mainQuote = (!rawMainQuote.isEmpty && rawMainQuote.count <= most && FolderCheck.find(from, rawMainQuote) != nil) ? rawMainQuote : ""
        let paidFullRaw = trues.contains(s("paid_full").lowercased()) && !refundQuote.isEmpty
        // Only paid-full or settled papers may enter the refund flow.
        let canRefund = paidFullRaw || settled.contains(effectiveKind)
        var extra: [JSON] = []

        let rawTotal = s("total_amount")
        if !rawTotal.isEmpty {
            let q = (!mainQuote.isEmpty && verifyMoneyInQuote(rawTotal, mainQuote)) ? mainQuote : (place("total_amount", rawTotal, text, sent) ?? place("total_amount", rawTotal, from, sent))
            if let q { extra.append(emit("total_amount", rawTotal, q)) }
        }
        let rawBool = s("insurer_involved").lowercased()
        if bools.contains(rawBool) {
            let q: String = {
                if !shareQuote.isEmpty { return shareQuote }
                if !refundQuote.isEmpty { return refundQuote }
                // Do not fall back to mainQuote when share_quote or refund_quote was supplied and failed verification.
                if rawShareQuote.isEmpty, rawRefundQuote.isEmpty { return mainQuote }
                return ""
            }()
            if !q.isEmpty { extra.append(emit("insurer_involved", trues.contains(rawBool) ? "true" : "false", q)) }
        }
        let rawInsurerName = s("insurer_name")
        if !rawInsurerName.isEmpty {
            let q = [shareQuote, mainQuote, refundQuote].first { !$0.isEmpty && whole(rawInsurerName, $0) } ?? place("insurer_name", rawInsurerName, from, sent)
            if let q { extra.append(emit("insurer_name", rawInsurerName, q)) }
        }
        let rawShare = s("owner_share")
        if !rawShare.isEmpty, !shareQuote.isEmpty {
            let hint = s("share_currency")
            if verifyMoneyInQuote(rawShare, shareQuote, allowZero: true, currencyHint: hint) {
                let cur = currencyOfField(rawShare, hint: hint, in: shareQuote)
                let stored = (!cur.isEmpty && currencyFrom(rawShare).isEmpty) ? "\(rawShare) \(cur)" : rawShare
                extra.append(emit("owner_share", stored, shareQuote))
                if !cur.isEmpty { extra.append(emit("share_currency", cur, shareQuote)) }
            }
        }
        if canRefund {
            if paidFullRaw {
                extra.append(emit("paid_full", "true", refundQuote))
            }
            let rawCash = s("cash_paid")
            if !rawCash.isEmpty {
                let hint = s("cash_paid_currency")
                if let q = [refundQuote, paidFullRaw ? mainQuote : ""].first(where: { !$0.isEmpty && verifyMoneyInQuote(rawCash, $0, allowZero: false, currencyHint: hint) }) {
                    let cur = currencyOfField(rawCash, hint: hint, in: q)
                    let stored = (!cur.isEmpty && currencyFrom(rawCash).isEmpty) ? "\(rawCash) \(cur)" : rawCash
                    extra.append(emit("cash_paid", stored, q))
                    if !cur.isEmpty { extra.append(emit("cash_paid_currency", cur, q)) }
                }
            }
            var validRefund = false
            let rawRefund = s("refund_expected")
            if !rawRefund.isEmpty, !refundQuote.isEmpty {
                let hint = s("refund_currency")
                if verifyMoneyInQuote(rawRefund, refundQuote, allowZero: false, currencyHint: hint) {
                    let cur = currencyOfField(rawRefund, hint: hint, in: refundQuote)
                    let stored = (!cur.isEmpty && currencyFrom(rawRefund).isEmpty) ? "\(rawRefund) \(cur)" : rawRefund
                    extra.append(emit("refund_expected", stored, refundQuote))
                    if !cur.isEmpty { extra.append(emit("refund_currency", cur, refundQuote)) }
                    validRefund = true
                }
            }
            let rawRefundInsurer = s("refund_insurer")
            if !rawRefundInsurer.isEmpty {
                let q = [refundQuote, mainQuote].first { !$0.isEmpty && whole(rawRefundInsurer, $0) } ?? place("refund_insurer", rawRefundInsurer, from, sent)
                if let q { extra.append(emit("refund_insurer", rawRefundInsurer, q)) }
            }
            let rawRefundState = s("refund_state").lowercased()
            if !refundQuote.isEmpty {
                let state: String = {
                    if rawRefundState == FolderBill.refundReceived { return FolderBill.refundReceived }
                    if validRefund { return FolderBill.refundExpected }
                    if paidFullRaw || rawRefundState == FolderBill.refundUnstated { return FolderBill.refundUnstated }
                    return ""
                }()
                if !state.isEmpty { extra.append(emit("refund_state", state, refundQuote)) }
            }
        }
        return base + extra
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
    private static let names: Set = ["payee", "billed_to", "pay_url", "insurer_name", "refund_insurer"], numbers: Set = ["number", "reference"]
    private static let trues: Set<String> = ["true", "yes"]
    private static let bools: Set<String> = ["true", "yes", "false", "no"]
    private static let quoteMoney = Finder(#"\d[\d.,'\u00a0]*"#)
    private static let leadingMinus = Finder(#"^\s*(?:(?:[A-Za-z]{1,4}\.?|[€£$₹])\s*)?[-−]\s*\d"#)
    private static let percentValue = Finder(#"(?i)%|\b(?:percent|per\s+cent|prozent|pourcent|pct)\b|v\.\s*h\.(?![\p{L}\p{N}])|vom\s+hundert\b"#)
    private static let percentAfter = Finder(#"(?i)^\s*(?:%|percent\b|per\s+cent\b|prozent\b|pourcent\b|pct\b|v\.\s*h\.(?![\p{L}\p{N}])|vom\s+hundert\b)"#)
    private static let isoCurrencies: Set<String> = [
        "EUR", "USD", "GBP", "CHF", "INR", "JPY", "CAD", "AUD", "NZD",
        "SEK", "NOK", "DKK", "PLN", "CZK", "HUF", "RON", "BGN", "HRK",
        "RSD", "TRY", "CNY", "HKD", "SGD", "KRW", "MXN", "BRL", "ZAR",
        "ILS", "AED", "SAR",
    ]
    private static let isoAlt = "EUR|USD|GBP|CHF|INR|JPY|CAD|AUD|NZD|SEK|NOK|DKK|PLN|CZK|HUF|RON|BGN|HRK|RSD|TRY|CNY|HKD|SGD|KRW|MXN|BRL|ZAR|ILS|AED|SAR"
    private static let currencyToken = "(?:(?:\(isoAlt)|(?i:euros?))(?![\\p{L}\\p{N}])|(?i:s?fr\\.|rs\\.)(?![\\p{L}]))"
    private static let currencyWord = Finder("(?<![\\p{L}\\p{N}])(?:\(currencyToken))|[€£$₹]")
    private static let currencyStart = Finder("^(?:(?:\(currencyToken))|[€£$₹])")
    private static let currencyEnd = Finder("(?:(?<![\\p{L}\\p{N}])(?:(?:\(isoAlt)|(?i:euros?))|(?i:s?fr\\.|rs\\.))|[€£$₹])$")
    private static let leadingEdge = CharacterSet(charactersIn: " \t\u{00a0}([:-,\r\n")
    private static let trailingEdge = CharacterSet(charactersIn: " \t\u{00a0})]:;,!?\r\n")
    private static let moneyTrailing = CharacterSet(charactersIn: ".,'\u{00a0}")
    private static let nearTrimAfter = CharacterSet(charactersIn: " \t\u{00a0}([")
    private static let nearTrimBefore = CharacterSet(charactersIn: " \t\u{00a0})]")

    /// Canonical ISO-4217 currency code for uppercase ISO codes, dot-terminated abbreviations, and symbols, else blank.
    /// Short forms (`Fr.`, `SFr.`, `Rs.`) require a trailing dot so ordinary words like "for", "try" or German "Fr" are never read as currencies.
    static func currencyCode(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: leadingEdge).trimmingCharacters(in: trailingEdge)
        guard !trimmed.isEmpty else { return "" }
        let hasDot = trimmed.hasSuffix(".")
        let core = trimmed.trimmingCharacters(in: CharacterSet(charactersIn: "."))
        guard !core.isEmpty else { return "" }
        let upper = core.uppercased()
        if isoCurrencies.contains(upper), core == upper { return upper }
        switch (core, upper, hasDot) {
        case ("€", _, _): return "EUR"
        case (_, "EURO", _), (_, "EUROS", _): return "EUR"
        case ("£", _, _): return "GBP"
        case ("$", _, _): return "USD"
        case ("₹", _, _): return "INR"
        case (_, "RS", true): return "INR"
        case (_, "FR", true), (_, "SFR", true): return "CHF"
        default: return ""
        }
    }

    static func currencyFrom(_ raw: String) -> String {
        let ns = raw as NSString
        for r in currencyWord.places(raw) {
            let code = currencyCode(ns.substring(with: r))
            if !code.isEmpty { return code }
        }
        return ""
    }

    static func currenciesInQuote(_ quote: String) -> Set<String> {
        let ns = quote as NSString
        var out: Set<String> = []
        for r in currencyWord.places(quote) {
            let code = currencyCode(ns.substring(with: r))
            if !code.isEmpty { out.insert(code) }
        }
        return out
    }

    static func currencyInQuote(_ cur: String, _ quote: String) -> Bool {
        let target = currencyCode(cur)
        guard !target.isEmpty else { return false }
        return currenciesInQuote(quote).contains(target)
    }

    static func currencyNear(_ quote: String, _ range: NSRange) -> String {
        let ns = quote as NSString
        let afterStart = NSMaxRange(range)
        let afterLen = min(8, max(0, ns.length - afterStart))
        let after = afterLen > 0 ? ns.substring(with: NSRange(location: afterStart, length: afterLen)).trimmingStart(nearTrimAfter) : ""
        if let m = currencyStart.places(after).first {
            let code = currencyCode((after as NSString).substring(with: m))
            if !code.isEmpty { return code }
        }
        let beforeStart = max(0, range.location - 8)
        let beforeLen = max(0, range.location - beforeStart)
        let before = beforeLen > 0 ? ns.substring(with: NSRange(location: beforeStart, length: beforeLen)).trimmingEnd(nearTrimBefore) : ""
        if let m = currencyEnd.places(before).first {
            return currencyCode((before as NSString).substring(with: m))
        }
        return ""
    }

    static func currencyOfField(_ rawValue: String, hint: String, in quote: String) -> String {
        let fromVal = currencyFrom(rawValue)
        if !fromVal.isEmpty { return fromVal }
        let fromHint = currencyCode(hint)
        if !fromHint.isEmpty { return fromHint }
        guard let parsed = FolderCheck.amount(rawValue) else { return "" }
        let ns = quote as NSString
        for r in quoteMoney.places(quote) {
            let token = ns.substring(with: r)
            let after = ns.substring(from: NSMaxRange(r))
            guard FolderCheck.amount(token) == parsed, !percentAfter.hit(after) else { continue }
            let near = currencyNear(quote, r)
            if !near.isEmpty { return near }
        }
        return ""
    }

    /// Normalizes a single money token extracted from `raw`, stripping trailing punctuation so `"150.00 EUR."` yields `"150.00"`.
    static func normalizeMoney(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !leadingMinus.hit(trimmed), FolderCheck.amounts(trimmed).count == 1,
              let r = quoteMoney.places(trimmed).first else { return "" }
        let token = (trimmed as NSString).substring(with: r).trimmingEnd(moneyTrailing)
        return BillMail.normalizeAmount(token) ?? ""
    }

    /// Verifies that `rawValue` is a single non-negative, non-percentage amount appearing in `quote`
    /// (never followed by `%`/`percent`/`per cent`/`Prozent`/`pourcent`/`v. H.`/`vom Hundert`), with no currency contradicting the quote or hint.
    static func verifyMoneyInQuote(_ rawValue: String, _ quote: String, allowZero: Bool = true, currencyHint: String = "") -> Bool {
        let trimmed = rawValue.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !quote.isBlank, !leadingMinus.hit(trimmed), !percentValue.hit(trimmed) else { return false }
        let nums = FolderCheck.amounts(trimmed)
        guard nums.count == 1, let parsed = nums.first else { return false }
        if allowZero ? parsed < 0 : parsed <= 0 { return false }
        let ns = quote as NSString
        let matches = quoteMoney.places(quote).filter { r in
            let token = ns.substring(with: r)
            let after = ns.substring(from: NSMaxRange(r))
            return FolderCheck.amount(token) == parsed && !percentAfter.hit(after)
        }
        guard !matches.isEmpty else { return false }
        let valCur = currencyFrom(trimmed)
        let rawHint = currencyHint.trimmingCharacters(in: .whitespacesAndNewlines)
        let hintCur = currencyCode(rawHint)
        if !rawHint.isEmpty, hintCur.isEmpty { return false }
        if !valCur.isEmpty, !hintCur.isEmpty, valCur != hintCur { return false }
        let rawCur = valCur.isEmpty ? hintCur : valCur
        if !rawCur.isEmpty {
            let nearCurs = matches.map { currencyNear(quote, $0) }.filter { !$0.isEmpty }
            if !nearCurs.isEmpty {
                if !nearCurs.contains(rawCur) { return false }
            } else if currenciesInQuote(quote) != [rawCur] {
                return false
            }
        }
        return true
    }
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
    static func read(_ entries: [FolderEntry], paper: Int, text: String = "", mail: Bool = false) -> Read {
        let mine = entries.filter { $0.kind == .bill && $0.mail == paper && $0.doubt == nil && !$0.gone }
        let what = mine.first { kinds.contains($0.label) }
        func field(_ label: String) -> Field { mine.first { $0.label == label && !$0.value.isBlank }.map { Field(value: $0.value.trimmingCharacters(in: .whitespaces), quote: $0.quote) } ?? Field() }
        let kind = what?.label ?? "", receipt = kind == BillJoin.receipt
        let quote = what?.quote ?? "", words = receipt || BillUnpaid.speaks(quote) ? quote : ""
        let doubted = (receipt || kind == BillJoin.paid) && BillUnpaid.against(text, words, amount: BillMail.splitMoney(field("amount").value).amount, number: field("number").value, receipt: receipt, mail: mail)
        let effectiveKind = doubted ? pay : kind

        let totalAmount = field("total_amount")
        let rawOwnerShare = field("owner_share")
        let rawShareCur = field("share_currency")
        let rawInsurerInvolved = field("insurer_involved")
        let insurerName = field("insurer_name")
        let rawPaidFull = field("paid_full")
        let rawCashPaid = field("cash_paid")
        let rawCashCur = field("cash_paid_currency")
        let rawRefundExpected = field("refund_expected")
        let rawRefundCur = field("refund_currency")
        let rawRefundInsurer = field("refund_insurer")
        let rawRefundState = field("refund_state")
        let rawShareQuote = field("share_quote")
        let rawRefundQuote = field("refund_quote")

        let paidFull = !doubted && trues.contains(rawPaidFull.value.lowercased()) && !rawPaidFull.quote.isBlank
        let canRefund = !doubted && (paidFull || settled.contains(effectiveKind))
        let refundValid = canRefund && !rawRefundExpected.value.isEmpty && verifyMoneyInQuote(rawRefundExpected.value, rawRefundExpected.quote, allowZero: false, currencyHint: rawRefundCur.value)
        let refundExpected = refundValid ? rawRefundExpected : Field()
        let refundCurrency = refundValid ? Field(value: currencyOfField(rawRefundExpected.value, hint: rawRefundCur.value, in: rawRefundExpected.quote), quote: rawRefundExpected.quote) : Field()
        let cashValid = canRefund && !rawCashPaid.value.isEmpty && verifyMoneyInQuote(rawCashPaid.value, rawCashPaid.quote, allowZero: false, currencyHint: rawCashCur.value)
        let cashPaid = cashValid ? rawCashPaid : Field()
        let cashPaidCurrency = cashValid ? Field(value: currencyOfField(rawCashPaid.value, hint: rawCashCur.value, in: rawCashPaid.quote), quote: rawCashPaid.quote) : Field()
        let explicitRefundState = rawRefundState.value.lowercased()
        let refundState: String = {
            guard canRefund else { return "" }
            if explicitRefundState == FolderBill.refundReceived, !rawRefundState.quote.isEmpty { return FolderBill.refundReceived }
            if refundValid { return FolderBill.refundExpected }
            if paidFull || (explicitRefundState == FolderBill.refundUnstated && !rawRefundState.quote.isEmpty) { return FolderBill.refundUnstated }
            return ""
        }()
        let validRefundQuote = (!rawRefundQuote.value.isEmpty && FolderCheck.find(rawRefundQuote.quote, rawRefundQuote.value) != nil) ? rawRefundQuote.quote : ""
        let refundQuote = canRefund ? ([refundExpected.quote, rawRefundState.quote, rawPaidFull.quote, validRefundQuote].first { !$0.isEmpty } ?? "") : ""
        let refundInsurer = canRefund ? rawRefundInsurer : Field()
        let isRefundFlow = canRefund && (paidFull || !refundState.isEmpty)

        let shareValid = !isRefundFlow && !rawOwnerShare.value.isEmpty && verifyMoneyInQuote(rawOwnerShare.value, rawOwnerShare.quote, allowZero: true, currencyHint: rawShareCur.value)
        let ownerShare = shareValid ? rawOwnerShare : Field()
        let shareCurrency = shareValid ? Field(value: currencyOfField(rawOwnerShare.value, hint: rawShareCur.value, in: rawOwnerShare.quote), quote: rawOwnerShare.quote) : Field()
        let validShareQuote = (!rawShareQuote.value.isEmpty && FolderCheck.find(rawShareQuote.quote, rawShareQuote.value) != nil) ? rawShareQuote.quote : ""
        let shareQuote: String = {
            guard !isRefundFlow else { return "" }
            if !ownerShare.quote.isEmpty { return ownerShare.quote }
            if !validShareQuote.isEmpty { return validShareQuote }
            return trues.contains(rawInsurerInvolved.value.lowercased()) ? rawInsurerInvolved.quote : ""
        }()
        let insurerInvolved = trues.contains(rawInsurerInvolved.value.lowercased()) || shareValid || isRefundFlow

        return Read(kind: effectiveKind, word: what?.value.trimmingCharacters(in: .whitespaces) ?? "", payee: field("payee"), amount: field("amount"), currency: field("currency"),
                    due: field("due"), paid: field("paid_day"), account: field("account"), number: field("number"), reference: field("reference"), link: field("pay_url"), billedTo: field("billed_to"), doubted: doubted,
                    totalAmount: totalAmount, ownerShare: ownerShare, shareCurrency: shareCurrency, shareQuote: shareQuote, insurerInvolved: insurerInvolved, insurerName: insurerName, shareStated: shareValid,
                    paidFull: paidFull, cashPaid: cashPaid, cashPaidCurrency: cashPaidCurrency, refundExpected: refundExpected, refundCurrency: refundCurrency, refundInsurer: refundInsurer, refundQuote: refundQuote, refundState: refundState)
    }

    /// True when `e`, a field of a paper, agrees with the sentence it quotes: its amount is one of the amounts there, its day one of the days
    /// there, its account one of the accounts there that check out, and every other value stands in it. The kind entry itself needs no value.
    static func right(_ e: FolderEntry, _ sent: Day = Day("1970-01-01")!, said: Bool? = nil) -> Bool {
        let said = said ?? e.said
        switch e.label {
        case let l where kinds.contains(l): return e.value.isEmpty || FolderCheck.find(e.quote, e.value) != nil || e.quote.range(of: e.value, options: .caseInsensitive) != nil
        case "amount", "paid": return FolderCheck.amount(e.value).map { FolderCheck.amounts(e.quote).contains($0) } ?? false
        case "total_amount": return verifyMoneyInQuote(e.value, e.quote)
        case "owner_share": return verifyMoneyInQuote(e.value, e.quote, allowZero: true)
        case "cash_paid", "refund_expected": return verifyMoneyInQuote(e.value, e.quote, allowZero: false)
        case "share_currency", "cash_paid_currency", "refund_currency": return !currencyCode(e.value).isEmpty && currencyInQuote(e.value, e.quote)
        case "insurer_involved", "paid_full": return bools.contains(e.value.lowercased()) && !e.quote.isBlank
        case "insurer_name", "refund_insurer": return whole(e.value, e.quote)
        case "share_quote", "refund_quote": return !e.value.isBlank && !e.quote.isBlank && FolderCheck.find(e.quote, e.value) != nil
        case "refund_state": return FolderBill.refundStates.contains(e.value.lowercased()) && !e.quote.isBlank
        case "due", "paid_day": return FolderCheck.named(e.value, e.quote, sent, said)
        case "account":
            let a = e.value.filter { $0.isLetter || $0.isNumber }.uppercased()
            return !a.isEmpty && BillRead.accounts(e.quote).good.contains(a)
        default: return FolderCheck.has(e.quote, e.value) || (!e.value.isEmpty && e.quote.range(of: e.value, options: .caseInsensitive) != nil)
        }
    }
}

private nonisolated extension String {
    func trimmingStart(_ set: CharacterSet) -> String {
        guard let i = unicodeScalars.firstIndex(where: { !set.contains($0) }) else { return "" }
        return String(self[i...])
    }
    func trimmingEnd(_ set: CharacterSet) -> String {
        guard let i = unicodeScalars.lastIndex(where: { !set.contains($0) }) else { return "" }
        return String(self[...i])
    }
}
