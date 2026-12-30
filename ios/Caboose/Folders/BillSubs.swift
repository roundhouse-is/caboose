import Foundation

/// Subscriptions of Your bills (docs/design/bills-folder.md, slice 6): term, notice period and cancel-by from contracts, per month and per year,
/// Cancel, and the 14-day row. The server's model answers every field on a paper; code counts days, formats the line and checks a cancel link
/// against the sender's domain. When the model gives nothing, nothing is kept and no end date is guessed. The cases are under `subscriptions`
/// in `bills.json`, as on Android. Pure. The same as `BillSubs` of the Android app.
nonisolated enum BillSubs {
    static let kind = "subscription", month = "month", year = "year", none = "none"
    static let reading = "Every entry of kind bill has three more keys, always all of them, on every bill and in this order, like " +
        "\"about\":\"Standard, films and series, monthly, StreamBox Ltd\",\"delicate\":\"no\",\"kind_of\":\"video\" or \"about\":\"Der Bote, Zeitung für die Gemeinde, Kirchenverlag\",\"delicate\":\"faith\",\"kind_of\":\"other\":\n" +
        "about: the whole line of the paper that says what is paid for, copied sign by sign and never shortened to its name, and then who sells it.\n" +
        "delicate: one of these eight words and never another one: faith, politics, health, care, love, sex, debts, no. Read the line in about to its end, look at who sells it and for whom it is made, and not only at its form. One word in it that touches one of these is enough. " +
        "faith: a church, a prayer, a religion or leaving one. politics: a party, a union, a campaign. health: an illness, the body, its weight, cycle or fertility, the mind, drinking, medicine, a therapy. care: looking after a person. love: dating, whom somebody loves, being gay or trans. sex: anything for adults only. debts: a loan, an instalment, help with debts. " +
        "That is so for a magazine, an app, music, a podcast, a video, a course and a membership too: an app for the cycle is health and not no, a paper of a party is politics and not no. " +
        "no: all that touches none of these, as most bills do: a music service, films, a phone, internet, power, gas, software for work or for pictures, a daily newspaper, a gym, rent, the insurance of a car or a home. That a bill has to be paid is no debt, and training in a gym is no matter of health.\n" +
        "kind_of: what the money is for, one of: music, video, phone, internet, power, software, cloud, domain, news, gym, rent, car insurance, home insurance, other. It is other when delicate is not no. " +
        "music is a service or a plan to hear music. video is a service or a plan for films, series or television. phone is a phone, a mobile plan or a landline. internet is broadband, fiber, DSL or home internet. power is power, gas, heating or an advance payment for them. software is a program, an app or a licence for one. cloud is online storage, AI plans, hosting or cloud services. domain is a web domain name or registrar renewal. " +
        "news is a newspaper or a magazine about the news. gym is a gym or a sports club. rent is the rent of a flat, a house or a garage. car insurance is the insurance of a car or a motorbike. home insurance is the insurance of a home, a household or what is in it. other is also for what is none of these ten.\n" +
        "subscription: one more entry, beside the one of kind bill, for a paper about something that is paid again and again: a subscription, a membership, a contract, rent, an insurance, power or a phone. value is what it is for. Its fields are keys of its own: " +
        "provider (the company that runs the subscription), what (up to 4 words for what it is for, like streaming), billing (month or year, how often it is charged), about, delicate and kind_of as above, " +
        "terms (the whole sentences of the paper that say when the contract began, how long it runs, how it renews or how it can be ended, copied sign by sign; the time that a bill is for is none of that), and only together with terms: " +
        "start (the day the contract or plan began, YYYY-MM-DD), " +
        "term (how long it runs before it can be ended, as a number and day, week, month or year, like 12 months, or none when it can be ended any time), " +
        "notice (how far before the end it has to be cancelled, as a number and day, week, month or year, like 1 month), " +
        "renewal (how long it renews for, as a number and day, week, month or year, like 12 months, or none), " +
        "cancel_by (a last day to cancel that the paper prints, YYYY-MM-DD), and cancel_url (a web address on the paper where this subscription can be cancelled, copied sign by sign). " +
        "Leave out terms, start, term, notice, renewal, cancel_by and cancel_url when the paper does not say them, as most bills do not. Do not work out any day; copy what is printed. Never guess them."

    /// The fields that the reading may give, as keys of an entry or as the label of one of its own.
    private static let fields = ["provider", "what", "billing", "delicate", "kind_of", "start", "term", "notice", "renewal", "cancel_by", "cancel_url"]
    /// What is said of the whole paper, in words that need not stand on it.
    private static let ofAll: Set<String> = ["what", "billing", "delicate", "kind_of"]

    /// The number in `mails` of the paper that the subscription entry `o` is about, which the model gave for the one with the number `n`: the mail or
    /// the paper of it that has its sentence.
    static func home(_ o: JSON, _ n: Int, _ mails: [FolderMail]) -> Int {
        let m = mails[n], papers = m.isPaper ? [] : mails.indices.filter { mails[$0].part == m.id }
        let quote = text(o, "quote"), said = quote.isEmpty ? text(o, "provider") : quote
        if papers.isEmpty || said.isEmpty || FolderCheck.find(m.text, said) != nil { return n }
        return papers.first { FolderCheck.find(mails[$0].text, said) != nil } ?? n
    }

    /// The fields that stand as keys on the entry `o` of a subscription or a bill, each as an entry of its own for the same checks as any other, with
    /// the line of `text` it stands in. A field that has to be printed and stands nowhere is left out: models give a term or a link to cancel that no
    /// paper has.
    static func entries(_ o: JSON, _ text: String, _ sent: Day) -> [JSON] {
        guard let mail = o["mail"], self.text(o, "kind").lowercased() != kind || !fields.contains(self.text(o, "label").lowercased()) else { return [] }
        let asked = self.text(o, "quote"), quote = asked.isEmpty || FolderCheck.find(text, asked) == nil ? nil : asked
        let lines = text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        let words = self.text(o, "terms"), terms = said(text, words) ? words : nil
        func has(_ s: String, _ pattern: String) -> Bool { s.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil }
        return fields.compactMap { k in
            let v = self.text(o, k)
            guard !v.isEmpty else { return nil }
            let from: String? = switch k {
            case _ where ofAll.contains(k): quote ?? lines.first
            case "provider", "cancel_url": lines.first { $0.range(of: v, options: .caseInsensitive) != nil }
            // The time that a bill is for has two days, and neither is a day of the contract.
            case "start", "cancel_by": terms.flatMap { FolderCheck.named(v, $0, sent, false, paper: text) && !has($0, range) ? $0 : nil }
            default: terms.flatMap { t in
                if v.lowercased() == none { return has(t, ending) ? t : nil }
                // One month is what most plans are paid for, so it is a term only where the paper speaks of ending it.
                guard let p = period(v), p != Period(n: 1, unit: month) || k == "notice" || has(t, ending) else { return nil }
                return times(t).contains(p) ? t : nil
            }
            }
            guard let from else { return nil }
            return .obj(("mail", mail), ("kind", .string(kind)), ("label", .string(k)), ("value", .string(v)), ("quote", .string(String(from.prefix(600)))))
        }
    }
    private static func times(_ s: String) -> [Period] { s.matches(of: /(\d+)[ -]?(\p{L}+)/).compactMap { period("\($0.1) \($0.2)") } }
    private static let range = #"\d\s*(-|\x{2013}|to|until|bis|au|al)\s*\d"#
    /// That it can be ended any time is kept only from a sentence about ending it: models say so of every bill that is paid by the month.
    private static let ending = "cancel|terminat|any ?time|kündig|kuendig|kündbar|jederzeit|résili|disdet|opzeg"

    /// True when `quote` is a sentence of `text` and not a part of one: "1 Monat" behind the name of a plan is the time that was paid and no contract.
    private static func said(_ text: String, _ quote: String) -> Bool {
        guard !quote.isEmpty, let at = FolderCheck.find(text, quote).flatMap({ Range($0, in: text) }) else { return false }
        return text[..<at.lowerBound].last { $0 != " " && $0 != "\t" }.map { "\n.!?;:".contains($0) } ?? true
    }
    private static func text(_ o: JSON, _ k: String) -> String { (o[k]?.word ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }

    /// The kinds of things a price of which says nothing delicate about the person, so that About me may count it. The model that reads the paper
    /// names the kind. Everything else is `other`, and so is a kind that is not here: a new one is counted only when somebody adds it.
    static let harmless: Set<String> = ["music", "video", "phone", "internet", "power", "software", "cloud", "domain", "news", "gym", "rent", "car insurance", "home insurance"]
    static let other = "other"

    /// One printed field with its sentence on the paper.
    struct Clause: Codable, Equatable, Sendable { var value = "", quote = "" }

    /// What the model said of one paper, kept on the bill's step as JSON. Blank where it said nothing.
    struct Data: Codable, Equatable, Sendable {
        var provider = "", what = "", billing = ""
        var start = Clause(), term = Clause(), notice = Clause(), renewal = Clause(), cancelBy = Clause(), cancelUrl = Clause()
        /// One of `harmless`, or `other`. Nil on a paper that was read before there was a kind, whose bill has to stay readable.
        var kind: String?
        /// Model-detected delicate reason (`faith`, `politics`, `health`, `care`, `love`, `sex`, `debts`). Nil when not delicate or read before this field existed.
        var delicate: String? = nil
        /// The fields of `other` take the place of blank ones, so a contract added later fills what was missing.
        func merged(_ o: Data) -> Data {
            var d = self
            if !o.provider.isEmpty { d.provider = o.provider }; if !o.what.isEmpty { d.what = o.what }; if !o.billing.isEmpty { d.billing = o.billing }
            if !o.start.value.isEmpty { d.start = o.start }; if !o.term.value.isEmpty { d.term = o.term }; if !o.notice.value.isEmpty { d.notice = o.notice }
            if !o.renewal.value.isEmpty { d.renewal = o.renewal }; if !o.cancelBy.value.isEmpty { d.cancelBy = o.cancelBy }; if !o.cancelUrl.value.isEmpty { d.cancelUrl = o.cancelUrl }; if let k = o.kind { d.kind = k }
            if let del = o.delicate, delicates.contains(del) { d.delicate = del } else if d.delicate == nil { d.delicate = o.delicate }
            return d
        }
    }

    private struct Period: Equatable { let n: Int, unit: String }

    private static func period(_ value: String) -> Period? {
        let parts = value.trimmingCharacters(in: .whitespaces).lowercased().split(whereSeparator: \.isWhitespace).map(String.init).filter { !$0.isEmpty }
        guard parts.count == 2, let n = Int(parts[0]), n >= 0 else { return nil }
        let unit: String
        switch parts[1] {
        case "day", "days", "tag", "tage", "tagen", "jour", "jours": unit = "day"
        case "week", "weeks", "woche", "wochen", "semaine", "semaines": unit = "week"
        case "month", "months", "monat", "monate", "monaten", "mois", "mes", "meses", "mese", "mesi": unit = "month"
        case "year", "years", "jahr", "jahre", "jahren", "an", "ans", "año", "años", "anno", "anni": unit = "year"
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
    static func url(_ value: String, _ sender: String) -> String {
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
        /// `c` with its time in the words that the page shows, whatever language the model took them in.
        func time(_ c: Clause, none ends: Bool) -> Clause {
            if ends, c.value.lowercased() == none { return Clause(value: none, quote: c.quote) }
            return period(c.value).map { Clause(value: "\($0.n) \($0.unit)\($0.n == 1 ? "" : "s")", quote: c.quote) } ?? Clause()
        }
        func day(_ c: Clause) -> Clause { FolderCheck.date(c.value) != nil ? c : Clause() }
        let said = clause("billing").value.lowercased(), billing = said.hasPrefix(month) || said.hasPrefix("monat") ? month : said.hasPrefix(year) || said.hasPrefix("jahr") || said.hasPrefix("jähr") ? year : ""
        let rawCancel = clause("cancel_url"), ok = url(rawCancel.value, sender), cancel = ok.isEmpty ? Clause() : Clause(value: ok, quote: rawCancel.quote)
        func all(_ label: String) -> [String] { mine.filter { $0.label == label }.map { $0.value.trimmingCharacters(in: .whitespaces).lowercased().replacingOccurrences(of: "_", with: " ") } }
        let delicateWords = all("delicate")
        return Data(provider: clause("provider").value, what: clause("what").value, billing: billing,
                    start: day(clause("start")), term: time(clause("term"), none: true), notice: time(clause("notice"), none: false), renewal: time(clause("renewal"), none: true),
                    cancelBy: day(clause("cancel_by")), cancelUrl: cancel, kind: kind(all("kind_of"), delicateWords),
                    delicate: delicateWords.first(where: delicates.contains))
    }

    /// What a paper is, from all that the model `said` of it and whether it is `delicate`. Both have to say that it is harmless. Nil when one of them
    /// is missing or is a word that was not asked for: nothing is known then.
    private static func kind(_ said: [String], _ delicate: [String]) -> String? {
        if said.contains(where: { !harmless.contains($0) }) || delicate.contains(where: delicates.contains) { return other }
        return delicate.isEmpty || !delicate.allSatisfy(no.contains) ? nil : said.first
    }
    private static let delicates: Set<String> = ["faith", "politics", "health", "care", "love", "sex", "debts"]
    private static let no: Set<String> = ["no", "none", "false"]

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
        } else { money = BillTotals.shown(i.amount, i.currency) }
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

    /// The line with Undo once the person keeps the subscription of a `cancelRow` with this `title`: "Cloud Vault: kept".
    static func kept(_ title: String) -> String {
        let name = title.dropFirst("Cancel ".count)
        return BillsPage.did(String(name.range(of: " by ", options: .backwards).map { name[..<$0.lowerBound] } ?? name), "Kept")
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

nonisolated extension BillSubs.Data {
    private enum Keys: String, CodingKey {
        case provider, what, billing, start, term, notice, renewal, cancelBy, cancelUrl, kind, delicate
    }

    init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        provider = try c.decodeIfPresent(String.self, forKey: .provider) ?? ""
        what = try c.decodeIfPresent(String.self, forKey: .what) ?? ""
        billing = try c.decodeIfPresent(String.self, forKey: .billing) ?? ""
        start = try c.decodeIfPresent(BillSubs.Clause.self, forKey: .start) ?? BillSubs.Clause()
        term = try c.decodeIfPresent(BillSubs.Clause.self, forKey: .term) ?? BillSubs.Clause()
        notice = try c.decodeIfPresent(BillSubs.Clause.self, forKey: .notice) ?? BillSubs.Clause()
        renewal = try c.decodeIfPresent(BillSubs.Clause.self, forKey: .renewal) ?? BillSubs.Clause()
        cancelBy = try c.decodeIfPresent(BillSubs.Clause.self, forKey: .cancelBy) ?? BillSubs.Clause()
        cancelUrl = try c.decodeIfPresent(BillSubs.Clause.self, forKey: .cancelUrl) ?? BillSubs.Clause()
        kind = try c.decodeIfPresent(String.self, forKey: .kind)
        delicate = try c.decodeIfPresent(String.self, forKey: .delicate)
    }
}
