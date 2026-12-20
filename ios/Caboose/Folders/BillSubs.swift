import Foundation

/// Subscriptions of Your bills (docs/design/bills-folder.md, slice 6): term, notice period and cancel-by from contracts, per month and per year,
/// Cancel, and the 14-day row. The server's model answers every field on a paper; code counts days, formats the line and checks a cancel link
/// against the sender's domain. When the model gives nothing, nothing is kept and no end date is guessed. The cases are under `subscriptions`
/// in `bills.json`, as on Android. Pure. The same as `BillSubs` of the Android app.
nonisolated enum BillSubs {
    static let kind = "subscription", month = "month", year = "year", none = "none"
    static let reading = "subscription: for a paper about a subscription or a contract. Each entry of kind subscription has one label and its own quote: " +
        "provider (the company that runs the subscription), what (up to 4 words for what it is for, like streaming), billing (month or year, how often it is charged), " +
        "start (the day the contract or plan began, YYYY-MM-DD), term (how long it runs before it can be ended, as a number and day, week, month or year, like 12 months, or none when it can be ended any time), " +
        "notice (how far before the end it has to be cancelled, as a number and day, week, month or year, like 1 month), " +
        "renewal (how long it renews for, as a number and day, week, month or year, like 12 months, or none), " +
        "cancel_by (a last day to cancel that the paper prints, YYYY-MM-DD), cancel_url (a web address where this subscription can be cancelled, copied sign by sign). " +
        "Give term, notice, renewal, start, cancel_by and cancel_url only when the paper says them. Do not work out any day; copy what is printed. Never guess them."

    /// One printed field with its sentence on the paper.
    struct Clause: Codable, Equatable, Sendable { var value = "", quote = "" }

    /// What the model said of one paper, kept on the bill's step as JSON. Blank where it said nothing.
    struct Data: Codable, Equatable, Sendable {
        var provider = "", what = "", billing = ""
        var start = Clause(), term = Clause(), notice = Clause(), renewal = Clause(), cancelBy = Clause(), cancelUrl = Clause()
        /// The fields of `other` take the place of blank ones, so a contract added later fills what was missing.
        func merged(_ o: Data) -> Data {
            var d = self
            if !o.provider.isEmpty { d.provider = o.provider }; if !o.what.isEmpty { d.what = o.what }; if !o.billing.isEmpty { d.billing = o.billing }
            if !o.start.value.isEmpty { d.start = o.start }; if !o.term.value.isEmpty { d.term = o.term }; if !o.notice.value.isEmpty { d.notice = o.notice }
            if !o.renewal.value.isEmpty { d.renewal = o.renewal }; if !o.cancelBy.value.isEmpty { d.cancelBy = o.cancelBy }; if !o.cancelUrl.value.isEmpty { d.cancelUrl = o.cancelUrl }
            return d
        }
    }

    private struct Period { let n: Int, unit: String }

    private static func period(_ value: String) -> Period? {
        let parts = value.trimmingCharacters(in: .whitespaces).lowercased().split(whereSeparator: \.isWhitespace).map(String.init).filter { !$0.isEmpty }
        guard parts.count == 2, let n = Int(parts[0]), n >= 0 else { return nil }
        let unit: String
        switch parts[1] {
        case "day", "days": unit = "day"
        case "week", "weeks": unit = "week"
        case "month", "months": unit = "month"
        case "year", "years": unit = "year"
        default: return nil
        }
        return Period(n: n, unit: unit)
    }
    private static func months(_ p: Period?) -> Int { guard let p else { return 0 }; return p.unit == "month" ? p.n : p.unit == "year" ? p.n * 12 : 0 }
    private static func add(_ d: Day, _ p: Period) -> Day {
        switch p.unit { case "day": d.plus(days: p.n); case "week": d.plus(days: p.n * 7); case "month": d.plus(months: p.n); default: d.plus(months: p.n * 12) }
    }
    private static func sub(_ d: Day, _ p: Period) -> Day {
        switch p.unit { case "day": d.plus(days: -p.n); case "week": d.plus(days: -p.n * 7); case "month": d.plus(months: -p.n); default: d.plus(months: -p.n * 12) }
    }

    /// A cancel link is used only when it is on the domain of the sender of its paper.
    private static func url(_ value: String, _ sender: String) -> String {
        let raw = value.trimmingCharacters(in: .whitespaces)
        guard raw.hasPrefix("http://") || raw.hasPrefix("https://"), let host = URL(string: raw)?.host?.lowercased(), !host.isEmpty else { return "" }
        let domain = sender.trimmingCharacters(in: .whitespaces).split(separator: "@", maxSplits: 1).last.map { $0.lowercased() } ?? ""
        guard !domain.isEmpty, sender.contains("@") else { return "" }
        return host == domain || host.hasSuffix("." + domain) ? raw : ""
    }

    /// The entries of kind `KIND` of `paper` that the checks of the reading kept. `sender` is the sender of its mail, to check a cancel link.
    static func read(_ entries: [FolderEntry], paper: Int, sender: String = "") -> Data {
        let mine = entries.filter { $0.kind == .subscription && $0.mail == paper && $0.doubt == nil && !$0.gone && !$0.value.isBlank }
        func clause(_ label: String) -> Clause { mine.first { $0.label == label }.map { Clause(value: $0.value.trimmingCharacters(in: .whitespaces), quote: $0.quote.trimmingCharacters(in: .whitespaces)) } ?? Clause() }
        let billing = mine.first { $0.label == "billing" }.map { $0.value.trimmingCharacters(in: .whitespaces).lowercased() } ?? ""
        func term(_ c: Clause) -> Clause { c.value.isEmpty || c.value.lowercased() == none || period(c.value) != nil ? c : Clause() }
        let rawNotice = clause("notice"), notice = rawNotice.value.isEmpty || period(rawNotice.value) != nil ? rawNotice : Clause()
        let rawStart = clause("start"), start = rawStart.value.isEmpty || FolderCheck.date(rawStart.value) != nil ? rawStart : Clause()
        let rawBy = clause("cancel_by"), by = rawBy.value.isEmpty || FolderCheck.date(rawBy.value) != nil ? rawBy : Clause()
        let rawCancel = clause("cancel_url"), ok = url(rawCancel.value, sender), cancel = ok.isEmpty ? Clause() : Clause(value: ok, quote: rawCancel.quote)
        return Data(provider: mine.first { $0.label == "provider" }?.value.trimmingCharacters(in: .whitespaces) ?? "",
                    what: mine.first { $0.label == "what" }?.value.trimmingCharacters(in: .whitespaces) ?? "",
                    billing: billing == month || billing == year ? billing : "",
                    start: start, term: term(clause("term")), notice: notice, renewal: term(clause("renewal")), cancelBy: by, cancelUrl: cancel)
    }

    /// One subscription of Your bills, drawn from its case.
    struct Sub: Equatable, Sendable {
        let id: Int, name: String, what: String, money: String, next: String, end: String
        let cancelBy: Day?, yearly: Bool, cancelUrl: String, sub: Data, `case`: BillCase
        /// On the subscription card: how to cancel (notice, cancel link) when read, else "Not in the papers yet".
        let howToEnd: String
        /// On the subscription card: when the term ends (and cancel-by day when earlier), or empty when not known.
        let ends: String
        var displayName: String { what.isEmpty ? name : "\(name), \(what)" }
    }

    /// A cancel row of Your turn, from the day 14 days before its cancel-by day until the day itself.
    struct CancelRow: Equatable, Sendable { let id: String, title: String, dueDay: Day, cancelBy: Day }

    /// What a subscription shows and how it ends. Days are counted in code, never by the model.
    static func sub(_ c: BillCase, _ today: Day) -> Sub {
        let i = c.info, d = i.sub, cents = BillTotals.cents(i.amount)
        let perMonth: Int? = cents.map { d.billing == month ? $0 : d.billing == year ? ($0 + 6) / 12 : 0 }.flatMap { d.billing == month || d.billing == year ? $0 : nil }
        let perYear: Int? = cents.map { d.billing == month ? $0 * 12 : d.billing == year ? $0 : 0 }.flatMap { d.billing == month || d.billing == year ? $0 : nil }
        let money: String
        if let pm = perMonth, let py = perYear {
            money = "\(BillTotals.text(BillTotals.Money(currency: i.currency, cents: pm))) a month, \(BillTotals.text(BillTotals.Money(currency: i.currency, cents: py))) a year"
        } else { money = [i.amount, i.currency].filter { !$0.isEmpty }.joined(separator: " ") }
        let due = Day(i.due)
        let next = due.map { shortDay($0, today) } ?? ""
        let termNone = d.term.value.lowercased() == none
        let printed = FolderCheck.date(d.cancelBy.value), start = FolderCheck.date(d.start.value)
        let termPeriod = period(d.term.value), noticePeriod = period(d.notice.value)
        let notice = noticePeriod ?? Period(n: 0, unit: "day")
        let termEnd: Day? = start != nil && termPeriod != nil ? add(start!, termPeriod!).plus(days: -1) : nil
        let computed: Day? = printed == nil && termEnd != nil ? sub(termEnd!, notice) : nil
        let cancelBy = printed ?? computed
        let end: String
        if let cancelBy { end = "Cancel by \(longDay(cancelBy, today))" }
        else if termNone && d.billing == month { end = "Cancel any time, ends at month end" }
        else if termNone && d.billing == year { end = "Cancel any time, ends at year end" }
        else if termNone { end = "Cancel any time" }
        else { end = "End date not known" }
        let cancelHost = d.cancelUrl.value.isEmpty ? "" : (URL(string: d.cancelUrl.value)?.host?.lowercased() ?? "")
        var howParts: [String] = []
        if termNone, let noticePeriod, noticePeriod.n > 0 { howParts.append("Cancel any time, \(d.notice.value.trimmingCharacters(in: .whitespaces)) notice") }
        else if termNone { howParts.append("Cancel any time") }
        else if let noticePeriod, noticePeriod.n == 0 { howParts.append("No notice period") }
        else if let _ = noticePeriod { howParts.append("\(d.notice.value.trimmingCharacters(in: .whitespaces)) notice") }
        if !cancelHost.isEmpty { howParts.append("online at \(cancelHost)") }
        let howToEnd: String
        if howParts.isEmpty {
            howToEnd = "Not in the papers yet"
        } else {
            let joined = howParts.joined(separator: ", ")
            howToEnd = joined.prefix(1).uppercased() + joined.dropFirst()
        }
        let ends: String
        if let termEnd, let cancelBy, cancelBy != termEnd { ends = "\(longDay(termEnd, today)), cancel by \(longDay(cancelBy, today))" }
        else if let termEnd { ends = longDay(termEnd, today) }
        else if let cancelBy { ends = "Cancel by \(longDay(cancelBy, today))" }
        else if termNone && d.billing == month { ends = "At month end" }
        else if termNone && d.billing == year { ends = "At year end" }
        else { ends = "" }
        let yearly = months(termPeriod) >= 12 || months(period(d.renewal.value)) >= 12 || d.billing == year
        return Sub(id: c.id, name: c.name, what: d.what, money: money, next: next, end: end, cancelBy: cancelBy, yearly: yearly, cancelUrl: d.cancelUrl.value, sub: d, case: c, howToEnd: howToEnd, ends: ends)
    }

    /// The subscriptions of a folder, soonest next charge first, with those without a day after them.
    static func of(_ cases: [BillCase], _ today: Day) -> [Sub] {
        cases.filter { $0.section == BillSections.subscriptions }.map { sub($0, today) }.sorted { a, b in
            if (a.case.due == nil) != (b.case.due == nil) { return a.case.due != nil }
            if let x = a.case.due, let y = b.case.due, x != y { return x < y }
            return a.id < b.id
        }
    }

    /// The line at the top of the section, per currency, per month and per year. Nil when none has a period.
    static func total(_ subs: [Sub]) -> String? {
        let known = subs.filter { $0.case.section == BillSections.subscriptions && !$0.money.isEmpty && !$0.case.info.sub.billing.isEmpty && !$0.case.info.check }
        let by = Dictionary(grouping: known, by: { $0.case.info.currency }).sorted { $0.key < $1.key }
        let lines: [String] = by.compactMap { currency, list in
            let cents = list.reduce(0) { $0 + (BillTotals.cents($1.case.info.amount) ?? 0) }
            let billing = list[0].case.info.sub.billing
            guard billing == month || billing == year else { return nil }
            let m = billing == month ? cents : (cents + 6) / 12, y = billing == month ? cents * 12 : cents
            return "\(BillTotals.text(BillTotals.Money(currency: currency, cents: m))) a month, \(BillTotals.text(BillTotals.Money(currency: currency, cents: y))) a year"
        }
        return lines.isEmpty ? nil : lines.joined(separator: "; ")
    }

    /// The cancel row of a yearly contract from 14 days before its cancel-by day until the day itself, unless kept for that term.
    static func cancelRow(_ s: Sub, _ today: Day, kept: Set<String> = []) -> CancelRow? {
        guard let by = s.cancelBy, s.yearly, today >= by.plus(days: -14), today <= by else { return nil }
        let id = "cancel:\(s.id):\(by.iso)"
        return kept.contains(id) ? nil : CancelRow(id: id, title: "Cancel \(s.name) by \(shortDay(by, today)), if you want to", dueDay: by.plus(days: -14), cancelBy: by)
    }

    /// The cancellation mail written from the contract: subject and body. Sent only through email.send and its ask.
    static func cancelDraft(_ s: Sub) -> (subject: String, body: String) {
        ("Cancel \(s.name)", "Hello,\n\nI would like to cancel my subscription, \(s.name).\n\nPlease confirm the cancellation and tell me when it ends.\n\nThank you.")
    }

    private static let shortWeekdays = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]
    private static let shortMonths = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
    private static func shortDay(_ d: Day, _ today: Day) -> String { FolderBill.day(d, today) }
    private static func longDay(_ d: Day, _ today: Day) -> String { "\(shortWeekdays[d.weekday - 1]) \(d.day) \(shortMonths[d.month - 1]) \(d.year)" }
}
