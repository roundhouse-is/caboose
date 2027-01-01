import Foundation

/// Insurer share and full-payment-then-refund extraction and verification for Your bills (#452, #486).
/// Partial share (deductible, excess, co-pay, insurer pays all) and full-payment-then-refund stay strictly separate:
/// paid cash and expected refunds never reuse `ownerShare`. Only explicitly stated, quote-verified sums count;
/// percentages, calculations and cross-currency subtractions are rejected. Pure.
nonisolated enum BillInsurer {
    static let deductible = "deductible"
    static let excess = "excess"
    static let coPay = "co_pay"
    static let insurerAll = "insurer_all"
    static let ownerAll = "owner_all"
    static let part = "part"
    static let shareKinds: Set<String> = [deductible, excess, coPay, insurerAll, ownerAll, part]

    static let refundStateExpected = "expected"
    static let refundStateReceived = "received"
    static let refundStates: Set<String> = [refundStateExpected, refundStateReceived]

    /// Keys emitted on a `kind: "bill"` entry and carried as verified child entries of `FolderEntry.Kind.bill`.
    /// Every label is at most 20 characters to match `FolderRead` label truncation.
    static let fields = [
        "insurer_involved", "insurer_name", "insurer_quote",
        "owner_share", "owner_share_currency", "share_kind", "share_quote",
        "refund_expected", "refund_currency", "refund_source", "refund_quote", "refund_state",
        "cash_paid", "cash_currency",
    ]
    static let labels: Set<String> = Set(fields)

    /// Static prompt text appended after `BillSubs.reading` so the existing prompt prefix stays byte-stable.
    static let reading = "When an insurer, legal cover, health insurer or car insurer is involved in a bill, add these keys on the same entry of kind bill: " +
        "insurer_involved (true when the mail or paper mentions an insurer, policy, deductible, excess, Selbstbeteiligung, co-pay or reimbursement), " +
        "insurer_name (the insurer name alone without an address, when printed), " +
        "insurer_quote (one whole sentence stating insurer involvement, copied sign by sign), " +
        "owner_share (only when a sentence explicitly states the exact amount the owner must pay, such as a deductible, excess, Selbstbeteiligung, co-pay, or 0.00 EUR when the insurer pays all; like 150.00 EUR; leave out when no exact amount is stated; never calculate from a percentage, subtract or convert currency), " +
        "owner_share_currency (3-letter currency code of owner_share when printed separately, like EUR or CHF; never copy the bill currency if different or missing), " +
        "share_kind (deductible, excess, co_pay, insurer_all, owner_all or part, only together with owner_share), " +
        "share_quote (one whole sentence that explicitly states owner_share as an amount, never a percentage, copied sign by sign). " +
        "For a bill paid in full where the owner expects an insurer refund later, keep it separate and leave owner_share out: " +
        "cash_paid (the full cash amount already paid, like 420.00 EUR), " +
        "cash_currency (3-letter currency code of cash_paid when printed separately), " +
        "refund_expected (only when a sentence explicitly states the refund amount, like 336.00 EUR; leave out when unstated; never calculate from a percentage or put a refund into owner_share), " +
        "refund_currency (3-letter currency code of refund_expected when printed separately), " +
        "refund_source (the insurer or payer expected to refund, when printed), " +
        "refund_quote (one whole sentence stating full payment and expected or received refund, copied sign by sign), " +
        "refund_state (expected or received)."

    /// Separate full-payment-then-refund state on a bill. Never reuses `FolderBill.Info.ownerShare`.
    struct Refund: Codable, Equatable, Sendable {
        var cashPaid = ""
        var cashCurrency = ""
        var amount = ""
        var currency = ""
        var source = ""
        var quote = ""
        var sourceMail = 0
        var state = ""
        var receivedDay = ""

        var isExpected: Bool { state == BillInsurer.refundStateExpected }
        var isReceived: Bool { state == BillInsurer.refundStateReceived }
        var hasAmount: Bool { !amount.isEmpty }

        init(
            cashPaid: String = "",
            cashCurrency: String = "",
            amount: String = "",
            currency: String = "",
            source: String = "",
            quote: String = "",
            sourceMail: Int = 0,
            state: String = "",
            receivedDay: String = ""
        ) {
            self.cashPaid = cashPaid
            self.cashCurrency = cashCurrency
            self.amount = amount
            self.currency = currency
            self.source = source
            self.quote = quote
            self.sourceMail = sourceMail
            self.state = state
            self.receivedDay = receivedDay
        }

        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: Keys.self)
            func text(_ k: Keys) throws -> String { try c.decodeIfPresent(String.self, forKey: k) ?? "" }
            self.init(
                cashPaid: try text(.cashPaid),
                cashCurrency: try text(.cashCurrency),
                amount: try text(.amount),
                currency: try text(.currency),
                source: try text(.source),
                quote: try text(.quote),
                sourceMail: try c.decodeIfPresent(Int.self, forKey: .sourceMail) ?? 0,
                state: try text(.state),
                receivedDay: try text(.receivedDay)
            )
        }

        private enum Keys: String, CodingKey {
            case cashPaid, cashCurrency, amount, currency, source, quote, sourceMail, state, receivedDay
        }
    }

    /// Verified insurer, share and refund fields read from a paper and optionally its covering mail.
    struct Read: Equatable, Sendable {
        var insurerInvolved = false
        var insurerName = BillPaper.Field()
        var insurerQuote = ""
        var insurerMail = 0
        var ownerShare = BillPaper.Field()
        var ownerShareCurrency = ""
        var ownerShareMail = 0
        var shareStated = false
        var shareKind = ""
        var refund: Refund? = nil
    }

    /// Emits verified child `kind: "bill"` JSON entries from a model bill entry `o`.
    /// Each child entry carries the exact 1-based piece index (`mail`) whose text contains its quote.
    static func entries(_ o: JSON, _ homeIdx: Int, _ mails: [FolderMail]) -> [JSON] {
        let label = text(o, "label").lowercased()
        guard label != BillPaper.other, !labels.contains(label), mails.indices.contains(homeIdx) else { return [] }
        let home = mails[homeIdx]
        let linked = mails.indices.filter { i in
            i != homeIdx && (mails[i].id == home.part || mails[i].part == home.id)
        }
        let candidates = [homeIdx] + linked
        let mainQuote = text(o, "quote")
        var out: [JSON] = []
        var emittedShare = false
        var verifiedShareQuote = ""
        var shareMailIdx: Int?
        var emittedRefund = false
        var verifiedRefundQuote = ""
        var refundMailIdx: Int?

        func emit(_ idx: Int, _ key: String, _ value: String, _ quote: String) {
            let v = String(value.trimmingCharacters(in: .whitespacesAndNewlines).prefix(120))
            let q = String(quote.trimmingCharacters(in: .whitespacesAndNewlines).prefix(600))
            guard !v.isEmpty, !q.isEmpty else { return }
            out.append(.obj(("mail", .string("\(idx + 1)")), ("kind", .string(BillPaper.kind.rawValue)), ("label", .string(key)), ("value", .string(v)), ("quote", .string(q))))
        }

        // 1. Explicit owner share (deductible, excess, Selbstbeteiligung, co-pay, insurer pays all).
        let rawShare = text(o, "owner_share")
        let rawShareCur = text(o, "owner_share_currency")
        let rawShareKind = text(o, "share_kind").lowercased()
        let rawShareQuote = text(o, "share_quote")
        let shareQuote = rawShareQuote.isEmpty ? mainQuote : rawShareQuote
        if !rawShare.isEmpty, let idx = findQuote(shareQuote, candidates, mails),
           let verified = verifyAmount(rawShare, currency: rawShareCur, in: shareQuote) {
            emit(idx, "owner_share", verified.amount, shareQuote)
            if !verified.currency.isEmpty { emit(idx, "owner_share_currency", verified.currency, shareQuote) }
            if shareKinds.contains(rawShareKind) { emit(idx, "share_kind", rawShareKind, shareQuote) }
            emit(idx, "share_quote", String(shareQuote.prefix(120)), shareQuote)
            emittedShare = true
            verifiedShareQuote = shareQuote
            shareMailIdx = idx
        }

        // 2. Separate full-payment-then-refund state (never mixed with owner_share).
        let settledPaper = BillPaper.settled.contains(label)
        let rawRefund = text(o, "refund_expected")
        let rawRefundCur = text(o, "refund_currency")
        let rawRefundSource = text(o, "refund_source")
        let rawRefundState = text(o, "refund_state").lowercased()
        let rawRefundQuote = text(o, "refund_quote")
        let candidateRefundQuote: String = {
            if !rawRefundQuote.isEmpty { return rawRefundQuote }
            if !rawRefund.isEmpty, !mainQuote.isEmpty, verifyAmount(rawRefund, currency: rawRefundCur, in: mainQuote) != nil {
                return mainQuote
            }
            return ""
        }()
        if let idx = findQuote(candidateRefundQuote, candidates, mails) {
            let verifiedRefund = rawRefund.isEmpty ? nil : verifyAmount(rawRefund, currency: rawRefundCur, in: candidateRefundQuote)
            let keepWithoutAmount = rawRefund.isEmpty || settledPaper
            if verifiedRefund != nil || keepWithoutAmount {
                if let verifiedRefund {
                    emit(idx, "refund_expected", verifiedRefund.amount, candidateRefundQuote)
                    if !verifiedRefund.currency.isEmpty { emit(idx, "refund_currency", verifiedRefund.currency, candidateRefundQuote) }
                }
                emit(idx, "refund_quote", String(candidateRefundQuote.prefix(120)), candidateRefundQuote)
                let state = refundStates.contains(rawRefundState) ? rawRefundState : refundStateExpected
                emit(idx, "refund_state", state, candidateRefundQuote)
                if !rawRefundSource.isEmpty, let found = findName(rawRefundSource, preferred: candidateRefundQuote, preferredIdx: idx, candidates, mails) {
                    emit(found.idx, "refund_source", rawRefundSource, found.line)
                }
                emittedRefund = true
                verifiedRefundQuote = candidateRefundQuote
                refundMailIdx = idx
            }
        }

        // 3. Explicit cash paid on a full-pay-then-refund bill.
        let rawCash = text(o, "cash_paid")
        let rawCashCur = text(o, "cash_currency")
        if !rawCash.isEmpty, emittedRefund,
           let cashHit = findAmount(rawCash, currency: rawCashCur, preferred: [candidateRefundQuote, mainQuote], candidates, mails) {
            emit(cashHit.idx, "cash_paid", cashHit.amount, cashHit.line)
            if !cashHit.currency.isEmpty { emit(cashHit.idx, "cash_currency", cashHit.currency, cashHit.line) }
        }

        // 4. Insurer involvement flag, quote and name.
        let rawInvolved = text(o, "insurer_involved").lowercased()
        let truthyInvolved = ["true", "yes", "1"].contains(rawInvolved)
        let rawInsurerName = text(o, "insurer_name")
        let rawInsurerQuote = text(o, "insurer_quote")
        let insurerChoice: (idx: Int, quote: String)? = {
            if let idx = findQuote(rawInsurerQuote, candidates, mails) { return (idx, rawInsurerQuote) }
            if emittedShare, let shareMailIdx { return (shareMailIdx, verifiedShareQuote) }
            if emittedRefund, let refundMailIdx { return (refundMailIdx, verifiedRefundQuote) }
            if rawInsurerQuote.isEmpty, truthyInvolved, let idx = findQuote(mainQuote, candidates, mails) { return (idx, mainQuote) }
            return nil
        }()
        if let insurerChoice, (truthyInvolved || emittedShare || emittedRefund) {
            emit(insurerChoice.idx, "insurer_involved", "true", insurerChoice.quote)
            emit(insurerChoice.idx, "insurer_quote", String(insurerChoice.quote.prefix(120)), insurerChoice.quote)
            if !rawInsurerName.isEmpty, let found = findName(rawInsurerName, preferred: insurerChoice.quote, preferredIdx: insurerChoice.idx, candidates, mails) {
                emit(found.idx, "insurer_name", rawInsurerName, found.line)
            }
        }
        return out
    }

    /// Reads verified insurer, share and refund entries belonging to `paper` (preferring `paper` over `related`).
    static func read(_ entries: [FolderEntry], paper: Int, related: Set<Int> = []) -> Read {
        let valid = entries.filter { $0.kind == .bill && $0.doubt == nil && !$0.gone && labels.contains($0.label) }
        guard !valid.isEmpty else { return Read() }
        let own = valid.filter { $0.mail == paper }
        let linked = related.isEmpty ? [] : valid.filter { related.contains($0.mail) }
        func pick(_ label: String) -> FolderEntry? {
            own.first { $0.label == label && !$0.value.isBlank } ?? linked.first { $0.label == label && !$0.value.isBlank }
        }
        func pickIn(_ mail: Int, _ label: String) -> FolderEntry? {
            valid.first { $0.mail == mail && $0.label == label && !$0.value.isBlank }
        }

        var result = Read()

        if let shareEntry = pick("owner_share") {
            let mailId = shareEntry.mail
            let shareQuoteEntry = pickIn(mailId, "share_quote")
            let shareQuote = shareQuoteEntry?.quote ?? shareEntry.quote
            let curEntry = pickIn(mailId, "owner_share_currency")
            let split = BillMail.splitMoney(shareEntry.value)
            let explicitCur = curEntry.map { normalizedCurrency($0.value) } ?? ""
            let currenciesAgree = split.currency.isEmpty || explicitCur.isEmpty || split.currency == explicitCur
            if currenciesAgree, let verified = verifyAmount(shareEntry.value, currency: explicitCur, in: shareQuote) {
                result.ownerShare = BillPaper.Field(value: verified.amount, quote: shareQuote)
                result.ownerShareCurrency = verified.currency
                result.ownerShareMail = mailId
                result.shareStated = true
                if let kind = pickIn(mailId, "share_kind")?.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
                   shareKinds.contains(kind) {
                    result.shareKind = kind
                }
            }
        }

        let refundQuoteEntry = pick("refund_quote")
        let refundAmountEntry = pick("refund_expected")
        if let anchor = refundQuoteEntry ?? refundAmountEntry {
            let mailId = anchor.mail
            let quote = (refundQuoteEntry ?? refundAmountEntry)!.quote
            var amount = ""
            var currency = ""
            if let amtEntry = pickIn(mailId, "refund_expected") ?? refundAmountEntry {
                let curEntry = pickIn(amtEntry.mail, "refund_currency")
                let split = BillMail.splitMoney(amtEntry.value)
                let explicitCur = curEntry.map { normalizedCurrency($0.value) } ?? ""
                let currenciesAgree = split.currency.isEmpty || explicitCur.isEmpty || split.currency == explicitCur
                if currenciesAgree, let verified = verifyAmount(amtEntry.value, currency: explicitCur, in: quote) {
                    amount = verified.amount
                    currency = verified.currency
                }
            }
            var cashPaid = ""
            var cashCurrency = ""
            if let cashEntry = pick("cash_paid") {
                let curEntry = pickIn(cashEntry.mail, "cash_currency")
                let split = BillMail.splitMoney(cashEntry.value)
                let explicitCur = curEntry.map { normalizedCurrency($0.value) } ?? ""
                let currenciesAgree = split.currency.isEmpty || explicitCur.isEmpty || split.currency == explicitCur
                if currenciesAgree, let verified = verifyAmount(cashEntry.value, currency: explicitCur, in: cashEntry.quote) {
                    cashPaid = verified.amount
                    cashCurrency = verified.currency
                }
            }
            let state = pick("refund_state").flatMap { e -> String? in
                let s = e.value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                return refundStates.contains(s) ? s : nil
            } ?? refundStateExpected
            let source = pick("refund_source")?.value.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            result.refund = Refund(
                cashPaid: cashPaid,
                cashCurrency: cashCurrency,
                amount: amount,
                currency: currency,
                source: source,
                quote: quote,
                sourceMail: mailId,
                state: state
            )
        }

        let involvedEntry = pick("insurer_involved")
        let insurerQuoteEntry = pick("insurer_quote")
        if involvedEntry != nil || result.shareStated || result.refund != nil {
            result.insurerInvolved = true
            let quoteSource = insurerQuoteEntry ?? involvedEntry
            if let quoteSource {
                result.insurerQuote = quoteSource.quote
                result.insurerMail = quoteSource.mail
            } else if result.shareStated {
                result.insurerQuote = result.ownerShare.quote
                result.insurerMail = result.ownerShareMail
            } else if let refund = result.refund {
                result.insurerQuote = refund.quote
                result.insurerMail = refund.sourceMail
            }
        }
        if let nameEntry = pick("insurer_name") {
            result.insurerName = BillPaper.Field(value: nameEntry.value.trimmingCharacters(in: .whitespacesAndNewlines), quote: nameEntry.quote)
        }
        return result
    }

    /// Validates a single insurer/share/refund entry against its quoted sentence (called by `BillPaper.right`).
    static func right(_ e: FolderEntry) -> Bool {
        let value = e.value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !e.quote.isEmpty else { return false }
        switch e.label {
        case "insurer_involved":
            return ["true", "yes", "1"].contains(value.lowercased())
        case "insurer_name", "refund_source":
            return !value.isEmpty && (BillPaper.whole(value, e.quote) || e.quote.range(of: value, options: .caseInsensitive) != nil)
        case "insurer_quote", "share_quote", "refund_quote":
            return value.isEmpty || FolderCheck.find(e.quote, value) != nil
        case "owner_share", "refund_expected", "cash_paid":
            return verifyAmount(value, currency: "", in: e.quote) != nil
        case "owner_share_currency", "refund_currency", "cash_currency":
            let code = normalizedCurrency(value)
            return !code.isEmpty && nonPercentAmounts(in: e.quote).contains { $0.currency == code }
        case "share_kind":
            return shareKinds.contains(value.lowercased())
        case "refund_state":
            return refundStates.contains(value.lowercased())
        default:
            return false
        }
    }

    /// Applies verified insurer, share and refund fields onto `info`.
    /// Legacy/single-payer bills (no insurer involvement, no stated share, no refund) remain unchanged.
    /// Partial share and full-payment-then-refund are kept mutually exclusive per owner decision 1.
    static func apply(_ info: FolderBill.Info, from read: Read?, totalAmount: String, totalCurrency: String) -> FolderBill.Info {
        guard let read, read.insurerInvolved || read.shareStated || read.refund != nil else { return info }
        var out = info
        if out.totalAmount.isEmpty { out.totalAmount = totalAmount }
        if out.totalCurrency.isEmpty { out.totalCurrency = totalCurrency }
        out.insurerInvolved = read.insurerInvolved || read.shareStated || read.refund != nil
        if !read.insurerName.value.isEmpty { out.insurerName = read.insurerName.value }
        if !read.insurerQuote.isEmpty { out.insurerQuote = read.insurerQuote; out.insurerMail = read.insurerMail }

        if var refund = read.refund {
            if refund.cashPaid.isEmpty, BillPaper.settled.contains(out.paper), !out.amount.isEmpty {
                refund.cashPaid = out.amount
                refund.cashCurrency = out.currency
            }
            out.refundExpected = refund
            out.ownerShare = ""
            out.ownerShareCurrency = ""
            out.ownerShareQuote = ""
            out.ownerShareMail = 0
            out.shareStated = false
            out.shareKind = ""
        } else if read.shareStated, !read.ownerShare.value.isEmpty, !read.ownerShare.quote.isEmpty {
            out.ownerShare = read.ownerShare.value
            out.ownerShareCurrency = read.ownerShareCurrency
            out.ownerShareQuote = read.ownerShare.quote
            out.ownerShareMail = read.ownerShareMail
            out.shareStated = true
            out.shareKind = read.shareKind
        }
        return out
    }

    /// Whole bill amount and currency, falling back to `amount` / `currency` for legacy bills.
    static func effectiveTotal(_ i: FolderBill.Info) -> (amount: String, currency: String) {
        (i.totalAmount.isEmpty ? i.amount : i.totalAmount, i.totalCurrency.isEmpty ? i.currency : i.totalCurrency)
    }

    /// Amount the owner owes (uses `ownerShare` only when explicitly stated and not a refund-expected bill).
    static func effectiveOwnerAmount(_ i: FolderBill.Info) -> (amount: String, currency: String) {
        if i.shareStated, !i.ownerShare.isEmpty, i.refundExpected == nil {
            return (i.ownerShare, i.ownerShareCurrency)
        }
        return (i.amount, i.currency)
    }

    /// True when an insurer is involved and no owner share has been stated yet (and no refund-expected state applies).
    static func needsWhoPays(_ i: FolderBill.Info) -> Bool {
        i.insurerInvolved && !i.shareStated && i.refundExpected == nil
    }

    /// True when an insurer explicitly pays the whole bill (`ownerShare == 0.00`).
    static func isInsurerPaysAll(_ i: FolderBill.Info) -> Bool {
        i.insurerInvolved && i.shareStated && i.refundExpected == nil && BillTotals.cents(i.ownerShare) == 0
    }

    /// True when a bill is in the separate paid-full-then-refund-expected state.
    static func isRefundExpected(_ i: FolderBill.Info) -> Bool {
        i.refundExpected?.isExpected == true
    }

    /// True when refund state is kept strictly separate from `ownerShare`.
    static func hasSeparateRefundState(_ i: FolderBill.Info) -> Bool {
        guard i.refundExpected != nil else { return false }
        return !i.shareStated && i.ownerShare.isEmpty
    }

    /// Insurer's rest (whole bill minus owner share), or nil when unstated, refund-expected, cross-currency, missing currency or negative.
    static func insurerRest(_ i: FolderBill.Info) -> BillTotals.Money? {
        guard i.shareStated, i.refundExpected == nil else { return nil }
        let total = effectiveTotal(i)
        let totalCur = normalizedCurrency(total.currency)
        let shareCur = normalizedCurrency(i.ownerShareCurrency)
        guard !totalCur.isEmpty, !shareCur.isEmpty, totalCur == shareCur else { return nil }
        guard let totalCents = BillTotals.cents(total.amount),
              let shareCents = BillTotals.cents(i.ownerShare),
              totalCents >= shareCents else { return nil }
        return BillTotals.Money(currency: totalCur, cents: totalCents - shareCents)
    }

    /// Verifies that `i`'s stored owner share matches an exact non-percentage amount inside its verbatim quote in `sourceText`.
    static func hasValidShareEvidence(_ i: FolderBill.Info, sourceText: String) -> Bool {
        guard i.shareStated, !i.ownerShare.isEmpty, !i.ownerShareQuote.isEmpty,
              FolderCheck.find(sourceText, i.ownerShareQuote) != nil else { return false }
        return verifyAmount(i.ownerShare, currency: i.ownerShareCurrency, in: i.ownerShareQuote) != nil
    }

    /// Evidence sentence visible to the UI. Hidden while a medical bill's lock is shut.
    static func visibleQuote(_ i: FolderBill.Info, locked: Bool) -> String {
        guard !locked else { return "" }
        return i.ownerShareQuote.isEmpty ? i.insurerQuote : i.ownerShareQuote
    }

    /// Refund evidence sentence visible to the UI. Hidden while a medical bill's lock is shut.
    static func visibleRefundQuote(_ i: FolderBill.Info, locked: Bool) -> String {
        guard !locked else { return "" }
        return i.refundExpected?.quote ?? ""
    }

    /// Rejects percentages and returns the normalized `(amount, currency)` only when the exact amount stands in `quote`.
    /// Never infers or converts currency.
    static func verifyAmount(_ raw: String, currency explicitCurrency: String, in quote: String) -> (amount: String, currency: String)? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !percentValue.hit(trimmed), !quote.isEmpty else { return nil }
        let split = BillMail.splitMoney(trimmed)
        guard let targetCents = BillTotals.cents(split.amount), targetCents >= 0 else { return nil }
        let explicitCur = normalizedCurrency(explicitCurrency)
        if !explicitCurrency.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, explicitCur.isEmpty { return nil }
        if !split.currency.isEmpty, !explicitCur.isEmpty, split.currency != explicitCur { return nil }
        let claimedCur = explicitCur.isEmpty ? split.currency : explicitCur
        let matches = nonPercentAmounts(in: quote).filter { BillTotals.cents($0.text) == targetCents }
        guard !matches.isEmpty else { return nil }
        if !claimedCur.isEmpty {
            guard matches.contains(where: { $0.currency == claimedCur }) else { return nil }
            return (split.amount, claimedCur)
        }
        let currencies = Set(matches.compactMap(\.currency))
        return (split.amount, currencies.count == 1 ? currencies.first! : "")
    }

    /// Extracts amounts in `quote` that are not percentages (neither `%` nor percent/prozent/pourcent/pct).
    static func nonPercentAmounts(in quote: String) -> [Priced] {
        let ns = quote as NSString
        return Amounts.of(quote).filter { p in
            guard p.at.upperBound <= ns.length else { return true }
            let after = ns.substring(from: p.at.upperBound)
            return !percentAfter.hit(after)
        }
    }

    /// Normalizes a currency code or sign (`EUR`, `€`, `CHF`, `Fr.`, `USD`, `GBP`, `INR`, ...) using `BillMail.splitMoney`.
    static func normalizedCurrency(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: CharacterSet(charactersIn: " \t\r\n(),;"))
        guard !trimmed.isEmpty else { return "" }
        return BillMail.splitMoney("0 \(trimmed)").currency
    }

    private static let percentValue = Finder(#"(?i)(?:%|percent|prozent|pourcent|\bpct\b)"#)
    private static let percentAfter = Finder(#"(?i)^\s*(?:%|percent|prozent|pourcent|pct\b)"#)
    private static let maxQuote = 600

    private static func text(_ o: JSON, _ k: String) -> String { (o[k]?.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }

    private static func findQuote(_ quote: String, _ candidates: [Int], _ mails: [FolderMail]) -> Int? {
        guard !quote.isEmpty else { return nil }
        return candidates.first { FolderCheck.find(mails[$0].text, quote) != nil }
    }

    private static func findName(_ name: String, preferred: String, preferredIdx: Int, _ candidates: [Int], _ mails: [FolderMail]) -> (idx: Int, line: String)? {
        if !preferred.isEmpty, BillPaper.whole(name, preferred) { return (preferredIdx, preferred) }
        for idx in candidates {
            let lines = mails[idx].text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
            if let line = lines.first(where: { $0.count <= maxQuote && BillPaper.whole(name, $0) }) { return (idx, line) }
        }
        return nil
    }

    private static func findAmount(_ raw: String, currency: String, preferred: [String], _ candidates: [Int], _ mails: [FolderMail]) -> (idx: Int, amount: String, currency: String, line: String)? {
        for quote in preferred where !quote.isEmpty {
            if let idx = findQuote(quote, candidates, mails), let v = verifyAmount(raw, currency: currency, in: quote) {
                return (idx, v.amount, v.currency, quote)
            }
        }
        for idx in candidates {
            let lines = mails[idx].text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
            for line in lines where line.count <= maxQuote {
                if let v = verifyAmount(raw, currency: currency, in: line) {
                    return (idx, v.amount, v.currency, line)
                }
            }
        }
        return nil
    }
}
