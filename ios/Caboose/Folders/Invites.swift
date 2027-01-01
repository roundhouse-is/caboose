import Foundation

/// The event that a calendar mail is about. `start` is a day or a day with a time, as `FolderEntry.value`, and `last` the last day of one over several days.
nonisolated struct Invite: Equatable, Sendable {
    var title: String, start: String, last = ""
    /// Its iCalendar UID, blank without the file.
    var uid = ""
    /// It does not take place.
    var off = false
    /// The day in its series that this one of it had, blank for all of them.
    var turn = ""
}

/// Reads the day of an event from a calendar mail: from its iCalendar part, and without one from its subject, as Google writes it. The day the mail
/// was sent is never that of the event. Where both say nothing, the model reads the mail as any other. The Android app has the same rules, and both
/// read `invites.json`.
nonisolated enum Invites {
    private static let pass = Finder(#"(?i)^(?:(?:fwd?|wg|re|aw|antw|tr)\s*:\s*)+"#)
    private static let on = "(?:updated |new )?invitation(?: from an unknown sender)?|(?:tentatively )?accepted|tentative|updated(?: event)?|notification|reminder|(?:aktualisierte |neue )?einladung(?: von einem unbekannten absender)?|(?:vorläufig |mit vorbehalt )?(?:zugesagt|angenommen)|mit vorbehalt|vorläufig|aktualisiert(?:er termin)?|benachrichtigung|erinnerung"
    private static let calledOff = "cancell?ed(?: event)?|abgesagt(?:er termin|e veranstaltung)?|termin abgesagt|storniert"
    private static let no = "declined|abgelehnt"
    private static let head = Finder("(?is)^(\(on)|\(calledOff)|\(no))(?: (?:with note|mit notiz|mit hinweis))?\\s*:\\s*(.+)$")
    private static let offs = Finder("(?i)^(?:\(calledOff))$"), nos = Finder("(?i)^(?:\(no))$")
    private static let clock = Finder(#"(?i)(?<![\d.:])(\d{1,2})(?:[.:]([0-5]\d))?\s*(am|pm|a\.m\.|p\.m\.|uhr|h)?(?![\p{L}\d:])"#)
    private static let rangeSep = Finder(#"(?i)^\s*(?:[-\u2013]|to)\s*$"#)
    private static let lead = Finder(#"^(?:\p{L}+\.?,?\s*)?$"#)
    static let label = "invite"

    /// The event of `m`, or nil when it is no calendar mail or neither its file nor its subject gives a day.
    static func of(_ m: FolderMail, _ zone: TimeZone) -> Invite? {
        guard !m.isPaper else { return nil }
        let subject = plainSubject(m), h = head.groups(subject).first, kind = h?[1] ?? "", rest = h?[2] ?? ""
        // That somebody does not come says nothing of whether the event takes place.
        if h != nil, nos.hit(kind) { return nil }
        let gone = h != nil && offs.hit(kind)
        if let ics = MailData.calendar(m.data ?? "") {
            if var i = Ical.invite(ics, sent: m.at, zone: zone) {
                if i.title.isBlank { i.title = h == nil ? subject : cut(rest) }
                i.off = i.off || gone
                return i.title.isBlank ? nil : i
            }
        }
        guard h != nil, let at = rest.range(of: " @ ", options: .backwards), at.lowerBound > rest.startIndex, let (start, last) = span(String(rest[at.upperBound...]), Day(m.at, zone)) else { return nil }
        let from = zoned(start, String(rest[at.upperBound...]), zone)
        return Invite(title: rest[..<at.lowerBound].trimmingCharacters(in: .whitespaces), start: from, last: last > String(from.prefix(10)) ? last : "", off: gone)
    }
    /// The time of `start` in the clock of `here`, when `text`, what stands after the @, names another one: Google writes the clock of the organiser
    /// when it does not know that of the guest. Of a clock that the app does not know only the day stays.
    private static func zoned(_ start: String, _ text: String, _ here: TimeZone) -> String {
        guard start.count > 10, let mark = zoneMark.groups(text).first?[1] else { return start }
        // Some letters stand for several clocks. On a phone that has one of them that one is meant.
        if shared[mark]?.contains(here.identifier) == true { return start }
        let read = DateFormatter()
        read.locale = Locale(identifier: "en_US_POSIX"); read.dateFormat = "yyyy-MM-dd'T'HH:mm"; read.timeZone = here
        guard let near = read.date(from: start) else { return start }
        var far = zones[mark]
        if let g = gmt.groups(mark).first, let h = Int(g[2] ?? "") { far = (g[1] == "-" ? -1 : 1) * (h * 60 + (Int(g[3] ?? "") ?? 0)) }
        guard let far else {
            let english = Locale(identifier: "en_US"), long: [NSTimeZone.NameStyle] = [here.isDaylightSavingTime(for: near) ? .daylightSaving : .standard, .generic]
            return long.contains { here.localizedName(for: $0, locale: english) == mark } ? start : String(start.prefix(10))
        }
        guard let there = TimeZone(secondsFromGMT: far * 60) else { return String(start.prefix(10)) }
        read.timeZone = there
        guard let at = read.date(from: start) else { return start }
        read.timeZone = here
        return read.string(from: at)
    }
    private static let zoneMark = Finder(#"^[^(]*\(((?:GMT|UTC)[+-]\d{1,2}(?::?\d{2})?|[A-Z]{2,5}|[^()@]*\bTime\b[^()@]*)\)"#), gmt = Finder(#"^(?:GMT|UTC)([+-])(\d{1,2})(?::?(\d{2}))?$"#)
    /// The zones whose clocks have letters that other countries use too. IST is India, Israel or Ireland, so elsewhere only its day stays.
    private static let shared: [String: Set<String>] = ["IST": ["Asia/Kolkata", "Asia/Calcutta", "Asia/Jerusalem", "Asia/Tel_Aviv", "Europe/Dublin"], "CST": ["Asia/Shanghai", "Asia/Taipei", "Asia/Macau"], "PST": ["Asia/Manila"], "BST": ["Asia/Dhaka"]]
    /// The minutes before UTC of the clocks by their letters.
    private static let zones: [String: Int] = ["GMT": 0, "UTC": 0, "WET": 0, "WEST": 60, "BST": 60, "CET": 60, "MEZ": 60, "CEST": 120, "MESZ": 120, "EET": 120, "EEST": 180,
        "MSK": 180, "SGT": 480, "HKT": 480, "JST": 540, "KST": 540, "AWST": 480, "AEST": 600, "AEDT": 660, "NZST": 720, "NZDT": 780,
        "EST": -300, "EDT": -240, "CST": -360, "CDT": -300, "MST": -420, "MDT": -360, "PST": -480, "PDT": -420]
    private static func plainSubject(_ m: FolderMail) -> String { pass.replacing(MailText.header(m.subject)) { _ in "" } }
    private static func cut(_ s: String) -> String { (s.range(of: " @ ", options: .backwards).map { String(s[..<$0.lowerBound]) } ?? s).trimmingCharacters(in: .whitespaces) }

    /// The start and the last day in what stands after the @, such as "Tue 9 Feb 2027 9pm - 10pm (CET)".
    private static func span(_ whole: String, _ sent: Day) -> (String, String)? {
        let text = String(whole.prefix { $0 != "(" }), n = text as NSString, seen = FolderDates.find(text)
        guard let first = seen.first, !first.unsure, lead.hit(n.substring(to: first.at.location)), let day = day(first, sent) else { return nil }
        let next = seen.count > 1 ? seen[1] : nil
        let second = next.flatMap { $0.unsure ? nil : Self.day($0, day) }
        let from = first.at.location + first.at.length, until = n.substring(with: NSRange(location: from, length: (next?.at.location ?? n.length) - from))
        let hours = clock.all(in: until), u = until as NSString
        func half(_ s: String?) -> String? { let h = (s ?? "").lowercased().replacingOccurrences(of: ".", with: ""); return h == "am" || h == "pm" ? h : nil }
        var time = ""
        if let firstHour = hours.first, let h = Int(firstHour.groups[1] ?? "") {
            let c = firstHour.groups, min = Int(c[2] ?? "") ?? 0
            // "9 - 10pm": the half of the day stands once; "11 - 12pm" starts in the morning and "11 - 12am" at night.
            var by = half(c[3])
            if by == nil, c[3] == nil, (1...12).contains(h), hours.count > 1 {
                let nextHour = hours[1], nextH = Int(nextHour.groups[1] ?? "") ?? 0, nextMin = Int(nextHour.groups[2] ?? "") ?? 0
                let between = u.substring(with: NSRange(location: NSMaxRange(firstHour.at), length: nextHour.at.location - NSMaxRange(firstHour.at)))
                if let nextHalf = half(nextHour.groups[3]), (1...12).contains(nextH), rangeSep.hit(between) {
                    if nextH == 12, h < 12 { by = nextHalf == "pm" ? "am" : "pm" }
                    else if h == 12, nextH < 12 { by = nextHalf }
                    else if h < nextH || (h == nextH && min < nextMin) { by = nextHalf }
                }
            }
            let bare = by == nil && c[3] == nil && c[2] == nil
            if !bare, h <= 23, by == nil || (1...12).contains(h) {
                time = String(format: "T%02d:%02d", by == "pm" ? h % 12 + 12 : by == "am" ? h % 12 : h, min)
            }
        }
        // An evening that ends after midnight is one day.
        let last = second.flatMap { $0 > day && (time.isEmpty || $0 > day.plus(days: 1)) ? $0.iso : nil } ?? ""
        return (day.iso + time, last)
    }

    /// Without a year it is the closest such day from a month before `near` on. A weekday that does not fit makes it no day.
    private static func day(_ s: SeenDay, _ near: Day) -> Day? {
        let since = near.plus(months: -1)
        return (s.year.map { [$0] } ?? [near.year - 1, near.year, near.year + 1]).compactMap { Day(String(format: "%04d-%02d-%02d", $0, s.month, s.day)) }
            .first { d in (s.year != nil || d > since) && (s.weekday == nil || s.weekday == d.weekday) }
    }

    /// The entry of `i`, from the mail `m`. A cancelled one says so and has no day.
    private static func entry(_ m: FolderMail, _ i: Invite) -> FolderEntry {
        FolderEntry(kind: i.off ? .event : .appointment, label: label, words: i.off ? "Cancelled: \(i.title)" : i.title, value: i.off ? "" : i.start, due: i.off ? "" : i.last, quote: "", mail: m.id, at: m.at)
    }

    /// `read`, what a model read in the mail `m`, with the event of that mail in front. What only says that event once more goes. Everything else that
    /// the mail tells stays, also when it is about the same person.
    static func join(_ m: FolderMail, _ read: [FolderEntry], _ zone: TimeZone) -> [FolderEntry] {
        guard let i = of(m, zone) else { return read }
        let sent = Day(m.at, zone)
        return [entry(m, i)] + read.filter { !again($0, i, sent) }.map { borrowed($0, sent) ? dayless($0) : $0 }
    }
    private static let word = Finder(#"[\p{L}\p{N}]{3,}|\p{N}+"#)
    /// True when `e` says the title of `i` and nothing else, and has no day of its own beside that of the event and that on which the mail was `sent`.
    private static func again(_ e: FolderEntry, _ i: Invite, _ sent: Day) -> Bool {
        func words(_ s: String) -> Set<String> { Set(word.groups(s.lowercased()).compactMap { $0[0].map { String($0.prefix(5)) } }) }
        let title = words(i.title)
        guard !title.isEmpty, title == words(e.words) else { return false }
        let first = FolderCheck.date(i.start), last = FolderCheck.date(i.last) ?? first
        func then(_ v: String) -> Bool {
            guard let d = FolderCheck.date(v), d != sent || d == first else { return true }
            guard let first, let last else { return false }
            return d >= first && d <= last && (v.count <= 10 || v == i.start)
        }
        return switch e.kind {
        case .event: true
        case .appointment, .deadline: then(e.value)
        case .step: e.label == "visit" && then(e.due)
        default: false
        }
    }
    /// An appointment that got its day only from the mail that tells of it: no sentence of the mail gives that day.
    private static func borrowed(_ e: FolderEntry, _ sent: Day) -> Bool { e.kind == .appointment && e.doubt == .compare && e.fix == nil && !e.confirmed && FolderCheck.date(e.value) == sent && !FolderCheck.named(String(e.value.prefix(10)), e.quote, sent, true) }
    /// `e` without the day that is not its own.
    private static func dayless(_ e: FolderEntry) -> FolderEntry { var e = e; e.kind = .event; e.value = ""; e.due = ""; return e }

    /// What a reading before this rule left wrong: the entries to add, and the ids of those that go. One goes only when an added one says the same.
    /// What the person wrote, confirmed or took out stays.
    static func late(_ mails: [FolderMail], _ entries: [FolderEntry], _ zone: TimeZone) -> (add: [FolderEntry], drop: Set<Int>) {
        var add: [FolderEntry] = [], drop = Set<Int>()
        for m in mails where m.place == .inside && m.read && m.why != .unreadable {
            let own = entries.filter { !$0.said && $0.mail == m.id }
            guard !own.contains(where: { $0.label == label }), let i = of(m, zone) else { continue }
            let sent = Day(m.at, zone), twice = own.filter { again($0, i, sent) }
            guard !twice.contains(where: { $0.fix != nil || $0.confirmed }) else { continue }
            let same = Set(twice.map(\.id)), wrong = own.filter { !same.contains($0.id) && borrowed($0, sent) }
            add.append(entry(m, i)); add += wrong.map { var e = dayless($0); e.id = 0; return e }
            drop.formUnion(same.union(wrong.map(\.id)))
        }
        return (add, drop)
    }

    /// Whether the calendar mails `a` and `b` are about one event. Nil when they do not say.
    static func same(_ a: FolderMail, _ b: FolderMail, _ zone: TimeZone) -> Bool? {
        guard let x = of(a, zone), let y = of(b, zone) else { return nil }
        // A mail about one date of a series says nothing of its other dates.
        if !x.uid.isEmpty, !y.uid.isEmpty { return x.uid == y.uid && (y.turn.isEmpty || (x.turn.isEmpty ? String(x.start.prefix(10)) : x.turn) == y.turn) }
        func plain(_ s: String) -> String { s.filter { $0.isLetter || $0.isNumber }.lowercased() }
        guard plain(x.title) == plain(y.title) else { return false }
        // Of two of the same name without a number only a change or a cancellation says that it is the other one.
        return y.off || x.start == y.start || changed.hit(plainSubject(b)) ? true : nil
    }
    private static let changed = Finder("(?i)^(?:updated|aktualisiert)")
}
