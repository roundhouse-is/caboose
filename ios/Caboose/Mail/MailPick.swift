import Foundation

/// How far back the page to pick mails looks. The first five are its buttons; the others are where a look that found nothing goes on.
nonisolated enum PickSpan: String, CaseIterable, Sendable {
    case day = "DAY", three = "THREE", week = "WEEK", month = "MONTH", dates = "DATES", year = "YEAR", all = "ALL"
    static let buttons: [PickSpan] = [.day, .three, .week, .month, .dates]
    var label: String { switch self { case .day: "1 day"; case .three: "3 days"; case .week: "7 days"; case .month: "Month"; case .dates: "Dates"; case .year: "Year"; case .all: "Any time" } }
    var line: String { switch self { case .day: "Last 24 hours"; case .three: "Last 3 days"; case .week: "Last 7 days"; case .month: "Last month"; case .dates: "Dates"; case .year: "Last year"; case .all: "Any time" } }
}

/// `from` and `to` are whole days, both included, for `.dates` alone. They hold any moment of their day.
nonisolated struct PickTime: Equatable, Sendable { var span = PickSpan.week, from: Date?, to: Date? }

/// For whom mails are picked: what the page says above its button, and how many go at once.
nonisolated enum PickFor: Sendable {
    case folder, bills, shopping, chat
    var line: String {
        switch self {
        case .folder: "Your server reads what you add."
        case .bills: "Your server looks for a bill in what you add."
        case .shopping: "Your server looks for an order in what you add."
        case .chat: "Goes to your server with your message."
        }
    }
    var most: Int { self == .chat ? 10 : 20 }
}

/// The rules of the page to pick mails, see docs/design/pick-mails.md. The cases for both phones are in `mail-pick.json`.
nonisolated enum MailPick {
    /// So many rows are loaded at once.
    static let step = 25

    /// From when until before when a mail may have come, or nil for any time.
    static func range(_ t: PickTime, now: Date, _ cal: Calendar) -> Range<Date>? {
        func back(_ c: Calendar.Component) -> Range<Date>? { cal.date(byAdding: c, value: -1, to: now).map { $0..<Date.distantFuture } }
        switch t.span {
        case .day: return now.addingTimeInterval(-86_400)..<Date.distantFuture
        case .three: return now.addingTimeInterval(-3 * 86_400)..<Date.distantFuture
        case .week: return now.addingTimeInterval(-7 * 86_400)..<Date.distantFuture
        case .month: return back(.month)
        case .year: return back(.year)
        case .all: return nil
        case .dates:
            guard let a = t.from else { return nil }
            let b = t.to ?? a
            return cal.date(byAdding: .day, value: 1, to: cal.startOfDay(for: max(a, b))).map { cal.startOfDay(for: min(a, b))..<$0 }
        }
    }

    private static let splits = [("ä", "ae"), ("ö", "oe"), ("ü", "ue"), ("ß", "ss")]
    /// The ways to write `word`: a mail may have "Mueller" for "Müller", and the other way round.
    static func ways(_ word: String) -> [String] {
        let w = word.precomposedStringWithCanonicalMapping.lowercased()
        return [w, splits.reduce(w) { $0.replacing($1.0, with: $1.1) }, splits.reduce(w) { $0.replacing($1.1, with: $1.0) }].reduce(into: []) { if !$0.contains($1) { $0.append($1) } }
    }
    static func words(_ typed: String) -> [String] { typed.split(whereSeparator: \.isWhitespace).map(String.init).reduce(into: []) { if !$0.contains($1) { $0.append($1) } } }

    /// What a mailbox is asked for: each of the `typed` words in the sender or the subject, or with `inside` anywhere in the mail. With `address` all
    /// from and to exactly that one. A server knows whole days without a time zone, so it is asked for one more on each side, see `range`. With `plain`
    /// only words that a server without UTF-8 understands.
    static func criteria(_ typed: String, address: String = "", _ range: Range<Date>?, _ cal: Calendar, inside: Bool = false, plain: Bool = false) -> String {
        func or(_ l: [String]) -> String { l.dropFirst().reduce(l[0]) { "OR (\($0)) (\($1))" } }
        var parts: [String] = []
        if !address.isEmpty { let q = ImapSearch.quote(address); parts.append(or(["FROM \(q)", "TO \(q)"])) } else {
            for w in words(typed) {
                let all = ways(w), some = plain ? all.filter { $0.utf8.allSatisfy { $0 < 128 } } : all
                parts.append(or((some.isEmpty ? all : some).flatMap { s in
                    let q = ImapSearch.quote(s)
                    return inside ? ["TEXT \(q)"] : ["FROM \(q)", "SUBJECT \(q)"] + (s.contains("@") ? ["TO \(q)"] : [])
                }))
            }
        }
        if let range {
            let f = DateFormatter()
            f.locale = Locale(identifier: "en_US_POSIX"); f.calendar = cal; f.timeZone = cal.timeZone; f.dateFormat = "dd-MMM-yyyy"
            func day(_ d: Date, _ more: Int) -> String { f.string(from: cal.date(byAdding: .day, value: more, to: d) ?? d) }
            parts.append("SINCE \(day(range.lowerBound, -1))")
            if range.upperBound != .distantFuture { parts.append("BEFORE \(day(range.upperBound, 1))") }
        }
        let all = parts.isEmpty ? "ALL" : parts.joined(separator: " ")
        return all.utf8.allSatisfy { $0 < 128 } ? all : ImapSearch.utf8 + all
    }
    /// Whether a server without UTF-8 can be asked for the same with other letters.
    static func hasPlain(_ typed: String) -> Bool { let l = words(typed); return !l.isEmpty && l.allSatisfy { ways($0).contains { $0.utf8.allSatisfy { $0 < 128 } } } }

    private static func fold(_ s: String) -> String { splits.reduce(s.precomposedStringWithCanonicalMapping.lowercased()) { $0.replacing($1.0, with: $1.1) }.folding(options: .diacriticInsensitive, locale: nil) }
    /// Whether each of the `typed` words is in the name, the address or the subject. For what is on the phone already.
    static func fits(_ typed: String, name: String, address: String, subject: String) -> Bool {
        let all = fold("\(name) \(address) \(subject)")
        return words(typed).allSatisfy { all.contains(fold($0)) }
    }

    struct Sender: Equatable, Hashable, Sendable { let name: String, address: String }
    /// The senders among `all` that fit what is being typed, each address once and the first of `all` first.
    static func senders(_ typed: String, _ all: [Sender], most: Int = 5) -> [Sender] {
        guard !typed.isBlank else { return [] }
        var seen = Set<String>()
        return Array(all.filter { !$0.address.isBlank && fits(typed, name: $0.name, address: $0.address, subject: "") && seen.insert($0.address.lowercased()).inserted }.prefix(most))
    }
    /// The files that count: not a logo or another picture that stands in the text.
    static func files(_ l: [Parsed.Attachment]) -> [Parsed.Attachment] { l.filter { !$0.inline } }

    // MARK: Words

    private static func say(_ d: Date, _ format: String, _ cal: Calendar) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.calendar = cal; f.timeZone = cal.timeZone; f.dateFormat = format
        return f.string(from: d)
    }
    static func at(_ d: Date, now: Date, _ cal: Calendar) -> String {
        let day = cal.startOfDay(for: d), today = cal.startOfDay(for: now)
        if day == today { return say(d, "HH:mm", cal) }
        if day == cal.date(byAdding: .day, value: -1, to: today) { return "Yesterday" }
        return day < today && day > (cal.date(byAdding: .month, value: -11, to: today) ?? today) ? say(d, "EEE d MMM", cal) : say(d, "d MMM yyyy", cal)
    }
    /// A day that was picked, with its year.
    static func on(_ d: Date, _ cal: Calendar) -> String { say(d, "EEE d MMM yyyy", cal) }
    /// The line for the time that is set, as the largest text has it.
    static func line(_ t: PickTime, _ cal: Calendar) -> String {
        guard t.span == .dates, let from = t.from else { return t.span.line }
        let a = min(from, t.to ?? from), b = max(from, t.to ?? from), end = say(b, "d MMM yyyy", cal)
        if cal.isDate(a, inSameDayAs: b) { return end }
        return "\(say(a, cal.component(.year, from: a) == cal.component(.year, from: b) ? "d MMM" : "d MMM yyyy", cal)) to \(end)"
    }

    static func mails(_ n: Int) -> String { n == 1 ? "1 mail" : "\(n) mails" }
    static func fileCount(_ n: Int) -> String { n == 0 ? "" : n == 1 ? "1 file" : "\(n) files" }
    static func button(_ n: Int) -> String { "Add \(mails(n))" }
    static func added(_ n: Int) -> String { "Added \(mails(n))" }
    static func notAdded(_ n: Int) -> String { n == 1 ? "The mail was not added." : "The mails were not added." }
    static func size(_ bytes: Int) -> String { bytes >= 1_000_000 ? String(format: "%.1f MB", locale: Locale(identifier: "en_US_POSIX"), Double(bytes) / 1_000_000) : "\(max(1, bytes / 1_000)) KB" }
    static func full(_ most: Int) -> String { "Up to \(most) mails at once." }

    /// Where a look that found nothing goes on, the nearest first.
    /// Each mail once, also when two mailboxes have it, and without those of `had`, by their Message-ID.
    static func once(_ l: [(box: Int, mail: Mail)], had: Set<String> = []) -> [(box: Int, mail: Mail)] {
        var seen = had
        return l.filter { seen.insert($0.mail.id.isBlank ? "\($0.box) \($0.mail.uid)" : $0.mail.id).inserted }
    }
    /// Said of the `n` that did not go in while others did.
    static func left(_ n: Int) -> String { "\(mails(n)) \(n == 1 ? "was" : "were") not added." }
    static func wider(_ t: PickTime) -> [PickSpan] {
        switch t.span { case .day, .three, .week: [.month, .year, .all]; case .month: [.year, .all]; case .dates, .year: [.all]; case .all: [] }
    }
    private static func rest(_ s: PickSpan) -> String { "the l" + s.line.dropFirst() }
    /// The heading when nothing is there. `asked` when words or an address were looked for.
    static func none(_ t: PickTime, asked: Bool) -> String {
        switch t.span {
        case .all: asked ? "No mail found" : "No mails here"
        case .dates: asked ? "Not on these days" : "No mails on these days"
        default: "\(asked ? "Not" : "No mails") in \(rest(t.span))"
        }
    }
    /// What stands under `none`: the `count` mails in `next`, or that there is none at all.
    static func more(_ t: PickTime, _ next: PickSpan?, _ count: Int, inside: Bool, asked: Bool) -> String {
        guard let next, count > 0 else { return !asked ? "Your mailbox has no mails." : inside ? "No mail has these words." : "No mail has this in its address, name or subject." }
        let are = count == 1 ? "There is 1" : "There are \(count)", s = count == 1 ? "" : "s"
        if next == .all { return t.span == .dates ? "\(are) mail\(s) on other days." : "\(are) older mail\(s)." }
        return "\(are) mail\(s) in \(rest(next))."
    }
    static func show(_ count: Int) -> String { count == 1 ? "Show the mail" : "Show the \(count) mails" }

    /// What was not searched. `inboxOnly` are the mailboxes that have no folder with all mails, of `boxes` in all.
    static func reach(_ inboxOnly: [String], _ boxes: Int) -> String {
        if inboxOnly.isEmpty { return "Spam and Trash are not searched." }
        if inboxOnly.count == boxes { return "Only the Inbox was searched." }
        return "In \(inboxOnly.joined(separator: " and ")) only the Inbox was searched. Spam and Trash are not searched."
    }
    /// Said of the mails that are shown while another mailbox is missing.
    static func from(_ shown: [String]) -> String {
        guard let last = shown.last else { return "" }
        return "These are the mails from \(shown.count < 2 ? last : shown.dropLast().joined(separator: ", ") + " and " + last)."
    }
}
