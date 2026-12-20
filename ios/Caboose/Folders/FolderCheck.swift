import Foundation

/// Holds what a model read against the sentence it names. No model is asked here.
nonisolated enum FolderCheck {
    private static func escaped(_ s: some StringProtocol) -> String { NSRegularExpression.escapedPattern(for: String(s)) }

    /// Where `quote` stands in `text`, whatever the spaces and line breaks between its words are.
    static func find(_ text: String, _ quote: String) -> NSRange? {
        let words = quote.split(whereSeparator: \.isWhitespace)
        guard words.reduce(0, { $0 + $1.count }) >= 3 else { return nil }
        return Finder(words.map(escaped).joined(separator: #"\s+"#)).places(text).first
    }

    /// `number` stands in `text` sign by sign and is not a part of a longer one.
    static func has(_ text: String, _ number: String) -> Bool {
        !number.isBlank && Finder(#"(?<![\p{L}\p{N}])"# + escaped(number.trimmingCharacters(in: .whitespacesAndNewlines)) + #"(?![\p{L}\p{N}]|[-/.][\p{L}\p{N}])"#).hit(text)
    }

    /// `e` as it may be kept, with its doubt, or nil when it may not be kept at all. `text` is all of its mail.
    static func of(_ e: FolderEntry, in text: String, zone: TimeZone = .current) -> FolderEntry? {
        var e = e
        e.doubt = .compare
        guard let at = find(text, e.quote) else { return e }
        // A line that talks to the assistant says nothing about the matter, also in its other sentences.
        let whole = text as NSString
        if MailText.suspicious(whole.substring(with: whole.lineRange(for: at))) { return nil }
        let sent = Day(e.at, zone)
        if e.kind == .plan { return PlanCheck.of(e, text, at, sent, said: e.said) }
        let right = switch e.kind {
        case .deadline, .appointment: named(e.value, e.quote, sent, e.said)
        case .step: e.due.isEmpty || named(e.due, e.quote, sent, e.said)
        case .number: has(e.quote, e.value)
        case .person: e.quote.range(of: e.value, options: .caseInsensitive) != nil
        case .money: amount(e.value).map { amounts(e.quote).contains($0) } ?? false
        case .bill:
            if BillJoin.amounts.contains(e.label) || e.label == "paid" { amount(e.value).map { amounts(e.quote).contains($0) } ?? false }
            else if BillJoin.numbers.contains(e.label) { has(e.quote, e.value) }
            else if e.label == "paid_day" { named(e.value, e.quote, sent, e.said) }
            else { e.quote.range(of: e.value, options: .caseInsensitive) != nil }
        case .subscription: (e.label == "start" || e.label == "cancel_by") ? named(e.value, e.quote, sent, e.said) : true
        case .event, .plan, .stage, .item, .expect, .returns, .act, .invoice, .medicine, .diagnosis, .notice, .candidate, .term: true
        }
        if right, runs(e.words).isSubset(of: runs(e.quote)) { e.doubt = nil }
        return e
    }

    private static let run = Finder(#"\d+"#)
    private static func runs(_ s: String) -> Set<String> { Set(run.groups(s).compactMap { $0[0].map { String($0.drop { $0 == "0" }) } }) }

    /// `said`: the person wrote it in a chat, on the day `sent`. Then "tomorrow" counts too, and a weekday does not on that same weekday.
    static func named(_ value: String, _ quote: String, _ sent: Day, _ said: Bool) -> Bool {
        guard let d = date(value) else { return false }
        let all = FolderDates.find(quote), seen = all.filter { $0.names(d) }
        if seen.isEmpty {
            // "Next Monday": the first one after the mail, and only when the sentence names no other day.
            let week = FolderDates.weekdays(quote), near = said ? FolderDates.near(quote).map { sent.plus(days: $0) } : []
            guard all.isEmpty, near.isEmpty || near == [d] else { return false }
            guard week.isEmpty ? !near.isEmpty : week == [d.weekday] && d > sent && d <= sent.plus(days: said ? 6 : 7) else { return false }
        } else {
            guard !seen.contains(where: { $0.unsure || ($0.weekday ?? d.weekday) != d.weekday }) else { return false }
            // Without a year it is the one closest ahead.
            guard seen.contains(where: { $0.year != nil }) || (d > sent.plus(months: -1) && d < sent.plus(months: 11)) else { return false }
        }
        return time(value).map { clock(quote, $0) } ?? true
    }

    private static let hour = Finder(#"(?i)(?<![\d.,:])(\d{1,2})(?:[.:h](\d{2}))?(?![\d:])\s*(am|pm|a\.m|p\.m)?"#)
    static func clock(_ quote: String, _ t: (hour: Int, minute: Int)) -> Bool {
        hour.groups(quote).contains { m in
            let h = m[1].flatMap { Int($0) } ?? 0, half = m[3]?.lowercased().first
            let full = half == "p" ? (h < 12 ? h + 12 : h) : half == "a" && h == 12 ? 0 : h
            return full == t.hour && (m[2].flatMap { Int($0) } ?? 0) == t.minute
        }
    }

    static func date(_ value: String) -> Day? { Day(String(value.prefix(10))) }
    static func time(_ value: String) -> (hour: Int, minute: Int)? {
        guard let m = value.firstMatch(of: /T([0-9]{2}):([0-9]{2})(:[0-9]{2})?$/), let h = Int(m.1), let min = Int(m.2), h < 24, min < 60 else { return nil }
        return (h, min)
    }

    private static let money = Finder(#"\d[\d.,' ]*"#)
    static func amount(_ value: String) -> Decimal? { amounts(value).first }
    /// Every amount in `text`. The last dot or comma parts the cents when one or two digits follow it.
    static func amounts(_ text: String) -> [Decimal] {
        money.groups(text).compactMap { m in
            var s = m[0] ?? ""
            while let l = s.last, ".,' ".contains(l) { s.removeLast() }
            let cut = s.lastIndex { $0 == "." || $0 == "," }, cents = cut.map { s[$0...].dropFirst() }.flatMap { (1...2).contains($0.count) ? $0 : nil }
            let front = cents == nil ? s[...] : s[..<cut!]
            return Decimal(string: front.filter(\.isNumber) + (cents.map { ".\($0)" } ?? ""), locale: Locale(identifier: "en_US_POSIX"))
        }
    }
}
