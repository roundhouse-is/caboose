import Foundation

/// A day without a time or a zone.
nonisolated struct Day: Hashable, Comparable, Sendable {
    let year: Int, month: Int, day: Int
    private static let calendar: Calendar = { var c = Calendar(identifier: .gregorian); c.timeZone = .gmt; return c }()
    private static func of(_ d: Date, _ calendar: Calendar) -> Day { let p = calendar.dateComponents([.year, .month, .day], from: d); return Day(p.year!, p.month!, p.day!) }
    private init(_ y: Int, _ m: Int, _ d: Int) { year = y; month = m; day = d }
    init(_ at: Date, _ zone: TimeZone) { var c = Self.calendar; c.timeZone = zone; self = Self.of(at, c) }
    /// From 2027-01-11, and nil for a day that no calendar has.
    init?(_ iso: String) {
        guard let m = iso.wholeMatch(of: /([0-9]{4})-([0-9]{2})-([0-9]{2})/), let y = Int(m.1), let mo = Int(m.2), let d = Int(m.3) else { return nil }
        self.init(y, mo, d)
        guard Self.of(noon, Self.calendar) == self else { return nil }
    }
    private var noon: Date { Self.calendar.date(from: DateComponents(year: year, month: month, day: day, hour: 12)) ?? .distantPast }
    /// From 1 for Monday to 7.
    var weekday: Int { (Self.calendar.component(.weekday, from: noon) + 5) % 7 + 1 }
    func plus(days: Int = 0, months: Int = 0) -> Day { Self.of(Self.calendar.date(byAdding: DateComponents(month: months, day: days), to: noon) ?? noon, Self.calendar) }
    func days(to d: Day) -> Int { Self.calendar.dateComponents([.day], from: noon, to: d.noon).day ?? 0 }
    var iso: String { String(format: "%04d-%02d-%02d", year, month, day) }
    static func < (a: Day, b: Day) -> Bool { (a.year, a.month, a.day) < (b.year, b.month, b.day) }

    private static let weekdays = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]
    private static let months = ["January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"]
    static func name(of weekday: Int) -> String { weekdays[weekday - 1] }
    /// As in Monday 11 January 2027. The app speaks English, and so does what the model reads.
    var full: String { "\(Self.weekdays[weekday - 1]) \(long)" }
    var long: String { "\(short) \(year)" }
    var short: String { "\(day) \(Self.months[month - 1])" }
}

/// A minute of a day on the clock of the place where somebody is, as 2027-01-09T09:00.
nonisolated struct Moment: Hashable, Comparable, Sendable {
    let day: Day, minute: Int
    init(_ day: Day, _ minute: Int) { self.day = day; self.minute = minute }
    init(_ at: Date, _ zone: TimeZone = .current) {
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        day = Day(at, zone); minute = 60 * c.component(.hour, from: at) + c.component(.minute, from: at)
    }
    /// Seconds are left out.
    init?(_ iso: String) {
        guard let d = Day(String(iso.prefix(10))), let t = FolderCheck.time(String(iso.prefix(16))) else { return nil }
        day = d; minute = 60 * t.hour + t.minute
    }
    var iso: String { day.iso + String(format: "T%02d:%02d", minute / 60, minute % 60) }
    func date(_ zone: TimeZone = .current) -> Date {
        var c = Calendar(identifier: .gregorian); c.timeZone = zone
        return c.date(from: DateComponents(year: day.year, month: day.month, day: day.day, hour: minute / 60, minute: minute % 60)) ?? .distantPast
    }
    static func < (a: Moment, b: Moment) -> Bool { (a.day, a.minute) < (b.day, b.minute) }
}

/// A day as it stands in a text. `unsure` when the two numbers could also be the other way round.
nonisolated struct SeenDay {
    let day: Int, month: Int, year: Int?, weekday: Int?, unsure: Bool, at: NSRange
    func names(_ d: Day) -> Bool { day == d.day && month == d.month && (year == nil || year == d.year) }
}

extension Finder {
    /// Each match with its place and its groups.
    nonisolated func all(in s: String) -> [(at: NSRange, groups: [String?])] { zip(places(s), groups(s)).map { (at: $0, groups: $1) } }
}

/// Finds days in the sentences of mails, in the languages whose month names the phone knows.
nonisolated enum FolderDates {
    private static let locales = ([Locale.current.language.languageCode?.identifier ?? "en"] + ["en", "de", "fr", "es", "it", "nl", "pt", "pl", "sv", "da", "nb", "fi", "cs"]).map(Locale.init(identifier:))
    private static func key(_ s: String) -> String { var t = s.lowercased(); while t.hasSuffix(".") { t.removeLast() }; return t }
    private static func names(_ all: (DateFormatter) -> [[String]?]) -> [String: Int] {
        var out: [String: Int] = [:]
        for l in locales {
            let f = DateFormatter()
            f.locale = l
            for list in all(f) { for (i, n) in (list ?? []).enumerated() where n.count >= 2 && n.contains(where: \.isLetter) && !n.contains(where: \.isNumber) && out[key(n)] == nil { out[key(n)] = i } }
        }
        return out
    }
    private static let months = names { [$0.monthSymbols, $0.standaloneMonthSymbols, $0.shortMonthSymbols, $0.shortStandaloneMonthSymbols] }.mapValues { $0 + 1 }
    /// iOS begins with Sunday.
    private static func monday(_ n: Int) -> Int { n == 0 ? 7 : n }
    private static let days = names { [$0.weekdaySymbols, $0.standaloneWeekdaySymbols] }.mapValues(monday)
    /// Short names are ordinary words in other languages, so they count only beside a day.
    private static let shortDays = days.merging(names { [$0.shortWeekdaySymbols] }.mapValues(monday)) { long, _ in long }

    private static let iso = Finder(#"(?<!\d)(\d{4})-(\d{2})-(\d{2})(?!\d)"#)
    private static let dayFirst = Finder(#"(?<![\d.,])(\d{1,2})(?:st|nd|rd|th|er|\.|º)?\s+(?:of |de |d')?(\p{L}{3,12})\b\.?,?(?:\s+(?:de )?(\d{4})(?!\d))?"#)
    private static let monthFirst = Finder(#"(?<!\p{L})(\p{L}{3,12})\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?![\d:.,]?\d)(?:,?\s+(\d{4})(?!\d))?"#)
    private static let monthFirstRange = Finder(#"(?i)(?<!\p{L})((\p{L}{3,12})\.?\s+(\d{1,2})(?:st|nd|rd|th)?)\s*(?:[-\u2013]|to)\s*((\d{1,2})(?:st|nd|rd|th)?(?![\d:.,]?\d)(?!\s*(?:am|pm|a\.m|p\.m|uhr|h\b))(?:,?\s+(\d{4})(?!\d))?)"#)
    private static let numeric = Finder(#"(?<![\d./-])(\d{1,2})([./-])(\d{1,2})\2(\d{4}|\d{2})(?!\d)"#)
    private static let fullNumeric = Finder(#"(?<![\d./-])(\d{1,2})([./-])(\d{1,2})\2(\d{4})(?!\d)"#)
    private static let dayMonth = Finder(#"(?<![\d./-])(\d{1,2})\.(\d{1,2})\.(?![\d])"#)
    /// 1 when a full date on the paper puts the day first, 2 when it puts the month first, 0 when the paper gives no order.
    private static func order(_ paper: String) -> Int {
        var day = false, month = false
        for m in fullNumeric.all(in: paper) {
            let a = Int(m.groups[1] ?? "") ?? 0, sep = m.groups[2] ?? "", b = Int(m.groups[3] ?? "") ?? 0
            if sep == "." || a > 12 { day = true } else if b > 12 { month = true }
        }
        return day && !month ? 1 : month && !day ? 2 : 0
    }
    /// As airlines print it: "28DEC", "28DEC26" and "28-Dec-2026".
    private static let joined = Finder(#"(?<![\p{L}\d-])(\d{1,2})(-?)(\p{Lu}{3}|\p{Lu}\p{Ll}{2})(?:\2(\d{4}|\d{2}))?(?![\p{L}\d])"#)
    private static let before = Finder(#"(?i)(\p{L}+)\.?,?\s+(?:the |den |dem |le |el |il |de )?$"#)
    private static let after = Finder(#"^\s*\((\p{L}+)\.?\)"#)
    private static let word = Finder(#"\p{L}+"#)

    /// Every name of a month in these languages, the longest first, for a rule that looks for them. A shorter one is an ordinary word too often.
    static let monthNames = months.keys.filter { $0.count >= 3 }.sorted { ($0.count, $0) > ($1.count, $1) }
    /// The month that `word` names, 1 to 12, in the same languages.
    static func month(_ word: String) -> Int? { months[key(word)] }

    static func find(_ text: String, _ paper: String? = nil) -> [SeenDay] {
        let whole = text as NSString, order = order(paper ?? text)
        var out: [SeenDay] = []
        func overlaps(_ r: NSRange) -> Bool { out.contains { NSIntersectionRange($0.at, r).length > 0 } }
        func add(_ at: NSRange, _ d: Int?, _ m: Int?, _ y: Int?, unsure: Bool = false) {
            guard let d, let m, (1...31).contains(d), (1...12).contains(m), !overlaps(at) else { return }
            let from = max(0, at.location - 30), front = whole.substring(with: NSRange(location: from, length: at.location - from))
            let name = before.groups(front).first?[1] ?? after.groups(whole.substring(from: at.upperBound)).first?[1]
            out.append(SeenDay(day: d, month: m, year: y, weekday: name.map(key).flatMap { small.contains($0) ? nil : shortDays[$0] }, unsure: unsure, at: at))
        }
        func n(_ s: String?) -> Int? { s.flatMap { Int($0) } }
        for m in iso.all(in: text) { add(m.at, n(m.groups[3]), n(m.groups[2]), n(m.groups[1])) }
        for m in joined.all(in: text) { add(m.at, n(m.groups[1]), m.groups[3].flatMap(month), n(m.groups[4]).map { $0 < 100 ? 2000 + $0 : $0 }) }
        for m in numeric.all(in: text) {
            guard let a = n(m.groups[1]), let b = n(m.groups[3]), let y = n(m.groups[4]) else { continue }
            let year = y < 100 ? 2000 + y : y
            // With a dot the day comes first. With a slash it depends on the country of the writer.
            if m.groups[2] == "." || a > 12 || (b <= 12 && order == 1) { add(m.at, a, b, year) } else if b > 12 || order == 2 { add(m.at, b, a, year) } else { add(m.at, a, b, year, unsure: a != b) }
        }
        for m in dayMonth.all(in: text) {
            guard let a = n(m.groups[1]), let b = n(m.groups[2]) else { continue }
            // A dotted date is day then month, also on a paper whose full dates use month first. A full date elsewhere settles when both are <= 12.
            if order == 1 || order == 2 { add(m.at, a, b, nil) } else { add(m.at, a, b, nil, unsure: a != b && a <= 12 && b <= 12) }
        }
        for m in dayFirst.all(in: text) { add(m.at, n(m.groups[1]), m.groups[2].flatMap { months[key($0)] }, n(m.groups[3])) }
        for m in monthFirstRange.all(in: text) {
            guard let g1 = m.groups[1], let mo = m.groups[2].flatMap({ months[key($0)] }), let d1 = n(m.groups[3]),
                  let g4 = m.groups[4], let d2 = n(m.groups[5]), (1...31).contains(d1), (1...31).contains(d2), d1 < d2 else { continue }
            let r1 = NSRange(location: m.at.location, length: (g1 as NSString).length)
            let len2 = (g4 as NSString).length
            let r2 = NSRange(location: NSMaxRange(m.at) - len2, length: len2)
            guard !overlaps(r1), !overlaps(r2) else { continue }
            let y = n(m.groups[6])
            add(r1, d1, mo, y)
            add(r2, d2, mo, y)
        }
        for m in monthFirst.all(in: text) { add(m.at, n(m.groups[2]), m.groups[1].flatMap { months[key($0)] }, n(m.groups[3])) }
        return out.sorted { $0.at.location < $1.at.location }
    }

    /// A day that the folder fixed, or that Caboose has to ask for: `ask` says that the person has to name the month.
    struct Fixed { var day: Day? = nil, ask = false }

    /// A day in `text` that names no month, such as "the 5th" or "5.", filled from the `known` days of the folder: only when exactly one
    /// known day that has not passed is that day of a month. With none or several, `ask` is true and no day is given, so the person is
    /// asked. A day that `text` already names with its month is the next such day, also without a year. `today` is the day it was said.
    static func missingMonth(_ text: String, known: [Day], today: Day) -> Fixed {
        let named = find(text)
        // A day that stands with its month is not one to fill in.
        let bareList = named.isEmpty ? bare(text) : []
        if bareList.isEmpty {
            guard let s = named.first else { return Fixed() }
            let d: Day?
            if let y = s.year {
                d = Day(String(format: "%04d-%02d-%02d", y, s.month, s.day))
            } else {
                let since = today.plus(months: -1)
                d = ((today.year - 1)...(today.year + 1)).compactMap { Day(String(format: "%04d-%02d-%02d", $0, s.month, s.day)) }.first { $0 > since }
            }
            return Fixed(day: d)
        }
        let fits: [Day] = bareList.flatMap { d in known.filter { $0.day == d && $0 >= today } }.reduce(into: []) { out, d in if !out.contains(d) { out.append(d) } }
        // Two days in one text are two days, also when the folder knows only one of them.
        return fits.count == 1 && Set(bareList).count == 1 ? Fixed(day: fits[0]) : Fixed(ask: true)
    }

    /// The numbers in `text` that stand alone as a day of a month without its month, like "the 5th", "5." or "5e". A plain number is no
    /// day, a list number at the start of a line is no day, and a number that `find` already named with its month or a time is left out.
    static func bare(_ text: String) -> [Int] {
        let spanned = find(text).map(\.at)
        return ordinal.all(in: text).compactMap { m -> Int? in
            if spanned.contains(where: { $0.location <= m.at.location && NSMaxRange(m.at) <= NSMaxRange($0) }) { return nil }
            let whole = text as NSString, start = whole.lineRange(for: NSRange(location: m.at.location, length: 0)).location
            let before = whole.substring(with: NSRange(location: start, length: m.at.location - start))
            let end = NSMaxRange(m.at)
            let listItem = before.trimmingCharacters(in: .whitespaces).isEmpty && m.groups[0]?.hasSuffix(".") == true && end < whole.length &&
                whole.substring(with: NSRange(location: end, length: 1)).trimmingCharacters(in: .whitespaces).isEmpty
            if listItem { return nil }
            return m.groups[1].flatMap { Int($0) }.flatMap { (1...31).contains($0) ? $0 : nil }
        }
    }
    private static let ordinal = Finder(#"(?i)(?<![\d.,:/])(\d{1,2})(?:(?:st|nd|rd|th|er|e)\.?|\.)(?![\d]|[.,:/]\d)"#)

    /// The days that the folder knows, from what holds now: the days of its appointments and plans, soonest first.
    static func known(_ state: FolderState) -> [Day] {
        let all = state.timeline + state.plans
        return Set(all.compactMap { e in (e.current && (e.kind == .appointment || e.kind == .plan)) ? FolderCheck.date(e.value) : nil }).sorted()
    }

    /// Days that are named by how far off they are, in the same languages. The longer names hold the shorter ones, so they come first.
    private static let off: [(days: Int, name: Finder)] = [
        (2, "day after tomorrow|übermorgen|après-demain|pasado mañana|dopodomani|overmorgen|depois de amanhã|pojutrze|i ?övermorgon|i ?overmorgen|ylihuomenna|pozítří"),
        (1, "tomorrow|morgen|demain|mañana|domani|amanhã|jutro|i ?morgon|huomenna|zítra"),
        (0, "today|tonight|this (?:morning|afternoon|evening)|heute|aujourd.hui|hoy|oggi|vandaag|vanavond|hoje|dziś|dzisiaj|i ?dag|i aften|i kveld|ikväll|tänään|dnes"),
    ].map { n, w in (n, Finder(#"(?<!\p{L})(?:"# + w + #")(?!\p{L})"#)) }

    /// How many days off the days are that `text` names like "tomorrow". Two of them, as in "heute Morgen", say nothing for sure.
    static func near(_ text: String) -> Set<Int> {
        var left = text.lowercased(), out = Set<Int>()
        for (n, name) in off where name.hit(left) { out.insert(n); left = name.replacing(left) { _ in " " } }
        return out
    }

    /// The weekdays that `text` names in full, also without a date.
    static func weekdays(_ text: String) -> Set<Int> { Set(word.groups(text).compactMap { $0[0].flatMap { days[key($0)] } }) }

    /// The weekdays in a line of opening hours, also in short as "Mo-Fr". Short names that are small words of other languages, such as "to", do not count.
    static func openDays(_ text: String) -> Set<Int> { Set(word.groups(text).compactMap { $0[0].map(key) }.filter { !small.contains($0) }.compactMap { shortDays[$0] }) }
    private static let small: Set = ["to", "la", "ti", "ke", "su"]

    /// True when `text` already names a day, so that a line about an absence must not add its day again.
    static func namesDay(_ text: String) -> Bool { !find(text).isEmpty || !weekdays(text).isEmpty }
}
