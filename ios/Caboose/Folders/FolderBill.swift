import Foundation

/// A paper of a folder that reads as a bill, by the rules of the bill card and without a model. Its pay-by day becomes a step of the person, so it
/// has its reminder and its row in Your turn, and a folder of papers only is drawn as a bill: named after the payee, with a sentence the app draws
/// from the bill. See docs/design/bills-folder.md, slice 1. The cases are under `folders` in `bills.json`, as on Android.
nonisolated enum FolderBill {
    /// What the bill said, kept on its step as JSON in `plan`. `counted` when the day was counted from the date of the bill. `section` is the
    /// section of Your bills and `how` says how it came, see `BillSections`; both are blank until one is chosen. `check` when the person has to
    /// look at the sum, so that no total counts it, and `why` the reason, see `reason`. A bill of an earlier version has the first without the second, see `rechecked`.
    struct Info: Codable, Equatable, Sendable {
        var payee = "", amount = "", currency = "", due = "", counted = false, account = "", reference = "", section = "", how = "", check = false, why = "", creditor = "", doctor = "", treated = ""
        /// What the model said the paper is, see `BillJoin`: `kind` reminder, final or collector, blank for a bill; its own `word`; the invoice `number` and the number it `names` as the earlier one; the `collector`'s name; the `lines` that add to the total.
        var kind = "", word = "", number = "", names = "", collector = "", lines: [BillJoin.Line] = []
        /// Whether the paper joins an earlier bill, see `BillJoin`: blank until decided; `into` is the step of the case it joined, `ask` the one it may belong to, `rule` the row of the matching table that decided, 0 for the person.
        var join = "", into = 0, ask = 0, rule = 0
        /// The step of the bill that this receipt paid a part of, 0 for none. `join` stays `BillJoin.new`, so that an earlier version shows the bill as open.
        var part = 0
        /// The parts of it that the person said they paid. An earlier version asks for the whole sum.
        var parts: [Part] = []
        /// The subscription contract read from the paper, see `BillSubs`.
        var sub = BillSubs.Data()
        /// What the model said the paper is, see `BillPaper`: `BillPaper.pay` for a bill to pay, a debit, a paid invoice, a receipt or other,
        /// blank when it said nothing; its own `word`.
        var paper = "", paperWord = ""
        /// The day the money is taken (a debit) or was paid (a receipt), ISO. Blank when the paper gives none.
        var paid = ""
        /// The texts of the payment codes on the paper, and the link of the sender's own domain where it can be paid. Both are shown, never opened or paid by themselves.
        var codes: [String] = [], link = ""
        /// The person said that it is not paid yet, so it is open however old it is.
        var owed = false
        /// The person said that the direct debit of the same sum did not pay it, see `BillJoin.collected`. They are asked that once.
        var apart = false
        /// The accounts of the bills of which the person said that this paper is not one of them, see `BillJoin.toldApart`.
        var refused: [String] = []
        /// What the person typed because it could not be read: `amount`, `day`. `noDay` when they said that the bill has no day to pay by.
        var typed: [String] = [], noDay = false
        /// What the paper itself said, where the words of the person about the bill of its mail stand now, see `carry`.
        var held: Held?
        /// The words of a bill to pay say that there may be nothing to pay: `credit` or `collected`, else blank.
        var noPay = ""
        /// The account that the person took where the print and the code of the paper name two, so that the payment card does not ask again.
        var chosen = ""
        /// Who has to pay the paper, as it names them.
        var billedTo = ""
        /// What the person answered to "Did you send this invoice?", see `BillSide`: `sent` or `pays`, blank when nobody asked.
        var side = ""
        /// The model was asked whose bill it is and whether its money was taken, or the person said something of it, see `BillSide`.
        var looked = false
        /// Kept by a version that keeps every word of the person on the bill. Of an older one nobody knows whether they said that it is not paid after all.
        var marked = false
        /// Nothing shows that the mail of it went to somebody else, so an answer about another invoice of its issuer is not enough to call it sent, see `BillSide.answered`.
        var direct = false
        /// The papers of this invoice that the person sent were under the lock as those of a medical bill, or of what may be one, see `BillCases.medical`.
        var lock = false
        /// What the person answered about this very bill, see `BillVendor`. That there is no day to pay by stands in `noDay`.
        var told = ""
        /// The answer about another bill of the same company that this one has too, see `BillVendor.follow`, blank for most. `was` is what the bill said before an answer changed it.
        var follows = "", was: BillVendor.Was?
        /// The answer about this bill counts for no other one: the person took it back there.
        var alone = false
        /// It stood beside another one when the person said of that one that it is no bill, so that word does not hide it, see `BillVendor.besides`.
        var beside = false
        /// What the look at the paper said of the money, see `BillSide.Said`.
        var money = ""
        /// The name that the person typed for the bill, blank for most. It is the name that is shown, whatever is read later. The one who owns the account stays `payee`, which the check of a payment looks at.
        var named = ""
        /// SHA-256 hex digest of the attached PDF bytes when known, for exact duplicate hygiene across settled receipts.
        var pdfHash = ""
        /// Masked payment method printed on the receipt/bill (e.g. `Google Pay`, `Card ··4417`, `SEPA debit`). Never holds more than last 4 digits.
        var paymentMethod = ""
        /// Optional transaction/payment reference printed on a settled receipt, separate from the invoice number.
        var txId = ""
        /// Whole bill sum when an insurer/co-pay split or full-pay refund applies; blank on legacy bills (use `wholeBill`).
        var totalAmount = ""
        /// Explicitly stated share the person pays (deductible, excess, Selbstbeteiligung, co-pay, retainer). Never inferred or calculated, and never reused for refunds.
        var ownerShare = ""
        /// Currency code of `ownerShare` as explicitly stated on the source text.
        var ownerShareCurrency = ""
        /// Verbatim sentence from the paper or mail stating `ownerShare` or insurer involvement.
        var shareQuote = ""
        /// Source `FolderMail.id` that states `ownerShare` or insurer involvement (0 when unknown or not stated).
        var shareSourceMail = 0
        /// True when a mail or paper indicates an insurer/third-party payer or deductible/excess/co-pay/retainer clause is involved.
        var insurerInvolved = false
        /// True only when `ownerShare` was explicitly stated and verified against `shareQuote`.
        var shareStated = false
        /// Name of the insurer involved when printed on the paper or mail, else blank.
        var insurerName = ""
        /// True when the person paid the full bill upfront and expects an insurer refund. Stored separately from partial share fields.
        var paidFull = false
        /// Full cash amount paid upfront when `paidFull` is true. Never mixed with `ownerShare` or `refundExpected`.
        var cashPaid = ""
        /// Currency code of `cashPaid`.
        var cashPaidCurrency = ""
        /// Expected refund amount from the insurer when explicitly stated. Never reuses `ownerShare`.
        var refundExpected = ""
        /// Currency code of `refundExpected`.
        var refundCurrency = ""
        /// Insurer name expected to issue the refund, else blank.
        var refundInsurer = ""
        /// Verbatim sentence stating the full-payment/refund expectation.
        var refundQuote = ""
        /// Source `FolderMail.id` that states the refund expectation (0 when unknown or not stated).
        var refundSourceMail = 0
        /// Refund lifecycle state: blank (none), `FolderBill.refundExpected`, `FolderBill.refundUnstated`, or `FolderBill.refundReceived`.
        var refundState = ""
        /// Whole bill sum: `totalAmount` when set, else `amount` (keeps legacy bills unchanged).
        var wholeBill: String { totalAmount.isEmpty ? amount : totalAmount }
        /// True when an insurer/clause is involved and no verified owner share sum is stated (and not a paid-full refund case).
        var unstatedShare: Bool { insurerInvolved && !shareStated && !paidFull && refundState.isEmpty }
        /// True when both whole bill and stated owner share have explicit, differing currencies.
        var shareCurrencyMismatch: Bool { shareStated && !currency.isEmpty && !ownerShareCurrency.isEmpty && currency.caseInsensitiveCompare(ownerShareCurrency) != .orderedSame }
        /// Computed insurer rest when `shareStated` is true, not a refund-flow bill, both `wholeBill` and `ownerShare` parse as cents,
        /// both currencies match (or both are empty), and owner share does not exceed whole bill. Never subtracts across currencies; returns blank otherwise.
        var insurerRest: String {
            let sameCoin = (currency.isEmpty && ownerShareCurrency.isEmpty)
                || (!currency.isEmpty && !ownerShareCurrency.isEmpty && currency.caseInsensitiveCompare(ownerShareCurrency) == .orderedSame)
            guard shareStated, !paidFull, refundState.isEmpty,
                  sameCoin,
                  let totalCents = BillTotals.cents(wholeBill),
                  let shareCents = BillTotals.cents(ownerShare),
                  shareCents <= totalCents else { return "" }
            return BillJoin.money(totalCents - shareCents)
        }
        /// Returns `shareQuote` only when unlocked, so locked medical bills keep treatment/diagnosis sentences hidden.
        func visibleShareQuote(locked: Bool) -> String { locked ? "" : shareQuote }
        /// Returns `refundQuote` only when unlocked, so locked medical bills keep treatment/diagnosis sentences hidden.
        func visibleRefundQuote(locked: Bool) -> String { locked ? "" : refundQuote }
        /// True when the bill is in the separate full-payment-then-refund flow (never mixed with partial share).
        var isRefundFlow: Bool { paidFull || !refundState.isEmpty }
        /// True while waiting for an expected insurer refund (stated or unstated).
        var isRefundWaiting: Bool { isRefundFlow && (refundState == FolderBill.refundExpected || refundState == FolderBill.refundUnstated) }
        /// True once the expected insurer refund has been received/closed.
        var isRefundReceived: Bool { isRefundFlow && refundState == FolderBill.refundReceived }
        /// True when the insurer covers 100% of the bill (stated or answered `Nothing, the insurer pays`).
        var insurerPaysAll: Bool { shareStated && !isRefundFlow && !shareCurrencyMismatch && BillTotals.cents(ownerShare) == 0 }
        /// True when a valid, positive insurer rest exists in the same currency.
        var hasInsurerRest: Bool { (BillTotals.cents(insurerRest) ?? 0) > 0 }
        /// True for a stated partial share where the owner pays part (> 0) and the insurer pays the rest (> 0).
        var isSplitShare: Bool { shareStated && !isRefundFlow && !shareCurrencyMismatch && (BillTotals.cents(ownerShare) ?? 0) > 0 && hasInsurerRest }
        /// True when the person answered or corrected who pays on this bill.
        var shareAnsweredByUser: Bool { typed.contains(FolderBill.share) }
        /// Amount the owner owes (`ownerShare` for split share, `0.00` for insurer pays all, else `amount`).
        var ownerPayable: String { isSplitShare ? ownerShare : insurerPaysAll ? "0.00" : amount }
        /// Currency of `ownerPayable`.
        var ownerPayableCurrency: String { isSplitShare && !ownerShareCurrency.isEmpty ? ownerShareCurrency : currency }
        /// Full cash paid upfront on a refund-flow bill (never netted against `refundExpected`).
        var cashPaidShown: String { cashPaid.isEmpty ? wholeBill : cashPaid }
        /// Currency of `cashPaidShown`.
        var cashPaidShownCurrency: String { cashPaidCurrency.isEmpty ? currency : cashPaidCurrency }
        /// Whom the bill is from, as it is shown.
        var from: String { named.isEmpty ? payee : named }
        /// All the ways to pay that stand on it, the best first: `account`, `code`, `link`, and always `paper`.
        var ways: [String] { [account.isEmpty ? nil : FolderBill.account, codes.isEmpty ? nil : FolderBill.code, link.isEmpty ? nil : FolderBill.link, FolderBill.paper].compactMap(\.self) }
        /// What a bill to pay does not say, never guessed: `amount`, `day`.
        var missing: [String] { BillPaper.settled.contains(paper) ? [] : [amount.isEmpty ? FolderBill.amount : nil, due.isEmpty && !noDay ? FolderBill.day : nil].compactMap(\.self) }
        /// What the case says of a bill to pay that names no account, blank for any other.
        var noAccount: String {
            guard account.isEmpty, paper.isEmpty || paper == BillPaper.pay else { return "" }
            return FolderBill.noAccount + ". " + (ways[0] == FolderBill.code ? "It has a code to pay with." : ways[0] == FolderBill.link ? "It is paid at \(URL(string: link)?.host ?? "")." : "See the paper for how to pay.")
        }
        init(payee: String = "", amount: String = "", currency: String = "", due: String = "", counted: Bool = false, account: String = "", reference: String = "",
             section: String = "", how: String = "", check: Bool = false, why: String = "", creditor: String = "", doctor: String = "", treated: String = "",
             kind: String = "", word: String = "", number: String = "", names: String = "", collector: String = "", lines: [BillJoin.Line] = [],
             join: String = "", into: Int = 0, ask: Int = 0, rule: Int = 0, sub: BillSubs.Data = BillSubs.Data(), paper: String = "", paperWord: String = "", paid: String = "", codes: [String] = [], link: String = "", owed: Bool = false, typed: [String] = [], noDay: Bool = false, held: Held? = nil, noPay: String = "", chosen: String = "", apart: Bool = false, billedTo: String = "", side: String = "") {
            self.payee = payee; self.amount = amount; self.currency = currency; self.due = due; self.counted = counted; self.account = account
            self.reference = reference; self.section = section; self.how = how; self.check = check; self.why = why
            self.creditor = creditor; self.doctor = doctor; self.treated = treated
            self.kind = kind; self.word = word; self.number = number; self.names = names; self.collector = collector; self.lines = lines
            self.join = join; self.into = into; self.ask = ask; self.rule = rule; self.sub = sub
            self.paper = paper; self.paperWord = paperWord; self.paid = paid; self.codes = codes; self.link = link; self.owed = owed; self.typed = typed; self.noDay = noDay; self.held = held; self.noPay = noPay; self.chosen = chosen; self.apart = apart; self.billedTo = billedTo; self.side = side
        }
        /// A step kept before a field was there has none of it.
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: Keys.self)
            func text(_ k: Keys) throws -> String { try c.decodeIfPresent(String.self, forKey: k) ?? "" }
            self.init(payee: try text(.payee), amount: try text(.amount), currency: try text(.currency), due: try text(.due), counted: try c.decodeIfPresent(Bool.self, forKey: .counted) ?? false,
                      account: try text(.account), reference: try text(.reference), section: try text(.section), how: try text(.how), check: try c.decodeIfPresent(Bool.self, forKey: .check) ?? false, why: try text(.why),
                      creditor: try text(.creditor), doctor: try text(.doctor), treated: try text(.treated),
                      kind: try text(.kind), word: try text(.word), number: try text(.number), names: try text(.names), collector: try text(.collector),
                      lines: try c.decodeIfPresent([BillJoin.Line].self, forKey: .lines) ?? [], join: try text(.join), into: try c.decodeIfPresent(Int.self, forKey: .into) ?? 0,
                      ask: try c.decodeIfPresent(Int.self, forKey: .ask) ?? 0, rule: try c.decodeIfPresent(Int.self, forKey: .rule) ?? 0, sub: try c.decodeIfPresent(BillSubs.Data.self, forKey: .sub) ?? BillSubs.Data(),
                      paper: try text(.paper), paperWord: try text(.paperWord), paid: try text(.paid),
                      codes: try c.decodeIfPresent([String].self, forKey: .codes) ?? [], link: try text(.link), owed: try c.decodeIfPresent(Bool.self, forKey: .owed) ?? false,
                      typed: try c.decodeIfPresent([String].self, forKey: .typed) ?? [], noDay: try c.decodeIfPresent(Bool.self, forKey: .noDay) ?? false,
                      held: try c.decodeIfPresent(Held.self, forKey: .held), noPay: try text(.noPay), chosen: try text(.chosen), apart: try c.decodeIfPresent(Bool.self, forKey: .apart) ?? false)
            refused = try c.decodeIfPresent([String].self, forKey: .refused) ?? []
            billedTo = try text(.billedTo); side = try text(.side); looked = try c.decodeIfPresent(Bool.self, forKey: .looked) ?? false
            marked = try c.decodeIfPresent(Bool.self, forKey: .marked) ?? false; direct = try c.decodeIfPresent(Bool.self, forKey: .direct) ?? false; lock = try c.decodeIfPresent(Bool.self, forKey: .lock) ?? false
            told = try text(.told); follows = try text(.follows); was = try c.decodeIfPresent(BillVendor.Was.self, forKey: .was)
            alone = try c.decodeIfPresent(Bool.self, forKey: .alone) ?? false; money = try text(.money); named = try text(.named); beside = try c.decodeIfPresent(Bool.self, forKey: .beside) ?? false
            part = try c.decodeIfPresent(Int.self, forKey: .part) ?? 0; parts = try c.decodeIfPresent([Part].self, forKey: .parts) ?? []
            pdfHash = try text(.pdfHash); paymentMethod = try text(.paymentMethod); txId = try text(.txId)
            totalAmount = try text(.totalAmount)
            ownerShare = try text(.ownerShare); ownerShareCurrency = try text(.ownerShareCurrency)
            shareQuote = try text(.shareQuote)
            shareSourceMail = try c.decodeIfPresent(Int.self, forKey: .shareSourceMail) ?? 0
            insurerInvolved = try c.decodeIfPresent(Bool.self, forKey: .insurerInvolved) ?? false
            shareStated = try c.decodeIfPresent(Bool.self, forKey: .shareStated) ?? false
            insurerName = try text(.insurerName)
            paidFull = try c.decodeIfPresent(Bool.self, forKey: .paidFull) ?? false
            cashPaid = try text(.cashPaid); cashPaidCurrency = try text(.cashPaidCurrency)
            refundExpected = try text(.refundExpected); refundCurrency = try text(.refundCurrency)
            refundInsurer = try text(.refundInsurer); refundQuote = try text(.refundQuote)
            refundSourceMail = try c.decodeIfPresent(Int.self, forKey: .refundSourceMail) ?? 0
            refundState = try text(.refundState)
        }
        /// Matches Android `encodeDefaults = false` for the new insurer fields so legacy bills re-encode without them.
        func encode(to encoder: Encoder) throws {
            var c = encoder.container(keyedBy: Keys.self)
            try c.encode(payee, forKey: .payee); try c.encode(amount, forKey: .amount); try c.encode(currency, forKey: .currency)
            try c.encode(due, forKey: .due); try c.encode(counted, forKey: .counted); try c.encode(account, forKey: .account)
            try c.encode(reference, forKey: .reference); try c.encode(section, forKey: .section); try c.encode(how, forKey: .how)
            try c.encode(check, forKey: .check); try c.encode(why, forKey: .why); try c.encode(creditor, forKey: .creditor)
            try c.encode(doctor, forKey: .doctor); try c.encode(treated, forKey: .treated)
            try c.encode(kind, forKey: .kind); try c.encode(word, forKey: .word); try c.encode(number, forKey: .number)
            try c.encode(names, forKey: .names); try c.encode(collector, forKey: .collector); try c.encode(lines, forKey: .lines)
            try c.encode(join, forKey: .join); try c.encode(into, forKey: .into); try c.encode(ask, forKey: .ask); try c.encode(rule, forKey: .rule)
            try c.encode(part, forKey: .part); try c.encode(parts, forKey: .parts); try c.encode(sub, forKey: .sub)
            try c.encode(paper, forKey: .paper); try c.encode(paperWord, forKey: .paperWord); try c.encode(paid, forKey: .paid)
            try c.encode(codes, forKey: .codes); try c.encode(link, forKey: .link); try c.encode(owed, forKey: .owed)
            try c.encode(apart, forKey: .apart); try c.encode(refused, forKey: .refused); try c.encode(typed, forKey: .typed)
            try c.encode(noDay, forKey: .noDay); try c.encodeIfPresent(held, forKey: .held); try c.encode(noPay, forKey: .noPay)
            try c.encode(chosen, forKey: .chosen); try c.encode(billedTo, forKey: .billedTo); try c.encode(side, forKey: .side)
            try c.encode(looked, forKey: .looked); try c.encode(marked, forKey: .marked); try c.encode(direct, forKey: .direct)
            try c.encode(lock, forKey: .lock); try c.encode(told, forKey: .told); try c.encode(follows, forKey: .follows)
            try c.encodeIfPresent(was, forKey: .was); try c.encode(alone, forKey: .alone); try c.encode(beside, forKey: .beside)
            try c.encode(money, forKey: .money); try c.encode(named, forKey: .named)
            try c.encode(pdfHash, forKey: .pdfHash); try c.encode(paymentMethod, forKey: .paymentMethod); try c.encode(txId, forKey: .txId)
            if !totalAmount.isEmpty { try c.encode(totalAmount, forKey: .totalAmount) }
            if !ownerShare.isEmpty { try c.encode(ownerShare, forKey: .ownerShare) }
            if !ownerShareCurrency.isEmpty { try c.encode(ownerShareCurrency, forKey: .ownerShareCurrency) }
            if !shareQuote.isEmpty { try c.encode(shareQuote, forKey: .shareQuote) }
            if shareSourceMail != 0 { try c.encode(shareSourceMail, forKey: .shareSourceMail) }
            if insurerInvolved { try c.encode(insurerInvolved, forKey: .insurerInvolved) }
            if shareStated { try c.encode(shareStated, forKey: .shareStated) }
            if !insurerName.isEmpty { try c.encode(insurerName, forKey: .insurerName) }
            if paidFull { try c.encode(paidFull, forKey: .paidFull) }
            if !cashPaid.isEmpty { try c.encode(cashPaid, forKey: .cashPaid) }
            if !cashPaidCurrency.isEmpty { try c.encode(cashPaidCurrency, forKey: .cashPaidCurrency) }
            if !refundExpected.isEmpty { try c.encode(refundExpected, forKey: .refundExpected) }
            if !refundCurrency.isEmpty { try c.encode(refundCurrency, forKey: .refundCurrency) }
            if !refundInsurer.isEmpty { try c.encode(refundInsurer, forKey: .refundInsurer) }
            if !refundQuote.isEmpty { try c.encode(refundQuote, forKey: .refundQuote) }
            if refundSourceMail != 0 { try c.encode(refundSourceMail, forKey: .refundSourceMail) }
            if !refundState.isEmpty { try c.encode(refundState, forKey: .refundState) }
        }
        private enum Keys: String, CodingKey { case named, beside, part, parts, told, follows, was, alone, money, marked, direct, lock, refused, payee, amount, currency, due, counted, account, reference, section, how, check, why, creditor, doctor, treated, kind, word, number, names, collector, lines, join, into, ask, rule, sub, paper, paperWord, paid, codes, link, owed, typed, noDay, held, noPay, chosen, apart, billedTo, side, looked, pdfHash, paymentMethod, txId, totalAmount, ownerShare, ownerShareCurrency, shareQuote, shareSourceMail, insurerInvolved, shareStated, insurerName, paidFull, cashPaid, cashPaidCurrency, refundExpected, refundCurrency, refundInsurer, refundQuote, refundSourceMail, refundState }
    }
    /// A part of a bill: its `amount`, the `day` it was paid and when the person said so, in ms.
    struct Part: Codable, Hashable, Sendable {
        var amount: String, day = "", at = 0
        init(amount: String, day: String, at: Int) { self.amount = amount; self.day = day; self.at = at }
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: CodingKeys.self)
            self.init(amount: try c.decodeIfPresent(String.self, forKey: .amount) ?? "", day: try c.decodeIfPresent(String.self, forKey: .day) ?? "", at: try c.decodeIfPresent(Int.self, forKey: .at) ?? 0)
        }
        private enum CodingKeys: String, CodingKey { case amount, day, at }
    }
    /// What `carry` put something else in place of: the fields that came from the bill of the mail, and what the paper said there.
    struct Held: Codable, Equatable, Sendable {
        var fields: [String] = [], amount = "", currency = "", due = "", counted = false, check = false, why = ""
        /// The bill of the mail that this was said of.
        var of: Of?
        init(_ fields: [String], _ i: Info, _ of: Of) { self.fields = fields; self.of = of; amount = i.amount; currency = i.currency; due = i.due; counted = i.counted; check = i.check; why = i.why }
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: CodingKeys.self)
            fields = try c.decodeIfPresent([String].self, forKey: .fields) ?? []; amount = try c.decodeIfPresent(String.self, forKey: .amount) ?? ""
            currency = try c.decodeIfPresent(String.self, forKey: .currency) ?? ""; due = try c.decodeIfPresent(String.self, forKey: .due) ?? ""
            counted = try c.decodeIfPresent(Bool.self, forKey: .counted) ?? false; check = try c.decodeIfPresent(Bool.self, forKey: .check) ?? false
            why = try c.decodeIfPresent(String.self, forKey: .why) ?? ""; of = try c.decodeIfPresent(Of.self, forKey: .of)
        }
        private enum CodingKeys: String, CodingKey { case fields, amount, currency, due, counted, check, why, of }
    }
    /// The bill of a mail that something was said of, to find it again among the bills of its papers. `loose` when its sum was typed, missing or doubtful, so another sum says nothing against a paper.
    struct Of: Codable, Equatable, Sendable {
        var number = "", amount = "", currency = "", loose = false
        init(number: String = "", amount: String = "", currency: String = "", loose: Bool = false) { self.number = number; self.amount = amount; self.currency = currency; self.loose = loose }
        init(_ i: Info) { self.init(number: i.number, amount: i.amount, currency: i.currency, loose: i.typed.contains(FolderBill.amount) || i.check || BillTotals.cents(i.amount) == nil) }
        init(from d: Decoder) throws {
            let c = try d.container(keyedBy: CodingKeys.self)
            self.init(number: try c.decodeIfPresent(String.self, forKey: .number) ?? "", amount: try c.decodeIfPresent(String.self, forKey: .amount) ?? "",
                      currency: try c.decodeIfPresent(String.self, forKey: .currency) ?? "", loose: try c.decodeIfPresent(Bool.self, forKey: .loose) ?? false)
        }
        private enum CodingKeys: String, CodingKey { case number, amount, currency, loose }
    }
    static let noDay = "noDay", owed = "owed", side = "side", share = "share"
    /// The reason of `Info.why` and `Info.noPay` when a bill may be paid already, see `BillSide.filled`.
    static let paid = "paid"
    static let account = "account", code = "code", link = "link", paper = "paper", amount = "amount", day = "day"
    /// The reasons of `Info.why`, besides `credit`, `collected` and `several` of `Bill.Kind` and `account`: two readings with other sums or currencies, a paper with several totals, and one with other sums that the one to pay does not explain, or with something paid before.
    static let readings = "readings", currency = "currency", totals = "totals", sums = "sums"
    /// Refund lifecycle states stored in `Info.refundState`, kept separate from partial share fields.
    static let refundExpected = "expected", refundUnstated = "unstated", refundReceived = "received"
    static let refundStates: Set<String> = [refundExpected, refundUnstated, refundReceived]
    static let noAccount = "No account on the paper"
    /// The payment codes of the paper or mail `m`: those of its pages, and those that its text writes as a link.
    static func codes(_ m: FolderMail) -> [String] {
        ((m.codes ?? []) + m.text.split(whereSeparator: \.isWhitespace).map(String.init).filter { $0.lowercased().hasPrefix("upi://") })
            .reduce(into: []) { if !$0.contains($1) { $0.append($1) } }.filter { BillCode.read($0).map { $0.misread != true } ?? false }
    }
    static let defaultName = "New folder"
    /// The name of the folder of all bills, see `FolderWork.startBills`.
    static let yours = "Your bills"
    static let pay = "pay"

    /// The bill on `text`, or nil when the model said it is no bill. A paper is a bill when the model said so (`said`, see `BillPaper`) and
    /// the code checked what it gave against the page. A bill to pay needs an amount, and a payee or a day; one whose amount is not on it is
    /// kept with the amount `Info.missing`. An account is one way to pay, others are in `Info.ways`. A direct debit, a paid invoice and a receipt
    /// need no account either. Without a model's word, only a bill to pay with an account and an amount counts. `codes` are the payment codes on it.
    static func read(_ text: String, today: Day, said: BillPaper.Read? = nil, codes: [String] = [], alone: Bool = false) -> Bill? {
        let rule = ruled(text, codes, today: today.iso)
        if said?.kind == BillPaper.other { return nil }
        // Without a kind from the model, the bill's own rule still decides: a bill to pay only, with account and amount. A name that it lacks is the model's.
        guard let said, BillPaper.kinds.contains(said.kind) else {
            guard rule.kind == .pay, rule.account.value != nil, rule.amount.value != nil else { return nil }
            var bill = rule
            let named = who(said?.payee.value ?? "")
            if bill.payee.value == nil, !named.isEmpty { bill.payee.value = named }
            return bill
        }
        let kind = said.kind
        let (modelAmount, modelCurrency) = BillMail.splitMoney(said.amount.value)
        let cur = said.currency.value.trimmingCharacters(in: .whitespacesAndNewlines)
        let currencyModel = cur.isEmpty ? modelCurrency : cur
        if kind != BillPaper.pay {
            // A direct debit, a paid invoice and a receipt name no account to pay into.
            // What the model left out is taken from the page only where that says one total, or names the payee as such.
            var bill = Bill()
            bill.kind = .pay
            let sum = modelAmount.isEmpty ? total(text) : nil, named = who(said.payee.value)
            bill.currency = [sum?.currency ?? currencyModel, coin(text, modelAmount)].first { !$0.isEmpty } ?? ""
            bill.payee.value = named.isEmpty ? rule.payee.value : named
            bill.amount.value = sum?.amount ?? (modelAmount.isEmpty ? nil : modelAmount)
            if !said.reference.value.isEmpty { bill.reference.value = said.reference.value }
            if !said.due.value.isEmpty { bill.due.value = said.due.value }
            return bill
        }
        var bill = rule
        bill.kind = .pay
        let named = who(said.payee.value)
        if !named.isEmpty { bill.payee.value = named }
        let sum = modelAmount.isEmpty && rule.amount.value == nil ? total(text) : nil
        if let a = modelAmount.isEmpty ? sum?.amount : modelAmount { bill.amount.value = a }
        let currency = [currencyModel, rule.currency, sum?.currency ?? coin(text, modelAmount)].first { !$0.isEmpty }
        bill.currency = currency ?? ""
        if !said.due.value.isEmpty, said.due.value != rule.due.value { bill.due.mark = .printed }
        let account = said.account.value.filter { $0.isLetter || $0.isNumber }.uppercased()
        if !account.isEmpty { bill.account.value = account }
        if !said.reference.value.isEmpty { bill.reference.value = said.reference.value }
        if !said.due.value.isEmpty { bill.due.value = said.due.value }
        // Nothing is made up: a bill without an account or an amount is kept as such, and says so. One without an amount needs a payee and a day or a way to pay.
        // The sum `alone` is enough in Your bills, where the model is asked once more about each bill, see `BillSide`.
        let way = bill.account.value != nil || !codes.isEmpty || !said.link.value.isEmpty, who = bill.payee.value != nil, dated = bill.due.value != nil
        return bill.amount.value != nil ? (bill.account.value != nil || who || dated || alone ? bill : nil) : who && (dated || way) ? bill : nil
    }

    /// The one total that `text` names, with its currency, or nil when it names none or several.
    private static func total(_ text: String) -> (amount: String, currency: String)? {
        let l = BillRead.sums(text).totals
        guard l.count == 1, let cents = l.first, cents > 0 else { return nil }
        let amount = "\(cents / 100)." + String(format: "%02d", cents % 100)
        return (amount, coin(text, amount))
    }
    /// The currency that stands at the sum `amount` in `text`, or blank.
    private static func coin(_ text: String, _ amount: String) -> String {
        guard let cents = BillTotals.cents(amount) else { return "" }
        return text.components(separatedBy: .newlines).flatMap(Amounts.of).first { $0.currency != nil && BillTotals.cents($0.text) == cents }?.currency ?? ""
    }

    /// The name in `raw` alone, where a whole address came with it: what stands before the first part with a number in it. A name with a number, such as 1&1, is one all the same.
    static func who(_ raw: String) -> String {
        let l = raw.replacing(/[\n|·•,]|\s{2,}/, with: "\n").split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        guard let at = l.dropFirst().firstIndex(where: { $0.contains(where: \.isNumber) }) else { return raw.trimmingCharacters(in: .whitespacesAndNewlines) }
        return l[..<at].joined(separator: ", ")
    }

    /// What the rules read on `text`.
    private static func ruled(_ text: String, _ codes: [String], today: String) -> Bill {
        var rule = BillRead.read([text.components(separatedBy: "\n")], codes: codes, today: today)
        // What a UPI code names is no bank account: it stays in the code, which is the way to pay.
        if rule.scheme == "upi" { rule.account = .init() }
        if rule.amount.value == nil, codes.isEmpty { rule.currency = "" }
        if rule.amount.value != nil, codes.isEmpty, let sum = BillRead.gross(text) { rule.amount.value = sum }
        return rule
    }
    /// The account that the rules read on `text` as the one to pay into, or blank.
    static func account(on text: String) -> String { ruled(text, [], today: "1970-01-01").account.value ?? "" }
    /// Why the person has to look at the sum `sum` of the bill on `text` before any money goes, or blank. Two readings that agree are enough. When the
    /// `server` read no sum, that of the rules is enough only when the paper explains each other sum on it. It is nil for a kept bill, of which nobody
    /// knows. With `answered`, the reason that the person just answered, only what comes after it counts. The cases are in bills-check.json.
    static func reason(_ text: String, _ codes: [String], _ sum: String, _ coin: String, server: Bool?, answered: String = "") -> String {
        // The rules read a credit note or a direct debit where the model read a bill to pay.
        if answered.isEmpty, let k = BillRead.noPay(text) { return k.rawValue }
        let rule = ruled(text, codes, today: "1970-01-01")
        if rule.kind == .several { return Bill.Kind.several.rawValue }
        if answered != account, rule.differs.contains(where: { $0.field == account }) { return account }
        if server == false, rule.sums != nil { return readings }
        guard let sum = BillTotals.cents(sum) else { return "" }
        let paper = BillRead.sums(text), coded = codes.compactMap { BillCode.read($0)?.amount.flatMap(BillTotals.cents) }
        if let own = rule.amount.value.flatMap(BillTotals.cents) {
            // Of several totals with the same words the server may read a larger one than the rules. A smaller one can be a sum before tax.
            if own != sum, !coded.isEmpty || !paper.totals.contains(sum) || sum < own { return readings }
            // A sign such as € or a short form such as Fr. is not a code, so it is no other currency.
            if coin.count == 3, coin.allSatisfy(\.isLetter), !rule.currency.isEmpty, coin.uppercased() != rule.currency, BillRead.coined(text) || !codes.isEmpty { return currency }
        }
        if paper.net(sum) { return readings }
        if paper.before(sum) { return sums }
        // Also when both readings agree: of several totals only the largest is sure to be the one with tax.
        if paper.smaller(sum) { return totals }
        if server != true, rule.differs.contains(where: { $0.field == amount }) { return totals }
        // A code for the total of the paper is a second reading of it.
        if server != false || coded.contains(sum) && paper.totals.contains(sum) { return "" }
        return switch paper.open(sum) { case nil: ""; case true?: totals; case false?: sums }
    }
    /// The two accounts between which the person has to choose on the bill on `text`: the one in print and the one in the code. Nil when they are the same.
    static func accounts(_ text: String, _ codes: [String]) -> (print: String, code: String)? { ruled(text, codes, today: "1970-01-01").differs.first { $0.field == account }.map { ($0.print, $0.code) } }
    /// `i` after the person said that it has to be paid, or which `right` account is right. What they said is not asked again, and what else is in doubt
    /// on `text` is the next question.
    static func answered(_ i: Info, _ text: String, _ codes: [String], account right: String = "") -> Info {
        var i = i
        i.why = text.isBlank ? "" : reason(text, codes, i.amount, i.currency, server: nil, answered: !right.isEmpty ? account : i.why.isEmpty ? Bill.Kind.credit.rawValue : i.why)
        if !right.isEmpty { i.account = right; i.chosen = right }
        i.check = !i.why.isEmpty; i.noPay = ""
        return i
    }
    /// `i` after the person said that the money is taken by itself: a direct debit on its day.
    static func taken(_ i: Info) -> Info { var i = i; i.paper = BillPaper.debit; i.paid = i.due; i.check = false; i.why = ""; i.noPay = ""; i.codes = []; i.link = ""; return i }
    /// True when the server's model called the paper of `i` an invoice, a reminder or another paper about a debt. The rules alone take any paper with
    /// an account and a sum for a bill, such as an insurance letter of last year, and that is too little to call it late.
    static func isOwed(_ i: Info) -> Bool { !i.paper.isEmpty || !i.kind.isEmpty }
    /// The bill of an entry that `FolderPapers.fit` made history of because its day had passed, and that nobody touched since. Nil for any other entry.
    static func turnedAway(_ e: FolderEntry) -> Info? {
        guard e.kind == .event, e.label.isEmpty, !e.said, !e.added, !e.posted, e.fix == nil, !e.confirmed, let p = e.plan, let d = p.data(using: .utf8), let i = try? JSONDecoder().decode(Info.self, from: d) else { return nil }
        return isOwed(i) && i.paper != BillPaper.other && !(i.payee.isEmpty && i.amount.isEmpty) && Day(i.due) != nil ? i : nil
    }
    /// True for a bill with a check that was kept without its reason.
    static func unsaid(_ i: Info) -> Bool { i.check && i.why.isEmpty || i.held.map { $0.check && $0.why.isEmpty } == true }
    /// The `entries` of a folder with the bills whose check was kept without its reason, by a version that asked about every sum that nothing else on
    /// the paper confirms, as they are by the rules of now, or nil when there are none. Each one loses its check or gets its reason, so it is looked
    /// at once. `mails` are read only when there is one. Without its paper there is no reason to show, except what its words said against paying.
    static func rechecked(_ entries: [FolderEntry], _ mails: @autoclosure () -> [FolderMail]) -> [FolderEntry]? {
        var out = entries, any = false
        lazy var papers = mails()
        for n in entries.indices {
            guard var i = of(entries[n]), unsaid(i) else { continue }
            let e = entries[n], m = e.said || e.added ? nil : papers.first { $0.id == e.mail && !$0.text.isBlank }
            func why(_ sum: String, _ coin: String) -> String { m.map { reason($0.text, codes($0), sum, coin, server: nil) } ?? i.noPay }
            if i.check, i.why.isEmpty { i.why = why(i.amount, i.currency); i.check = !i.why.isEmpty }
            if var h = i.held, h.check, h.why.isEmpty { h.why = why(h.amount, h.currency); h.check = !h.why.isEmpty; i.held = h }
            if i.noPay.isEmpty, [Bill.Kind.credit.rawValue, Bill.Kind.collected.rawValue].contains(i.why) { i.noPay = i.why }
            out[n].plan = write(i); any = true
        }
        return any ? out : nil
    }

    private static func carryInsurer(_ i: Info, _ b: Info) -> Info {
        var o = i
        let iRefund = o.paidFull || !o.refundState.isEmpty
        let bRefund = b.paidFull || !b.refundState.isEmpty
        let iHasShare = o.shareStated
        let bHasShare = b.shareStated
        let conflict = (iHasShare && bRefund) || (iRefund && bHasShare)
        let copyShare = !iHasShare && bHasShare && !iRefund
        let copyRefund = !iRefund && bRefund && !iHasShare && (BillPaper.settled.contains(o.paper) || o.paidFull || b.paidFull)
        let copyCash = o.cashPaid.isEmpty && !b.cashPaid.isEmpty && !iHasShare && (o.paidFull || copyRefund)
        let copyShareQuote = !copyShare && o.shareQuote.isEmpty && !iRefund && !copyRefund && !bRefund && !b.shareQuote.isEmpty
        let copyTotal = o.totalAmount.isEmpty && !b.totalAmount.isEmpty && !conflict && (copyShare || copyRefund || b.insurerInvolved)
        if copyTotal { o.totalAmount = b.totalAmount }
        o.insurerInvolved = o.insurerInvolved || (b.insurerInvolved && !conflict && (!bRefund || copyRefund || iRefund))
        if o.insurerName.isEmpty, !conflict { o.insurerName = b.insurerName }
        if copyShare {
            o.ownerShare = b.ownerShare; o.ownerShareCurrency = b.ownerShareCurrency
            o.shareQuote = b.shareQuote; o.shareSourceMail = b.shareSourceMail
            o.shareStated = true
        } else if copyShareQuote {
            o.shareQuote = b.shareQuote; o.shareSourceMail = b.shareSourceMail
        }
        if copyRefund {
            o.paidFull = o.paidFull || b.paidFull
            o.refundExpected = b.refundExpected; o.refundCurrency = b.refundCurrency
            o.refundInsurer = b.refundInsurer; o.refundQuote = b.refundQuote
            o.refundSourceMail = b.refundSourceMail; o.refundState = b.refundState
        }
        if copyCash {
            o.cashPaid = b.cashPaid; o.cashPaidCurrency = b.cashPaidCurrency
        }
        return o
    }

    /// What the person said of the bill `old` of a mail, on `new`: the bill that its paper gave after that. What they typed holds, that there is no
    /// day only while the paper names none.
    static func carried(_ new: Info, _ old: Info) -> Info {
        var i = new
        if old.how == BillSections.person { i.section = old.section; i.how = old.how }
        i.named = old.named; i.beside = old.beside
        if old.typed.contains(currency), i.currency.isEmpty { i.currency = old.currency; i.typed.append(currency) }
        i = carryInsurer(i, old)
        if BillPaper.settled.contains(new.paper) { return i }
        if old.typed.contains(amount) { i.amount = old.amount; i.currency = old.currency; i.check = false; i.why = "" }
        if old.typed.contains(day) { i.due = old.due; i.counted = false } else if old.noDay, old.follows.isEmpty, i.due.isEmpty { i.noDay = true }
        i.typed = old.typed; i.owed = old.owed; i.apart = old.apart; i.parts = old.parts
        if !old.side.isEmpty { i.side = old.side; i.looked = true }
        return i
    }

    /// `carried` for the paper that has the bill of its mail, see `one`, with what it said itself kept for `released`. `alone` is false for any other: nobody knows whether a sum, a day or a word was about it.
    static func carry(_ new: Info, _ old: Info, alone: Bool, of: Of) -> Info {
        var i = carried(new, old)
        if !alone { var n = new; n.section = i.section; n.how = i.how; return n }
        let fields = [i.typed.contains(amount) ? amount : nil, i.typed.contains(day) ? day : nil, i.noDay && !new.noDay ? noDay : nil, i.owed ? owed : nil, i.side.isEmpty ? nil : side].compactMap(\.self)
        i.held = fields.isEmpty ? nil : Held(fields, new, of)
        return i
    }
    /// What the bill `i` of a paper holds of the words about the bill of its mail, and nothing that was said of `i` itself.
    static func heldOf(_ i: Info) -> Info {
        let f = i.held?.fields ?? []; var o = i
        o.typed = i.typed.filter(f.contains); o.noDay = i.noDay && f.contains(noDay); o.owed = i.owed && f.contains(owed); o.side = f.contains(side) ? i.side : ""
        return o
    }
    /// `i` as its paper said it, when another bill has more of the bill of the mail. What the person said of `i` itself after that stays.
    static func released(_ i: Info) -> Info {
        guard let h = i.held else { return i }
        var o = i; o.held = nil
        if h.fields.contains(amount) { o.amount = h.amount; o.currency = h.currency; o.check = h.check; o.why = h.why; o.typed.removeAll { $0 == amount } }
        if h.fields.contains(day) || h.fields.contains(noDay) { o.due = h.due; o.counted = h.counted; o.noDay = false; o.typed.removeAll { $0 == day } }
        if h.fields.contains(owed) { o.owed = false }
        if h.fields.contains(side) { o.side = ""; o.looked = false }
        return o
    }
    /// `i` after the person said something of its `fields` themselves.
    static func own(_ i: Info, _ fields: String...) -> Info {
        guard var h = i.held else { return i }
        var o = i; h.fields.removeAll { fields.contains($0) }; o.held = h.fields.isEmpty ? nil : h
        return o
    }

    /// The same words on both, or on one of them only.
    private static func fits(_ a: String, _ b: String) -> Bool { a.isEmpty || b.isEmpty || a.lowercased() == b.lowercased() }
    /// True for two papers of one mail that are one bill, such as an invoice twice or with its payment slip: the same sum, and nothing that one says against the other.
    static func twins(_ a: Info, _ b: Info) -> Bool {
        guard let sum = BillTotals.cents(a.amount), sum == BillTotals.cents(b.amount), a.kind == b.kind, a.paper == b.paper, a.noPay == b.noPay else { return false }
        guard fits(a.currency, b.currency), fits(BillJoin.key(a.number), BillJoin.key(b.number)), fits(BillJoin.key(a.reference), BillJoin.key(b.reference)), fits(a.due, b.due) else { return false }
        return fits(a.account, b.account) && fits(a.treated, b.treated) && fits(a.doctor, b.doctor) && (BillJoin.sender(a, b) || a.payee.isEmpty || b.payee.isEmpty)
    }
    /// `i` with what only its twin `b` says. A sum that one of them is sure of needs no look.
    static func filled(_ i: Info, _ b: Info) -> Info {
        var o = i
        for k in [\Info.payee, \.named, \.currency, \.number, \.reference, \.account, \.doctor, \.treated, \.link, \.pdfHash, \.paymentMethod, \.txId] where o[keyPath: k].isEmpty { o[keyPath: k] = b[keyPath: k] }
        if o.due.isEmpty { o.due = b.due; o.counted = b.counted }
        o.noDay = i.noDay && b.due.isEmpty; o.check = i.check && b.check; o.why = b.check ? i.why : ""; o.codes += b.codes.filter { !i.codes.contains($0) }
        if let h = i.held, h.due.isEmpty { o.held?.due = b.due; o.held?.counted = b.counted }
        if o.parts.isEmpty { o.parts = b.parts }
        return carryInsurer(o, b)
    }
    /// The place in `bills`, all that came with one mail, of the one that is the bill `of` of that mail: the only one with its number, else the
    /// only one with its sum. Nil when none or several fit, and when they add up to its sum: then the mail was about all of them. With `paid`
    /// a single bill of another sum is not taken for it either, nor one that the person said is not paid. Papers of one number are one bill, and the last of them stands for it.
    static func one(_ of: Of, _ bills: [Info], paid: Bool) -> Int? {
        let l = bills.map(released), sum = BillTotals.cents(of.amount), number = BillJoin.key(of.number)
        func coin(_ i: Int) -> Bool { fits(l[i].currency, of.currency) }
        let unpaid = l.indices.filter { !BillPaper.settled.contains(l[$0].paper) }
        let groups = Array(Dictionary(grouping: unpaid.isEmpty ? Array(l.indices) : unpaid) { i in let k = BillJoin.key(l[i].number); return k.isEmpty ? " \(i)" : k }.values)
        if groups.count > 1, let sum, groups.allSatisfy({ coin($0.last!) }) {
            let sums = groups.compactMap { BillTotals.cents(l[$0.last!].amount) }
            if sums.count == groups.count, sums.reduce(0, +) == sum { return nil }
        }
        let free = paid ? groups.filter { !$0.contains { l[$0].owed } } : groups
        var fit = free.filter { !number.isEmpty && BillJoin.key(l[$0.last!].number) == number }
        if fit.isEmpty, let sum { fit = free.filter { $0.contains { BillTotals.cents(l[$0].amount) == sum && coin($0) } } }
        if fit.isEmpty, of.loose || !paid { fit = free }
        return fit.count == 1 ? fit[0].last : nil
    }

    /// False for two bills of one mail that ask for different things on the same day: other numbers, or other sums as their papers say them.
    static func sameBill(_ a: FolderEntry, _ b: FolderEntry) -> Bool {
        guard let x = of(a).map(released), let y = of(b).map(released) else { return true }
        let n = BillJoin.key(x.number), m = BillJoin.key(y.number)
        return !n.isEmpty && !m.isEmpty ? n == m : x.amount == y.amount
    }

    /// `e` as it is when the steps have the numbers in `to`. A bill whose case did not come along is matched again.
    static func renumbered(_ e: FolderEntry, _ to: [Int: Int]) -> FolderEntry {
        guard var i = of(e), named(i).contains(where: { $0 != 0 }) else { return e }
        let into = i.into == 0 ? 0 : to[i.into], ask = i.ask == 0 ? 0 : to[i.ask], part = i.part == 0 ? 0 : to[i.part]
        if let into, let ask, let part { i.into = into; i.ask = ask; i.part = part } else { i = unmatched(i) }
        var x = e; x.plan = write(i); return x
    }
    /// After two folders became one: what names a bill that another one took the place of names the one that stays.
    static func toTwins(_ l: [FolderEntry]) -> [FolderEntry] {
        let byId = Dictionary(l.map { ($0.id, $0) }) { a, _ in a }
        var to: [Int: Int] = [:]
        for e in l where e.replaced != nil && of(e) != nil {
            var at = e, seen: Set<Int> = [e.id]
            while let r = at.replaced, seen.insert(r).inserted, let next = byId[r], of(next) != nil { at = next }
            if at.id != e.id { to[e.id] = at.id }
        }
        guard !to.isEmpty else { return l }
        return l.map { e in
            var x = e
            if var p = BillMail.paidOf(e) {
                guard to[p.step] != nil || p.asks.contains(where: { to[$0] != nil }) else { return e }
                p.step = to[p.step] ?? p.step; p.asks = p.asks.reduce(into: []) { l, n in let n = to[n] ?? n; if !l.contains(n) { l.append(n) } }
                x.plan = BillMail.writePaid(p)
            }
            else if var i = of(e), named(i).contains(where: { to[$0] != nil }) {
                i.into = to[i.into] ?? i.into; i.ask = to[i.ask] ?? i.ask; i.part = to[i.part] ?? i.part
                x.plan = write(named(i).contains(e.id) ? unmatched(i) : i)
            }
            return x
        }
    }
    static func unmatched(_ i: Info) -> Info { var o = i; o.join = ""; o.into = 0; o.ask = 0; o.rule = 0; o.part = 0; return o }
    /// The other bills that `i` names.
    private static func named(_ i: Info) -> [Int] { [i.into, i.ask, i.part] }

    /// The `entries` of one folder from a backup of before the links between bills went along: one that names something else than a bill of the
    /// same payee or number is matched again, also when only the payee fits though a number decided, as with a bill of every month, and a word that a bill is paid names no mail that is another one.
    static func mended(_ entries: [FolderEntry], _ mails: [FolderMail]) -> [FolderEntry] {
        let bills = Dictionary(entries.filter { !$0.gone }.compactMap { e in of(e).map { (e.id, $0) } }) { a, _ in a }, there = Dictionary(mails.map { ($0.id, $0) }) { a, _ in a }
        func fits(_ i: Info, _ head: Info) -> Bool { let n = BillJoin.key(head.number); return !(1...2).contains(i.rule) && BillJoin.sender(i, head) || !n.isEmpty && (n == BillJoin.key(i.number) || n == BillJoin.key(i.names)) }
        return entries.map { e in
            var x = e
            if let i = of(e) {
                if named(i).contains(where: { n in n != 0 && !(n != e.id && bills[n].map { fits(i, $0) } == true) }) { x.plan = write(unmatched(i)) }
            } else if var p = BillMail.paidOf(e), p.mail != 0, there[p.mail].map({ p.who.isEmpty || BillMail.cleanWho($0.name) == p.who }) != true { p.mail = 0; x.plan = BillMail.writePaid(p) }
            return x
        }
    }

    /// `i` as it is kept on its step.
    static func write(_ i: Info) -> String { (try? encoder.encode(i)).flatMap { String(data: $0, encoding: .utf8) } ?? "" }

    /// What the plan of `e` holds of a bill, whatever `e` is.
    static func kept(_ e: FolderEntry) -> Info? { e.plan.flatMap { $0.isEmpty ? nil : $0.data(using: .utf8) }.flatMap { try? JSONDecoder().decode(Info.self, from: $0) } }
    /// The bill of a step that this reading made, or nil for any other entry. A paper the model said is no bill has no case.
    static func of(_ e: FolderEntry) -> Info? {
        guard e.kind == .step, e.label == pay, let i = kept(e) else { return nil }
        return i.paper == BillPaper.other ? nil : i
    }

    private static func sourceMailId(_ paper: FolderMail, _ quote: String, _ mails: [FolderMail]) -> Int {
        guard !quote.isEmpty else { return 0 }
        if FolderCheck.find(paper.text, quote) != nil { return paper.id }
        if !mails.isEmpty {
            let related = mails.filter { $0.id != paper.id && ($0.part == paper.id || $0.id == paper.part) }
            return related.first { FolderCheck.find($0.text, quote) != nil }?.id ?? 0
        }
        return paper.part ?? paper.id
    }

    /// What the folder keeps of `paper`: the bill's own step and account take the place of what the model read for them, since they were checked
    /// by rule. Everything else the model read stays. `link` is where the mail of the paper said that it is paid.
    /// `mails` allows attributing insurer share/refund quotes that came from a covering mail or attached paper.
    static func merge(_ paper: FolderMail, _ model: [FolderEntry], _ bill: Bill?, _ saidPaper: BillPaper.Read? = nil, link: String = "", mails: [FolderMail] = []) -> [FolderEntry] {
        guard let bill else { return model.filter { $0.kind != .bill } }
        let lines = paper.text.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let visit = BillVisit.of(model, paper: paper.id), said = BillJoin.read(model, paper: paper.id), subs = BillSubs.read(model, paper: paper.id, sender: paper.sender)
        let settled = saidPaper.map { BillPaper.settled.contains($0.kind) } ?? false, own = BillSubs.url(saidPaper?.link.value ?? "", paper.sender)
        let read = saidPaper.map { !BillMail.splitMoney($0.amount.value).0.isEmpty } ?? false
        let doubted = saidPaper?.doubted == true, why = settled ? "" : doubted ? paid : reason(paper.text, codes(paper), bill.amount.value ?? "", bill.currency, server: read)
        var info = Info(payee: bill.payee.value ?? "", amount: bill.amount.value ?? "", currency: bill.currency, due: bill.due.value ?? "",
                        counted: bill.due.mark == .counted, account: bill.account.value ?? "", reference: bill.reference.value ?? "", check: !why.isEmpty, why: why,
                        doctor: visit?.doctor ?? "", treated: visit?.day ?? "",
                        kind: doubted ? "" : said.kind, word: said.word, number: said.number, names: said.names, collector: said.collector, lines: said.lines, sub: subs,
                        paper: saidPaper?.kind ?? "", paperWord: saidPaper?.word ?? "", paid: saidPaper.flatMap { BillPaper.settled.contains($0.kind) ? $0.day : nil } ?? "",
                        codes: settled ? [] : codes(paper), link: settled ? "" : own.isEmpty ? link : own,
                        noPay: settled ? "" : doubted ? paid : BillRead.noPay(paper.text)?.rawValue ?? "", billedTo: who(saidPaper?.billedTo.value ?? ""))
        info.marked = true
        if let sp = saidPaper {
            let refundFlow = !sp.doubted && (sp.paidFull || (BillPaper.settled.contains(sp.kind) && !sp.refundState.isEmpty))
            if sp.insurerInvolved || sp.shareStated || refundFlow {
                let totalSplit = BillPaper.normalizeMoney(sp.totalAmount.value)
                info.totalAmount = totalSplit.isEmpty ? info.amount : totalSplit
                let shareOk = sp.shareStated && !refundFlow
                let shareAmount = shareOk ? BillPaper.normalizeMoney(sp.ownerShare.value) : ""
                let shareStated = shareOk && !shareAmount.isEmpty
                info.ownerShare = shareStated ? shareAmount : ""
                info.ownerShareCurrency = shareStated ? sp.shareCurrency.value.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() : ""
                info.shareQuote = (shareStated || (sp.insurerInvolved && !refundFlow)) ? sp.shareQuote : ""
                info.shareSourceMail = sourceMailId(paper, info.shareQuote, mails)
                info.insurerInvolved = true
                info.shareStated = shareStated
                info.insurerName = who(sp.insurerName.value)
                info.paidFull = refundFlow && sp.paidFull
                let cashAmount: String = {
                    guard refundFlow else { return "" }
                    let raw = BillPaper.normalizeMoney(sp.cashPaid.value)
                    if !raw.isEmpty { return raw }
                    return (sp.kind == BillPaper.receipt || sp.kind == BillPaper.paid) ? info.amount : ""
                }()
                info.cashPaid = cashAmount
                info.cashPaidCurrency = {
                    guard refundFlow else { return "" }
                    if !sp.cashPaid.value.isEmpty { return sp.cashPaidCurrency.value.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() }
                    return !cashAmount.isEmpty ? info.currency.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() : ""
                }()
                let refundAmt = refundFlow ? BillPaper.normalizeMoney(sp.refundExpected.value) : ""
                info.refundExpected = refundAmt
                info.refundCurrency = (refundFlow && !refundAmt.isEmpty) ? sp.refundCurrency.value.trimmingCharacters(in: .whitespacesAndNewlines).uppercased() : ""
                info.refundInsurer = refundFlow ? who(sp.refundInsurer.value) : ""
                info.refundQuote = refundFlow ? sp.refundQuote : ""
                info.refundSourceMail = sourceMailId(paper, info.refundQuote, mails)
                info.refundState = refundFlow ? sp.refundState : ""
            }
        }
        func entry(_ kind: FolderEntry.Kind, _ label: String, _ words: String, _ quote: String) -> FolderEntry {
            FolderEntry(kind: kind, label: label, words: words, quote: quote, mail: paper.id, at: paper.at)
        }
        var step = entry(.step, pay, words(info), quote(lines, due: info.due, amount: info.amount))
        step.yours = true; step.due = info.due
        step.plan = (try? encoder.encode(info)).flatMap { String(data: $0, encoding: .utf8) }
        // What the model said of the paper is kept in the step, not as entries of their own.
        var out = model.filter { $0.kind != .bill && $0.kind != .subscription && !($0.mail == paper.id && ($0.kind == .step && $0.label == pay || $0.kind == .number && $0.label == "account")) }
        out.append(step)
        if let a = bill.account.value, let line = lines.first(where: { BillCheck.bare($0).contains(a) }) {
            // In groups of four, as banks print it, so that it breaks between groups at a large text size.
            var n = entry(.number, "account", "Account", line); n.value = stride(from: 0, to: a.count, by: 4).map { i in String(Array(a)[i..<min(i + 4, a.count)]) }.joined(separator: " ")
            out.append(n)
        }
        return out
    }

    /// The words of the step: who and how much. The day stands beside them wherever a step is shown. A direct debit or a receipt says
    /// what happened, not what to do. The same as Android's `FolderBill.pay`.
    static func words(_ i: Info) -> String {
        let who = i.from.isEmpty ? [] : ["\(i.from),"], money = sum(i).map { [$0] } ?? []
        if i.isRefundFlow {
            let cash = BillTotals.shown(i.cashPaidShown, i.cashPaidShownCurrency)
            return (["Paid full"] + who + (cash.isEmpty ? [] : [cash])).joined(separator: " ")
        }
        if i.unstatedShare || i.shareCurrencyMismatch {
            return i.from.isEmpty ? "Check who pays" : "Check who pays, \(i.from)"
        }
        if i.insurerPaysAll {
            let coin = i.currency.isEmpty ? "" : " \(i.currency)"
            return "0.00\(coin) yours · Insurer pays \(BillTotals.shown(i.wholeBill, i.currency))."
        }
        switch i.paper {
        case BillPaper.debit: return (["Collected"] + who + money).joined(separator: " ")
        case BillPaper.receipt, BillPaper.paid: return (["Paid"] + who + money).joined(separator: " ")
        default: return (["Pay"] + who + (money.isEmpty ? ["the bill"] : money)).joined(separator: " ")
        }
    }

    /// "84.20 EUR", or nil when the paper gives no sum. Uses owner share when a stated split or insurer-pays-all applies.
    static func sum(_ i: Info) -> String? {
        if i.isSplitShare || i.insurerPaysAll {
            return [i.ownerPayable, i.ownerPayableCurrency].filter { !$0.isEmpty }.joined(separator: " ")
        }
        return i.amount.isEmpty ? nil : [i.amount, i.currency].filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// The line that names the pay-by day, else the one that says how many days, else the one with the amount.
    private static func quote(_ lines: [String], due: String, amount: String) -> String {
        let dated = due.isEmpty ? [] : lines.filter { BillCheck.days($0).contains(due) }
        if let l = dated.first(where: { paying.hit($0) }) ?? dated.last { return l }
        if let l = lines.first(where: { daysWord.hit($0) }) { return l }
        if let c = BillCheck.cents(amount), let l = lines.first(where: { BillRead.holds($0, c) }) { return l }
        return lines.first ?? ""
    }

    /// True when the folder reads a mailbox: one is turned on for it, or a mail is in it. A folder of papers only has no mail to look for.
    static func readsMail(_ f: Folder) -> Bool { readsMail(boxes: f.boxIds, f.mails) }
    static func readsMail(boxes: Set<Int>, _ mails: [FolderMail]) -> Bool { !boxes.isEmpty || mails.contains { !$0.isPaper } }

    /// The payee as the folder's name, when the folder holds papers only, has the app's first name, and the person gave none.
    static func name(name: String, given: String, boxes: Set<Int>, _ mails: [FolderMail], _ entries: [FolderEntry]) -> String? {
        guard given.trimmingCharacters(in: .whitespaces).isEmpty, name == defaultName, !readsMail(boxes: boxes, mails) else { return nil }
        let payee = entries.filter { !$0.gone }.sorted { ($0.at, $0.id) < ($1.at, $1.id) }.compactMap(of).last?.payee ?? ""
        return payee.isEmpty ? nil : payee
    }

    /// The newest bill of the folder whose step is not taken out. A receipt of a part is about its bill, with what is left of it.
    static func newest(_ state: FolderState) -> (FolderEntry, Info)? {
        let bills = state.bills
        guard let last = bills.last else { return nil }
        guard let g = state.groups.first(where: { g in (g.rest != nil || g.owed.isSplitShare || g.owed.unstatedShare || g.owed.shareCurrencyMismatch || g.effectiveInsurerPaysAll || g.newest.info.isRefundFlow) && g.all.contains { $0.id == last.0.id } }), let step = bills.first(where: { $0.0.id == g.newest.id })?.0 else { return last }
        return (step, g.owed)
    }

    /// The sentence on top of a folder that holds a bill, drawn from the bill alone: always in a folder of papers only, see `drawn`, and in one
    /// that reads mail while no model wrote a sentence. A model's sentence could say what a bill cannot hold, such as an answer to wait for. It
    /// names no step: Your turn under it does. Nil when the folder holds no bill, or a model's sentence stands.
    static func line(boxes: Set<Int>, said: String, _ state: FolderState, today: Day) -> String? {
        guard !readsMail(boxes: boxes, state.mails) || said.isBlank, let (e, i) = newest(state) else { return nil }
        if i.isRefundWaiting {
            let cash = BillTotals.shown(i.cashPaidShown, i.cashPaidShownCurrency)
            let wait = !i.refundExpected.isEmpty ? BillTotals.shown(i.refundExpected, i.refundCurrency.isEmpty ? i.cashPaidShownCurrency : i.refundCurrency) : ""
            return "Paid full - Refund expected. Cash paid \(cash)." + (wait.isEmpty ? " Refund expected · sum not stated yet." : " Waiting: \(wait).")
        }
        if i.isRefundReceived {
            let cash = BillTotals.shown(i.cashPaidShown, i.cashPaidShownCurrency)
            return "Paid full · Refund received. Cash paid \(cash)."
        }
        if i.unstatedShare || i.shareCurrencyMismatch {
            let who = i.from.isEmpty ? "A bill" : "A bill from \(i.from)"
            return "Check who pays. \(who)."
        }
        if i.insurerPaysAll {
            let coin = i.currency.isEmpty ? "" : " \(i.currency)"
            return "0.00\(coin) yours · Insurer pays \(BillTotals.shown(i.wholeBill, i.currency))."
        }
        if i.isSplitShare {
            let owner = BillTotals.shown(i.ownerShare, i.ownerPayableCurrency), whole = BillTotals.shown(i.wholeBill, i.currency)
            let split = "Your part \(owner) of \(whole), the insurer pays the rest."
            guard state.stepCards.contains(where: { $0.id == e.id }) else { return split }
            guard let d = Day(i.due) else { return "\(split) It names no day." }
            return d < today ? "\(split) The pay-by day was \(day(d, today))." : "\(split) To pay by \(day(d, today))."
        }
        let head = (i.from.isEmpty ? "A bill" : "A bill from \(i.from)") + (sum(i).map { ", \($0)" } ?? "")
        let paid = Day(i.paid)
        if i.paper == BillPaper.debit {
            return "\(head), " + (paid.map { $0 < today ? "collected \(BillCases.short($0, today)), not checked." : "collected on \(BillCases.short($0, today))." } ?? "collected.")
        }
        if i.paper == BillPaper.receipt || i.paper == BillPaper.paid {
            return "\(head), " + (paid.map { "paid \(BillCases.short($0, today)), by mail." } ?? "paid, by mail.")
        }
        if BillSide.asks(i) { return "\(head). It is not known whether you sent it." }
        if state.askedBills.contains(where: { $0.id == e.id }) { return "\(head). It is not known whether it is paid." }
        guard state.stepCards.contains(where: { $0.id == e.id }) else { return "\(head), paid\(state.paidBy(e) == nil ? "" : ", you said")." }
        guard let d = Day(i.due) else { return "\(head). It names no day." }
        if d < today { return "\(head). The pay-by day was \(day(d, today))." }
        return "\(head), to pay by \(day(d, today))" + (i.counted ? ", counted from the date of the bill." : ".")
    }

    /// The sentence on top of the folder page. While the bill's step is open it says nothing the Your turn card under it says: only that the
    /// day was counted, when it was. Nil where a model's sentence stands, as for `line`. The same as Android's `FolderBill.page`.
    static func page(boxes: Set<Int>, said: String, _ state: FolderState, today: Day) -> String? {
        guard let line = line(boxes: boxes, said: said, state, today: today) else { return nil }
        guard let (e, i) = newest(state), state.stepCards.contains(where: { $0.id == e.id }) else { return line }
        return i.counted && !i.due.isEmpty ? "The pay-by day is counted from the date of the bill." : ""
    }

    /// True when the app draws the sentence from the bill and asks no model: a folder of papers only that holds a bill.
    static func drawn(boxes: Set<Int>, _ state: FolderState) -> Bool { !readsMail(boxes: boxes, state.mails) && state.bills.last != nil }

    /// "Wed 30 Dec", with the year when it is not this year's.
    static func day(_ d: Day, _ today: Day) -> String {
        let s = "\(["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"][d.weekday - 1]) \(d.day) \(["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"][d.month - 1])"
        return d.year == today.year ? s : "\(s) \(d.year)"
    }

    private static let paying = Finder(#"(?i)zahl|überweis|begleich|fällig|\bpay|\bdue\b|\bsettle"#)
    private static let daysWord = Finder(#"(?i)\b\d{1,3}\s+(tagen?|wochen?|days?|weeks?)\b"#)
    private static var encoder: JSONEncoder { let e = JSONEncoder(); e.outputFormatting = .sortedKeys; return e }
}
