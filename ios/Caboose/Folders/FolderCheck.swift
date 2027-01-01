import Foundation

/// Holds what a model read against the sentence it names. No model is asked here.
nonisolated enum FolderCheck {
    private static func escaped(_ s: some StringProtocol) -> String { NSRegularExpression.escapedPattern(for: String(s)) }

    /// Where `quote` stands in `text`, whatever the spaces, line breaks, hyphens at the end of a line and kinds of quotation marks are, see
    /// `plain`. The reading of a paper breaks lines where the page does, so a sentence that runs over two lines is found all the same.
    static func find(_ text: String, _ quote: String) -> NSRange? {
        let q = plain(quote).signs
        guard q.count >= 3 else { return nil }
        let t = plain(text)
        guard let i = index(t.signs, q, from: 0) else { return nil }
        let from = t.at[i], raw = Array(text.utf16)
        var to = t.at[i + q.count - 1]
        while to + 1 < raw.count, mark(raw[to + 1]) { to += 1 }
        return NSRange(location: from, length: to - from + 1)
    }

    /// True when the words of `quote` stand in `text` in their order, but with other lines between them: the reading of the paper went
    /// across its columns. Then the sentence is in the paper, and it is the reading that cannot show it whole.
    static func scattered(_ text: String, _ quote: String) -> Bool {
        let words = quote.split(whereSeparator: \.isWhitespace).map { plain(String($0)).signs }.filter { !$0.isEmpty }
        guard words.count >= 3, find(text, quote) == nil else { return false }
        let t = plain(text).signs
        var from = 0, last = -1
        for w in words {
            guard let i = index(t, w, from: from) else { return false }
            // Further than a few lines of the other column, it is no longer one sentence.
            if last >= 0, i - last > spread { return false }
            last = i + w.count; from = last
        }
        return true
    }
    private static let spread = 400

    /// `s` without what a reading of a page changes: spaces, line breaks and soft hyphens go, and so do hyphens and dashes, since a word broken
    /// at the end of a line has one that the sentence has not. Curly and low quotation marks become straight ones, and ligatures letters. A
    /// letter and the accents after it become one sign, as some programs write "ü" as two. With the place in `s`, in UTF-16 as on Android, of each sign that is left.
    static func plain(_ s: String) -> (signs: [UInt16], at: [Int]) {
        var signs: [UInt16] = [], at: [Int] = []
        signs.reserveCapacity(s.utf16.count); at.reserveCapacity(s.utf16.count)
        let all = Array(s.utf16)
        var next = 0
        while next < all.count {
            let i = next, c = all[i]
            next += 1
            guard let scalar = Unicode.Scalar(c) else { signs.append(c); at.append(i); continue }
            if scalar.properties.isWhitespace || drop.contains(c) { continue }
            while next < all.count, mark(all[next]) { next += 1 }
            let n = c < 128 && next == i + 1 ? [c] : Array(String(decoding: all[i..<next], as: UTF16.self).precomposedStringWithCompatibilityMapping.utf16)
            for x in n {
                if drop.contains(x) || Unicode.Scalar(x)?.properties.isWhitespace == true { continue }
                signs.append(quotes[x] ?? x); at.append(i)
            }
        }
        return (signs, at)
    }
    private static func mark(_ c: UInt16) -> Bool { c >= 0x300 && Unicode.Scalar(c)?.properties.generalCategory == .nonspacingMark }
    private static let drop: Set<UInt16> = [0x00AD, 0x2D, 0x2010, 0x2011, 0x2012, 0x2013, 0x2014, 0x2015, 0x2212]
    private static let quotes: [UInt16: UInt16] = [0x2018: 0x27, 0x2019: 0x27, 0x201A: 0x27, 0x201B: 0x27, 0x2032: 0x27, 0x00B4: 0x27, 0x60: 0x27,
                                                   0x201C: 0x22, 0x201D: 0x22, 0x201E: 0x22, 0x201F: 0x22, 0x00AB: 0x22, 0x00BB: 0x22, 0x2033: 0x22]
    private static func index(_ t: [UInt16], _ q: [UInt16], from: Int) -> Int? {
        guard !q.isEmpty, t.count >= q.count, from <= t.count - q.count else { return nil }
        let first = q[0]
        var i = from
        while i <= t.count - q.count {
            if t[i] == first {
                var j = 1
                while j < q.count, t[i + j] == q[j] { j += 1 }
                if j == q.count { return i }
            }
            i += 1
        }
        return nil
    }

    /// `number` stands in `text` sign by sign and is not a part of a longer one.
    static func has(_ text: String, _ number: String) -> Bool {
        !number.isBlank && Finder(#"(?<![\p{L}\p{N}])"# + escaped(number.trimmingCharacters(in: .whitespacesAndNewlines)) + #"(?![\p{L}\p{N}]|[-/.][\p{L}\p{N}])"#).hit(text)
    }

    /// `e` as it may be kept, with its doubt, or nil when it may not be kept at all. `text` is all of its mail. `fixedDay` is a day already settled from the folder's known days.
    static func of(_ e: FolderEntry, in text: String, zone: TimeZone = .current, fixedDay: Day? = nil) -> FolderEntry? {
        var e = e
        e.doubt = .compare
        guard let at = find(text, e.quote) else { return PassRows.quoted(e, text).flatMap { of($0, in: text, zone: zone, fixedDay: fixedDay) } ?? e }
        // A line that talks to the assistant says nothing about the matter, also in its other sentences.
        let whole = text as NSString
        if MailText.suspicious(whole.substring(with: whole.lineRange(for: at))) { return nil }
        let sent = Day(e.at, zone)
        if e.kind == .plan { return PlanCheck.of(e, text, at, sent, said: e.said, fixedDay: fixedDay) }
        let right = switch e.kind {
        case .deadline, .appointment: named(e.value, e.said ? worth(text, e.quote) : e.quote, sent, e.said, fixedDay, paper: text)
        case .step: e.due.isEmpty || named(e.due, e.said ? worth(text, e.quote) : e.quote, sent, e.said, fixedDay, paper: text)
        case .number: has(e.quote, e.value)
        case .person, .route: e.quote.range(of: e.value, options: .caseInsensitive) != nil
        case .money: amount(e.value).map { amounts(e.quote).contains($0) } ?? false
        case .bill:
            if BillJoin.amounts.contains(e.label) || e.label == "paid" { amount(e.value).map { amounts(e.quote).contains($0) } ?? false }
            else if BillJoin.numbers.contains(e.label) { has(e.quote, e.value) }
            else if e.label == "paid_day" || e.label == "due" { named(e.value, e.quote, sent, e.said, paper: text) }
            else { BillPaper.right(e, sent, said: e.said) }        case .subscription: (e.label == "start" || e.label == "cancel_by") ? named(e.value, e.quote, sent, e.said, paper: text) : true
        case .event, .plan, .stage, .item, .expect, .returns, .act, .invoice, .medicine, .diagnosis, .notice, .candidate, .term, .spend, .closed, .date, .like, .next, .owe: true
        }
        // The digits of what a person said have to stand in its sentence. A bill entry's value is checked by the bill's own case rules, and its
        // words are the state's, not the value's, so it is not held to them.
        if right, e.kind == .bill || runs(e.words).isSubset(of: runs(e.quote)) { e.doubt = nil }
        return e
    }

    private static let run = Finder(#"\d+"#)
    private static func runs(_ s: String) -> Set<String> { Set(run.groups(s).compactMap { $0[0].map { String($0.drop { $0 == "0" }) } }) }

    /// `said`: the person wrote it in a chat, on the day `sent`. Then "tomorrow" counts too, and a weekday does not on that same weekday. `fixedDay`: a day already settled from the folder's known days, never the model's month.
    static func named(_ value: String, _ quote: String, _ sent: Day, _ said: Bool, _ fixedDay: Day? = nil, paper: String? = nil) -> Bool {
        guard let d = date(value) else { return false }
        if let fixedDay { return d == fixedDay && (time(value).map { clock(quote, $0) } ?? true) }
        let all = FolderDates.find(quote, paper ?? quote), seen = all.filter { $0.names(d) }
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

    /// True when the sentence of `e`, in the mail `text` of the person, picks its day out of `offers`, the mails that they answer with the day each
    /// was sent, the oldest first, and the time stands beside that day there. A sentence that could mean two days or two times picks none.
    static func picked(_ e: FolderEntry, _ text: String, offers: [(text: String, sent: Day)]) -> Bool {
        guard [.deadline, .appointment, .step].contains(e.kind), find(text, e.quote) != nil else { return false }
        let value = e.kind == .step ? e.due : e.value
        guard let d = date(value) else { return false }
        let bare = FolderDates.bare(e.quote), week = FolderDates.weekdays(e.quote), named = FolderDates.find(e.quote)
        let days = Set(offers.flatMap { o in FolderDates.find(o.text).compactMap { offered($0, o.sent) } })
        let meant = !named.isEmpty ? days.filter { x in named.contains { $0.names(x) } } : !bare.isEmpty ? days.filter { $0.day == d.day && bare.contains($0.day) } : days.filter { $0.weekday == d.weekday }
        let digits = offers.reduce(runs(e.quote)) { $0.union(runs($1.text)) }
        guard meant == [d], week.isEmpty || week.contains(d.weekday), !(week.isEmpty && bare.isEmpty && named.isEmpty), runs(e.words).isSubset(of: digits) else { return false }
        guard let t = time(value), !clock(e.quote, t) else { return true }
        // The newest offer of that day counts, each line without its days, so that 27.10. is no time.
        var lines: [String] = []
        for o in offers.reversed() where lines.isEmpty {
            for l in o.text.components(separatedBy: "\n") {
                let f = FolderDates.find(l)
                guard f.contains(where: { offered($0, o.sent) == d }) else { continue }
                lines.append(f.reduce(l as NSString) { $0.replacingCharacters(in: $1.at, with: String(repeating: " ", count: $1.at.length)) as NSString } as String)
            }
        }
        let times = lines.flatMap { l in start.groups(l).compactMap { $0[0] } }.map { t in (t.count < 5 ? "0" : "") + t.replacingOccurrences(of: ".", with: ":") }
        return lines.contains { clock($0, t) } && Set(times).count < 2
    }
    /// The day that `s` of a mail of `sent` means. Without a year it is the one closest ahead. Nil when the weekday beside it is another one.
    private static func offered(_ s: SeenDay, _ sent: Day) -> Day? {
        let years = s.year.map { [$0] } ?? [sent.year, sent.year + 1], l = years.compactMap { Day(String(format: "%04d-%02d-%02d", $0, s.month, s.day)) }
        guard let d = l.first(where: { s.year != nil || $0 > sent.plus(months: -1) }), s.weekday == nil || s.weekday == d.weekday else { return nil }
        return d
    }
    /// A time with its minutes, but the end of one as in 10:40-11:25.
    private static let start = Finder(#"(?<![\d.:])(?<!\d\s?[-–]\s?)\d{1,2}[.:]\d{2}(?![\d.:])"#)

    private static let hour = Finder(#"(?i)(?<![\d.,:])(\d{1,2})(?:[.:h](\d{2}))?(?![\d:])\s*(am|pm|a\.m|p\.m)?"#)
    private static let rangeSep = Finder(#"(?i)^\s*(?:[-\u2013]|to)\s*$"#)
    static func clock(_ quote: String, _ t: (hour: Int, minute: Int)) -> Bool {
        let matches = hour.all(in: quote), q = quote as NSString
        return matches.indices.contains { i in
            let match = matches[i], m = match.groups
            let h = m[1].flatMap { Int($0) } ?? 0, min = m[2].flatMap { Int($0) } ?? 0
            var half = m[3]?.lowercased().first
            if half == nil, (1...12).contains(h), i + 1 < matches.count {
                let nextMatch = matches[i + 1], next = nextMatch.groups
                let nextHalf = next[3]?.lowercased().first
                let nextH = next[1].flatMap { Int($0) } ?? 0, nextMin = next[2].flatMap { Int($0) } ?? 0
                let between = q.substring(with: NSRange(location: NSMaxRange(match.at), length: nextMatch.at.location - NSMaxRange(match.at)))
                if (nextHalf == "a" || nextHalf == "p"), (1...12).contains(nextH), rangeSep.hit(between) {
                    // "11 - 12pm" starts in the morning and "11 - 12am" at night.
                    if nextH == 12, h < 12 { half = nextHalf == "p" ? "a" : "p" }
                    else if h == 12, nextH < 12 { half = nextHalf }
                    else if h < nextH || (h == nextH && min < nextMin) { half = nextHalf }
                }
            }
            let full = half == "p" ? (h < 12 ? h + 12 : h) : half == "a" && h == 12 ? 0 : h
            return full == t.hour && min == t.minute
        }
    }

    static func date(_ value: String) -> Day? { Day(String(value.prefix(10))) }

    /// `quote` with the line that names a day, if the quote names none itself: a timetable gives the day once and then each session of
    /// it beside it or on its own line. Its own line comes first, then the lines above, until one names a day; a blank line ends it, and
    /// at most `lift` lines are read.
    static func worth(_ text: String, _ quote: String) -> String {
        func names(_ line: String) -> Bool { !FolderDates.find(line).isEmpty || !FolderDates.bare(line).isEmpty || !FolderDates.near(line).isEmpty || !FolderDates.weekdays(line).isEmpty }
        if names(quote) { return quote }
        guard let at = find(text, quote) else { return quote }
        let whole = text as NSString
        let own = whole.lineRange(for: at)
        if names(whole.substring(with: own)) { return whole.substring(with: own) }
        var from = own.location
        for _ in 0..<lift {
            if from == 0 { return quote }
            let end = from - 1
            // Where the line above begins.
            let upTo = whole.substring(to: end) as NSString
            let found = upTo.range(of: "\n", options: .backwards).location
            let start = found == NSNotFound ? 0 : found + 1
            let line = whole.substring(with: NSRange(location: start, length: end - start))
            if line.isBlank { return quote }
            if names(line) { return line + "\n" + quote }
            from = start
        }
        return quote
    }
    private static let lift = 4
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
