import Foundation

/// What the page of Your bills shows and in which words, see "The page" in docs/design/bills-folder.md: what to pay next, what Caboose could not
/// settle, the month, what is taken by itself, and the way to all bills. The cases are in bills-page.json, which both apps are held to. Pure.
/// The same as `BillsPage` of the Android app.
nonisolated enum BillsPage {
    /// Rows of a list before "3 more".
    static let rows = 2
    /// Rows that one tap on "3 more" adds, so that a page with many hundred bills stays quick.
    static let more = 25
    /// Rows under Have a look before "3 more".
    static let looks = 3
    /// A last day to cancel that is this near stands on the row.
    private static let cancelSoon = 30

    /// What the words of the paper say against paying `i`, also when the person typed the sum, else blank.
    static func noPay(_ i: FolderBill.Info) -> String {
        switch i.noPay {
        case Bill.Kind.credit.rawValue: "This may be a credit note."
        case Bill.Kind.collected.rawValue: "This may be taken from your account by itself."
        case FolderBill.paid: "This may be paid already."
        default: ""
        }
    }
    /// What stands beside the account of the bill `c` where it is copied or shown as a code, else blank: what the paper says against paying, and that
    /// the account is new, as the payment card says it. The account that this payee had in the `book` counts before those of its papers.
    @MainActor static func warn(_ c: BillCase, _ book: BillBook) -> String {
        [noPay(c.info), book.other(than: details(c.info), UUID()).map(BillWords.changed) ?? c.newAccount].filter { !$0.isEmpty }.joined(separator: " ")
    }
    /// Why the person is asked to look at the sum of `i`.
    static func checkWhy(_ i: FolderBill.Info) -> String {
        let s = noPay(i)
        if !s.isEmpty { return s }
        return switch i.why {
        case Bill.Kind.several.rawValue: "The paper has codes for more than one payment, so look at the paper."
        case FolderBill.account: "The code and the print name two different accounts, so look at the paper."
        case FolderBill.currency: "Caboose read two different currencies, so look at the paper."
        case FolderBill.totals: "The paper names more than one total, so look which one is to pay."
        case FolderBill.sums: "The paper names more than one sum, so look which one is to pay."
        default: "Caboose read two different totals, so look at the paper."
        }
    }

    /// What the page of a bill asks before it can be paid: whether the person sent it, whether it has to be paid, which account is right, its sum, or its day.
    enum Ask: String { case sent, pay, account, sum, day }
    static func ask(_ i: FolderBill.Info) -> Ask {
        if BillSide.asks(i) { return .sent }
        if i.check, [Bill.Kind.credit.rawValue, Bill.Kind.collected.rawValue, FolderBill.paid].contains(i.why) { return .pay }
        if i.check, i.why == FolderBill.account { return .account }
        return i.check || i.missing.contains(FolderBill.amount) ? .sum : .day
    }
    /// Nobody knows whether there is anything to pay, so nothing is offered to pay with until the person answers, however old the bill is.
    static func doubted(_ i: FolderBill.Info) -> Bool { i.check && ask(i) == .pay }
    /// The question of `ask` as the heading of the page.
    static func question(_ i: FolderBill.Info) -> String {
        switch ask(i) {
        case .sent: "Did you send this invoice?"
        case .pay: "Do you have to pay this?"
        case .account: "Which account is right?"
        // With several payments on one paper there is no total.
        case .sum: i.check && i.why == Bill.Kind.several.rawValue ? "How much do you have to pay?" : "What is the total?"
        case .day: "Until when do you have to pay?"
        }
    }

    /// What the page is: its bills, or what it says when there are none.
    enum Face { case bills, looking, waiting, nothing, noMail }

    /// `any`: a bill or a sender to ask about. `on`: a mailbox is on. `failing`: one of them did not answer, so nobody can say that there is no bill.
    static func face(any: Bool, on: Bool, first: Bool, failing: Bool) -> Face { any ? .bills : !on ? .noMail : failing ? .waiting : first ? .looking : .nothing }

    /// True while the first look goes on. `boxes` are the mailboxes that are on: whether their span was read to its end once, and whether they fail
    /// now. One that fails does not hold back the rest for good once another was read.
    static func first(_ boxes: [(done: Bool, fails: Bool)]) -> Bool { !boxes.isEmpty && (!boxes.contains(where: \.done) || boxes.contains { !$0.done && !$0.fails }) }

    // MARK: To pay next

    /// What keeps a bill from being paid as it is, in one line, or nil. Such a bill stands under Have a look and not under To pay next.
    static func need(_ c: BillCase) -> String? {
        if let how = c.asked?.how {
            return how == BillMail.howYou ? "You said you paid the bill of this mail" : how == BillMail.howStatement ? "Your statement says the bill of this mail is paid" : "A mail says the bill of this mail is paid"
        }
        if !c.open { return c.compare == nil ? nil : "May be the same bill as another one" }
        if BillSide.asks(c.info) { return "Did you send this invoice?" }
        if c.compare != nil { return "May be the same bill as another one" }
        if doubted(c.info) { return "There may be nothing to pay" }
        if c.info.unstatedShare || c.info.shareCurrencyMismatch { return "Check who pays" }
        if c.unknown { return nil }
        if c.info.check, ask(c.info) == .account { return "The account needs a check" }
        if c.info.missing.contains(FolderBill.amount) { return "The amount could not be read" }
        if c.info.check { return "The amount needs a check" }
        if c.info.missing.contains(FolderBill.day) { return "The day to pay by could not be read" }
        return nameless(c) ? "Caboose could not read who it is from" : nil
    }
    /// `need` on a row of Have a look. Several bills of one mail ask the same, so their sums tell them apart.
    static func look(_ c: BillCase) -> String { [c.asked == nil ? "" : sum(c), need(c) ?? ""].filter { !$0.isEmpty }.joined(separator: ". ") }
    /// True when the page of `c` asks the person for its amount or its day before anything else.
    static func asks(_ c: BillCase) -> Bool { !c.info.unstatedShare && !c.info.shareCurrencyMismatch && need(c) != nil && c.compare == nil && c.asked == nil && (c.info.check || !c.info.missing.isEmpty) }
    /// Nothing names who sent the bill. The person looks at its paper before they pay anybody.
    static func nameless(_ c: BillCase) -> Bool { c.name == BillCases.nameless }

    /// Every bill to pay that needs no look, by its day. Those of which the person said that there is no day are last.
    static func next(_ cases: [BillCase]) -> [BillCase] { BillCases.order(cases.filter { $0.open && !$0.unknown && need($0) == nil }) }
    static func needs(_ cases: [BillCase]) -> [BillCase] { BillCases.order(cases.filter { need($0) != nil }) }
    /// The bills found long after their day, which one question asks about.
    static func old(_ cases: [BillCase]) -> [BillCase] { BillCases.order(cases.filter { $0.unknown && need($0) == nil }) }

    /// The state of a bill in one line: "Late, 2 days", "Reminder 1, pay by Mon 28 Dec", "Pay by Wed 30 Dec".
    static func line(_ c: BillCase) -> String {
        if let n = need(c) { return n }
        if !c.senderAsksRest.isEmpty || c.info.insurerPaysAll || c.info.isRefundFlow { return c.state }
        if !c.open || c.unknown || c.payBy.isEmpty { return c.state }
        if c.state == "To pay" { return c.payBy }
        if c.state.hasPrefix("Due ") || c.state.hasPrefix("Late") { return c.state }
        return "\(c.state), \(c.payBy.prefix(1).lowercased() + c.payBy.dropFirst())"
    }
    /// The sum of a bill, blank when none could be read: a currency alone says nothing.
    static func sum(_ c: BillCase) -> String {
        if c.info.isSplitShare || c.info.insurerPaysAll || c.info.isRefundFlow { return c.amount }
        return c.info.amount.isEmpty ? "" : c.amount
    }
    static func lamp(_ c: BillCase) -> BillCase.Lamp { need(c) != nil ? .amber : c.lamp }

    /// What the bill is for, as far as its paper says: "Treatment on 14 Oct", "Electricity". Blank when nothing does, and for a medical bill while the
    /// lock is `shut`: its rows show the name, the amount and the day to pay by, and no more.
    static func about(_ c: BillCase, _ today: Day, shut: Bool) -> String {
        if shut && c.medical { return "" }
        if let d = Day(c.info.treated) { return "Treatment on \(BillCases.short(d, today))" }
        let what = c.info.sub.what.trimmingCharacters(in: .whitespaces), word = c.section == "fines" || c.section == "taxes" ? c.info.paperWord.trimmingCharacters(in: .whitespaces) : "", s = what.isEmpty ? word : what
        return s.prefix(1).uppercased() + s.dropFirst()
    }
    /// Exact STE-100 split-bill sentence for a stated partial share.
    static func splitLine(_ i: FolderBill.Info) -> String {
        let owner = BillTotals.shown(i.ownerShare, i.ownerPayableCurrency)
        let whole = BillTotals.shown(i.wholeBill, i.currency)
        return "Your part \(owner) of \(whole), the insurer pays the rest."
    }
    /// Short row/Your-turn line for a stated partial share.
    static func splitShortLine(_ i: FolderBill.Info) -> String {
        "Your part of \(BillTotals.shown(i.wholeBill, i.currency)). Insurer pays the rest."
    }
    /// Button text for marking a bill paid (owner share amount when split share).
    static func paidButton(_ c: BillCase) -> String {
        c.info.isSplitShare && !c.amount.isEmpty ? "I paid \(c.amount)" : "I paid it"
    }
    /// Button text for paying a bill (owner share amount when split share).
    static func payButton(_ c: BillCase) -> String {
        c.info.isSplitShare && !c.amount.isEmpty ? "Pay \(c.amount)" : "Pay"
    }
    /// The last line of a row: insurer reminder/share/refund context, what was paid of the bill, else what it is for.
    static func note(_ c: BillCase, _ today: Day, shut: Bool) -> String {
        if !c.senderAsksRest.isEmpty {
            return "Sender asks for the rest: \(c.senderAsksRest)." + (c.reminderFeeFlag.isEmpty ? "" : " \(c.reminderFeeFlag)")
        }
        if c.info.isSplitShare {
            if c.open { return splitShortLine(c.info) }
            let rest = BillTotals.shown(c.info.insurerRest, c.info.currency)
            return rest.isEmpty ? "" : "Insurer rest: \(rest) (not your debt)"
        }
        if c.info.isRefundWaiting {
            let cash = BillTotals.shown(c.info.cashPaidShown, c.info.cashPaidShownCurrency)
            let wait = c.info.refundState == FolderBill.refundExpected && !c.info.refundExpected.isEmpty
                ? BillTotals.shown(c.info.refundExpected, c.info.refundCurrency.isEmpty ? c.info.cashPaidShownCurrency : c.info.refundCurrency)
                : ""
            return wait.isEmpty ? "Cash paid \(cash) · sum not stated yet" : "Cash paid \(cash) · Waiting \(wait)"
        }
        if c.info.isRefundReceived {
            return "Cash paid \(BillTotals.shown(c.info.cashPaidShown, c.info.cashPaidShownCurrency))"
        }
        return c.open && !c.part.isEmpty ? c.part : about(c, today, shut: shut)
    }
    static func spoken(_ c: BillCase, _ today: Day, shut: Bool) -> String { [c.name, BillCases.spokenAmount(c.info), line(c), note(c, today, shut: shut)].compactMap { $0?.isEmpty == false ? $0 : nil }.joined(separator: ". ") + "." }

    /// The days of the bills behind "2 more": "Wed 30 and Thu 31 Dec", or the first and the last of more.
    static func days(_ rest: [BillCase], _ today: Day) -> String {
        let l = Set(rest.compactMap(\.due)).sorted()
        guard let a = l.first, let b = l.last else { return "No pay-by day" }
        if a == b { return FolderBill.day(a, today) }
        if l.count > 2 { return "\(FolderBill.day(a, today)) to \(FolderBill.day(b, today))" }
        return (a.month == b.month && a.year == b.year ? "\(FolderBill.day(a, a).split(separator: " ").prefix(2).joined(separator: " "))" : FolderBill.day(a, today)) + " and \(FolderBill.day(b, today))"
    }

    // MARK: Old bills

    static func oldTitle(_ n: Int) -> String { n == 1 ? "Is this paid?" : "Are these \(n) bills paid?" }
    static func oldLine(_ old: [BillCase], _ today: Day) -> String {
        old.count == 1 ? "No reminder came since." : "Their day has passed, and no reminder came since." + (old.compactMap(\.due).min().map { " The oldest is from \(month($0, today))." } ?? "")
    }
    static func oldPaid(_ n: Int) -> String { n == 1 ? "It is paid" : "All \(n) paid" }
    static func oldDay(_ c: BillCase, _ today: Day) -> String { c.due.map { "Was due \(FolderBill.day($0, today))" } ?? c.state }
    /// A bill on the card that asks about the older ones, as its row in the list shows it. What it is for stays out, also of a medical one. `day` is only of a single bill.
    struct Older: Equatable { let name: String, sum: String, day: String, spoken: String }
    static func oldRows(_ old: [BillCase], _ today: Day) -> [Older] {
        old.prefix(older).map { c in
            let day = old.count == 1 ? oldDay(c, today) : ""
            return Older(name: c.name, sum: sum(c), day: day, spoken: [c.name, BillCases.spokenAmount(c.info) ?? "", day].filter { !$0.isEmpty }.joined(separator: ". ") + ".")
        }
    }
    static func oldMore(_ n: Int) -> String { n > older ? "And \(n - older) more" : "" }
    private static let older = 3

    // MARK: The month

    /// What the sums of the month leave out, or blank. `unknown` are those of the month that may be paid already. The page asks about them and lists them by themselves.
    static func notCounted(_ cases: [BillCase], unknown: Int = 0) -> String {
        let open = cases.filter { $0.open && (!$0.unknown || need($0) != nil) }, none = open.count { $0.info.missing.contains(FolderBill.amount) }
        let other = open.count { !$0.info.missing.contains(FolderBill.amount) && ($0.info.check || $0.info.unstatedShare || $0.info.shareCurrencyMismatch || $0.compare != nil || $0.asked != nil || nameless($0)) }
        return [none == 0 ? nil : none == 1 ? "1 bill without an amount is not counted." : "\(none) bills without an amount are not counted.",
                other == 0 ? nil : other == 1 ? "1 bill that needs a look is not counted." : "\(other) bills that need a look are not counted.",
                unknown == 0 ? nil : unknown == 1 ? "1 older bill may be paid already, so it is not counted." : "\(unknown) older bills may be paid already, so they are not counted."].compactMap(\.self).joined(separator: " ")
    }

    // MARK: Subscriptions

    /// What one provider takes by itself: the newest bill as `sub`, the `older` ones, and the line of its row.
    struct Taken: Equatable, Identifiable { let sub: BillSubs.Sub, older: [BillCase], line: String, lamp: BillCase.Lamp; var id: Int { sub.id } }

    private static func byItself(_ c: BillCase) -> Bool { c.section == BillSections.subscriptions && (c.info.paper == BillPaper.debit || c.info.paper == BillPaper.receipt && !c.info.sub.billing.isEmpty) }

    /// The subscriptions, which are only what is taken by itself, one for each provider. Those to cancel soon are first, then the soonest charge.
    static func taken(_ cases: [BillCase], _ today: Day) -> [Taken] {
        let far = Day("9999-12-31")!, never = Day("0001-01-01")!
        let by = Dictionary(grouping: cases.filter(byItself)) { c in BillSections.payeeKey(c.info.sub.provider.isEmpty ? c.read : c.info.sub.provider) + "|" + c.info.currency }
        let all = by.values.map { l -> (t: Taken, soon: Day, charge: Day) in
            let sorted = l.sorted { ($0.paid ?? never, $0.id) < ($1.paid ?? never, $1.id) }, newest = sorted.last!
            // A contract that came with an earlier bill still says how this one ends.
            let data = sorted.reduce(BillSubs.Data()) { $0.merged($1.info.sub) }, s = BillSubs.sub(newest.with(data), today)
            let soon = s.cancelBy.flatMap { $0 >= today && $0 <= today.plus(days: cancelSoon) ? $0 : nil }, charge = charge(newest, today)
            let line: String
            if let soon { line = "Cancel by \(FolderBill.day(soon, today))" + (s.yearly && data.renewal.value.lowercased() != BillSubs.none ? ", or it runs another year" : "") }
            else if let charge { line = "Next charge \(FolderBill.day(charge, today))" }
            else if let p = newest.paid { line = "Last taken \(FolderBill.day(p, today))" }
            else { line = s.end }
            return (Taken(sub: s, older: sorted.dropLast().reversed(), line: line, lamp: soon != nil ? .amber : .off), soon ?? far, charge ?? far)
        }
        return all.sorted { ($0.soon, $0.charge, $0.t.sub.name, $0.t.sub.id) < ($1.soon, $1.charge, $1.t.sub.name, $1.t.sub.id) }.map(\.t)
    }
    /// The day of the next charge, when a paper names one that is still to come. No day is worked out.
    private static func charge(_ c: BillCase, _ today: Day) -> Day? { [c.paid, c.due].compactMap(\.self).filter { $0 >= today }.min() }

    /// True when the paper of `t` names what it costs and how often.
    private static func counted(_ t: Taken) -> Bool { let i = t.sub.case.info; return !i.check && !i.sub.billing.isEmpty && BillTotals.cents(i.amount) != nil }
    /// What the subscriptions cost in a month and in a year, for each currency. One without a currency stands by itself with its name, as in the sums of the month. `notInCosts` says what is left out.
    static func costs(_ l: [Taken]) -> [(month: String, year: String)] {
        let all = l.filter(counted)
        return sums(all.map(\.sub.case.info).filter { !$0.currency.isEmpty }) + all.filter(\.sub.case.info.currency.isEmpty).map { t in
            let i = t.sub.case.info
            return ("\(BillTotals.shown(i.amount, "")) a \(i.sub.billing == BillSubs.year ? "year" : "month"), \(BillTotals.noCoin)", t.sub.name)
        }
    }
    /// What `costs` leaves out, or blank.
    static func notInCosts(_ l: [Taken]) -> String {
        let n = l.count { !counted($0) }
        return n == 0 || n == l.count ? "" : n == 1 ? "1 subscription is not counted: its sum or how often it is paid is not certain." : "\(n) subscriptions are not counted: their sums or how often they are paid are not certain."
    }
    private static func sums(_ some: [FolderBill.Info]) -> [(month: String, year: String)] {
        Dictionary(grouping: some, by: \.currency).sorted { $0.key < $1.key }.map { currency, l in
            let month = l.reduce(0) { n, i in n + (i.sub.billing == BillSubs.year ? (BillTotals.cents(i.amount)! + 6) / 12 : BillTotals.cents(i.amount)!) }
            let year = l.reduce(0) { n, i in n + BillTotals.cents(i.amount)! * (i.sub.billing == BillSubs.year ? 1 : 12) }
            return ("\(BillTotals.text(.init(currency: currency, cents: month))) a month", "\(BillTotals.text(.init(currency: currency, cents: year))) a year")
        }
    }

    // MARK: All bills

    /// One part of All bills. A `folded` one is a single row until it is tapped.
    struct Shelf: Equatable, Identifiable { let key: String, heading: String, cases: [BillCase], folded: Bool; var id: String { key } }

    /// Every bill but those of a subscription, by section, the open ones first.
    static func shelves(_ cases: [BillCase], _ today: Day) -> [Shelf] {
        let l = BillCases.order(kept(cases, today)), sorted = l.filter { $0.open && !$0.unknown } + l.filter(\.unknown) + l.filter { !$0.open }
        return BillSections.all.compactMap { s in
            let mine = sorted.filter { $0.section == s.key }
            return mine.isEmpty ? nil : Shelf(key: s.key, heading: s.key == BillSections.subscriptions ? "Power, phone, rent" : s.heading, cases: mine, folded: s.key == "fines" || s.key == "taxes")
        }
    }
    private static func kept(_ cases: [BillCase], _ today: Day) -> [BillCase] { let out = Set(taken(cases, today).flatMap { $0.older.map(\.id) + [$0.sub.id] }); return cases.filter { !out.contains($0.id) } }

    /// "25 since December 2025, 19 of them paid", or nil when there is none.
    static func allLine(_ cases: [BillCase], _ today: Day) -> String? {
        let l = kept(cases, today), paid = l.count { !$0.open }
        if l.isEmpty { return nil }
        let since = l.flatMap { $0.papers.compactMap(\.day) }.min().map { " since \(name($0)) \($0.year)" } ?? ""
        return "\(l.count)\(since)" + (paid == 0 ? "" : paid == l.count ? ", all paid" : ", \(paid) of them paid")
    }
    static func bills(_ n: Int) -> String { n == 1 ? "1 bill" : "\(count(n)) bills" }

    // MARK: Invoices of the person

    /// An invoice that the person sent, with its entry `id`, the `mail` or paper it is in and the day that it came.
    struct Sent: Equatable, Identifiable {
        let id: Int, mail: Int
        var name: String, amount: String, line: String
        var day = ""
        /// Its papers are those of a medical bill.
        var medical = false
        /// True while the lock hides its names: `covered` are the rows that ask.
        func hidden(_ covered: Set<Int>) -> Bool { medical && covered.contains(mail) }
        /// The row while its papers are under the lock. It names nobody.
        var shut: Sent { var s = self; s.name = BillSide.nameless; s.line = day; return s }
    }

    /// The invoices that the person sent, the newest first. The same one in two mailboxes is one.
    static func sent(_ state: FolderState, _ zone: TimeZone, _ today: Day) -> [Sent] {
        var seen = Set<[String]>()
        let medical = Set(BillCases.sent(state, today).filter(\.medical).map(\.id))
        return state.timeline.compactMap { e in BillSide.of(e).map { (e, $0) } }.sorted { ($0.0.at, $0.0.id) > ($1.0.at, $1.0.id) }.filter { e, i in
            let n = BillJoin.key(i.number)
            return seen.insert([n.isEmpty ? "\(e.id)" : n, BillSections.payeeKey(i.payee)]).inserted
        }.map { e, i in
            let day = FolderBill.day(Day(e.at, zone), today)
            return Sent(id: e.id, mail: e.mail, name: i.billedTo.isEmpty ? BillSide.nameless : i.billedTo, amount: BillTotals.shown(i.amount, i.currency),
                        line: [i.payee.isEmpty ? "" : "From \(i.payee)", day].filter { !$0.isEmpty }.joined(separator: ", ") + (i.side.isEmpty ? ". Kept here by your earlier answer" : ""), day: day, medical: medical.contains(e.id))
        }
    }
    static func sentLine(_ n: Int) -> String { n == 1 ? "1 invoice, nothing to pay" : "\(count(n)) invoices, nothing to pay" }

    // MARK: The look through the mail

    /// What the box on top says while the first look goes on: how many mails, and how far back it is.
    static func progress(_ l: [BoxReach], _ zone: TimeZone, _ today: Day) -> String {
        let of = l.reduce(0) { $0 + $1.of }
        if of == 0 { return "Counting your mails" }
        let back = l.compactMap(\.back).max().map { Day($0, zone) }
        let far = back.map { $0.year == today.year && $0.month == today.month ? "newest first" : "back to \(month($0, today))" } ?? "newest first"
        return "\(count(l.reduce(0) { $0 + $1.judged })) of \(mails(of)), \(far)"
    }
    /// "All read: 25 bills, 5 subscriptions".
    static func done(_ cases: [BillCase], _ today: Day) -> String {
        let subs = taken(cases, today).count
        return "All read: \(bills(kept(cases, today).count))" + (subs == 0 ? "" : subs == 1 ? ", 1 subscription" : ", \(subs) subscriptions")
    }
    static func doneLine(_ l: [BoxReach], _ names: [String], since: Day?, _ today: Day) -> String { "\(mails(l.reduce(0) { $0 + $1.of })) \(span(since))" + (names.isEmpty ? "." : ", in \(list(names)).") }
    static func nothing(since: Day?) -> String { "Caboose looked at every mail \(span(since))." }
    private static func span(_ since: Day?) -> String { since.map { "since \(long($0))" } ?? "of the last 12 months" }
    static func checked(_ at: Date, _ zone: TimeZone, _ today: Day) -> String {
        let d = Day(at, zone); var c = Calendar(identifier: .gregorian); c.timeZone = zone
        let t = c.dateComponents([.hour, .minute], from: at)
        return "\(d == today ? "today" : FolderBill.day(d, today)) at \(String(format: "%02d:%02d", t.hour ?? 0, t.minute ?? 0))"
    }
    /// "2,410 mails since 24 Dec 2025. 21 bills" under a mailbox.
    static func box(_ r: BoxReach, _ n: Int, since: Day) -> String { "\(r.whole ? mails(r.of) : "\(count(r.judged)) of \(mails(r.of))") since \(long(since)). \(bills(n))" }
    /// How many bills each mailbox brought. A paper counts for the mailbox of the mail that it came with.
    static func boxes(_ cases: [BillCase], _ mails: [FolderMail]) -> [Int: Int] {
        let by = Dictionary(mails.map { ($0.id, $0) }) { a, _ in a }
        var out: [Int: Int] = [:]
        for c in cases {
            if let box = c.papers.lazy.compactMap({ p -> Int? in by[p.mail].flatMap { m in m.part.map { by[$0]?.box } ?? (m.isPaper ? nil : m.box) } }).first { out[box, default: 0] += 1 }
        }
        return out
    }
    /// The mails and papers of the folder that were read and gave no bill, the newest first. A mail whose paper is a bill is not among them.
    static func noBill(_ state: FolderState) -> [FolderMail] {
        let used = Set(state.bills.map(\.0.mail) + state.timeline.compactMap { BillMail.paidOf($0)?.mail ?? (BillSide.of($0) == nil ? nil : $0.mail) }).subtracting([0]), by = Dictionary(grouping: state.mails.filter { $0.part != nil }) { $0.part! }
        // One that the person called no bill stays here, whatever else its mail holds or says, so that it can come back.
        let said = BillVendor.nothing(state.mails, state.given)
        func out(_ m: FolderMail) -> Bool { said[m.id].flatMap(FolderBill.of).map { [$0.told, $0.follows].contains(BillVendor.noBill) } == true }
        return state.mails.filter { m in
            m.place == .inside && !m.own && m.read && !(m.isPaper && m.part != nil) && (out(m) || !used.contains(m.id) && !(by[m.id] ?? []).contains { used.contains($0.id) })
        }.sorted { $0.at > $1.at }
    }
    /// What came of the mails that the person put in: how many are still `reading`, those that are `bills`, and those with none.
    struct Added {
        let reading: Int, bills: [Int], none: [FolderMail]
        var all: Int { reading + bills.count + none.count }
        var title: String {
            if reading > 0 { return "Reading \(BillsPage.mails(reading))" }
            if all == 1 { return none.isEmpty ? "The mail is a bill" : "No bill found in this mail" }
            return none.isEmpty ? "All \(all) mails are bills" : bills.isEmpty ? "None of the \(all) mails is a bill" : "\(bills.count) of \(all) mails \(bills.count == 1 ? "is a bill" : "are bills")"
        }
    }
    /// Nil when none of them is in the folder any more.
    static func added(_ state: FolderState, _ ids: [Int]) -> Added? {
        let l = ids.compactMap { id in state.mails.first { $0.id == id && $0.place == .inside } }
        guard !l.isEmpty else { return nil }
        let none = Set(noBill(state).map(\.id))
        // The paper of a mail is read after it and can be the bill.
        let done = l.filter { m in m.read && !state.mails.contains { $0.part == m.id && !$0.read } }
        return Added(reading: l.count - done.count, bills: done.filter { !none.contains($0.id) }.map(\.id), none: done.filter { none.contains($0.id) })
    }
    static func mails(_ n: Int) -> String { n == 1 ? "1 mail" : "\(count(n)) mails" }

    // MARK: Are these bills?

    /// The mails of one sender that may be bills, the newest first.
    struct Maybe: Equatable, Identifiable, Sendable { let sender: String, name: String, mails: [FolderMail]; var id: String { sender } }

    static func maybes(_ mails: [FolderMail]) -> [Maybe] {
        Dictionary(grouping: mails.filter { $0.place == .waits && !$0.isPaper }) { BillMail.effectiveSender($0).sender.lowercased() }.map { s, l in
            let l = l.sorted { $0.at > $1.at }, eff = BillMail.effectiveSender(l[0]), who = BillMail.who(eff.name, eff.sender)
            return Maybe(sender: s, name: who.isEmpty ? "A mail" : who, mails: l)
        }.sorted { ($0.mails[0].at, $0.sender) > ($1.mails[0].at, $1.sender) }
    }
    static func maybeTitle(_ n: Int) -> String { n == 1 ? "1 sender may have sent a bill" : "\(n) senders may have sent bills" }
    static func maybeLine(_ n: Int) -> String { n == 1 ? "One tap" : "One tap each" }
    /// "Sat 19 Dec, and 3 mails like it".
    static func came(_ m: Maybe, _ zone: TimeZone, _ today: Day) -> String {
        let n = m.mails.count - 1
        return FolderBill.day(Day(m.mails[0].at, zone), today) + (n == 0 ? "" : n == 1 ? ", and 1 mail like it" : ", and \(n) mails like it")
    }
    /// What the mail itself names, as far as the rules that read amounts and days find it.
    static func names(_ m: FolderMail) -> String {
        guard let sum = amount(m) else { return "Names no amount." }
        return "Names \(sum)" + (!m.text.components(separatedBy: "\n").contains { !BillCheck.days($0).isEmpty } ? ", but no day." : m.newsletter ? ". May be an offer." : ".")
    }
    /// The largest amount with a currency in `m`, as "58.00 EUR", or nil.
    static func amount(_ m: FolderMail) -> String? {
        m.text.components(separatedBy: "\n").flatMap(Amounts.of).filter { $0.currency != nil }.max { $0.value < $1.value }.map { "\($0.text) \($0.currency!)" }
    }
    static func saidYes(_ m: Maybe) -> (title: String, line: String) { ("\(m.name) is a bill", (amount(m.mails[0]).map { "\($0). " } ?? "") + "Caboose reads their other mails again, and new ones as they come.") }
    static func saidNo(_ m: Maybe) -> (title: String, line: String) { ("\(m.name): not a bill", "Caboose will not ask about mails like these from them again. A clear bill would still show.") }

    // MARK: One bill

    /// Whether `amount` is a part of what is left to pay of the open bill `c`.
    static func part(_ c: BillCase, _ amount: String) -> Bool { c.open && (BillTotals.cents(amount) ?? 0) > 0 && (BillTotals.cents(amount) ?? 0) < (BillTotals.cents(c.info.amount) ?? 0) }
    /// What the page says when it asks about something else first, see `BillCase.waits`.
    static let held = "Another paper that may be about this bill names another account. You can pay after your answer."
    /// What the payment card in a chat says, and the answer about the folder, in place of the ways to pay while the page of its bill asks which of two accounts is right.
    static let waits = "Another paper may be about this bill, and it names another account. Answer that in Your bills before you pay."
    /// The ways to pay a bill, see `ways`.
    enum Way: String { case upi = "UPI", bank = "BANK", page = "PAGE", code = "CODE", copy = "COPY", paper = "PAPER" }

    /// What the page of `c` offers, the best way first, which is its main button. Empty when there is nothing to pay, and while the person is
    /// asked which of two accounts is right, or while an insurer share is unstated or mismatched. With `codeFirst` a UPI code is
    /// shown to be scanned, for a phone that does not say which app opens its link.
    static func ways(_ c: BillCase, codeFirst: Bool = false) -> [Way] {
        if !c.open || c.held != nil || BillSide.asks(c.info) || doubted(c.info) || c.info.unstatedShare || c.info.shareCurrencyMismatch || c.info.insurerPaysAll || c.info.isRefundFlow { return [] }
        let l = known(c.info, codeFirst)
        return nameless(c) ? [.paper] + l.filter { $0 != .paper } : l
    }
    private static func known(_ i: FolderBill.Info, _ codeFirst: Bool) -> [Way] {
        let page: Way? = i.link.isEmpty ? nil : .page, code: Way? = code(i) == nil ? nil : .code
        if upi(i) != nil { return [codeFirst ? .code : .upi, page, codeFirst ? nil : .code].compactMap(\.self) }
        if !i.account.isEmpty { return [.bank, code, .copy, page].compactMap(\.self) }
        let l = [page, code].compactMap(\.self)
        return l.isEmpty ? [.paper] : l
    }
    /// A code on the bill that asks for the same sum as the bill (owner payable for split shares), or for none. After a fee or share change the old code asks for too much or too little.
    private static func printed(_ i: FolderBill.Info) -> Payment? {
        let payable = i.ownerPayable, coin = i.ownerPayableCurrency
        return i.codes.lazy.compactMap { BillCode.read($0) }.first { $0.misread != true && ($0.amount == nil || payable.isEmpty || BillTotals.cents($0.amount!) == BillTotals.cents(payable)) && sameCoin($0, coin) && ($0.kind == .upi || $0.account == nil || i.account.isEmpty || $0.account == i.account) }
    }
    /// A sign such as € is no code of a currency, so it is no other one.
    private static func sameCoin(_ p: Payment, _ currency: String) -> Bool { currency.count != 3 || !currency.allSatisfy(\.isLetter) || p.currency.isEmpty || p.currency.uppercased() == currency.uppercased() }
    /// The link that hands the payment to a UPI app.
    static func upi(_ i: FolderBill.Info) -> String? { printed(i).flatMap { $0.kind == .upi ? $0.text : nil } }
    /// What the code sheet draws: the code of the bill, or one made of its account, owner payable amount and payee. Nil when there is neither.
    static func code(_ i: FolderBill.Info) -> Bill? {
        let payable = i.ownerPayable, coin = i.ownerPayableCurrency
        if let p = printed(i) {
            var b = Bill()
            b.payee = .init(p.payee, .code); b.account = .init(p.account, .code); b.amount = .init(p.amount, .code); b.reference = .init(p.reference, .code)
            b.currency = p.currency; b.code = p; b.scheme = p.kind == .upi ? "upi" : nil
            return b
        }
        return !i.account.isEmpty && BillCode.make(payee: i.payee, account: i.account, amount: payable.isEmpty ? nil : payable, currency: coin, reference: i.reference.isEmpty ? nil : i.reference) != nil ? details(i) : nil
    }
    /// The fields to copy into a bank app. Uses owner payable for split-share bills so full insurer sums never reach the bank handoff.
    static func details(_ i: FolderBill.Info) -> Bill {
        func field(_ s: String) -> Bill.Field { .init(s.isEmpty ? nil : s, .printed) }
        var b = Bill()
        b.payee = field(i.payee); b.account = field(i.account); b.amount = field(i.ownerPayable); b.reference = field(i.reference); b.currency = i.ownerPayableCurrency
        return b
    }
    /// The same for the payment card, when the person typed the sum. Nil when the paper says it, and then the card reads the paper.
    static func own(_ i: FolderBill.Info) -> Bill? { i.typed.contains(FolderBill.amount) && !i.amount.isEmpty ? details(i) : nil }
    /// What the person said on the page of a bill, for the payment card, which reads the paper again and else asks the same: the bill with the sum that
    /// they `typed`, and the `account` that they took of two or that another paper of the bill names. The bill
    /// comes from the `paper` in the folder Your bills `folder`.
    struct Said {
        var typed: Bill?, account = "", folder: UUID?, paper: Int?
        /// The sum of `typed` is what is left of the bill.
        var rest = false
        /// Insurer split / unstated / refund metadata carried to the chat `BillCard`.
        var insurer: Bill.Insurer? = nil
    }
    static func said(_ i: FolderBill.Info) -> Said { .init(typed: own(i), account: i.chosen == i.account ? i.chosen : "") }
    static func said(_ c: BillCase, _ folder: UUID? = nil) -> Said {
        var s = said(c.info)
        if c.info.isSplitShare || c.info.insurerInvolved || c.info.isRefundFlow {
            s.insurer = Bill.Insurer(from: c.info, senderAsksRest: c.senderAsksRest, reminderFeeFlag: c.reminderFeeFlag)
        }
        if c.info.isSplitShare {
            if s.typed == nil { s.typed = details(c.info) }
        } else if c.rest != nil { s.rest = true; if s.typed == nil { s.typed = details(c.info) } }
        if s.account.isEmpty, c.current?.info.account.isEmpty ?? true { s.account = c.info.account }
        s.folder = folder; s.paper = c.current?.mail
        return s
    }
    /// What a payment card in a chat says when its sum is not that of its bill any more, with the button that puts that sum on it. `left`: whether
    /// that is what is left of the bill.
    struct Changed: Equatable { let line: String, button: String, left: Bool }
    /// What a card for `amount` says of its bill `c`, or nil when the card is right. `left`: the card is for what was left of the bill.
    static func changed(_ c: BillCase?, _ amount: String?, left: Bool) -> Changed? {
        guard let c, c.open, !c.info.unstatedShare, !c.info.shareCurrencyMismatch, BillTotals.cents(c.info.ownerPayable) != amount.flatMap(BillTotals.cents) else { return nil }
        if c.rest != nil { return .init(line: "\(c.partly).", button: "Pay what is left", left: true) }
        if c.info.isSplitShare { return .init(line: splitLine(c.info), button: "Pay \(c.amount)", left: false) }
        return left ? .init(line: "The part you paid was taken back, so \(c.amount) is to pay.", button: "Pay the whole sum", left: false) : nil
    }
    /// "bluebird.example" of a link.
    static func host(_ link: String) -> String { let h = URL(string: link)?.host ?? ""; return h.hasPrefix("www.") ? String(h.dropFirst(4)) : h }

    /// The heading of a paper: "Bill of Wed 16 Dec", "Reminder 1 of Tue 15 Dec", and "Mail of Tue 15 Dec" when the bill is the mail itself.
    static func paperTitle(_ p: CasePaper, mail: Bool, _ today: Day) -> String { (p.label != "Invoice" ? p.label : mail ? "Mail" : "Bill") + (p.day.map { " of \(FolderBill.day($0, today))" } ?? "") }
    /// "PDF, 2 pages, and the mail it came with". `pages` is nil until they are counted.
    static func paperLine(pdf: Bool, pages: Int?, scanned: Bool, withMail: Bool) -> String {
        let l = [pdf ? "PDF" : nil, pages.flatMap { $0 > 0 ? $0 == 1 ? "1 page" : "\($0) pages" : nil }, scanned ? "scanned" : nil].compactMap(\.self).joined(separator: ", ")
        return (l.isEmpty ? "A picture" : l) + (withMail ? ", and the mail it came with" : "")
    }
    static let inMail = "The bill is in the mail, no PDF"

    /// "Bill 187.40 and reminder fee 2.50." of a reminder whose lines say so.
    static func parts(_ c: BillCase) -> String {
        let l = c.info.lines.map { x in (word: x.label == "claim" ? "Bill" : x.label == "fee" ? "reminder fee" : x.label, sum: x.amount.split(separator: " ").first { $0.contains(where: \.isNumber) }.map(String.init) ?? "") }
        guard l.count > 1, l[0].word == "Bill", !l.contains(where: \.sum.isEmpty), let last = l.last else { return "" }
        return l.dropLast().map { "\($0.word) \($0.sum)" }.joined(separator: ", ") + " and \(last.word) \(last.sum)."
    }
    /// The line with Undo: the bill as its row names it, and what was done: "Water works: marked paid".
    static func did(_ name: String, _ said: String) -> String { "\(name): \(said.prefix(1).lowercased())\(said.dropFirst())" }
    /// The same for bills that were marked paid at once: "Marked 3 bills paid: Water works, Phone works and 1 more".
    static func didPay(_ names: [String]) -> String {
        if names.count == 1 { return did(names[0], "Marked paid") }
        return "Marked \(names.count) bills paid: " + (names.count == 2 ? names.joined(separator: " and ") : "\(names.prefix(2).joined(separator: ", ")) and \(names.count - 2) more")
    }
    /// The receipt of a typed name.
    static func renamed(_ name: String) -> String { name.isEmpty ? "The name of the paper is back" : "Named \(name)" }
    /// That the person typed the name, and what the paper says, so that nobody takes it for the owner of the account.
    static func named(_ i: FolderBill.Info) -> String {
        let read = FolderBill.who(i.creditor.isEmpty ? i.payee : i.creditor)
        return i.named.isEmpty ? "" : "You typed the name." + (read.isEmpty ? "" : " The paper says \(read)" + (read.hasSuffix(".") ? "" : "."))
    }
    /// What the person filled in, so that nobody takes it for the paper's word.
    static func typed(_ i: FolderBill.Info) -> String {
        switch (i.typed.contains(FolderBill.amount), i.typed.contains(FolderBill.day)) {
        case (true, true): "The amount and the day: you typed them."
        case (true, false): "The amount: you typed it."
        case (false, true): "The day: you typed it."
        default: i.typed.contains(FolderBill.currency) ? "The currency: you typed it." : i.noDay && i.follows.isEmpty ? "You said that there is no day to pay by." : ""
        }
    }

    private static let names12 = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
    private static func name(_ d: Day) -> String { names12[d.month - 1] }
    private static func month(_ d: Day, _ today: Day) -> String { name(d) + (d.year == today.year ? "" : " \(d.year)") }
    private static func long(_ d: Day) -> String { "\(d.day) \(names12[d.month - 1].prefix(3)) \(d.year)" }
    private static func count(_ n: Int) -> String { var s = "\(n)", i = s.count - 3; while i > 0 { s.insert(",", at: s.index(s.startIndex, offsetBy: i)); i -= 3 }; return s }
    private static func list(_ l: [String]) -> String { l.count < 2 ? l.joined() : l.dropLast().joined(separator: ", ") + " and " + l.last! }
}

private extension BillCase {
    /// The same case with the contract `d`.
    nonisolated func with(_ d: BillSubs.Data) -> BillCase {
        var i = info; i.sub = d
        return BillCase(id: id, info: i, due: due, paid: paid, open: open, name: name, amount: amount, payBy: payBy, state: state, lamp: lamp, spoken: spoken, section: section, how: how, paidTo: paidTo, papers: papers, sums: sums, compare: compare, again: again, paidProof: paidProof)
    }
}
