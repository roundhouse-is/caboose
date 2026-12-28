import Foundation

/// A number, a mail address or a postal address of a contact. `kind`: phone, mail or address.
nonisolated struct FactValue: Codable, Equatable, Hashable {
    var kind: String, text: String, label = ""
    init(kind: String, text: String, label: String = "") { self.kind = kind; self.text = text; self.label = label }
    init(from d: any Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        kind = try c.decode(String.self, forKey: .kind); text = try c.decode(String.self, forKey: .text); label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""
    }
}

/// One row of a card. `start` and `end` are local, as "2026-12-29" or "2026-12-29T13:30". `kind`: event, entry, reminder, private,
/// contact or mail. `free`: it takes no time away, such as an event marked as free. `ref` is what a tap opens on this phone, with `folder` for
/// an entry of a folder. `health`: from a health folder, so the lock can still close it. `way`: a journey, which other entries can fall into.
nonisolated struct FactRow: Codable, Equatable, Hashable {
    var text: String, sub = "", start = "", end = "", kind = "event", free = false, ref = "", folder = "", health = false, values: [FactValue] = [], way = false
    init(_ text: String, sub: String = "", start: String = "", end: String = "", kind: String = "event", free: Bool = false, ref: String = "", folder: String = "", health: Bool = false, values: [FactValue] = [], way: Bool = false) {
        self.text = text; self.sub = sub; self.start = start; self.end = end; self.kind = kind; self.free = free; self.ref = ref; self.folder = folder; self.health = health; self.values = values; self.way = way
    }
    init(from d: any Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        func s(_ k: CodingKeys) throws -> String { try c.decodeIfPresent(String.self, forKey: k) ?? "" }
        text = try c.decode(String.self, forKey: .text); sub = try s(.sub); start = try s(.start); end = try s(.end)
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? "event"; free = try c.decodeIfPresent(Bool.self, forKey: .free) ?? false
        ref = try s(.ref); folder = try s(.folder); health = try c.decodeIfPresent(Bool.self, forKey: .health) ?? false
        values = try c.decodeIfPresent([FactValue].self, forKey: .values) ?? []; way = try c.decodeIfPresent(Bool.self, forKey: .way) ?? false
    }
}

/// What a tool found or made, for the card under the answer. It is saved with its step, see docs/design/answer-cards.md. `at`: when it
/// was looked up, in milliseconds. `first` and `last`: the days that were read. `whole`: nothing in them is missing, so the free time can
/// be worked out. `more`: rows that were found and are not here. `due`, `was`, `had`, `state` and `changedAt` belong to a reminder: its
/// time, the time and the words before a change, how it stands, and when the person last changed it on the card. A price watch has `state` and
/// `changedAt` too.
nonisolated struct FactCard: Codable, Equatable, Hashable {
    static let reminder = "reminder", day = "day", booking = "booking", contacts = "contacts", place = "place", mails = "mails", watch = "watch"
    static let set = "set", changed = "changed", out = "out"
    var kind: String, at: Int64 = 0, title = "", sub = "", first = "", last = "", whole = false, more = 0, rows: [FactRow] = [], ref = ""
    var state = "", due: Int64 = 0, was: Int64 = 0, had = "", changedAt: Int64 = 0
    /// What was looked up. The others show something that the answer made and that goes on.
    var lookup: Bool { kind != Self.reminder && kind != Self.watch }

    init(_ kind: String, at: Date = .now) { self.kind = kind; self.at = at.ms }
    init(from d: any Decoder) throws {
        let c = try d.container(keyedBy: CodingKeys.self)
        func s(_ k: CodingKeys) throws -> String { try c.decodeIfPresent(String.self, forKey: k) ?? "" }
        func n(_ k: CodingKeys) throws -> Int64 { try c.decodeIfPresent(Int64.self, forKey: k) ?? 0 }
        kind = try c.decode(String.self, forKey: .kind); at = try n(.at); title = try s(.title); sub = try s(.sub); first = try s(.first); last = try s(.last)
        whole = try c.decodeIfPresent(Bool.self, forKey: .whole) ?? false; more = Int(try n(.more)); rows = try c.decodeIfPresent([FactRow].self, forKey: .rows) ?? []
        ref = try s(.ref); state = try s(.state); due = try n(.due); was = try n(.was); had = try s(.had); changedAt = try n(.changedAt)
    }
}

nonisolated extension Date {
    var ms: Int64 { Int64((timeIntervalSince1970 * 1000).rounded()) }
    init(ms: Int64) { self.init(timeIntervalSince1970: Double(ms) / 1000) }
}

/// The rules of the cards, the same as on Android: the shared cases are in answer-cards.json.
nonisolated enum FactCards {
    /// What the model reads at the end of a result that is drawn as a card.
    static let note = "The person sees these on a card under your answer and can open each one. Answer in one or two sentences with what was asked. Do not list them again and do not call ui_show for them."
    /// Rows before "Show all", rows that are saved, and cards under one answer.
    static let few = 5, most = 60, cards = 3
    static let hidden = "An appointment", unlock = "Private, unlock to see it", gone = "This is not there any more."
    /// For an Undo that finds something else than its card left.
    static let since = "It was changed or removed since, so it stays as it is."
    static let past = "The earlier time is over, so the reminder stays as it is."
    private static let gap = 30 * 60.0

    // Local times are read and written as if they were UTC, so no clock change moves them.
    private static func format(_ pattern: String) -> DateFormatter {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = .gmt; f.dateFormat = pattern
        return f
    }
    private static let formats = ["EEE d MMM", "EEE d MMM yyyy", "d MMM", "d MMM yyyy", "EEEE d MMMM", "EEEE d MMMM yyyy", "HH:mm", "yyyy-MM-dd", "yyyy-MM-dd'T'HH:mm"].reduce(into: [String: DateFormatter]()) { $0[$1] = format($1) }
    private static func say(_ pattern: String, _ d: Date) -> String { formats[pattern]!.string(from: d) }
    private static func day(_ s: String) -> Date? { s.count < 10 ? nil : formats["yyyy-MM-dd"]!.date(from: String(s.prefix(10))) }
    private static func point(_ s: String) -> Date? { s.count < 16 ? nil : formats["yyyy-MM-dd'T'HH:mm"]!.date(from: String(s.prefix(16))) }
    private static func clock(_ d: Date) -> String { say("HH:mm", d) }
    /// The clock of `zone` at `d`, as a local time.
    static func local(_ d: Date, _ zone: TimeZone) -> Date { d.addingTimeInterval(Double(zone.secondsFromGMT(for: d))) }
    /// "2026-12-29T13:30" in `zone`.
    static func iso(_ d: Date, _ zone: TimeZone) -> String { say("yyyy-MM-dd'T'HH:mm", local(d, zone)) }
    private static func same(_ a: Date, _ b: Date) -> Bool { say("yyyy-MM-dd", a) == say("yyyy-MM-dd", b) }
    private static func year(_ d: Date) -> String { String(say("yyyy-MM-dd", d).prefix(4)) }
    /// "Tue 29 Dec", with the year when it is not that of `today`. Both are local.
    static func dayWords(_ d: Date, _ today: Date?) -> String { say(today.map { year($0) == year(d) } == true ? "EEE d MMM" : "EEE d MMM yyyy", d) }

    // MARK: Free time

    /// Time between two entries of one day, shown after row `after`. The times are local.
    struct Free: Equatable { var after: Int, from: Date, to: Date }

    /// The free time between two entries. None when something was not read, when the look was on another day than `now`, or when it is
    /// over. An entry whose end nobody knows lasts until a later one that has an end is over, and a journey until a later journey is: a
    /// call can be on the ferry.
    static func free(_ c: FactCard, now: Date, zone: TimeZone) -> [Free] {
        let here = local(now, zone)
        guard c.kind == FactCard.day, c.whole, c.more == 0, same(local(Date(ms: c.at), zone), here) else { return [] }
        let busy = c.rows.enumerated().filter { !$0.element.free && $0.element.kind != "reminder" && point($0.element.start) != nil }.sorted { ($0.element.start, $0.offset) < ($1.element.start, $1.offset) }
        var out: [Free] = [], cover: Date?, before: (offset: Int, element: FactRow)?, open: Date?, away: Date?
        for x in busy {
            guard let start = point(x.element.start) else { continue }
            if let before, let till = cover, open == nil, away.map({ same($0, start) }) != true, same(till, start), start.timeIntervalSince(till) >= gap, start > here {
                out.append(Free(after: before.offset, from: till, to: start))
            }
            cover = [cover, point(x.element.end), start].compactMap(\.self).max(); before = x
            if point(x.element.end) == nil {
                open = start
                if x.element.way { away = start }
            } else {
                if let o = open, start > o { open = nil }
                if x.element.way, let a = away, start > a { away = nil }
            }
        }
        return out
    }
    static func freeWords(_ x: Free) -> String { "Free until \(clock(x.to))" }
    /// What goes above the text box when the person taps free time.
    static func freeChip(_ x: Free, now: Date, zone: TimeZone) -> String { "Free time \(dayWords(x.from, local(now, zone))), \(clock(x.from)) to \(clock(x.to))" }

    // MARK: Words of a row

    /// "09:00 to 10:30", "All day", or the day when the row ends on another one.
    static func times(_ r: FactRow) -> String {
        guard let a = day(r.start) else { return "" }
        let b = day(r.end) ?? a
        guard let t = point(r.start) else { return b > a ? "All day until \(dayWords(b, a))" : "All day" }
        guard let u = point(r.end) else { return clock(t) }
        return b > a ? "\(clock(t)) to \(dayWords(b, a)), \(clock(u))" : "\(clock(t)) to \(clock(u))"
    }
    /// The day of a row of `c`, for the small head over the rows of a day in a card of several. It has its year when the card has two of them, or
    /// when it is not that of `now`.
    static func dayHead(_ r: FactRow, _ c: FactCard, now: Date, zone: TimeZone) -> String { day(r.start).map { dayWords($0, years(c) ? nil : local(now, zone)) } ?? "" }
    /// Whether the days of `c` are of more than one year.
    private static func years(_ c: FactCard) -> Bool { c.first.prefix(4) != c.last.prefix(4) }
    /// From one day to another in the form `f`: the year once at the end when both have the same, and none when it is that of `today`.
    private static func span(_ a: Date, _ b: Date, _ today: Date?, _ f: String) -> String {
        let one = year(a) == year(b), end = say(one && today.map { year($0) == year(b) } == true ? f : f + " yyyy", b)
        return same(a, b) ? end : "\(say(one ? f : f + " yyyy", a)) to \(end)"
    }
    /// The button below the first rows.
    static func moreWords(_ n: Int) -> String { "Show \(n) more" }

    /// An event that this chat took out of the calendar. `ref` is its name on this iPhone, empty for one of an account.
    struct Gone: Equatable { var ref: String, title: String, start: String }
    static let takenOut = "Taken out"
    /// The list `c` with the events of `gone` marked: it was read before they went.
    static func marked(_ c: FactCard, _ gone: [Gone]) -> FactCard {
        guard c.kind == FactCard.day, !gone.isEmpty else { return c }
        var x = c
        for (i, r) in c.rows.enumerated() where r.kind == "event" && gone.contains(where: { $0.ref.isEmpty || r.ref.isEmpty ? $0.title == r.text && $0.start == r.start : $0.ref == r.ref }) { x.rows[i].sub = takenOut; x.rows[i].free = true }
        return x
    }

    /// Who wrote a mail and on which day: "Harbour Ferries, Wed 23 Dec".
    static func byline(_ r: FactRow, now: Date?, zone: TimeZone) -> String {
        [r.sub, day(r.start).map { dayWords($0, now.map { local($0, zone) }) } ?? ""].filter { !$0.isBlank }.joined(separator: ", ")
    }
    /// The rows of a card in their order. Of many mails those that the answer `said` names come first, so that none of them is behind "Show all".
    static func ordered(_ c: FactCard, _ said: String) -> [FactRow] {
        guard c.kind == FactCard.mails, c.rows.count > few + 1 else { return c.rows }
        return c.rows.filter { named($0, said) } + c.rows.filter { !named($0, said) }
    }

    /// The row as the lock lets it be seen. A row that was saved as private stays so.
    static func seen(_ r: FactRow, locked: Bool) -> FactRow {
        guard r.kind == "private" || r.health && locked else { return r }
        var x = r
        x.kind = "private"; x.text = hidden; x.sub = ""; x.end = ""; x.values = []
        return x
    }
    static func seen(_ c: FactCard, locked: Bool) -> FactCard { var x = c; x.rows = c.rows.map { seen($0, locked: locked) }; return x }

    private static func entries(_ c: FactCard) -> String { let n = c.rows.count + c.more; return n == 1 ? "1 entry" : "\(n) entries" }

    /// The line over the rows, which is also all of a folded card.
    static func head(_ c: FactCard, now: Date, zone: TimeZone) -> String { head(c, local(now, zone)) }
    private static func head(_ c: FactCard, _ today: Date?) -> String {
        switch c.kind {
        case FactCard.day:
            let a = day(c.first) ?? today ?? .distantPast, b = day(c.last) ?? a
            let span = same(a, b) ? dayWords(a, today) : span(a, b, today, "d MMM")
            return "\(span), \(entries(c))"
        case FactCard.contacts: return "Contacts, " + (c.rows.count + c.more == 1 ? c.rows.first?.text ?? "" : "\(c.rows.count + c.more) found")
        case FactCard.place: return "Place, \(c.title)"
        case FactCard.mails: return "Mail, \(c.rows.count + c.more) found"
        case FactCard.booking: return "Booking, \(c.title)"
        case FactCard.watch: return c.state == FactCard.out ? "Not watching" : "Watching"
        default: return "Reminder"
        }
    }

    /// "As of Fri 25 Dec" for a card of an earlier day. Blank for one of today, and for those that show how things stand now.
    static func asOf(_ c: FactCard, now: Date, zone: TimeZone) -> String {
        guard c.lookup, c.kind != FactCard.booking, c.at > 0 else { return "" }
        let d = local(Date(ms: c.at), zone), here = local(now, zone)
        return same(d, here) ? "" : "As of \(dayWords(d, here))"
    }

    /// "Tomorrow, 18:00". Without `now` it is the day with its year.
    static func dueWords(_ due: Int64, now: Date?, zone: TimeZone) -> String {
        let t = local(Date(ms: due), zone), here = now.map { local($0, zone) }
        let d = if let here, same(t, here) { "Today" } else if let here, same(t, here.addingTimeInterval(86_400)) { "Tomorrow" } else { dayWords(t, here) }
        return "\(d), \(clock(t))"
    }

    // MARK: Folding and order

    private static func has(_ text: String, _ part: String) -> Bool { !part.isEmpty && text.range(of: part, options: .literal) != nil }
    private static func tokens(_ s: String) -> [String] {
        var out: [String] = [], word = String.UnicodeScalarView()
        func end() { if !word.isEmpty { out.append(String(word)); word = .init() } }
        for u in ContactsRead.normalize(s).unicodeScalars {
            switch u.properties.generalCategory {
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .decimalNumber, .letterNumber, .otherNumber, .nonspacingMark, .spacingMark, .enclosingMark: word.append(u)
            default: end()
            }
        }
        end()
        return out.filter { w in w.utf16.count >= 3 || w.unicodeScalars.contains { (0x2E80...0x9FFF).contains($0.value) || (0xAC00...0xD7AF).contains($0.value) } }
    }
    private static func digits(_ s: String) -> String { String(String.UnicodeScalarView(s.unicodeScalars.filter { $0.properties.generalCategory == .decimalNumber })) }

    /// True when a tap gives back how a reminder was before: nothing for a new one, the earlier time or none for a changed one.
    static func undoes(_ c: FactCard, now: Int64) -> Bool { c.state == FactCard.set && c.changedAt == 0 || c.state == FactCard.changed && (c.was == 0 || c.was > now) }
    /// The word on the button. Where there is no way back it says what it does.
    static func back(_ c: FactCard, now: Int64) -> String { undoes(c, now: now) ? "Undo" : "Take it out" }

    /// True when the answer `said` has the row, by its words, so in any language and with other endings. A private row only has its time.
    static func named(_ r: FactRow, _ said: String) -> Bool {
        if r.kind == "private" {
            guard let t = point(r.start).map(clock) else { return false }
            return has(said, t) || t.hasPrefix("0") && has(said, String(t.dropFirst()))
        }
        if r.values.contains(where: { v in v.kind == "phone" && digits(v.text).count >= 6 && has(digits(said), digits(v.text)) || v.kind == "mail" && has(said.lowercased(), v.text.lowercased()) }) { return true }
        let t = ContactsRead.normalize(said), whole = ContactsRead.normalize(r.text)
        if whole.isEmpty { return false }
        if has(t, whole) { return true }
        let l = tokens(r.text)
        return !l.isEmpty && l.count { has(t, $0) } * 3 >= l.count * 2
    }

    /// A time in an answer, as "13:00", and where it stands.
    private struct Clock { var from: Int, to: Int, at: String }
    /// "9:00", "9.30", "9 h 30", "1 pm", "9 Uhr", "at 9" and the same in Chinese and Japanese. What it does not know keeps a card open.
    private static let clocks = try! NSRegularExpression(pattern: #"(?<![\d:.,])(\d{1,2})(?:(?:[:.]| ?h ?|[時时点點])(\d{2})(?!\d)(?: ?([ap])\.?m\b)?| ?([ap])\.?m\b| ?(?:uhr|h)\b|[時时点點](?!半))|(?:\bat|\bum) (\d{1,2})(?!\d|[:.]\d| ?(?:[ap]\.?m|uhr|h)\b)"#)
    private static func clocks(_ t: NSString) -> [Clock] {
        clocks.matches(in: t as String, range: NSRange(location: 0, length: t.length)).compactMap { m in
            func g(_ i: Int) -> String { m.range(at: i).location == NSNotFound ? "" : t.substring(with: m.range(at: i)) }
            guard let h = Int(g(1).isEmpty ? g(5) : g(1)) else { return nil }
            let min = Int(g(2)) ?? 0, half = g(3) + g(4)
            if !half.isEmpty, !(1...12).contains(h) { return nil }
            let hour = half.isEmpty ? h : h % 12 + (half == "p" ? 12 : 0)
            return hour > 23 || min > 59 ? nil : Clock(from: m.range.location, to: NSMaxRange(m.range), at: String(format: "%02d:%02d", hour, min))
        }
    }
    /// Where the row is named in `t`.
    private static func places(_ r: FactRow, _ t: NSString) -> [NSRange] {
        let whole = ContactsRead.normalize(r.text)
        guard let w = !whole.isEmpty && has(t as String, whole) ? whole : tokens(r.text).filter({ has(t as String, $0) }).max(by: { $0.utf16.count < $1.utf16.count }) else { return [] }
        var out: [NSRange] = [], from = 0
        while from < t.length {
            let r = t.range(of: w, options: .literal, range: NSRange(location: from, length: t.length - from))
            if r.location == NSNotFound { break }
            out.append(r); from = r.location + 1
        }
        return out
    }

    /// True when the answer has every row with its own time, so that the rows would only stand there twice. With a time that is missing,
    /// wrong or not understood the card stays open, and so does one of several days where a date is missing. One row is never folded: its
    /// buttons are the use of it.
    static func folds(_ c: FactCard, _ said: String) -> Bool {
        guard c.rows.count >= 2, c.more == 0, c.rows.allSatisfy({ named($0, said) }) else { return false }
        func time(_ s: String) -> String? { point(s).map(clock) }
        let t = ContactsRead.normalize(said) as NSString, all = clocks(t), timed = c.rows.filter { time($0.start) != nil }
        if timed.isEmpty, c.kind != FactCard.day { return true }
        let known = Set(c.rows.flatMap { [time($0.start), time($0.end)].compactMap(\.self) })
        guard all.allSatisfy({ known.contains($0.at) }) else { return false }
        // The end in "9:00 to 10:30" says nothing about the row that is named after it.
        let starts = all.enumerated().filter { i, x in i == 0 || x.from - all[i - 1].to > 6 || !c.rows.contains { time($0.start) == all[i - 1].at && time($0.end) == x.at } }.map(\.element)
        func dated(_ r: FactRow) -> Bool {
            guard let n = Int(r.start.prefix(10).suffix(2)), let x = try? NSRegularExpression(pattern: #"(?<!\d)0?\#(n)(?!\d)"#) else { return false }
            return x.matches(in: t as String, range: NSRange(location: 0, length: t.length)).contains { m in !all.contains { ($0.from..<$0.to).contains(m.range.location) } }
        }
        guard c.first == c.last || c.rows.allSatisfy(dated) else { return false }
        return timed.allSatisfy { r in
            let own = time(r.start)
            if r.kind == "private" { return starts.contains { $0.at == own } }
            return places(r, t).contains { p in starts.last { $0.to <= p.location }?.at == own || starts.first { $0.from >= NSMaxRange(p) }?.at == own }
        }
    }

    /// A card and whether it is open. `id` is its place among the steps.
    struct Placed: Equatable, Identifiable { var id: String, open: Bool }
    /// What stands under an answer. `kind` weather is the forecast, which has its own card.
    struct Drawn: Equatable { var id: String, kind: String, card: FactCard? }

    private static func same(_ a: FactCard, _ b: FactCard) -> Bool {
        guard a.kind == b.kind else { return false }
        return switch a.kind {
        case FactCard.reminder, FactCard.booking, FactCard.watch: !a.ref.isEmpty && a.ref == b.ref && a.rows.map(\.start) == b.rows.map(\.start)
        case FactCard.day: a.first == b.first && a.last == b.last
        // A wider search that found all of an earlier one.
        case FactCard.mails: Set(a.rows.map(\.ref)).isSubset(of: b.rows.map(\.ref))
        default: a.title == b.title && a.rows.map(\.text) == b.rows.map(\.text)
        }
    }

    /// The cards of an answer in their order, at most `cards`. A later look at the same thing takes the place of the earlier one. The
    /// weather, reminders and watches are always open. A lookup is open when it is the only kind and the answer does not list its rows.
    static func arrange(_ all: [Drawn], _ said: String) -> [Placed] {
        let once = all.enumerated().filter { i, x in
            let later = all.dropFirst(i + 1)
            guard let card = x.card else { return !later.contains { $0.kind == x.kind } }
            return !later.contains { $0.card.map { same(card, $0) } == true }
        }.map(\.element)
        let first = once.filter { $0.card?.lookup != true }.suffix(cards)
        let rest = once.filter { $0.card?.lookup == true }.suffix(cards - first.count)
        let kinds = Set(rest.map(\.kind)).count, ids = Set((first + rest).map(\.id))
        return once.filter { ids.contains($0.id) }.map { x in
            guard let card = x.card, card.lookup else { return Placed(id: x.id, open: true) }
            return Placed(id: x.id, open: kinds == 1 && !folds(card, said))
        }
    }

    // MARK: Outside the screen

    private static func line(_ r: FactRow, many: Bool, years: Bool = false) -> String {
        if r.kind == "mail" { return [r.text, byline(r, now: nil, zone: .gmt)].filter { !$0.isBlank }.joined(separator: ", ") }
        let d = many ? day(r.start).map { say(years ? "EEE d MMM yyyy" : "EEE d MMM", $0) + ", " } ?? "" : "", t = times(r)
        return d + (t.isEmpty ? "" : "\(t): ") + [r.text, r.sub].filter { !$0.isBlank }.joined(separator: ", ")
            + (r.values.isEmpty ? "" : ": " + r.values.map { $0.text + ($0.label.isBlank ? "" : " (\($0.label))") }.joined(separator: ", "))
    }

    /// The card as plain lines, for a copy and a share. Every day has its year there, since they are read later.
    static func lines(_ c: FactCard, now: Date, zone: TimeZone) -> [String] {
        let l: [String] = switch c.kind {
        case FactCard.reminder: ["Reminder, \(c.due > 0 ? dueWords(c.due, now: nil, zone: zone) : "without a time"): \(c.title)" + (c.state == FactCard.out ? " (taken out)" : "")]
        case FactCard.watch: ["\(head(c, nil)): \(c.title)"]
        case FactCard.place: [[c.title, c.sub].filter { !$0.isBlank }.joined(separator: ", ")]
        case FactCard.contacts: c.rows.map { line($0, many: false) }
        case FactCard.booking: [[day(c.first).map { say("EEE d MMM yyyy", $0) } ?? "", c.rows.first.map { line($0, many: false) } ?? c.title].filter { !$0.isBlank }.joined(separator: ", ")]
        default: [head(c, nil)] + c.rows.map { "- " + line($0, many: c.first != c.last, years: years(c)) } + (c.more > 0 ? ["- And \(c.more) more"] : [])
        }
        let d = local(Date(ms: c.at), zone)
        return l + (c.lookup && c.at > 0 && !same(d, local(now, zone)) ? ["As of \(dayWords(d, nil))"] : [])
    }

    /// What reading aloud says after the answer: the rows of the open lookups, `few` at most, and how many more.
    static func aloud(_ open: [FactCard]) -> String {
        let lists = open.filter { $0.kind == FactCard.day || $0.kind == FactCard.contacts || $0.kind == FactCard.mails }
        let rows = lists.flatMap { c in c.rows.map { $0.values.isEmpty ? line($0, many: c.first != c.last, years: years(c)) : $0.text } }
        let left = max(0, rows.count - few) + lists.reduce(0) { $0 + $1.more }
        return (rows.prefix(few) + (left > 0 ? ["And \(left) more"] : [])).map { s in String(s.reversed().drop { $0 == "." }.reversed()) + "." }.joined(separator: " ")
    }

    /// The one sentence of a screen reader before the rows.
    static func sentence(_ c: FactCard, now: Date, zone: TimeZone) -> String {
        let h: String = if c.kind == FactCard.day, let a = day(c.first), let b = day(c.last) {
            span(a, b, local(now, zone), "EEEE d MMMM") + ", " + entries(c)
        } else { head(c, now: now, zone: zone) }
        let of = asOf(c, now: now, zone: zone)
        return h + (of.isEmpty ? "." : ". \(of).")
    }

    /// Words a search in the chats finds the card by. A private row has none.
    static func words(_ c: FactCard, locked: Bool) -> String {
        ([c.title, c.sub] + seen(c, locked: locked).rows.filter { $0.kind != "private" }.flatMap { r in [r.text, r.sub] + r.values.map(\.text) }).filter { !$0.isBlank }.joined(separator: "\n")
    }

    // MARK: What the model hears later

    /// For the end of the newest message: what the person changed on the cards `l` of reminders and watches after `since`. Empty for nothing.
    static func tail(_ l: [FactCard], since: Int64, zone: TimeZone) -> String {
        var had = Set<String>()
        let now = l.filter { !$0.lookup && $0.changedAt > since && had.insert($0.kind + ($0.ref.isEmpty ? $0.title : $0.ref)).inserted }
        if now.isEmpty { return "" }
        return "\n\n[On the card in this chat the user changed: " + now.map { c in
            c.kind == FactCard.watch ? "The watch \"\(c.title)\" was taken back, nothing is watched for it." : "The reminder \"\(c.title)\" " + (c.state == FactCard.out ? "was taken out and is not set." : c.due > 0 ? "is set for \(dueWords(c.due, now: nil, zone: zone))." : "is set, without a time.")
        }.joined(separator: " ") + "]"
    }
}
