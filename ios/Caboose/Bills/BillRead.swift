import Foundation

/// A bill as it was read: each field with where it comes from, and what does not fit.
nonisolated struct Bill: Codable, Equatable, Sendable {
    enum Kind: String, Codable { case pay, collected, credit, several, nothing }
    /// `sum` is a number whose check sum is right, `adds` an amount that the bill confirms by itself, `compare` one that a person has to look at.
    enum Mark: String, Codable { case code, sum, adds, printed, counted, compare, missing, typed }
    struct Field: Codable, Equatable {
        var value: String?, mark = Mark.missing
        /// A picture of the place on the bill where it stands.
        var cut: String?
        init(_ value: String? = nil, _ mark: Mark = .missing) { self.value = value; self.mark = value == nil ? .missing : mark }
    }
    /// `currency` is that of the sum in the code, nil for the one of the card.
    struct Differ: Codable, Equatable { var field: String, code: String, print: String, currency: String? = nil }
    struct Abroad: Codable, Equatable { var account: String, sender: String }

    var kind = Kind.pay
    var payee = Field(), account = Field(), amount = Field(), reference = Field(), due = Field()
    /// The fields of a New Zealand transfer or an Australian BPAY bill.
    var particulars = Field(), codeField = Field(), biller = Field()
    /// nz (New Zealand account), au (BPAY) or upi (a UPI code), nil for the euro codes.
    var scheme: String?
    /// Blank while the paper leaves it open, see `coins`.
    var currency = "EUR"
    /// The currencies that the person picks from when the paper leaves it open.
    var coins: [String]?
    /// A gap in the sum can part two numbers, as in "2 250,00": the person picks one of these. `amount` is the first of them until then.
    var sums: [String]?
    /// Several accounts with a right sum, of which the person picks one, and those that were misread.
    var accounts: [String] = [], wrong: [String] = []
    var differs: [Differ] = [], abroad: Abroad?
    /// The codes to pick from when there are several.
    var payments: [Payment] = []
    /// The code whose contents are handed over as they are. Nil once a field is not from it.
    var code: Payment?
    /// `code` while another sum stands on the card, for when the person picks the sum of the code after all. Never handed over from here.
    var codeBefore: Payment?
    /// The sum that the person confirmed on the letter of this bill, kept until one of several payments is picked.
    var confirmed: String?

    // MARK: What became of it

    /// The person said that the marked lines are right.
    var matched = false
    /// It was handed to the bank app and nobody said yet what came of it.
    var left: Date?
    /// It was handed over at least once, so its account is one that is known.
    var used = false
    var paid: Date?, reminder: Date?
    /// The person chose Keep or Not now. Nil in bills from before the question.
    enum Keep: String, Codable { case ask, kept, skipped }
    var keep: Keep?
    /// Deleted from the list of payees.
    var forgotten = false
    /// The file of the bill itself.
    var original: String?
    /// The server was needed for it and did not answer.
    var unread = false
    /// Your bills that its paper went into by itself or that it was started from, and the row of the paper there, for Undo. See `BillsKeep`.
    var keptIn: UUID?, keptPaper: Int?
    /// It went out of Your bills again, or came from there, so it does not go in by itself.
    var keepDone: Bool?
    /// Its paper is one of a medical bill of Your bills, or of a card with one, so it asks for the screen lock while the person said nothing about it.
    /// Nil on a card from before 0.20.0, for which Your bills is asked, see `BillLink`.
    var medical: Bool?
    /// The sum is what was left of the bill in Your bills after a part was paid, see `left(_:rest:)`.
    var rest: Bool?
    /// The person said that it is not paid while Your bills could not take that back: a receipt settles it there, or that folder is closed.
    var owed: Bool?
    /// The person said on the card that it is no bill while Your bills had none of it to say that of.
    var none: Bool?
    /// Insurer share or refund-expected metadata carried from Your bills onto a chat bill card (omitted when nil for legacy compatibility).
    struct Insurer: Codable, Equatable, Sendable {
        var wholeBill = "", ownerShare = "", ownerCurrency = "", shareCurrency = "", insurerRest = "", insurerName = ""
        var shareQuote = "", shareSourceMail = 0, shareAnsweredByUser = false
        var unstatedShare = false, shareCurrencyMismatch = false, insurerPaysAll = false
        var refundFlow = false, refundState = "", cashPaid = "", cashPaidCurrency = ""
        var refundExpected = "", refundCurrency = "", refundInsurer = "", refundQuote = ""
        var senderAsksRest = "", reminderFeeFlag = ""
        var isSplitShare: Bool { !refundFlow && !unstatedShare && !shareCurrencyMismatch && !insurerPaysAll && (BillTotals.cents(ownerShare) ?? 0) > 0 && (BillTotals.cents(insurerRest) ?? 0) > 0 }
        var isRefundWaiting: Bool { refundFlow && (refundState == FolderBill.refundExpected || refundState == FolderBill.refundUnstated) }
        var isRefundReceived: Bool { refundFlow && refundState == FolderBill.refundReceived }
        init(from i: FolderBill.Info, senderAsksRest: String = "", reminderFeeFlag: String = "") {
            wholeBill = i.wholeBill; ownerShare = i.ownerShare; ownerCurrency = i.ownerPayableCurrency
            shareCurrency = i.ownerShareCurrency.isEmpty ? i.currency : i.ownerShareCurrency
            insurerRest = i.insurerRest; insurerName = i.insurerName
            shareQuote = i.shareQuote; shareSourceMail = i.shareSourceMail; shareAnsweredByUser = i.shareAnsweredByUser
            unstatedShare = i.unstatedShare; shareCurrencyMismatch = i.shareCurrencyMismatch; insurerPaysAll = i.insurerPaysAll
            refundFlow = i.isRefundFlow; refundState = i.refundState; cashPaid = i.cashPaidShown; cashPaidCurrency = i.cashPaidShownCurrency
            refundExpected = i.refundExpected; refundCurrency = i.refundCurrency; refundInsurer = i.refundInsurer; refundQuote = i.refundQuote
            self.senderAsksRest = senderAsksRest; self.reminderFeeFlag = reminderFeeFlag
        }
    }
    var insurer: Insurer?

    /// Old bills that went to the bank app stay kept. A new bill counts only after Keep.
    var isKept: Bool { !forgotten && (keep == .kept || (keep == nil && used)) }

    /// Puts `value` and `currency` in place of the amount, with `mark`. The code is the sum that was read, so another sum drops it and the code is made again from the card.
    /// A UPI or Swiss code without a sum of its own stays: it says no other sum, and the app cannot make a new one.
    mutating func setAmount(_ value: String?, currency: String? = nil, mark: Mark) {
        rest = nil
        let old = amount.value, coin = currency ?? self.currency, changed = value != old || coin != self.currency, cut = amount.cut
        amount = .init(value, mark)
        if value == old { amount.cut = cut }
        if currency != nil { coins = nil }
        if value != old || mark != .compare { sums = nil }
        if let currency, currency != self.currency {
            // The open question is about the sum of the code, which stays in its own currency.
            for i in differs.indices where differs[i].field == "amount" && differs[i].currency == nil { differs[i].currency = self.currency }
            self.currency = currency
        }
        if changed, let p = code, !([.upi, .swiss].contains(p.kind) && p.amount == nil && p.misread != true && p.currency == coin) { code = nil; codeBefore = p }
    }
    /// The card of a bill whose sum the person typed on its page: that sum stands on it and is said to be theirs. `own` is the bill as its page
    /// holds it. A code for another sum is not offered, and of several payments only one that fits.
    func yours(_ own: Bill) -> Bill {
        guard let sum = own.amount.value, [.pay, .several, .nothing].contains(kind) else { return self }
        func fits(_ p: Payment) -> Bool { p.amount == nil || BillTotals.cents(p.amount!) == BillTotals.cents(sum) && (own.currency.isEmpty || p.currency.uppercased() == own.currency.uppercased()) }
        let left = payments.filter(fits)
        var b = self
        if kind == .several, left.count > 1 { b.payments = left; b.confirmed = [sum, own.currency].filter { !$0.isEmpty }.joined(separator: " "); return b }
        if left.count == 1 { b.confirmed = nil; b.pick(left[0]) } else if kind != .pay {
            // Nothing on the paper itself says where the money goes, so what the page has is compared with it.
            func look(_ f: Field) -> Field { .init(f.value, f.value == nil ? .missing : .compare) }
            b.kind = .pay; b.payments = []; b.payee = look(own.payee); b.account = look(own.account); b.reference = look(own.reference)
        }
        b.setAmount(sum, currency: own.currency.isEmpty ? nil : own.currency, mark: .typed)
        b.differs.removeAll { $0.field == "amount" }; b.codeBefore = nil
        return b
    }
    /// The card with what the person `said` on the page of the bill. What the payee had last time is worked out by the card itself, about the account it has now.
    func with(_ said: BillsPage.Said) -> Bill {
        var b = self
        func plain(_ a: String) -> String { a.filter { !$0.isWhitespace }.uppercased() }
        // The question about two accounts is answered when the one that the person took is one of them, and else it is asked. So it is when only another account was found this time.
        if !said.account.isEmpty, b.kind == .pay, b.account.value == nil, b.accounts.isEmpty, b.wrong.isEmpty {
            // Another paper of the bill names the account that this one does not.
            b.account = .init(said.account, .sum); b.code = nil; b.codeBefore = nil
        } else if !said.account.isEmpty, let d = b.differs.first(where: { $0.field == "account" }) {
            if plain(said.account) == plain(d.print) { b.settle(d, print: true) } else if plain(said.account) == plain(d.code) { b.settle(d, print: false) }
        } else if !said.account.isEmpty, let found = b.account.value, plain(found) != plain(said.account) {
            b.differs.insert(b.account.mark == .code ? .init(field: "account", code: found, print: said.account) : .init(field: "account", code: said.account, print: found), at: 0)
        }
        if let ins = said.insurer { b.insurer = ins }
        guard let typed = said.typed else { return b }
        if said.rest { return b.left(typed, rest: true) }
        if let ins = said.insurer, ins.isSplitShare {
            var out = b.yours(typed)
            if out.amount.mark == .typed { out.amount.mark = .printed }
            out.insurer = ins
            return out
        }
        return b.yours(typed)
    }
    /// The card with the sum that is to pay of the bill `own` now, for a new way to pay: what is left of it, or the whole when `rest` is false. Nobody typed that sum.
    func left(_ own: Bill, rest: Bool) -> Bill {
        var b = yours(own)
        if b.amount.mark == .typed { b.amount.mark = .printed }
        b.rest = rest; b.left = nil
        return b
    }
    /// The question `d` is answered: `print` says that the print is right, else the code. What else does not fit gets its own question, and a second
    /// tap on the same one answers nothing.
    mutating func settle(_ d: Differ, print: Bool) {
        guard differs.contains(d) else { return }
        if print {
            if d.field == "account" { account = .init(d.print, .sum); abroad = nil } else { setAmount(d.print, mark: .printed) }
            code = nil; codeBefore = nil
        } else if d.field == "account", account.value != d.code {
            account = .init(d.code, .sum); abroad = nil; code = nil; codeBefore = nil
        } else if d.field == "amount" {
            if d.code != amount.value || (d.currency ?? currency) != currency { setAmount(d.code, currency: d.currency, mark: .code) }
            // The code itself comes back where it says all that the card says.
            if code == nil, let p = codeBefore { code = p; if PaymentPicture.kept(self) == nil { code = nil } }
            codeBefore = nil
        }
        differs.removeAll { $0 == d }
    }
}

/// Finds in the codes and the words of a bill what has to be paid. All of it is data from a stranger: a sentence in it can add a number to look
/// at and nothing else. The shared cases are in `bills.json`.
nonisolated enum BillRead {
    /// `pages` are the words of each page, line by line.
    static func read(_ pages: [[String]], codes: [String], today: String) -> Bill {
        let lines = pages.flatMap(\.self).map(tidy).filter { !$0.isEmpty }, text = lines.joined(separator: "\n")
        // Where the same stands in two codes, the European one is the better to hand over.
        var payments: [Payment] = []
        for p in codes.compactMap(BillCode.read).sorted(by: { $0.kind == .epc && $1.kind != .epc }) where !payments.contains(where: { $0.same(p) }) { payments.append(p) }
        if payments.count > 1 { var b = Bill(); b.kind = .several; b.payments = payments; b.keep = .ask; return b }

        var b = words(lines, text, today)
        if b.amount.value != nil, let either = reading(lines).either { b.sums = either; b.amount.mark = .compare }
        guard let p = payments.first else {
            let somewhere = b.account.value != nil || !b.accounts.isEmpty || !b.wrong.isEmpty || b.biller.value != nil, paid = b.kind == .pay && paid(lines, today)
            // Many bills name no account that a transfer takes. A sum alone, without a day or a word that asks for it, stands on any paper.
            if !somewhere, b.amount.value == nil || b.kind == .pay && (paid || b.due.value == nil && !paper(lines).asks) { b = Bill(); b.kind = .nothing }
            if paid { b.kind = .nothing }
            return b
        }
        b.use(p)
        let found = accounts(text).good
        if let a = p.account, !found.isEmpty, !found.contains(a) { b.differs.append(.init(field: "account", code: a, print: found[0])) }
        let printed = total(lines)
        if let a = p.amount, let t = printed?.cents, t != BillCheck.cents(a), !lines.contains(where: { holds($0, BillCheck.cents(a)!) }) { b.differs.append(.init(field: "amount", code: a, print: BillCheck.amount(cents: t))) }
        b.abroad = abroad(b.account.value, text)
        return b
    }
    /// True for a receipt or another paper that says that its sum was paid. One with a day to pay by still asks for it.
    static func paid(_ text: String, today: String) -> Bool { paid(text.components(separatedBy: "\n").map(tidy).filter { !$0.isEmpty }, today) }
    private static func paid(_ lines: [String], _ today: String) -> Bool { due(lines, today) == nil && total(lines).map { paper(lines).paid($0.cents) } == true }
    private static let anyLabel = Finder(#"(?i)\b(particulars?|code|biller|ref|reference|crn|account|name|payee|amount|due|total)\b"#)
    private static func labelled(_ re: Finder, _ lines: [String]) -> String? {
        for (i, l) in lines.enumerated() {
            guard let g = re.groups(l).first, let cap = g[1] else { continue }
            var v = cap.trimmingCharacters(in: .whitespaces).trimmingCharacters(in: CharacterSet(charactersIn: ": "))
            if v.isEmpty, i + 1 < lines.count {
                let next = lines[i + 1]
                if !next.isEmpty && !anyLabel.hit(next) && accounts(next).good.isEmpty && accounts(next).bad.isEmpty { v = next }
            }
            let tidy = v.replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression).trimmingCharacters(in: .whitespaces)
            if !tidy.isEmpty { return tidy }
        }
        return nil
    }
    private static func digitsAt(_ re: Finder, _ lines: [String], _ range: ClosedRange<Int>) -> String? {
        guard let v = labelled(re, lines) else { return nil }
        let d = v.filter { !$0.isWhitespace }
        return range.contains(d.count) && d.allSatisfy(\.isNumber) ? d : nil
    }
    private static let nzParticulars = Finder(#"(?i)^\s*particulars?\b\s*:?\s*(.*)$"#)
    private static let nzCode = Finder(#"(?i)^\s*code\b\s*:?\s*(.*)$"#)
    private static let nzReference = Finder(#"(?i)^\s*reference\b\s*:?\s*(.*)$"#)
    private static let bpayBiller = Finder(#"(?i)^\s*(?:bpay\s+)?biller(?:\s+(?:code|no\.?|number))?\b\s*:?\s*(.*)$"#)
    private static let bpayRef = Finder(#"(?i)^\s*(?:ref|reference|customer\s+reference(?:\s+number)?|crn)\b\s*:?\s*(.*)$"#)
    private static func localCurrency(_ printed: String, _ text: String, _ local: String) -> String {
        if printed.isEmpty { return local }
        if printed == "USD" && !text.uppercased().contains("USD") && text.contains("$") { return local }
        return printed
    }
    /// What the words of a paper say when there may be nothing to pay: a direct debit or a credit note. A code on it does not change that.
    /// The cases are in bills-ways.json.
    static func noPay(_ text: String) -> Bill.Kind? {
        let lines = text.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let said = lines.joined(separator: " ").replacingOccurrences(of: #"(?<=[a-zäöüß)])[.!?]\s"#, with: "\n", options: .regularExpression).components(separatedBy: "\n")
        if lines.contains(where: credit.hit) || said.contains(where: refund.hit) { return .credit }
        return said.contains { collected.hit($0) && !offer.hit($0) } ? .collected : nil
    }
    private static func words(_ lines: [String], _ text: String, _ today: String) -> Bill {
        var b = Bill()
        if let k = noPay(text) { b.kind = k }
        let found = accounts(text)
        let nzGood = found.good.first { BillCheck.nzCanonical($0) != nil }
        let nzBad = found.bad.first { BillCheck.nzCanonical($0) != nil }
        let isNz = nzGood != nil || nzBad != nil
        if let biller = digitsAt(bpayBiller, lines, 2...12), !isNz {
            b.scheme = "au"; b.payee = .init(payee(lines), .compare); b.biller = .init(biller, .compare)
            let ref = digitsAt(bpayRef, lines, 2...20) ?? reference(lines, text)?.value
            b.reference = .init(ref, .compare)
            if let t = total(lines) { b.amount = .init(BillCheck.amount(cents: t.cents), t.adds ? .adds : .compare); b.currency = localCurrency(t.currency, text, "AUD") } else { b.currency = "AUD" }
            if let d = due(lines, today) { b.due = .init(d.day, d.counted ? .counted : .printed) }
            b.keep = .ask
            return b
        }
        if isNz {
            b.scheme = "nz"; b.payee = .init(payee(lines), .compare)
            if let a = nzGood { b.account = .init(a, .sum) } else {
                b.accounts = found.good.filter { $0 != nzGood }
                let wrong = found.bad.filter { BillCheck.nzCanonical($0) != nil }
                b.wrong = wrong.isEmpty ? found.bad : wrong
            }
            let ref = labelled(nzReference, lines) ?? reference(lines, text)?.value
            b.reference = .init(ref.map { String($0.prefix(12)) }, .compare)
            b.particulars = .init(labelled(nzParticulars, lines).map { String($0.prefix(12)) }, .compare)
            b.codeField = .init(labelled(nzCode, lines).map { String($0.prefix(12)) }, .compare)
            if let t = total(lines) { b.amount = .init(BillCheck.amount(cents: t.cents), t.adds ? .adds : .compare); b.currency = localCurrency(t.currency, text, "NZD") } else { b.currency = "NZD" }
            if let d = due(lines, today) { b.due = .init(d.day, d.counted ? .counted : .printed) }
            b.keep = .ask
            return b
        }
        if found.good.count == 1 { b.account = .init(found.good[0], .sum) } else { b.accounts = found.good }
        if found.good.isEmpty { b.wrong = found.bad }
        b.payee = .init(payee(lines), .compare)
        if let r = reference(lines, text) { b.reference = .init(r.value, r.sum ? .sum : .compare) }
        let t = total(lines)
        if let t { b.amount = .init(BillCheck.amount(cents: t.cents), t.adds && !t.currency.isEmpty ? .adds : .compare) }
        // Without a printed currency the account gives one, and a person has to look.
        let printed = t?.coins ?? BillCoin.of(text), account = found.good.first.map { String($0.prefix(2)) } ?? ""
        let coins = !printed.isEmpty ? printed : euro.contains(account) ? ["EUR"] : BillCoin.usual
        b.currency = coins.count == 1 ? coins[0] : ""
        b.coins = coins.count == 1 ? nil : coins
        if let d = due(lines, today) { b.due = .init(d.day, d.counted ? .counted : .printed) }
        b.abroad = abroad(b.account.value, text)
        b.keep = .ask
        return b
    }
    private static let euro: Set<String> = ["AD", "AT", "BE", "BG", "CY", "DE", "EE", "ES", "FI", "FR", "GR", "HR", "IE", "IT", "LT", "LU", "LV", "MC", "MT", "NL", "PT", "SI", "SK", "SM"]
    /// One line with single gaps. A row of a table has bars.
    static func tidy(_ s: String) -> String { s.replacingOccurrences(of: "|", with: " ").split(whereSeparator: \.isWhitespace).joined(separator: " ") }

    // MARK: Account

    private static let starts = Finder(#"(?<![A-Za-z0-9])[A-Z]\s?[A-Z][\s'\x{2019}`\x{00B4}]?\d\s?\d"#)
    /// What a camera reads into the gaps of a number. The check sum says whether the rest is right.
    private static let specks: Set<Character> = ["'", "\u{2019}", "`", "\u{B4}"]
    /// Every run that has the length of an account, with a right sum and without. Also without the word IBAN, and in the boxes of a slip.
    static func accounts(_ text: String) -> (good: [String], bad: [String]) {
        let t = text as NSString
        var good: [String] = [], bad: [String] = []
        for p in starts.places(text) {
            var run = "", broken = false, rest = t.substring(from: p.location)[...]
            guard let want = BillCheck.length(String(rest.filter { !$0.isWhitespace }.prefix(2))) else { continue }
            while run.count < want, let c = rest.first, c.isWhitespace || specks.contains(c) || c.isASCII && (c.isNumber || c.isUppercase) {
                if c.isNewline { broken = true } else if !c.isWhitespace, !specks.contains(c) { run.append(c) }
                rest = rest.dropFirst()
            }
            guard run.count == want, rest.first.map({ $0.isLetter || $0.isNumber }) != true else { continue }
            if let a = BillCheck.account(run) { if !good.contains(a) { good.append(a) } } else if !broken, !bad.contains(run) { bad.append(run) }
        }
        let nz = BillCheck.nzAccounts(text)
        for a in nz.good where !good.contains(a) { good.append(a) }
        for a in nz.bad where !good.contains(a) && !bad.contains(a) { bad.append(a) }
        return (good, bad)
    }
    private static let tax = Finder(#"(?i:ust|umsatzsteuer|mwst|vat|uid|tva)[^\n]{0,30}?\b([A-Z]{2})[A-Z]?[-\s]?[\d.]{8,12}"#)
    /// The tax number says where the sender is.
    private static func abroad(_ account: String?, _ text: String) -> Bill.Abroad? {
        guard let account, let home = tax.groups(text).first?[1], BillCheck.length(home) != nil, BillCheck.length(String(account.prefix(2))) != nil, !account.hasPrefix(home) else { return nil }
        return .init(account: String(account.prefix(2)), sender: home)
    }

    // MARK: Whether there is something to pay

    // The same rules as on Android. A fee that will be charged says nothing about an account.
    private static let collected = Finder(#"(?i)\b(buchen|ziehen|belasten|buchten) wir\b.*(lastschrift|konto)|\b(wird|werden|wurde)\b.*(abgebucht|eingezogen|per (sepa-?)?lastschrift|per bankeinzug)|\bcollected by direct debit|\bwill be (collected|debited)\b|\bwill be (taken|charged)\b.*\b(from|to) your\b.*\b(account|card)\b|\bwe will (collect|debit)\b|\bwe will take\b.*\bfrom your\b.*\b(account|card)\b"#)
    private static let offer = Finder(#"(?i)\b(nutzen sie|können sie|möchten sie|wünschen sie|wenn sie|falls sie|künftig|in zukunft|if you|you can|you could|would you like)\b"#)
    private static let credit = Finder(#"(?i)^(?:(gutschrift|credit note|stornorechnung|rechnungskorrektur)\b[^€,]{0,25})$"#)
    private static let refund = Finder(#"(?i)\b(wird|werden)\b.*\b(ihrem|ihnen|ihr)\b.*\b(gutgeschrieben|erstattet|überwiesen)|\büberweisen wir (ihnen|auf ihr)|\bwill be (refunded|credited)"#)

    // MARK: Amount

    /// Whether the paper prints a currency at all.
    static func coined(_ text: String) -> Bool { !BillCoin.of(text).isEmpty }
    /// What the sums on `text` say of each other.
    static func sums(_ text: String) -> BillSums { paper(text.components(separatedBy: "\n").map(tidy).filter { !$0.isEmpty }) }
    /// The total with its tax, when both stand on one line, such as "Gesamtbetrag 48,50 EUR inkl. 7,74 EUR MwSt". The card of a bill asks about such a line.
    static func gross(_ text: String) -> String? { total(text)?.gross.map { BillCheck.amount(cents: $0) } }
    /// `coins` is what its currency can be, see `BillCoin`, and `currency` is blank when that is not one.
    typealias Total = (at: Int, rank: Int, cents: Int, adds: Bool, coins: [String], currency: String, gross: Int?)
    private static func total(_ text: String) -> Total? { total(text.components(separatedBy: "\n").map(tidy).filter { !$0.isEmpty }) }
    /// The labelled total, and whether the bill confirms it: the lines before it add up to it, or it stands on a second place. `gross` is the largest sum on its line, when the others there are its net sum and its tax.
    static func total(_ lines: [String]) -> Total? { reading(lines).total }
    /// True when `line` has the sum of `cents`, also behind a gap.
    static func holds(_ line: String, _ cents: Int) -> Bool { BillSums.sums(line).contains(cents) || BillSums.sums(line, behind: true).contains(cents) }
    private static func paper(_ lines: [String]) -> BillSums { BillSums(lines, behind: reading(lines).behind) }
    /// The total by the reading of the sums that adds up. A price of one that is as large as the end of the total proves nothing: "5 days at 250,00"
    /// and "Total 1 250,00". Where a gap can part a quantity from a price and nothing on the paper tells which it is, `either` has the two sums. A
    /// quantity stands in a row or at a plain "Total", never at words such as "Amount due".
    private static func reading(_ lines: [String]) -> (behind: Bool, total: Total?, either: [String]?) {
        let whole = total(lines, behind: false)
        guard lines.contains(where: { l in Amounts.of(l).contains { $0.tail != nil } }) else { return (false, whole, nil) }
        let other = total(lines, behind: true)
        guard let whole, let other, whole.cents != other.cents else {
            if let other, other.adds, whole?.adds != true { return (true, other, nil) }
            return (false, whole, nil)
        }
        if !whole.adds, above(lines, other, { counted($0, first: true) || counted($0) }) { return (true, other, nil) }
        let clear = whole.adds ? !above(lines, other, { counted($0) }) : (whole.rank < 2 || Amounts.gapped(lines.joined(separator: "\n"))) && !above(lines, other, { _ in true })
        if clear { return (false, whole, nil) }
        return (false, whole, [whole, other].map { BillCheck.amount(cents: $0.cents) })
    }
    /// At least two lines above the total give it, each read behind its gap, and each of them `fits`.
    private static func above(_ lines: [String], _ t: Total, _ fits: (String) -> Bool) -> Bool {
        let rows = lines[..<t.at].compactMap { l in BillSums.sums(l, behind: true).last.map { (l, $0) } }
        return rows.indices.contains { from in
            var s = 0
            for i in from..<rows.count {
                guard fits(rows[i].0) else { return false }
                s += rows[i].1; if i > from, s == t.cents { return true }
            }
            return false
        }
    }
    /// A number stands before the last sum of `l`, or before its `first`, as a quantity does.
    private static func counted(_ l: String, first: Bool = false) -> Bool {
        let all = Amounts.of(l)
        guard let m = first ? all.first : all.last else { return false }
        return m.tail != nil || countBefore.hit((l as NSString).substring(to: m.at.location))
    }
    private static let countBefore = Finder(#"(?:^|\s)\d{1,4}\s*$"#)
    private static func total(_ lines: [String], behind: Bool) -> Total? {
        let each = lines.map { BillSums.sums($0, behind: behind) }
        let paper = BillSums(lines, behind: behind), ranks = lines.map(paper.rank)
        for rank in 0...3 {
            var hits: [(cents: Int, at: Int, after: String, next: String, early: Bool)] = []
            for (i, l) in lines.enumerated() where ranks[i] == rank {
                guard let at = BillSums.place(rank, l) else { continue }
                let after = (l as NSString).substring(from: at.upperBound)
                let below = each[i].isEmpty && i + 1 < lines.count && each[i + 1].count == 1 && lines[i + 1].count(where: \.isLetter) <= 4, lineAt = below ? i + 1 : i, next = below ? lines[lineAt] : ""
                if let c = BillSums.sums(after, behind: behind).last ?? (below ? each[lineAt].first : each[i].last ?? (coins.hit(after) ? BillCheck.one(after) : nil)), c > 0, !paper.net(c), !paper.tax(lineAt) { hits.append((c, lineAt, after, next, paper.early(l))) }
            }
            let chosen = hits.filter { !$0.early }
            let left = chosen.isEmpty ? hits : chosen
            if let (c, lineAt, after, next, _) = paper.plan ? left.first : left.last {
                let l = lines[lineAt]
                let all = each.flatMap(\.self), first = all.firstIndex(of: c) ?? 0
                var sum = 0, adds = all.count { $0 == c } > 1
                for (n, a) in all[..<first].reversed().enumerated() { sum += a; if n > 0, sum == c { adds = true } }
                if each[lineAt].count > 1 || paper.plan { adds = false }
                let coins = BillCoin.at(c, l, next.isEmpty || lineAt == 0 ? "" : lines[lineAt - 1], lines.joined(separator: "\n"))
                return (lineAt, rank, c, adds, coins, coins.count == 1 ? coins[0] : "", BillSums.taxed.hit(l) ? each[lineAt].max() : nil)
            }
        }
        return nil
    }
    private static let coins = Finder(#"€|\bEUR\b|\bEuro\b|\bCHF\b|\bUSD\b|\bAUD\b|\bNZD\b|\bINR\b|₹|Rs\.?|\$|\bGBP\b|£|\bCZK\b|\bPLN\b|\bSEK\b|\bDKK\b|\bNOK\b|\bHUF\b"#)

    // MARK: Reference

    private static let purpose = Finder(#"(?i)(?:^|\b)(verwendungszweck|zahlungsreferenz|payment reference|reference for payment|buchungszeichen|kassenzeichen)(?: \([^)]*\))?(:?) ?(.*)$"#)
    private static let please = Finder(#"(?i)\b(bitte|please|unter angabe)\b.*\b(an|angeben|angabe|nennen|state|quote|mention|include|give)\b"#)
    private static let number = Finder(#"(?<![\w./-])(?=[\w./-]*\d)[\p{L}\d][\p{L}\d]*(?:[./_-][\p{L}\d]+)*"#)
    private static let numbered = #"(?:rechnungs|kunden|vertrags|mitglieds|beleg|auftrags|bestell|akten)[- ]?(?:nummer|nr\.?|konto(?:nummer)?)|(?:invoice|customer|bill|contract|account|member(?:ship)?|order) (?:number|no\.?)|aktenzeichen"#
    private static let labels = Finder("(?i)\\b(\(numbered))")
    private static let invoice = Finder(#"(?i)\b(?:rechnungs?[- ]?(?:nummer|nr\.?|no\.?)|beleg[- ]?(?:nummer|nr\.?)|invoice (?:number|no\.?|#)|bill (?:number|no\.?))(?!\w):? ?(.*)$"#)

    private static func reference(_ lines: [String], _ text: String) -> (value: String, sum: Bool)? {
        func next(_ i: Int) -> String { i + 1 < lines.count ? lines[i + 1] : "" }
        // What is meant for the transfer wins.
        for (i, l) in lines.enumerated() {
            guard let g = purpose.groups(l).first, g[2] == ":" || l.lowercased().hasPrefix((g[1] ?? "").lowercased()) else { continue }
            let v = (g[3] ?? "").isEmpty ? next(i) : g[3]!
            if please.hit(v) || v.isEmpty || v.hasSuffix(" an.") || v.hasSuffix(" an") { continue }
            return BillCheck.creditor(v).map { ($0, true) } ?? BillCheck.slip(v).map { ($0, true) } ?? (String(v.prefix(140)), false)
        }
        for l in lines { if let r = creditor(in: l) { return (r, true) } }
        // Then the number that the bill asks to state, also when it only says which one.
        for (i, _) in lines.enumerated() where lines[i].range(of: #"(?i)\b(bitte|please|unter angabe)\b"#, options: .regularExpression) != nil {
            let said = please.hit(lines[i]) ? lines[i] : lines[i] + " " + next(i)
            guard please.hit(said) else { continue }
            if let n = numbers(said).first { return (n, false) }
            if let name = labels.groups(said).first?[1], let v = value(of: name, lines) { return (v, false) }
        }
        for (i, l) in lines.enumerated() { if let g = invoice.groups(l).first, let n = numbers(g[1] ?? "").first ?? ((g[1] ?? "").isEmpty ? numbers(next(i)).first : nil) { return (n, false) } }
        for l in lines where l.lowercased().hasPrefix("rechnung ") { if let n = numbers(l).first { return (n, false) } }
        return nil
    }
    private static func value(of name: String, _ lines: [String]) -> String? {
        for (i, l) in lines.enumerated() where !please.hit(l) {
            guard let r = l.range(of: name, options: .caseInsensitive) else { continue }
            let after = String(l[r.upperBound...])
            if let n = numbers(after).first ?? (after.count < 3 && i + 1 < lines.count ? numbers(lines[i + 1]).first : nil) { return n }
        }
        return nil
    }
    private static let gaps = Finder(#"(?<![A-Za-z0-9])RF\d\d(?: ?[A-Z0-9]{1,4})+(?![A-Za-z0-9])"#), digits = Finder(#"(?<!\d)(?:\d ?){26}\d(?!\d)"#)
    private static func creditor(in l: String) -> String? { gaps.groups(l).first?[0].flatMap(BillCheck.creditor) ?? digits.groups(l).first?[0].flatMap(BillCheck.slip) }
    /// What can be the number of something: no date, no amount and no account.
    private static func numbers(_ s: String) -> [String] {
        number.groups(s).compactMap { $0[0] }.filter { n in n.count { $0.isNumber } >= 2 && BillCheck.days(n).isEmpty && BillSums.sums(n).isEmpty && BillCheck.account(n) == nil }
    }

    // MARK: Payee

    private static let gets = Finder(#"(?i)(?:^|\b)(zahlungsempfänger(?:in)?|empfänger(?:in)?|kontoinhaber(?:in)?|begünstigte[r]?|account holder|payee|beneficiary|zahlung an|zahlbar an|überweisung an|payable to)\b(:?) ?(.*)$"#)
    /// Who gets the money at the start of a line, in the languages of the bills that are read. The same words as on Android.
    private static let titles = Finder(#"(?i)^(?:(?:account|name of(?: the)? account) (?:holder|name|owner)|account name|beneficiary(?: name)?|name des kontoinhabers|(?:konto / )?zahlbar an|pay(?:able)? to|make payment to|(?:op|ten) name van|t\. ?n\. ?v\.|(?:naam )?rekeninghouder|begunstigde|b[eéÉ]n[eéÉ]ficiaire|titulaire du compte|[aàÀäÄ] l['\x{2019}]ordre de|beneficiario|intestatario(?: del)?(?: conto)?|titular de la cuenta)(?!\p{L})\s?:?\s?(.*)$"#)
    private static let forms = Finder(#"(?<!\w)(GmbH|mbH|AG|KGaA|KG|OHG|UG|GbR|SE|eG|e\. ?V\.|e\. ?K\.|Ltd|Inc|SA|S\.A\.|SAS|SARL|B\.V\.|BV|NV|Srl|PLC|LLC)(?!\w)"#)
    /// The name beside the account, not the one on top: a company often collects for somebody else.
    private static func payee(_ lines: [String]) -> String? {
        for (i, l) in lines.enumerated() {
            guard let rest = titles.groups(l).first?[1] ?? gets.groups(l).first?[3] else { continue }
            for v in rest.isEmpty ? lines[(i + 1)...].prefix(2).map(\.self) : [rest] {
                if let n = name(v) { return n }
            }
        }
        // Without a label only a company counts that stands in the line of its account.
        for l in lines where !accounts(l).good.isEmpty || !accounts(l).bad.isEmpty { if let n = name(l), forms.hit(n) { return n } }
        // Or right beside it.
        guard let at = lines.firstIndex(where: { !accounts($0).good.isEmpty }) ?? lines.firstIndex(where: { $0.contains("IBAN") }) else { return nil }
        for i in [at - 1, at - 2, at - 3, at + 1] where lines.indices.contains(i) && forms.hit(lines[i]) && BillSums.sums(lines[i]).isEmpty { if let n = name(lines[i]) { return n } }
        return nil
    }
    private static func name(_ s: String) -> String? {
        let cut = s.range(of: #"(?i),|;|\biban\b|\bbic\b|\bkonto\b"#, options: .regularExpression).map { String(s[..<$0.lowerBound]) } ?? s, n = cut.trimmingCharacters(in: .whitespaces.union(.init(charactersIn: ":")))
        guard (2...70).contains(n.count), n.contains(where: \.isLetter), accounts(n).good.isEmpty, accounts(n).bad.isEmpty else { return nil }
        return n
    }

    // MARK: Due date

    private static let until = Finder(#"(?i)\b(fällig\w*|zahlbar|zahlungsziel|zahltermin|zahlungstermin|(?:zahlen|zahlung|überweisen|begleichen)\b.{0,80}?\bbis|due(?: date)?|[aàÀäÄ] (?:r[eéÉ]gler|payer) avant|(?:betaal|betalen|voldoen) v[oó][oó]r|pay(?:able|ment)?(?: is)?(?: due)? (?:by|until|before))\b(.*)$"#)
    private static let dated = Finder(#"(?i)\b(rechnungsdatum|belegdatum|ausstellungsdatum|invoice date|date of invoice|bill date|datum|date|vom)\b(.*)$"#)
    private static let counts = ["ein": 1, "eine": 1, "one": 1, "zwei": 2, "two": 2, "drei": 3, "three": 3, "vier": 4, "four": 4, "fünf": 5, "five": 5, "sechs": 6, "six": 6, "sieben": 7, "seven": 7, "acht": 8, "eight": 8, "zehn": 10, "ten": 10, "vierzehn": 14, "fourteen": 14, "dreißig": 30, "thirty": 30]
    private static let within = Finder("(?i)\\b(\\d{1,2}|\(counts.keys.sorted { $0.count > $1.count }.joined(separator: "|"))) (tag|woche|monat|day|week|month)(?:e|en|n|s)?\\b")
    private static let pays = Finder(#"(?i)\b(innerhalb|binnen|within|zahlbar|zahlungsziel|fällig|payable|netto|net)\b"#)

    /// The printed day, else the one that "within four weeks" comes to from the date of the bill.
    private static func due(_ lines: [String], _ today: String) -> (day: String, counted: Bool)? {
        // The day for a smaller sum is not the one for the whole.
        let paper = paper(lines), all = Array(lines.enumerated())
        for (i, l) in all.filter({ !paper.early($1) }) + all.filter({ paper.early($1) }) {
            guard let rest = until.groups(l).first?[2] else { continue }
            // A label can stand over its value, and a sentence can go on in the next line.
            if let d = (BillCheck.days(rest).first ?? (i + 1 < lines.count && (rest.count < 4 || rest.hasSuffix("bis") || rest.hasSuffix("by")) ? BillCheck.days(lines[i + 1]).first : nil)), BillCheck.near(d, today) { return (d, false) }
        }
        if let d = asked(lines, today) { return (d, false) }
        for (i, l) in lines.enumerated() where pays.hit(l) {
            let both = l + (i + 1 < lines.count ? " " + lines[i + 1] : "")
            guard let g = (within.groups(l).first ?? within.groups(both).first), let word = g[1]?.lowercased(), let n = Int(word) ?? counts[word], let unit = g[2]?.lowercased() else { continue }
            guard let from = lines.compactMap({ dated.groups($0).first?[2].flatMap { BillCheck.days($0).first } }).first, BillCheck.near(from, today) else { return nil }
            let by: (Int, Calendar.Component) = switch unit { case "tag", "day": (n, .day); case "woche", "week": (7 * n, .day); default: (n, .month) }
            return BillCheck.add(by.0, by.1, to: from).map { ($0, true) }
        }
        return nil
    }

    private static let askedUntil = Finder(#"(?i)\b(?:bis(?: spätestens)?(?: zum)?|until|by|before)\s+(?=\d)"#)
    private static let payWords = Finder(#"(?i)betrag|ausgleich|begleich|überweis|\bzahl|\bpay|\bsettle|\bamount"#)
    private static let cutOff = Finder(#"(?i)berücksichtigt|eingegangen|verbucht|gebucht|zahlungseingang|considered|received|processed|credited|booked"#)
    private static let sentenceEnd = Finder(#"(?<=[a-zäöüß)])[.!?]\s"#)
    /// The rule when no label stands at the day: "den Betrag bis zum 27.12.2026 auszugleichen". A sentence that says what is counted already names no day to pay by.
    private static func asked(_ lines: [String], _ today: String) -> String? {
        for (i, l) in lines.enumerated() {
            let text = ((i > 0 && !".!?:".contains(lines[i - 1].last ?? ".")) ? lines[i - 1] + " " : "") + l, ns = text as NSString
            var from = 0
            for end in sentenceEnd.places(text).map({ $0.location + 1 }) + [ns.length] {
                let s = ns.substring(with: NSRange(location: from, length: end - from)) as NSString; from = end
                guard payWords.hit(s as String), !cutOff.hit(s as String) else { continue }
                for r in askedUntil.places(s as String) {
                    if let d = BillCheck.days(String(s.substring(from: r.location + r.length).prefix(24))).first, BillCheck.near(d, today) { return d }
                }
            }
        }
        return nil
    }

    // MARK: What a model says

    /// The two sums that a line with `amount` can mean, when a model took one side of a gap and the sum stands nowhere else.
    static func either(_ lines: [String], _ amount: String) -> [String]? {
        let all = lines.map(tidy).flatMap(Amounts.of), gapped = Amounts.gapped(lines.joined(separator: "\n"))
        guard !all.contains(where: { $0.tail == nil && $0.text == amount }) else { return nil }
        return all.first { $0.tail != nil && ($0.text == amount && !gapped || $0.tail == amount) }.map { [$0.text, $0.tail!] }
    }

    /// `words` as the page has them, or nil when they are not there as whole words. Gaps and capitals may differ.
    static func quoted(_ words: String, _ page: String) -> String? {
        let parts = words.split(whereSeparator: \.isWhitespace).map { NSRegularExpression.escapedPattern(for: String($0)) }
        guard !parts.isEmpty, words.count <= 200 else { return nil }
        return Finder("(?i)(?<![\\p{L}\\p{N}])(?<!\\d[.,])" + parts.joined(separator: "\\s+") + "(?![\\p{L}\\p{N}])(?![.,]\\d)").groups(page).first?[0].map(tidy)
    }
    /// What of an answer counts.
    static func kept(_ said: [String: String], _ lines: [String], today: String) -> [String: String] {
        let page = lines.map(tidy).joined(separator: "\n")
        var out: [String: String] = [:]
        for (k, v) in said {
            guard let q = quoted(v, page) else { continue }
            switch k {
            case "amount": out[k] = BillCheck.one(q).map { BillCheck.amount(cents: $0) }
            case "due": out[k] = BillCheck.days(q).first.flatMap { BillCheck.near($0, today) ? $0 : nil }
            case "payee": if q.count <= 70, accounts(q).good.isEmpty { out[k] = q }
            case "reference": if q.count <= 140 { out[k] = BillCheck.creditor(q) ?? q }
            case "particulars", "code": if q.count <= 12 { out[k] = q }
            case "biller": let d = q.filter { !$0.isWhitespace }; if (2...12).contains(d.count), d.allSatisfy(\.isNumber) { out[k] = d }
            default: break
            }
        }
        return out
    }
}

nonisolated extension Bill {
    /// One of several payments on the same bill, picked by the person. When it asks for another sum than the one they confirmed on the letter, they
    /// say which one is right.
    mutating func pick(_ p: Payment) {
        use(p)
        guard let sum = confirmed else { return }
        self = confirming(sum); confirmed = nil
        if let a = p.amount, let mine = amount.value, a != mine || p.currency != currency { differs = [.init(field: "amount", code: a, print: mine, currency: p.currency == currency ? nil : p.currency)] }
    }
    /// Takes the fields of a code. What it leaves open stays as the words say it.
    mutating func use(_ p: Payment) {
        kind = .pay; payments = []; coins = nil; if p.amount != nil { sums = nil }; code = p.misread == true ? nil : p; accounts = []; wrong = []
        if p.kind == .upi { scheme = "upi" }
        let compare = p.kind == .upi
        if let v = p.payee { payee = .init(v, compare ? .compare : .code) }
        if let v = p.reference { reference = .init(v, .code) } else if !p.sound { reference = .init() }
        if let v = p.due { due = .init(v, .code) }
        if let v = p.amount { amount = .init(v, compare ? .compare : .code); currency = p.currency } else { currency = p.currency }
        // Beside a code that was misread the words do not count either.
        account = .init(p.account, .code)
        if let w = p.wrong { wrong = [w] }
    }
    /// Adds what a model found for the fields that the rules left empty.
    mutating func add(_ found: [String: String]) {
        func put(_ f: inout Field, _ key: String) { if f.value == nil, let v = found[key] { f = .init(v, .compare) } }
        put(&payee, "payee"); if amount.value == nil, let v = found["amount"] { setAmount(v, mark: .compare) }; put(&reference, "reference")
        if due.value == nil, let v = found["due"] { due = .init(v, .printed) }
        put(&particulars, "particulars"); put(&codeField, "code"); put(&biller, "biller")
        if scheme == "nz" { if let v = reference.value, v.count > 12 { reference = .init(String(v.prefix(12)), .compare) } }
    }
}
